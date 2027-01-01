// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#include "DesktopPigment.h"
#include "DesktopSelectionBlend.h"

#include <algorithm>
#include <cmath>

namespace reverie::desktop {
namespace {
// A merged brush reads the document as it was at pen down, plus its own dabs. Reuse the
// projection until a write or frame refresh could overwrite a tile. In particular a slow
// compositor and a refresh after every input sample must feed the brush identical colors.
struct WetProjection {
    static constexpr int Side = Raster::Side;
    int width, height, columns;
    std::vector<std::unique_ptr<Pixel[]>> tiles;

    WetProjection(int w, int h)
        : width(w), height(h), columns((w + Side - 1) / Side), tiles(columns * ((h + Side - 1) / Side)) {}

    int offset(int x, int y) const { return (y % Side) * Side + x % Side; }
    int index(int x, int y) const { return (y / Side) * columns + x / Side; }

    void preserve(const Pixel *base, DirtyRect rect)
    {
        for (int top = rect.y / Side * Side; top < rect.y + rect.h; top += Side) {
            for (int left = rect.x / Side * Side; left < rect.x + rect.w; left += Side) {
                auto &tile = tiles[index(left, top)];
                if (tile) continue;
                tile = std::make_unique<Pixel[]>(Side * Side);
                const int w = std::min(Side, width - left), h = std::min(Side, height - top);
                for (int i = 0; i < h; ++i) {
                    std::copy_n(base + (top + i) * width + left, w, tile.get() + i * Side);
                }
            }
        }
    }

    Pixel sample(const Pixel *base, int x, int y) const
    {
        const auto &tile = tiles[index(x, y)];
        return tile ? tile[offset(x, y)] : base[y * width + x];
    }

    Pixel &target(int x, int y) { return tiles[index(x, y)][offset(x, y)]; }
};

// Bounded stratified sampling. A single tap samples the center, legacy dulling averages a
// rectangle and the current engine weights samples by the active brush mask. Hidden RGB has
// zero weight, including when a transparent pixel came from outside the selected contour.
template<class Read, class Mask>
Pixel averageColor(int x, int y, float rx, float ry, float radius, bool weighted, Read read, Mask mask)
{
    if (radius <= 0 && !weighted) return read(x, y);
    if (weighted) radius = std::min(radius, 1.f);
    for (;;) {
        const int w = int(rx * radius), h = int(ry * radius);
        const int nx = std::min(w, 16), ny = std::min(h, 16);
        uint64_t total = 0, alpha = 0, red = 0, green = 0, blue = 0;
        for (int j = -ny; j <= ny; ++j) {
            const int dy = ny ? j * h / ny : 0;
            for (int i = -nx; i <= nx; ++i) {
                const int dx = nx ? i * w / nx : 0;
                const unsigned weight = weighted ? unsigned(mask(dx, dy) + .5f) : 1;
                if (!weight) continue;
                const Pixel color = read(x + dx, y + dy);
                const unsigned coverage = weight * (color >> 24);
                total += weight;
                alpha += coverage;
                red += coverage * ((color >> 16) & 255);
                green += coverage * ((color >> 8) & 255);
                blue += coverage * (color & 255);
            }
        }
        if (total) {
            const auto a = (alpha + total / 2) / total;
            if (!a) return 0;
            const auto channel = [alpha](uint64_t sum) { return Pixel((sum + alpha / 2) / alpha); };
            return (Pixel(a) << 24) | (channel(red) << 16) | (channel(green) << 8) | channel(blue);
        }
        // A hollow tip can have no mask coverage at the sampling radius. Try the full footprint once.
        if (radius >= 1.f) return read(x, y);
        radius = 1.f;
    }
}

unsigned byte(float value) { return unsigned(255 * value + .5f); }
} // namespace

struct DesktopRaster::WetStamp {
    struct Center {
        int x = 0, y = 0;
        uint64_t step = 0;
        bool ready = false;
    };
    // Independent paths for symmetry and scatter count. Never connect across clipped gaps.
    Center centers[MaxStrokeCopies + 1][16];
    std::unique_ptr<WetProjection> merged;
    std::unique_ptr<Raster> unmasked;
};

bool DesktopRaster::beginWetStamp(const StampSmudge &smudge, const Raster &source, unsigned opacity)
{
    try {
        auto state = std::make_shared<WetStamp>();
        if (smudge.overlay && !m_current.layers[m_current.active].maskSelected) {
            render();
            state->merged = std::make_unique<WetProjection>(m_current.width, m_current.height);
        }
        const auto &shape = m_current.selection.shape;
        if (opacity < 255 || (shape && !shape->alpha.empty())) state->unmasked = std::make_unique<Raster>(source);
        m_preview = std::make_shared<Raster>(source);
        m_wetStamp = std::move(state);
        return true;
    } catch (...) {
        return false;
    }
}

void DesktopRaster::preserveWetProjection(DirtyRect rect)
{
    if (auto &merged = m_wetStamp->merged) merged->preserve(m_composite.data(), rect);
}

DirtyRect DesktopRaster::wetImpression(const Stamp &tip, const Stamp::Branch &axis, const Stamp::Sampler &sampler,
                                       const Stamp::Variation &variation, int branch, uint64_t index,
                                       double x, double y, float pressure, Pixel ink)
{
    auto &state = *m_wetStamp;
    auto &center = state.centers[branch][index % tip.impressions];
    const auto prior = center;
    center = {int(std::floor(x)), int(std::floor(y)), index / tip.impressions, true};
    if (!prior.ready || center.step != prior.step + 1 || !sampler.maximum) return {};

    const auto &response = tip.response;
    const auto &wet = response.smudge;
    const float opacity = variation.opacity * variation.flow * m_brushFlow;
    const float length = wet.length * response.value(StampCurves::SmudgeRate, pressure, 1);
    const float rate = wet.colorRate * response.value(StampCurves::ColorRate, pressure, 1);
    // The legacy paintop coats the picked-up patch before dragging. The modern engine
    // first smears onto the destination, then coats that result, even at zero length.
    const float transfer = opacity * length * (wet.modern && wet.dulling ? .8f : 1.f);
    const unsigned coat = byte(opacity * rate * (wet.modern ? rate : std::max(1 - wet.length, .2f)));
    if (!transfer && !(wet.modern && coat)) return {};

    const float zoom = tip.scale * variation.size, zoomY = zoom * variation.roundness;
    const float inverse = 1.f / zoom, inverseY = 1.f / zoomY;
    const float rx = axis.halfWidth * zoom, ry = axis.halfHeight * zoom;
    const auto area = editBounds();
    const int left = std::max(area.x, int(std::floor(x - rx - 1)));
    const int right = std::min(area.x + area.w, int(std::ceil(x + rx + 1)));
    const int top = std::max(area.y, int(std::floor(y - ry - 1)));
    const int bottom = std::min(area.y + area.h, int(std::ceil(y + ry + 1)));
    if (left >= right || top >= bottom) return {};
    preserveWetProjection({left, top, right - left, bottom - top});
    auto &preview = *m_preview;
    auto &work = state.unmasked ? *state.unmasked : preview;
    const auto &source = strokeBase();
    const auto &selection = m_current.selection;
    const auto *projection = m_composite.data();
    const auto read = [&](int col, int row) -> Pixel {
        if (col < area.x || row < area.y || col >= area.x + area.w || row >= area.y + area.h ||
            !selection.contains(col, row)) return 0;
        const auto color = state.merged ? state.merged->sample(projection, col, row) : work.pixel(col, row);
        // Full-strength copy bypasses interpolation. Do not propagate hidden RGB through a clear dab.
        return color >> 24 ? color : 0;
    };
    const auto mask = [&](float dx, float dy) {
        const float u = axis.xx * dx + axis.xy * dy, v = axis.yx * dx + axis.yy * dy;
        return sampler.sample(u, v, zoom, zoomY, inverse, inverseY);
    };
    const float radius = wet.radius * response.value(StampCurves::SmudgeRadius, pressure, 1);
    const Pixel average = wet.dulling ? averageColor(prior.x, prior.y, rx, ry, radius, wet.modern, read, mask) : 0;

    const bool pigment = m_pigmentMixing && response.composite == BlendMode::Normal;
    const auto blend = [&](Pixel dst, Pixel src, unsigned amount, bool copy) {
        const unsigned a = PixelAlpha::premultiply(src >> 24, amount);
        const Pixel result = copy ? selectionBlend(dst, src, amount) : over(dst, src, a);
        if (!pigment || !a || !(dst >> 24) || (copy ? amount : a) == 255 || !((dst ^ src) & 0xffffffu)) {
            return result;
        }
        const unsigned front = copy ? (src >> 24) * amount : a * 255;
        const unsigned back = (dst >> 24) * (255 - (copy ? amount : a));
        return (result & 0xff000000u) | pigmentRgb(dst, src, float(front) / (front + back));
    };
    const bool locked = alphaLocked();
    const bool textured = m_surface && !m_surface->pattern.empty();
    const int offsetX = prior.x - center.x, offsetY = prior.y - center.y;
    // In-place translation walks against travel. An overlapping footprint must never pick up
    // a pixel it has just deposited. This also avoids a full-diameter scratch bitmap per dab.
    const int sx = offsetX < 0 ? -1 : 1, sy = offsetY < 0 ? -1 : 1;
    const int endX = sx > 0 ? right : left - 1, endY = sy > 0 ? bottom : top - 1;
    DirtyRect damage;
    for (int row = sy > 0 ? top : bottom - 1; row != endY; row += sy) {
        int first = right, last = left;
        for (int col = sx > 0 ? left : right - 1; col != endX; col += sx) {
            unsigned weight = unsigned(mask(col + .5f - x, row + .5f - y) + .5f);
            if (!weight) continue;
            const auto limit = PixelAlpha::premultiply(m_color >> 24, selection.coverage(col, row));
            if (!limit) continue;
            const Pixel before = work.pixel(col, row);
            if (locked && !(before >> 24)) continue;
            Pixel color = ink;
            if (textured) {
                if (m_surface->pressureTexture()) weight = pressureTextureAlpha(weight, col, row, pressure, {1.f});
                weight = surfaceInk(weight, row * m_current.width + col, color);
                if (!weight) continue;
            }
            Pixel *overlay = state.merged ? &state.merged->target(col, row) : nullptr;
            Pixel paint = wet.dulling ? average : read(col + offsetX, row + offsetY);
            if (wet.modern) paint = blend(overlay ? *overlay : before, paint, byte(transfer), wet.smearAlpha);
            if (coat) {
                if (response.composite == BlendMode::Normal) paint = blend(paint, color | 0xff000000u, coat, false);
                else paint = compositePixel(paint, (color & 0xffffffu) | (coat << 24), response.composite, 255, false);
            }
            if (!wet.modern) weight = unsigned(weight * transfer + .5f);
            const bool copy = wet.modern || wet.smearAlpha;
            if (overlay) *overlay = blend(*overlay, paint, weight, copy);
            Pixel after = blend(before, paint, weight, copy);
            if (locked) {
                if (!(after >> 24)) continue;
                after = (before & 0xff000000u) | (after & 0xffffffu);
            }
            if (before == after || !((before | after) >> 24)) continue;
            if (state.unmasked) {
                work.setPixel(col, row, after);
                after = selectionBlend(source.pixel(col, row), after, limit);
                const Pixel current = preview.pixel(col, row);
                if (current == after || !((current | after) >> 24)) continue;
            }
            preview.setPixel(col, row, after);
            first = std::min(first, col);
            last = std::max(last, col + 1);
        }
        if (first < last) damage = dirtyRectUnited(damage, {first, row, last - first, 1});
    }
    return damage;
}
} // namespace reverie::desktop
