// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>
#include <numeric>

namespace reverie::desktop {

bool TimelineStoryboard::valid() const
{
    if (!script || script->empty() || script->size() > MaxStoryboardText ||
        count < 1 || count > MaxStoryboardCues || fps < 1 || fps > 240) return false;
    if (!legacyRanges.empty()) {
        if (single || !times.empty() || int(legacyRanges.size()) != count * 2) return false;
        int end = 0;
        for (int i = 0; i < count; ++i) {
            const int start = legacyRanges[i * 2];
            if (start < end || start > MaxTimelineTime) return false;
            end = legacyRanges[i * 2 + 1];
            if (end <= start) return false;
        }
    }
    if (times.empty()) return true; // Missing legacy table. Keep captions available for reference.
    if (!single || int(times.size()) != count) return false;
    int previous = -1;
    for (int time : times) {
        if (time == -1) continue;
        if (time <= previous || time > MaxTimelineTime) return false;
        previous = time;
    }
    return true;
}

bool TimelineStoryboard::exact(const RasterTrack &track) const
{
    if (!single || times.empty()) return false;
    size_t key = 0;
    for (int time : times) {
        if (time < 0) continue;
        if (key == track.keys.size() || track.keys[key++].time != time) return false;
    }
    return key == track.keys.size();
}

// A duration edit must keep the same ordered drawings. Only the cue times change.
// Retain deleted entries and the immutable full script for REVP and history.
bool Document::retimeStoryboard(const Layer &before, const RasterTrack &after)
{
    if (!storyboardShots(before.id)) return true;
    auto &board = animation->storyboard;
    if (!before.track || !board->exact(*before.track) || before.track->keys.size() != after.keys.size()) return false;
    auto candidate = std::make_shared<TimelineStoryboard>(*board);
    size_t key = 0;
    for (auto &time : candidate->times) {
        if (time >= 0) time = after.keys[key++].time;
    }
    if (!candidate->valid()) return false;
    if (candidate->times != board->times) board = std::move(candidate);
    return true;
}

namespace {
// The SRT split ends the current exposure at its previous boundary, then
// inserts one blank drawing there. Existing artwork moves one slot to the right.
bool splitShot(Document &doc, TimelineStoryboard &board, RasterTrack &track, int index)
{
    auto &keys = track.keys;
    const auto key = track.slot(board.times[index]);
    const auto next = key + 1;
    const int time = next == keys.end() ? key->time + track.lastHold : next->time;
    if (time > MaxTimelineTime || keys.back().time == MaxTimelineTime ||
        doc.width * doc.height > totalPixelLimit() / (doc.storedPlaneCount() + 1)) return false;
    for (auto it = next; it != keys.end(); ++it) ++it->time;
    keys.insert(next, {time, 0, std::make_shared<Raster>(doc.width, doc.height)});
    for (auto &mapped : board.times) if (mapped >= time) ++mapped;
    board.times.insert(board.times.begin() + index + 1, time);
    doc.animation->current = time;
    return true;
}

void removeShot(Document &doc, TimelineStoryboard &board, RasterTrack &track, int index)
{
    const auto key = track.slot(board.times[index]);
    if (track.keys.size() == 1) {
        // Keep the animation track when the last shot disappears, without
        // re-attaching its blank placeholder to any of the hidden captions.
        *key = {key->time, 0, std::make_shared<Raster>(doc.width, doc.height)};
    } else {
        track.keys.erase(key);
    }
    board.times[index] = -1;
}

bool importShots(Document &doc, TimelineStoryboard &board, int64_t id, std::u16string name)
{
    if (name.empty() || name.size() > MaxNameLength || board.count < 1 || board.count > MaxStoryboardCues ||
        !doc.fitsCanvas(doc.width, doc.height, 1) ||
        doc.width * doc.height > totalPixelLimit() / (doc.storedPlaneCount() + board.count)) return false;
    board.single = true;
    board.fps = doc.animation->fps;
    board.times.resize(board.count);
    std::iota(board.times.begin(), board.times.end(), 0);

    Layer layer;
    layer.name = std::move(name);
    layer.id = id;
    layer.image = std::make_shared<Raster>(doc.width, doc.height);
    auto track = std::make_shared<RasterTrack>();
    track->keys.reserve(board.count);
    for (int time : board.times) track->keys.push_back({time, 0, layer.image});
    layer.track = std::move(track);
    doc.active = int(doc.layers.size());
    doc.layers.push_back(std::move(layer));
    doc.animation->storyboardId = id;
    doc.animation->current = 0;
    return true;
}
} // namespace

bool DesktopRaster::editStoryboard(int64_t revision, StoryboardAction action, int index, StoryboardText script,
                                   int count, std::u16string name)
{
    using Action = StoryboardAction;
    if (revision != m_current.revision || !canChangeTime() || m_timeline || m_media ||
        (!m_current.animation && action != Action::Import)) return false;
    auto next = m_current;
    if (!next.animation) next.animation.emplace();
    auto &settings = *next.animation;
    const auto previous = settings.storyboard;
    if (action == Action::Clear) {
        if (!previous) return false;
        settings.storyboard.reset();
        settings.storyboardId = 0;
        commit(std::move(next));
        return true;
    }
    const bool importing = action == Action::Import;
    if (!importing && (!previous || index < 0 || index >= previous->count ||
                       (!previous->times.empty() && previous->times[index] < 0))) return false;
    auto board = importing ? std::make_shared<TimelineStoryboard>() : std::make_shared<TimelineStoryboard>(*previous);
    if (!importing) {
        const int row = next.indexOf(settings.storyboardId);
        if (row < 0 || !next.unlocked(row, action != Action::Caption) || next.layers[row].maskSelected) return false;
    }
    if (action != Action::Remove) {
        if (!importing && count != previous->count + int(action == Action::Split)) return false;
        board->script = std::move(script);
        board->scriptRevision = m_nextRevision;
        board->count = count;
    }

    size_t extra = 0;
    if (importing) {
        if (!importShots(next, *board, m_nextId, std::move(name))) return false;
    } else if (action == Action::Split || action == Action::Remove) {
        const int row = next.indexOf(settings.storyboardId);
        if (settings.marked(settings.storyboardId)) return false;
        auto &layer = next.layers[row];
        if (!layer.track || layer.alphaLocked || !previous->exact(*layer.track)) return false;
        auto track = std::make_shared<RasterTrack>(*layer.track);
        if (action == Action::Split) {
            if (!splitShot(next, *board, *track, index)) return false;
        } else {
            if (track->keys.size() == 1) extra = size_t(next.width) * next.height * sizeof(Pixel);
            removeShot(next, *board, *track, index);
        }
        layer.track = std::move(track);
        next.active = row;
    } else if (action != Action::Caption || !settings.storyboardId) {
        return false;
    }
    if (!board->valid()) return false;
    settings.storyboard = std::move(board);
    next.bindExposures();
    if (!next.updateTimelineRange()) return false;
    commit(std::move(next), extra);
    if (importing) ++m_nextId;
    return true;
}
} // namespace reverie::desktop
