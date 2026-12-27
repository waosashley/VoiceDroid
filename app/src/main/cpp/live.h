// The voice currently chosen by the user, shared by every microphone stream of this process.
#pragma once

#include <atomic>
#include <cstdint>
#include <vector>

#include "dsp/voice_engine.h"

namespace live {

enum Format { kUnsupported = 0, kPcm16 = 2, kFloat = 4 };   // same values as android.media.AudioFormat

enum Path { kJava = 0, kAAudio, kOpenSL, kPathCount };
extern std::atomic<int64_t> framesByPath[kPathCount];

void configure(bool enabled, const vd::Params& params);

// One per microphone stream. Not thread-safe: a stream is only ever read from one thread at a time.
class Stream {
public:
    Stream(int sampleRate, int channels, Path path) : engine_(sampleRate, channels), path_(path) {}
    void process(void* data, int64_t bytes, Format format);

private:
    vd::VoiceEngine engine_;
    Path path_;
    uint32_t seen_ = 0;
    bool active_ = false;
    std::vector<uint8_t> aligned_;
};

}  // namespace live
