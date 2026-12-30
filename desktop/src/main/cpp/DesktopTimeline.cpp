// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>
#include <cmath>

namespace reverie::desktop {
namespace {
bool validTime(int time) { return time >= 0 && time <= MaxTimelineTime; }
bool validTag(int tag) { return tag >= 0 && tag <= 3; }
bool validHold(int hold) { return hold > 0 && hold <= MaxTimelineExposures; }

bool validRange(const AnimationSettings &settings)
{
    return settings.fps >= 1 && settings.fps <= 240 && validTime(settings.current) &&
        validTime(settings.first) && validTime(settings.last) && settings.first <= settings.last &&
        settings.last - settings.first < MaxTimelineExposures;
}

bool validCamera(const TimelineCamera &camera)
{
    if (camera.size() > MaxCameraKeys) return false;
    int previous = -1;
    const auto withinBounds = [](float value) { return std::abs(value) <= 1000000.f; };
    for (const auto &key : camera) {
        if (key.time <= previous || !validTime(key.time) || !(key.scale > .05f && key.scale <= 20.f) ||
            !withinBounds(key.tx) || !withinBounds(key.ty) || !withinBounds(key.rotation)) return false;
        previous = key.time;
    }
    return true;
}

bool validSettings(const AnimationSettings &settings)
{
    if (!validRange(settings) || !validCamera(settings.cameraKeys())) return false;
    const auto &cycles = settings.cycleList();
    if (cycles.size() > MaxTimelineCycles) return false;

    // AnimationCycleModel.expand repeats the intersection, including the first
    // play. Keep the original intervals intact, even outside a custom range.
    int previous = -1;
    int64_t exposures = settings.last - settings.first + 1;
    for (const auto &cycle : cycles) {
        if (cycle.startFrame <= previous || cycle.endFrame < cycle.startFrame || cycle.endFrame > MaxTimelineTime ||
            cycle.plays < 2 || cycle.plays > MaxCyclePlays) return false;
        const int first = std::max(settings.first, cycle.startFrame);
        const int last = std::min(settings.last, cycle.endFrame);
        if (first <= last) exposures += int64_t(last - first + 1) * (cycle.plays - 1);
        if (exposures > MaxTimelineExposures) return false;
        previous = cycle.endFrame;
    }
    return true;
}

std::shared_ptr<const TimelineCycles> sharedCycles(TimelineCycles cycles)
{
    if (cycles.empty()) return {};
    return std::make_shared<const TimelineCycles>(std::move(cycles));
}

std::shared_ptr<const TimelineCamera> sharedCamera(TimelineCamera camera)
{
    if (camera.empty()) return {};
    return std::make_shared<const TimelineCamera>(std::move(camera));
}

bool sameExposures(const Document &doc, int time)
{
    if (time == doc.playhead()) return true;
    if (doc.hasMotion()) return false;
    for (const auto &layer : doc.layers) {
        if (!layer.track) continue;
        // Duplicates can share the same image, yet the next stroke must target
        // the key under the playhead. Compare keys, not raster pointers.
        const auto *active = layer.exposure < 0 ? nullptr : &layer.track->keys[layer.exposure];
        if (doc.exposureAt(layer, time) != active) return false;
    }
    return true;
}

// Each operation prepares a private index. Copies can share a device until
// Layer::applyPixelEdit publishes new tiles for one exposure.
bool editKeys(RasterTrack &track, TimelineAction action, int time, int value, Document &doc)
{
    auto &keys = track.keys;
    if (action == TimelineAction::Hold) {
        if (!validHold(value)) return false;
        track.lastHold = value;
        return true;
    }
    if (action == TimelineAction::Onion) {
        if (value != 0 && value != 1) return false;
        track.onion = value != 0;
        return true;
    }
    if (!validTime(time)) return false;
    const auto it = track.slot(time);
    const bool occupied = it != keys.end() && it->time == time;
    if (action == TimelineAction::Blank || action == TimelineAction::Duplicate) {
        if (occupied) return false;
        const auto *previous = action == TimelineAction::Duplicate ? track.frameAt(time) : nullptr;
        RasterKey key{time, 0, previous ? previous->image : std::make_shared<Raster>(doc.width, doc.height)};
        keys.insert(it, std::move(key));
        doc.animation->current = time;
        return true;
    }
    if (!occupied) return false;
    switch (action) {
    case TimelineAction::Remove:
        if (keys.size() == 1) return false;
        keys.erase(it);
        return true;
    case TimelineAction::Tag:
        if (!validTag(value)) return false;
        it->tag = value;
        return true;
    case TimelineAction::Move:
    case TimelineAction::Copy: {
        if (!validTime(value)) return false;
        auto target = track.slot(value);
        if (target != keys.end() && target->time == value) return false;
        RasterKey key{value, it->tag, it->image};
        if (action == TimelineAction::Move) {
            keys.erase(it);
            target = track.slot(value);
        }
        keys.insert(target, std::move(key));
        doc.animation->current = value;
        return true;
    }
    default:
        return false;
    }
}
} // namespace

std::vector<RasterKey>::iterator RasterTrack::slot(int time)
{
    return std::lower_bound(keys.begin(), keys.end(), time,
                            [](const RasterKey &key, int t) { return key.time < t; });
}

const RasterKey *RasterTrack::frameAt(int time) const
{
    const auto it = std::upper_bound(keys.begin(), keys.end(), time,
                                     [](int t, const RasterKey &key) { return t < key.time; });
    return it == keys.begin() ? nullptr : &*(it - 1);
}

void Layer::mapImages(const std::function<std::shared_ptr<const Raster>(const Raster &)> &transform)
{
    if (!storesPixels()) return;
    if (!track) {
        image = transform(*image);
        return;
    }
    auto mapped = std::make_shared<RasterTrack>(*track);
    for (auto &key : mapped->keys) key.image = transform(*key.image);
    track = std::move(mapped);
    if (exposure >= 0) {
        image = track->keys[exposure].image;
    } else {
        // The separate transparent plane before the first key only needs the new bounds.
        const auto &first = *track->keys.front().image;
        if (!image->fits(first.width(), first.height())) {
            image = std::make_shared<Raster>(first.width(), first.height());
        }
    }
}

int Document::storedPlaneCount() const
{
    int count = planeCount();
    for (const auto &layer : layers) {
        if (layer.track) count += int(layer.track->keys.size()) - 1;
    }
    return count;
}

bool Document::fitsCanvas(int w, int h, int addedPlanes) const
{
    if (!validDimensions(w, h, planeCount() + addedPlanes)) return false;
    // A key does not occupy a layer slot. The exposed plane is already counted
    // once per track, even when the playhead currently precedes the first key.
    return !animation || w * h <= totalPixelLimit() / (storedPlaneCount() + addedPlanes);
}

const RasterKey *Document::exposureAt(const Layer &layer, int time) const
{
    if (!layer.track) return nullptr;
    // Keep the original key time. Clearing the marker restores the empty lead-in exactly.
    if (layer.track->keys.size() == 1 && timelineStatic(layer.id)) return &layer.track->keys.front();
    return layer.track->frameAt(time);
}

void Document::bindExposures()
{
    std::shared_ptr<const Raster> empty;
    for (auto &layer : layers) {
        if (!layer.track) continue;
        const auto *key = exposureAt(layer, animation->current);
        if (!key && !empty) empty = std::make_shared<Raster>(width, height);
        layer.exposure = key ? int(key - layer.track->keys.data()) : -1;
        layer.image = key ? key->image : empty;
    }
}

// A structural edit can duplicate or remove entire animated branches. Derive
// the automatic range and validate the binding before touching the undo stack.
bool Document::updateTimelineRange()
{
    if (!animation) return !hasMotion();
    // Structural edits can remove a marked layer. Undo restores both its ID and marker.
    for (auto *id : {&animation->backgroundId, &animation->foregroundId}) {
        if (!*id) continue;
        const int index = indexOf(*id);
        if (index < 0 || (layers[index].track && layers[index].track->keys.size() > 1)) *id = 0;
    }
    if (animation->storyboardId) {
        const int index = indexOf(animation->storyboardId);
        if (index < 0 || !layers[index].track) animation->storyboardId = 0;
    }
    int first = MaxTimelineTime, last = 0, count = 0, poses = 0;
    for (const auto &layer : layers) {
        if (layer.motion) {
            // The binary records are validated once at the JNI boundary, then shared read-only.
            if (!layer.canMove() || layer.uuid.empty() || layer.projectedMotion) return false;
            poses += layer.motion->count();
            if (poses > MaxTotalMotionKeys) return false;
            first = std::min(first, layer.motion->frame(0));
            last = std::max(last, layer.motion->frame(layer.motion->count() - 1));
        }
        if (!layer.track) continue;
        const auto &keys = layer.track->keys;
        if (!layer.animatable() || keys.empty() || keys.size() > size_t(MaxTimelineKeys - count)) return false;
        const auto *key = exposureAt(layer, animation->current);
        if (layer.exposure != (key ? int(key - keys.data()) : -1) || (key && layer.image != key->image)) return false;
        count += int(keys.size());
        first = std::min(first, keys.front().time);
        last = std::max(last, keys.back().time + layer.track->lastHold - 1);
    }
    if (!count && !poses) {
        // Unlink attached assets explicitly before deleting the last track.
        if (animation->storyboard || animation->audio) return false;
        animation.reset();
        return true;
    }
    if (!animation->custom) {
        animation->first = count ? first : 0;
        animation->last = last;
    }
    return validSettings(*animation) && fitsCanvas(width, height);
}

size_t Document::timelineChangeCost(const Document &next) const
{
    if (!animation) return 0;
    size_t bytes = 0;
    if (animation->storyboard && (!next.animation || animation->storyboard != next.animation->storyboard)) {
        const auto &board = *animation->storyboard;
        bytes += sizeof(TimelineStoryboard) + (board.times.capacity() + board.legacyRanges.capacity()) * sizeof(int);
        if (!next.animation || !next.animation->storyboard || next.animation->storyboard->script != board.script) {
            bytes += board.script->capacity() * sizeof(char16_t);
        }
    }
    const auto *afterAudio = next.animation ? next.animation->audio.get() : nullptr;
    if (animation->audio && animation->audio.get() != afterAudio) {
        const auto &audio = *animation->audio;
        bytes += sizeof(TimelineAudio) + audio.manifest->capacity() * sizeof(char16_t) +
                 audio.sources.capacity() * sizeof(AudioAsset);
        for (const auto &source : audio.sources) {
            if (!afterAudio || std::find(afterAudio->sources.begin(), afterAudio->sources.end(), source)
                               == afterAudio->sources.end()) bytes += source->capacity();
        }
    }
    if (animation->cycles && (!next.animation || next.animation->cycles != animation->cycles)) {
        bytes += sizeof(TimelineCycles) + animation->cycles->capacity() * sizeof(TimelineCycle);
    }
    if (animation->camera && (!next.animation || next.animation->camera != animation->camera)) {
        bytes += sizeof(TimelineCamera) + animation->camera->capacity() * sizeof(TimelineCameraKey);
    }
    for (const auto &layer : layers) {
        if (!layer.track && !layer.motion) continue;
        const int i = next.indexOf(layer.id);
        if (layer.motion && (i < 0 || next.layers[i].motion != layer.motion)) {
            bytes += sizeof(TimelineMotion) + layer.motion->bytes.capacity();
        }
        if (!layer.track) continue;
        const auto *after = i < 0 ? nullptr : next.layers[i].track.get();
        if (after == layer.track.get()) continue;
        const auto count = layer.track->keys.size();
        bytes += sizeof(RasterTrack) + layer.track->keys.capacity() * sizeof(RasterKey);
        // Pixel edits charge detached tiles. A removed layer already accounts
        // for its displayed plane, leaving only the other keys to charge here.
        const size_t retained = after ? after->keys.size() : 1;
        if (count > retained) bytes += (count - retained) * width * height * sizeof(Pixel);
    }
    return bytes;
}

bool DesktopRaster::setAutoKeyframes(bool enabled)
{
    if (m_autoKeyframes == enabled) return true;
    if (painting() || m_freehand.image) return false;
    m_autoKeyframes = enabled;
    return true;
}

bool DesktopRaster::prepareStrokeTarget(std::shared_ptr<const Raster> &blank, bool vectorBrush) const noexcept
{
    if (!hasLayer(m_current.active)) return false;
    const auto &layer = m_current.layers[m_current.active];
    const bool isolate = m_current.auxiliaryShot(layer);
    const bool automatic = m_autoKeyframes && !m_current.storyboardTrack(layer.id);
    if (targetsVector()) return vectorBrush && !painting() && vectorWritable();
    if (!editable(m_current.active, true, isolate || automatic)) return false;
    if (isolate) {
        if (m_freehand.image) {
            if (!freehandTargetMatches()) return false;
            blank = m_freehand.blank;
            return true;
        }
        if (m_timeline || !canChangeTime()) return false;
        // Check capacity before accepting a stroke. Stage only the current shot on pen-up,
        // so cancel, a fitted fallback and the undo stack never see a half-created cel.
        try {
            auto candidate = m_current;
            if (!candidate.isolateShot(candidate.active)) return false;
            if (candidate.layers[candidate.active].track != layer.track) blank = layer.image;
        } catch (...) {
            return false;
        }
        return true;
    }
    if (!automatic) return true;
    if (!layer.track || layer.maskSelected || m_current.timelineStatic(layer.id) ||
        m_current.storyboardTrack(layer.id)) return true;
    const int time = m_current.playhead();
    if (layer.exposure >= 0 && layer.track->keys[layer.exposure].time == time) return true;

    // Fitted paths replay the original pen-down. They must sample the same blank
    // as the freehand fallback, including when the first key is still ahead.
    if (m_freehand.image) {
        if (!freehandTargetMatches() || !m_freehand.blank) return false;
        blank = m_freehand.blank;
        return true;
    }
    if (m_timeline || !canChangeTime()) return false;

    // Reject an impossible split before the first dab. Falling back to the held
    // image would silently overwrite the previous key. Keys don't use layer slots.
    int keys = 0;
    for (const auto &row : m_current.layers) {
        if (row.track) keys += int(row.track->keys.size());
    }
    const int planes = m_current.storedPlaneCount() + 1;
    if (keys >= MaxTimelineKeys || m_current.width * m_current.height > totalPixelLimit() / planes) return false;
    auto settings = *m_current.animation;
    if (!settings.custom) {
        settings.first = std::min(settings.first, time);
        settings.last = std::max(settings.last, time + layer.track->lastHold - 1);
        if (!validSettings(settings)) return false;
    }
    // Some pen-down entry points are intentionally allocation-free and do not
    // have a throwing JNI boundary. Keep the optional device allocation local.
    try {
        blank = std::make_shared<Raster>(m_current.width, m_current.height);
    } catch (...) {
        return false;
    }
    return true;
}

void DesktopRaster::setStrokeBlank(std::shared_ptr<const Raster> blank)
{
    if (!m_autoBlank && !blank) return;
    m_autoBlank = std::move(blank);
    // The old exposure, clone aliases and onion references can change far beyond the dab.
    markFull();
}

size_t DesktopRaster::strokeChangeCost(const Raster &image, const Raster *blank, DirtyRect bounds) const
{
    const auto bytes = image.changeCost(blank ? *blank : *m_current.layers[m_current.active].target());
    if (!blank || !bytes || blank == m_current.layers[m_current.active].image.get()) return bytes;
    // A Krita preset may touch fully transparent tiles even when every dab was
    // clipped or erased. Test the affected area, never the whole held image.
    for (int y = bounds.y; y < bounds.y + bounds.h; ++y) {
        for (int x = bounds.x; x < bounds.x + bounds.w;) {
            const auto *pixels = image.span(x, y);
            const int end = std::min(bounds.x + bounds.w, x + Raster::Side - x % Raster::Side);
            if (pixels && std::any_of(pixels, pixels + (end - x), [](Pixel p) { return p >> 24; })) return bytes;
            x = end;
        }
    }
    return 0;
}

bool DesktopRaster::commitStrokeImage(std::shared_ptr<Raster> image, const Raster *blank, DirtyRect bounds)
{
    // Only endVectorStroke can install a projection together with its editable path.
    if (targetsVector()) return false;
    // An empty fitted path must leave the saved freehand stroke available.
    if (!blank) {
        if (m_freehand.image && !strokeChangeCost(*image, nullptr, bounds)) return false;
        commitLayer(std::move(image));
        return true;
    }
    const auto cost = strokeChangeCost(*image, blank, bounds);
    if (!cost) return !m_freehand.image;
    auto next = m_current;
    auto &layer = next.layers[next.active];
    if (blank == layer.image.get() && next.auxiliaryShot(layer)) {
        if (!next.isolateShot(next.active)) return false;
        if (!layer.applyPixelEdit(std::move(image))) return !m_freehand.image;
        commit(std::move(next), cost);
        return true;
    }
    if (!layer.track || layer.maskSelected) return false;
    const int time = next.playhead();
    auto track = std::make_shared<RasterTrack>(*layer.track);
    const auto it = track->slot(time);
    if (it != track->keys.end() && it->time == time) return false;
    layer.exposure = int(it - track->keys.begin());
    track->keys.insert(it, RasterKey{time, 0, image});
    layer.track = std::move(track);
    layer.image = std::move(image);
    // No intermediate empty key. The single commit updates range, clones and
    // revision, and retains the pre-stroke exposure and playhead for undo.
    commit(std::move(next), cost);
    return true;
}

bool DesktopRaster::canChangeTime() const
{
    return !painting() && !m_freehand.image && !m_selectionPreview && m_clipboard.source.layers.empty() &&
        dirtyRectEmpty(m_transformSelection);
}

bool DesktopRaster::stageTimelineKey(int index, int time, int tag, int lastHold, bool onion,
                                     std::shared_ptr<const Raster> image)
{
    if (!m_timeline || !m_timeline->hasLayer(index) || !validTime(time) || !validTag(tag) ||
        !validHold(lastHold) || !image) return false;
    auto &doc = m_timeline->m_current;
    auto &layer = doc.layers[index];
    if (!layer.animatable() || !image->fits(doc.width, doc.height)) return false;

    auto &tracks = m_timeline->m_stagedTracks;
    if (tracks.empty()) tracks.resize(doc.layers.size());
    auto &track = tracks[index];
    const bool first = track.keys.empty();
    if (!first && (track.keys.back().time >= time || track.lastHold != lastHold || track.onion != onion)) return false;
    int keys = 1, planes = doc.planeCount() + int(!first);
    for (const auto &other : tracks) {
        if (other.keys.empty()) continue;
        keys += int(other.keys.size());
        planes += int(other.keys.size()) - 1;
    }
    if (keys > MaxTimelineKeys || doc.width * doc.height > totalPixelLimit() / planes) return false;
    track.keys.push_back({time, tag, std::move(image)});
    if (first) {
        track.lastHold = lastHold;
        track.onion = onion;
        // Drop the redundant archive snapshot, including aliases held by clones.
        layer.image = track.keys.front().image;
        for (auto &other : doc.layers) {
            if (other.kind == LayerKind::Clone && other.sourceId == layer.id) other.image = layer.image;
        }
    }
    return true;
}

bool DesktopRaster::installTimeline(int fps, int first, int last, int current, bool custom, TimelineCycles cycles,
                                    TimelineCamera camera, int background, int foreground,
                                    std::shared_ptr<TimelineStoryboard> storyboard, int storyboardRow,
                                    std::shared_ptr<TimelineAudio> audio)
{
    if (!m_timeline || !canChangeTime()) return false;
    if (m_timeline->m_stagedTracks.empty() && !m_timeline->m_current.hasMotion()) return false;
    auto next = m_timeline->m_current;
    if (next.layers.front().id != m_nextId || next.revision != m_current.revision) return false;
    next.animation = AnimationSettings{
        fps, first, last, current, custom, sharedCycles(std::move(cycles)), sharedCamera(std::move(camera))
    };
    // Validate the expanded exposure budget after deriving the automatic track range.
    if (!validRange(*next.animation)) return false;
    for (size_t i = 0; i < m_timeline->m_stagedTracks.size(); ++i) {
        const auto &track = m_timeline->m_stagedTracks[i];
        if (!track.keys.empty()) next.layers[i].track = std::make_shared<RasterTrack>(track);
    }
    if (storyboard) {
        if (!storyboard->valid()) return false;
        if (storyboardRow != -1) {
            if (storyboardRow < 0 || storyboardRow >= int(next.layers.size()) || !next.layers[storyboardRow].track) {
                return false;
            }
            next.animation->storyboardId = next.layers[storyboardRow].id;
        }
        storyboard->scriptRevision = m_nextRevision;
        next.animation->storyboard = std::move(storyboard);
    }
    if (audio) {
        audio->revision = m_nextRevision;
        next.animation->audio = std::move(audio);
    }
    if (background != -1 && background == foreground) return false;
    const auto marker = [&](int row, int64_t &id) {
        if (row == -1) return true;
        if (row < 0 || row >= int(next.layers.size())) return false;
        const auto &layer = next.layers[row];
        if (layer.track && layer.track->keys.size() > 1) return false;
        id = layer.id;
        return true;
    };
    if (!marker(background, next.animation->backgroundId) || !marker(foreground, next.animation->foregroundId)) {
        return false;
    }
    next.bindExposures();
    if (!next.updateTimelineRange() || !next.animation || !next.resolveNodes()) return false;
    // The staged document already owns validated IDs, mask hosts, selections
    // and clone links. Publish once without assigning those IDs a second time.
    installDocument(std::move(next), m_timeline->m_nextId);
    releaseTimeline();
    return true;
}

bool DesktopRaster::setTimelineAudio(int64_t revision, std::shared_ptr<TimelineAudio> audio)
{
    if (revision != m_current.revision || !m_current.animation || m_timeline || m_media || !canChangeTime()) {
        return false;
    }
    const auto &before = m_current.animation->audio;
    if (!before && !audio) return true;
    if (before && audio && *before->manifest == *audio->manifest && before->sources == audio->sources) return true;
    auto next = m_current;
    if (audio) audio->revision = m_nextRevision;
    next.animation.value().audio = std::move(audio);
    commit(std::move(next));
    return true;
}

bool DesktopRaster::seekTimeline(int time)
{
    if (!m_current.animation || !validTime(time) || !canChangeTime() || m_timeline) return false;
    if (sameExposures(m_current, time)) {
        m_current.animation->current = time;
        return true;
    }
    auto next = m_current;
    next.animation->current = time;
    next.bindExposures();
    if (!next.resolveNodes()) return false;
    // Scrubbing changes the projected devices but is not an edit. Preserve the
    // content revision, undo/redo branches and selection modifier baseline.
    m_current = std::move(next);
    m_puppet.reset();
    markFull();
    return true;
}

bool DesktopRaster::renderTimelineAt(int time, int width, int height, const WriteRow &write, bool hideBackground)
{
    if (!m_current.animation || !validTime(time) || !write || painting() ||
        width < 1 || width > m_current.width || height < 1 || height > m_current.height) return false;
    // Export observes committed devices only. Leave the editor's playhead, tile
    // damage, solo view and graph untouched even when the consumer aborts.
    // The protected paper flag is unrelated to a pinned animation background or an ordinary bottom layer.
    const auto &layers = m_current.layers;
    const auto paper = hideBackground ? std::find_if(layers.begin(), layers.end(), [](const Layer &layer) {
        return layer.background && layer.visible;
    }) : layers.end();
    if (paper == layers.end() && sameExposures(m_current, time)) {
        return renderSizedRows(m_current, width, height, write);
    }
    auto frame = m_current;
    if (paper != layers.end()) frame.layers[paper - layers.begin()].visible = false;
    frame.animation->current = time;
    frame.bindExposures();
    if (!frame.resolveNodes()) return false;
    return renderSizedRows(frame, width, height, write);
}

bool DesktopRaster::editTimeline(int64_t revision, int64_t layerId, TimelineAction action, int time, int value)
{
    if (m_current.revision != revision || !canChangeTime() || m_timeline) return false;
    const int index = m_current.indexOf(layerId);
    if (index < 0 || !m_current.unlocked(index, true)) return false;
    const auto &layer = m_current.layers[index];
    if (!layer.animatable() || layer.maskSelected || m_current.timelineStatic(layer.id)) return false;
    auto next = m_current;
    if (m_current.storyboardShots(layerId)) {
        switch (action) {
        case TimelineAction::Enable:
        case TimelineAction::Tag:
        case TimelineAction::Onion:
        case TimelineAction::Hold:
            break;
        case TimelineAction::Move: {
            const auto *key = layer.track->frameAt(time);
            const auto *at = layer.track->frameAt(value);
            if (!key || (at != key && at != (key == layer.track->keys.data() ? nullptr : key - 1))) return false;
            break;
        }
        default:
            return false;
        }
    }
    if (action == TimelineAction::Enable) {
        if (layer.track) return true;
        auto track = std::make_shared<RasterTrack>();
        track->keys.push_back({0, 0, layer.image});
        next.layers[index].track = std::move(track);
        if (!next.animation) next.animation.emplace();
    } else {
        if (!layer.track) return false;
        if (action == TimelineAction::Hold && layer.track->lastHold == value) return true;
        if (action == TimelineAction::Onion && int(layer.track->onion) == value) return true;
        if (action == TimelineAction::Tag) {
            const auto *key = layer.track->frameAt(time);
            if (key && key->time == time && key->tag == value) return true;
        }
        auto track = std::make_shared<RasterTrack>(*layer.track);
        if (!editKeys(*track, action, time, value, next)) return false;
        if (action == TimelineAction::Move && !next.retimeStoryboard(layer, *track)) return false;
        next.layers[index].track = std::move(track);
    }
    next.bindExposures();
    if (!next.updateTimelineRange()) return false;
    commit(std::move(next));
    return true;
}

bool DesktopRaster::setTimelineSettings(int64_t revision, int fps, int first, int last, bool custom)
{
    if (m_current.revision != revision || !m_current.animation || !canChangeTime() || m_timeline) return false;
    const auto &before = *m_current.animation;
    auto next = m_current;
    next.animation->fps = fps;
    next.animation->first = first;
    next.animation->last = last;
    next.animation->custom = custom;
    if (!validRange(*next.animation) || !next.updateTimelineRange()) return false;
    if (before.custom == custom && before.fps == fps &&
        before.first == next.animation->first && before.last == next.animation->last) return true;
    commit(std::move(next));
    return true;
}

bool DesktopRaster::setTimelineCycles(int64_t revision, TimelineCycles cycles)
{
    if (m_current.revision != revision || !m_current.animation || !canChangeTime() || m_timeline) return false;
    if (cycles == m_current.animation->cycleList()) return true;
    auto next = m_current;
    next.animation->cycles = sharedCycles(std::move(cycles));
    if (!validSettings(*next.animation)) return false;
    commit(std::move(next));
    return true;
}

bool DesktopRaster::setTimelineCamera(int64_t revision, TimelineCamera camera)
{
    if (m_current.revision != revision || !m_current.animation || !canChangeTime() || m_timeline) return false;
    if (!validCamera(camera)) return false;
    if (camera == m_current.animation->cameraKeys()) return true;
    auto next = m_current;
    next.animation->camera = sharedCamera(std::move(camera));
    commit(std::move(next));
    return true;
}
} // namespace reverie::desktop
