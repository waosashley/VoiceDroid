cmake_minimum_required(VERSION 3.22)
project(voicedroid CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(voicedroid SHARED dsp/voice_engine.cpp live.cpp jni.cpp hooks.cpp)
target_compile_options(voicedroid PRIVATE -O2 -Wall -Wextra -fvisibility=hidden -fno-math-errno)
target_link_options(voicedroid PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections)
target_link_libraries(voicedroid log aaudio OpenSLES)
