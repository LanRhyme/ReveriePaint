// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>

namespace reverie::desktop {
namespace {
using Action = TimelineBatch;
using Times = std::vector<int>;

bool selected(const Times &times, int time)
{
    return std::binary_search(times.begin(), times.end(), time);
}

bool validBatch(Action action, const Times &times, int value)
{
    if (times.empty() || times.size() > MaxTimelineKeys || times.front() < 0 || times.back() > MaxTimelineTime ||
        std::adjacent_find(times.begin(), times.end(), std::greater_equal<int>()) != times.end()) return false;
    switch (action) {
    case Action::Clear:
    case Action::Copy:
    case Action::Cut:
    case Action::Paste:
    case Action::RippleDelete:
        return times.size() == 1 && !value;
    case Action::Delete:
    case Action::Duplicate:
        return !value;
    case Action::Shift:
        return value && value >= -times.front() && value <= MaxTimelineTime - times.back();
    case Action::AdjustExposure:
        return value && value >= -MaxTimelineExposures && value <= MaxTimelineExposures;
    case Action::SetDuration:
        return times.size() >= 2 && value >= 1 && value <= MaxTimelineExposures;
    case Action::RippleDuration:
        return times.size() == 1 && value >= 1 && value <= MaxTimelineExposures;
    }
    return false;
}

bool sameKeys(const RasterTrack &a, const RasterTrack &b)
{
    return a.lastHold == b.lastHold && std::equal(a.keys.begin(), a.keys.end(), b.keys.begin(), b.keys.end(),
        [](const RasterKey &x, const RasterKey &y) {
            return x.time == y.time && x.tag == y.tag && x.image == y.image;
        });
}

// Return whether the previous device must be retained by undo, in addition
// to any removed keys already charged by Document::timelineChangeCost.
bool place(RasterTrack &track, RasterKey key)
{
    const auto it = track.slot(key.time);
    if (it == track.keys.end() || it->time != key.time) {
        track.keys.insert(it, std::move(key));
        return false;
    }
    const bool replaced = it->image != key.image;
    *it = std::move(key);
    return replaced;
}

bool clearCell(RasterTrack &track, int time, const Document &doc)
{
    const auto *exposed = track.frameAt(time);
    const bool exact = exposed && exposed->time == time;
    if (exact && dirtyRectEmpty(exposed->image->alphaBounds(true))) return false;
    const int tag = exact ? exposed->tag : 0;
    auto blank = std::make_shared<Raster>(doc.width, doc.height);

    // Match AnimationCelPlan: when clearing one slot inside a held drawing,
    // preserve the rest of the hold. Never extend the timeline at its tail.
    const auto next = track.slot(time + 1);
    if (exposed && next != track.keys.end() && next->time > time + 1) {
        RasterKey restore = *exposed;
        restore.time = time + 1;
        track.keys.insert(next, std::move(restore));
    }
    return place(track, {time, tag, std::move(blank)});
}

bool removeCells(RasterTrack &track, const Times &times, bool ripple, Document &doc)
{
    auto &keys = track.keys;
    const int last = keys.back().time;
    const bool removedLast = keys.size() > 1 && times.back() == last;
    const bool all = times.size() == keys.size();
    if (all) {
        keys.resize(1);
    } else if (ripple) {
        const auto it = track.slot(times.front());
        const int gap = removedLast ? 0 : (it + 1)->time - it->time;
        const auto next = keys.erase(it);
        for (auto tail = next; tail != keys.end(); ++tail) tail->time -= gap;
    } else {
        keys.erase(std::remove_if(keys.begin(), keys.end(), [&](const RasterKey &key) {
            return selected(times, key.time);
        }), keys.end());
    }
    if (removedLast) {
        track.lastHold = 1;
        if (doc.playhead() >= last) doc.animation->current = keys.back().time;
    }
    // A track cannot lose its last key. Cutting it still puts its old pixels
    // on the clipboard, and deleting all keys leaves the earliest slot blank.
    return all && clearCell(track, keys.front().time, doc);
}

void shift(RasterTrack &track, const Times &times, int delta)
{
    auto &keys = track.keys;
    for (auto &key : keys) if (selected(times, key.time)) key.time += delta;
    // Push neighbours in the direction of travel without crossing a drawing.
    // A left push can pack at zero, so finish with a forward spacing pass.
    if (delta < 0) {
        for (size_t i = keys.size() - 1; i > 0; --i) {
            keys[i - 1].time = std::max(0, std::min(keys[i - 1].time, keys[i].time - 1));
        }
    }
    for (size_t i = 1; i < keys.size(); ++i) keys[i].time = std::max(keys[i].time, keys[i - 1].time + 1);
}

bool duplicate(RasterTrack &track, const Times &times)
{
    auto &keys = track.keys;
    if (keys.size() + times.size() > MaxTimelineKeys) return false;
    const auto after = track.slot(times.back() + 1);
    const int insert = after == keys.end() ? times.back() + 1 : after->time;
    const int span = insert - times.front();
    if (keys.back().time > MaxTimelineTime - span) return false;
    std::vector<RasterKey> copies;
    copies.reserve(times.size());
    for (auto it = track.slot(times.front()); it != after; ++it) {
        if (selected(times, it->time)) copies.push_back({it->time + span, it->tag, it->image});
    }
    for (auto it = after; it != keys.end(); ++it) it->time += span;
    keys.insert(after, copies.begin(), copies.end());
    return true;
}

bool adjustSpans(RasterTrack &track, const Times &times, int value, bool relative)
{
    auto &keys = track.keys;
    int64_t offset = 0;
    for (size_t i = 0; i < keys.size(); ++i) {
        const int time = keys[i].time;
        const auto target = time + offset;
        if (target < 0 || target > MaxTimelineTime) return false;
        keys[i].time = int(target);
        if (!selected(times, time)) continue;
        const bool last = i + 1 == keys.size();
        const int span = last ? track.lastHold : keys[i + 1].time - time;
        const int duration = relative ? std::max(1, span + value) : value;
        if (last) {
            if (duration > MaxTimelineExposures) return false;
            track.lastHold = duration;
        }
        offset += duration - span;
    }
    return true;
}

bool setDuration(RasterTrack &track, const Times &times, int duration, bool keepOrder)
{
    const auto end = times.front() + int64_t(times.size() - 1) * duration;
    if (end > MaxTimelineTime) return false;
    const int tailShift = int(end) - times.back();
    int target = times.front();
    // Android's "on N" spaces selected keys from the first selected drawing.
    // Shift unselected keys inside an expanded interval by the same tail delta.
    for (auto &key : track.keys) {
        if (selected(times, key.time)) {
            key.time = target;
            target += duration;
        } else if (tailShift > 0 && key.time > times.front() && key.time < times.back()) {
            key.time += tailShift;
        }
    }
    // Bound captions must never trade drawings. Let the caller's strict order check
    // reject crossings before the private track is published.
    if (!keepOrder) {
        std::sort(track.keys.begin(), track.keys.end(), [](const auto &a, const auto &b) { return a.time < b.time; });
    }
    return true;
}
} // namespace

bool DesktopRaster::hasTimelineClipboard() const
{
    return m_timelineClipboard && m_timelineClipboard->image->fits(m_current.width, m_current.height);
}

bool DesktopRaster::editTimelineKeys(int64_t revision, int64_t layerId, TimelineBatch action,
                                     const std::vector<int> &times, int value)
{
    if (revision != m_current.revision || !canChangeTime() || m_timeline || !validBatch(action, times, value)) {
        return false;
    }
    const int index = m_current.indexOf(layerId);
    if (index < 0) return false;
    const auto &layer = m_current.layers[index];
    if (!layer.animatable() || layer.maskSelected || m_current.timelineStatic(layer.id)) return false;
    const int time = times.front();
    if (action != Action::Clear && action != Action::Paste) {
        if (!layer.track) return false;
        for (int t : times) {
            const auto *key = layer.track->frameAt(t);
            if (!key || key->time != t) return false;
        }
    }
    if (action == Action::Copy) {
        m_timelineClipboard = *layer.track->frameAt(time);
        return true;
    }
    const bool bound = m_current.storyboardShots(layerId);
    if (bound && action != Action::Shift && action != Action::AdjustExposure &&
        action != Action::SetDuration && action != Action::RippleDuration) return false;
    if (!m_current.unlocked(index, true) || (action == Action::Paste && !hasTimelineClipboard())) return false;

    auto next = m_current;
    auto track = layer.track ? std::make_shared<RasterTrack>(*layer.track) : std::make_shared<RasterTrack>();
    if (!layer.track) {
        track->keys.push_back({0, 0, layer.image});
        if (!next.animation) next.animation.emplace();
    }
    std::optional<RasterKey> cut;
    bool replaced = false;
    switch (action) {
    case Action::Clear:
        replaced = clearCell(*track, time, next);
        break;
    case Action::Cut:
        cut = *track->frameAt(time);
        [[fallthrough]];
    case Action::Delete:
    case Action::RippleDelete:
        replaced = removeCells(*track, times, action == Action::RippleDelete, next);
        break;
    case Action::Paste:
        replaced = place(*track, {time, m_timelineClipboard->tag, m_timelineClipboard->image});
        next.animation->current = time;
        break;
    case Action::Shift:
        shift(*track, times, value);
        break;
    case Action::Duplicate:
        if (!duplicate(*track, times)) return false;
        break;
    case Action::AdjustExposure:
    case Action::RippleDuration:
        if (!adjustSpans(*track, times, value, action == Action::AdjustExposure)) return false;
        break;
    case Action::SetDuration:
        if (!setDuration(*track, times, value, bound)) return false;
        break;
    default:
        return false;
    }
    // Validate the entire private table before binding any live raster. In
    // particular, an occupied destination in an "on N" edit must not be erased.
    int previous = -1;
    for (const auto &key : track->keys) {
        if (key.time <= previous || key.time > MaxTimelineTime) return false;
        previous = key.time;
    }
    if (!layer.track || !sameKeys(*layer.track, *track)) {
        if (bound && !next.retimeStoryboard(layer, *track)) return false;
        next.layers[index].track = std::move(track);
        next.bindExposures();
        if (!next.updateTimelineRange()) return false;
        const bool deletion = action == Action::Delete || action == Action::RippleDelete;
        if (deletion && !next.animation->custom && next.playhead() > next.animation->last) {
            next.animation->current = action == Action::Delete ? next.layers[index].track->keys.back().time
                                                               : next.animation->last;
            next.bindExposures();
        }
        const size_t bytes = replaced ? size_t(next.width) * next.height * sizeof(Pixel) : 0;
        commit(std::move(next), bytes);
    }
    // Preserve the old clipboard if the cut failed validation or allocation.
    if (cut) m_timelineClipboard = std::move(cut);
    return true;
}
} // namespace reverie::desktop
