// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>
#include <cmath>

namespace reverie::desktop {
namespace {
// Clip one dimension of origin + t * delta to an interval. The parameter
// stays in the original segment, so crossing an edge never restarts spacing.
bool clipAxis(double origin, double delta, double low, double high, double &start, double &end)
{
    if (!delta) return origin >= low && origin <= high;
    const double a = (low - origin) / delta, b = (high - origin) / delta;
    start = std::max(start, std::min(a, b));
    end = std::min(end, std::max(a, b));
    return start <= end;
}

uint64_t mixBits(uint64_t bits)
{
    bits = (bits ^ (bits >> 30)) * 0xbf58476d1ce4e5b9ULL;
    bits = (bits ^ (bits >> 27)) * 0x94d049bb133111ebULL;
    return bits ^ (bits >> 31);
}

float snapAxis(double value)
{
    return std::abs(value) < 1e-12 ? 0.f : float(value);
}

void buildIntegral(int w, int h, const uint8_t *mask, int32_t *integral)
{
    // Integral of coverage at texel boundaries. One table handles every
    // pressure-dependent reduction, including thin or non-power-of-two masks.
    const int stride = w + 1;
    static_assert(MaxStampSide * MaxStampSide * 255 < INT32_MAX);
    std::fill_n(integral, stride, 0);
    for (int y = 0; y < h; ++y) {
        auto *above = integral + y * stride;
        auto *row = above + stride;
        row[0] = 0;
        int sum = 0;
        for (int x = 0; x < w; ++x) {
            sum += mask[y * w + x];
            row[x + 1] = above[x + 1] + sum;
        }
    }
}
} // namespace

// A pipe belongs to the immutable brush asset shared by the document and scratchpad.
// Prepare its reduction tables once, never while advancing individual dabs or copies.
bool DesktopRaster::BrushSurface::preparePipe()
{
    if (maskWidth < 1 || maskWidth > MaxStampSide || maskHeight < 1 || maskHeight > MaxStampSide ||
        mask.empty() || mask.size() > MaxMaskBytes) return false;
    const int area = maskWidth * maskHeight;
    if (mask.size() % area || mask.size() / area > MaxMaskFrames) return false;
    frames.resize(mask.size() / area);
    const auto *pixels = mask.data();
    for (auto &frame : frames) {
        const auto limits = std::minmax_element(pixels, pixels + area);
        frame.maximum = *limits.second;
        frame.solid = *limits.first == frame.maximum;
        pipeMaximum = std::max(pipeMaximum, frame.maximum);
        if (!frame.solid) {
            frame.integral.resize((maskWidth + 1) * (maskHeight + 1));
            buildIntegral(maskWidth, maskHeight, pixels, frame.integral.data());
        }
        pixels += area;
    }
    return pipeMaximum != 0;
}

void DesktopRaster::Stamp::prepare(int w, int h, const uint8_t *pixels, float size, float step, bool erasing,
                                   uint8_t pipeMaximum)
{
    width = w;
    height = h;
    scale = size / std::max(w, h);
    spacing = untilNext = size * step;
    erase = erasing;
    dabIndex = 0;
    animated = pipeMaximum != 0;
    if (animated) {
        // A blank frame skips only that dab. The rest of the pipe must still advance.
        maximum = pipeMaximum;
        solid = false;
        return;
    }
    std::copy_n(pixels, w * h, mask);
    const auto limits = std::minmax_element(mask, mask + w * h);
    maximum = *limits.second;
    solid = *limits.first == maximum;
    const float minimum = response.active() ? response.sizeMinimum : .15f;
    if (!solid && minimum * scale < 1) buildIntegral(w, h, mask, integral);
}

DesktopRaster::Stamp::Sampler DesktopRaster::Stamp::sampler(const BrushSurface *surface, uint64_t index,
                                                            float pressure) const
{
    if (!animated) return {width, height, solid, maximum, mask, integral};
    // Resolve from the dab's arc-length index. Clipping and symmetry never consume extra random values.
    const auto count = surface->frames.size();
    size_t slot;
    switch (surface->maskMode) {
    case BrushSurface::Random:
        slot = mixBits((seed ^ 0x94d049bb133111ebULL) + index) % count;
        break;
    case BrushSurface::Pressure:
        slot = size_t(pressure * float(count - 1) + .5f);
        break;
    default:
        slot = index % count;
        break;
    }
    const auto &frame = surface->frames[slot];
    return {width, height, frame.solid, frame.maximum, surface->mask.data() + slot * width * height,
            frame.integral.data()};
}

void DesktopRaster::Stamp::prepareMaxima()
{
    // For each block store an upper bound that also covers the surrounding
    // blocks. No filter reaching at most Block texels can exceed that value.
    uint8_t high[Blocks + 2][Blocks + 2]{};
    for (int y = 0; y < height; ++y) {
        const auto *row = mask + y * width;
        for (int x = 0; x < width; x += Block) {
            auto &value = high[y / Block + 1][x / Block + 1];
            value = std::max(value, *std::max_element(row + x, row + std::min(width, x + Block)));
        }
    }
    for (int y = 0; y * Block < height; ++y) {
        for (int x = 0; x * Block < width; ++x) {
            uint8_t limit = 0;
            for (int row = y; row <= y + 2; ++row) {
                limit = std::max(limit, *std::max_element(&high[row][x], &high[row][x] + 3));
            }
            maxima[y][x] = limit;
        }
    }
}

float DesktopRaster::Stamp::Sampler::sample(float x, float y, float zoom, float inverse) const
{
    const float w = width * zoom, h = height * zoom;
    const float wx = std::min(std::min(1.f, w), .5f * w + .5f - std::abs(x));
    const float wy = std::min(std::min(1.f, h), .5f * h + .5f - std::abs(y));
    if (wx <= 0 || wy <= 0) return 0;
    if (solid) return maximum * wx * wy;
    const float u = x * inverse + width * .5f, v = y * inverse + height * .5f;
    if (zoom < 1) {
        const float radius = .5f * inverse;
        const int stride = width + 1;
        // Evaluate the integral between texel boundaries in double precision.
        // A large prefix can be millions of times larger than a single dab pixel.
        const auto prefix = [&](float col, float row) {
            const int i = std::min(int(col), width - 1), j = std::min(int(row), height - 1);
            const double fx = col - i, fy = row - j;
            const auto *a = integral + j * stride + i;
            const auto *b = a + stride;
            const double top = a[0] + fx * (a[1] - a[0]);
            const double bottom = b[0] + fx * (b[1] - b[0]);
            return top + fy * (bottom - top);
        };
        const float left = std::clamp(u - radius, 0.f, float(width)), right = std::clamp(u + radius, 0.f, float(width));
        const float top = std::clamp(v - radius, 0.f, float(height));
        const float bottom = std::clamp(v + radius, 0.f, float(height));
        const auto total = prefix(right, bottom) - prefix(right, top) - prefix(left, bottom) + prefix(left, top);
        return std::clamp(float(total * zoom * zoom), 0.f, float(maximum));
    }
    // On enlargement interpolate between texel centers. Edge coverage is in
    // document pixels so a large tip does not acquire a wide blurred border.
    const float px = std::clamp(u - .5f, 0.f, float(width - 1));
    const float py = std::clamp(v - .5f, 0.f, float(height - 1));
    const int x0 = int(px), x1 = std::min(x0 + 1, width - 1);
    const int y0 = int(py), y1 = std::min(y0 + 1, height - 1);
    const auto *a = mask + y0 * width;
    const auto *b = mask + y1 * width;
    const float first = a[x0] + (px - x0) * (a[x1] - a[x0]);
    const float last = b[x0] + (px - x0) * (b[x1] - b[x0]);
    return (first + (py - y0) * (last - first)) * wx * wy;
}

const DesktopRaster::Stamp::Branch &DesktopRaster::Stamp::axis(int branch, uint64_t index) const
{
    if (!flipX && !flipY) return branches[branch];
    // One fuzzy sensor drives both axes. Address a block of 64 decisions directly
    // so skipped dabs, batching and the order of symmetry branches cannot shift it.
    uint64_t bits = mixBits(seed + (index >> 6));
    if (!bits || bits == UINT64_MAX) bits ^= 1; // Keep both orientations in each full block.
    return ((bits >> (index & 63)) & 1) ? mirrored[branch] : branches[branch];
}

DirtyRect DesktopRaster::stampDab(const Stamp &tip, std::vector<uint8_t> &field, int branch, uint64_t index,
                                  float x, float y, float pressure)
{
    if (!m_brushFlow || !pressure) return {};
    const auto linear = [pressure](float minimum) { return minimum + (1.f - minimum) * pressure; };
    const auto &response = tip.response;
    const bool preset = response.active();
    const float sizeFactor = preset ? linear(response.sizeMinimum) : .15f + .85f * pressure;
    const float zoom = tip.scale * sizeFactor;
    // Below this, even a fully opaque tip covers less than half an alpha unit.
    // Reject subnormal sizes before computing the inverse sampling transform.
    if (zoom < 1.f / (32 * MaxStampSide)) return {};
    const float opacity = preset ? linear(response.opacityMinimum) : std::sqrt(pressure);
    const DabFlow flow{preset ? m_brushFlow * linear(response.flowMinimum) : m_brushFlow,
                       preset ? int(255 * opacity + .5f) : 255};
    // The secondary stamp is a mask applied to completed coverage. Never apply brush flow twice.
    const bool buildUp = &field == &m_coverage && flow.amount < 1;
    const bool pressureTexture = &field == &m_coverage && m_surface && m_surface->pressureTexture();
    // During buildup, flow approaches the preset's opacity limit. Applying the
    // pressure curve to the tip as well would attenuate the same dab twice.
    const float strength = preset && buildUp ? 1.f : opacity;
    const auto sampler = tip.sampler(m_surface.get(), index, pressure);
    const auto cap = buildUp ? flow.limit : pressureTexture ? 255 : int(sampler.maximum * opacity + .5f);
    if (!cap) return {};
    const auto &axis = tip.axis(branch, index);
    if (tip.scatterRadius) {
        // Three separate 21-bit samples: the fuzzy strength and two signed offsets.
        // Scatter in the original stroke frame, then reflect/rotate the displacement.
        const auto bits = mixBits((tip.seed ^ 0xd1b54a32d192ed03ULL) + index);
        const auto unit = [bits](int shift) { return float((bits >> shift) & 0x1fffff) / 2097152.f; };
        const float radius = tip.scatterRadius * sizeFactor * unit(0);
        const float offset = radius * (2 * unit(21) - 1);
        const float dx = tip.scatterBothAxes ? offset : offset * tip.normalX;
        const float dy = tip.scatterBothAxes ? radius * (2 * unit(42) - 1) : offset * tip.normalY;
        if (branch) {
            const auto &m = m_copies[branch - 1];
            x += m.a * dx + m.b * dy;
            y += m.c * dx + m.d * dy;
        } else {
            x += dx;
            y += dy;
        }
    }
    const float inverse = 1.f / zoom;
    const float padX = axis.halfWidth * zoom + 1, padY = axis.halfHeight * zoom + 1;
    const auto rect = editBounds();
    const int left = std::max(rect.x, int(std::floor(x - padX)));
    const int right = std::min(rect.x + rect.w, int(std::ceil(x + padX)));
    const int top = std::max(rect.y, int(std::floor(y - padY)));
    const int bottom = std::min(rect.y + rect.h, int(std::ceil(y + padY)));
    if (left >= right || top >= bottom) return {};
    const float rx = tip.width * zoom * .5f + .5f, ry = tip.height * zoom * .5f + .5f;
    const bool clipRows = (axis.xy || axis.yx) && right - left > 16;
    const bool bounds = !buildUp && !pressureTexture && tip.bounded && .5f * inverse <= Stamp::Block;
    bool changed = false;
    for (int row = top; row < bottom; ++row) {
        const float dy = row + .5f - y;
        int start = left, end = right;
        if (clipRows) {
            // Skip the empty corners of long, narrow, rotated tips.
            double from = left - x, to = right - x;
            if (!clipAxis(axis.xy * dy, axis.xx, -rx, rx, from, to) ||
                !clipAxis(axis.yy * dy, axis.yx, -ry, ry, from, to)) continue;
            start = std::max(start, int(std::floor(x + from)));
            end = std::min(end, int(std::ceil(x + to)));
        }
        auto *coverage = field.data() + row * m_current.width;
        for (int col = start; col < end; ++col) {
            if (coverage[col] >= cap) continue;
            const float dx = col + .5f - x;
            const float u = axis.xx * dx + axis.xy * dy, v = axis.yx * dx + axis.yy * dy;
            if (bounds) {
                // Overlapping copies often already covered a pixel more
                // strongly than any nearby texel of the new dab could.
                const int tx = std::clamp(int(u * inverse + tip.width * .5f), 0, tip.width - 1);
                const int ty = std::clamp(int(v * inverse + tip.height * .5f), 0, tip.height - 1);
                const auto limit = tip.maxima[ty / Stamp::Block][tx / Stamp::Block];
                if (coverage[col] >= uint8_t(limit * opacity + .5f)) continue;
            }
            const float amount = sampler.sample(u, v, zoom, inverse);
            auto alpha = uint8_t(amount * strength + .5f);
            if (alpha && pressureTexture) alpha = pressureTextureAlpha(alpha, col, row, pressure, flow);
            const auto value = buildUp ? flow.accumulate(coverage[col], alpha) : alpha;
            if (value > coverage[col]) {
                coverage[col] = value;
                changed = true;
            }
        }
    }
    return changed ? DirtyRect{left, top, right - left, bottom - top} : DirtyRect{};
}

bool DesktopRaster::beginStampStroke(float x, float y, float pressure, Pixel color, float size, int width, int height,
                                     const uint8_t *mask, float spacing, float angle, bool erase,
                                     const float *copies, int count, float scatter, bool scatterBothAxes,
                                     StampPressure response)
{
    if (!response.valid()) return false;
    std::shared_ptr<const Raster> blank;
    if (!prepareStrokeTarget(blank, !erase && count == 0) || (erase && alphaLocked()) ||
        !mask || width < 1 || width > MaxStampSide ||
        height < 1 || height > MaxStampSide || !(x >= 0 && x < m_current.width && y >= 0 && y < m_current.height) ||
        !(pressure >= 0 && pressure <= 1 && size >= .5f && size <= 1024.f &&
          spacing >= .05f && spacing <= 2.f && angle >= -180 && angle <= 180 &&
          scatter >= 0 && scatter <= 1)) return false;
    const int used = prepareCopies(copies, count);
    if (used < 0) return false;
    setStrokeBlank(std::move(blank));
    m_copyCount = used;
    m_brush = StampBrush;
    m_color = color;
    m_last = {x, y, pressure};
    auto &tip = *m_stamp;
    tip.response = response;
    tip.prepare(width, height, mask, size, spacing, erase);
    // Advance the primary tip once per scattered stroke, independently of the
    // secondary mask, mirror count, input batches and off-canvas clipping.
    // Quick-shape drags replay the same captured stroke, including its scatter pattern.
    if (scatter && !m_freehand.image) tip.seed = mixBits(tip.seed + 0x9e3779b97f4a7c15ULL);
    startStamp(tip, m_coverage, angle, scatter, scatterBothAxes);
    return true;
}

void DesktopRaster::startStamp(Stamp &tip, std::vector<uint8_t> &field, float angle,
                               float scatter, bool scatterBothAxes)
{
    if (!tip.maximum || !(m_color >> 24)) return;
    // A stationary first dab has no direction. Never inherit the previous stroke's normal.
    tip.scatterBothAxes = scatterBothAxes;
    tip.normalX = 0;
    tip.normalY = 1;
    const int width = tip.width, height = tip.height, used = m_copyCount;
    // Building the extra bounds table pays off for many overlapping branches.
    tip.bounded = !tip.animated && !tip.solid && used >= 4 && .5f / tip.scale <= Stamp::Block;
    if (tip.bounded) tip.prepareMaxima();
    constexpr double radians = 3.14159265358979323846 / 180;
    const float cosine = snapAxis(std::cos(angle * radians)), sine = snapAxis(std::sin(angle * radians));
    for (int i = 0; i <= used; ++i) {
        // Apply the tip rotation before the guide, including reflected guides.
        const StrokeCopy identity{1, 0, 0, 0, 1, 0, 1};
        const auto &m = i ? m_copies[i - 1] : identity;
        const float a = m.a * cosine + m.b * sine, b = m.b * cosine - m.a * sine;
        const float c = m.c * cosine + m.d * sine, d = m.d * cosine - m.c * sine;
        tip.branches[i] = {d * m.inverseDet, -b * m.inverseDet, -c * m.inverseDet, a * m.inverseDet,
                           (std::abs(a) * width + std::abs(b) * height) * .5f,
                           (std::abs(c) * width + std::abs(d) * height) * .5f};
        if (!i) {
            const auto &base = tip.branches[0];
            tip.scatterRadius = scatter * 2 * tip.scale * std::max(base.halfWidth, base.halfHeight);
        }
        if (tip.flipX || tip.flipY) {
            // Negate rows of the inverse matrix to reflect in the tip's local axes.
            auto &mirror = tip.mirrored[i];
            mirror = tip.branches[i];
            if (tip.flipX) { mirror.xx = -mirror.xx; mirror.xy = -mirror.xy; }
            if (tip.flipY) { mirror.yx = -mirror.yx; mirror.yy = -mirror.yy; }
        }
        const auto point = m.map(m_last);
        maskBounds(stampDab(tip, field, i, 0, point.x, point.y, point.pressure));
    }
}

// A null tip uses the built-in procedural brush. Both tip families share exactly the same
// spacing, off-canvas clipping, pressure interpolation and symmetry phase.
void DesktopRaster::moveDabs(Stamp *tip, std::vector<uint8_t> &field, Point point)
{
    if ((tip && !tip->maximum) || !m_brushFlow || !(m_color >> 24)) return;
    const uint64_t firstIndex = tip ? tip->dabIndex : 0;
    const auto emit = [&](int branch, double x, double y, float pressure, int offset = 0) {
        return tip ? stampDab(*tip, field, branch, firstIndex + offset, float(x), float(y), pressure)
                   : flowDab(branch, x, y, pressure);
    };
    const double spacing = tip ? tip->spacing : flowSpacing();
    double &untilNext = tip ? tip->untilNext : m_flowUntilNext;
    const auto &origin = m_last;
    const double length = std::hypot(double(point.x) - origin.x, double(point.y) - origin.y);
    if (!length) {
        if (point.pressure > origin.pressure && untilNext == spacing) {
            for (int i = 0; i <= m_copyCount; ++i) {
                const auto at = i ? m_copies[i - 1].map(point) : point;
                maskBounds(emit(i, at.x, at.y, at.pressure));
            }
        }
        return;
    }

    // Maintain one arc-length phase across batches, corners and all branches.
    // Max coordinate magnitude is 2^20 and minimum spacing is .025 px, so
    // even a complete off-canvas segment has fewer than 2^27 samples.
    const double first = untilNext;
    const double epsilon = spacing * 1e-7;
    const int steps = first > length + epsilon ? 0 : 1 + int((length + epsilon - first) / spacing);
    untilNext = std::min(spacing, first + steps * spacing - length);
    // Advance once for the whole segment, including clipped and zero-pressure dabs.
    // A stationary pressure increase above reuses the last dab without advancing.
    if (tip) tip->dabIndex += steps;
    if (tip && steps && tip->scatterRadius && !tip->scatterBothAxes) {
        tip->normalX = float((double(origin.y) - point.y) / length);
        tip->normalY = float((double(point.x) - origin.x) / length);
    }
    if (!steps || (!origin.pressure && !point.pressure)) return;
    const auto rect = editBounds();
    for (int i = 0; i <= m_copyCount; ++i) {
        const auto start = i ? m_copies[i - 1].map(origin) : origin;
        const auto end = i ? m_copies[i - 1].map(point) : point;
        const double dx = double(end.x) - start.x, dy = double(end.y) - start.y;
        double rx = tip ? tip->branches[i].halfWidth * tip->scale + 1 : m_radius + 1;
        double ry = tip ? tip->branches[i].halfHeight * tip->scale + 1 : m_radius + 1;
        // A center outside the usual tip bounds may still scatter into the edit area.
        if (tip && tip->scatterRadius) {
            const auto *m = i ? &m_copies[i - 1] : nullptr;
            rx += tip->scatterRadius * (m ? std::abs(m->a) + std::abs(m->b) : 1.f);
            ry += tip->scatterRadius * (m ? std::abs(m->c) + std::abs(m->d) : 1.f);
        }
        double from = 0, to = 1;
        if (!clipAxis(start.x, dx, rect.x - rx, rect.x + rect.w + rx, from, to) ||
            !clipAxis(start.y, dy, rect.y - ry, rect.y + rect.h + ry, from, to)) continue;
        const int begin = std::max(0, int(std::floor((from * length - first) / spacing)));
        const int limit = std::min(steps, 1 + int(std::ceil((to * length - first) / spacing)));
        DirtyRect damage;
        for (int k = begin; k < limit; ++k) {
            const double t = std::min(1.0, (first + k * spacing) / length);
            const float pressure = float(origin.pressure + (double(point.pressure) - origin.pressure) * t);
            const auto dab = emit(i, start.x + dx * t, start.y + dy * t, pressure, k + 1);
            damage = dirtyRectUnited(damage, dab);
        }
        maskBounds(damage);
    }
}
} // namespace reverie::desktop
