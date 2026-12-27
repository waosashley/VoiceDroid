// VoiceDroid voice engine. Plain C++17, no Android dependencies, so it can be tested on a PC.
#pragma once

#include <cstdint>
#include <memory>
#include <vector>

namespace vd {

// KEEP IN SYNC with Param in VoiceParams.kt. New parameters go at the end: the index is part of
// the share-code format.
enum Param : int {
    kPitch = 0,       // semitones, -24..24
    kFormant,         // vocal tract scale, 0.6..1.8 (higher = smaller head)
    kRobotHz,         // 0 = off, else the fixed pitch of the voice
    kAutotune,        // 0..1
    kWhisper,         // 0..1
    kVibratoDepth,    // semitones, 0..4
    kVibratoRate,     // Hz
    kLayerMix,        // 0..1, a second voice on top of the first
    kLayerPitch,      // semitones
    kLayerFormant,    // 0.6..1.8
    kBass,            // dB
    kMid,             // dB
    kTreble,          // dB
    kLowCut,          // Hz, 0 = off
    kHighCut,         // Hz, 0 = off
    kDrive,           // 0..1
    kCrush,           // 0..1
    kRingHz,          // Hz
    kRingMix,         // 0..1
    kTremoloRate,     // Hz
    kTremoloDepth,    // 0..1
    kChorus,          // 0..1
    kEchoMs,          // ms
    kEchoFeedback,    // 0..0.85
    kEchoMix,         // 0..1
    kReverbSize,      // 0..1
    kReverbMix,       // 0..1
    kNoise,           // 0..1, radio static that follows the voice
    kGain,            // dB
    kGate,            // 0..1, background noise gate
    kParamCount
};

struct Params {
    float v[kParamCount];
    Params();                 // neutral voice
    void sanitize();          // clamps every value; NaN becomes neutral
};

class VoiceEngine {
public:
    VoiceEngine(int sampleRate, int channels);
    ~VoiceEngine();
    VoiceEngine(const VoiceEngine&) = delete;
    VoiceEngine& operator=(const VoiceEngine&) = delete;

    void setParams(const Params& p);
    void reset();

    // Interleaved audio, processed in place. Never allocates, so it is safe on audio threads.
    void process(float* data, int frames);
    void process(int16_t* data, int frames);

    int latencyFrames() const;   // 0 when the current voice does not touch pitch or formants
    int channels() const;

private:
    struct Impl;
    std::unique_ptr<Impl> d;
};

// Typical pitch (Hz) of a recorded voice, or 0 if there is not enough speech in it.
float measurePitch(const int16_t* data, int frames, int sampleRate);

}  // namespace vd
