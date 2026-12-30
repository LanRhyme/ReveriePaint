// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

namespace reverie::desktop {

// Return the number of consecutive frames the editor can hold. -1 indicates a stale or protected target.
// Decoders can reject an oversized input before allocating a frame. Never truncate it to fit.
int DesktopRaster::beginTimelineMedia(int64_t revision, int64_t layerId, int start, int fps)
{
    const auto &doc = m_current;
    if (m_media || !canChangeTime() || m_timeline || doc.revision != revision || !hasLayer(doc.active) ||
        start != (doc.animation ? doc.playhead() : 0) || fps != (doc.animation ? doc.animation->fps : 12)) return -1;
    const auto &layer = doc.layers[doc.active];
    if (layer.id != layerId || !layer.animatable() || layer.maskSelected || layer.alphaLocked ||
        !doc.unlocked(doc.active, true) || doc.timelineStatic(layerId) ||
        doc.storyboardShots(layerId)) return -1;

    auto track = layer.track ? std::make_shared<RasterTrack>(*layer.track) : std::make_shared<RasterTrack>();
    // Importing to a static layer later than frame 0 must retain its drawing before the first imported image.
    if (!layer.track) track->keys.push_back({0, 0, layer.image});
    int keys = int(!layer.track);
    for (const auto &row : doc.layers) {
        if (row.track) keys += int(row.track->keys.size());
    }
    int planes = doc.storedPlaneCount();
    const int planeLimit = totalPixelLimit() / (doc.width * doc.height);
    constexpr int maxImportFrames = 300;
    int limit = 0;
    auto slot = track->slot(start);
    for (; limit < maxImportFrames && start + limit <= MaxTimelineTime; ++limit) {
        if (slot != track->keys.end() && slot->time == start + limit) {
            ++slot;
        } else {
            ++keys;
            ++planes;
        }
        if (keys > MaxTimelineKeys || planes > planeLimit) break;
    }
    if (limit > 0) m_media = TimelineMedia{revision, layerId, start, limit, std::move(track)};
    return limit;
}

bool DesktopRaster::stageTimelineMedia(std::shared_ptr<const Raster> image)
{
    if (!m_media || m_media->count >= m_media->limit || m_current.revision != m_media->revision ||
        !image || !image->fits(m_current.width, m_current.height)) return false;
    auto &batch = *m_media;
    const int time = batch.start + batch.count;
    auto slot = batch.track->slot(time);
    if (slot != batch.track->keys.end() && slot->time == time) {
        // Keep the user's tag and account for the replaced image held by the undo snapshot.
        slot->image = std::move(image);
        batch.replacedBytes += size_t(m_current.width) * m_current.height * sizeof(Pixel);
    } else {
        batch.track->keys.insert(slot, RasterKey{time, 0, std::move(image)});
    }
    ++batch.count;
    return true;
}

bool DesktopRaster::commitTimelineMedia(int count)
{
    if (!m_media || count < 1 || count != m_media->count || !canChangeTime() || m_timeline ||
        m_current.revision != m_media->revision || !hasLayer(m_current.active) ||
        m_current.layers[m_current.active].id != m_media->layerId ||
        (m_current.animation && m_current.playhead() != m_media->start)) return false;
    auto next = m_current;
    if (!next.animation) next.animation.emplace();
    auto &layer = next.layers[next.active];
    if (layer.maskSelected) return false;
    layer.track = m_media->track;
    next.bindExposures();
    if (!next.updateTimelineRange()) return false;
    const size_t bytes = m_media->replacedBytes;
    m_media.reset();
    commit(std::move(next), bytes);
    return true;
}

} // namespace reverie::desktop
