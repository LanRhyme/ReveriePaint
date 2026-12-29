// SPDX-License-Identifier: GPL-3.0-or-later
#ifdef REVERIE_WIN64_CROSS
#define JNIEXPORT __declspec(dllexport)
#endif
#include <jni.h>

#include "DesktopTouch.h"
#include <mutex>

#define BRIDGE(name) JNICALL Java_com_reverie_paint_desktop_core_ReverieCoreBridge_##name

namespace {
constexpr int capacity = 64;
constexpr int fields = 5;
std::mutex lock;
std::unique_ptr<desktop::touch::Source> touch;
jlong generation = 0;
}

extern "C" JNIEXPORT jlong BRIDGE(openTouch)(JNIEnv*, jobject, jlong window) {
#if defined(_WIN32) || defined(__linux__)
    if (!window) return 0;
    try {
        std::lock_guard<std::mutex> guard(lock);
        if (touch) return 0;
        touch = desktop::touch::open(static_cast<std::uint64_t>(window));
        if (touch) {
            generation = generation == INT64_MAX ? 1 : generation + 1;
            return generation;
        }
    } catch (...) {
        // Leave the normal AWT path in place if a device cannot be opened.
    }
#endif
    return 0;
}

extern "C" JNIEXPORT jint BRIDGE(readTouch)(JNIEnv* env, jobject, jlong token, jintArray samples) {
    if (!token || !samples || env->GetArrayLength(samples) < capacity * fields) return -1;
    try {
        const std::lock_guard<std::mutex> guard(lock);
        if (!touch || token != generation) return -1;
        desktop::touch::Sample batch[capacity];
        const int count = touch->read(batch, capacity);
        if (count <= 0 || count > capacity) return count == 0 ? 0 : -1;
        jint buffer[capacity * fields];
        for (int i = 0; i < count; ++i) {
            buffer[i * fields] = static_cast<jint>(batch[i].id);
            buffer[i * fields + 1] = batch[i].x;
            buffer[i * fields + 2] = batch[i].y;
            buffer[i * fields + 3] = static_cast<jint>(batch[i].time);
            buffer[i * fields + 4] = batch[i].kind;
        }
        env->SetIntArrayRegion(samples, 0, count * fields, buffer);
        return count;
    } catch (...) {
        return -1;
    }
}

extern "C" JNIEXPORT void BRIDGE(closeTouch)(JNIEnv*, jobject, jlong token) {
    std::lock_guard<std::mutex> guard(lock);
    if (token == generation) touch.reset();
}
