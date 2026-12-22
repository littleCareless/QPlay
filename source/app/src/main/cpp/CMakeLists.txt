# libxcertplay_i2c.so — Linux i2c-dev bridge for the onboard MFi coprocessor.
# Wired into Gradle via externalNativeBuild in app/build.gradle.kts.
cmake_minimum_required(VERSION 3.18.1)
project(xcertplay_i2c CXX)

add_library(xcertplay_i2c SHARED xcertplay_i2c.cpp)

target_compile_features(xcertplay_i2c PRIVATE cxx_std_17)
target_compile_options(xcertplay_i2c PRIVATE -Wall -Wextra -fvisibility=hidden)

# Only the JNI entry points need to be exported; -fvisibility=hidden above
# would hide them too, so mark them explicitly via JNIEXPORT (already done in
# the source) — no extra link libraries are required (no android/log use).
