// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#include "DesktopSelectionBlend.h"

#include <algorithm>
#include <cmath>
#include <initializer_list>

namespace reverie::desktop {
namespace {
// k)_Blender_Basic.kpp uses a round half-fade tip, 10% spacing, and three independent pressure curves.
// Interpolate the preset's control points without requiring Krita's Qt sensor stack.
struct Knot { float pressure, value; };

float curve(float pressure, std::initializer_list<Knot> knots)
{
    auto a = *knots.begin();
    for (auto b : knots) {
        if (b.pressure <= a.pressure) continue;
        if (pressure <= b.pressure) return a.value + (b.value - a.value) *
            ((pressure - a.pressure) / (b.pressure - a.pressure));
        a = b;
    }
    return a.value;
}

float radiusFactor(float p)
{
    return curve(p, {{0, .122271f}, {.136546f, .290033f}, {.269076f, .803493f},
                     {.333333f, .921397f}, {.39759f, .956332f}, {1, 1}});
}

float smudgeRate(float p)
{
    return curve(p, {{0, .0803213f}, {.128515f, .28514f}, {.706827f, 1}, {1, 1}});
}

// Associated channels keep hidden RGB out of the wet tip. Keep the accumulator in floating
// point so a long stroke can run out of paint rather than leaving an endless one-alpha trail.
struct Wet {
    float a, r, g, b;

    static Wet from(Pixel p)
    {
        const float alpha = float(p >> 24);
        return {alpha, alpha * ((p >> 16) & 255), alpha * ((p >> 8) & 255), alpha * (p & 255)};
    }

    Pixel color() const
    {
        if (a < .5f) return 0;
        const auto channel = [this](float value) { return Pixel(std::clamp(value / a + .5f, 0.f, 255.f)); };
        return (Pixel(a + .5f) << 24) | (channel(r) << 16) | (channel(g) << 8) | channel(b);
    }
};

Wet mix(Wet p, Wet q, float t)
{
    return {p.a + (q.a - p.a) * t, p.r + (q.r - p.r) * t,
            p.g + (q.g - p.g) * t, p.b + (q.b - p.b) * t};
}

template<class Sample>
Wet bilinear(float x, float y, Sample sample)
{
    const int ix = int(std::floor(x)), iy = int(std::floor(y));
    return mix(mix(sample(ix, iy), sample(ix + 1, iy), x - ix),
               mix(sample(ix, iy + 1), sample(ix + 1, iy + 1), x - ix), y - iy);
}

bool clip(double origin, double delta, double low, double high, double &start, double &end)
{
    if (!delta) return low <= origin && origin <= high;
    const double a = (low - origin) / delta, b = (high - origin) / delta;
    start = std::max(start, std::min(a, b));
    end = std::min(end, std::max(a, b));
    return start <= end;
}
} // namespace

struct DesktopRaster::SmudgeState {
    // Each guide carries its own patch, sampled from the immutable target. The symmetry
    // iteration order cannot feed another branch's freshly deposited paint into its tip.
    std::vector<Wet> tips[MaxStrokeCopies + 1];
    int cells;
    Point previous;
    std::shared_ptr<Raster> unmasked;

    void pick(std::vector<Wet> &tip, const Raster &image, const SelectionRegion &region, Point point,
              float radius)
    {
        const auto sample = [&](int x, int y) -> Wet {
            x = std::clamp(x, region.x, region.x + region.w - 1);
            y = std::clamp(y, region.y, region.y + region.h - 1);
            return region.contains(x, y) ? Wet::from(image.pixel(x, y)) : Wet{};
        };
        const int side = cells + 1;
        const float reach = radius * radiusFactor(point.pressure) * .41f;
        const float step = 2 * reach / cells;
        // Replace more of the patch as the smudge length decreases. At full pressure
        // the previous load decays over several dabs, including when crossing transparency.
        const float pickup = tip.empty() ? 1.f : 1.f - .8f * smudgeRate(point.pressure);
        tip.resize(side * side);
        for (int j = 0; j < side; ++j) {
            for (int i = 0; i < side; ++i) {
                const auto fresh = bilinear(point.x - .5f - reach + i * step,
                                            point.y - .5f - reach + j * step, sample);
                auto &load = tip[j * side + i];
                load = mix(load, fresh, pickup);
            }
        }
    }

    DirtyRect dab(DesktopRaster &core, int branch, Point point, Point prior)
    {
        auto &tip = tips[branch];
        if (!point.pressure) {
            tip.clear();
            return {};
        }
        const auto &doc = core.m_current;
        const auto &source = *doc.layers[doc.active].target();
        const auto &selection = doc.selection;
        const auto bounds = core.editBounds();
        const auto region = dirtyRectEmpty(selection) ? SelectionRegion(bounds) : selection;
        if (tip.empty()) {
            const auto start = branch ? core.m_copies[branch - 1].map(prior) : prior;
            if (!start.pressure) {
                pick(tip, source, region, point, core.m_radius);
                return {};
            }
            pick(tip, source, region, start, core.m_radius);
        }
        const float radius = core.m_radius * radiusFactor(point.pressure);
        const float strength = core.m_brushFlow * smudgeRate(point.pressure) *
            curve(point.pressure, {{0, .15261f}, {.060241f, .261044f}, {.88755f, 1}});
        const auto sample = [&](int x, int y) {
            return tip[std::clamp(y, 0, cells) * (cells + 1) + std::clamp(x, 0, cells)];
        };
        const int left = std::max(bounds.x, int(std::floor(point.x - radius)));
        const int top = std::max(bounds.y, int(std::floor(point.y - radius)));
        const int right = std::min(bounds.x + bounds.w, int(std::ceil(point.x + radius)));
        const int bottom = std::min(bounds.y + bounds.h, int(std::ceil(point.y + radius)));
        const bool keepAlpha = core.alphaLocked();
        auto &preview = *core.m_preview;
        auto &work = unmasked ? *unmasked : preview;
        const float fade = 1 / std::max(1.f, .5f * radius);
        const float scale = cells * .5f / radius;
        DirtyRect damage;
        for (int y = top; y < bottom; ++y) {
            const float dy = y + .5f - point.y;
            int first = right, last = left;
            for (int x = left; x < right; ++x) {
                const float dx = x + .5f - point.x;
                const float distance = std::sqrt(dx * dx + dy * dy);
                const float amount = std::clamp((radius + .5f - distance) * fade, 0.f, 1.f);
                const unsigned weight = unsigned(255 * amount * strength + .5f);
                if (!weight) continue;
                const auto opacity = PixelAlpha::premultiply(core.m_color >> 24, selection.coverage(x, y));
                if (!opacity) continue;
                const Pixel paint = bilinear(cells * .5f + dx * scale, cells * .5f + dy * scale, sample).color();
                if (!(paint >> 24)) continue;
                const Pixel before = work.pixel(x, y);
                if (keepAlpha && !(before >> 24)) continue;
                Pixel after = selectionBlend(before, paint, weight);
                if (keepAlpha) after = (before & 0xff000000u) | (after & 0xffffffu);
                if (after == before || !((before | after) >> 24)) continue;
                // Apply the stroke opacity and feathered selection just once, even under overlapping dabs.
                if (unmasked) {
                    work.setPixel(x, y, after);
                    after = selectionBlend(source.pixel(x, y), after, opacity);
                    const auto current = preview.pixel(x, y);
                    if (after == current || !((current | after) >> 24)) continue;
                }
                preview.setPixel(x, y, after);
                first = std::min(first, x);
                last = x + 1;
            }
            if (first < last) damage = dirtyRectUnited(damage, {first, y, last - first, 1});
        }
        pick(tip, source, region, point, core.m_radius);
        return damage;
    }
};

bool DesktopRaster::beginSmudge()
{
    try {
        auto state = std::make_shared<SmudgeState>();
        state->previous = m_last;
        // At most 33x33 samples per arm, independent of brush diameter and canvas size.
        state->cells = 2 * std::clamp(int(std::ceil(m_radius * .5f)), 1, 16);
        const auto &source = *m_current.layers[m_current.active].target();
        if ((m_color >> 24) < 255 || (m_current.selection.shape && !m_current.selection.shape->alpha.empty())) {
            state->unmasked = std::make_shared<Raster>(source);
        }
        m_preview = std::make_shared<Raster>(source);
        m_smudge = std::move(state);
        m_flowUntilNext = flowSpacing();
        return true;
    } catch (...) {
        return false;
    }
}

bool DesktopRaster::moveSmudge(const float *samples, int count)
{
    if (!m_brushFlow || !(m_color >> 24)) return true;
    const auto bounds = editBounds();
    const double spacing = flowSpacing(), pad = m_radius + 1;
    const int diameter = int(std::ceil(2 * pad));
    const int side = m_smudge->cells + 1;
    const int cost = std::min(diameter, bounds.w) * std::min(diameter, bounds.h) + 4 * side * side;
    // Retain the phase through batch boundaries and clipped segments. Preflight all copies
    // before changing any pixels so an oversized batch can be resubmitted in smaller pieces.
    const auto traverse = [&](bool draw) {
        int64_t budget = 64 * 1024 * 1024;
        Point origin = m_last;
        double first = m_flowUntilNext;
        for (int i = 0; i < count; ++i) {
            const auto *p = samples + 3 * i;
            const Point end{p[0], p[1], p[2]};
            const double length = std::hypot(double(end.x) - origin.x, double(end.y) - origin.y);
            const double epsilon = spacing * 1e-7;
            const int steps = first > length + epsilon ? 0 : 1 + int((length + epsilon - first) / spacing);
            if (steps && length > 0) {
                const auto at = [&](int k) {
                    const double t = std::min(1., (first + k * spacing) / length);
                    return Point{float(origin.x + (double(end.x) - origin.x) * t),
                                 float(origin.y + (double(end.y) - origin.y) * t),
                                 float(origin.pressure + (double(end.pressure) - origin.pressure) * t)};
                };
                for (int branch = 0; branch <= m_copyCount; ++branch) {
                    const auto map = [&](Point point) {
                        return branch ? m_copies[branch - 1].map(point) : point;
                    };
                    const auto a = map(origin), b = map(end);
                    double from = 0, to = 1;
                    const bool visible = clip(a.x, double(b.x) - a.x, bounds.x - pad, bounds.x + bounds.w + pad,
                                              from, to) &&
                        clip(a.y, double(b.y) - a.y, bounds.y - pad, bounds.y + bounds.h + pad, from, to);
                    const int begin = visible ? std::max(0, int(std::floor((from * length - first) / spacing))) : 0;
                    const int limit = visible ?
                        std::min(steps, 1 + int(std::ceil((to * length - first) / spacing))) : 0;
                    if (!draw) {
                        budget -= int64_t(std::max(0, limit - begin)) * cost;
                        if (budget < 0) return false;
                        continue;
                    }
                    auto &tip = m_smudge->tips[branch];
                    if (begin) tip.clear();
                    DirtyRect damage;
                    for (int k = begin; k < limit; ++k) {
                        const Point prior = k ? at(k - 1) : m_smudge->previous;
                        damage = dirtyRectUnited(damage, m_smudge->dab(*this, branch, map(at(k)), prior));
                    }
                    if (limit < steps) tip.clear();
                    maskBounds(damage);
                }
                if (draw) m_smudge->previous = at(steps - 1);
            }
            first = std::min(spacing, first + steps * spacing - length);
            origin = end;
        }
        if (draw) {
            m_flowUntilNext = first;
            m_last = origin;
        }
        return true;
    };
    try {
        return traverse(false) && traverse(true);
    } catch (...) {
        cancelStroke();
        return false;
    }
}
} // namespace reverie::desktop
