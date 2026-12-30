// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#include "DesktopSelectionBlend.h"

namespace reverie::desktop {

std::shared_ptr<const VectorInk> VectorInk::extend(const VectorInk *previous, InkBlock data, InkCounts count)
{
    const InkCounts prior = previous ? previous->counts : InkCounts{};
    size_t size = previous ? previous->bytes : 0;
    // A mixed drawing is always written as v2. First append upgrades v1 points and headers.
    if (previous && previous->blocks.size() == 1 && previous->blocks.front()->size() >= 8 &&
        (*previous->blocks.front())[3] == 1) {
        size = 16u + 12u * prior.strokes + 36u * prior.points;
    }
    if (!data || data->empty() || data->size() > MaxBytes - size ||
        count.strokes < 0 || count.strokes > 65536 - prior.strokes ||
        count.points < count.strokes || count.points > 1000000 - prior.points ||
        count.patches < 0 || count.patches > 262144 - prior.patches ||
        count.patchPixels < count.patches || count.patchPixels > MaxPatchPixels - prior.patchPixels ||
        (previous && count.strokes == 0)) return {};
    auto ink = std::make_shared<VectorInk>();
    ink->counts = {prior.strokes + count.strokes, prior.points + count.points,
                   prior.patches + count.patches, prior.patchPixels + count.patchPixels};
    ink->bytes = size + data->size();
    if (previous) {
        ink->blocks.reserve(previous->blocks.size() + 1);
        ink->blocks.assign(previous->blocks.begin(), previous->blocks.end());
    }
    ink->blocks.push_back(std::move(data));
    return ink;
}

size_t VectorInk::historyCost(const VectorInk *next) const
{
    if (this == next) return 0;
    size_t cost = sizeof(VectorInk) + sizeof(InkBlock) * blocks.size();
    // The only prefix-preserving operation is an append. Replacement uses a fresh base block.
    if (!next || next->blocks.size() != blocks.size() + 1 ||
        (!blocks.empty() && blocks.back() != next->blocks[blocks.size() - 1])) cost += bytes;
    return cost;
}

bool DesktopRaster::targetsVector() const
{
    if (!m_current.hasVectors || !hasLayer(m_current.active)) return false;
    const auto &target = m_current.layers[m_current.active];
    return target.ink && !target.maskSelected;
}

bool DesktopRaster::vectorWritable() const
{
    return targetsVector() && m_current.unlocked(m_current.active, true) && !m_selectionPreview &&
           !m_freehand.image && !m_autoBlank;
}

bool DesktopRaster::vectorStrokeBounds(DirtyRect &out) const
{
    if (!vectorWritable() || m_eraseTip || m_copyCount ||
        !((m_brush >= Round && m_brush <= Pencil) || (m_brush >= Calligraphy && m_brush <= Pigment) ||
          (m_brush == StampBrush && m_stamp && !m_stamp->erase))) return false;
    out = m_extent;
    return true;
}

bool DesktopRaster::readVectorPatch(DirtyRect rect, Pixel *out) const
{
    DirtyRect bounds;
    if (!out || !vectorStrokeBounds(bounds) || rect.w < 1 || rect.h < 1 || rect.w > 128 || rect.h > 128 ||
        rect.x < 0 || rect.x > m_current.width - rect.w || rect.y < 0 || rect.y > m_current.height - rect.h) {
        return false;
    }
    // Keep straight ARGB on transparent black. The existing projection must not leak into
    // an individual stroke: erasing a crossing on Android would otherwise uncover a ghost copy.
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        for (int x = rect.x; x < rect.x + rect.w; ++x) {
            const int i = y * m_current.width + x;
            const unsigned amount = m_current.selection.coverage(x, y);
            *out++ = m_coverage[i] && amount ? selectedStrokePixel(0, x, y, i, amount) : 0;
        }
    }
    return true;
}

bool DesktopRaster::endVectorStroke(int64_t layerId, InkBlock data, InkCounts counts)
{
    DirtyRect bounds;
    if (!vectorStrokeBounds(bounds) || dirtyRectEmpty(bounds) || counts.patches < counts.strokes ||
        m_current.layers[m_current.active].id != layerId) return false;
    auto next = m_current;
    auto &layer = next.layers[next.active];
    layer.ink = VectorInk::extend(layer.ink.get(), std::move(data), counts);
    if (!layer.ink || !next.resolveNodes(true)) return false;
    auto painted = paintedStroke();
    const auto cost = layer.image->changeCost(*painted);
    layer.image = std::move(painted);
    // Overlapping opaque strokes can have identical pixels while their paths differ.
    commit(std::move(next), cost);
    cancelStroke();
    return true;
}

bool DesktopRaster::replaceVectorInk(int64_t revision, int64_t layerId, std::shared_ptr<Raster> image,
                                     InkBlock data, InkCounts counts)
{
    if (painting() || revision != m_current.revision || !vectorWritable() ||
        m_current.layers[m_current.active].id != layerId ||
        !image || !image->fits(m_current.width, m_current.height)) return false;
    auto next = m_current;
    auto &layer = next.layers[next.active];
    layer.ink = VectorInk::extend(nullptr, std::move(data), counts);
    if (!layer.ink || !next.resolveNodes(true)) return false;
    const auto cost = layer.image->changeCost(*image);
    layer.image = std::move(image);
    commit(std::move(next), cost);
    return true;
}

bool DesktopRaster::pasteVectorSelection(int64_t revision, int64_t selection, int64_t layerId,
                                         Layer picked, const Layer &remainder)
{
    if (painting() || !vectorWritable() || m_current.revision != revision || !canInsertLayer() ||
        dirtyRectEmpty(m_current.selection) || selection != m_selectionRevision ||
        m_current.layers[m_current.active].id != layerId || picked.name.size() > MaxNameLength ||
        !picked.ink || !picked.ink->counts.strokes || !picked.image ||
        !picked.image->fits(m_current.width, m_current.height)) return false;
    auto next = m_current;
    auto &source = next.layers[next.active];
    size_t cost = 0;
    if (remainder.ink) {
        if (!remainder.image || !remainder.image->fits(next.width, next.height)) return false;
        cost = source.image->changeCost(*remainder.image);
        source.ink = remainder.ink;
        source.image = remainder.image;
    }
    picked.id = m_nextId;
    picked.depth = source.depth;
    next.inheritClipping(next.active, picked);
    next.layers.insert(next.layers.begin() + next.active + 1, std::move(picked));
    ++next.active;
    next.selection = {};
    // Validate total bytes, patch work and layer capacity before detaching the source.
    if (!next.resolveNodes(true)) return false;
    commit(std::move(next), cost, true);
    ++m_nextId;
    return true;
}

} // namespace reverie::desktop
