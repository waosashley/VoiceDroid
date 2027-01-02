// The voice currently chosen by the user, shared by every microphone stream of this process.
#pragma once

#include <atomic>
#include <cstdint>
#include <memory>
#include <vector>

#include "dsp/voice_engine.h"

namespace live {

enum Format { kUnsupported = 0, kPcm16 = 2, kFloat = 4 };   // same values as android.media.AudioFormat

enum Path { kJava = 0, kAAudio, kOpenSL, kPathCount };
extern std::atomic<int64_t> framesByPath[kPathCount];

void configure(bool enabled, const vd::Params& params);

// Soundboard: mixes a clip (raw 16-bit mono, kSoundRate) into every microphone stream that is being
// read right now. A new clip replaces the previous one. Returns false if the file cannot be used.
constexpr int kSoundRate = 48000;
bool playSound(const char* path, float gain);
void stopSound();

struct Sound;

// One per microphone stream. Not thread-safe: a stream is only ever read from one thread at a time.
class Stream {
public:
    Stream(int sampleRate, int channels, Path path);
    void process(void* data, int64_t bytes, Format format);

private:
    vd::VoiceEngine engine_;
    Path path_;
    uint32_t seen_ = 0;
    bool active_ = false;
    std::vector<uint8_t> aligned_;

    // Each stream keeps its own place in the clip, so several recorders do not steal from each other.
    void updateSound();
    template <typename T> void mix(T* data, int frames);
    std::shared_ptr<const Sound> sound_;
    uint32_t soundSeen_;
    int rate_;
    size_t soundPos_ = 0;
    double soundFrac_ = 1;
    float before_ = 0, after_ = 0;
    float lp_[2][2] = {};
    float b0_, b1_, b2_, a1_, a2_;
};

}  // namespace live
