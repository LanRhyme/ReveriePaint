// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop timeline edits adapted from app/src/main/cpp/ReverieCoreAnimation.cpp.
#include "DesktopPortableInbetween.h"

#include <algorithm>
#include <cmath>

namespace reverie::desktop {
namespace {
const RasterKey *exactKey(const RasterTrack &track, int time)
{
    const auto *key = track.frameAt(time);
    return key && key->time == time ? key : nullptr;
}

// Keep the Android coverage and flat-colour tests, with sums wide enough for
// a 16-megapixel solid frame. Zero means the source cannot colour this region.
Pixel propagatedColor(const Raster &source, const std::vector<int> &region)
{
    int count = 0;
    int low[3] = {255, 255, 255}, high[3] = {};
    uint64_t sum[3] = {};
    const int w = source.width();
    for (int i : region) {
        const Pixel color = source.pixel(i % w, i / w);
        if ((color >> 24) < 200) continue;
        ++count;
        for (int c = 0; c < 3; ++c) {
            const int value = (color >> (8 * c)) & 255;
            low[c] = std::min(low[c], value);
            high[c] = std::max(high[c], value);
            if (high[c] - low[c] > 48) return 0;
            sum[c] += value;
        }
    }
    if (count < int(region.size()) * 6 / 10) return 0;
    Pixel result = 0xff000000u;
    for (int c = 0; c < 3; ++c) result |= Pixel(sum[c] / count) << (8 * c);
    return result;
}

int propagateColor(const Raster &source, Raster &target)
{
    const int w = target.width(), h = target.height();
    if (!validDimensions(w, h, 1) || !source.fits(w, h)) return -1;
    const int n = w * h;
    std::vector<uint8_t> blocked(n);
    std::vector<Pixel> row(w);
    for (int y = 0; y < h; ++y) {
        target.readRow(y, row.data());
        for (int x = 0; x < w; ++x) blocked[y * w + x] = (row[x] >> 24) > 16;
    }

    // Reuse the region as the four-connected flood queue. Mark on enqueue so
    // each pixel occupies at most one slot, including in a fully blank frame.
    std::vector<int> region;
    region.reserve(n);
    auto visit = [&](int i) {
        if (!blocked[i]) {
            blocked[i] = 1;
            region.push_back(i);
        }
    };
    int filled = 0;
    for (int start = 0; start < n; ++start) {
        if (blocked[start]) continue;
        region.clear();
        visit(start);
        bool border = false;
        for (size_t p = 0; p < region.size(); ++p) {
            const int i = region[p], x = i % w, y = i / w;
            if (!x || !y || x == w - 1 || y == h - 1) border = true;
            if (x > 0) visit(i - 1);
            if (x < w - 1) visit(i + 1);
            if (y > 0) visit(i - w);
            if (y < h - 1) visit(i + w);
        }
        if (border || region.size() < 16) continue;
        const Pixel fill = propagatedColor(source, region);
        if (!fill) continue;
        for (int i : region) target.setPixel(i % w, i / w, fill);
        ++filled;
    }
    return filled;
}
} // namespace

int DesktopRaster::timelinePaintLayer(int64_t revision, int64_t layerId) const
{
    if (revision != m_current.revision || !m_current.animation || !canChangeTime() || m_timeline) return -1;
    const int index = m_current.indexOf(layerId);
    if (index < 0 || !m_current.unlocked(index, true)) return -1;
    const auto &layer = m_current.layers[index];
    if (!layer.track || !layer.animatable() || layer.maskSelected || layer.alphaLocked) return -1;
    return index;
}

bool DesktopRaster::generateInbetween(int64_t revision, int64_t layerId, int timeA, int timeB,
                                      int targetTime, float t, Pixel strokeColor)
{
    const int index = timelinePaintLayer(revision, layerId);
    if (index < 0 || m_current.storyboardShots(layerId) || timeA >= timeB || !std::isfinite(t) || t <= 0 || t >= 1) return false;
    const auto &original = *m_current.layers[index].track;
    const auto *a = exactKey(original, timeA), *b = exactKey(original, timeB);
    if (!a || !b) return false;

    // Android makes room before interpolation and can overwrite an existing
    // key. Stage the shift and insertion together so failure preserves all art,
    // the playhead and the existing redo chain.
    const bool ripple = targetTime == -1 && timeB == timeA + 1;
    if (targetTime == -1) targetTime = ripple ? timeB : timeA + (timeB - timeA) / 2;
    if (!ripple && (targetTime <= timeA || targetTime >= timeB || exactKey(original, targetTime))) return false;
    auto track = std::make_shared<RasterTrack>(original);
    const auto slot = track->slot(targetTime);
    if (ripple) {
        if (track->keys.back().time >= MaxTimelineTime) return false;
        for (auto it = slot; it != track->keys.end(); ++it) ++it->time;
    }
    auto next = m_current;
    auto output = std::make_shared<Raster>(next.width, next.height);
    track->keys.insert(slot, RasterKey{targetTime, 0, output});
    next.layers[index].track = std::move(track);
    next.animation->current = targetTime;
    next.bindExposures();
    if (!next.updateTimelineRange()) return false;
    if (!interpolateKeys(*a->image, *b->image, t, strokeColor, *output)) return false;
    const size_t cost = size_t(next.width) * next.height * sizeof(Pixel);
    commit(std::move(next), cost);
    return true;
}

int DesktopRaster::animationPropagateColor(int64_t revision, int64_t layerId, int fromTime, int toTime)
{
    const int index = timelinePaintLayer(revision, layerId);
    if (index < 0 || fromTime == toTime) return -1;
    const auto &original = *m_current.layers[index].track;
    const auto *source = exactKey(original, fromTime), *target = exactKey(original, toTime);
    if (!source || !target) return -1;
    auto image = std::make_shared<Raster>(*target->image);
    const int count = propagateColor(*source->image, *image);
    if (count <= 0) return count;

    const size_t cost = image->changeCost(*target->image);
    auto track = std::make_shared<RasterTrack>(original);
    track->keys[target - original.keys.data()].image = std::move(image);
    auto next = m_current;
    next.layers[index].track = std::move(track);
    next.bindExposures();
    commit(std::move(next), cost);
    return count;
}
} // namespace reverie::desktop
