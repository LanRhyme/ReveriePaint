// SPDX-License-Identifier: GPL-3.0-or-later
#ifdef REVERIE_WIN64_CROSS
#define JNIEXPORT __declspec(dllexport)
#endif
#include <jni.h>

#include "DesktopTablet.h"
#include <mutex>

#define BRIDGE(name) JNICALL Java_com_reverie_paint_desktop_core_ReverieCoreBridge_##name

namespace {
constexpr int capacity = 64;
constexpr int stride = 4; // x, y, pressure, age in ms (TabletSamples)
constexpr int tiltOffset = capacity * stride; // Optional pairs after the legacy sample buffer.
constexpr int eraserOffset = tiltOffset + capacity * 2;
constexpr int rotationOffset = eraserOffset + capacity;
std::mutex lock;
std::unique_ptr<desktop::tablet::Source> tablet;
jlong generation = 0;
}

// A stale disposal must never close a replacement surface. Do not expose native addresses.
extern "C" JNIEXPORT jlong BRIDGE(openTablet)(JNIEnv*, jobject, jlong window, jint protocol) {
    using desktop::tablet::Protocol;
    if (protocol < int(Protocol::Auto) || protocol > int(Protocol::WindowsInk)) return 0;
    if (!window) return 0;
#if defined(_WIN32) || defined(__linux__)
    try {
        std::lock_guard<std::mutex> guard(lock);
        if (tablet) return 0;
        tablet = desktop::tablet::open(static_cast<std::uint64_t>(window), static_cast<Protocol>(protocol));
        if (tablet) {
            generation = generation == INT64_MAX ? 1 : generation + 1;
            return generation;
        }
    } catch (...) {
        // An unavailable tablet must not disable painting with the normal mouse stream.
    }
#endif
    return 0;
}

extern "C" JNIEXPORT jint BRIDGE(tabletBackends)(JNIEnv*, jobject, jlong token) {
    const std::lock_guard<std::mutex> guard(lock);
    return tablet && token == generation ? tablet->backends() : 0;
}

extern "C" JNIEXPORT jfloat BRIDGE(tabletPress)(JNIEnv* env, jobject, jlong token, jboolean request,
                                               jint x, jint y, jfloatArray axes) {
    const std::unique_lock<std::mutex> guard(lock, std::try_to_lock);
    if (!guard || !tablet || token != generation) return 0;
    const auto length = axes ? env->GetArrayLength(axes) : 0;
    if (axes && length < 2) return 0;
    const auto sample = tablet->press(request, x, y);
    if (axes && sample.pressure > 0) {
        const jfloat values[] = {sample.tiltX, sample.tiltY, sample.eraser ? 1.f : 0.f};
        env->SetFloatArrayRegion(axes, 0, length >= 3 ? 3 : 2, values);
    }
    return sample.pressure;
}

extern "C" JNIEXPORT jint BRIDGE(readTablet)(JNIEnv* env, jobject, jlong token, jfloatArray samples) {
    if (!token || !samples || env->GetArrayLength(samples) < capacity * stride) return -1;
    try {
        const std::lock_guard<std::mutex> guard(lock);
        if (!tablet || token != generation) return -1;
        desktop::tablet::Sample batch[capacity];
        const int count = tablet->read(batch, capacity);
        if (count <= 0 || count > capacity) return count == 0 ? 0 : -1;
        const auto length = env->GetArrayLength(samples);
        const bool withTilt = length >= eraserOffset;
        const bool withEraser = length >= rotationOffset;
        const bool withRotation = length >= rotationOffset + capacity;
        jfloat buffer[rotationOffset + capacity];
        for (int i = 0; i < count; ++i) {
            const int at = i * stride;
            buffer[at] = static_cast<float>(batch[i].x);
            buffer[at + 1] = static_cast<float>(batch[i].y);
            buffer[at + 2] = batch[i].pressure;
            buffer[at + 3] = static_cast<float>(batch[i].ageMs);
            if (withTilt) {
                buffer[tiltOffset + i * 2] = batch[i].tiltX;
                buffer[tiltOffset + i * 2 + 1] = batch[i].tiltY;
            }
            if (withEraser) buffer[eraserOffset + i] = batch[i].eraser ? 1.f : 0.f;
            if (withRotation) buffer[rotationOffset + i] = batch[i].rotation;
        }
        env->SetFloatArrayRegion(samples, 0, count * stride, buffer);
        if (withTilt && !env->ExceptionCheck()) {
            env->SetFloatArrayRegion(samples, tiltOffset, count * 2, buffer + tiltOffset);
        }
        if (withEraser && !env->ExceptionCheck()) {
            env->SetFloatArrayRegion(samples, eraserOffset, count, buffer + eraserOffset);
        }
        if (withRotation && !env->ExceptionCheck()) {
            env->SetFloatArrayRegion(samples, rotationOffset, count, buffer + rotationOffset);
        }
        return count;
    } catch (...) {
        return -1;
    }
}

extern "C" JNIEXPORT void BRIDGE(closeTablet)(JNIEnv*, jobject, jlong token) {
    const std::lock_guard<std::mutex> guard(lock);
    if (token == generation) tablet.reset();
}
