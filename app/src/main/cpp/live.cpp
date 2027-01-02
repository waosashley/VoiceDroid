#include "live.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <mutex>

namespace live {

using Clock = std::chrono::steady_clock;
struct Sound {
    std::vector<int16_t> pcm;
    float gain;
    Clock::time_point start;
};

namespace {
std::mutex soundMutex;
std::shared_ptr<const Sound> sound;
std::atomic<uint32_t> soundSeq{0};
constexpr long kMaxSoundBytes = 61L * kSoundRate * 2;
std::mutex mutex;
vd::Params current;
std::atomic<bool> on{false};
std::atomic<uint32_t> version{1};
}  // namespace

std::atomic<int64_t> framesByPath[kPathCount];

void configure(bool enabled, const vd::Params& params) {
    {
        std::lock_guard<std::mutex> l(mutex);
        current = params;
    }
    version.fetch_add(1);
    on.store(enabled);
}

bool playSound(const char* path, float gain) {
    auto s = std::make_shared<Sound>();
    FILE* f = std::fopen(path, "rb");
    if (!f) return false;
    std::fseek(f, 0, SEEK_END);
    long size = std::ftell(f);
    std::rewind(f);
    bool ok = size > 1 && size <= kMaxSoundBytes;
    if (ok) {
        s->pcm.resize(static_cast<size_t>(size) / 2);
        ok = std::fread(s->pcm.data(), 2, s->pcm.size(), f) == s->pcm.size();
    }
    std::fclose(f);
    if (!ok) return false;
    s->gain = std::isfinite(gain) ? std::clamp(gain, 0.f, 2.f) : 1.f;
    s->start = Clock::now();
    {
        std::lock_guard<std::mutex> l(soundMutex);
        sound = s;
    }
    soundSeq.fetch_add(1);
    return true;
}

void stopSound() {
    {
        std::lock_guard<std::mutex> l(soundMutex);
        sound.reset();
    }
    soundSeq.fetch_add(1);
}

Stream::Stream(int sampleRate, int channels, Path path)
    : engine_(sampleRate, channels), path_(path), soundSeen_(soundSeq.load() - 1), rate_(std::max(4000, sampleRate)) {
    // Keeps clips from hissing on 8 and 16 kHz calls.
    float w = 2 * 3.14159265f * std::min(0.42f * rate_, 0.42f * kSoundRate) / kSoundRate;
    float c = std::cos(w), al = std::sin(w) / 1.41421356f, a0 = 1 + al;
    b0_ = b2_ = (1 - c) / 2 / a0; b1_ = (1 - c) / a0; a1_ = -2 * c / a0; a2_ = (1 - al) / a0;
}

void Stream::updateSound() {
    uint32_t seq = soundSeq.load();
    if (seq == soundSeen_ || !soundMutex.try_lock()) return;
    sound_ = sound;
    soundMutex.unlock();
    soundSeen_ = seq;
    // Pressed while nobody was listening: do not surprise the next recording with it.
    if (sound_ && Clock::now() - sound_->start > std::chrono::seconds(1)) sound_.reset();
    soundPos_ = 0; soundFrac_ = 1; before_ = after_ = 0;
    std::memset(lp_, 0, sizeof(lp_));
}

template <typename T>
void Stream::mix(T* data, int frames) {
    constexpr bool isFloat = sizeof(T) == 4;
    const int ch = engine_.channels();
    const double step = static_cast<double>(kSoundRate) / rate_;
    const auto& pcm = sound_->pcm;
    for (int i = 0; i < frames; i++) {
        while (soundFrac_ >= 1) {
            if (soundPos_ >= pcm.size()) { sound_.reset(); return; }
            float x = pcm[soundPos_++] * (1.f / 32768.f);
            for (auto& z : lp_) { float y = b0_ * x + z[0]; z[0] = b1_ * x - a1_ * y + z[1]; z[1] = b2_ * x - a2_ * y; x = y; }
            before_ = after_; after_ = x;
            soundFrac_ -= 1;
        }
        float add = sound_->gain * (before_ + static_cast<float>(soundFrac_) * (after_ - before_));
        soundFrac_ += step;
        for (int c = 0; c < ch; c++) {
            T& d = data[i * ch + c];
            float v = (isFloat ? static_cast<float>(d) : static_cast<float>(d) / 32768.f) + add;
            float a = std::fabs(v);
            if (a > 0.7f) v = std::copysign(0.7f + 0.3f * std::tanh((a - 0.7f) / 0.3f), v);
            d = isFloat ? static_cast<T>(v) : static_cast<T>(std::lrint(v * 32767.f));
        }
    }
}

void Stream::process(void* data, int64_t bytes, Format format) {
    if (!data || bytes <= 0 || format == kUnsupported) return;
    updateSound();
    const bool voice = on.load(std::memory_order_relaxed);
    if (voice && !active_) engine_.reset();
    active_ = voice;
    if (!voice && !sound_) return;
    uint32_t v = version.load();
    // try_lock: an audio thread must never wait. If it fails, the next block picks the change up.
    if (v != seen_ && mutex.try_lock()) {
        engine_.setParams(current);
        mutex.unlock();
        seen_ = v;
    }
    const int sampleSize = format == kFloat ? 4 : 2;
    const int frames = static_cast<int>(bytes / (sampleSize * engine_.channels()));
    if (frames <= 0) return;

    void* target = data;
    const size_t used = static_cast<size_t>(frames) * sampleSize * engine_.channels();
    const bool misaligned = reinterpret_cast<uintptr_t>(data) % sampleSize != 0;   // odd byte[] offset
    if (misaligned) {
        if (aligned_.size() < used) aligned_.resize(used);
        std::memcpy(aligned_.data(), data, used);
        target = aligned_.data();
    }
    if (format == kFloat) {
        if (voice) engine_.process(static_cast<float*>(target), frames);
        if (sound_) mix(static_cast<float*>(target), frames);
    } else {
        if (voice) engine_.process(static_cast<int16_t*>(target), frames);
        if (sound_) mix(static_cast<int16_t*>(target), frames);
    }
    if (misaligned) std::memcpy(data, target, used);
    framesByPath[path_].fetch_add(frames, std::memory_order_relaxed);
}

}  // namespace live
