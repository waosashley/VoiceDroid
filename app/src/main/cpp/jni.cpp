#include <jni.h>

#include <algorithm>
#include <memory>

#include "dsp/voice_engine.h"
#include "hooks.h"
#include "live.h"

#define JNI(ret, name) extern "C" JNIEXPORT ret JNICALL Java_io_github_waosashley_voicedroid_audio_NativeDsp_##name

namespace {
vd::Params readParams(JNIEnv* env, jfloatArray a) {
    vd::Params p;
    if (a) env->GetFloatArrayRegion(a, 0, std::min<jsize>(env->GetArrayLength(a), vd::kParamCount), p.v);
    p.sanitize();
    return p;
}
live::Stream* stream(jlong h) { return reinterpret_cast<live::Stream*>(h); }
vd::VoiceEngine* engine(jlong h) { return reinterpret_cast<vd::VoiceEngine*>(h); }
}  // namespace

// ---- Inside hooked apps -----------------------------------------------------------------------
JNI(jint, installHooks)(JNIEnv*, jclass) { return hooks::install(); }

JNI(void, configure)(JNIEnv* env, jclass, jboolean on, jfloatArray params) { live::configure(on, readParams(env, params)); }

JNI(jboolean, playSound)(JNIEnv* env, jclass, jstring path, jfloat gain) {
    const char* p = path ? env->GetStringUTFChars(path, nullptr) : nullptr;
    if (!p) return JNI_FALSE;
    bool ok = live::playSound(p, gain);
    env->ReleaseStringUTFChars(path, p);
    return ok;
}
JNI(void, stopSound)(JNIEnv*, jclass) { live::stopSound(); }

JNI(jlong, framesProcessed)(JNIEnv*, jclass, jint path) {
    return path >= 0 && path < live::kPathCount ? live::framesByPath[path].load() : 0;
}

JNI(jlong, streamCreate)(JNIEnv*, jclass, jint rate, jint channels) {
    return reinterpret_cast<jlong>(new live::Stream(rate, channels, live::kJava));
}
JNI(void, streamDestroy)(JNIEnv*, jclass, jlong h) { delete stream(h); }

// Offsets and sizes are in bytes. `array` is a byte[], short[] or float[].
JNI(void, streamProcessArray)(JNIEnv* env, jclass, jlong h, jobject array, jint arrayBytes, jint offset, jint size, jint format) {
    if (!h || !array || offset < 0 || size <= 0 || offset > arrayBytes - size) return;
    auto arr = static_cast<jarray>(array);
    void* p = env->GetPrimitiveArrayCritical(arr, nullptr);
    if (!p) return;
    stream(h)->process(static_cast<uint8_t*>(p) + offset, size, static_cast<live::Format>(format));
    env->ReleasePrimitiveArrayCritical(arr, p, 0);
}
JNI(void, streamProcessBuffer)(JNIEnv* env, jclass, jlong h, jobject buffer, jint size, jint format) {
    void* p = h && buffer ? env->GetDirectBufferAddress(buffer) : nullptr;
    if (p && size > 0 && size <= env->GetDirectBufferCapacity(buffer)) stream(h)->process(p, size, static_cast<live::Format>(format));
}

// ---- Inside the VoiceDroid app: previews and studio -------------------------------------------
JNI(jlong, engineCreate)(JNIEnv*, jclass, jint rate) { return reinterpret_cast<jlong>(new vd::VoiceEngine(rate, 1)); }
JNI(void, engineDestroy)(JNIEnv*, jclass, jlong h) { delete engine(h); }
JNI(void, engineParams)(JNIEnv* env, jclass, jlong h, jfloatArray params) { if (h) engine(h)->setParams(readParams(env, params)); }
JNI(void, engineProcess)(JNIEnv* env, jclass, jlong h, jshortArray data, jint frames) {
    if (!h || !data || frames <= 0 || frames > env->GetArrayLength(data)) return;
    jshort* p = env->GetShortArrayElements(data, nullptr);
    if (!p) return;
    engine(h)->process(p, frames);
    env->ReleaseShortArrayElements(data, p, 0);
}
JNI(jfloat, measurePitch)(JNIEnv* env, jclass, jshortArray data, jint frames, jint rate) {
    if (!data || frames <= 0 || frames > env->GetArrayLength(data)) return 0;
    jshort* p = env->GetShortArrayElements(data, nullptr);
    if (!p) return 0;
    float r = vd::measurePitch(p, frames, rate);
    env->ReleaseShortArrayElements(data, p, JNI_ABORT);
    return r;
}
