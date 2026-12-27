// Native microphone hooks: AAudio (also used by Oboe) and OpenSL ES.
// Apps that record through android.media.AudioRecord are handled in HookEntry.kt instead.
//
// This code only touches audio that the app itself is receiving from the microphone, inside that
// app's own process. Nothing is stored or sent anywhere.

#include "hooks.h"

#include <SLES/OpenSLES.h>
#include <SLES/OpenSLES_Android.h>
#include <aaudio/AAudio.h>
#include <android/log.h>
#include <dlfcn.h>

#include <cstring>
#include <deque>
#include <map>
#include <memory>
#include <mutex>
#include <vector>

#include "live.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "VoiceDroid", __VA_ARGS__)

namespace {

// ---- Interface offered by LSPosed / Vector to native modules (assets/native_init) -------------
using HookFn = int (*)(void* func, void* replace, void** backup);
using UnhookFn = int (*)(void* func);
using OnLoaded = void (*)(const char* name, void* handle);
struct NativeAPIEntries {
    uint32_t version;
    HookFn hookFunc;
    UnhookFn unhookFunc;
};
HookFn gHook = nullptr;

std::mutex gMutex;   // guards the maps below; held only for lookups

// ---- AAudio -----------------------------------------------------------------------------------
struct AStream {
    live::Stream dsp;
    live::Format format;
    int bytesPerFrame;
    std::vector<uint8_t> copy;
    AStream(int sr, int ch, live::Format f)
        : dsp(sr, ch, live::kAAudio), format(f), bytesPerFrame(ch * (f == live::kFloat ? 4 : 2)) {}
};
std::map<AAudioStream*, std::shared_ptr<AStream>> gAStreams;

std::shared_ptr<AStream> streamFor(AAudioStream* s) {
    std::lock_guard<std::mutex> l(gMutex);
    auto it = gAStreams.find(s);
    if (it != gAStreams.end()) return it->second;
    std::shared_ptr<AStream> r;   // null = nothing to do with this stream
    if (AAudioStream_getDirection(s) == AAUDIO_DIRECTION_INPUT) {
        aaudio_format_t f = AAudioStream_getFormat(s);
        live::Format fmt = f == AAUDIO_FORMAT_PCM_FLOAT ? live::kFloat
                         : f == AAUDIO_FORMAT_PCM_I16   ? live::kPcm16 : live::kUnsupported;
        if (fmt != live::kUnsupported)
            r = std::make_shared<AStream>(AAudioStream_getSampleRate(s), AAudioStream_getChannelCount(s), fmt);
    }
    gAStreams[s] = r;
    return r;
}

struct ACallback { AAudioStream_dataCallback fn; void* user; };

aaudio_data_callback_result_t onAAudioData(AAudioStream* s, void* ctx, void* data, int32_t frames) {
    auto* cb = static_cast<ACallback*>(ctx);
    if (auto st = streamFor(s); st && data && frames > 0) {
        // Work on a copy: the system may hand out microphone memory that is mapped read-only.
        size_t n = static_cast<size_t>(frames) * st->bytesPerFrame;
        if (st->copy.size() < n) st->copy.resize(n);
        std::memcpy(st->copy.data(), data, n);
        st->dsp.process(st->copy.data(), static_cast<int64_t>(n), st->format);
        return cb->fn(s, cb->user, st->copy.data(), frames);
    }
    return cb->fn(s, cb->user, data, frames);
}

void (*origSetDataCallback)(AAudioStreamBuilder*, AAudioStream_dataCallback, void*);
void mySetDataCallback(AAudioStreamBuilder* b, AAudioStream_dataCallback fn, void* user) {
    if (!fn) return origSetDataCallback(b, fn, user);
    // Lives as long as the process: a builder can open any number of streams, at any time.
    origSetDataCallback(b, onAAudioData, new ACallback{fn, user});
}

aaudio_result_t (*origRead)(AAudioStream*, void*, int32_t, int64_t);
aaudio_result_t myRead(AAudioStream* s, void* buf, int32_t frames, int64_t timeout) {
    aaudio_result_t r = origRead(s, buf, frames, timeout);
    if (r > 0)
        if (auto st = streamFor(s)) st->dsp.process(buf, static_cast<int64_t>(r) * st->bytesPerFrame, st->format);
    return r;
}

aaudio_result_t (*origClose)(AAudioStream*);
aaudio_result_t myClose(AAudioStream* s) {
    std::shared_ptr<AStream> keep;   // freed after the stream has really stopped
    {
        std::lock_guard<std::mutex> l(gMutex);
        auto it = gAStreams.find(s);
        if (it != gAStreams.end()) { keep = it->second; gAStreams.erase(it); }
    }
    return origClose(s);
}

// ---- OpenSL ES --------------------------------------------------------------------------------
// OpenSL objects start with a pointer to a table of functions. Only slCreateEngine is hooked; from
// there on, each object of interest gets a copy of its table with a few entries replaced.

template <typename T>
struct Patched { T table; const T* original; };

template <typename T, typename Edit>
void patch(const T* const* self, Edit edit) {
    static std::map<const T*, Patched<T>*> done;
    std::lock_guard<std::mutex> l(gMutex);
    const T* now = *self;
    for (auto& d : done) if (&d.second->table == now) return;
    Patched<T>*& p = done[now];
    if (!p) { p = new Patched<T>{*now, now}; edit(p->table); }
    *const_cast<const T**>(self) = &p->table;
}
template <typename T>
const T* original(const T* const* self) { return reinterpret_cast<const Patched<T>*>(*self)->original; }

bool sameId(SLInterfaceID a, SLInterfaceID b) { return a == b || (a && b && !std::memcmp(a, b, sizeof(*a))); }

struct SlFormat { int rate = 0, channels = 0; live::Format format = live::kUnsupported; };
std::map<SLObjectItf, SlFormat> gRecorders;

struct SlQueue {
    live::Stream dsp;
    live::Format format;
    SLObjectItf owner;
    std::mutex m;
    std::deque<std::pair<void*, SLuint32>> pending;
    slAndroidSimpleBufferQueueCallback fn = nullptr;
    void* user = nullptr;
    SlQueue(const SlFormat& f, SLObjectItf o) : dsp(f.rate, f.channels, live::kOpenSL), format(f.format), owner(o) {}
};
std::map<SLAndroidSimpleBufferQueueItf, std::shared_ptr<SlQueue>> gQueues;

std::shared_ptr<SlQueue> queueFor(SLAndroidSimpleBufferQueueItf q) {
    std::lock_guard<std::mutex> l(gMutex);
    auto it = gQueues.find(q);
    return it == gQueues.end() ? nullptr : it->second;
}

void SLAPIENTRY onSlBuffer(SLAndroidSimpleBufferQueueItf q, void*) {
    auto s = queueFor(q);
    if (!s) return;
    std::pair<void*, SLuint32> b{nullptr, 0};
    slAndroidSimpleBufferQueueCallback fn;
    void* user;
    {
        std::lock_guard<std::mutex> l(s->m);
        if (!s->pending.empty()) { b = s->pending.front(); s->pending.pop_front(); }
        fn = s->fn; user = s->user;
    }
    s->dsp.process(b.first, b.second, s->format);
    if (fn) fn(q, user);
}

SLresult myEnqueue(SLAndroidSimpleBufferQueueItf q, const void* buf, SLuint32 size) {
    auto s = queueFor(q);
    if (!s) return original(q)->Enqueue(q, buf, size);
    { std::lock_guard<std::mutex> l(s->m); s->pending.emplace_back(const_cast<void*>(buf), size); }
    SLresult r = original(q)->Enqueue(q, buf, size);
    if (r != SL_RESULT_SUCCESS) { std::lock_guard<std::mutex> l(s->m); if (!s->pending.empty()) s->pending.pop_back(); }
    return r;
}
SLresult myClear(SLAndroidSimpleBufferQueueItf q) {
    SLresult r = original(q)->Clear(q);
    if (auto s = queueFor(q)) { std::lock_guard<std::mutex> l(s->m); s->pending.clear(); }
    return r;
}
SLresult myRegister(SLAndroidSimpleBufferQueueItf q, slAndroidSimpleBufferQueueCallback fn, void* user) {
    auto s = queueFor(q);
    if (!s) return original(q)->RegisterCallback(q, fn, user);
    { std::lock_guard<std::mutex> l(s->m); s->fn = fn; s->user = user; }
    SLresult r = original(q)->RegisterCallback(q, fn ? onSlBuffer : nullptr, nullptr);
    return r;
}

void patchObject(SLObjectItf o);

SLresult myCreateAudioRecorder(SLEngineItf self, SLObjectItf* out, SLDataSource* src, SLDataSink* sink,
                               SLuint32 n, const SLInterfaceID* ids, const SLboolean* req) {
    SLresult r = original(self)->CreateAudioRecorder(self, out, src, sink, n, ids, req);
    if (r != SL_RESULT_SUCCESS || !out || !*out || !sink || !sink->pFormat) return r;
    auto* pcm = static_cast<SLDataFormat_PCM*>(sink->pFormat);
    SlFormat f;
    f.rate = static_cast<int>(pcm->samplesPerSec / 1000);   // OpenSL uses milliHertz
    f.channels = static_cast<int>(pcm->numChannels);
    if (pcm->formatType == SL_DATAFORMAT_PCM) {
        if (pcm->bitsPerSample == 16) f.format = live::kPcm16;
    } else if (pcm->formatType == SL_ANDROID_DATAFORMAT_PCM_EX) {
        auto* ex = static_cast<SLAndroidDataFormat_PCM_EX*>(sink->pFormat);
        if (ex->representation == SL_ANDROID_PCM_REPRESENTATION_FLOAT && ex->bitsPerSample == 32) f.format = live::kFloat;
        else if (ex->representation == SL_ANDROID_PCM_REPRESENTATION_SIGNED_INT && ex->bitsPerSample == 16) f.format = live::kPcm16;
    }
    if (f.format == live::kUnsupported || f.rate < 4000 || f.channels < 1) return r;
    { std::lock_guard<std::mutex> l(gMutex); gRecorders[*out] = f; }
    patchObject(*out);
    return r;
}

SLresult myGetInterface(SLObjectItf self, const SLInterfaceID iid, void* out) {
    SLresult r = original(self)->GetInterface(self, iid, out);
    if (r != SL_RESULT_SUCCESS || !out) return r;
    if (sameId(iid, SL_IID_ENGINE)) {
        patch(*static_cast<SLEngineItf*>(out), [](SLEngineItf_& t) { t.CreateAudioRecorder = myCreateAudioRecorder; });
    } else if (sameId(iid, SL_IID_ANDROIDSIMPLEBUFFERQUEUE)) {
        auto q = *static_cast<SLAndroidSimpleBufferQueueItf*>(out);
        {
            std::lock_guard<std::mutex> l(gMutex);
            auto it = gRecorders.find(self);
            if (it == gRecorders.end()) return r;   // a player: leave it alone
            if (!gQueues.count(q)) gQueues[q] = std::make_shared<SlQueue>(it->second, self);
        }
        patch(q, [](SLAndroidSimpleBufferQueueItf_& t) {
            t.Enqueue = myEnqueue; t.Clear = myClear; t.RegisterCallback = myRegister;
        });
    }
    return r;
}

void myDestroy(SLObjectItf self) {
    original(self)->Destroy(self);   // waits for running callbacks
    std::lock_guard<std::mutex> l(gMutex);
    gRecorders.erase(self);
    for (auto it = gQueues.begin(); it != gQueues.end();)
        it = it->second->owner == self ? gQueues.erase(it) : std::next(it);
}

void patchObject(SLObjectItf o) {
    patch(o, [](SLObjectItf_& t) { t.GetInterface = myGetInterface; t.Destroy = myDestroy; });
}

SLresult (*origCreateEngine)(SLObjectItf*, SLuint32, const SLEngineOption*, SLuint32, const SLInterfaceID*, const SLboolean*);
SLresult myCreateEngine(SLObjectItf* out, SLuint32 no, const SLEngineOption* o, SLuint32 ni, const SLInterfaceID* ids, const SLboolean* req) {
    SLresult r = origCreateEngine(out, no, o, ni, ids, req);
    if (r == SL_RESULT_SUCCESS && out && *out) patchObject(*out);
    return r;
}

template <typename F>
bool hook(void* lib, const char* name, F replacement, F* backup) {
    void* target = lib ? dlsym(lib, name) : nullptr;
    bool ok = target && gHook(target, reinterpret_cast<void*>(replacement), reinterpret_cast<void**>(backup)) == 0 && *backup;
    if (!ok) LOGI("could not hook %s", name);
    return ok;
}

}  // namespace

// Called by the framework right after this library is loaded inside a hooked app.
extern "C" __attribute__((visibility("default"))) OnLoaded native_init(const NativeAPIEntries* api) {
    if (api) gHook = api->hookFunc;
    return nullptr;
}

int hooks::install() {
    static int result = -1;
    if (result >= 0) return result;
    result = 0;
    if (!gHook) return result;
    result |= kFramework;
    void* aaudio = dlopen("libaaudio.so", RTLD_NOW);
    // Without the close hook, a later stream could reuse the address of a dead one.
    if (hook(aaudio, "AAudioStream_close", myClose, &origClose)) {
        if (hook(aaudio, "AAudioStreamBuilder_setDataCallback", mySetDataCallback, &origSetDataCallback)) result |= kAAudioCallback;
        if (hook(aaudio, "AAudioStream_read", myRead, &origRead)) result |= kAAudioRead;
    }
    if (hook(dlopen("libOpenSLES.so", RTLD_NOW), "slCreateEngine", myCreateEngine, &origCreateEngine)) result |= kOpenSL;
    LOGI("native hooks: 0x%x", result);
    return result;
}
