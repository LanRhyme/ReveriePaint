// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopRaster.h"
#include <jni.h>

namespace reverie::desktop {

inline InkBlock readInkBlock(JNIEnv *env, jbyteArray data, jintArray totals, int slot, InkCounts &counts)
{
    if (!data || !totals || slot < 0 || slot >= env->GetArrayLength(totals) / 4) return {};
    const int size = env->GetArrayLength(data);
    if (size <= 0 || size > VectorInk::MaxBytes) return {};
    jint fields[4];
    env->GetIntArrayRegion(totals, slot * 4, 4, fields);
    if (env->ExceptionCheck()) return {};
    counts = {fields[0], fields[1], fields[2], fields[3]};
    auto block = std::make_shared<std::vector<uint8_t>>(size);
    env->GetByteArrayRegion(data, 0, size, reinterpret_cast<jbyte *>(block->data()));
    return env->ExceptionCheck() ? InkBlock{} : block;
}

inline bool readInkLayer(JNIEnv *env, jobjectArray blocks, jintArray totals, int slot, LayerKind kind,
                         std::shared_ptr<const VectorInk> &ink, size_t remaining = VectorInk::MaxBytes)
{
    auto data = static_cast<jbyteArray>(env->GetObjectArrayElement(blocks, slot));
    if (!data || env->ExceptionCheck()) return false;
    const auto size = size_t(env->GetArrayLength(data));
    const bool vector = kind == LayerKind::Vector;
    bool valid = vector ? size > 0 && size <= remaining : size == 0;
    if (valid && vector) {
        InkCounts counts;
        auto block = readInkBlock(env, data, totals, slot, counts);
        ink = VectorInk::extend(nullptr, std::move(block), counts);
        valid = bool(ink);
    }
    env->DeleteLocalRef(data);
    return valid;
}

inline bool readPageInk(JNIEnv *env, jobjectArray blocks, jintArray totals, const Document &doc, PageInk &out)
{
    const int count = doc.hasVectors ? int(doc.layers.size()) : 0;
    if (!blocks || !totals || env->GetArrayLength(blocks) != count ||
        env->GetArrayLength(totals) != count * 4) return false;
    out.resize(count);
    size_t remaining = VectorInk::MaxBytes;
    for (int i = 0; i < count; ++i) {
        if (!readInkLayer(env, blocks, totals, i, doc.layers[i].kind, out[i], remaining)) return false;
        if (out[i]) remaining -= out[i]->bytes;
    }
    return true;
}

} // namespace reverie::desktop
