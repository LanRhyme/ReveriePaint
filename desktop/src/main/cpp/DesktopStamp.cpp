// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#include "DesktopStampRandom.h"

#include <new>

#include <algorithm>
#include <cmath>

namespace reverie::desktop {
namespace {
// For these narrow rows a straight scan is cheaper than clipping both transformed axes.
constexpr int UnclippedSpan = 16;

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

using stamp_random::mixBits;
using stamp_random::unit;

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
bool DesktopRaster::TipPipe::prepare()
{
    if (width < 1 || width > MaxStampSide || height < 1 || height > MaxStampSide ||
        mode < Random || mode > Pressure || pixels.empty() || pixels.size() > MaxMaskBytes) return false;
    const int area = width * height;
    if (pixels.size() % area || pixels.size() / area > MaxMaskFrames) return false;
    frames.resize(pixels.size() / area);
    const auto *plane = pixels.data();
    for (auto &frame : frames) {
        const auto limits = std::minmax_element(plane, plane + area);
        frame.maximum = *limits.second;
        frame.solid = *limits.first == frame.maximum;
        maximum = std::max(maximum, frame.maximum);
        if (!frame.solid) {
            frame.integral.resize((width + 1) * (height + 1));
            buildIntegral(width, height, plane, frame.integral.data());
        }
        plane += area;
    }
    return maximum != 0;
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
    stepCost = 0;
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
    // The narrow axis can shrink below one texel even when the base size never does.
    if (!solid && (minimum * scale < 1 || response.sizeJitter || response.roundnessJitter ||
                   response.roundnessMinimum < 1 || response.hasCurve(StampCurves::Size) ||
                   response.hasCurve(StampCurves::Ratio) || response.hasCurve(StampCurves::TiltSize) ||
                   response.hasCurve(StampCurves::TiltRatio))) buildIntegral(w, h, mask, integral);
}

DesktopRaster::Stamp::Sampler DesktopRaster::Stamp::sampler(const TipPipe *pipe, uint64_t index,
                                                            float pressure) const
{
    if (!animated) return {width, height, solid, maximum, mask, integral};
    // Resolve from the dab's arc-length index. Clipping and symmetry never consume extra random values.
    const auto count = pipe->frames.size();
    size_t slot;
    switch (pipe->mode) {
    case TipPipe::Random:
        slot = mixBits((seed ^ 0x94d049bb133111ebULL) + index) % count;
        break;
    case TipPipe::Pressure:
        slot = size_t(pressure * float(count - 1) + .5f);
        break;
    default:
        slot = index % count;
        break;
    }
    const auto &frame = pipe->frames[slot];
    return {width, height, frame.solid, frame.maximum, pipe->pixels.data() + slot * width * height,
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

float DesktopRaster::Stamp::Sampler::sample(float x, float y, float zoomX, float zoomY,
                                             float inverseX, float inverseY) const
{
    const float w = width * zoomX, h = height * zoomY;
    const float wx = std::min(std::min(1.f, w), .5f * w + .5f - std::abs(x));
    const float wy = std::min(std::min(1.f, h), .5f * h + .5f - std::abs(y));
    if (wx <= 0 || wy <= 0) return 0;
    if (solid) return maximum * wx * wy;
    const float u = x * inverseX + width * .5f, v = y * inverseY + height * .5f;
    if (zoomY < 1) {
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
        // Roundness only contracts Y. For mixed scaling a one-texel window gives the same
        // bilinear interpolation along X as enlargement, while Y still averages all covered rows.
        const bool enlargeX = zoomX >= 1;
        const float left = enlargeX ? std::clamp(u - .5f, 0.f, float(width - 1)) :
                           std::clamp(u - .5f * inverseX, 0.f, float(width));
        const float right = enlargeX ? left + 1 : std::clamp(u + .5f * inverseX, 0.f, float(width));
        const float top = std::clamp(v - .5f * inverseY, 0.f, float(height));
        const float bottom = std::clamp(v + .5f * inverseY, 0.f, float(height));
        const auto total = prefix(right, bottom) - prefix(right, top) - prefix(left, bottom) + prefix(left, top);
        return std::clamp(float(total * (enlargeX ? wx : zoomX) * zoomY), 0.f, float(maximum));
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

void DesktopRaster::Stamp::Variation::rotate(double angle)
{
    const float c = snapAxis(std::cos(angle)), s = snapAxis(std::sin(angle));
    const float x = cosine;
    cosine = x * c - sine * s;
    sine = x * s + sine * c;
}

void DesktopRaster::Stamp::applyTilt(Variation &v, PenTilt tilt) const
{
    const auto &curves = *response.curves;
    // An upright pen can spin on its own axis. Its absent tilt must not shrink the tip.
    const bool inclined = tilt.x || tilt.y;
    float elevation = -1;
    const auto multiply = [&](StampCurves::Channel channel, float &target) {
        if (curves.tables[channel].empty()) return;
        const auto axis = curves.axes[channel - StampCurves::TiltSize];
        float sensor;
        if (axis == StampCurves::Barrel) sensor = .5f + tilt.rotation / 360.f;
        else if (!inclined) return;
        else if (axis == StampCurves::Horizontal) sensor = 1 - std::abs(tilt.x) / 60;
        else if (axis == StampCurves::Vertical) sensor = 1 - std::abs(tilt.y) / 60;
        else {
            if (elevation < 0) elevation = tilt.elevation();
            sensor = elevation;
        }
        target *= curves.sample(channel, sensor);
    };
    multiply(StampCurves::TiltSize, v.size);
    multiply(StampCurves::TiltOpacity, v.opacity);
    multiply(StampCurves::TiltFlow, v.flow);
    multiply(StampCurves::TiltRatio, v.roundness);
    if ((inclined || curves.usesBarrel()) && !curves.tables[StampCurves::TiltRotation].empty()) {
        // Krita's additive sensors use the full unit interval for the curve, including
        // the negative half of a barrel turn. Apply symmetry and jitter afterwards.
        const float input = curves.usesBarrel() ? .5f + tilt.rotation / 360.f : tilt.direction();
        const double direction = 2. * curves.sample(StampCurves::TiltRotation, input) - 1;
        v.rotate((direction * curves.rotationStrength - 1) * PenTilt::pi);
    }
}

void DesktopRaster::Stamp::applyMotion(Variation &v, uint64_t dab, double t, PenTilt tilt) const
{
    const auto &curves = *response.curves;
    double scaling = 1., additive = 0.;
    bool scalesAngle = false;
    for (const auto &curve : curves.motion) {
        const float input = motion.input(curve, dab, t, strokeRandom[curve.target]);
        const float factor = StampCurves::sampleTable(curve.table, input);
        switch (curve.target) {
        case StampMotionCurve::Size: v.size *= factor; break;
        case StampMotionCurve::Opacity: v.opacity *= factor; break;
        case StampMotionCurve::Flow: v.flow *= factor; break;
        case StampMotionCurve::Ratio: v.roundness *= factor; break;
        case StampMotionCurve::Rotation:
            if (curve.sensor == StampMotionCurve::PerStroke) additive = 2. * factor - 1.;
            else {
                scaling *= factor;
                scalesAngle = true;
            }
            break;
        default: break;
        }
    }
    if (curves.motionRotation) {
        // Rotation has a single half-turn origin even when pen and motion sensors combine.
        const bool pen = (tilt.x || tilt.y || curves.usesBarrel()) && response.hasCurve(StampCurves::TiltRotation);
        const double angle = additive - (scalesAngle ? 2. * scaling - 1. : 0.);
        v.rotate((angle * curves.rotationStrength - (pen ? 0. : 1.)) * PenTilt::pi);
    }
}

DesktopRaster::Stamp::Variation DesktopRaster::Stamp::vary(uint64_t index, float pressure, PenTilt tilt, double t) const
{
    if (!response.active()) return {.15f + .85f * pressure, 1, std::sqrt(pressure), 1};
    Variation v{response.value(StampCurves::Size, pressure, response.sizeMinimum),
                response.value(StampCurves::Ratio, pressure, response.roundnessMinimum),
                response.value(StampCurves::Opacity, pressure, response.opacityMinimum),
                response.value(StampCurves::Flow, pressure, response.flowMinimum)};
    if (response.followDirection) {
        // Recover the tangent from the very same normal used by single-axis scatter.
        v.cosine = normalY;
        v.sine = -normalX;
    }
    if (response.tilted()) applyTilt(v, tilt);
    if (response.usesMotion()) applyMotion(v, index / impressions, t, tilt);
    if (!response.jittered()) return v;
    // Key by absolute impression, never by call or guide branch. Separate shape, transfer and
    // scatter streams so toggling one channel doesn't scramble the others or the secondary tip.
    const auto shape = mixBits((seed ^ 0x243f6a8885a308d3ULL) + index);
    const auto transfer = mixBits((seed ^ 0x13198a2e03707344ULL) + index);
    v.size *= 1 - response.sizeJitter * unit(shape, 0);
    v.roundness *= 1 - response.roundnessJitter * unit(shape, 21);
    v.opacity *= 1 - response.opacityJitter * unit(transfer, 0);
    v.flow *= 1 - response.flowJitter * unit(transfer, 21);
    v.flipX = response.flipXJitter && (shape >> 63);
    v.flipY = response.flipYJitter && (transfer >> 63);
    if (response.angleJitter) {
        v.rotate((2 * unit(shape, 42) - 1) * response.angleJitter * PenTilt::pi);
    }
    return v;
}

DesktopRaster::Stamp::Branch DesktopRaster::Stamp::axis(int branch, uint64_t index, const Variation &v) const
{
    if (flipX || flipY) {
        // The secondary tip retains its original single fuzzy sensor for both axes.
        uint64_t bits = mixBits(seed + (index >> 6));
        if (!bits || bits == UINT64_MAX) bits ^= 1;
        return ((bits >> (index & 63)) & 1) ? mirrored[branch] : branches[branch];
    }
    const auto &base = branches[branch];
    auto axis = base;
    if (response.rotates()) {
        // Compose the extra local rotation before the guide, including reflected guides.
        axis.xx = v.cosine * base.xx + v.sine * base.yx;
        axis.xy = v.cosine * base.xy + v.sine * base.yy;
        axis.yx = v.cosine * base.yx - v.sine * base.xx;
        axis.yy = v.cosine * base.yy - v.sine * base.xy;
    }
    if (response.rotates() || v.roundness != 1) {
        axis.halfWidth = (std::abs(axis.yy) * width + std::abs(axis.xy) * height * v.roundness) * base.halfDet;
        axis.halfHeight = (std::abs(axis.yx) * width + std::abs(axis.xx) * height * v.roundness) * base.halfDet;
    }
    if (v.flipX) { axis.xx = -axis.xx; axis.xy = -axis.xy; }
    if (v.flipY) { axis.yx = -axis.yx; axis.yy = -axis.yy; }
    return axis;
}

DesktopRaster::DabPosition DesktopRaster::dabPosition(const Stamp *tip, int branch, Point p) const
{
    if (!branch) return {p.x, p.y};
    const auto &m = m_copies[branch - 1];
    if (tip && tip->response.varied()) {
        // Round only after subtracting the pixel center. For a mirrored stroke, rounding a large
        // translated coordinate first can change the final coverage by an alpha level.
        return {m.a * double(p.x) + m.b * double(p.y) + m.tx, m.c * double(p.x) + m.d * double(p.y) + m.ty};
    }
    const auto original = m.map(p);
    return {original.x, original.y};
}

DirtyRect DesktopRaster::stampDab(const Stamp &tip, std::vector<uint8_t> &field, int branch, uint64_t index,
                                  double x, double y, float pressure, PenTilt tilt, double t)
{
    if (!m_brushFlow || !pressure) return {};
    const int count = tip.impressions;
    if (count == 1) return stampImpression(tip, field, branch, index, x, y, pressure, tilt, t);
    DirtyRect damage;
    for (int i = 0; i < count; ++i) {
        const auto dab = stampImpression(tip, field, branch, index * count + i, x, y, pressure, tilt, t);
        damage = dirtyRectUnited(damage, dab);
    }
    return damage;
}

DirtyRect DesktopRaster::stampImpression(const Stamp &tip, std::vector<uint8_t> &field, int branch, uint64_t index,
                                         double x, double y, float pressure, PenTilt tilt, double t)
{
    const auto &response = tip.response;
    const bool preset = response.active();
    const auto variation = tip.vary(index, pressure, tilt, t);
    const float zoom = tip.scale * variation.size, zoomY = zoom * variation.roundness;
    // Discard subnormals only once even a fully opaque sample cannot contribute half an alpha unit.
    if (zoom < 1.f / (32 * MaxStampSide) || zoomY < 1.f / (512 * MaxStampSide)) return {};
    const float opacity = variation.opacity;
    const DabFlow flow{m_brushFlow * variation.flow, preset ? int(255 * opacity + .5f) : 255};
    // The secondary stamp is a mask applied to completed coverage. Never apply brush flow twice.
    const bool buildUp = &field == &m_coverage && flow.amount < 1;
    const bool pressureTexture = &field == &m_coverage && m_surface && m_surface->pressureTexture();
    // Secondary tips affect coverage only. Mirrored branches share jitter but have their own tangent.
    auto* colors = &field == &m_coverage && tip.colors.active() ? &m_stamp->colors : nullptr;
    StampColorField::Sample color{};
    if (colors && response.tangent.active()) {
        double dx = tip.normalY, dy = -tip.normalX;
        if (branch && response.tangent.needsDirection()) {
            const auto &m = m_copies[branch - 1];
            const double x = m.a * dx + m.b * dy;
            dy = m.c * dx + m.d * dy;
            dx = x;
        }
        color = StampColorField::Sample::rgb(response.tangent.rgb(tilt, dx, dy));
    } else if (colors && !response.hatching.enabled) {
        const auto bits = mixBits((tip.seed ^ 0xa4093822299f31d0ULL) + index);
        color = colors->sample(uint8_t(bits >> 56), pressure);
    }
    // During buildup, flow approaches the preset's opacity limit. Applying the
    // pressure curve to the tip as well would attenuate the same dab twice.
    const float strength = preset && buildUp ? 1.f : opacity;
    const auto *pipe = tip.animated ? (&field == &m_coverage ? &m_surface->primary : &m_surface->mask) : nullptr;
    const auto sampler = tip.sampler(pipe, index, pressure);
    const auto cap = buildUp ? flow.limit : pressureTexture ? 255 : int(sampler.maximum * opacity + .5f);
    if (!cap && !m_wetStamp) return {};
    const auto axis = tip.axis(branch, index, variation);
    // Preserve the two original float roundings for existing brushes and the secondary tip.
    if (!response.varied()) { x = float(x); y = float(y); }
    if (tip.scatterRadius) {
        // Three separate 21-bit samples: the fuzzy strength and two signed offsets.
        // Scatter in the original stroke frame, then reflect/rotate the displacement.
        const auto bits = mixBits((tip.seed ^ 0xd1b54a32d192ed03ULL) + index);
        const float weight = response.scatterPressure ? response.value(StampCurves::Scatter, pressure, 0.f)
                                                      : unit(bits, 0);
        const float radius = tip.scatterRadius * variation.size * weight;
        const float offset = radius * (2 * unit(bits, 21) - 1);
        const float dx = tip.scatterBothAxes ? offset : offset * tip.normalX;
        const float dy = tip.scatterBothAxes ? radius * (2 * unit(bits, 42) - 1) : offset * tip.normalY;
        if (branch) {
            const auto &m = m_copies[branch - 1];
            x += m.a * dx + m.b * dy;
            y += m.c * dx + m.d * dy;
        } else {
            x += dx;
            y += dy;
        }
        if (!response.varied()) { x = float(x); y = float(y); }
    }
    if (m_wetStamp) {
        return wetImpression(tip, axis, sampler, variation, branch, index, x, y, pressure,
                             colors ? colors->ink(color) : m_color);
    }
    std::optional<HatchPattern> hatching;
    if (response.hatching.enabled) {
        const auto &h = response.hatching;
        const auto control = [&](StampCurves::Channel channel, float strength) {
            return strength < 0 ? -1.f : strength * response.value(channel, pressure, 1.f);
        };
        float cross = control(StampCurves::Crosshatching, h.crossScale);
        if (h.randomCross) cross *= unit(mixBits((tip.seed ^ 0xcb5710df9a35f0b5ULL) + index), 0);
        hatching.emplace(h, control(StampCurves::HatchAngle, h.angleScale),
                         control(StampCurves::Separation, h.separationScale),
                         control(StampCurves::Thickness, h.thicknessScale), cross);
    }
    const float inverse = 1.f / zoom, inverseY = 1.f / zoomY;
    const float padX = axis.halfWidth * zoom + 1, padY = axis.halfHeight * zoom + 1;
    const auto rect = editBounds();
    const int left = std::max(rect.x, int(std::floor(x - padX)));
    const int right = std::min(rect.x + rect.w, int(std::ceil(x + padX)));
    const int top = std::max(rect.y, int(std::floor(y - padY)));
    const int bottom = std::min(rect.y + rect.h, int(std::ceil(y + padY)));
    if (left >= right || top >= bottom) return {};
    const float rx = tip.width * zoom * .5f + .5f, ry = tip.height * zoomY * .5f + .5f;
    const bool clipRows = (axis.xy || axis.yx) && right - left > UnclippedSpan;
    const bool bounds = !buildUp && !pressureTexture && tip.bounded && .5f * inverseY <= Stamp::Block;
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
                const int ty = std::clamp(int(v * inverseY + tip.height * .5f), 0, tip.height - 1);
                const auto limit = tip.maxima[ty / Stamp::Block][tx / Stamp::Block];
                if (coverage[col] >= uint8_t(limit * opacity + .5f)) continue;
            }
            float amount = sampler.sample(u, v, zoom, zoomY, inverse, inverseY);
            if (hatching && amount > 0) {
                float px = float(col), py = float(row);
                if (branch) {
                    // Evaluate in the unreflected coordinate system, as if the entire dab was mirrored.
                    const auto &copy = m_copies[branch - 1];
                    copy.local(px + .5f - copy.tx, py + .5f - copy.ty, px, py);
                    px -= .5f;
                    py -= .5f;
                }
                const float lines = hatching->coverage(px, py);
                if (colors) color = StampColorField::Sample::interpolate(m_color, response.color.secondary, lines);
                else if (!response.hatching.background) amount *= lines;
            }
            auto alpha = uint8_t(amount * strength + .5f);
            if (alpha && pressureTexture) alpha = pressureTextureAlpha(alpha, col, row, pressure, flow);
            const auto value = buildUp ? flow.accumulate(coverage[col], alpha) : alpha;
            if (value > coverage[col]) {
                coverage[col] = value;
                if (colors) colors->put(row * m_current.width + col, color);
                changed = true;
            }
        }
    }
    return changed ? DirtyRect{left, top, right - left, bottom - top} : DirtyRect{};
}

bool DesktopRaster::beginStampStroke(float x, float y, float pressure, Pixel color, float size, int width, int height,
                                     const uint8_t *mask, float spacing, float angle, bool erase,
                                     const float *copies, int count, float scatter, bool scatterBothAxes,
                                     StampPressure response, PenTilt tilt)
{
    if (!response.valid() || !tilt.valid()) return false;
    erase |= response.composite == BlendMode::Erase;
    const bool wet = response.smudge.enabled && !erase;
    if (wet && (m_freehand.image || (m_surface && !m_surface->mask.empty()))) return false;
    const auto *pipe = m_surface && !m_surface->primary.empty() ? &m_surface->primary : nullptr;
    if (pipe && (pipe->width != width || pipe->height != height)) return false;
    std::shared_ptr<const Raster> blank;
    if (!prepareStrokeTarget(blank, !wet && !erase && count == 0) || (erase && alphaLocked()) ||
        !mask || width < 1 || width > MaxStampSide ||
        height < 1 || height > MaxStampSide || !(x >= 0 && x < m_current.width && y >= 0 && y < m_current.height) ||
        !(pressure >= 0 && pressure <= 1 && size >= .5f && size <= 1024.f &&
          spacing >= .05f && spacing <= 2.f && angle >= -180 && angle <= 180 &&
          scatter >= 0 && scatter <= 1)) return false;
    // Older library entries may still carry a pixel-brush slider value. Do not move line anchors.
    if (response.lines()) scatter = 0;
    const int used = prepareCopies(copies, count);
    if (used < 0) return false;
    auto &tip = *m_stamp;
    if (erase) {
        response.color = {};
        response.tangent = {};
    }
    if (response.sketch.enabled) {
        if (!tip.history) tip.history.reset(new (std::nothrow) SketchHistory);
        if (!tip.history) return false;
        tip.history->reset();
        if (erase) response.sketch.randomRgb = false;
    }
    // Advance once per randomized stroke. Quick-shape drags reuse the captured pattern.
    const bool randomPipe = pipe && pipe->mode == TipPipe::Random;
    const bool perStroke = response.curves && response.curves->randomStroke;
    const bool advance = (scatter || response.jittered() || response.color.jitter() || randomPipe || perStroke ||
                          response.sketch.enabled || response.hatching.randomCross) &&
                         !m_freehand.image;
    const auto seed = advance ? mixBits(tip.seed + 0x9e3779b97f4a7c15ULL) : tip.seed;
    const size_t pixels = wet ? 0 : size_t(m_current.width) * m_current.height;
    const bool directColor = response.tangent.active() || (response.sketch.enabled && response.sketch.randomRgb) ||
                             (response.hatching.enabled && response.hatching.background && !erase);
    if (!tip.colors.prepare(response.color, pixels, color, seed, directColor)) return false;
    if (wet && !beginWetStamp(response.smudge, blank ? *blank : strokeBase(), color >> 24)) return false;
    setStrokeBlank(std::move(blank));
    m_copyCount = used;
    m_brush = StampBrush;
    m_color = color;
    m_last = {x, y, pressure, tilt};
    tip.response = response;
    tip.prepare(width, height, mask, size, spacing, erase, pipe ? pipe->maximum : 0);
    tip.seed = seed;
    if (response.usesMotion()) {
        tip.motion.reset(x, y);
        if (perStroke) {
            for (size_t i = 0; i < tip.strokeRandom.size(); ++i) {
                tip.strokeRandom[i] = unit(mixBits((seed ^ 0x082efa98ec4e6c89ULL) + i), 0);
            }
        }
    }
    startStamp(tip, m_coverage, angle, scatter, scatterBothAxes);
    return true;
}

void DesktopRaster::startStamp(Stamp &tip, std::vector<uint8_t> &field, float angle,
                               float scatter, bool scatterBothAxes)
{
    if (tip.response.curveBrush.enabled) {
        // Unlike a stamp, a curve only paints once the pointer moves.
        tip.curveHistory.reset();
        m_radius = tip.scale * std::max(tip.width, tip.height) * .5f;
        return;
    }
    if (!tip.maximum || !(m_color >> 24)) return;
    // A stationary first dab has no direction. Never inherit the previous stroke's normal.
    tip.scatterBothAxes = scatterBothAxes;
    tip.normalX = 0;
    tip.normalY = 1;
    const int width = tip.width, height = tip.height, used = m_copyCount;
    const auto area = editBounds();
    // Identical full-flow marks combine by maximum. Repeating them can cost 16 full scans
    // without changing a pixel. Low flow and any per-impression randomness still need every mark.
    const bool identical = !m_wetStamp && !tip.animated && !scatter && !tip.response.jittered() &&
                           m_brushFlow == 1 && tip.response.flowMinimum == 1 && !tip.response.hasCurve(StampCurves::Flow) &&
                           !tip.response.hasCurve(StampCurves::TiltFlow) &&
                           !(tip.response.curves && tip.response.curves->motionFlow);
    tip.impressions = identical ? 1 : tip.response.scatterCount;
    if (!tip.response.sketch.enabled && tip.response.varied() && m_brushFlow) {
        // Reserve work for each potentially visible impression, never the skipped part of a path.
        // Row clipping removes rotated corners. Include edge coverage, per-row setup and a fixed
        // cost for tiny tips with very short spacing. A 512 px tip at 5% spacing and count 16
        // can still cross a maximum-size canvas diagonally twice, even in a single input batch.
        const int w = std::max(UnclippedSpan, int(std::ceil(width * tip.scale)) + 8);
        const int h = std::max(UnclippedSpan, int(std::ceil(height * tip.scale)) + 8);
        tip.stepCost = int64_t(256 + std::min(w * h, area.w * area.h)) * tip.impressions;
        tip.remaining = int64_t(1) << 32;
    }
    // Symmetry branches and multi-mark steps can both overlap a soft tip many times.
    const bool overlap = (used + 1) * tip.impressions > 4;
    tip.bounded = !tip.animated && !tip.solid && overlap && .5f / tip.scale <= Stamp::Block;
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
        auto &branch = tip.branches[i];
        branch.reachX = branch.halfWidth * tip.scale + 1;
        branch.reachY = branch.halfHeight * tip.scale + 1;
        if (tip.response.rotates()) {
            // A long tip may turn into view even when its base angle would miss the canvas.
            const double radius = .5 * tip.scale * std::hypot(width, height);
            branch.reachX = radius * std::hypot(m.a, m.b) + 1;
            branch.reachY = radius * std::hypot(m.c, m.d) + 1;
        }
        branch.halfDet = .5f / std::abs(m.inverseDet);
        branch.reachX += tip.scatterRadius * (std::abs(m.a) + std::abs(m.b));
        branch.reachY += tip.scatterRadius * (std::abs(m.c) + std::abs(m.d));
        if (tip.flipX || tip.flipY) {
            // Negate rows of the inverse matrix to reflect in the tip's local axes.
            auto &mirror = tip.mirrored[i];
            mirror = tip.branches[i];
            if (tip.flipX) { mirror.xx = -mirror.xx; mirror.xy = -mirror.xy; }
            if (tip.flipY) { mirror.yx = -mirror.yx; mirror.yy = -mirror.yy; }
        }
        if (tip.response.sketch.enabled) {
            // Sketch tests the brush once in source space. Mirror the resulting segments, not the search.
            m_radius = tip.response.sketch.width * .5f;
            sketchPoint(m_last);
            return;
        }
        const auto point = dabPosition(&tip, i, m_last);
        if (tip.stepCost && m_last.pressure && branch.reaches(point, area)) tip.remaining -= tip.stepCost;
        maskBounds(stampDab(tip, field, i, 0, point.x, point.y, m_last.pressure, m_last.tilt));
    }
}

// Preflight on a local cursor. An oversized move must leave the live dab phase, pattern,
// coverage and secondary tip intact. Splitting a path into batches never resets this limit.
bool DesktopRaster::preflightStamp(const float *samples, int count)
{
    Stamp::Budget budget{m_last, m_stamp->untilNext, m_stamp->remaining};
    for (int i = 0; i < count; ++i) {
        const auto *p = samples + 3 * i;
        const Point next{p[0], p[1], p[2]};
        if (!moveDabs(m_stamp.get(), m_coverage, next, &budget)) return false;
        budget.origin = next;
    }
    m_stamp->remaining = budget.remaining;
    return true;
}

// A null tip uses the built-in procedural brush. Both tip families share exactly the same
// spacing, off-canvas clipping, pressure interpolation and symmetry phase.
bool DesktopRaster::moveDabs(Stamp *tip, std::vector<uint8_t> &field, Point point, Stamp::Budget *budget)
{
    if ((tip && !tip->maximum) || !m_brushFlow || !(m_color >> 24)) return true;
    const uint64_t firstIndex = tip ? tip->dabIndex : 0;
    const bool tilted = tip && (tip->response.tilted() || tip->response.tangent.needsTilt());
    const auto emit = [&](int branch, double x, double y, float pressure, int offset = 0, double t = 1.) {
        if (!tip) return flowDab(branch, x, y, pressure);
        const auto tilt = tilted ? m_last.tilt.mix(point.tilt, t) : PenTilt{};
        return stampDab(*tip, field, branch, firstIndex + offset, x, y, pressure, tilt, t);
    };
    const double spacing = tip ? tip->spacing : flowSpacing();
    double &untilNext = budget ? budget->untilNext : tip ? tip->untilNext : m_flowUntilNext;
    const auto &origin = budget ? budget->origin : m_last;
    const double length = std::hypot(double(point.x) - origin.x, double(point.y) - origin.y);
    if (!length) {
        if (point.pressure > origin.pressure && untilNext == spacing) {
            for (int i = 0; i <= m_copyCount; ++i) {
                const auto at = dabPosition(tip, i, point);
                if (budget) {
                    if (tip->branches[i].reaches(at, editBounds())) budget->remaining -= tip->stepCost;
                    if (budget->remaining < 0) return false;
                } else {
                    maskBounds(emit(i, at.x, at.y, point.pressure));
                }
            }
        }
        return true;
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
    if (tip && !budget) {
        tip->dabIndex += steps;
        if (steps && (tip->response.followDirection || tip->response.tangent.needsDirection() ||
                      (tip->scatterRadius && !tip->scatterBothAxes))) {
            tip->normalX = float((double(origin.y) - point.y) / length);
            tip->normalY = float((double(point.x) - origin.x) / length);
        }
    }
    if (!steps || (!origin.pressure && !point.pressure)) return true;
    const auto rect = editBounds();
    for (int i = 0; i <= m_copyCount; ++i) {
        const auto start = dabPosition(tip, i, origin);
        const auto end = dabPosition(tip, i, point);
        const double dx = end.x - start.x, dy = end.y - start.y;
        const double rx = tip ? tip->branches[i].reachX : m_radius + 1;
        const double ry = tip ? tip->branches[i].reachY : m_radius + 1;
        double from = 0, to = 1;
        if (!clipAxis(start.x, dx, rect.x - rx, rect.x + rect.w + rx, from, to) ||
            !clipAxis(start.y, dy, rect.y - ry, rect.y + rect.h + ry, from, to)) continue;
        const int begin = std::max(0, int(std::floor((from * length - first) / spacing)));
        const int limit = std::min(steps, 1 + int(std::ceil((to * length - first) / spacing)));
        if (budget) {
            budget->remaining -= std::max(0, limit - begin) * tip->stepCost;
            if (budget->remaining < 0) return false;
            continue;
        }
        DirtyRect damage;
        for (int k = begin; k < limit; ++k) {
            const double t = std::min(1.0, (first + k * spacing) / length);
            const float pressure = float(origin.pressure + (double(point.pressure) - origin.pressure) * t);
            const auto dab = emit(i, start.x + dx * t, start.y + dy * t, pressure, k + 1, t);
            damage = dirtyRectUnited(damage, dab);
        }
        maskBounds(damage);
    }
    return true;
}
} // namespace reverie::desktop
