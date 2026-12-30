// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>

namespace reverie::desktop {
namespace {
struct CelRange {
    int start;
    int end; // Exclusive.
    bool fixed;
};

// Mirror AnimationCelPlan.range. A gap uses just the current slot. The end
// boundary still protects the following drawing when the script has shots.
CelRange cellAt(const Document &doc)
{
    const int time = doc.playhead();
    const auto &settings = *doc.animation;
    const auto &script = settings.storyboard;
    const CelRange slot{time, time + 1, false};
    if (!script) return slot;
    if (!script->single) {
        const auto &ranges = script->legacyRanges;
        for (size_t i = 0; i < ranges.size(); i += 2) {
            if (time >= ranges[i] && time < ranges[i + 1]) return {ranges[i], ranges[i + 1], true};
        }
        return {time, time + 1, !ranges.empty()};
    }
    const int index = doc.indexOf(settings.storyboardId);
    if (index < 0 || !doc.layers[index].track) return slot;
    const auto &track = *doc.layers[index].track;
    int start = -1, end = -1;
    bool any = false;
    for (int mapped : script->times) {
        if (mapped < 0) continue;
        const auto *key = track.frameAt(mapped);
        if (!key || key->time != mapped) return slot;
        any = true;
        if (mapped <= time) start = mapped;
        else if (end < 0) end = mapped;
    }
    if (start >= 0) {
        if (end < 0) end = start + track.lastHold;
        if (time < end) return {start, end, true};
    }
    return {time, time + 1, any};
}

bool occupied(const RasterTrack &track, int time)
{
    const auto *key = track.frameAt(time);
    return key && key->time == time;
}

// Resolve the held source before changing either boundary. It can belong
// to a key inside the shot and must survive erasing that key.
void preserve(RasterTrack &track, int time, const Document &doc)
{
    if (time > MaxTimelineTime || occupied(track, time)) return;
    const auto *source = track.frameAt(time);
    RasterKey key{time, 0, source ? source->image : std::make_shared<Raster>(doc.width, doc.height)};
    track.keys.insert(track.slot(time), std::move(key));
}

std::shared_ptr<RasterTrack> editableTrack(const Layer &layer)
{
    if (layer.track) return std::make_shared<RasterTrack>(*layer.track);
    auto track = std::make_shared<RasterTrack>();
    track->keys.push_back({0, 0, layer.image});
    return track;
}

bool protectTail(const RasterTrack &track, CelRange cell)
{
    return cell.end <= MaxTimelineTime && (cell.fixed || track.keys.back().time >= cell.end);
}
} // namespace

bool Document::auxiliaryShot(const Layer &layer) const
{
    if (!animation || !animation->storyboard || storyboardTrack(layer.id) || timelineStatic(layer.id) ||
        !layer.animatable() || layer.maskSelected) return false;
    const auto &times = animation->storyboard->times;
    return times.empty() || std::any_of(times.begin(), times.end(), [](int t) { return t >= 0; });
}

bool Document::isolateShot(int index)
{
    auto &layer = layers[index];
    const auto cell = cellAt(*this);
    if (layer.track && occupied(*layer.track, cell.start) &&
        (!protectTail(*layer.track, cell) || occupied(*layer.track, cell.end))) return true;
    auto track = editableTrack(layer);
    if (protectTail(*track, cell)) preserve(*track, cell.end, *this);
    preserve(*track, cell.start, *this);
    layer.track = std::move(track);
    bindExposures();
    return updateTimelineRange();
}

// Creating a layer and its initial key is one history entry. A leading
// transparent exposure needs no stored zero key. Only imported pixels require
// a second plane at the shot boundary before the first stroke.
void Document::initializeCel(Layer &layer, bool imported) const
{
    if (!animation || !layer.animatable()) return;
    const auto cell = cellAt(*this);
    auto track = std::make_shared<RasterTrack>();
    track->keys.push_back({cell.start, 0, layer.image});
    if (imported && cell.fixed && cell.end <= MaxTimelineTime) {
        track->keys.push_back({cell.end, 0, std::make_shared<Raster>(width, height)});
    }
    layer.track = std::move(track);
    layer.exposure = 0;
}

// The layer panel removes the drawing under the playhead. Whole tracks
// use a separate, confirmed command. Never fall back to deleting a layer.
bool DesktopRaster::deleteExposure(int64_t revision, int64_t layerId)
{
    if (revision != m_current.revision || !m_current.animation || m_timeline || m_media || !canChangeTime()) {
        return false;
    }
    const int index = m_current.indexOf(layerId);
    if (index < 0 || !m_current.unlocked(index, true) || m_current.timelineStatic(layerId)) return false;
    auto next = m_current;
    auto &layer = next.layers[index];
    if (!layer.animatable() || layer.maskSelected) return false;
    auto track = editableTrack(layer);
    auto &keys = track->keys;
    const bool primary = next.storyboardTrack(layerId);
    size_t detached = 0;
    if (!primary && keys.size() > 1) {
        if (layer.exposure < 0) return false;
        const bool last = size_t(layer.exposure + 1) == keys.size();
        keys.erase(keys.begin() + layer.exposure);
        if (last) {
            track->lastHold = 1;
            next.animation->current = keys.back().time;
        }
    } else {
        const auto cell = cellAt(next);
        if (!primary) {
            if (protectTail(*track, cell)) preserve(*track, cell.end, next);
            preserve(*track, cell.start, next);
        }
        // A primary key is itself the timing reference, including a stretched
        // last hold. Clear its pixels without inserting or removing any key.
        if (primary && layer.exposure < 0) return false;
        const auto blank = std::make_shared<Raster>(next.width, next.height);
        for (auto &key : keys) {
            const bool selected = primary ? &key == &keys[layer.exposure] : key.time >= cell.start && key.time < cell.end;
            if (!selected) continue;
            detached += blank->changeCost(*key.image);
            key.image = blank;
        }
    }
    layer.track = std::move(track);
    next.bindExposures();
    if (!next.updateTimelineRange()) return false;
    commit(std::move(next), detached);
    return true;
}
} // namespace reverie::desktop
