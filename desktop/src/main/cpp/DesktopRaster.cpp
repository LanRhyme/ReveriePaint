// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopSelectionBlend.h"
#include "DesktopRaster.h"
#include "DesktopLayerRows.h"
#include "DesktopTimelineOnion.h"
#include "PixelAlpha.h"

#include <algorithm>
#include <new>
#include <stdexcept>
#include <unordered_set>

namespace reverie::desktop {

namespace {
// Set once during JVM class initialization, before any engine or preview can run.
PixelLimits pixelLimits{};
}

bool configurePixelLimits(const PixelLimits &limits)
{
    if (limits[0] <= 0 || limits[0] > 512 * 1024 * 1024) return false;
    for (int count = 1; count <= MaxLayers; ++count) {
        const int pixels = limits[count];
        if (pixels < 0 || pixels > MaxSide * MaxSide || pixels > limits[count - 1] ||
            pixels > limits[0] / count) return false;
    }
    if (pixelLimits[0]) return pixelLimits == limits;
    pixelLimits = limits;
    return true;
}

int totalPixelLimit()
{
    return pixelLimits[0];
}

bool validDimensions(int width, int height, int count)
{
    return width > 0 && width <= MaxSide && height > 0 && height <= MaxSide &&
           count > 0 && count <= MaxLayers && width * height <= pixelLimits[count];
}

#ifndef REVERIE_KRITA
uint32_t supportedBlendModes()
{
    return (1u << int(BlendMode::Count)) - 1;
}

Raster::Raster(int w, int h, Pixel background)
    : m_tiles(((w + Side - 1) / Side) * ((h + Side - 1) / Side)),
      m_width(w), m_height(h), m_cols((w + Side - 1) / Side)
{
    if (background) {
        auto solid = std::make_shared<Tile>(Side * Side, background);
        std::fill(m_tiles.begin(), m_tiles.end(), solid);
    }
}

int Raster::tileStride(int x) const
{
    return std::min(Side, m_width - x / Side * Side);
}

const Pixel *Raster::span(int x, int y) const
{
    const auto &tile = m_tiles[index(x, y)];
    return tile ? tile->data() + offset(x, y) : nullptr;
}

Pixel *Raster::detach(int x, int y)
{
    auto &tile = m_tiles[index(x, y)];
    if (!tile || tile.use_count() != 1) {
        const int length = tileStride(x) * std::min(Side, m_height - y / Side * Side);
        tile = tile ? std::make_shared<Tile>(tile->begin(), tile->begin() + length)
                    : std::make_shared<Tile>(length);
    }
    return tile->data() + offset(x, y);
}

#endif

Pixel Raster::pixel(int x, int y) const
{
    const auto *value = span(x, y);
    return value ? *value : 0;
}

void Raster::setPixel(int x, int y, Pixel color)
{
    *detach(x, y) = color;
}

void Raster::fillSpan(int left, int right, int y, Pixel color)
{
    for (int x = left; x < right;) {
        const int end = std::min(right, x + Side - x % Side);
        std::fill_n(detach(x, y), end - x, color);
        x = end;
    }
}

void Raster::readRow(int y, Pixel *out) const
{
    for (int x = 0; x < m_width; x += Side) {
        if (const auto *src = span(x, y)) std::copy_n(src, std::min(Side, m_width - x), out + x);
        else std::fill_n(out + x, std::min(Side, m_width - x), 0u);
    }
}

template<class Coverage>
static DirtyRect coverageBounds(const Raster &image, bool wholeIfPresent, Coverage coverage)
{
    DirtyRect bounds;
    Pixel row[MaxSide];
    for (int y = 0; y < image.height(); ++y) {
        image.readRow(y, row);
        int first = 0, end = image.width();
        while (first < end && !coverage(row[first])) ++first;
        if (first == end) continue;
        if (wholeIfPresent) return {0, 0, image.width(), image.height()};
        while (!coverage(row[end - 1])) --end;
        bounds = dirtyRectUnited(bounds, {first, y, end - first, 1});
    }
    return bounds;
}

DirtyRect Raster::alphaBounds(bool wholeIfPresent) const
{
    return coverageBounds(*this, wholeIfPresent, [](Pixel p) { return p >> 24; });
}

DirtyRect Raster::maskCoverageBounds() const
{
    return coverageBounds(*this, false, Layer::coverage);
}

void Raster::putRow(int y, const Pixel *in)
{
    for (int x = 0; x < m_width; x += Side) {
        const int length = std::min(Side, m_width - x);
        if (std::any_of(in + x, in + x + length, [](Pixel value) { return value != 0; })) {
            std::copy_n(in + x, length, detach(x, y));
        }
    }
}

#ifndef REVERIE_KRITA
size_t Raster::changeCost(const Raster &other) const
{
    size_t total = 0;
    for (size_t i = 0; i < m_tiles.size(); ++i) {
        if (m_tiles[i] == other.m_tiles[i]) continue;
        const size_t a = m_tiles[i] ? m_tiles[i]->size() : 0;
        const size_t b = other.m_tiles[i] ? other.m_tiles[i]->size() : 0;
        total += std::max(a, b) * sizeof(Pixel) + sizeof(Tile);
    }
    return total ? total + m_tiles.size() * sizeof(m_tiles[0]) : 0;
}

#endif

bool DesktopRaster::create(int width, int height, Pixel background,
                           std::u16string layerName, std::u16string backgroundName)
{
    if (!validDimensions(width, height, background ? 2 : 1)) return false;
    Document next;
    next.width = width;
    next.height = height;
    if (background) {
        // Match a new Android document without adding an undoable edit or locking imported layers.
        next.layers.push_back({0, std::move(backgroundName), true, true, 255,
                               std::make_shared<Raster>(width, height, background)});
        next.layers.back().background = true;
    }
    next.active = int(next.layers.size());
    next.layers.push_back({0, std::move(layerName), true, false, 255, std::make_shared<Raster>(width, height)});
    return replace(std::move(next));
}

// Legacy paper may contain artwork. Check every pixel, including partial tiles, but reuse the
// result across strokes and property changes that share the same immutable background device.
static Pixel solidBackground(const Document &doc, const Document &previous)
{
    for (const auto &layer : doc.layers) {
        if (!layer.background) continue;
        if (layer.depth || layer.mask || layer.alpha != LayerAlpha::Normal) return 0;
        const int old = previous.indexOf(layer.id);
        if (old >= 0) {
            const auto &prior = previous.layers[old];
            if (prior.image == layer.image && prior.depth == layer.depth && prior.mask == layer.mask &&
                prior.alpha == layer.alpha) return previous.backgroundColor;
        }
        const Pixel color = layer.image->pixel(0, 0);
        if ((color >> 24) != 255) return 0;
        for (int y = 0; y < doc.height; ++y) {
            for (int x = 0; x < doc.width; x += Raster::Side) {
                const auto *span = layer.image->span(x, y);
                const int count = std::min(Raster::Side, doc.width - x);
                if (!span || !std::all_of(span, span + count, [color](Pixel p) { return p == color; })) return 0;
            }
        }
        return color;
    }
    return 0;
}

bool DesktopRaster::replace(Document next, const std::vector<int> &selectionHosts, bool timeline)
{
    if (timeline && m_timeline) return false;
    if (!validDimensions(next.width, next.height, int(next.layers.size())) ||
        next.active < 0 || next.active >= int(next.layers.size())) return false;
    bool reference = false, background = false;
    std::unordered_set<std::u16string> identities;
    for (auto &layer : next.layers) {
        if ((layer.reference || layer.background) && layer.kind != LayerKind::Paint) return false;
        if (layer.reference && (reference || layer.background)) return false;
        if (layer.background && background) return false;
        // Older desktop builds allowed unlocking paper. A normal bottom layer has no such flag.
        if (layer.background) layer.locked = true;
        reference |= layer.reference;
        background |= layer.background;
        if (!layer.uuid.empty() && !identities.insert(layer.uuid).second) return false;
        if (!layer.maskUuid.empty() && (!layer.mask || !identities.insert(layer.maskUuid).second)) return false;
        if (layer.kind == LayerKind::Clone) {
            // The transfer protocol uses array indices. IDs belong to this engine session.
            if (layer.sourceId < 0 || layer.sourceId >= int(next.layers.size())) return false;
            layer.sourceId += m_nextId;
        }
        if (!supportsBlendMode(layer.blendMode) ||
            layer.name.size() > MaxNameLength || layer.opacity < 0 || layer.opacity > 255) return false;
    }
    int64_t id = m_nextId;
    for (auto &layer : next.layers) layer.id = id++;
    for (auto &layer : next.layers) if (layer.mask) layer.maskId = id++;
    // Archive layer positions are only meaningful during this transfer, before the first reorder.
    if (!selectionHosts.empty()) {
        if (!next.selections || selectionHosts.size() != next.selections->size()) return false;
        auto items = std::make_shared<StoredSelections>(*next.selections);
        for (size_t i = 0; i < items->size(); ++i) {
            const int host = selectionHosts[i];
            if (host < -1 || host >= int(next.layers.size())) return false;
            if (host >= 0) (*items)[i].hostId = next.layers[host].id;
        }
        next.selections = std::move(items);
    }
    if (!next.validSelections() || !next.resolveNodes()) return false;
    if (timeline) {
        // Preview and streaming imports both use a detached stack without history,
        // display buffers or stamp storage. Guard against edits during decoding.
        next.revision = m_current.revision;
        auto renderer = std::make_unique<DesktopRaster>();
        renderer->m_nextId = id;
        renderer->m_current = std::move(next);
        m_timeline = std::move(renderer);
        return true;
    }
    installDocument(std::move(next), id);
    return true;
}

void DesktopRaster::installDocument(Document next, int64_t nextId)
{
    next.backgroundColor = solidBackground(next, m_current);
    // Prepare everything before replacing any state, so a failed import is non-destructive.
    const int count = next.width * next.height;
    std::vector<Pixel> composite(count);
    std::vector<uint8_t> coverage(count);
    std::vector<uint8_t> frame(count * 4);
    // Reserve tip and downsampling storage once. Only initialized mask rows
    // are read, so opening a document need not touch the whole allocation.
    auto stamp = std::unique_ptr<Stamp>(new Stamp);
    m_nextId = nextId;
    next.revision = m_nextRevision++;
    next.storedSelectionRevision = next.selections ? next.revision : 0;
    next.selection = {};
    clearDocument();
    m_current = std::move(next);
    m_composite.swap(composite);
    m_coverage.swap(coverage);
    m_stamp = std::move(stamp);
    m_frame.swap(frame);
    markFull();
}

void DesktopRaster::close()
{
    clearDocument();
#ifdef REVERIE_KRITA
    m_library.reset();
#endif
}

void DesktopRaster::clearDocument()
{
    ++m_selectionRevision;
    cancelClipboardTransform();
    m_puppet.reset();
    resetSelectionModifiers();
    m_freehand = {};
    m_scratch.reset();
    m_filterArea = {};
    m_fill.reset();
    m_autoBlank.reset();
    m_timelineClipboard.reset();
    discardTimelineMedia();
    m_preview.reset();
#ifdef REVERIE_KRITA
    m_preset.reset();
    m_graph.reset();
#endif
    m_pigmentMixing = false;
    m_brushFlow = 1;
    m_current = {};
    m_projection = {};
    m_solo.reset();
    resetUndoHistory();
    m_dirty = {};
    m_damage = {};
    m_traceMask = {};
    m_traceDamage = {};
    m_brush = -1;
    m_eraseTip = false;
    m_liquify.reset();
    m_smudge.reset();
    m_wetStamp.reset();
    m_stamp.reset();
    m_surface.reset();
    m_maskTip.reset();
    std::vector<uint8_t>().swap(m_maskCoverage);
    std::vector<uint8_t>().swap(m_textureDepth);
    m_extent = {};
    std::vector<Pixel>().swap(m_composite);
    std::vector<uint8_t>().swap(m_frame);
    std::vector<uint8_t>().swap(m_thumbnail);
    std::vector<uint8_t>().swap(m_coverage);
}

void DesktopRaster::markFull()
{
    m_traceDamage = {};
    m_dirty = {};
    m_damage = {};
    appendOrCoalesce(m_dirty, {0, 0, m_current.width, m_current.height});
}

// REVP animations use Android's single-channel transparency masks. Store exactly the coverage
// shown by the live projection. Leave untouched pixels, static ORA data and the undo device alone.
static void storeAnimatedMaskCoverage(const Layer &before, Layer &after)
{
    if (!before.maskSelected || before.id != after.id || !before.mask || !after.mask ||
        before.mask == after.mask) return;
    const auto &source = *after.mask;
    const int width = source.width(), height = source.height();
    if (!before.mask->fits(width, height)) return;
    std::shared_ptr<Raster> converted;
    for (int top = 0; top < height; top += Raster::Side) {
        for (int left = 0; left < width; left += Raster::Side) {
            // Unchanged copy-on-write tiles share the same storage even on a large canvas.
            if (source.span(left, top) == before.mask->span(left, top)) continue;
            const int count = std::min(Raster::Side, width - left);
            for (int y = top; y < std::min(height, top + Raster::Side); ++y) {
                const auto *old = before.mask->span(left, y);
                const auto *row = source.span(left, y);
                for (int i = 0; i < count; ++i) {
                    const Pixel pixel = row ? row[i] : 0;
                    if (pixel == (old ? old[i] : 0)) continue;
                    const Pixel gray = Layer::maskGray(pixel);
                    if (gray == pixel) continue;
                    if (!converted) {
                        converted = std::make_shared<Raster>(source);
                        row = source.span(left, y); // Copying a Krita device releases its cursor.
                    }
                    converted->setPixel(left + i, y, gray);
                }
            }
        }
    }
    if (converted) after.mask = std::move(converted);
}

void DesktopRaster::commit(Document next, size_t cost, bool restoreSelection)
{
    // Refresh clone aliases and derived images before touching the old state or its history.
    if (!next.resolveNodes(true) || !next.updateTimelineRange()) throw std::logic_error("Invalid layer tree");
    if (m_current.animation && next.animation) {
        storeAnimatedMaskCoverage(m_current.layers[m_current.active], next.layers[next.active]);
    }
    cost += m_current.timelineChangeCost(next);
    next.backgroundColor = solidBackground(next, m_current);
    for (const auto &layer : m_current.layers) {
        cost += sizeof(Layer) + sizeof(char16_t) *
            (layer.name.size() + layer.uuid.size() + layer.maskName.size() + layer.maskUuid.size());
        if (layer.pattern) {
            const int index = next.indexOf(layer.id);
            if (index < 0 || next.layers[index].pattern != layer.pattern) cost += layer.pattern->size() * sizeof(Pixel);
        }
        if (layer.ink) {
            const int index = next.indexOf(layer.id);
            cost += layer.ink->historyCost(index < 0 ? nullptr : next.layers[index].ink.get());
        }
        if (layer.textJson || layer.panelJson) {
            // Only charge the old payload when a replacement or deletion leaves it owned by history.
            const int index = next.indexOf(layer.id);
            if (layer.textJson && (index < 0 || next.layers[index].textJson != layer.textJson)) {
                cost += layer.textJson->size() * sizeof(char16_t);
            }
            if (layer.panelJson && (index < 0 || next.layers[index].panelJson != layer.panelJson)) {
                cost += layer.panelJson->size() * sizeof(char16_t);
            }
        }
    }
    if (next.layers.size() < m_current.layers.size()) next.removeOrphanedSelections();
    cost += m_current.selectionChangeCost(next);
    if (restoreSelection && m_current.selection.shape) {
        const auto &shape = *m_current.selection.shape;
        cost += shape.bytes();
    }
    if (next.selections != m_current.selections || next.width != m_current.width || next.height != m_current.height) {
        next.storedSelectionRevision = m_nextRevision;
    }
    // Allocate the history slot first. Moving the existing document then cannot fail.
    m_undo.emplace_back();
    m_transformSelection = {};
    cancelClipboardTransform();
    m_freehand = {};
    // Ordinary steps always inherit the current selection on undo and redo.
    if (!restoreSelection) m_current.selection = {};
    else {
        ++m_selectionRevision;
        m_selectionBase = {};
    }
    m_selectionPreview.reset();
    m_undo.back() = {std::move(m_current), cost, restoreSelection};
    m_undoBytes += cost;
    next.revision = m_nextRevision++;
    m_current = std::move(next);
    m_redo.clear();
    trimUndo();
    // During a stroke only the preview's dirty pixels matter, and it becomes the final frame.
    if (!painting()) markFull();
}

// A solid fill is compact until the first real pixel change. Changing its tag in the
// same history step keeps undo, redo and saved projects consistent with the visible plane.
size_t Layer::applyPixelEdit(std::shared_ptr<Raster> output)
{
    if (!maskSelected && !hasExposure()) return 0;
    const size_t bytes = output->changeCost(*target());
    if (!bytes) return 0;
    if (!maskSelected && kind == LayerKind::Fill) {
        // A same-color dab can detach tiles without altering their contents. Only compare
        // detached spans, once, when committing the first edit to a solid layer.
        bool changed = false;
        for (int y = 0; !changed && y < output->height(); ++y) {
            for (int x = 0; x < output->width(); x += Raster::Side) {
                const auto *span = output->span(x, y);
                if (span == image->span(x, y)) continue;
                const int length = std::min(Raster::Side, output->width() - x);
                if (span ? std::any_of(span, span + length, [this](Pixel p) { return p != argument; })
                         : argument != 0) {
                    changed = true;
                    break;
                }
            }
        }
        if (!changed) return 0;
        kind = LayerKind::PaintedFill;
    }
    if (track && !maskSelected) {
        // Detach this key's entry, even if a duplicate points to the same immutable device.
        auto updated = std::make_shared<RasterTrack>(*track);
        updated->keys[exposure].image = output;
        track = std::move(updated);
    }
    target() = std::move(output);
    return bytes;
}

void DesktopRaster::commitLayer(std::shared_ptr<Raster> image, const SelectionRegion *selection)
{
    commitLayerAt(m_current.active, std::move(image), selection);
}

void DesktopRaster::commitLayerAt(int index, std::shared_ptr<Raster> image, const SelectionRegion *selection)
{
    auto next = m_current;
    const size_t bytes = next.layers[index].applyPixelEdit(std::move(image));
    if (!bytes) {
        if (selection) commitSelection(*selection);
        return;
    }
    if (selection) next.selection = *selection;
    commit(std::move(next), bytes, selection != nullptr);
}

void DesktopRaster::resetUndoHistory()
{
    m_transformSelection = {};
    m_undo.clear();
    m_redo.clear();
    m_undoBytes = 0;
}

bool DesktopRaster::clearUndoHistory(int expectedUndo, int expectedRedo)
{
    if (painting() || m_freehand.image || m_selectionPreview || m_current.layers.empty() ||
        (!canUndo() && !canRedo()) ||
        undoCount() != expectedUndo || redoCount() != expectedRedo) return false;
    // History owns whole document snapshots, including layer metadata, masks and saved selections.
    resetUndoHistory();
    // Neither stack can restore a larger canvas now. Brush scratch is lazily prepared
    // on the next stroke. Preserve the current projection and any pending dirty regions.
    const size_t count = size_t(m_current.width) * m_current.height;
    if (m_maskCoverage.capacity() > count) std::vector<uint8_t>().swap(m_maskCoverage);
    if (m_textureDepth.capacity() > count) std::vector<uint8_t>().swap(m_textureDepth);
    if (m_stamp) m_stamp->colors.release();
    const auto compact = [](auto &buffer, size_t size) {
        if (buffer.capacity() <= size) return;
        buffer.resize(size);
        try {
            buffer.shrink_to_fit();
        } catch (const std::bad_alloc &) {
            // The buffer is still usable. A later cleanup can retry the allocation.
        }
    };
    compact(m_coverage, count);
    compact(m_composite, count);
    compact(m_frame, count * 4);
    return true;
}

void DesktopRaster::setUndoLimit(int limit)
{
    m_undoLimit = size_t(std::clamp(limit, 10, 200));
    trimUndo();
}

void DesktopRaster::trimUndo()
{
    constexpr size_t maxHistoryBytes = 128u * 1024 * 1024;
    // Even an all-layer transformation exceeding the soft budget must remain reversible.
    while (m_undo.size() > 1 && (m_undo.size() > m_undoLimit || m_undoBytes > maxHistoryBytes)) {
        m_undoBytes -= m_undo.front().bytes;
        m_undo.pop_front();
    }
}

bool DesktopRaster::commitSelection(SelectionRegion next, SelectionBaseline *baseline)
{
    const bool changed = !m_current.selection.sameAs(next);
    if (changed) {
        // Record only the previous live mask. A selection never changes the saved content revision.
        auto &step = m_undo.emplace_back();
        cancelClipboardTransform();
        step.restoreSelection = true;
        step.selectionOnly = true;
        step.bytes = m_current.selection.shape ? m_current.selection.shape->bytes() : 0;
        step.state.selection = std::move(m_current.selection);
        m_freehand = {};
        m_undoBytes += step.bytes;
        m_redo.clear();
        trimUndo();
    }
    m_transformSelection = {};
    // A new baseline can have the same visible outline but different fractional coverage.
    ++m_selectionRevision;
    m_current.selection = std::move(next);
    // Even an unchanged result can come from a new raw mask. Adopt it before dropping the preview.
    if (baseline) {
        if (baseline != &m_selectionBase) m_selectionBase = std::move(*baseline);
        m_current.selection.modifierKey = m_selectionBase.result.modifierKey = m_nextModifierKey++;
    } else {
        m_selectionBase = {};
        m_current.selection.modifierKey = 0;
    }
    m_selectionPreview.reset();
    return changed;
}

void DesktopRaster::stashTransformSelection(bool recorded)
{
    m_transformSelection = std::move(m_current.selection);
    m_transformSelection.modifierKey = 0;
    m_current.selection = {};
    m_selectionBase = {};
    m_selectionPreview.reset();
    if (!recorded) {
        // Confirming an identity transform must never attach a mask to an unrelated edit.
        ++m_selectionRevision;
        return;
    }
    // The commit already bumped the selection revision and charged the source mask.
    auto &step = m_undo.back();
    step.transformSelection = m_transformSelection;
    if (m_transformSelection.shape && m_transformSelection.shape != step.state.selection.shape) {
        const auto extra = m_transformSelection.shape->bytes();
        step.bytes += extra;
        m_undoBytes += extra;
        trimUndo();
    }
}

bool DesktopRaster::resolveTransformSelection(bool restore)
{
    if (!hasTransformSelection()) return false;
    if (restore) {
        if (painting() || m_freehand.image || m_selectionPreview || !dirtyRectEmpty(m_current.selection)) return false;
        m_current.selection = std::move(m_transformSelection);
        ++m_selectionRevision;
    }
    m_transformSelection = {};
    return true;
}

void DesktopRaster::restoreHistory(History &step, History &inverse)
{
    m_transformSelection = {};
    cancelClipboardTransform();
    m_freehand = {};
    // Redo can restore the latest modifier result. A different result must start from its own coverage.
    if (step.restoreSelection) {
        ++m_selectionRevision;
        if (!step.selectionOnly) m_selectionBase = {};
    }
    m_selectionPreview.reset();
    if (step.selectionOnly) {
        inverse.restoreSelection = true;
        inverse.selectionOnly = true;
        inverse.bytes = m_current.selection.shape ? m_current.selection.shape->bytes() : 0;
        inverse.state.selection = std::move(m_current.selection);
        m_current.selection = std::move(step.state.selection);
    } else {
        inverse = {std::move(m_current), step.bytes, step.restoreSelection};
        m_current = std::move(step.state);
        if (!step.restoreSelection) m_current.selection = std::move(inverse.state.selection);
        markFull();
    }
    if (!dirtyRectEmpty(step.transformSelection)) {
        // Both masks belong to this edit. Another transform's prompt may have hidden the
        // live mask in between two redos, so the live value cannot reconstruct the inverse.
        inverse.transformSelection = m_current.selection;
        inverse.state.selection = std::move(step.transformSelection);
        inverse.bytes = step.bytes;
    }
}

bool DesktopRaster::undo()
{
    if (!canUndo()) return false;
    restoreHistory(m_undo.back(), m_redo.emplace_back());
    m_undoBytes -= m_undo.back().bytes;
    m_undo.pop_back();
    return true;
}

bool DesktopRaster::redo()
{
    if (!canRedo()) return false;
    restoreHistory(m_redo.back(), m_undo.emplace_back());
    const auto &post = m_undo.back().transformSelection;
    if (!dirtyRectEmpty(post)) {
        m_transformSelection = post;
        m_current.selection = {};
        m_selectionBase = {};
    }
    m_undoBytes += m_undo.back().bytes;
    m_redo.pop_back();
    trimUndo();
    return true;
}

bool DesktopRaster::editable(int index, bool requireVisible, bool allowMissingExposure) const
{
    if (!hasLayer(index) || painting()) return false;
    const auto &layer = m_current.layers[index];
    if (layer.background || !m_current.unlocked(index, requireVisible)) return false;
    if (layer.maskSelected) return layer.mask && !layer.maskLocked && (!requireVisible || layer.maskEnabled);
    return layer.supportsPixelEdits() && (layer.hasExposure() || allowMissingExposure) && !layer.textJson;
}

bool DesktopRaster::canEditWholeLayer(int index) const
{
    return editable(index) && !m_current.layers[index].maskSelected && !m_current.layers[index].alphaLocked;
}

bool DesktopRaster::canInsertLayer() const
{
    if (painting() || !hasLayer(m_current.active)) return false;
    const auto &layer = m_current.layers[m_current.active];
    const bool child = layer.kind == LayerKind::Group;
    return (!child || layer.depth < MaxDepth) &&
           m_current.unlocked(child ? m_current.active : m_current.parentOf(m_current.active)) &&
           m_current.fitsCanvas(m_current.width, m_current.height, 1);
}

static void insertPaintPlane(Document &next, int64_t id, std::u16string name,
                             std::shared_ptr<Raster> image, TextJson textJson)
{
    const auto &selected = next.layers[next.active];
    const bool child = selected.kind == LayerKind::Group;
    Layer layer{id, std::move(name), true, false, 255, std::move(image)};
    layer.depth = selected.depth + int(child);
    if (!child) {
        next.inheritClipping(next.active, layer);
        ++next.active;
    }
    layer.textJson = std::move(textJson);
    next.layers.insert(next.layers.begin() + next.active, std::move(layer));
}

// Replace the old glyphs before projecting groups, masks, clones and effects. The live stack,
// frame tiles, history and active selection are untouched until the user explicitly commits.
bool DesktopRaster::prepareTextPreview(Document &next, int64_t revision, int64_t layerId,
                                       std::shared_ptr<Raster> image) const
{
    if (!image || painting() || m_selectionPreview || revision != m_current.revision ||
        !image->fits(m_current.width, m_current.height)) return false;
    next = m_current;
    if (!layerId) {
        if (!canInsertLayer()) return false;
        insertPaintPlane(next, m_nextId, {}, std::move(image), {});
    } else {
        const int index = next.indexOf(layerId);
        if (!hasLayer(index) || !next.unlocked(index, true)) return false;
        auto &layer = next.layers[index];
        if (!layer.textJson || layer.alphaLocked || layer.maskSelected) return false;
        layer.image = std::move(image);
        next.active = index;
    }
    return next.resolveNodes();
}

void DesktopRaster::insertLayer(std::u16string name, std::shared_ptr<Raster> image, bool clearSelection,
                                std::shared_ptr<Raster> afterCut, TextJson textJson, NewCel cel)
{
    auto next = m_current;
    size_t cost = 0;
    if (afterCut) {
        cost = next.layers[next.active].applyPixelEdit(std::move(afterCut));
    }
    if (clearSelection) next.selection = {};
    insertPaintPlane(next, m_nextId, std::move(name), std::move(image), std::move(textJson));
    if (cel != NewCel::None) next.initializeCel(next.layers[next.active], cel == NewCel::Imported);
    commit(std::move(next), cost, clearSelection);
    ++m_nextId;
}

bool DesktopRaster::addLayer(std::u16string name)
{
    if (!canInsertLayer() || name.size() > MaxNameLength) return false;
    insertLayer(std::move(name), std::make_shared<Raster>(m_current.width, m_current.height), false, {}, {}, NewCel::Blank);
    return true;
}

bool DesktopRaster::setTextLayer(int64_t revision, int64_t layerId, std::u16string name,
                                 std::shared_ptr<Raster> image, TextJson json)
{
    // The host lays out the entire layer asynchronously. Never attach an old projection to a new document.
    if (painting() || m_selectionPreview || revision != m_current.revision || name.size() > MaxNameLength ||
        bool(json) != bool(image)) return false;
    if (json && (json->empty() || json->size() > MaxTextLength ||
                 !image->fits(m_current.width, m_current.height))) return false;
    if (!layerId) {
        if (!json || !canInsertLayer()) return false;
        insertLayer(std::move(name), std::move(image), false, {}, std::move(json));
        return true;
    }

    const int index = m_current.indexOf(layerId);
    if (!hasLayer(index) || !m_current.unlocked(index, true)) return false;
    const auto &layer = m_current.layers[index];
    if (!layer.textJson || layer.alphaLocked || layer.maskSelected) return false;
    if (!json) {
        // Removing the last object clears the paint plane, leaving its mask, name and stack position intact.
        image = std::make_shared<Raster>(m_current.width, m_current.height);
        name = layer.name;
    }
    auto next = m_current;
    next.active = index;
    auto &target = next.layers[index];
    target.image = std::move(image);
    target.textJson = std::move(json);
    target.name = std::move(name);
    const size_t cost = target.image->changeCost(*layer.image);
    commit(std::move(next), cost);
    return true;
}

std::shared_ptr<Raster> DesktopRaster::positionedImage(int width, int height, int x, int y,
                                                        const ReadPixels &read) const
{
    if (!read || !validDimensions(width, height, 1) || x <= -width || y <= -height ||
        x >= m_current.width || y >= m_current.height) return {};
    // Read only intersecting spans. The decoded input can be much larger than
    // the canvas, and a second full-size copy of it would be unnecessary.
    const int left = std::max(x, 0), right = std::min(x + width, m_current.width);
    const int top = std::max(y, 0), bottom = std::min(y + height, m_current.height);
    auto image = std::make_shared<Raster>(m_current.width, m_current.height);
    Pixel row[MaxSide]{};
    for (int i = top; i < bottom; ++i) {
        if (!read((i - y) * width + left - x, right - left, row + left)) return {};
        image->putRow(i, row);
    }
    return image;
}

bool DesktopRaster::importLayer(std::u16string name, int width, int height, int x, int y, const ReadPixels &read)
{
    if (!canInsertLayer() || name.size() > MaxNameLength) return false;
    auto image = positionedImage(width, height, x, y, read);
    if (!image) return false;
    insertLayer(std::move(name), std::move(image), true, {}, {}, NewCel::Imported);
    return true;
}

bool DesktopRaster::beginClipboardTransform(int64_t revision, int64_t layerId, int width, int height, int x, int y,
                                            const ReadPixels &read)
{
    if (!editable() || m_selectionPreview || !m_clipboard.source.layers.empty() ||
        revision != m_current.revision) return false;
    const auto &target = m_current.layers[m_current.active];
    if (target.id != layerId || target.maskSelected || target.alphaLocked) return false;
    auto image = positionedImage(width, height, x, y, read);
    if (!image) return false;
    const auto bounds = image->alphaBounds();
    if (dirtyRectEmpty(bounds)) return false;

    // Clipboard alpha already includes the original selection. Puppet and pixel sampling both use this
    // isolated document without the destination's selection, masks, or other selected layers.
    Document source;
    source.width = m_current.width;
    source.height = m_current.height;
    source.revision = revision;
    source.active = 0;
    source.layers.push_back({layerId, {}, true, false, 255, std::move(image)});
    m_clipboard.source = std::move(source);
    m_clipboard.bounds = bounds;
    return true;
}

bool DesktopRaster::pasteClipboardLayer(int64_t revision, std::u16string name, int width, int height, int x, int y,
                                       const ReadPixels &read)
{
    if (painting() || m_selectionPreview || !m_clipboard.source.layers.empty() || !hasLayer(m_current.active) ||
        revision != m_current.revision || name.size() > MaxNameLength ||
        !m_current.fitsCanvas(m_current.width, m_current.height, 1)) return false;
    auto image = positionedImage(width, height, x, y, read);
    if (!image || dirtyRectEmpty(image->alphaBounds(true))) return false;

    // The active layer may be inside a hidden or locked group. Always add the fallback at root level.
    auto next = m_current;
    next.active = int(next.layers.size());
    next.layers.push_back({m_nextId, std::move(name), true, false, 255, std::move(image)});
    next.selection = {};
    commit(std::move(next), 0, true);
    ++m_nextId;
    return true;
}

bool DesktopRaster::selectLayer(int index)
{
    if (painting() || !hasLayer(index)) return false;
    m_transformSelection = {};
    m_selectionPreview.reset();
    cancelClipboardTransform();
    if (index != m_current.active || m_current.layers[index].maskSelected) m_freehand = {};
    m_current.layers[m_current.active].maskSelected = false;
    m_current.active = index;
    return true;
}

bool DesktopRaster::setLayerVisible(int index, bool visible)
{
    if (painting() || !hasLayer(index)) return false;
    if (m_current.layers[index].visible == visible) return true;
    auto next = m_current;
    next.layers[index].visible = visible;
    commit(std::move(next));
    return true;
}

bool DesktopRaster::setLayerLocked(int index, bool locked)
{
    if (painting() || !hasLayer(index)) return false;
    if (m_current.layers[index].locked == locked) return true;
    if (m_current.layers[index].background) return false;
    auto next = m_current;
    next.layers[index].locked = locked;
    commit(std::move(next));
    return true;
}

bool DesktopRaster::setLayerColorLabel(int index, int label)
{
    if (painting() || !hasLayer(index) || label < 0 || label > 8 || m_current.layers[index].background) return false;
    if (m_current.layers[index].colorLabel == label) return true;
    auto next = m_current;
    next.layers[index].colorLabel = label;
    commit(std::move(next));
    return true;
}

bool DesktopRaster::setLayerOpacity(int index, int opacity)
{
    if (painting() || !hasLayer(index) || m_current.layers[index].background ||
        opacity < 0 || opacity > 255) return false;
    if (m_current.layers[index].opacity == opacity) return true;
    auto next = m_current;
    next.layers[index].opacity = opacity;
    commit(std::move(next));
    return true;
}

bool DesktopRaster::setLayerAlphaLocked(int index, bool locked)
{
    if (painting() || !hasLayer(index)) return false;
    const auto &layer = m_current.layers[index];
    if (layer.background || !layer.supportsPixelEdits()) return false;
    if (layer.alphaLocked == locked) return true;
    if (locked && layer.textJson) return false;
    auto next = m_current;
    next.layers[index].alphaLocked = locked;
    commit(std::move(next));
    return true;
}

bool DesktopRaster::setLayerBlendMode(int index, BlendMode mode)
{
    if (painting() || !hasLayer(index) || m_current.layers[index].background ||
        !supportsBlendMode(mode)) return false;
    if (m_current.layers[index].blendMode == mode) return true;
    auto next = m_current;
    next.layers[index].blendMode = mode;
    commit(std::move(next));
    return true;
}

bool DesktopRaster::renameLayer(int index, std::u16string name)
{
    if (painting() || !hasLayer(index) || m_current.layers[index].background ||
        name.size() > MaxNameLength) return false;
    if (m_current.layers[index].name == name) return true;
    auto next = m_current;
    next.layers[index].name = std::move(name);
    commit(std::move(next));
    return true;
}

// Straight source-over. Keep the denominator exact until the final channel rounding.
Pixel DesktopRaster::over(Pixel dst, Pixel src, unsigned alpha)
{
    if (!alpha) return dst;
    if (alpha == 255 || !(dst >> 24)) return (src & 0xffffffu) | (alpha << 24);
    const unsigned a = alpha * 255;
    const unsigned b = (dst >> 24) * (255 - alpha);
    const unsigned sum = a + b;
    const auto channel = [=](int shift) {
        return ((((src >> shift) & 255) * a + ((dst >> shift) & 255) * b + sum / 2) / sum) << shift;
    };
    return (((sum + 127) / 255) << 24) | channel(16) | channel(8) | channel(0);
}

void DesktopRaster::compositeLayer(const Layer &layer, int left, int right, int y, Pixel *out,
                                   const OnionLayer *onion)
{
    const int row = y * m_current.width;
    if (!layer.visible || layer.opacity == 0) return;
    if (layer.projectedMotion) return drawMotion(layer, left, right, y, out);
    // For a group, out is its isolated projection. Only apply the mask here.
    const bool group = layer.kind == LayerKind::Group;
    const Raster *source = layer.image.get();
    const Raster *mask = layer.maskEnabled ? layer.mask.get() : nullptr;
    const auto &active = m_current.layers[m_current.active];
    // A raw solo view ignores the mask even during a brush, fill or warp preview on that mask.
    const auto *warp = m_brush == Liquify ? liquifyTarget(layer) : nullptr;
    bool live = m_brush != Liquify && painting() && (!layer.maskSelected || mask) &&
        (layer.id == active.id || (!active.maskSelected && layer.sourceId == active.id));
    if (live && m_autoBlank) source = m_autoBlank.get();
    if (live && m_preview) {
        (layer.maskSelected ? mask : source) = m_preview.get();
        live = false;
    }
    for (int x = left; x < right;) {
        const int end = std::min(right, x + Raster::Side - x % Raster::Side);
        Pixel behind[Raster::Side];
        const bool ghosts = onion && onion->draw(x, y, end - x, behind);
        const Pixel *src = group ? out + (x - left) : source->span(x, y);
        Pixel warped[Raster::Side];
        const Pixel *coverage = mask ? mask->span(x, y) : nullptr;
        if (warp) {
            auto &target = layer.maskSelected ? coverage : src;
            target = liquifySpan(*warp, x, y, end - x, target, warped);
        }
        if (src || live || ghosts) {
            for (int column = x; column < end; ++column) {
                const int at = row + column;
                Pixel color = src ? src[column - x] : 0;
                Pixel factor = coverage ? coverage[column - x] : 0;
                const auto amount = live ? m_current.selection.coverage(column, y) : 0;
                if (amount) {
                    auto &target = layer.maskSelected ? factor : color;
                    target = selectedStrokePixel(target, column, y, at, amount);
                }
                // The drawing, including a live erasure, covers the references. Apply mask,
                // layer opacity and blend mode only once to the resulting paint plane.
                if (ghosts && (color >> 24) != 255) color = over(behind[column - x], color, color >> 24);
                if (mask) color = Layer::masked(color, factor);
                if (group) {
                    out[column - left] = color;
                } else if (color >> 24) {
                    out[column - left] = layer.clipEnd >= 0
                        ? color : layerPixel(out[column - left], color, layer);
                }
            }
        }
        x = end;
    }
}

void DesktopRaster::projectArea(const Document &doc, DirtyRect rect, LayerArea &area, bool skipPaper,
                                const OnionView *onions, int offset)
{
    area.rect = rect;
    area.pixels.assign(rect.w * rect.h, 0);
    compositeStack<0>(doc, area.pixels.data(), rect.w * rect.h, rect.y, rect.x, nullptr,
                      [&](int index, Pixel *target) {
        const auto &layer = doc.layers[index];
        if (skipPaper && layer.background) return;
        const auto *ghosts = onions ? onions->layers[index + offset] : nullptr;
        if (layer.stroke && layer.stroke->opacity && !layer.projectedMotion) {
            drawLayerStroke(layer, rect, target, rect.w, ghosts);
            return;
        }
        for (int dy = 0; dy < rect.h; ++dy) {
            compositeLayer(layer, rect.x, rect.x + rect.w, rect.y + dy, target + dy * rect.w, ghosts);
        }
    }, &area);
}

#ifdef REVERIE_KRITA
bool DesktopRaster::usesGraph(const Document &doc)
{
    return !doc.hasAdjustments && !doc.maskCount &&
        std::none_of(doc.layers.begin(), doc.layers.end(), [](const Layer &layer) {
            // Keep pass-through clipping and parent alpha identical to live strokes
            // and previews by using the same stack with Krita's RGB8 operations.
            if (layer.passThrough || layer.motion || layer.stroke) return true;
            const auto mode = layer.blendMode;
            return layer.visible && (mode == BlendMode::LuminositySai || mode == BlendMode::Hue ||
                mode == BlendMode::Saturation || mode == BlendMode::Color || mode == BlendMode::Value);
        });
}
#endif

void DesktopRaster::refresh(const Document &source, const FrameView &view)
{
    // A view change (including a full-document export) invalidates the previous projection.
    // Within one view the ordinary damage list still limits live strokes to the touched pixels.
    if (!m_projection || !(view == *m_projection) ||
        (view.background == FrameView::TimelineExposures && m_projectionTime != source.playhead())) {
        markFull();
        m_solo.reset();
        m_projection = view;
        m_projectionTime = source.playhead();
    }
    // Selecting another device does not change the revision. A subsequent live stroke
    // must still go to the new target, independently of which layer is soloed.
    if (view.soloStack() && (!m_solo || m_solo->revision != source.revision || m_solo->active != source.active ||
        m_solo->playhead() != source.playhead() ||
        m_solo->layers[source.active].maskSelected != source.layers[source.active].maskSelected)) {
        m_solo = view.soloDocument(source);
    }
    const auto &unposed = m_solo ? *m_solo : source;
    const bool stack = view.active < 0 || view.soloStack() || view.timeline();
    std::optional<OnionView> onions;
    if (view.timeline() && needsRefresh()) {
        onions.emplace(unposed, view, m_autoBlank && m_autoBlank != unposed.layers[unposed.active].image);
    }
    std::optional<Document> posed;
    if (stack && needsRefresh() && unposed.hasMotion()) {
        // A local dab can move outside the damage rectangle through any ancestor transform.
        markFull();
        posed.emplace(unposed);
        if (!prepareMotion(*posed, onions ? &*onions : nullptr)) throw std::logic_error("Invalid motion tree");
    }
    const auto &doc = posed ? *posed : unposed;
    std::optional<Layer> maskPlane;
    if (view.background == FrameView::Mask) {
        // Treat mask pixels as a standalone plane so strokes follow the normal preview path.
        // Only a stroke on this mask is allowed to affect its isolated display.
        const auto &host = doc.layers[view.active];
        maskPlane.emplace();
        maskPlane->image = host.mask;
        if (host.maskSelected) maskPlane->id = host.id;
    }
    // Frame isolation, onion skins and uncommitted strokes use the same devices
    // but have their own transient projection, independent of the image graph.
#ifdef REVERIE_KRITA
    // The graph can retain hidden destination RGB under SAI or round-trip the
    // backdrop through RGB8 even under fully transparent component layers. Use
    // the same Krita ops and transparent-pixel skips as strokes, frames and previews.
    bool useGraph = false;
    if (view.active < 0 && !onions && !painting() && needsRefresh()) {
        useGraph = usesGraph(doc);
        if (useGraph) syncGraph(doc);
        else m_graph.reset();
    }
#else
    constexpr bool useGraph = false;
#endif
    // A stroke changes output on both sides of the touched rectangle. Expand once more to
    // supply every kernel with the source halo it needs. Publish only the inner rectangle.
    const int margin = stack ? doc.filterMargin + doc.strokeMargin : 0;
    if (!margin && !m_filterArea.pixels.empty()) m_filterArea = {};
    const auto expand = [&](DirtyRect r, int pad) {
        const int x = std::max(0, r.x - pad), y = std::max(0, r.y - pad);
        return DirtyRect{x, y, std::min(doc.width, r.x + r.w + pad) - x,
                        std::min(doc.height, r.y + r.h + pad) - y};
    };
    DirtyRectList pending;
    for (int i = 0; i < m_dirty.count; ++i) appendOrCoalesce(pending, expand(m_dirty.rects[i], margin));
    // Spatial effects need the complete source halo. Preserve the existing graph and filter
    // paths, and avoid a second pass when a view change already invalidated the whole canvas.
    const bool sparse = !m_traceDamage.empty() && !useGraph && !margin &&
        !(pending.count == 1 && pending.rects[0].w == doc.width && pending.rects[0].h == doc.height);
    if (!sparse && !m_traceDamage.empty()) appendOrCoalesce(pending, expand(m_traceDamage.bounds, margin));
    const auto refreshRect = [&](const DirtyRect &rect) {
        if (m_wetStamp) preserveWetProjection(rect);
        int bandEnd = rect.y;
        appendOrCoalesce(m_damage, rect);
#ifdef REVERIE_KRITA
        if (useGraph) project(rect);
#endif
        for (int y = rect.y; y < rect.y + rect.h; ++y) {
            const int row = y * doc.width;
            if (!useGraph && !margin) std::fill_n(m_composite.data() + row + rect.x, rect.w, 0u);
            const int right = rect.x + rect.w;
            Pixel *out = m_composite.data() + row + rect.x;
            if (margin) {
                if (y == bandEnd) {
                    // The outline reads its own halo. Only spatial adjustments need extra projected
                    // rows. Bound group and clipping surfaces for a full-canvas style preview.
                    const int band = doc.strokeMargin ? std::max(LayerStroke::BandHeight, doc.filterMargin) : rect.h;
                    bandEnd = std::min(y + band, rect.y + rect.h);
                    const auto bounds = expand({rect.x, y, rect.w, bandEnd - y}, doc.filterMargin);
                    projectArea(doc, bounds, m_filterArea, false, onions ? &*onions : nullptr);
                }
                const auto &area = m_filterArea.rect;
                const int src = (y - area.y) * area.w + rect.x - area.x;
                std::copy_n(m_filterArea.pixels.data() + src, rect.w, out);
            } else if (maskPlane) {
                compositeLayer(*maskPlane, rect.x, right, y, out);
                std::transform(out, out + rect.w, out, Layer::maskGray);
            } else if (!useGraph && stack) {
                const int stride = (doc.hasGroups || doc.hasClips || doc.hasAdjustments)
                    ? Raster::Side : rect.w;
                for (int x = rect.x; x < right; x += stride) {
                    const int end = std::min(x + stride, right);
                    compositeStack<Raster::Side>(doc, out + (x - rect.x), end - x, y, x, nullptr,
                                                [&](int index, Pixel *target) {
                        compositeLayer(doc.layers[index], x, end, y, target,
                                       onions ? onions->layers[index] : nullptr);
                    });
                }
            } else if (!useGraph) {
                view.visit([&](int index, const Pixel *tint) {
                    if (tint) compositeGhost(doc.layers[index], *tint, view.tint, rect.x, right, y);
                    else compositeLayer(doc.layers[index], rect.x, right, y, out);
                });
            }
            for (int x = rect.x; x < rect.x + rect.w; ++x) {
                const int at = row + x;
                const Pixel color = m_composite[at];
                const unsigned alpha = color >> 24;
                // A single paint layer can be its own projection. Do not expose
                // hidden RGB to the picker or exports after erasing a pixel.
                if (!alpha) m_composite[at] = 0;
                auto *out = m_frame.data() + at * 4;
                out[0] = PixelAlpha::premultiply(color & 255, alpha);
                out[1] = PixelAlpha::premultiply((color >> 8) & 255, alpha);
                out[2] = PixelAlpha::premultiply((color >> 16) & 255, alpha);
                out[3] = uint8_t(alpha);
            }
        }
    };
    for (int i = 0; i < pending.count; ++i) refreshRect(pending.rects[i]);
    if (sparse) m_traceDamage.visit(refreshRect);
    if (!m_traceDamage.empty()) m_traceDamage = {};
    m_dirty.count = 0;
}

const Pixel *DesktopRaster::render()
{
    refresh(m_current);
    return m_composite.data();
}

const uint8_t *DesktopRaster::renderFrame()
{
    refresh(m_current);
    return m_frame.data();
}

void DesktopRaster::refreshPreview(const Document &preview, const FrameView &view)
{
    try {
        refresh(preview, view);
    } catch (...) {
        markFull();
#ifdef REVERIE_KRITA
        m_graph.reset();
#endif
        throw;
    }
}

void DesktopRaster::refreshFilterTiles(const Document &preview, const FrameView &view)
{
    // Filter parameters and mappings have no FrameView key. Recompose for every request,
    // then leave the frame readable by tileFrame() but never reusable by a pick or redraw.
    m_projection.reset();
    refreshPreview(preview, view);
    m_projection.reset();
    m_solo.reset();
    m_damage.count = 0;
}

bool DesktopRaster::beginAdjustmentTiles(int index, NodeAction action, int value, bool original,
                                         const Mapping &mapping)
{
    Document preview;
    if (!prepareAdjustment(preview, index, action, value, mapping, original)) return false;
    refreshFilterTiles(preview, {});
    return true;
}

DirtyRectList DesktopRaster::beginRenderTiles(bool forceFull, const FrameView &view)
{
    if (view.opacityIndex >= 0) {
        if (painting() || !hasLayer(view.opacityIndex) || m_current.layers[view.opacityIndex].background ||
            view.opacity < 0 || view.opacity > 255) throw std::invalid_argument("Invalid layer opacity preview");
        // Only the small layer descriptors change. Pixels, history and the current document
        // remain untouched. A filter crossing zero changes the required projection margin.
        Document preview = m_current;
        auto &layer = preview.layers[view.opacityIndex];
        layer.opacity = view.opacity;
        if (layer.kind == LayerKind::Adjustment && !preview.resolveNodes())
            throw std::logic_error("Invalid adjustment preview");
        refreshPreview(preview, view);
    } else {
        refresh(m_current, view);
    }
    DirtyRectList result = m_damage;
    if (forceFull) {
        result = {};
        appendOrCoalesce(result, {0, 0, m_current.width, m_current.height});
    }
    m_damage.count = 0;
    return result;
}

Pixel DesktopRaster::pick(int x, int y)
{
    return inside(x, y) ? render()[y * m_current.width + x] : 0;
}

Pixel DesktopRaster::pickSolo(int x, int y, int index, int mode)
{
    const FrameView view{index, mode};
    if (!inside(x, y) || mode >= -1 || !view.valid(m_current)) return 0;
    refresh(m_current, view);
    return m_composite[y * m_current.width + x];
}

} // namespace reverie::desktop
