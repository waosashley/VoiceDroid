// PC tests for the voice engine: feeds it synthetic vowels and measures what comes out.
//   g++ -O2 -std=c++17 -Iapp/src/main/cpp tests/dsp/test_engine.cpp app/src/main/cpp/dsp/voice_engine.cpp -o /tmp/t && /tmp/t
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <vector>

#include "dsp/voice_engine.h"

using namespace vd;
using V = std::vector<float>;
static int failures = 0;
#define CHECK(c, ...) do { bool ok_ = (c); printf(ok_ ? "  ok   " : "  FAIL "); printf(__VA_ARGS__); puts(""); if (!ok_) failures++; } while (0)

// Glottal pulses through three resonances, roughly an "a", with a little natural pitch drift.
static V vowel(int sr, float f0, float secs, float fs = 1.f) {
    V x(static_cast<size_t>(sr * secs));
    const float F[3] = {700 * fs, 1220 * fs, 2600 * fs}, B[3] = {80, 100, 140}, G[3] = {1, .6f, .3f};
    double ph = 0; float y1[3] = {}, y2[3] = {};
    for (size_t i = 0; i < x.size(); i++) {
        ph += f0 * (1 + 0.01 * std::sin(2 * M_PI * 3.0 * i / sr)) / sr;
        float e = 0; if (ph >= 1) { ph -= 1; e = 1; }
        for (int k = 0; k < 3; k++) {
            float r = std::exp(-M_PI * B[k] / sr), c = 2 * r * std::cos(2 * M_PI * F[k] / sr);
            float y = e * G[k] + c * y1[k] - r * r * y2[k];
            y2[k] = y1[k]; y1[k] = y; x[i] += y;
        }
    }
    double s = 0; for (float v : x) s += v * v;
    float g = 0.12f / std::sqrt(s / x.size()); for (float& v : x) v *= g;
    return x;
}
static float rms(const V& x, size_t a, size_t b) { double s = 0; for (size_t i = a; i < b; i++) s += x[i] * x[i]; return std::sqrt(s / (b - a)); }

static float corrAt(const V& x, int sr, float hz) {   // periodicity at a given frequency, 0..1
    size_t a = x.size() / 2, n = sr / 5; int lag = std::lround(sr / hz);
    double s = 0, e = 1e-12, f = 1e-12;
    for (size_t i = a; i < a + n; i++) { s += x[i] * x[i + lag]; e += x[i] * x[i]; f += x[i + lag] * x[i + lag]; }
    return s / std::sqrt(e * f);
}
static float measureF0(const V& x, int sr) {
    float best = 0; std::vector<std::pair<float, float>> c;
    for (int lag = sr / 900; lag <= sr / 45; lag++) { float v = corrAt(x, sr, float(sr) / lag); c.push_back({float(sr) / lag, v}); best = std::max(best, v); }
    for (size_t i = 1; i + 1 < c.size(); i++) if (c[i].second > 0.96f * best && c[i].second >= c[i - 1].second && c[i].second >= c[i + 1].second) return c[i].first;
    return 0;
}
static float centroid(const V& x, int sr, float lo, float hi) {   // energy centre of a band
    size_t a = x.size() / 2, n = sr / 4; double num = 0, den = 1e-15;
    for (float f = lo; f <= hi; f += 10) {
        double re = 0, im = 0;
        for (size_t i = 0; i < n; i++) { double w = 0.5 - 0.5 * std::cos(2 * M_PI * i / n); re += w * x[a + i] * std::cos(2 * M_PI * f * i / sr); im += w * x[a + i] * std::sin(2 * M_PI * f * i / sr); }
        double e = re * re + im * im; num += f * e; den += e;
    }
    return num / den;
}
static V run(V x, int sr, const Params& p, int block = 480) {
    VoiceEngine e(sr, 1); e.setParams(p);
    for (size_t i = 0; i < x.size(); i += block) e.process(x.data() + i, std::min<int>(block, x.size() - i));
    return x;
}
static Params P(std::initializer_list<std::pair<int, float>> l) { Params p; for (auto& k : l) p.v[k.first] = k.second; return p; }

int main() {
    puts("The meter itself, on unprocessed vowels");
    for (float f0 : {90.f, 174.f, 260.f, 347.f, 463.f}) { float got = measureF0(vowel(48000, f0, 1.2f), 48000); CHECK(std::fabs(got / f0 - 1) < 0.03f, "%.0f Hz reads %.1f", f0, got); }

    puts("Pitch shift at every common sample rate");
    for (int sr : {8000, 16000, 44100, 48000, 96000})
        for (float f0 : {100.f, 180.f, 260.f, 347.f})   // 347: second harmonic on a formant, invites octave errors
            for (float st : {-7.f, 5.f, 10.f}) {
                float want = f0 * std::pow(2.f, st / 12), got = measureF0(run(vowel(sr, f0, 1.2f), sr, P({{kPitch, st}})), sr);
                CHECK(std::fabs(12 * std::log2(got / want)) < 0.6f, "%5d Hz voice %3.0f %+3.0f st -> %.1f (want %.1f)", sr, f0, st, got, want);
            }

    puts("Pitch and formants are independent");
    {
        int sr = 48000; V x = vowel(sr, 120, 1.2f); float c0 = centroid(x, sr, 300, 4500);
        V up = run(x, sr, P({{kPitch, 8}})); float c1 = centroid(up, sr, 300, 4500);
        CHECK(std::fabs(c1 / c0 - 1) < 0.12f, "+8 st keeps formants: %.0f -> %.0f Hz", c0, c1);
        V fo = run(x, sr, P({{kFormant, 1.25f}})); float c2 = centroid(fo, sr, 300, 4500);
        CHECK(c2 / c0 > 1.12f, "formant 1.25 moves them: %.0f -> %.0f Hz", c0, c2);
        CHECK(std::fabs(measureF0(fo, sr) / 120 - 1) < 0.03f, "formant 1.25 keeps pitch: %.1f Hz", measureF0(fo, sr));
        V dn = run(x, sr, P({{kFormant, 0.8f}})); CHECK(centroid(dn, sr, 300, 4500) / c0 < 0.9f, "formant 0.8 lowers them");
    }

    puts("Special voices");
    {
        int sr = 48000; V x = vowel(sr, 170, 1.2f);
        V r = run(x, sr, P({{kRobotHz, 110}})); CHECK(std::fabs(measureF0(r, sr) / 110 - 1) < 0.02f && corrAt(r, sr, 110) > 0.9f, "robot is locked at %.1f Hz", measureF0(r, sr));
        V wh = run(x, sr, P({{kWhisper, 1}})); float m = 0; for (float f = 80; f < 400; f += 2) m = std::max(m, corrAt(wh, sr, f));
        CHECK(m < 0.5f && rms(wh, sr / 2, sr) > 0.03f, "whisper has no pitch (periodicity %.2f)", m);
    }

    puts("Voice calibration");
    for (float f0 : {95.f, 210.f, 300.f}) {
        V x = vowel(44100, f0, 2.f); std::vector<int16_t> s(x.size()); for (size_t i = 0; i < x.size(); i++) s[i] = std::lrint(std::fmin(1.f, std::fmax(-1.f, x[i])) * 32767);
        float got = measurePitch(s.data(), s.size(), 44100); CHECK(std::fabs(got / f0 - 1) < 0.03f, "%.0f Hz voice measured as %.1f", f0, got);
    }
    { std::vector<int16_t> n(88200); srand(3); for (auto& v : n) v = rand() % 4000 - 2000; CHECK(measurePitch(n.data(), n.size(), 44100) == 0, "noise is not mistaken for a voice"); }

    puts("Loudness, limits and neutrality");
    {
        int sr = 48000; V x = vowel(sr, 150, 2.f);
        for (float st : {-10.f, 10.f}) { V y = run(x, sr, P({{kPitch, st}})); float d = 20 * std::log10(rms(y, sr, 2 * sr) / rms(x, sr, 2 * sr)); CHECK(std::fabs(d) < 2, "%+.0f st changes loudness by %.1f dB", st, d); }
        V n = run(x, sr, Params()); float worst = 0; for (size_t i = 0; i < x.size(); i++) if (std::fabs(x[i]) < 0.7f) worst = std::max(worst, std::fabs(n[i] - x[i]));
        CHECK(worst < 1e-6f, "neutral voice is untouched");
    }

    puts("Block size does not matter");
    {
        int sr = 16000; V x = vowel(sr, 150, 1); Params p = P({{kPitch, 4}, {kLayerMix, .5f}, {kLayerPitch, -12}, {kEchoMix, .4f}, {kReverbMix, .3f}});
        V a = run(x, sr, p, 160), b = run(x, sr, p, 37); float w = 0; for (size_t i = 0; i < a.size(); i++) w = std::max(w, std::fabs(a[i] - b[i]));
        CHECK(w < 1e-5f, "160 vs 37 frame blocks differ by %g", w);
    }

    puts("Fuzz: random settings and hostile input stay finite and in range");
    {
        srand(7); bool ok = true; auto u = [] { return rand() / float(RAND_MAX); };
        for (int it = 0; it < 150; it++) {
            int srs[] = {8000, 11025, 16000, 44100, 48000, 192000}; int sr = srs[rand() % 6], ch = 1 + rand() % 2;
            VoiceEngine e(sr, ch); V x(sr / 4 * ch);
            for (int k = 0; k < 4; k++) {
                Params p; for (float& v : p.v) v = (u() < 0.03f) ? NAN : (u() - .5f) * (u() < .3f ? 5000 : 4); e.setParams(p);
                for (float& s : x) { s = (u() - .5f) * (k == 1 ? 20 : 1) * (k == 2 ? 0 : 1); if (u() < 1e-4f) s = NAN; }
                for (size_t o = 0, F = x.size() / ch; o < F;) { int n = std::min<size_t>(1 + rand() % 900, F - o); e.process(x.data() + o * ch, n); o += n; }
                for (float s : x) ok &= std::isfinite(s) && std::fabs(s) <= 1.0001f;
            }
        }
        CHECK(ok, "150 random runs");
    }

    puts("Speed");
    {
        int sr = 48000; V x = vowel(sr, 150, 10); Params p = P({{kPitch, 4}, {kFormant, 1.2f}, {kLayerMix, .5f}, {kLayerPitch, -12}, {kDrive, .4f}, {kChorus, .5f}, {kEchoMix, .4f}, {kReverbMix, .3f}, {kBass, 5}, {kGate, .4f}});
        auto t = std::chrono::steady_clock::now(); run(x, sr, p);
        double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t).count();
        CHECK(ms < 1000, "10 s of audio in %.0f ms (%.1f%% of one core)", ms, ms / 100);
        VoiceEngine e(sr, 1); e.setParams(p); CHECK(e.latencyFrames() * 1000 / sr < 50, "latency %d ms", e.latencyFrames() * 1000 / sr);
    }
    printf("\n%s (%d failures)\n", failures ? "FAILED" : "ALL OK", failures);
    return failures != 0;
}
