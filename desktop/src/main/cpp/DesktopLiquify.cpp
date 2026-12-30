// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopSelectionBlend.h"
#include "DesktopRaster.h"
#include "LiquifyInverseField.h"
#include "LiquifyPixelSampling.h"

#include <algorithm>
#include <bitset>
#include <cmath>
#include <unordered_map>

namespace reverie::desktop {
namespace {
constexpr int Side = Raster::Side;
constexpr int Tiles = MaxSide / Side;
constexpr int tileIndex(int x, int y) { return (y / Side) * Tiles + x / Side; }

// Clip captured pointer motion before subdivision. A captured pointer can be
// hundreds of thousands of pixels away when the viewport is zoomed out.
struct Segment {
    float x, y, toX, toY, strength;

    bool clip(const DirtyRect &bounds, float pad)
    {
        const double dx = double(toX) - x, dy = double(toY) - y;
        double a = 0, b = 1;
        const auto axis = [&](float p, double delta, float low, float high) {
            if (!delta) return low <= p && p <= high;
            const double t0 = (low - p) / delta, t1 = (high - p) / delta;
            a = std::max(a, std::min(t0, t1));
            b = std::min(b, std::max(t0, t1));
            return a < b;
        };
        if (!axis(x, dx, bounds.x - pad, bounds.x + bounds.w + pad) ||
            !axis(y, dy, bounds.y - pad, bounds.y + bounds.h + pad)) return false;
        toX = float(x + dx * b);
        toY = float(y + dy * b);
        x = float(x + dx * a);
        y = float(y + dy * a);
        return x != toX || y != toY;
    }
};

// The shared Android CPU sampler expects straight BGRA. On our little-endian
// targets this is the byte representation of a straight ARGB document pixel.
Pixel sample(const Raster &image, const DirtyRect &bounds, float u, float v)
{
    const int right = bounds.x + bounds.w - 1, bottom = bounds.y + bounds.h - 1;
    u = std::clamp(u, float(bounds.x), float(right));
    v = std::clamp(v, float(bounds.y), float(bottom));
    const int x = int(u), y = int(v);
    const float fx = u - x, fy = v - y;
    Pixel color = 0;
    auto *out = reinterpret_cast<uint8_t *>(&color);
    // Most footprints fit a single tile, including partial canvas-edge tiles.
    if (x > bounds.x && x + 2 <= right && y > bounds.y && y + 2 <= bottom &&
        (x - 1) % Side <= Side - 4 && (y - 1) % Side <= Side - 4) {
        const auto *top = image.span(x - 1, y - 1);
        if (!top) return 0;
        const int stride = image.tileStride(x - 1) * 4;
        const auto *row = reinterpret_cast<const uint8_t *>(top);
        LiquifyPixelSampling::bicubic16RowPtr(row, row + stride, row + 2 * stride, row + 3 * stride,
                                            fx, fy, out);
    } else {
        // Across tile seams gather from the original layer. At selection and
        // document edges replicate the closest selected pixel, never its neighbor.
        Pixel values[16];
        const uint8_t *tap[16];
        for (int j = 0; j < 4; ++j) {
            const int sy = std::clamp(y + j - 1, bounds.y, bottom);
            for (int i = 0; i < 4; ++i) {
                values[j * 4 + i] = image.pixel(std::clamp(x + i - 1, bounds.x, right), sy);
                tap[j * 4 + i] = reinterpret_cast<const uint8_t *>(&values[j * 4 + i]);
            }
        }
        LiquifyPixelSampling::bicubic16(tap, fx, fy, 4, out);
    }
    return color;
}
} // namespace

struct DesktopRaster::LiquifyState {
    // Stable host ID -> original row. Independent duplicates can share the exact
    // same Raster, while a clone must follow its source even in a detached solo view.
    std::unordered_map<int64_t, int> targets;
    LiquifyInverseField field;
    LiquifyInverseField::SamplingCache cache;
    std::bitset<Tiles * Tiles> touched;
    DirtyRect bounds;
    int mode, step;
    float strength, hardness;
};

bool DesktopRaster::beginLiquify(float x, float y, float pressure, float size,
                                 int mode, float strength, float hardness, const int *indices, int count)
{
    if (!indices) {
        indices = &m_current.active;
        count = 1;
    }
    if (painting() || m_selectionPreview || m_freehand.image || !m_clipboard.source.layers.empty() ||
        count < 1 || count > MaxLayers || !(x >= 0 && x < m_current.width && y >= 0 && y < m_current.height) ||
        !(pressure >= 0 && pressure <= 1 && strength >= 0 && strength <= 1 &&
          hardness >= 0 && hardness <= 1 && size >= 8 && size <= 1024) || mode < 0 || mode > 6) return false;
    auto state = std::make_shared<LiquifyState>();
    state->targets.reserve(count);
    for (int i = 0; i < count; ++i) {
        const int index = indices[i];
        if (!editable(index)) return false;
        state->targets.emplace(m_current.layers[index].id, index);
    }
    state->bounds = editBounds();
    state->mode = mode;
    state->strength = strength;
    state->hardness = hardness;
    state->step = LiquifyInverseField::stepForDocument(m_current.width, m_current.height, size);
    state->field.reset(m_current.width, m_current.height, state->step);
    m_liquify = std::move(state);
    m_brush = Liquify;
    m_radius = size * .5f;
    m_last = {x, y, pressure};
    // One short press for radial tools. Ignore duplicate move/release events
    // instead of making their strength depend on the OS pointer event rate.
    if (mode >= 1 && mode <= 4 && pressure * strength > 0) {
        const float tap[] = {x, y, pressure};
        if (!moveLiquify(tap, 1, true)) {
            cancelStroke();
            return false;
        }
    }
    return true;
}

bool DesktopRaster::moveLiquify(const float *samples, int count, bool tap)
{
    auto &state = *m_liquify;
    const float diameter = m_radius * 2;
    // Include the inverse-field interpolation footprint in the projection.
    const float pad = m_radius + state.step + 1;
    const auto bounds = state.bounds;
    Segment path[MaxBatch];
    int length = 0;
    int64_t dabs = 0;
    auto last = m_last;
    for (int i = 0; i < count; ++i) {
        const auto *p = samples + i * 3;
        Segment segment{last.x, last.y, p[0], p[1], p[2] * state.strength};
        last = {p[0], p[1], p[2]};
        if (!segment.strength || (!tap && !segment.clip(bounds, pad))) continue;
        if (tap) segment.strength *= .25f;
        path[length++] = segment;
        const float distance = std::hypot(segment.toX - segment.x, segment.toY - segment.y);
        dabs += std::max(1, int(std::ceil(distance / (diameter * .04f))));
    }
    // Bound pathological batches bouncing across the entire canvas. Reject
    // before changing the field, so the caller can resubmit smaller batches.
    const int nodes = int(std::ceil(diameter / state.step)) + 3;
    if (dabs * nodes * nodes > 4 * 1024 * 1024) return false;
    try {
        state.cache = {};
        for (int i = 0; i < length; ++i) {
            const auto &s = path[i];
            state.field.apply(s.x, s.y, s.toX, s.toY, s.strength, diameter, state.mode, true, state.hardness);
            // Subdivide long diagonals to avoid resampling their empty corners.
            const float dx = s.toX - s.x, dy = s.toY - s.y;
            const int parts = std::clamp(int(std::min(std::abs(dx), std::abs(dy)) / pad),
                                         1, int(DirtyRectList::kCapacity));
            for (int k = 0; k < parts; ++k) {
                const float ax = s.x + dx * k / parts, bx = s.x + dx * (k + 1) / parts;
                const float ay = s.y + dy * k / parts, by = s.y + dy * (k + 1) / parts;
                const int left = std::max(bounds.x, int(std::floor(std::min(ax, bx) - pad)));
                const int top = std::max(bounds.y, int(std::floor(std::min(ay, by) - pad)));
                const int right = std::min(bounds.x + bounds.w, int(std::ceil(std::max(ax, bx) + pad)));
                const int bottom = std::min(bounds.y + bounds.h, int(std::ceil(std::max(ay, by) + pad)));
                if (left >= right || top >= bottom) continue;
                maskBounds({left, top, right - left, bottom - top});
                for (int y = top / Side * Side; y < bottom; y += Side) {
                    for (int x = left / Side * Side; x < right; x += Side) state.touched[tileIndex(x, y)] = true;
                }
            }
        }
        m_last = last;
        return true;
    } catch (...) {
        // A new field tile could not be allocated. The source is still intact.
        cancelStroke();
        return false;
    }
}

const Layer *DesktopRaster::liquifyTarget(const Layer &layer) const
{
    if (!m_liquify || (layer.maskSelected && !layer.maskEnabled)) return nullptr;
    const bool clone = layer.kind == LayerKind::Clone;
    const auto found = m_liquify->targets.find(clone ? layer.sourceId : layer.id);
    if (found == m_liquify->targets.end()) return nullptr;
    const auto &target = m_current.layers[found->second];
    // A clone reads the original paint device, never the source's transparency mask.
    return clone && target.maskSelected ? nullptr : &target;
}

// Called only for spans within one tile. Preview and commit always sample the
// same unmodified layer, so a long gesture never filters an earlier preview.
const Pixel *DesktopRaster::liquifySpan(const Layer &layer, int x, int y, int count, const Pixel *source, Pixel *out)
{
    auto &state = *m_liquify;
    const auto bounds = state.bounds;
    if (!state.touched[tileIndex(x, y)] || y < bounds.y || y >= bounds.y + bounds.h ||
        x >= bounds.x + bounds.w || x + count <= bounds.x) return source;
    const auto &image = *layer.target();
    const bool keepAlpha = !layer.maskSelected && layer.alphaLocked;
    Pixel originalRow[Side]{};
    if (source) std::copy_n(source, count, originalRow);
    LiquifyInverseField::Point offsets[Side];
    state.field.sampleRow(x, y, count, offsets, state.cache);
    for (int i = 0; i < count; ++i) {
        const Pixel original = originalRow[i];
        out[i] = original;
        const auto off = offsets[i];
        const auto amount = m_current.selection.coverage(x + i, y);
        if ((off.x == 0 && off.y == 0) || x + i < bounds.x || x + i >= bounds.x + bounds.w ||
            !amount || (keepAlpha && !(original >> 24))) continue;
        const Pixel warped = sample(image, bounds, x + i - off.x, y - off.y);
        if (warped >> 24) {
            out[i] = keepAlpha ? (original & 0xff000000u) | (warped & 0xffffffu) : warped;
        } else if (!keepAlpha && original >> 24) {
            out[i] = 0;
        }
        out[i] = selectionBlend(original, out[i], amount);
    }
    return out;
}

void DesktopRaster::commitLiquify()
{
    if (dirtyRectEmpty(m_extent)) return;
    // Materialize only changed tiles into detached planes. No layer becomes
    // observable until all targets have succeeded and commit rebinds the clones.
    auto next = m_current;
    size_t cost = 0;
    Pixel warped[Side];
    for (const auto &entry : m_liquify->targets) {
        const int index = entry.second;
        const auto &layer = m_current.layers[index];
        const auto &source = *layer.target();
        std::shared_ptr<Raster> image;
        for (int y = m_extent.y; y < m_extent.y + m_extent.h; ++y) {
            for (int x = m_extent.x; x < m_extent.x + m_extent.w;) {
                const int end = std::min(m_extent.x + m_extent.w, x + Side - x % Side);
                if (liquifySpan(layer, x, y, end - x, source.span(x, y), warped) == warped) {
                    // Sampling moves the device cursor. Copying a Krita device also releases it.
                    if (!image) image = std::make_shared<Raster>(source);
                    const auto *src = source.span(x, y);
                    for (int i = 0; i < end - x; ++i) {
                        if (warped[i] != (src ? src[i] : 0)) image->setPixel(x + i, y, warped[i]);
                    }
                }
                x = end;
            }
        }
        if (image) cost += next.layers[index].applyPixelEdit(std::move(image));
    }
    if (cost) commit(std::move(next), cost);
}
} // namespace reverie::desktop
