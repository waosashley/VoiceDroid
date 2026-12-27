#!/usr/bin/env bash
# Tests of the native code on a PC. Needs g++ and, for the hook tests, ANDROID_NDK_HOME.
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT
CPP=app/src/main/cpp
g++ -O2 -Wall -std=c++17 -I$CPP tests/dsp/test_engine.cpp $CPP/dsp/voice_engine.cpp -o "$OUT/dsp"
"$OUT/dsp"
if [ -n "${ANDROID_NDK_HOME:-}" ]; then
  # Only these headers: the rest of the NDK sysroot would clash with the PC's own.
  SYS=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/include
  mkdir -p "$OUT/inc"; cp -r "$SYS/SLES" "$SYS/aaudio" "$SYS/jni.h" "$OUT/inc/"
  sed -i 's/__attribute__((availability([^)]*)))//' "$OUT/inc/SLES/OpenSLES_Platform.h"   # clang only
  F="-g -O1 -std=c++17 -fPIC -Itests/hooks/include -I$OUT/inc -I$CPP -D__INTRODUCED_IN(x)= -D_Nonnull= -D_Nullable= -D_Null_unspecified= -D__ANDROID_API__=36 -D__ANDROID_MIN_SDK_VERSION__=36"
  FAKE="$OUT/libaaudio.so"
  g++ $F -w -shared tests/hooks/fake_android.cpp -o "$FAKE" -Wl,-soname,libaaudio.so
  ln -s libaaudio.so "$OUT/libOpenSLES.so"
  g++ $F -w -fsanitize=address,undefined tests/hooks/test_hooks.cpp $CPP/hooks.cpp $CPP/live.cpp $CPP/dsp/voice_engine.cpp "$FAKE" -ldl -o "$OUT/hooks"
  ASAN_OPTIONS=detect_leaks=0 LD_LIBRARY_PATH=$OUT "$OUT/hooks"
fi
