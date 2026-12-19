// SPDX-License-Identifier: GPL-3.0-or-later
#include "reverie_jni_common.h"
#include "MixingPalette.h"
#include <android/bitmap.h>
#include <cmath>

// One render-thread call per batch. Commands: kind, x, y, radius, RGB24, pigment.
// The low word holds a picked ARGB color (0 for no pick), the high word undo/redo flags.
extern "C" JNIEXPORT jlong JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_processMixingPalette(
    JNIEnv *env, jobject, jfloatArray buffer, jint count, jobject bitmap)
{
    using Pad = reverie::MixingPalette;
    constexpr int stride = 6, capacity = 256;
    if (!buffer || !bitmap || count < 0 || count > capacity ||
        env->GetArrayLength(buffer) < count * stride) return -1;
    float batch[capacity * stride];
    env->GetFloatArrayRegion(buffer, 0, count * stride, batch);
    if (env->ExceptionCheck()) return -1;
    for (int i = 0; i < count * stride; i += stride) {
        if (!(batch[i] >= Pad::Refresh && batch[i] <= Pad::Pick) ||
            !(batch[i + 4] >= 0.f && batch[i + 4] <= 16777215.f)) return -1;
    }
    AndroidBitmapInfo info{};
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.width != Pad::width ||
        info.height != Pad::height || info.stride < Pad::width * 4) return -1;
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return -1;

    auto &pad = reverie::mixingPalette();
    uint32_t picked = 0;
    for (int i = 0; i < count * stride; i += stride) {
        const auto *p = batch + i;
        const auto cmd = static_cast<Pad::Command>(static_cast<int>(p[0]));
        if (cmd == Pad::Pick) picked = pad.pick(p[1], p[2]);
        else pad.apply(cmd, p[1], p[2], p[3], uint32_t(p[4]), p[5] != 0.f);
    }
    pad.render(pixels, info.stride);
    if (AndroidBitmap_unlockPixels(env, bitmap) != ANDROID_BITMAP_RESULT_SUCCESS) return -1;
    return (jlong(pad.flags()) << 32) | picked;
}
