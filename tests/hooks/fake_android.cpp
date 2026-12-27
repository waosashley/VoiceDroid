// Minimal stand-ins for libaaudio.so and libOpenSLES.so. Every public function jumps through a slot,
// so that the test can "inline hook" it the way Dobby does on a real phone.
#include <SLES/OpenSLES.h>
#include <SLES/OpenSLES_Android.h>
#include <aaudio/AAudio.h>
#include <sys/mman.h>
#include <cmath>
#include <cstring>
#include <deque>
#include <map>
#define EXPORT extern "C" __attribute__((visibility("default")))

static std::map<void*, void**>& slots() { static std::map<void*, void**> s; return s; }
EXPORT int fakeInlineHook(void* target, void* repl, void** backup) {
    auto it = slots().find(target); if (it == slots().end()) return -1;
    *backup = *it->second; *it->second = repl; return 0;
}
static float tone(int64_t i) { return 0.3f * std::sin(2 * M_PI * 200 * i / 48000.0); }

// ---- AAudio
struct AAudioStreamStruct { bool input; aaudio_format_t fmt; AAudioStream_dataCallback cb; void* user; int64_t pos; };
struct AAudioStreamBuilderStruct { AAudioStream_dataCallback cb; void* user; };
EXPORT aaudio_direction_t AAudioStream_getDirection(AAudioStream* s) { return s->input ? AAUDIO_DIRECTION_INPUT : AAUDIO_DIRECTION_OUTPUT; }
EXPORT aaudio_format_t AAudioStream_getFormat(AAudioStream* s) { return s->fmt; }
EXPORT int32_t AAudioStream_getSampleRate(AAudioStream*) { return 48000; }
EXPORT int32_t AAudioStream_getChannelCount(AAudioStream*) { return 1; }
static void setCb(AAudioStreamBuilder* b, AAudioStream_dataCallback f, void* u) { b->cb = f; b->user = u; }
static void (*sSet)(AAudioStreamBuilder*, AAudioStream_dataCallback, void*) = setCb;
EXPORT void AAudioStreamBuilder_setDataCallback(AAudioStreamBuilder* b, AAudioStream_dataCallback f, void* u) { sSet(b, f, u); }
static aaudio_result_t rd(AAudioStream* s, void* b, int32_t n, int64_t) { for (int i = 0; i < n; i++) ((float*)b)[i] = tone(s->pos++); return n; }
static aaudio_result_t (*sRead)(AAudioStream*, void*, int32_t, int64_t) = rd;
EXPORT aaudio_result_t AAudioStream_read(AAudioStream* s, void* b, int32_t n, int64_t t) { return sRead(s, b, n, t); }
static aaudio_result_t cl(AAudioStream* s) { delete s; return 0; }
static aaudio_result_t (*sClose)(AAudioStream*) = cl;
EXPORT aaudio_result_t AAudioStream_close(AAudioStream* s) { return sClose(s); }
EXPORT AAudioStreamBuilder* fakeBuilder() { return new AAudioStreamBuilder{}; }
EXPORT AAudioStream* fakeOpen(AAudioStreamBuilder* b, bool input) { return new AAudioStream{input, AAUDIO_FORMAT_PCM_FLOAT, b->cb, b->user, 0}; }
EXPORT void fakePump(AAudioStream* s, int frames) {   // delivers audio in memory mapped read-only
    auto* m = (float*)mmap(nullptr, 65536, PROT_READ | PROT_WRITE, MAP_ANONYMOUS | MAP_PRIVATE, -1, 0);
    for (int i = 0; i < frames; i++) m[i] = tone(s->pos++);
    if (s->input) mprotect(m, 65536, PROT_READ);
    s->cb(s, s->user, m, frames);
    munmap(m, 65536);
}

// ---- OpenSL ES
static const struct SLInterfaceID_ idE = {1, 2, 3, 4, {5}}, idQ = {9, 8, 7, 6, {5}};
EXPORT const SLInterfaceID SL_IID_ENGINE = &idE;
EXPORT const SLInterfaceID SL_IID_ANDROIDSIMPLEBUFFERQUEUE = &idQ;
struct Obj {
    const SLObjectItf_* obj; const SLEngineItf_* eng; const SLAndroidSimpleBufferQueueItf_* bq;
    std::deque<std::pair<void*, SLuint32>> q; slAndroidSimpleBufferQueueCallback cb; void* user; int64_t pos;
};
#define FROM(self, field) ((Obj*)((char*)(self) - offsetof(Obj, field)))
static SLresult getItf(SLObjectItf self, const SLInterfaceID id, void* out) {
    Obj* o = FROM(self, obj);
    if (!memcmp(id, &idE, sizeof idE)) *(SLEngineItf*)out = &o->eng; else *(SLAndroidSimpleBufferQueueItf*)out = &o->bq;
    return SL_RESULT_SUCCESS;
}
static void destroy(SLObjectItf self) { delete FROM(self, obj); }
static SLresult enq(SLAndroidSimpleBufferQueueItf s, const void* b, SLuint32 n) { Obj* o = FROM(s, bq); if (o->q.size() >= 2) return SL_RESULT_BUFFER_INSUFFICIENT; o->q.push_back({(void*)b, n}); return 0; }
static SLresult clr(SLAndroidSimpleBufferQueueItf s) { FROM(s, bq)->q.clear(); return 0; }
static SLresult reg(SLAndroidSimpleBufferQueueItf s, slAndroidSimpleBufferQueueCallback f, void* u) { Obj* o = FROM(s, bq); o->cb = f; o->user = u; return 0; }
static Obj* make();
static SLresult mkRec(SLEngineItf, SLObjectItf* out, SLDataSource*, SLDataSink*, SLuint32, const SLInterfaceID*, const SLboolean*) { *out = &make()->obj; return 0; }
static SLresult mkPlay(SLEngineItf, SLObjectItf* out, SLDataSource*, SLDataSink*, SLuint32, const SLInterfaceID*, const SLboolean*) { *out = &make()->obj; return 0; }
static Obj* make() {
    static SLObjectItf_ ot; static SLEngineItf_ et; static SLAndroidSimpleBufferQueueItf_ qt;
    ot.GetInterface = getItf; ot.Destroy = destroy; et.CreateAudioRecorder = mkRec; et.CreateAudioPlayer = mkPlay;
    qt.Enqueue = enq; qt.Clear = clr; qt.RegisterCallback = reg;
    return new Obj{&ot, &et, &qt, {}, nullptr, nullptr, 0};
}
static SLresult ce(SLObjectItf* o, SLuint32, const SLEngineOption*, SLuint32, const SLInterfaceID*, const SLboolean*) { *o = &make()->obj; return 0; }
static SLresult (*sCe)(SLObjectItf*, SLuint32, const SLEngineOption*, SLuint32, const SLInterfaceID*, const SLboolean*) = ce;
EXPORT SLresult slCreateEngine(SLObjectItf* o, SLuint32 a, const SLEngineOption* b, SLuint32 c, const SLInterfaceID* d, const SLboolean* e) { return sCe(o, a, b, c, d, e); }
EXPORT void fakeRecord(SLAndroidSimpleBufferQueueItf s) {
    Obj* o = FROM(s, bq); if (o->q.empty()) return; auto b = o->q.front(); o->q.pop_front();
    for (SLuint32 i = 0; i < b.second / 2; i++) ((int16_t*)b.first)[i] = std::lrint(32767 * tone(o->pos++));
    if (o->cb) o->cb(s, o->user);
}
__attribute__((constructor)) static void init() {
    slots() = {{(void*)AAudioStreamBuilder_setDataCallback, (void**)&sSet}, {(void*)AAudioStream_read, (void**)&sRead},
               {(void*)AAudioStream_close, (void**)&sClose}, {(void*)slCreateEngine, (void**)&sCe}};
}
