// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopPanelPaint.h"
#include "DesktopSelectionBlend.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <new>

namespace reverie::desktop {
namespace {
constexpr int Samples = 8;
constexpr int MaxSamples = 2 * Samples;
struct Box {
    int left, top, right, bottom;
};
struct Span {
    double left, right;
};

bool inspect(const std::vector<float> &xy, int width, int height, Box &box, int64_t &edgeRows)
{
    if (xy.size() < 6 || xy.size() % 2 || xy.size() > 2 * MaxPanelPoints) return false;
    if (!std::all_of(xy.begin(), xy.end(), [](float v) { return std::isfinite(v); })) return false;
    double area = 0;
    box = {width, height, 0, 0};
    for (size_t i = 0, j = xy.size() - 2; i < xy.size(); j = i, i += 2) {
        const double x = xy[i], y = xy[i + 1];
        area += x * xy[j + 1] - y * xy[j];
        // Clip before conversion: off-canvas points may exceed the range of int.
        const double cx = std::clamp(x, 0., double(width)), cy = std::clamp(y, 0., double(height));
        box.left = std::min(box.left, int(cx));
        box.top = std::min(box.top, int(cy));
        box.right = std::max(box.right, int(std::ceil(cx)));
        box.bottom = std::max(box.bottom, int(std::ceil(cy)));
        const double prev = std::clamp(double(xy[j + 1]), 0., double(height));
        edgeRows += int(std::ceil(std::abs(cy - prev)));
    }
    return std::abs(area) >= 2e-6;
}

// As for the desktop lasso, use half-open edges and evaluate from the upper vertex in either winding.
template<class Emit>
void scan(const std::vector<float> &xy, double y, int width, Emit emit)
{
    double crossings[MaxPanelPoints];
    int count = 0;
    for (size_t i = 0, j = xy.size() - 2; i < xy.size(); j = i, i += 2) {
        if ((xy[i + 1] > y) == (xy[j + 1] > y)) continue;
        const size_t a = xy[i + 1] < xy[j + 1] ? i : j;
        const size_t b = a == i ? j : i;
        const double t = (y - xy[a + 1]) / (double(xy[b + 1]) - xy[a + 1]);
        const double x = xy[a] + t * (double(xy[b]) - xy[a]);
        crossings[count++] = std::clamp(x, 0., double(width));
    }
    std::sort(crossings, crossings + count);
    for (int i = 1; i < count; i += 2) {
        if (crossings[i - 1] < crossings[i]) emit(Span{crossings[i - 1], crossings[i]});
    }
}

// Fractional horizontal spans, accumulated as two changes of coverage followed by a row prefix sum.
void addSpan(std::vector<double> &delta, Span span, double height)
{
    const auto edge = [&](double x, double weight) {
        const int col = int(x);
        if (col + 1 == int(delta.size())) return;
        const double part = weight * (x - col);
        delta[col] += weight - part;
        delta[col + 1] += part;
    };
    edge(span.left, height);
    edge(span.right, -height);
}

unsigned coverage(double area)
{
    return unsigned(std::clamp(area, 0., 1.) * 255 + .5);
}

Pixel over(Pixel dst, Pixel ink, unsigned amount)
{
    // An opaque source weighted by the effective alpha is straight-ARGB source-over.
    return selectionBlend(dst, ink | 0xff000000u, PixelAlpha::premultiply(ink >> 24, amount));
}

// Merge before quantizing, so shared diagonals have no seam and duplicate outlines do not darken the mask.
void addUnion(std::vector<Span> &spans, std::vector<double> &delta, double height)
{
    if (spans.empty()) return;
    std::sort(spans.begin(), spans.end(), [](Span a, Span b) { return a.left < b.left; });
    Span run = spans.front();
    for (const auto span : spans) {
        if (span.left > run.right) {
            addSpan(delta, run, height);
            run = span;
        } else {
            run.right = std::max(run.right, span.right);
        }
    }
    addSpan(delta, run, height);
    spans.clear();
}

// Split at fractional vertex heights so a horizontal edge contributes its actual area. Keep one
// shared sampling grid for all panels in the row, even when many rounded corners coincide.
int splitRow(int y, const std::vector<double> &vertices, std::array<double, MaxSamples + 1> &cuts)
{
    const auto first = std::upper_bound(vertices.begin(), vertices.end(), y);
    const auto last = std::lower_bound(first, vertices.end(), y + 1);
    const int count = last - first > MaxSamples - Samples ? MaxSamples : Samples;
    for (int i = 0; i <= count; ++i) cuts[i] = y + double(i) / count;
    if (count == MaxSamples || first == last) return count;
    const auto end = std::copy(first, last, cuts.begin() + count + 1);
    std::sort(cuts.begin(), end);
    return int(std::unique(cuts.begin(), end) - cuts.begin()) - 1;
}
} // namespace

bool paintPanel(int width, int height, const std::vector<PanelContour> &panels, PanelPixels &out)
try {
    if (!validDimensions(width, height, 1) || panels.empty() || panels.size() > MaxPanelContours) return false;
    std::array<Box, MaxPanelContours> boxes;
    std::vector<double> vertices;
    int top = height, bottom = 0;
    int64_t colorPixels = 0, edgeRows = 0;
    for (size_t i = 0; i < panels.size(); ++i) {
        const auto &p = panels[i];
        auto &box = boxes[i];
        Box hole;
        if (!inspect(p.outer, width, height, box, edgeRows) ||
            (!p.inner.empty() && !inspect(p.inner, width, height, hole, edgeRows))) return false;
        if (box.left >= box.right || box.top >= box.bottom) continue;
        for (size_t j = 1; j < p.outer.size(); j += 2) {
            if (std::floor(p.outer[j]) != p.outer[j]) vertices.push_back(p.outer[j]);
        }
        top = std::min(top, box.top);
        bottom = std::max(bottom, box.bottom);
        if ((p.fill | p.border) >> 24) colorPixels += (box.right - box.left) * (box.bottom - box.top);
    }
    // Bound colored overdraw and pathological crossing counts independently of the sparse union mask.
    if (colorPixels > 4LL * MaxSide * MaxSide || edgeRows > 8LL * MaxSide * MaxPanelContours) return false;
    std::sort(vertices.begin(), vertices.end());
    vertices.erase(std::unique(vertices.begin(), vertices.end()), vertices.end());

    auto fill = std::make_shared<Raster>(width, height);
    auto border = std::make_shared<Raster>(width, height);
    // Use the native ALPHA8 snapshot representation even outside the painted rows.
    auto mask = std::make_shared<Raster>(width, height, 0xff000000u);
    std::vector<Pixel> colors(width), lines(width), maskRow(width);
    std::vector<double> delta(width + 1);
    std::array<std::vector<Span>, MaxSamples> spans;
    std::array<double, MaxSamples + 1> cuts;
    std::vector<Span> holes;
    for (int y = top; y < bottom; ++y) {
        const int samples = splitRow(y, vertices, cuts);
        std::fill(colors.begin(), colors.end(), 0);
        std::fill(lines.begin(), lines.end(), 0);
        bool hasFill = false, hasBorder = false;
        for (size_t i = 0; i < panels.size(); ++i) {
            const auto &box = boxes[i];
            if (y < box.top || y >= box.bottom || box.left >= box.right) continue;
            const auto &p = panels[i];
            const bool paint = (p.fill | p.border) >> 24;
            if (paint) std::fill(delta.begin() + box.left, delta.begin() + box.right + 1, 0.);
            for (int s = 0; s < samples; ++s) {
                scan(p.outer, (cuts[s] + cuts[s + 1]) * .5, width, [&](Span span) {
                    spans[s].push_back(span);
                    if (paint) addSpan(delta, span, cuts[s + 1] - cuts[s]);
                });
            }
            if (!paint) continue;
            hasFill |= (p.fill >> 24) != 0;
            hasBorder |= (p.border >> 24) != 0;
            // The hole is a hard center sample on this panel only. Keep underlying panels intact.
            holes.clear();
            if ((p.border >> 24) && !p.inner.empty()) {
                scan(p.inner, y + .5, width, [&](Span span) { holes.push_back(span); });
            }
            size_t hole = 0;
            double area = 0;
            for (int x = box.left; x < box.right; ++x) {
                area += delta[x];
                const auto amount = coverage(area);
                if (!amount) continue;
                if (p.fill >> 24) colors[x] = over(colors[x], p.fill, amount);
                if (!(p.border >> 24)) continue;
                while (hole < holes.size() && x + .5 >= holes[hole].right) ++hole;
                if (hole == holes.size() || x + .5 < holes[hole].left) lines[x] = over(lines[x], p.border, amount);
            }
        }
        if (hasFill) fill->putRow(y, colors.data());
        if (hasBorder) border->putRow(y, lines.data());
        std::fill(delta.begin(), delta.end(), 0.);
        for (int s = 0; s < samples; ++s) addUnion(spans[s], delta, cuts[s + 1] - cuts[s]);
        double area = 0;
        for (int x = 0; x < width; ++x) {
            area += delta[x];
            const auto amount = coverage(area);
            maskRow[x] = 0xff000000u | (amount * 0x010101u);
        }
        mask->putRow(y, maskRow.data());
    }
    out = {std::move(fill), std::move(border), std::move(mask)};
    return true;
} catch (const std::bad_alloc &) {
    return false;
}
} // namespace reverie::desktop
