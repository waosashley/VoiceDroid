// How it works
//
// Pitch and formants (the resonances that make a voice sound like a big or a small person) are
// changed independently with pitch-synchronous overlap-add (PSOLA):
//   1. PitchTracker measures the period of the voice a couple of hundred times per second.
//   2. Marker drops one mark per period on the input.
//   3. Shifter copies a two-period slice around each mark to the output. Spacing the slices closer
//      or further apart changes the pitch; stretching each slice changes the formants.
// Everything after that (EQ, distortion, echo...) is a conventional effects chain.

#include "voice_engine.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace vd {
namespace {

constexpr float kPi = 3.14159265358979f;
constexpr float kMinVoiceHz = 70.f;
constexpr float kMaxVoiceHz = 500.f;

inline float clampf(float x, float lo, float hi) { return x < lo ? lo : (x > hi ? hi : x); }
inline float dbToLin(float db) { return std::pow(10.f, db / 20.f); }
inline float semis(float s) { return std::pow(2.f, s / 12.f); }

struct Range { float lo, hi, neutral; };
const Range kRanges[kParamCount] = {
    {-24, 24, 0}, {0.6f, 1.8f, 1}, {0, 400, 0}, {0, 1, 0}, {0, 1, 0}, {0, 4, 0}, {0.1f, 12, 5},
    {0, 1, 0}, {-24, 24, 0}, {0.6f, 1.8f, 1}, {-18, 18, 0}, {-18, 18, 0}, {-18, 18, 0},
    {0, 2000, 0}, {0, 12000, 0}, {0, 1, 0}, {0, 1, 0}, {0, 2000, 0}, {0, 1, 0}, {0.1f, 20, 5},
    {0, 1, 0}, {0, 1, 0}, {20, 800, 250}, {0, 0.85f, 0.3f}, {0, 1, 0}, {0, 1, 0.5f}, {0, 1, 0},
    {0, 1, 0}, {-24, 18, 0}, {0, 1, 0},
};

struct Rng {
    uint32_t s = 0x9E3779B9u;
    float next() {  // -1..1
        s ^= s << 13; s ^= s >> 17; s ^= s << 5;
        return static_cast<float>(static_cast<int32_t>(s)) * (1.f / 2147483648.f);
    }
};

struct Biquad {
    float b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0, z1 = 0, z2 = 0;
    bool on = false;
    void clear() { z1 = z2 = 0; }
    inline float run(float x) {
        float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return y;
    }
    void set(float nb0, float nb1, float nb2, float a0, float na1, float na2) {
        b0 = nb0 / a0; b1 = nb1 / a0; b2 = nb2 / a0; a1 = na1 / a0; a2 = na2 / a0; on = true;
    }
    static float omega(float hz, float sr) { return 2 * kPi * clampf(hz, 10.f, sr * 0.45f) / sr; }
    void lowpass(float hz, float sr) {
        float w = omega(hz, sr), c = std::cos(w), al = std::sin(w) / 1.41421356f;
        set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + al, -2 * c, 1 - al);
    }
    void highpass(float hz, float sr) {
        float w = omega(hz, sr), c = std::cos(w), al = std::sin(w) / 1.41421356f;
        set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al);
    }
    void peak(float hz, float db, float q, float sr) {
        float w = omega(hz, sr), c = std::cos(w), al = std::sin(w) / (2 * q);
        float A = std::pow(10.f, db / 40.f);
        set(1 + al * A, -2 * c, 1 - al * A, 1 + al / A, -2 * c, 1 - al / A);
    }
    void shelf(float hz, float db, bool high, float sr) {
        float w = omega(hz, sr), c = std::cos(w), A = std::pow(10.f, db / 40.f);
        float k = 2 * std::sqrt(A) * std::sin(w) / 2 * 1.41421356f;
        if (high) {
            set(A * ((A + 1) + (A - 1) * c + k), -2 * A * ((A - 1) + (A + 1) * c),
                A * ((A + 1) + (A - 1) * c - k), (A + 1) - (A - 1) * c + k,
                2 * ((A - 1) - (A + 1) * c), (A + 1) - (A - 1) * c - k);
        } else {
            set(A * ((A + 1) - (A - 1) * c + k), 2 * A * ((A - 1) - (A + 1) * c),
                A * ((A + 1) - (A - 1) * c - k), (A + 1) + (A - 1) * c + k,
                -2 * ((A - 1) + (A + 1) * c), (A + 1) + (A - 1) * c - k);
        }
    }
};

struct Ring {
    std::vector<float> b;
    int64_t mask = 0;
    void init(int minSize) {
        size_t n = 1;
        while (n < static_cast<size_t>(minSize)) n <<= 1;
        b.assign(n, 0.f);
        mask = static_cast<int64_t>(n) - 1;
    }
    void clear() { std::fill(b.begin(), b.end(), 0.f); }
    inline float& at(int64_t i) { return b[static_cast<size_t>(i & mask)]; }
    inline float lerp(double pos) {
        double fl = std::floor(pos);
        auto i = static_cast<int64_t>(fl);
        auto f = static_cast<float>(pos - fl);
        float a = at(i);
        return a + f * (at(i + 1) - a);
    }
};

// Normalised autocorrelation on a decimated, low-passed copy of the voice.
struct PitchTracker {
    static constexpr int kWin = 200;
    static constexpr int kMaxLagCap = 200;
    int decim = 1, count = 0, minLag = 0, maxLag = 0, len = 0, pos = 0;
    float rate = 8000;
    float buf[kWin + kMaxLagCap + 2] = {};
    float lin[kWin + kMaxLagCap + 2] = {};
    float corr[kMaxLagCap + 2] = {};
    float period = 0;     // in full-rate samples
    bool voiced = false;
    float last = 0;

    void init(int sr) {
        decim = std::max(1, static_cast<int>(std::lround(sr / 8000.0)));
        rate = static_cast<float>(sr) / decim;
        minLag = std::max(2, static_cast<int>(rate / kMaxVoiceHz));
        maxLag = std::min(kMaxLagCap, static_cast<int>(std::ceil(rate / kMinVoiceHz)) + 1);
        len = kWin + maxLag + 1;
        clear();
    }
    void clear() {
        std::memset(buf, 0, sizeof(buf));
        pos = count = 0; voiced = false; period = 0; last = 0;
    }
    inline void push(float lowpassed) {
        if (++count >= decim) { count = 0; buf[pos] = lowpassed; if (++pos >= len) pos = 0; }
    }
    void update() {
        for (int i = 0, p = pos; i < len; i++) { lin[i] = buf[p]; if (++p >= len) p = 0; }
        const float* a = lin + maxLag + 1;   // newest window
        float e0 = 1e-9f;
        for (int i = 0; i < kWin; i++) e0 += a[i] * a[i];
        if (e0 / kWin < 1e-7f) { voiced = false; return; }
        float el = 1e-9f;
        for (int i = 0; i < kWin; i++) el += a[i - minLag + 1] * a[i - minLag + 1];
        float best = 0;
        for (int lag = minLag - 1; lag <= maxLag; lag++) {
            const float* b = a - lag;
            if (lag >= minLag) el += b[0] * b[0] - b[kWin] * b[kWin];
            float s = 0;
            for (int i = 0; i < kWin; i++) s += a[i] * b[i];
            corr[lag] = s / std::sqrt(e0 * std::max(el, 1e-9f));
            if (lag >= minLag) best = std::max(best, corr[lag]);
        }
        // The first strong peak wins; later ones are multiples of the real period.
        float threshold = voiced ? 0.5f : 0.62f;
        int found = 0;
        if (best > threshold) {
            for (int lag = minLag; lag < maxLag; lag++) {
                if (corr[lag] >= 0.88f * best && corr[lag] >= corr[lag - 1] && corr[lag] >= corr[lag + 1]) {
                    found = lag;
                    break;
                }
            }
        }
        if (!found) { voiced = false; last = 0; return; }
        float l = corr[found - 1], c = corr[found], r = corr[found + 1];
        float den = l - 2 * c + r;
        float frac = std::fabs(den) > 1e-9f ? clampf(0.5f * (l - r) / den, -0.5f, 0.5f) : 0.f;
        float p = (found + frac) * decim;
        // One frame that jumps far away is usually an octave error: wait for a second opinion.
        if (voiced && last > 0 && (p / last > 1.6f || p / last < 0.62f)) { last = p; return; }
        last = p;
        period = p;
        voiced = true;
    }
};

struct Mark { int64_t t; float period; bool voiced; };

struct Marker {
    static constexpr int kCap = 512;
    Mark m[kCap];
    int64_t n = 0;   // total marks ever written
    void clear(int64_t start, float p) { n = 1; m[0] = {start, p, false}; }
    const Mark& get(int64_t i) const { return m[i % kCap]; }
    const Mark& last() const { return get(n - 1); }
    void add(const Mark& k) { m[n % kCap] = k; n++; }
};

struct Shifter {
    Ring out;
    double next = 0;
    int64_t cursor = 0;
    Rng rng;
    float smoothRatio = 1;
    void init(int size, uint32_t seed) { out.init(size); rng.s = seed; }
    void clear(int64_t start) { out.clear(); next = static_cast<double>(start); cursor = 0; smoothRatio = 1; }
};

struct Delay {
    std::vector<float> b;
    size_t p = 0;
    void init(size_t n) { b.assign(std::max<size_t>(n, 1), 0.f); p = 0; }
    void clear() { std::fill(b.begin(), b.end(), 0.f); }
};

inline float softLimit(float x) {   // linear up to 0.7, then a smooth knee that never passes 1
    float a = std::fabs(x);
    if (a <= 0.7f) return x;
    float y = 0.7f + 0.3f * std::tanh((a - 0.7f) / 0.3f);
    return x < 0 ? -y : y;
}

}  // namespace

Params::Params() { for (int i = 0; i < kParamCount; i++) v[i] = kRanges[i].neutral; }

void Params::sanitize() {
    for (int i = 0; i < kParamCount; i++)
        v[i] = std::isfinite(v[i]) ? clampf(v[i], kRanges[i].lo, kRanges[i].hi) : kRanges[i].neutral;
}

struct VoiceEngine::Impl {
    int sr, ch;
    Params p;

    // Pitch and formants
    bool shifting = false;
    int64_t w = 0;
    int pmax, latency, hop, hopCount = 0;
    float defPeriod, maxHalf;
    Ring in, low;
    Biquad trackLp;
    PitchTracker tracker;
    Marker marks;
    Shifter main, layer;
    float vibPhase = 0;
    float envIn = 0, envOut = 0, level = 1, envCoef;

    // Effects
    Biquad lowCut1, lowCut2, highCut1, highCut2, bass, mid, treble, crushLp;
    float driveGain = 1, driveComp = 1, gainLin = 1;
    float ringPhase = 0, tremPhase = 0, chorusPhase = 0;
    float crushHold = 0, crushCount = 0, crushStep = 1, crushLevels = 65536;
    float noiseEnv = 0, gateEnv = 0, gateGain = 1, dcX = 0, dcY = 0;
    Rng noise;
    Ring chorusBuf, echoBuf;
    int64_t fxPos = 0;
    static constexpr int kCombs = 6;
    Delay comb[kCombs], ap[3];
    float combLp[kCombs] = {}, combFb = 0;
    float mono[256];

    Impl(int sampleRate, int channels)
        : sr(std::min(384000, std::max(4000, sampleRate))), ch(std::min(16, std::max(1, channels))) {
        pmax = static_cast<int>(std::ceil(sr / kMinVoiceHz)) + 1;
        maxHalf = 1.4f * pmax;
        latency = static_cast<int>(2.9f * pmax);
        hop = std::max(1, sr / 200);
        defPeriod = sr * 0.006f;
        envCoef = 1.f - std::exp(-1.f / (0.15f * sr));
        in.init(latency + 6 * pmax);
        low.init(latency + 6 * pmax);
        main.init(static_cast<int>(6 * maxHalf), 0x1234567u);
        layer.init(static_cast<int>(6 * maxHalf), 0x7654321u);
        tracker.init(sr);
        chorusBuf.init(static_cast<int>(sr * 0.05f) + 8);
        echoBuf.init(static_cast<int>(sr * 0.82f) + 8);
        const float combMs[kCombs] = {29.7f, 33.1f, 37.1f, 39.7f, 41.1f, 43.7f};
        const float apMs[3] = {5.0f, 1.7f, 8.3f};
        for (int i = 0; i < kCombs; i++) comb[i].init(static_cast<size_t>(combMs[i] * sr / 1000));
        for (int i = 0; i < 3; i++) ap[i].init(static_cast<size_t>(apMs[i] * sr / 1000));
        trackLp.lowpass(900, static_cast<float>(sr));
        reset();
        apply();
    }

    void resetShift() {
        w = 0; hopCount = 0;
        in.clear(); low.clear(); trackLp.clear(); tracker.clear();
        marks.clear(-latency - pmax, defPeriod);
        main.clear(-latency); layer.clear(-latency);
        envIn = envOut = 0; level = 1;
    }

    void reset() {
        resetShift();
        for (Biquad* b : {&lowCut1, &lowCut2, &highCut1, &highCut2, &bass, &mid, &treble, &crushLp}) b->clear();
        chorusBuf.clear(); echoBuf.clear();
        for (auto& c : comb) c.clear();
        for (auto& a : ap) a.clear();
        std::memset(combLp, 0, sizeof(combLp));
        crushHold = crushCount = noiseEnv = gateEnv = dcX = dcY = 0; gateGain = 1;
        fxPos = 0;
    }

    void apply() {
        const float* v = p.v;
        auto fsr = static_cast<float>(sr);
        bool s = std::fabs(v[kPitch]) > 0.01f || std::fabs(v[kFormant] - 1) > 0.005f || v[kRobotHz] >= 40 ||
                 v[kAutotune] > 0.01f || v[kWhisper] > 0.01f || v[kVibratoDepth] > 0.01f || v[kLayerMix] > 0.01f;
        if (s != shifting) { shifting = s; resetShift(); }

        auto pass = [&](Biquad& a, Biquad& b, float hz, bool hp) {
            if (hz < 20) { a.on = b.on = false; return; }
            if (hp) { a.highpass(hz, fsr); b.highpass(hz, fsr); } else { a.lowpass(hz, fsr); b.lowpass(hz, fsr); }
        };
        pass(lowCut1, lowCut2, v[kLowCut], true);
        pass(highCut1, highCut2, v[kHighCut], false);
        if (std::fabs(v[kBass]) > 0.1f) bass.shelf(220, v[kBass], false, fsr); else bass.on = false;
        if (std::fabs(v[kMid]) > 0.1f) mid.peak(1200, v[kMid], 0.8f, fsr); else mid.on = false;
        if (std::fabs(v[kTreble]) > 0.1f) treble.shelf(3500, v[kTreble], true, fsr); else treble.on = false;

        driveGain = 1 + v[kDrive] * v[kDrive] * 30;
        driveComp = 1 / std::pow(driveGain, 0.55f);
        crushLevels = std::pow(2.f, 12.f - 8.5f * v[kCrush]);
        float crushRate = 16000 * std::pow(0.17f, v[kCrush]);
        crushStep = std::min(1.f, crushRate / fsr);
        gainLin = dbToLin(v[kGain]);
        combFb = 0.7f + 0.27f * v[kReverbSize];
    }

    // ---- pitch and formants ------------------------------------------------------------------

    void addMarks() {
        for (;;) {
            const Mark& l = marks.last();
            bool voiced = tracker.voiced;
            float per = voiced ? clampf(tracker.period, sr / kMaxVoiceHz * 0.9f, static_cast<float>(pmax)) : defPeriod;
            float search = voiced ? 0.22f * per : 0;
            auto pred = l.t + static_cast<int64_t>(std::lround(per));
            if (pred + static_cast<int64_t>(search) + 1 > w - 1) return;
            int64_t t = pred;
            if (voiced) {
                // Snap to the strongest peak near the prediction, so that slices stay centred on
                // the glottal pulse. The bias keeps the mark from wandering on flat signals.
                auto r = static_cast<int64_t>(search);
                float best = -1e9f;
                for (int64_t i = -r; i <= r; i++) {
                    float x = low.at(pred + i);
                    float bias = 1 - 0.35f * std::fabs(static_cast<float>(i)) / (r + 1.f);
                    float score = x > 0 ? x * bias : x;
                    if (score > best) { best = score; t = pred + i; }
                }
            }
            marks.add({t, per, voiced});
        }
    }

    float outputPeriod(const Mark& k, float semitones) {
        const float* v = p.v;
        float vib = v[kVibratoDepth] > 0.01f ? v[kVibratoDepth] * std::sin(vibPhase) : 0.f;
        if (v[kRobotHz] >= 40) return sr / (v[kRobotHz] * semis(vib + semitones - v[kPitch]));
        if (!k.voiced) return k.period;
        float shift = semitones + vib;
        if (v[kAutotune] > 0.01f) {
            // Major scale in C, by far the most used one.
            static const int scale[] = {0, 2, 4, 5, 7, 9, 11, 12};
            float note = 69 + 12 * std::log2(sr / k.period / 440.f) + shift;
            float oct = std::floor(note / 12) * 12, rel = note - oct, near = 0, dist = 99;
            for (int s : scale) if (std::fabs(rel - s) < dist) { dist = std::fabs(rel - s); near = static_cast<float>(s); }
            shift += v[kAutotune] * (near - rel);
        }
        return k.period / semis(shift);
    }

    void synth(Shifter& s, float semitones, float formant, int64_t outPos) {
        const float whisper = p.v[kWhisper];
        const double limit = static_cast<double>(outPos) + maxHalf;
        while (s.next <= limit) {
            if (s.cursor < marks.n - Marker::kCap + 8) s.cursor = std::max<int64_t>(0, marks.n - Marker::kCap + 8);
            while (s.cursor + 1 < marks.n &&
                   std::fabs(static_cast<double>(marks.get(s.cursor + 1).t) - s.next) <=
                       std::fabs(static_cast<double>(marks.get(s.cursor).t) - s.next)) s.cursor++;
            const Mark& k = marks.get(s.cursor);
            float half = std::min(k.period, maxHalf * formant);       // in input samples
            float outHalf = half / formant;                          // in output samples
            float per = clampf(outputPeriod(k, semitones), sr / 1600.f, 3.f * pmax);
            double centre = static_cast<double>(k.t);
            float sign = 1;
            if (whisper > 0.01f && 0.5f * (s.rng.next() + 1) < whisper) {
                // Random polarity and spacing remove the pitch but leave the mouth shape: a whisper.
                sign = s.rng.next() < 0 ? -1.f : 1.f;
                per = sr * 0.0022f * (1 + 0.45f * s.rng.next());
                centre -= 0.5 * half * (s.rng.next() + 1);
            }
            float g = sign * std::sqrt(std::min(4.f, per / outHalf));
            auto i0 = static_cast<int64_t>(std::ceil(s.next - outHalf));
            auto i1 = static_cast<int64_t>(std::floor(s.next + outHalf));
            i0 = std::max(i0, outPos);
            double c = std::cos(kPi / outHalf), sn = std::sin(kPi / outHalf);
            double ph = kPi * (static_cast<double>(i0) - s.next) / outHalf;
            double re = std::cos(ph), im = std::sin(ph);
            double src = centre + (static_cast<double>(i0) - s.next) * formant;
            for (int64_t i = i0; i <= i1; i++) {
                s.out.at(i) += g * 0.5f * (1.f + static_cast<float>(re)) * in.lerp(src);
                src += formant;
                double t = re * c - im * sn;
                im = im * c + re * sn;
                re = t;
            }
            s.next += per;
        }
    }

    void shiftBlock(float* x, int n) {
        const float lm = p.v[kLayerMix];
        const float vibStep = 2 * kPi * p.v[kVibratoRate] / sr;
        for (int i = 0; i < n; i++) {
            in.at(w) = x[i];
            float l = trackLp.run(x[i]);
            low.at(w) = l;
            tracker.push(l);
            w++;
            vibPhase += vibStep;
            if (vibPhase > 2 * kPi) vibPhase -= 2 * kPi;
            if (++hopCount >= hop) { hopCount = 0; tracker.update(); }
            int64_t o = w - 1 - latency;
            if ((w & 15) == 0) addMarks();
            synth(main, p.v[kPitch], p.v[kFormant], o);
            float y = main.out.at(o);
            main.out.at(o) = 0;
            if (lm > 0.01f) {
                synth(layer, p.v[kPitch] + p.v[kLayerPitch], p.v[kLayerFormant], o);
                y = (y + lm * layer.out.at(o)) / (1 + 0.5f * lm);
                layer.out.at(o) = 0;
            } else {
                layer.next = std::max(layer.next, static_cast<double>(o));
            }
            // Keep the loudness of the original voice, whatever the shift did to it.
            float dry = in.at(o);
            envIn += envCoef * (dry * dry - envIn);
            envOut += envCoef * (y * y - envOut);
            if (envIn > 1e-7f && envOut > 1e-9f && (w & 31) == 0) {
                float target = clampf(std::sqrt(envIn / envOut), 0.25f, 4.f);
                level += 0.02f * (target - level);
            }
            x[i] = y * level;
        }
    }

    // ---- effects -----------------------------------------------------------------------------

    void gate(float* x, int n) {
        float thr = dbToLin(-62 + 30 * p.v[kGate]);
        float att = 1.f - std::exp(-1.f / (0.002f * sr)), rel = 1.f - std::exp(-1.f / (0.09f * sr));
        for (int i = 0; i < n; i++) {
            float a = std::fabs(x[i]);
            gateEnv += (a > gateEnv ? att : rel) * (a - gateEnv);
            float t = gateEnv > thr ? 1.f : (gateEnv / thr) * (gateEnv / thr);
            gateGain += (t > gateGain ? att : rel) * (t - gateGain);
            x[i] *= gateGain;
        }
    }

    void effects(float* x, int n) {
        const float* v = p.v;
        auto filter = [&](Biquad& b) { if (b.on) for (int i = 0; i < n; i++) x[i] = b.run(x[i]); };
        const float tau = 2 * kPi / sr;

        if (v[kRingMix] > 0.005f && v[kRingHz] > 1) {
            for (int i = 0; i < n; i++) {
                x[i] *= 1 - v[kRingMix] + v[kRingMix] * 1.4f * std::sin(ringPhase);
                ringPhase += tau * v[kRingHz];
                if (ringPhase > 2 * kPi) ringPhase -= 2 * kPi;
            }
        }
        if (v[kDrive] > 0.005f)
            for (int i = 0; i < n; i++) {
                float y = std::tanh(x[i] * driveGain + 0.12f * v[kDrive]) * driveComp;
                dcY = y - dcX + 0.997f * dcY; dcX = y;   // removes the offset the asymmetry adds
                x[i] = dcY;
            }
        if (v[kCrush] > 0.005f)
            for (int i = 0; i < n; i++) {
                crushCount += crushStep;
                if (crushCount >= 1) {
                    crushCount -= 1;
                    crushHold = std::round(clampf(x[i], -1, 1) * crushLevels) / crushLevels;
                }
                x[i] = crushHold;
            }
        filter(lowCut1); filter(lowCut2);
        if (v[kNoise] > 0.005f)
            for (int i = 0; i < n; i++) {
                float a = std::fabs(x[i]);
                noiseEnv += (a > noiseEnv ? 0.01f : 0.0003f * 48000 / sr) * (a - noiseEnv);
                x[i] += noise.next() * v[kNoise] * (0.35f * noiseEnv + 0.002f);
            }
        filter(highCut1); filter(highCut2);
        filter(bass); filter(mid); filter(treble);

        if (v[kTremoloDepth] > 0.005f)
            for (int i = 0; i < n; i++) {
                x[i] *= 1 - v[kTremoloDepth] * 0.5f * (1 + std::sin(tremPhase));
                tremPhase += tau * v[kTremoloRate];
                if (tremPhase > 2 * kPi) tremPhase -= 2 * kPi;
            }

        const bool cho = v[kChorus] > 0.005f, ech = v[kEchoMix] > 0.005f, rev = v[kReverbMix] > 0.005f;
        if (!cho && !ech && !rev) return;
        const int echoN = std::max(1, static_cast<int>(v[kEchoMs] * sr / 1000));
        for (int i = 0; i < n; i++, fxPos++) {
            float y = x[i];
            if (cho) {
                chorusBuf.at(fxPos) = y;
                float s = std::sin(chorusPhase), c = std::cos(chorusPhase);
                chorusPhase += tau * 0.8f;
                if (chorusPhase > 2 * kPi) chorusPhase -= 2 * kPi;
                float a = chorusBuf.lerp(static_cast<double>(fxPos) - sr * (0.018 + 0.005 * s));
                float b = chorusBuf.lerp(static_cast<double>(fxPos) - sr * (0.026 + 0.006 * c));
                y = (y + 0.7f * v[kChorus] * (a + b)) / (1 + 0.6f * v[kChorus]);
            }
            if (ech) {
                float e = echoBuf.at(fxPos - echoN);
                echoBuf.at(fxPos) = y + e * v[kEchoFeedback] + 1e-20f;
                y += e * v[kEchoMix];
            }
            if (rev) {
                float sum = 0;
                for (int k = 0; k < kCombs; k++) {
                    float& cell = comb[k].b[comb[k].p];
                    float o = cell;
                    combLp[k] += 0.65f * (o - combLp[k]);
                    cell = y + combLp[k] * combFb + 1e-20f;
                    if (++comb[k].p >= comb[k].b.size()) comb[k].p = 0;
                    sum += (k & 1) ? -o : o;
                }
                sum *= 0.28f;
                for (auto& a : ap) {
                    float& cell = a.b[a.p];
                    float o = cell;
                    cell = sum + 0.5f * o + 1e-20f;
                    sum = o - 0.5f * cell;
                    if (++a.p >= a.b.size()) a.p = 0;
                }
                y = y * (1 - 0.4f * v[kReverbMix]) + sum * v[kReverbMix];
            }
            x[i] = y;
        }
    }

    void run(float* x, int n) {
        for (int i = 0; i < n; i++) if (!std::isfinite(x[i])) x[i] = 0;
        if (p.v[kGate] > 0.005f) gate(x, n);
        if (shifting) shiftBlock(x, n);
        effects(x, n);
        for (int i = 0; i < n; i++) x[i] = softLimit(x[i] * gainLin);
    }

    template <typename Get, typename Put>
    void processAny(int frames, Get get, Put put) {
        const float inv = 1.f / ch;
        for (int off = 0; off < frames;) {
            int n = std::min(frames - off, 256);
            for (int i = 0; i < n; i++) {
                float s = 0;
                for (int c = 0; c < ch; c++) s += get((off + i) * ch + c);
                mono[i] = s * inv;
            }
            run(mono, n);
            for (int i = 0; i < n; i++)
                for (int c = 0; c < ch; c++) put((off + i) * ch + c, mono[i]);
            off += n;
        }
    }
};

VoiceEngine::VoiceEngine(int sampleRate, int channels) : d(new Impl(sampleRate, channels)) {}
VoiceEngine::~VoiceEngine() = default;

void VoiceEngine::setParams(const Params& p) { d->p = p; d->p.sanitize(); d->apply(); }
void VoiceEngine::reset() { d->reset(); }
int VoiceEngine::latencyFrames() const { return d->shifting ? d->latency : 0; }
int VoiceEngine::channels() const { return d->ch; }

void VoiceEngine::process(float* data, int frames) {
    d->processAny(frames, [&](int i) { return data[i]; }, [&](int i, float v) { data[i] = v; });
}
void VoiceEngine::process(int16_t* data, int frames) {
    d->processAny(frames, [&](int i) { return data[i] * (1.f / 32768.f); },
                  [&](int i, float v) { data[i] = static_cast<int16_t>(std::lrint(v * 32767.f)); });
}

float measurePitch(const int16_t* data, int frames, int sampleRate) {
    if (sampleRate < 4000 || sampleRate > 384000) return 0;
    Biquad lp;
    lp.lowpass(900, static_cast<float>(sampleRate));
    PitchTracker t;
    t.init(sampleRate);
    std::vector<float> found;
    const int hop = sampleRate / 100;
    for (int i = 0; i < frames; i++) {
        t.push(lp.run(data[i] * (1.f / 32768.f)));
        if (i % hop == hop - 1) { t.update(); if (t.voiced) found.push_back(sampleRate / t.period); }
    }
    if (found.size() < 30) return 0;   // less than 0.3 s of voice
    std::nth_element(found.begin(), found.begin() + found.size() / 2, found.end());
    return found[found.size() / 2];
}

}  // namespace vd
