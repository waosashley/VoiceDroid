#include "live.h"

#include <cstring>
#include <mutex>

namespace live {
namespace {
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

void Stream::process(void* data, int64_t bytes, Format format) {
    if (!data || bytes <= 0 || format == kUnsupported) return;
    if (!on.load(std::memory_order_relaxed)) { active_ = false; return; }
    if (!active_) { engine_.reset(); active_ = true; }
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
    if (format == kFloat) engine_.process(static_cast<float*>(target), frames);
    else engine_.process(static_cast<int16_t*>(target), frames);
    if (misaligned) std::memcpy(data, target, used);
    framesByPath[path_].fetch_add(frames, std::memory_order_relaxed);
}

}  // namespace live
