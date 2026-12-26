// SPDX-License-Identifier: GPL-3.0-or-later
#ifdef REVERIE_WIN64_CROSS
#define JNIEXPORT __declspec(dllexport)
#endif
#include <jni.h>

#include "MixingPalette.h"
#include <cmath>

#define BRIDGE(name) JNICALL Java_com_reverie_paint_desktop_core_ReverieCoreBridge_##name

// The palette is a separate scratch surface on the same serial worker as the document.
// Validate the entire batch and acquire the transfer buffer before changing its history.
extern "C" JNIEXPORT jlong BRIDGE(processMixingPalette)(
    JNIEnv *env, jobject, jfloatArray buffer, jint count, jbyteArray rgba)
{
    using Pad = reverie::MixingPalette;
    constexpr int stride = 6, limit = 256;
    constexpr int row = Pad::width * 4;
    if (!buffer || !rgba || count < 0 || count > limit ||
        env->GetArrayLength(buffer) < count * stride || env->GetArrayLength(rgba) < row * Pad::height) return -1;
    jfloat batch[limit * stride];
    env->GetFloatArrayRegion(buffer, 0, count * stride, batch);
    if (env->ExceptionCheck()) return -1;
    for (int i = 0; i < count * stride; i += stride) {
        const auto *p = batch + i;
        if (!(p[0] >= Pad::Refresh && p[0] <= Pad::Pick && std::trunc(p[0]) == p[0]) ||
            !std::isfinite(p[1]) || !std::isfinite(p[2]) || !std::isfinite(p[3]) ||
            !(p[4] >= 0.f && p[4] <= 16777215.f && std::trunc(p[4]) == p[4]) ||
            !(p[5] == 0.f || p[5] == 1.f)) return -1;
    }

    auto *dest = env->GetByteArrayElements(rgba, nullptr);
    if (!dest) return -1;
    jlong result = -1;
    try {
        auto &pad = reverie::mixingPalette();
        uint32_t picked = 0;
        for (int i = 0; i < count * stride; i += stride) {
            const auto *p = batch + i;
            const auto cmd = static_cast<Pad::Command>(int(p[0]));
            if (cmd == Pad::Pick) picked = pad.pick(p[1], p[2]);
            else pad.apply(cmd, p[1], p[2], p[3], uint32_t(p[4]), p[5] != 0.f);
        }
        pad.render(dest, row);
        result = (jlong(pad.flags()) << 32) | picked;
    } catch (...) {
        // Never unwind through the JVM. Release even on a failed engine operation.
    }
    env->ReleaseByteArrayElements(rgba, dest, result < 0 ? JNI_ABORT : 0);
    return result;
}
