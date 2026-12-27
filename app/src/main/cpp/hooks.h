#pragma once

namespace hooks {
enum : int { kFramework = 1, kAAudioCallback = 2, kAAudioRead = 4, kOpenSL = 8 };
// Hooks the native microphone APIs of this process. Returns which ones worked (bits above).
int install();
}  // namespace hooks
