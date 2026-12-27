// Runs the real hooks.cpp against the fake system libraries, the way an app would use them.
#include <SLES/OpenSLES.h>
#include <SLES/OpenSLES_Android.h>
#include <aaudio/AAudio.h>
#include <cmath>
#include <cstdio>
#include <vector>
#include "hooks.h"
#include "live.h"

extern "C" {
int fakeInlineHook(void*, void*, void**);
AAudioStreamBuilder* fakeBuilder(); AAudioStream* fakeOpen(AAudioStreamBuilder*, bool); void fakePump(AAudioStream*, int); void fakeRecord(SLAndroidSimpleBufferQueueItf);
struct Api { uint32_t v; int (*h)(void*, void*, void**); int (*u)(void*); };
void* native_init(const Api*);
}
static int bad = 0;
#define CHECK(c, m) do { bool o = (c); printf("  %s %s\n", o ? "ok  " : "FAIL", m); bad += !o; } while (0)
using V = std::vector<float>;
// Frequency from zero crossings of the second half. The fake microphone always hears 200 Hz.
static float hz(const V& x) { size_t a = x.size() / 2; int n = 0; for (size_t i = a + 1; i < x.size(); i++) n += x[i - 1] < 0 && x[i] >= 0; return n * 48000.f / (x.size() - a); }
static bool near(float a, float b) { return std::fabs(a / b - 1) < 0.05f; }

static V heard;
static aaudio_data_callback_result_t cb(AAudioStream*, void* u, void* d, int32_t n) { auto* f = (float*)d; ((V*)u)->insert(((V*)u)->end(), f, f + n); return AAUDIO_CALLBACK_RESULT_CONTINUE; }
static int16_t bufs[2][480]; static int turn; static V sl;
static void slcb(SLAndroidSimpleBufferQueueItf q, void* u) { for (int16_t s : bufs[turn]) ((V*)u)->push_back(s / 32768.f); (*q)->Enqueue(q, bufs[turn], sizeof bufs[turn]); turn ^= 1; }

static V record(SLEngineItf eng, bool recorder, int blocks) {
    SLDataLocator_AndroidSimpleBufferQueue loc{SL_DATALOCATOR_ANDROIDSIMPLEBUFFERQUEUE, 2};
    SLDataFormat_PCM f{SL_DATAFORMAT_PCM, 1, SL_SAMPLINGRATE_48, 16, 16, SL_SPEAKER_FRONT_CENTER, SL_BYTEORDER_LITTLEENDIAN};
    SLDataSink sink{&loc, &f}; SLDataSource src{}; SLObjectItf o; SLAndroidSimpleBufferQueueItf q; V out; turn = 0;
    if (recorder) (*eng)->CreateAudioRecorder(eng, &o, &src, &sink, 0, nullptr, nullptr); else (*eng)->CreateAudioPlayer(eng, &o, &src, &sink, 0, nullptr, nullptr);
    (*o)->GetInterface(o, SL_IID_ANDROIDSIMPLEBUFFERQUEUE, &q);
    (*q)->RegisterCallback(q, slcb, &out);
    int extra = (*q)->Enqueue(q, bufs[0], sizeof bufs[0]) | (*q)->Enqueue(q, bufs[1], sizeof bufs[1]);
    bool rejected = (*q)->Enqueue(q, bufs[0], sizeof bufs[0]) != SL_RESULT_SUCCESS;   // must not desynchronise the queue
    if (extra || !rejected) bad++;
    for (int i = 0; i < blocks; i++) fakeRecord(q);
    (*o)->Destroy(o);
    return out;
}

int main() {
    Api api{2, fakeInlineHook, nullptr}; native_init(&api);
    CHECK(hooks::install() == (hooks::kFramework | hooks::kAAudioCallback | hooks::kAAudioRead | hooks::kOpenSL), "every hook installed");
    vd::Params p; p.v[vd::kPitch] = 7; const float want = 200 * std::pow(2.f, 7 / 12.f);

    live::configure(false, p);
    auto* b = fakeBuilder(); AAudioStreamBuilder_setDataCallback(b, cb, &heard);
    auto* s = fakeOpen(b, true); for (int i = 0; i < 200; i++) fakePump(s, 240);
    CHECK(near(hz(heard), 200), "switched off: microphone untouched");
    live::configure(true, p); heard.clear(); for (int i = 0; i < 200; i++) fakePump(s, 240);
    CHECK(near(hz(heard), want), "AAudio callback changed, live, from read-only memory");
    AAudioStream_close(s);
    s = fakeOpen(b, false); heard.clear(); for (int i = 0; i < 100; i++) fakePump(s, 240);
    CHECK(near(hz(heard), 200), "AAudio playback untouched"); AAudioStream_close(s);
    s = fakeOpen(fakeBuilder(), true); V r(48000); for (int i = 0; i < 48000; i += 480) AAudioStream_read(s, &r[i], 480, 0);
    CHECK(near(hz(r), want), "AAudio blocking read changed"); AAudioStream_close(s);

    SLObjectItf eo; slCreateEngine(&eo, 0, nullptr, 0, nullptr, nullptr); SLEngineItf eng; (*eo)->GetInterface(eo, SL_IID_ENGINE, &eng);
    for (int k = 0; k < 3; k++) CHECK(near(hz(record(eng, true, 100)), want), "OpenSL recorder changed");
    CHECK(near(hz(record(eng, false, 100)), 200), "OpenSL player untouched");
    SLObjectItf eo2; slCreateEngine(&eo2, 0, nullptr, 0, nullptr, nullptr); (*eo2)->GetInterface(eo2, SL_IID_ENGINE, &eng); (*eo2)->GetInterface(eo2, SL_IID_ENGINE, &eng);
    CHECK(near(hz(record(eng, true, 100)), want), "second engine changed too"); (*eo2)->Destroy(eo2); (*eo)->Destroy(eo);
    CHECK(live::framesByPath[live::kAAudio] > 0 && live::framesByPath[live::kOpenSL] > 0, "usage counters move");
    puts(bad ? "FAILED" : "ALL OK"); return bad != 0;
}
