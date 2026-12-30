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

inline bool readPageInk(JNIEnv *env, jobjectArray blocks, jintArray totals, const Document &doc, PageInk &out,
                        bool keepPaths = false)
{
    const int count = doc.hasVectors ? int(doc.layers.size()) : 0;
    const int packets = keepPaths ? 0 : count;
    if (!blocks || !totals || env->GetArrayLength(blocks) != packets ||
        env->GetArrayLength(totals) != packets * 4) return false;
    out.resize(count);
    size_t remaining = VectorInk::MaxBytes;
    for (int i = 0; i < count; ++i) {
        // Cropping or expanding with an unchanged origin shares the exact original blocks with history.
        if (keepPaths) {
            out[i] = doc.layers[i].ink;
            continue;
        }
        if (!readInkLayer(env, blocks, totals, i, doc.layers[i].kind, out[i], remaining)) return false;
        if (out[i]) remaining -= out[i]->bytes;
    }
    return true;
}

constexpr int InkTileSide = 128; // InkCodec.TILE_SIDE

// Each tile contains x, y, width, height and tightly packed straight ARGB. It can only add
// previously off-canvas ink. Never let a malformed tile touch even one saved overlap pixel.
inline bool readInkMarginTile(JNIEnv *env, jintArray data, Raster &plane, DirtyRect overlap, int &remaining)
{
    const int size = env->GetArrayLength(data);
    if (size < 5 || size > 4 + InkTileSide * InkTileSide) return false;
    jint tile[4 + InkTileSide * InkTileSide];
    env->GetIntArrayRegion(data, 0, size, tile);
    if (env->ExceptionCheck()) return false;
    const int x = tile[0], y = tile[1], w = tile[2], h = tile[3];
    if (w <= 0 || h <= 0 || w > InkTileSide || h > InkTileSide || size != 4 + w * h ||
        w * h > remaining || x < 0 || y < 0 || x > plane.width() - w || y > plane.height() - h) return false;
    if (dirtyRectIntersects({x, y, w, h}, overlap)) return false;
    remaining -= w * h;
    const auto *p = tile + 4;
    for (int row = y; row < y + h; ++row) {
        for (int col = x; col < x + w; ++col, ++p) if (*p) plane.setPixel(col, row, Pixel(*p));
    }
    return true;
}

inline bool readInkMargin(JNIEnv *env, jobjectArray layers, int slot, Raster &plane, DirtyRect overlap)
{
    auto tiles = static_cast<jobjectArray>(env->GetObjectArrayElement(layers, slot));
    if (!tiles || env->ExceptionCheck()) return false;
    const int count = env->GetArrayLength(tiles);
    const int columns = (plane.width() + InkTileSide - 1) / InkTileSide;
    const int rows = (plane.height() + InkTileSide - 1) / InkTileSide;
    int remaining = plane.width() * plane.height() - overlap.w * overlap.h;
    // At most four disjoint strips, each indexed in its own tile grid.
    bool valid = count <= remaining && count <= 4 * columns * rows;
    for (int i = 0; valid && i < count; ++i) {
        auto data = static_cast<jintArray>(env->GetObjectArrayElement(tiles, i));
        valid = data && !env->ExceptionCheck() && readInkMarginTile(env, data, plane, overlap, remaining);
        if (data) env->DeleteLocalRef(data);
    }
    env->DeleteLocalRef(tiles);
    return valid;
}

} // namespace reverie::desktop
