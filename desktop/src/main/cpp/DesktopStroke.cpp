// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopSelectionBlend.h"
#include "DesktopBrushPreview.h"
#include "DesktopRaster.h"
#include "DesktopPigment.h"
#include "PixelAlpha.h"

#include <algorithm>
#include <cmath>

namespace reverie::desktop {
namespace {
// Keep the brush argument compatible with regular strokes. Only portable paint tips
// can change compositing here. Stamps and Krita have their own erase parameter.
constexpr int EraseTip = 0x100;

bool isPaintTip(int brush)
{
    return (brush >= Round && brush <= Pencil) || (brush >= Calligraphy && brush <= Pigment);
}

bool isShape(int brush)
{
    return brush == Line || brush == Rectangle || brush == Ellipse || brush == Polygon;
}

// Keep one rectangle while the end dabs overlap or have less than a tile between them.
// In particular a short move with a wide tip should coalesce with the original dab.
bool sparseTrace(float width, float height, float radius)
{
    const float threshold = 2 * (2 * radius + 1) + Raster::Side;
    return width > threshold && height > threshold;
}

bool sparseTrace(DirtyRect rect, float radius)
{
    return sparseTrace(rect.w, rect.h, radius);
}

bool validPoint(float x, float y, float pressure)
{
    // Pointer capture can legally deliver coordinates outside the viewport.
    return std::abs(x) <= 1048576 && std::abs(y) <= 1048576 && pressure >= 0 && pressure <= 1;
}

float grain(int x, int y, unsigned seed = 0)
{
    unsigned v = unsigned(x) * 0x8da6b343u ^ unsigned(y) * 0xd8163841u ^ seed * 0x9e3779b9u;
    v ^= v >> 13;
    v *= 0x85ebca6bu;
    return float((v ^ (v >> 16)) & 255) / 255.f;
}

Pixel coatPigment(Pixel dst, Pixel src, unsigned alpha, float strength)
{
    // The dedicated mixing brush picks up half the old color even at full
    // pressure. Ordinary tips use their actual coverage like Android's PigmentOver.
    const float coverage = float(alpha) / 255.f;
    const float base = float(dst >> 24) / 255.f;
    const float flow = coverage * strength;
    const float ratio = flow / (flow + base * (1.f - flow));
    const unsigned opacity = pigment::channel(base + coverage * (1.f - base));
    return (opacity << 24) | pigmentRgb(dst, src, ratio);
}
} // namespace

void DesktopRaster::maskBounds(DirtyRect rect)
{
    if (dirtyRectEmpty(rect)) return;
    appendOrCoalesce(m_dirty, rect);
    m_extent = dirtyRectUnited(m_extent, rect);
}

void DesktopRaster::invalidateMask()
{
    if (sparseTrace(m_traceMask.bounds, m_radius)) m_traceDamage.add(m_traceMask);
    else appendOrCoalesce(m_dirty, m_extent);
}

void DesktopRaster::clearMask()
{
    m_eraseTip = false;
    if (m_brush == Smudge || m_wetStamp) {
        m_smudge.reset();
        m_wetStamp.reset();
        m_surface.reset();
        m_preview.reset();
        m_extent = {};
        return;
    }
    if (gradient() || m_brush == Liquify || m_brush == PresetBrush) {
        m_liquify.reset();
        m_extent = {};
        return;
    }
    const bool masked = m_surface && !m_surface->mask.empty();
    const auto clear = [&](DirtyRect rect) {
        for (int y = rect.y; y < rect.y + rect.h; ++y) {
            const int at = y * m_current.width + rect.x;
            std::fill_n(m_coverage.data() + at, rect.w, 0);
            if (masked) std::fill_n(m_maskCoverage.data() + at, rect.w, 0);
        }
    };
    if (sparseTrace(m_traceMask.bounds, m_radius)) m_traceMask.visit(clear);
    else clear(m_extent);
    if (!m_traceMask.empty()) m_traceMask = {};
    m_surface.reset();
    m_extent = {};
}

uint8_t DesktopRaster::tipAlpha(int x, int y, float distance, float pressure, const StrokeCopy *copy)
{
    const float radius = m_radius * (.15f + .85f * pressure);
    float amount = std::min(1.f, radius + .5f - distance);
    if (amount <= 0 || pressure <= 0) return 0;
    int grainX = x, grainY = y;
    if (copy && (m_brush == Pencil || m_brush == Spray)) {
        // Texture is anchored in the original branch, even when reflected.
        float u, v;
        copy->local(x + .5f - copy->tx, y + .5f - copy->ty, u, v);
        grainX = int(std::floor(u));
        grainY = int(std::floor(v));
    }
    if (m_brush == Soft) {
        const float k = std::max(0.f, 1.f - distance / (radius + .5f));
        amount *= k * k * (3.f - 2.f * k);
    } else if (m_brush == Pencil) {
        amount *= (.12f + .88f * grain(grainX, grainY)) * (1.f - .55f * distance / (radius + .5f));
    } else if (m_brush == Spray) {
        // Stable grain during a stroke, fresh droplets on subsequent passes.
        const float density = .42f * (1.f - distance / (radius + .5f));
        if (grain(grainX, grainY, unsigned(m_current.revision)) >= density) return 0;
    }
    const auto alpha = uint8_t(amount * std::sqrt(pressure) * 255.f + .5f);
    return alpha && m_surface && m_surface->pressureTexture()
        ? pressureTextureAlpha(alpha, x, y, pressure, {m_brushFlow}) : alpha;
}

void DesktopRaster::cover(int x, int y, float distance, float pressure, const StrokeCopy *copy)
{
    const auto alpha = tipAlpha(x, y, distance, pressure, copy);
    if (!alpha) return;
    auto &pixel = m_coverage[y * m_current.width + x];
    pixel = std::max(pixel, alpha);
}

DirtyRect DesktopRaster::flowDab(int branch, double x, double y, float pressure)
{
    if (!pressure || !m_brushFlow || !(m_color >> 24)) return {};
    const auto *copy = branch ? &m_copies[branch - 1] : nullptr;
    const float nx = copy ? copy->a + copy->b : 1.f;
    const float ny = copy ? copy->c + copy->d : 1.f;
    const float skew = m_brush == Calligraphy ? 4.f : 0.f;
    const float pad = m_radius * (.15f + .85f * pressure) + .5f;
    const auto rect = editBounds();
    const int left = std::max(rect.x, int(std::floor(x - pad)));
    const int right = std::min(rect.x + rect.w, int(std::ceil(x + pad)));
    const int top = std::max(rect.y, int(std::floor(y - pad)));
    const int bottom = std::min(rect.y + rect.h, int(std::ceil(y + pad)));
    if (left >= right || top >= bottom) return {};
    // Subtract in document precision first. Rounding an absolute center to float would bias
    // the branch further from the origin when a guide mirrors a fractional dab position.
    for (int row = top; row < bottom; ++row) {
        const float dy = float(row + .5 - y);
        auto *coverage = m_coverage.data() + row * m_current.width;
        for (int col = left; col < right; ++col) {
            if (coverage[col] == 255) continue;
            const float dx = float(col + .5 - x);
            const float normal = dx * nx + dy * ny;
            const float distance = std::sqrt(dx * dx + dy * dy + skew * normal * normal);
            const auto dab = tipAlpha(col, row, distance, pressure, copy);
            if (dab) coverage[col] = DabFlow{m_brushFlow}.accumulate(coverage[col], dab);
        }
    }
    return {left, top, right - left, bottom - top};
}

void DesktopRaster::traceAll(Point a, Point b)
{
    trace(a, b);
    for (int i = 0; i < m_copyCount; ++i) trace(a, b, &m_copies[i]);
}

template<class Paint>
void DesktopRaster::traceCapsule(Point a, Point b, const StrokeCopy *copy, float radius, int saturated, const Paint &paint)
{
    if (copy) {
        a = copy->map(a);
        b = copy->map(b);
    }
    // Rasterize a continuous capsule. Restrict each scan line to a projected pointer interval
    // to avoid a full-image loop on a diagonal move between sparse input events.
    const float pad = radius + .5f;
    const float dx = b.x - a.x;
    const float dy = b.y - a.y;
    // Stretch the diagonal normal of the calligraphy nib by 3 in tip space.
    // Use the same metric for the projection and for the distance to the tip.
    const float skew = m_brush == Calligraphy ? 4.f : 0.f;
    const float nx = copy ? copy->a + copy->b : 1.f;
    const float ny = copy ? copy->c + copy->d : 1.f;
    const float along = skew * (dx * nx + dy * ny);
    const float ux = dx + along * nx;
    const float uy = dy + along * ny;
    const float squared = dx * ux + dy * uy;
    // Other shapes and secondary stamp masks can also write coverage outside this trace.
    // Keep their existing rectangular path, as well as exact damage for short pointer moves.
    const bool tiled = (m_brush == Line || !isShape(m_brush)) && !(m_surface && !m_surface->mask.empty());
    const bool diagonal = tiled && sparseTrace(std::abs(dx) + 2 * pad, std::abs(dy) + 2 * pad, radius);
    const auto rect = editBounds();
    const int top = std::max(rect.y, int(std::floor(std::min(a.y, b.y) - pad)));
    const int bottom = std::min(rect.y + rect.h, int(std::ceil(std::max(a.y, b.y) + pad)));
    int left = m_current.width;
    int right = 0;
    for (int y = top; y < bottom; ++y) {
        const float py = y + .5f - a.y;
        const float t0 = dy ? std::clamp((py - pad) / dy, 0.f, 1.f) : 0.f;
        const float t1 = dy ? std::clamp((py + pad) / dy, 0.f, 1.f) : 1.f;
        const float x0 = a.x + dx * t0;
        const float x1 = a.x + dx * t1;
        const int start = std::max(rect.x, int(std::floor(std::min(x0, x1) - pad)));
        const int end = std::min(rect.x + rect.w, int(std::ceil(std::max(x0, x1) + pad)));
        if (start >= end) continue;
        if (tiled) m_traceMask.addSpan(start, end, y);
        if (diagonal) m_traceDamage.addSpan(start, end, y);
        left = std::min(left, start);
        right = std::max(right, end);
        const auto *coverage = m_coverage.data() + y * m_current.width;
        for (int x = start; x < end; ++x) {
            if (saturated <= 255 && coverage[x] >= saturated) continue;
            const float px = x + .5f - a.x;
            const float t = squared ? std::clamp((px * ux + py * uy) / squared, 0.f, 1.f) : 1.f;
            const float ox = px - t * dx;
            const float oy = py - t * dy;
            const float pressure = std::clamp(a.pressure + t * (b.pressure - a.pressure), 0.f, 1.f);
            const float normal = ox * nx + oy * ny;
            paint(x, y, std::sqrt(ox * ox + oy * oy + skew * normal * normal), pressure);
        }
    }
    if (left >= right) return;
    const DirtyRect damage{left, top, right - left, bottom - top};
    if (tiled) m_traceMask.bounds = dirtyRectUnited(m_traceMask.bounds, damage);
    if (diagonal) {
        m_extent = dirtyRectUnited(m_extent, damage);
        m_traceDamage.bounds = dirtyRectUnited(m_traceDamage.bounds, damage);
    } else {
        maskBounds(damage);
    }
}

void DesktopRaster::trace(Point a, Point b, const StrokeCopy *copy)
{
    // A preceding branch can already have reached this segment's maximum
    // coverage. Keep normal (non-symmetric) strokes on their existing path.
    const bool bounded = m_copyCount && !(m_surface && m_surface->pressureTexture());
    const int saturated = bounded ? int(std::ceil(std::sqrt(std::max(a.pressure, b.pressure)) * 255)) : 256;
    traceCapsule(a, b, copy, m_radius, saturated, [&](int x, int y, float distance, float pressure) {
        cover(x, y, distance, pressure, copy);
    });
}

void DesktopRaster::stampLine(Point a, Point b, float width, float opacity, DabFlow flow, Pixel color)
{
    const bool smooth = m_stamp->response.curveBrush.enabled || m_stamp->response.sketch.antialias;
    const bool textured = m_surface && m_surface->pressureTexture();
    const float diameter = std::max(1.f, smooth ? width : std::round(width));
    const float radius = diameter * .5f;
    if (!smooth) {
        // Odd widths center on a pixel, even widths between pixels. Otherwise a hard
        // edge through two pixel centers can turn a 2 px pencil into a 3 px stroke.
        const float center = int(diameter) % 2 ? .5f : 0.f;
        const auto snap = [center](float value) { return std::floor(value + (.5f - center)) + center; };
        a.x = snap(a.x);
        a.y = snap(a.y);
        b.x = snap(b.x);
        b.y = snap(b.y);
    }
    const auto rgb = StampColorField::Sample::rgb(color);
    const auto paint = [&](int x, int y, float distance, float) {
        const float fraction = smooth ? std::clamp(radius + .5f - distance, 0.f, 1.f) : float(distance <= radius);
        auto alpha = uint8_t(fraction * opacity * (flow.amount < 1 ? 255 : flow.limit) + .5f);
        if (!alpha) return;
        if (textured) alpha = pressureTextureAlpha(alpha, x, y, b.pressure, flow);
        if (!alpha) return;
        const int at = y * m_current.width + x;
        auto &pixel = m_coverage[at];
        const auto value = flow.amount < 1 ? flow.accumulate(pixel, alpha) : alpha;
        if (value < pixel || !value) return;
        pixel = value;
        if (m_stamp->colors.active()) m_stamp->colors.put(at, rgb);
    };
    for (int i = 0; i <= m_copyCount; ++i) {
        traceCapsule(a, b, i ? &m_copies[i - 1] : nullptr, radius, 256, paint);
    }
}

void DesktopRaster::ellipse(Point a, Point b, const StrokeCopy *copy)
{
    const float rx = std::abs(b.x - a.x) * .5f;
    const float ry = std::abs(b.y - a.y) * .5f;
    if (rx < .5f || ry < .5f) {
        trace(a, b, copy);
        return;
    }
    Point center{(a.x + b.x) * .5f, (a.y + b.y) * .5f, 1};
    if (copy) center = copy->map(center);
    // Rotating the two drag endpoints alone would change the ellipse's radii.
    const float extentX = copy ? std::hypot(copy->a * rx, copy->b * ry) : rx;
    const float extentY = copy ? std::hypot(copy->c * rx, copy->d * ry) : ry;
    const float pad = m_radius + .5f;
    const auto rect = editBounds();
    const int left = std::max(rect.x, int(std::floor(center.x - extentX - pad)));
    const int top = std::max(rect.y, int(std::floor(center.y - extentY - pad)));
    const int right = std::min(rect.x + rect.w, int(std::ceil(center.x + extentX + pad)));
    const int bottom = std::min(rect.y + rect.h, int(std::ceil(center.y + extentY + pad)));
    if (left >= right || top >= bottom) return;
    // In local ellipse space a visible pixel must satisfy
    // |length((u,v)) - 1| <= pad / min(rx, ry). Intersect this annulus with
    // each scanline before iterating a rotated copy. Include a rounding margin.
    double slope = 0, spanScale = 0;
    if (copy) {
        const double nx = double(copy->d) / rx, ny = -double(copy->c) / ry;
        const double norm = nx * nx + ny * ny;
        slope = (nx * copy->b / rx - ny * copy->a / ry) / norm;
        spanScale = 1.0 / (std::abs(copy->inverseDet) * std::sqrt(norm));
    }
    const double margin = (pad + 1.0) / std::min(rx, ry);
    const double inner = m_shape.fill ? 0 : std::max(0.0, 1 - margin), outer = 1 + margin;
    for (int y = top; y < bottom; ++y) {
        int start = left, end = right, holeLeft = left, holeRight = left;
        if (copy) {
            const double delta = y + .5 - center.y;
            const double normal = delta / extentY;
            const double rem = outer * outer - normal * normal;
            if (rem <= 0) continue;
            const double middle = center.x + slope * delta;
            const auto clip = [&](double x) { return int(std::clamp(x, double(left), double(right))); };
            const double halfWidth = spanScale * std::sqrt(rem);
            start = clip(std::floor(middle - halfWidth));
            end = clip(std::ceil(middle + halfWidth));
            const double gap = inner * inner - normal * normal;
            if (gap > 0) {
                const double halfGap = spanScale * std::sqrt(gap);
                holeLeft = clip(std::ceil(middle - halfGap));
                holeRight = clip(std::floor(middle + halfGap));
            }
        }
        const auto *coverage = m_coverage.data() + y * m_current.width;
        for (int x = start; x < end; ++x) {
            if (x == holeLeft && holeRight > holeLeft) {
                x = holeRight;
                if (x >= end) break;
            }
            if (copy && coverage[x] == 255) continue;
            float dx = x + .5f - center.x, dy = y + .5f - center.y;
            if (copy) copy->local(dx, dy, dx, dy);
            const float u = dx / rx;
            const float v = dy / ry;
            const float gu = u / rx;
            const float gv = v / ry;
            const float norm = std::sqrt(u * u + v * v);
            const float gradient = std::sqrt(gu * gu + gv * gv);
            const float distance = gradient ? (norm - 1.f) * norm / gradient : -std::min(rx, ry);
            cover(x, y, m_shape.fill ? distance : std::abs(distance), 1);
        }
    }
    maskBounds({left, top, right - left, bottom - top});
}

Pixel DesktopRaster::strokePixel(Pixel dst, int at) const
{
    Pixel ink = m_color;
    if (m_brush == StampBrush && m_stamp->colors.active() && m_coverage[at]) ink = m_stamp->colors.ink(at);
    const unsigned coverage = m_surface ? surfaceInk(m_coverage[at], at, ink) : m_coverage[at];
    const unsigned alpha = PixelAlpha::premultiply(ink >> 24, coverage);
    if (!alpha) return dst;
    if (m_eraseTip || m_brush == Eraser || (m_brush == StampBrush && m_stamp->erase)) {
        const unsigned remaining = PixelAlpha::premultiply(dst >> 24, 255 - alpha);
        return remaining ? (remaining << 24) | (dst & 0xffffffu) : 0;
    }
    if (m_brush == StampBrush && m_stamp->response.composite != BlendMode::Normal) {
        if (alphaLocked() && !(dst >> 24)) return dst;
        return compositePixel(dst, (ink & 0xffffffu) | (alpha << 24), m_stamp->response.composite, 255, alphaLocked());
    }
    if ((m_brush == Pigment || m_pigmentMixing) && dst >> 24 && !targetsVector()) {
        const float strength = m_brush == Pigment ? .5f : 1.f;
        if (!alphaLocked()) return coatPigment(dst, ink, alpha, strength);
        const auto color = coatPigment(dst | 0xff000000u, ink, alpha, strength);
        return (dst & 0xff000000u) | (color & 0xffffffu);
    }
    return paintOver(dst, ink, alpha);
}

Pixel DesktopRaster::selectedStrokePixel(Pixel dst, int x, int y, int at, unsigned amount) const
{
    // Capture the selected impression before compositing. Rounding after mixing with the whole layer
    // would accumulate different alpha in preview, saved projection and later vector edits.
    if (amount < 255 && targetsVector() && m_brush != Eraser) {
        const Pixel dab = selectionBlend(0, strokePixel(0, at), amount);
        return over(dst, dab, dab >> 24);
    }
    const Pixel painted = gradient() ? gradientPixel(dst, x, y) : strokePixel(dst, at);
    return selectionBlend(dst, painted, amount);
}

bool DesktopRaster::beginStroke(float x, float y, float pressure, Pixel color, float size, int brush, Pixel endColor)
{
    const bool erase = (brush & EraseTip) != 0;
    brush &= ~EraseTip;
    if (erase && !isPaintTip(brush)) return false;
    std::shared_ptr<const Raster> blank;
    if (!prepareStrokeTarget(blank, !erase && (isPaintTip(brush) || brush == Eraser)) ||
        !validPoint(x, y, pressure) || !inside(int(std::floor(x)), int(std::floor(y))) ||
        !(size >= .5f && size <= 1024.f) || brush < Round || (brush > RadialGradient && brush != Smudge) ||
        (brush == Smudge && m_surface) || ((erase || brush == Eraser) && alphaLocked())) return false;
    setStrokeBlank(std::move(blank));
    m_eraseTip = erase;
    m_brush = brush;
    m_copyCount = 0;
    m_color = color;
    m_radius = size * .5f;
    if (isShape(brush)) m_shape = {};
    m_last = {x, y, isShape(brush) ? 1.f : pressure};
    if (brush == Smudge) {
        if (!beginSmudge()) {
            setStrokeBlank({});
            m_brush = -1;
            return false;
        }
    } else if (gradient()) {
        beginGradient(endColor);
    } else if (m_brushFlow < 1 && !isShape(brush)) {
        m_flowUntilNext = flowSpacing();
        maskBounds(flowDab(0, x, y, pressure));
    } else {
        trace(m_last, m_last);
    }
    return true;
}

int DesktopRaster::prepareCopies(const float *copies, int count)
{
    if (painting() || count < 0 || count > MaxStrokeCopies || (count && !copies)) return -1;
    // Validate before starting the original dab. No transform can mutate an
    // existing stroke or leave coverage behind after a malformed request.
    int used = 0;
    for (int i = 0; i < count; ++i) {
        const auto *m = copies + 6 * i;
        const float a = m[0], b = m[1], tx = m[2], c = m[3], d = m[4], ty = m[5];
        constexpr float tolerance = .002f;
        if (!(std::abs(tx) <= 32768 && std::abs(ty) <= 32768 &&
              std::abs(a * a + c * c - 1) <= tolerance && std::abs(b * b + d * d - 1) <= tolerance &&
              std::abs(a * b + c * d) <= tolerance)) return -1;
        bool duplicate = a == 1 && b == 0 && tx == 0 && c == 0 && d == 1 && ty == 0;
        for (int j = 0; j < used && !duplicate; ++j) {
            const auto &p = m_copies[j];
            duplicate = a == p.a && b == p.b && tx == p.tx && c == p.c && d == p.d && ty == p.ty;
        }
        if (!duplicate) m_copies[used++] = {a, b, tx, c, d, ty, 1.f / (a * d - b * c)};
    }
    return used;
}

bool DesktopRaster::beginSymmetricStroke(float x, float y, float pressure, Pixel color, float size, int brush,
                                         const float *copies, int count)
{
    const int tip = brush & ~EraseTip;
    if (targetsVector() || count < 1 || tip < Round || (tip > Pigment && tip != Smudge)) return false;
    const int used = prepareCopies(copies, count);
    if (used < 0) return false;
    if (!beginStroke(x, y, pressure, color, size, brush)) return false;
    m_copyCount = used;
    if (tip == Smudge) return true;
    for (int i = 0; i < m_copyCount; ++i) {
        if (m_brushFlow < 1 && !isShape(tip)) {
            const auto p = m_copies[i].map(m_last);
            maskBounds(flowDab(i + 1, p.x, p.y, p.pressure));
        } else {
            trace(m_last, m_last, &m_copies[i]);
        }
    }
    return true;
}

bool DesktopRaster::moveStroke(const float *samples, int count, const int *times, const PenTilt *tilts)
{
    if (m_brush < 0 || !samples || count <= 0 || count > MaxBatch) return false;
    // Reject invalid batches atomically.
    for (int i = 0; i < count; ++i) {
        const auto *p = samples + 3 * i;
        if (!validPoint(p[0], p[1], p[2]) || (tilts && !PenTilt::at(tilts, i).valid())) return false;
        if (times && (times[i] < 0 || (i && times[i] < times[i - 1]))) return false;
    }
#ifdef REVERIE_KRITA
    if (m_preset) {
        movePreset(samples, count, times, tilts);
        return true;
    }
#endif
    if (m_brush == Liquify) return moveLiquify(samples, count);
    if (m_brush == Smudge) return moveSmudge(samples, count);
    if (gradient()) {
        const auto *p = samples + 3 * (count - 1);
        moveGradient(p[0], p[1]);
        return true;
    }
    if (isShape(m_brush)) {
        // The anchor stays fixed. Only the last pointer in the batch controls the preview.
        invalidateMask();
        clearMask();
        const auto *p = samples + 3 * (count - 1);
        moveShape({p[0], p[1], 1});
        return true;
    }
    if (m_brush == StampBrush && m_stamp->stepCost && !preflightStamp(samples, count)) return false;
    for (int i = 0; i < count; ++i) {
        const auto *p = samples + 3 * i;
        const Point next{p[0], p[1], p[2], PenTilt::at(tilts, i)};
        if (m_brush == StampBrush) {
            if (m_stamp->response.usesMotion()) m_stamp->motion.advance(next.x, next.y, times ? times[i] : -1);
            if (m_stamp->response.sketch.enabled) sketchPoint(next);
            else if (m_stamp->response.curveBrush.enabled) curvePoint(next);
            else moveDabs(m_stamp.get(), m_coverage, next);
        } else if (m_brushFlow < 1) moveDabs(nullptr, m_coverage, next);
        else traceAll(m_last, next);
        if (m_surface && !m_surface->mask.empty()) moveDabs(m_maskTip.get(), m_maskCoverage, next);
        m_last = next;
    }
    return true;
}

// A library row can be scrolled into view with the scratchpad open. Keep its pixels, history,
// scatter seed and pressure curve local, sharing only the immutable texture and secondary tip.
bool DesktopRaster::renderStampPreview(const SampledTip &stamp, const PresetSettings &settings,
                                        int64_t surfaceKey, const BrushPreviewPressure &pressure,
                                        std::vector<uint8_t> &frame) const
{
    const float diameter = settings[0], opacity = settings[1], flow = settings[2];
    const float angle = settings[3], spacing = settings[4];
    if (painting() || m_current.layers.empty() || !(diameter >= 1 && diameter <= 1000 &&
        opacity >= 0 && opacity <= 1) || !stamp.response.valid()) return false;
    const bool eraser = stamp.response.composite == BlendMode::Erase;
    const BrushPreview path(diameter, opacity, pressure, eraser);
    const auto *p = path.points;
    DesktopRaster strip;
    if (!strip.create(BrushPreview::Width, BrushPreview::Height, 0, {}, {})) return false;
    if (eraser || stamp.response.smudge.enabled) {
        constexpr int w = BrushPreview::Width, h = BrushPreview::Height;
        auto base = std::make_shared<Raster>(w, h);
        for (int y = h / 4; y < 3 * h / 4; ++y) {
            if (eraser) base->fillSpan(w / 20, w * 19 / 20, y, 0xaaffffffu);
            else for (int x = w / 14; x < w * 9 / 10; x += w / 6) {
                base->fillSpan(x, x + w / 16, y, 0xbfffffff);
            }
        }
        strip.m_current.layers.front().image = std::move(base);
    }
    auto draw = [&](float strength) {
        auto begin = [&] {
            return strip.beginStampStroke(p[0], p[1], p[2], path.ink, path.size, stamp.width, stamp.height,
                                          stamp.mask, spacing, angle, false, nullptr, 0,
                                          stamp.scatter, stamp.scatterBothAxes, stamp.response);
        };
        if (!strip.setBrushFlow(strength) || !strip.withSurface(path.size, surfaceKey, *this, begin) ||
            !strip.moveStroke(p + 3, path.count - 1, path.times + 1) || !strip.endStroke()) return false;
        strip.renderFrame();
        return true;
    };
    if (!draw(flow)) return false;
    // A dry mask may remove all dabs at preview scale. Keep the actual brush settings intact.
    auto visible = [](Pixel pixel) { return (pixel >> 24) >= 12; };
    if (surfaceKey && flow > 0 && flow < 1 &&
        std::count_if(strip.m_composite.begin(), strip.m_composite.end(), visible) < 16 &&
        !draw(1.f)) return false;
    frame = std::move(strip.m_frame);
    return true;
}

// Only the session's engine thread enters this method. No operation changes the active
// surface, so autosaving and reading the original document remain safe between input batches.
int DesktopRaster::scratch(ScratchOp action, int width, int height, const float *points, int count,
                           int brush, Pixel ink, float size, float flow, float angle, float spacing,
                           int shape, float ratio, float hardness, const uint8_t *&pixels, const int *times,
                           const SampledTip &stamp, int64_t surfaceKey, const PenTilt *tilts)
{
    pixels = nullptr;
    if (!stamp.response.valid()) return -1;
    if (action == ScratchOp::Clear) {
        m_scratch.reset();
        return 0;
    }
    if (width <= 0 || height <= 0 || width > ScratchSide || height > ScratchSide ||
        count < 0 || count > MaxBatch || (count && !points) || painting()) return -1;
    if (tilts) for (int i = 0; i < count; ++i) if (!PenTilt::at(tilts, i).valid()) return -1;
    if (action == ScratchOp::Begin) {
        if (count < 1) return -1;
        if (!m_scratch) {
            auto pad = std::make_unique<DesktopRaster>();
            if (!pad->create(width, height, 0, {}, {})) return -1;
            // An erase-only preset would leave an empty scratchpad indistinguishable from a failed stroke.
            if (brush == ScratchStamp && stamp.response.composite == BlendMode::Erase) {
                pad->m_current.layers.front().image = std::make_shared<Raster>(width, height, 0x99000000u);
            }
            m_scratch = std::move(pad);
        }
    }
    if (!m_scratch || m_scratch->m_current.width != width || m_scratch->m_current.height != height) return -1;
    auto &pad = *m_scratch;
    const auto execute = [&]() -> bool {
        switch (action) {
        case ScratchOp::Begin: {
            if (pad.painting() || !pad.setBrushFlow(flow)) return false;
            const float x = points[0], y = points[1], pressure = points[2];
            const auto tilt = PenTilt::at(tilts, 0);
            const auto begin = [&]() -> bool {
                if (brush == -1 || brush == ScratchErasePreset) {
#ifdef REVERIE_KRITA
                    pad.m_library = m_library;
                    return pad.beginPresetStroke(x, y, pressure, ink, size, flow, angle, spacing,
                                                 brush == ScratchErasePreset,
                                                 nullptr, 0, tilt);
#else
                    return false;
#endif
                }
                if (brush == ScratchStamp) {
                    return pad.beginStampStroke(x, y, pressure, ink, size, stamp.width, stamp.height,
                                                stamp.mask, spacing, angle, false, nullptr, 0,
                                                stamp.scatter, stamp.scatterBothAxes, stamp.response, tilt);
                }
                if (brush == -2) {
                    return pad.beginKritaStroke(x, y, pressure, ink, size, shape, ratio, hardness,
                                                spacing, angle, false, nullptr, 0);
                }
                if (brush != Round && brush != Pencil && brush != Soft && brush != Calligraphy &&
                    brush != Spray && brush != Pigment && brush != Smudge && brush != Eraser) return false;
                return pad.beginStroke(x, y, pressure, ink, size, brush);
            };
            return pad.withSurface(size, surfaceKey, *this, begin) &&
                   (count == 1 || pad.moveStroke(points + 3, count - 1, times ? times + 1 : nullptr,
                                                tilts ? tilts + 1 : nullptr));
        }
        case ScratchOp::Move:
            return pad.painting() && count > 0 && pad.moveStroke(points, count, times, tilts);
        case ScratchOp::End:
            if (!pad.painting() || (count && !pad.moveStroke(points, count, times, tilts)) ||
                !pad.endStroke()) return false;
            while (pad.m_undo.size() > 16) {
                pad.m_undoBytes -= pad.m_undo.front().bytes;
                pad.m_undo.pop_front();
            }
            return true;
        case ScratchOp::Undo:
            return pad.undo();
        case ScratchOp::Cancel:
            pad.cancelStroke();
            return true;
        default:
            return false;
        }
    };
    try {
        if (!execute()) {
            pad.cancelStroke();
            return -1;
        }
        pixels = pad.renderFrame();
        if (pad.painting()) return 2;
        if (pad.canUndo()) return 1;
        // Once the history limit is reached, the oldest undoable frame may still contain ink.
        return std::any_of(pad.m_composite.begin(), pad.m_composite.end(),
                           [](Pixel pixel) { return pixel >> 24; }) ? 4 : 0;
    } catch (...) {
        m_scratch.reset();
        throw;
    }
}

std::shared_ptr<Raster> DesktopRaster::paintedStroke() const
{
    auto image = std::make_shared<Raster>(strokeBase());
    const auto paint = [&](DirtyRect rect) {
        for (int y = rect.y; y < rect.y + rect.h; ++y) {
            for (int x = rect.x; x < rect.x + rect.w; ++x) {
                const int at = y * m_current.width + x;
                if (!gradient() && !m_coverage[at]) continue;
                const auto amount = m_current.selection.coverage(x, y);
                if (!amount) continue;
                const Pixel prev = image->pixel(x, y);
                const Pixel next = selectedStrokePixel(prev, x, y, at, amount);
                if (prev != next) image->setPixel(x, y, next);
            }
        }
    };
    if (sparseTrace(m_traceMask.bounds, m_radius)) m_traceMask.visit(paint);
    else paint(m_extent);
    return image;
}

bool DesktopRaster::freehandTargetMatches() const
{
    if (m_freehand.revision != m_current.revision || m_freehand.layer != m_current.active ||
        !hasLayer(m_current.active) || m_freehand.mask != m_current.layers[m_current.active].maskSelected) return false;
    const auto &a = m_freehand.selection;
    const auto &b = m_current.selection;
    return a.x == b.x && a.y == b.y && a.w == b.w && a.h == b.h && a.shape == b.shape;
}

bool DesktopRaster::stashFreehand()
{
    if (targetsVector()) return false;
    if (m_freehand.image || m_selectionPreview || m_brush < 0 || m_brush == Liquify ||
        m_brush == Smudge || m_wetStamp || m_brush == Eraser || m_eraseTip ||
        (m_brush == StampBrush && m_stamp->erase) || isShape(m_brush) || gradient() ||
        dirtyRectEmpty(m_extent)) return false;
    // Materialize before releasing the stroke. Allocation failure leaves it open for normal pen-up.
    // A Krita preset has already composited into its preview, including pressure and random dynamics.
    auto image = m_brush == PresetBrush ? m_preview : paintedStroke();
    const auto &layer = m_current.layers[m_current.active];
    if (!image || !strokeChangeCost(*image, m_autoBlank.get(), m_extent)) return false;
    m_freehand = {std::move(image), m_current.selection, m_current.revision, m_current.active,
                  layer.maskSelected, m_autoBlank, m_extent};
    cancelStroke();
    return true;
}

bool DesktopRaster::restoreFreehand()
{
    if (!m_freehand.image || m_fill || m_selectionPreview) return false;
    if (!freehandTargetMatches()) {
        m_freehand = {};
        return false;
    }
    // Cancel before committing so both the old preview and the original bounds are repainted.
    // Commit consumes the stash only after the history slot is available.
    cancelStroke();
    return commitStrokeImage(m_freehand.image, m_freehand.blank.get(), m_freehand.bounds);
}

bool DesktopRaster::endStroke()
{
    // A vector stroke must commit its path, texture and projection in one history entry.
    if (m_brush < 0 || targetsVector()) return false;
    if (m_freehand.image &&
        (m_brush == Liquify || m_brush == Smudge || m_wetStamp ||
         !freehandTargetMatches() || dirtyRectEmpty(m_extent))) {
        return false;
    }
#ifdef REVERIE_KRITA
    if (m_preset) {
        m_preset.reset();
        if (!dirtyRectEmpty(m_extent) && !commitStrokeImage(m_preview, m_autoBlank.get(), m_extent)) return false;
        m_preview.reset();
        appendOrCoalesce(m_dirty, m_extent);
        m_extent = {};
        m_brush = -1;
        setStrokeBlank({});
        return true;
    }
#endif
    if (m_brush == Smudge || m_wetStamp) {
        if (!dirtyRectEmpty(m_extent) && !commitStrokeImage(m_preview, m_autoBlank.get(), m_extent)) return false;
    } else if (m_brush == Liquify) {
        commitLiquify();
    } else {
        if (!commitStrokeImage(paintedStroke(), m_autoBlank.get(), m_extent)) return false;
    }
    clearMask();
    m_brush = -1;
    setStrokeBlank({});
    return true;
}

void DesktopRaster::cancelStroke()
{
    if (m_brush < 0) return;
    invalidateMask();
#ifdef REVERIE_KRITA
    m_preset.reset();
    m_preview.reset();
#endif
    clearMask();
    m_brush = -1;
    setStrokeBlank({});
}

bool DesktopRaster::fill(int x, int y, Pixel color)
{
    const auto rect = editBounds();
    if (!editable() || x < rect.x || y < rect.y || x >= rect.x + rect.w || y >= rect.y + rect.h) return false;
    if (!m_current.selection.contains(x, y)) return false;
    const auto &base = m_current.layers[m_current.active].target();
    const Pixel old = base->pixel(x, y);
    const Pixel replacement = paintOver(old, color, color >> 24);
    if (old == replacement) return true;
    auto image = std::make_shared<Raster>(*base);
    // Mark each horizontal run on insertion. The common case requires only
    // one pending entry per scanline, not millions of isolated pixel offsets.
    struct Run { uint16_t left, right, row; };
    static_assert(MaxSide <= UINT16_MAX);
    std::vector<Run> pending;
    // With fractional coverage a visit can round back to the original color. Track those
    // runs explicitly so even a 1/255 mask cannot cause the scanline walk to loop.
    std::vector<bool> visited;
    if (m_current.selection.shape && !m_current.selection.shape->alpha.empty()) visited.resize(rect.w * rect.h);
    const auto offset = [&](int col, int row) { return (row - rect.y) * rect.w + col - rect.x; };
    const auto matches = [&](int column, int row) {
        if (!m_current.selection.contains(column, row)) return false;
        if (!visited.empty() && visited[offset(column, row)]) return false;
        const auto target = image->pixel(column, row);
        return target == old || !((target | old) >> 24);
    };
    const auto visit = [&](int column, int row) {
        int left = column;
        int right = column + 1;
        while (left > rect.x && matches(left - 1, row)) --left;
        while (right < rect.x + rect.w && matches(right, row)) ++right;
        if (visited.empty()) {
            image->fillSpan(left, right, row, replacement);
        } else {
            for (int col = left; col < right; ++col) {
                visited[offset(col, row)] = true;
                const auto before = base->pixel(col, row);
                const auto after = selectionBlend(before, replacement, m_current.selection.coverage(col, row));
                if (before != after) image->setPixel(col, row, after);
            }
        }
        pending.push_back({uint16_t(left), uint16_t(right), uint16_t(row)});
        return right;
    };
    visit(x, y);
    while (!pending.empty()) {
        const auto run = pending.back();
        pending.pop_back();
        for (const int row : {run.row - 1, run.row + 1}) {
            if (row < rect.y || row >= rect.y + rect.h) continue;
            for (int column = run.left; column < run.right;) {
                column = matches(column, row) ? visit(column, row) : column + 1;
            }
        }
    }
    commitLayer(std::move(image));
    return true;
}

} // namespace reverie::desktop
