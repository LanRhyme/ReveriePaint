// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopPreview.h"
#include "DesktopPuppet.h"
#include "DesktopSelectionBlend.h"

#include <algorithm>
#include <cmath>
#include <limits>
#include <numeric>
#include <stdexcept>

namespace reverie::desktop {
namespace {

struct Corner {
    double x, y;
    Corner operator-(Corner b) const { return {x - b.x, y - b.y}; }
};

// Each half-plane adds at most one vertex to a convex polygon. The input is a quad clipped at most four times.
template<class Distance, class Intersect>
void clipHalfPlane(Corner *points, int &count, Distance distance, Intersect intersect)
{
    if (!count) return;
    Corner output[12];
    int size = 0;
    Corner a = points[count - 1];
    double da = distance(a);
    for (int i = 0; i < count; ++i) {
        // With nearly coincident edges rounding may produce spurious intersections.
        if (size > 10) {
            count = 0;
            return;
        }
        const auto b = points[i];
        const double db = distance(b);
        if ((da < 0 && db > 0) || (da > 0 && db < 0)) {
            output[size++] = intersect(a, b, da / (da - db));
        }
        if (db >= 0) output[size++] = b;
        a = b;
        da = db;
    }
    count = size;
    std::copy_n(output, count, points);
}

// Clip a convex polygon to [0,width] x [0,height]. Used for both the canvas
// intersection and the fractional coverage of rotated boundary pixels.
int clipToBox(Corner *points, double width, double height, int count = 4)
{
    const auto clip = [&](bool vertical, double boundary, int sign) {
        const auto distance = [&](Corner p) { return sign * ((vertical ? p.x : p.y) - boundary); };
        clipHalfPlane(points, count, distance, [&](Corner a, Corner b, double t) {
            return vertical ? Corner{boundary, a.y + t * (b.y - a.y)} : Corner{a.x + t * (b.x - a.x), boundary};
        });
    };
    clip(true, 0, 1);
    clip(true, width, -1);
    clip(false, 0, 1);
    clip(false, height, -1);
    return count;
}

double area(const Corner *points, int count)
{
    if (count < 3) return 0;
    double sum = 0;
    const auto anchor = points[0];
    for (int i = 1; i + 1 < count; ++i) {
        const auto p = points[i];
        const auto q = points[i + 1];
        sum += (p.x - anchor.x) * (q.y - anchor.y) - (p.y - anchor.y) * (q.x - anchor.x);
    }
    return std::abs(sum) * .5;
}

// A rotated corner of the bounding box may overlap the canvas even when
// the transformed rectangle itself is entirely outside it.
DirtyRect polygonBounds(const Corner *points, int count, int width, int height)
{
    if (area(points, count) < 1e-12) return {};
    double minX = width, minY = height, maxX = 0, maxY = 0;
    for (int i = 0; i < count; ++i) {
        const auto p = points[i];
        minX = std::min(minX, p.x);
        minY = std::min(minY, p.y);
        maxX = std::max(maxX, p.x);
        maxY = std::max(maxY, p.y);
    }
    const int left = std::max(0, int(std::floor(minX))), top = std::max(0, int(std::floor(minY)));
    const int right = std::min(width, int(std::ceil(maxX))), bottom = std::min(height, int(std::ceil(maxY)));
    return {left, top, right - left, bottom - top};
}

double cross(Corner a, Corner b)
{
    return a.x * b.y - a.y * b.x;
}

struct Quad {
    Corner a, b, c, d;

    explicit Quad(const std::array<float, 8> &q)
        : a{q[0], q[1]}, b{q[2], q[3]}, c{q[4], q[5]}, d{q[6], q[7]} {}

    // The desktop bridge sends a sheared rectangle as four independently rounded corners.
    // Same-layer copy supports affine placement only. Reconstruct the parallelogram so
    // even a small rounding error cannot introduce perspective in the selection margins.
    Corner opposite() const { return {b.x + d.x - a.x, b.y + d.y - a.y}; }

    bool affine() const
    {
        const Corner expected = opposite();
        const auto matches = [](double first, double second, double third, double value, double target) {
            const double scale = std::max({1., std::abs(first), std::abs(second), std::abs(third), std::abs(value)});
            return std::abs(value - target) <= 4 * std::numeric_limits<float>::epsilon() * scale;
        };
        return matches(a.x, b.x, d.x, c.x, expected.x) && matches(a.y, b.y, d.y, c.y, expected.y);
    }

    std::array<double, 4> turns() const
    {
        return {cross(b - a, c - b), cross(c - b, d - c), cross(d - c, a - d), cross(a - d, b - a)};
    }

    bool convex() const
    {
        // Preserve either winding so a reflected quad remains valid. Reject folds and collapsed edges.
        const auto values = turns();
        const double sign = values[0] > 0 ? 1 : -1;
        for (double turn : values) if (turn * sign <= 1e-6) return false;
        return true;
    }

    bool translation(DirtyRect bounds) const
    {
        return b.x - a.x == bounds.w && c.y - a.y == bounds.h && b.y == a.y && d.x == a.x &&
               c.x == b.x && c.y == d.y;
    }
};

struct Plane {
    double x, y, c;
    double at(Corner p) const { return x * p.x + y * p.y + c; }
    Plane operator+(Plane v) const { return {x + v.x, y + v.y, c + v.c}; }
    Plane operator*(double k) const { return {x * k, y * k, c * k}; }
};

// Inverse homography around A. (s, t) are coordinates in the AB, AD basis and C = (a, b).
// The normalized source point is (s * g/a, t * g/b) / w with g = a + b - 1.
// Pulling the source edges back as linear inequalities also clips extended selections at the horizon.
struct Perspective {
    Corner origin;
    Plane w, u, v;
    Plane edges[4];

    Perspective(Quad q, DirtyRect bounds, DirtyRect source) : origin(q.a)
    {
        const auto ab = q.b - q.a, ad = q.d - q.a;
        // Use exactly the nonzero cross products checked by Quad::convex.
        const auto [b, g, a, det] = q.turns();
        const Plane s{ad.y / det, -ad.x / det, 0};
        const Plane t{-ab.y / det, ab.x / det, 0};
        const double ga = g / a, gb = g / b;
        w = Plane{0, 0, 1} + s * (ga - 1) + t * (gb - 1);
        u = w * (bounds.x - source.x) + s * (ga * bounds.w);
        v = w * (bounds.y - source.y) + t * (gb * bounds.h);
        edges[0] = u;
        edges[1] = v;
        edges[2] = w * source.w + u * -1;
        edges[3] = w * source.h + v * -1;
    }

    int clip(Corner *points) const
    {
        int count = 4;
        for (const auto &edge : edges) {
            clipHalfPlane(points, count, [&](Corner p) { return edge.at(p - origin); },
                          [](Corner a, Corner b, double t) {
                              return Corner{a.x + t * (b.x - a.x), a.y + t * (b.y - a.y)};
                          });
        }
        return count;
    }

    DirtyRect target(int width, int height) const
    {
        const double right = width, bottom = height;
        Corner points[12] = {{0, 0}, {right, 0}, {right, bottom}, {0, bottom}};
        return polygonBounds(points, clip(points), width, height);
    }

    double coverage(Corner center) const
    {
        bool interior = true;
        for (const auto &edge : edges) {
            const double d = edge.at(center - origin);
            const double extent = (std::abs(edge.x) + std::abs(edge.y)) * .5;
            if (d <= -extent) return 0;
            if (d < extent) interior = false;
        }
        if (interior) return 1;
        const double x = center.x - .5, y = center.y - .5;
        Corner points[12] = {{x, y}, {x + 1, y}, {x + 1, y + 1}, {x, y + 1}};
        const int count = clip(points);
        return std::min(1., area(points, count));
    }

    bool map(Corner center, double &col, double &row) const
    {
        const auto p = center - origin;
        const double denominator = w.at(p);
        if (!(denominator > 0)) return false;
        col = u.at(p) / denominator;
        row = v.at(p) / denominator;
        return std::isfinite(col) && std::isfinite(row);
    }
};

// Same 4x4 controls and rigid moving least squares (alpha = 1) as Android MlsWarp.evaluate.
struct MlsGrid {
    std::array<Corner, 16> original, moved;

    MlsGrid(DirtyRect bounds, const std::array<float, 32> &points)
    {
        for (int i = 0; i < 16; ++i) {
            original[i] = {bounds.x + bounds.w * ((i % 4) / 3.f), bounds.y + bounds.h * ((i / 4) / 3.f)};
            moved[i] = {points[i * 2], points[i * 2 + 1]};
        }
    }

    bool translation(Corner delta) const
    {
        // Allow for the float rounding of thirds when adding the drag offset in Kotlin.
        for (int i = 0; i < 16; ++i) {
            const auto error = moved[i] - original[i] - delta;
            if (std::abs(error.x) > 1.5e-7 * (1 + original[i].x + std::abs(moved[i].x)) ||
                std::abs(error.y) > 1.5e-7 * (1 + original[i].y + std::abs(moved[i].y))) return false;
        }
        return true;
    }

    Corner evaluate(float x, float y) const
    {
        double weights[16], sum = 0;
        Corner p{}, q{};
        for (int i = 0; i < 16; ++i) {
            const float dx = float(original[i].x) - x, dy = float(original[i].y) - y;
            const double d2 = dx * dx + dy * dy;
            if (d2 < 1e-6) return moved[i];
            const double w = weights[i] = 1 / d2;
            sum += w;
            p.x += w * original[i].x;
            p.y += w * original[i].y;
            q.x += w * moved[i].x;
            q.y += w * moved[i].y;
        }
        p = {p.x / sum, p.y / sum};
        q = {q.x / sum, q.y / sum};
        double c = 0, s = 0;
        for (int i = 0; i < 16; ++i) {
            const auto a = original[i] - p, b = moved[i] - q;
            c += weights[i] * (a.x * b.x + a.y * b.y);
            s += weights[i] * cross(a, b);
        }
        const double length = std::hypot(c, s);
        c = length > 1e-8 ? c / length : 1;
        s = length > 1e-8 ? s / length : 0;
        return {float(c * (x - p.x) - s * (y - p.y) + q.x), float(c * (y - p.y) + s * (x - p.x) + q.y)};
    }
};

bool validMesh(const std::array<float, 32> &points)
{
    for (float value : points) if (!(std::abs(value) <= 1048576)) return false;
    // Folding is allowed. A fully collapsed set of handles has no well-defined surface.
    const Corner origin{points[0], points[1]};
    Corner axis{};
    for (int i = 2; i < 32; i += 2) {
        const auto v = Corner{points[i], points[i + 1]} - origin;
        if (std::abs(cross(axis, v)) > 1e-6) return true;
        if (std::hypot(v.x, v.y) > std::hypot(axis.x, axis.y)) axis = v;
    }
    return false;
}

// Preserve the exact 21x21 ink grid even if a soft selection extends past the handles.
// Additional strips sample its transparent margins without enlarging the control rectangle.
std::vector<double> meshAxis(int start, int length, int source, int extent)
{
    std::vector<double> result;
    const auto append = [&](int left, int right, int steps) {
        if (left < right) {
            for (int i = 0; i < steps; ++i) result.push_back(left + double(i) * (right - left) / steps);
        }
    };
    append(source, start, 7);
    append(start, start + length, 21);
    append(start + length, source + extent, 7);
    result.push_back(source + extent);
    return result;
}

class MeshWarp {
    // Each cell has two inverse affine maps. The vertices are sorted by y only after
    // deriving the maps, so a fold can reverse the winding without losing its texture.
    struct Triangle {
        Corner top, middle, bottom;
        Plane u, v;

        std::pair<int, int> span(double y, int width, bool layered) const
        {
            if (y < top.y || y > bottom.y || (layered && y == bottom.y)) return {};
            const auto at = [y](Corner a, Corner b) {
                return a.x + (b.x - a.x) * ((y - a.y) / (b.y - a.y));
            };
            const double x = at(top, bottom);
            const double z = y < middle.y || middle.y == bottom.y ? at(top, middle) : at(middle, bottom);
            // Half-open edges avoid blending shared texels twice in a translucent puppet.
            const double right = std::max(x, z) - .5;
            const int end = layered ? int(std::ceil(right - 1e-9)) : int(std::floor(right + 1e-9)) + 1;
            return {std::max(0, int(std::ceil(std::min(x, z) - .5 - 1e-9))), std::min(width, end)};
        }
    };

    static constexpr int BandHeight = 32;
    std::vector<Triangle> m_triangles;
    std::vector<std::vector<int>> m_bands;
    mutable std::vector<int> m_owner, m_next;
    struct Hit { int triangle, next; };
    mutable std::vector<Hit> m_hits;
    mutable int m_row = -1;

    void add(Corner a, Corner b, Corner c, Corner source, Corner du, Corner dv, int width, int height)
    {
        const auto ab = b - a, ac = c - a;
        const double det = cross(ab, ac);
        if (std::abs(det) < 1e-10) return;
        Corner clipped[12] = {a, b, c};
        const auto rect = polygonBounds(clipped, clipToBox(clipped, width, height, 3), width, height);
        if (dirtyRectEmpty(rect)) return;
        target = dirtyRectUnited(target, rect);
        const auto plane = [a](double dx, double dy, double base) {
            return Plane{dx, dy, base - dx * a.x - dy * a.y};
        };
        const auto u = plane((ac.y * du.x - ab.y * dv.x) / det, (ab.x * dv.x - ac.x * du.x) / det, source.x);
        const auto v = plane((ac.y * du.y - ab.y * dv.y) / det, (ab.x * dv.y - ac.x * du.y) / det, source.y);
        if (a.y > b.y) std::swap(a, b);
        if (b.y > c.y) std::swap(b, c);
        if (a.y > b.y) std::swap(a, b);
        const int id = int(m_triangles.size());
        m_triangles.push_back({a, b, c, u, v});
        for (int i = rect.y / BandHeight; i <= (rect.y + rect.h - 1) / BandHeight; ++i) {
            m_bands[i].push_back(id);
        }
    }

    // Walk back-to-front once per sampled row. Path compression skips pixels already
    // claimed by a later triangle, even if hundreds of large folds cover the entire canvas.
    int nextFree(int x) const
    {
        while (m_next[x] != x) {
            m_next[x] = m_next[m_next[x]];
            x = m_next[x];
        }
        return x;
    }

    void prepare(int y) const
    {
        m_row = y;
        const int end = target.x + target.w;
        std::fill(m_owner.begin() + target.x, m_owner.begin() + end, -1);
        const bool layered = m_next.empty();
        if (layered) m_hits.clear();
        else std::iota(m_next.begin() + target.x, m_next.begin() + end + 1, target.x);
        const auto &band = m_bands[y / BandHeight];
        for (auto it = band.rbegin(); it != band.rend(); ++it) {
            const auto [left, right] = m_triangles[*it].span(y + .5, end, layered);
            if (left >= right) continue;
            if (layered) {
                // Keep the depth stack only for this scanline. Reject extreme folds before changing history.
                if (m_hits.size() + (right - left) > 16 * MaxSide) throw std::length_error("Puppet row too dense");
                for (int x = std::max(left, target.x); x < right; ++x) {
                    m_hits.push_back({*it, m_owner[x]});
                    m_owner[x] = int(m_hits.size()) - 1;
                }
                continue;
            }
            for (int x = nextFree(std::max(left, target.x)); x < right; x = m_next[x]) {
                m_owner[x] = *it;
                m_next[x] = nextFree(x + 1);
            }
        }
    }

public:
    DirtyRect target;

    MeshWarp(const MlsGrid &grid, DirtyRect bounds, DirtyRect source, int width, int height)
        : m_bands((height + BandHeight - 1) / BandHeight), m_owner(width), m_next(width + 1)
    {
        const auto xs = meshAxis(bounds.x, bounds.w, source.x, source.w);
        const auto ys = meshAxis(bounds.y, bounds.h, source.y, source.h);
        std::vector<Corner> above(xs.size()), row(xs.size());
        m_triangles.reserve(2 * (xs.size() - 1) * (ys.size() - 1));
        for (size_t j = 0; j < ys.size(); ++j) {
            for (size_t i = 0; i < xs.size(); ++i) {
                row[i] = grid.evaluate(float(xs[i]), float(ys[j]));
                if (!i || !j) continue;
                const Corner tr{xs[i] - source.x, ys[j - 1] - source.y};
                const Corner bl{xs[i - 1] - source.x, ys[j] - source.y};
                const auto step = tr - bl;
                add(row[i - 1], row[i], above[i - 1], bl, {step.x, 0}, {0, step.y}, width, height);
                add(above[i], above[i - 1], row[i], tr, {-step.x, 0}, {0, -step.y}, width, height);
            }
            above.swap(row);
        }
    }

    MeshWarp(const PuppetWarpEngine &engine, DirtyRect source, int width, int height)
        : m_bands((height + BandHeight - 1) / BandHeight), m_owner(width)
    {
        const auto &rest = engine.restVerts();
        const auto &posed = engine.deformedVerts();
        const auto src = [&](int i) { return Corner{rest[2 * i] - source.x, rest[2 * i + 1] - source.y}; };
        const auto dst = [&](int i) { return Corner{posed[2 * i], posed[2 * i + 1]}; };
        m_triangles.reserve(engine.numTris());
        for (int id : engine.triOrder()) {
            const auto &v = engine.tris()[id].v;
            const auto a = src(v[0]);
            add(dst(v[0]), dst(v[1]), dst(v[2]), a, src(v[1]) - a, src(v[2]) - a, width, height);
        }
    }

    template<class Sample>
    void visit(int x, int y, Sample sample) const
    {
        if (m_row != y) prepare(y);
        const Corner p{x + .5, y + .5};
        for (int id = m_owner[x]; id >= 0;) {
            const Hit hit = m_next.empty() ? m_hits[id] : Hit{id, -1};
            const auto &triangle = m_triangles[hit.triangle];
            sample(triangle.u.at(p), triangle.v.at(p));
            id = hit.next;
        }
    }
};

bool contains(DirtyRect r, int x, int y)
{
    return x >= r.x && y >= r.y && x < r.x + r.w && y < r.y + r.h;
}

// Intersecting two bounding boxes would also select empty margins and holes in a lasso.
// Scan each touched tile row only at entry and commit, using the same rounded alpha as a selection copy.
DirtyRect selectedInkBounds(const Raster &image, const SelectionRegion &region)
{
    DirtyRect result;
    const int right = region.x + region.w;
    for (int y = region.y; y < region.y + region.h; ++y) {
        for (int x = region.x; x < right;) {
            const int end = std::min(right, x + Raster::Side - x % Raster::Side);
            if (const Pixel *row = image.span(x, y)) {
                int left = x, limit = end;
                while (left < limit && !region.clipped(row[left - x], left, y)) ++left;
                if (left < limit) {
                    while (!region.clipped(row[limit - 1 - x], limit - 1, y)) --limit;
                    result = dirtyRectUnited(result, {left, y, limit - left, 1});
                }
            }
            x = end;
        }
    }
    return result;
}

// Normalized weights along one local axis. Shrinking integrates the footprint
// instead of skipping narrow features. Enlargement interpolates between centers.
struct Weights {
    int first, last;
    double head, step = 0, tail = 0;

    Weights(double p, double scale, int length)
    {
        if (scale < 1) {
            const double radius = .5 / scale;
            const double start = std::max(0., p - radius), end = std::min(double(length), p + radius);
            if (start >= end) {
                // Only a rotated pixel corner overlaps the source.
                first = last = p < 0 ? 0 : length - 1;
                head = 1;
                return;
            }
            first = int(start);
            last = int(std::ceil(end)) - 1;
            step = 1 / (end - start);
            head = (std::min(end, first + 1.) - start) * step;
            tail = (end - last) * step;
        } else {
            const double center = std::clamp(p - .5, 0., length - 1.);
            first = int(center);
            last = int(std::ceil(center));
            tail = center - first;
            head = 1 - tail;
        }
    }

    double at(int i) const { return i == first ? head : i == last ? tail : step; }
};

Pixel smooth(const Raster &image, const SelectionRegion &rect, double u, double v, double sx, double sy,
             double coverage, uint8_t *mapped)
{
    const Weights horizontal(u, sx, rect.w);
    const Weights vertical(v, sy, rect.h);
    double alpha = 0, red = 0, green = 0, blue = 0, selected = 0;
    for (int y = vertical.first; y <= vertical.last; ++y) {
        const double weight = vertical.at(y);
        for (int x = horizontal.first; x <= horizontal.last; ++x) {
            const auto mask = rect.coverage(rect.x + x, rect.y + y);
            if (!mask) continue;
            const double part = weight * horizontal.at(x) * (mask / 255.);
            selected += part;
            const auto color = image.pixel(rect.x + x, rect.y + y);
            const double a = (color >> 24) * part;
            alpha += a;
            red += a * ((color >> 16) & 255);
            green += a * ((color >> 8) & 255);
            blue += a * (color & 255);
        }
    }
    // At 1% scale thousands of samples can contribute. Allow for roundoff at half a channel unit.
    const auto rounded = [](double value) { return Pixel(value + .5 + 1e-9); };
    // The transformed selection survives over empty pixels, independently of the layer's alpha.
    if (mapped) *mapped = uint8_t(rounded(selected * coverage * 255));
    const auto opacity = rounded(alpha * coverage);
    if (!opacity) return 0;
    return (opacity << 24) | (rounded(red / alpha) << 16) | (rounded(green / alpha) << 8) | rounded(blue / alpha);
}
} // namespace

bool LayerTransform::valid() const
{
    if (!puppet.empty()) {
        return !quad && !mesh && selectionMode != SelectionTransform::Copy && validPuppet(puppet);
    }
    if (mesh) return !quad && selectionMode != SelectionTransform::Copy && validMesh(*mesh);
    if (quad) {
        for (auto value : *quad) if (!(std::abs(value) <= 1048576)) return false;
        Quad q(*quad);
        if (!q.convex()) return false;
        if (selectionMode == SelectionTransform::Copy) {
            if (!q.affine()) return false;
            q.c = q.opposite();
            if (!q.convex()) return false;
        }
    }
    return std::abs(tx) <= 32768 && std::abs(ty) <= 32768 && std::abs(rotation) <= 180 &&
           std::abs(scaleX) >= .01f && std::abs(scaleX) <= 16 && std::abs(scaleY) >= .01f && std::abs(scaleY) <= 16;
}

const DesktopRaster::Puppet *DesktopRaster::preparePuppet(const int *indices, int count, DirtyRect bounds,
                                                         const LayerTransform &t) const
{
    if (t.puppet.empty()) return nullptr;
    const int density = int(t.puppet[0]);
    const bool paste = t.selectionMode == SelectionTransform::Clipboard;
    const auto &doc = paste ? m_clipboard.source : m_current;
    auto &cache = paste ? m_clipboard.puppet : m_puppet;
    if (paste) indices = &doc.active; // One detached clipboard plane, regardless of the target's index.
    if (!cache || !cache->matches(doc, indices, count, bounds, density)) {
        cache = std::make_shared<Puppet>(doc, indices, count, bounds, density);
    }
    if (!cache->solve(t.puppet)) return nullptr;
    return cache.get();
}

struct DesktopRaster::Transform {
    SelectionRegion source;
    DirtyRect target;
    double cx, cy, cosine, sine, sx, sy, halfWidth, halfHeight, reach;
    bool nearest, identity = false, copy, translate = false, silhouette = false;
    std::optional<Perspective> perspective;
    std::optional<MeshWarp> mesh;

    Transform(const SelectionRegion &rect, DirtyRect bounds, int width, int height, LayerTransform t,
              const Puppet *puppet = nullptr)
        : source(rect), sx(t.scaleX), sy(t.scaleY), nearest(t.nearest),
          copy(t.selectionMode == SelectionTransform::Copy)
    {
        if (puppet) {
            if (puppet->identity) {
                identity = true;
                target = source;
                return;
            }
            const auto &engine = puppet->engine;
            const auto &rest = engine.restVerts();
            const auto &posed = engine.deformedVerts();
            const float dx = posed[0] - rest[0], dy = posed[1] - rest[1];
            for (size_t i = 2; i < rest.size(); i += 2) {
                if (std::abs(posed[i] - rest[i] - dx) <= .001f &&
                    std::abs(posed[i + 1] - rest[i + 1] - dy) <= .001f) continue;
                silhouette = true;
                mesh.emplace(engine, rect, width, height);
                target = mesh->target;
                return;
            }
            // Every component moved together, including empty selection margins.
            sx = sy = 1;
            t.rotation = 0;
            t.tx = dx;
            t.ty = dy;
        } else if (t.mesh) {
            const MlsGrid grid(bounds, *t.mesh);
            const auto delta = grid.moved[0] - grid.original[0];
            if (!grid.translation(delta)) {
                mesh.emplace(grid, bounds, rect, width, height);
                target = mesh->target;
                return;
            }
            sx = sy = 1;
            t.rotation = 0;
            t.tx = float(delta.x);
            t.ty = float(delta.y);
        } else if (t.quad) {
            Quad q(*t.quad);
            if (copy) q.c = q.opposite();
            if (!q.translation(bounds)) {
                perspective.emplace(q, bounds, rect);
                target = perspective->target(width, height);
                return;
            }
            // An unwarped drag can still use the exact translation and mask-sharing paths below.
            sx = sy = 1;
            t.rotation = 0;
            t.tx = float(q.a.x - bounds.x);
            t.ty = float(q.a.y - bounds.y);
        }
        // Exact cardinal angles keep aligned pixel centers and selection edges on the grid.
        if (t.rotation == 0 || std::abs(t.rotation) == 180) {
            cosine = t.rotation == 0 ? 1 : -1;
            sine = 0;
        } else if (std::abs(t.rotation) == 90) {
            cosine = 0;
            sine = t.rotation < 0 ? -1 : 1;
        } else {
            const double radians = t.rotation * (3.14159265358979323846 / 180);
            cosine = std::cos(radians);
            sine = std::sin(radians);
        }
        identity = !t.tx && !t.ty && !sine && cosine * sx == 1 && cosine * sy == 1;
        // The handles surround the nontransparent union, but the complete selection
        // (including empty margins and holes) must follow the same affine matrix.
        const double pivotX = bounds.x + bounds.w * .5, pivotY = bounds.y + bounds.h * .5;
        const double dx = (rect.x + rect.w * .5 - pivotX) * sx;
        const double dy = (rect.y + rect.h * .5 - pivotY) * sy;
        cx = pivotX + t.tx + dx * cosine - dy * sine;
        cy = pivotY + t.ty + dx * sine + dy * cosine;
        const auto corner = [&](double x, double y) {
            return Corner{cx + x * cosine - y * sine, cy + x * sine + y * cosine};
        };
        const double w = rect.w * std::abs(sx) * .5, h = rect.h * std::abs(sy) * .5;
        halfWidth = w;
        halfHeight = h;
        reach = (std::abs(cosine) + std::abs(sine)) * .5;
        Corner points[12] = {corner(-w, -h), corner(w, -h), corner(w, h), corner(-w, h)};
        if ((!cosine || !sine) && std::abs(sx) == 1 && std::abs(sy) == 1 &&
            points[0].x == std::floor(points[0].x) && points[0].y == std::floor(points[0].y)) nearest = true;
        target = polygonBounds(points, clipToBox(points, width, height), width, height);
        translate = sx == 1 && sy == 1 && !t.rotation && target.w == rect.w && target.h == rect.h &&
                    target.x == rect.x + t.tx && target.y == rect.y + t.ty;
    }

    double coverage(double x, double y) const
    {
        const double dx = halfWidth - std::abs(x), dy = halfHeight - std::abs(y);
        if (dx >= reach && dy >= reach) return 1;
        if (dx <= -reach || dy <= -reach) return 0;
        if (!cosine || !sine) {
            return std::min({1., dx + .5, 2 * halfWidth}) * std::min({1., dy + .5, 2 * halfHeight});
        }
        // Rotate the unit output pixel back into the scaled rectangle's axes.
        // Only edge pixels need polygon clipping, including a rotated 1x1 selection.
        const double u = x + halfWidth, v = y + halfHeight;
        const double a = (cosine + sine) * .5, b = (cosine - sine) * .5;
        Corner points[12] = {{u - a, v - b}, {u + b, v - a}, {u + a, v + b}, {u - b, v + a}};
        const int count = clipToBox(points, 2 * halfWidth, 2 * halfHeight);
        return area(points, count);
    }

    Pixel compose(const Raster &image, Pixel before, int x, int y, uint8_t *mapped = nullptr) const
    {
        if (identity) return before;
        const auto base = copy ? before : selectionBlend(before, 0, source.coverage(x, y));
        if (!contains(target, x, y)) return base;
        if (mesh) {
            Pixel output = base;
            // Paint back to front. Transparent or partially masked triangles must not erase lower components.
            mesh->visit(x, y, [&](double u, double v) {
                uint8_t coverage = 0;
                auto *mask = mapped ? &coverage : nullptr;
                if (nearest) {
                    output = applyNearest(image, output, u, v, mask);
                } else {
                    // Puppet triangles extend beyond the texture. Fade into transparency at its edges.
                    const double fraction = silhouette ?
                        std::clamp(std::min(u, source.w - u) + .5, 0., 1.) *
                        std::clamp(std::min(v, source.h - v) + .5, 0., 1.) : 1;
                    if (!fraction) return;
                    const Pixel sample = smooth(image, source, u, v, 1, 1, fraction, mask);
                    output = over(output, sample, sample >> 24);
                }
                if (mapped) *mapped = std::max(*mapped, coverage);
            });
            return output;
        }
        double u, v;
        if (perspective) {
            const Corner center{x + .5, y + .5};
            if (!perspective->map(center, u, v)) return base;
            if (!nearest) {
                // Match the Android perspective worker's bilinear sampling. Keep the footprint bounded
                // even near the vanishing line, where a local minification factor can approach zero.
                const double fraction = perspective->coverage(center);
                if (!fraction) return base;
                const Pixel sample = smooth(image, source, u, v, 1, 1, fraction, mapped);
                return over(base, sample, sample >> 24);
            }
        } else {
            const double dx = x + .5 - cx, dy = y + .5 - cy;
            const double localX = dx * cosine + dy * sine, localY = dy * cosine - dx * sine;
            u = localX / sx + source.w * .5;
            v = localY / sy + source.h * .5;
            if (!nearest) {
                const double fraction = coverage(localX, localY);
                if (!fraction) return base;
                const Pixel sample = smooth(image, source, u, v, std::abs(sx), std::abs(sy), fraction, mapped);
                return over(base, sample, sample >> 24);
            }
        }
        return applyNearest(image, base, u, v, mapped);
    }

    Pixel applyNearest(const Raster &image, Pixel base, double u, double v, uint8_t *mapped) const
    {
        // Use the positive side of an exact texel boundary. At e.g. 45°
        // the sine and cosine can differ by one ulp across math libraries.
        const double col = u + 1e-9, row = v + 1e-9;
        if (col < 0 || col >= source.w || row < 0 || row >= source.h) return base;
        const int ix = source.x + int(col), iy = source.y + int(row);
        const unsigned amount = source.coverage(ix, iy);
        if (mapped) *mapped = uint8_t(amount);
        if (!amount) return base;
        const Pixel sample = image.pixel(ix, iy);
        return over(base, sample, PixelAlpha::premultiply(sample >> 24, amount));
    }

    // Transform onto transparency before compositing over the untouched destination. The identity
    // case must paste too, unlike a normal transform, whose unmodified output is already on the layer.
    Pixel pastePixel(const Raster &image, Pixel before, int x, int y, bool *hasInk = nullptr) const
    {
        if (!contains(target, x, y)) return before;
        const auto sample = identity ? image.pixel(x, y) : compose(image, 0, x, y);
        if (!(sample >> 24)) return before;
        if (hasInk) *hasInk = true;
        return over(before, sample, sample >> 24);
    }

    size_t apply(Layer &layer, uint8_t *mapped) const;
};

bool DesktopRaster::transformSources(TransformSources &sources, const int *indices, int count,
                                     SelectionTransform mode) const
{
    if (!indices || count < 1 || count > MaxLayers || painting()) return false;
    if (mode == SelectionTransform::Clipboard) {
        const auto &source = m_clipboard.source;
        if (count != 1 || indices[0] != m_current.active || !editable() || m_selectionPreview ||
            source.layers.empty() || source.revision != m_current.revision) return false;
        const auto &layer = m_current.layers[m_current.active];
        if (layer.maskSelected || layer.alphaLocked || layer.id != source.layers.front().id) return false;
        sources.fill(nullptr);
        sources[m_current.active] = source.layers.front().image.get();
        return true;
    }
    if (mode != SelectionTransform::None) {
        if (mode != SelectionTransform::Cut && mode != SelectionTransform::Copy) return false;
        if (dirtyRectEmpty(m_current.selection)) return false;
    }
    sources.fill(nullptr);
    for (int k = 0; k < count; ++k) {
        const int index = indices[k];
        if (!hasLayer(index) || sources[index]) return false;
        const auto &layer = m_current.layers[index];
        if (layer.maskSelected) {
            if (mode != SelectionTransform::None || count != 1 || index != m_current.active || !editable())
                return false;
        } else if (!layer.supportsPixelEdits() || !layer.hasExposure() || layer.textJson ||
                   layer.alphaLocked || layer.background ||
                   !m_current.unlocked(index, true)) {
            return false;
        }
        if (!layer.target()) return false;
        sources[index] = layer.target().get();
    }
    return true;
}

DirtyRect DesktopRaster::transformBounds(const int *indices, int count, SelectionTransform mode) const
{
    TransformSources sources;
    if (!transformSources(sources, indices, count, mode)) return {};
    if (mode == SelectionTransform::Clipboard) return m_clipboard.bounds;
    DirtyRect content;
    for (int k = 0; k < count; ++k) {
        const auto &image = *sources[indices[k]];
        const auto ink = mode == SelectionTransform::None ? image.alphaBounds()
                                                         : selectedInkBounds(image, m_current.selection);
        content = dirtyRectUnited(content, ink);
        if (content.w == m_current.width && content.h == m_current.height) break;
    }
    if (mode != SelectionTransform::None) return content;
    const auto rect = editBounds();
    const int left = std::max(content.x, rect.x), top = std::max(content.y, rect.y);
    const int right = std::min(content.x + content.w, rect.x + rect.w);
    const int bottom = std::min(content.y + content.h, rect.y + rect.h);
    if (left >= right || top >= bottom) return rect;
    return {left, top, right - left, bottom - top};
}

bool DesktopRaster::renderLayersTransformRow(LayerArea &area, TransformPreview &preview, const int *indices, int count,
                                              DirtyRect bounds, const LayerTransform &t, int w, int h, int y,
                                              uint8_t *out) const
{
    auto &sources = preview.sources;
    const bool paste = t.selectionMode == SelectionTransform::Clipboard;
    if (!y) {
        if (preview.frame && !preview.frame->validPreview(m_current)) return false;
        const auto rect = paste ? m_clipboard.bounds : editBounds();
        if (paste && (bounds.w != rect.w || bounds.h != rect.h)) return false;
        // The caller obtained these bounds at tool entry. Don't scan all the pixels on every drag.
        if (!t.valid() || dirtyRectEmpty(bounds) || bounds.x < rect.x || bounds.y < rect.y ||
            bounds.x > rect.x + rect.w - bounds.w || bounds.y > rect.y + rect.h - bounds.h ||
            !transformSources(sources, indices, count, t.selectionMode)) return false;
        for (int i = 0; i < int(m_current.layers.size()); ++i) {
            const auto &layer = m_current.layers[i];
            if (layer.kind != LayerKind::Clone) continue;
            const int source = m_current.indexOf(layer.sourceId);
            if (source >= 0 && !m_current.layers[source].maskSelected) sources[i] = sources[source];
        }
        const auto &region = paste ? m_clipboard.source.selection : m_current.selection;
        const auto *puppet = preparePuppet(indices, count, bounds, t);
        if (!t.puppet.empty() && !puppet) return false;
        if (puppet) preview.puppetResult = puppet->geometry();
        preview.plan = std::make_shared<Transform>(dirtyRectEmpty(region) ? SelectionRegion(bounds) : region,
                                                   bounds, m_current.width, m_current.height, t, puppet);
    }
    if (!preview.plan) return false;
    const auto &plan = *preview.plan;
    const Raster *image = nullptr;
    const auto select = [&](int index) {
        image = sources[index];
        return image != nullptr;
    };
    const auto adjust = [&](Pixel before, int col, int row) {
        return paste ? plan.pastePixel(*image, before, col, row) : plan.compose(*image, before, col, row);
    };
    return renderLayerPreviewRow<MaxCanvasPreviewSide>(area, m_current, w, h, y, out, false, select, adjust,
                                                       preview.frame ? &*preview.frame : nullptr);
}

bool DesktopRaster::renderTransformPreviewRow(LayerArea &area, int w, int h, int y, const LayerTransform &t, uint8_t *out) const
{
    if (t.selectionMode != SelectionTransform::None || !editable() || alphaLocked() || !t.valid()) return false;
    const auto &region = m_current.selection;
    const auto bounds = editBounds();
    const Transform plan(dirtyRectEmpty(region) ? SelectionRegion(bounds) : region, bounds,
                         m_current.width, m_current.height, t);
    const auto &image = *m_current.layers[m_current.active].target();
    return renderPreviewRow(area, w, h, y, out, [&](Pixel before, int col, int row) {
        return plan.compose(image, before, col, row);
    });
}

bool DesktopRaster::applyTransform(const LayerTransform &t)
{
    if (t.selectionMode != SelectionTransform::None || !editable() || alphaLocked() || !t.valid()) return false;
    return commitTransform(&m_current.active, 1, editBounds(), t);
}

bool DesktopRaster::applyLayersTransform(const int *indices, int count, DirtyRect bounds, const LayerTransform &t,
                                         bool stashSelection)
{
    if (!t.valid() || dirtyRectEmpty(bounds)) return false;
    if (stashSelection && t.selectionMode != SelectionTransform::None) return false;
    // Recompute once at commit, rejecting a stale or forged crop before any layer is changed.
    const auto current = transformBounds(indices, count, t.selectionMode);
    if (bounds.x != current.x || bounds.y != current.y || bounds.w != current.w || bounds.h != current.h) return false;
    return commitTransform(indices, count, bounds, t, stashSelection);
}

bool DesktopRaster::commitTransform(const int *indices, int count, DirtyRect bounds, const LayerTransform &t,
                                    bool stashSelection)
{
    const bool paste = t.selectionMode == SelectionTransform::Clipboard;
    const auto &region = paste ? m_clipboard.source.selection : m_current.selection;
    const bool selected = !dirtyRectEmpty(region);
    const auto *puppet = preparePuppet(indices, count, bounds, t);
    if (!t.puppet.empty() && !puppet) return false;
    const Transform plan(selected ? region : SelectionRegion(bounds), bounds, m_current.width, m_current.height,
                         t, puppet);
    if (paste) {
        const auto &image = *m_clipboard.source.layers.front().image;
        const auto &target = *m_current.layers[m_current.active].image;
        const auto &to = plan.target;
        if (dirtyRectEmpty(to)) return false;
        auto output = std::make_shared<Raster>(target);
        bool hasInk = false;
        for (int y = to.y; y < to.y + to.h; ++y) {
            for (int x = to.x; x < to.x + to.w; ++x) {
                const auto before = target.pixel(x, y);
                const auto after = plan.pastePixel(image, before, x, y, &hasInk);
                if (after != before) output->setPixel(x, y, after);
            }
        }
        // A transformed bounding box can intersect the canvas while all its ink falls outside.
        if (!hasInk) return false;
        const SelectionRegion empty{};
        commitLayer(std::move(output), &empty);
        cancelClipboardTransform(); // Also release a paste whose pixels were identical.
        return true;
    }
    const bool clearSelection = t.selectionMode != SelectionTransform::None;
    if (plan.identity) {
        if (clearSelection && !t.mesh && !puppet) commitSelection({});
        if (stashSelection && selected) stashTransformSelection(false);
        return true;
    }
    SelectionRegion to = plan.target;
    if (dirtyRectEmpty(to)) return false;
    if (selected && !plan.silhouette &&
        dirtyRectEmpty(Transform(bounds, bounds, m_current.width, m_current.height, t, puppet).target)) return false;
    // Never collapse a rotated selection to its bounding box. A pure integral translation
    // can share the source mask and its original ellipse or lasso outline with history.
    std::vector<uint8_t> mapped;
    if (selected && !plan.translate) mapped.resize(to.w * to.h);
    auto next = m_current;
    size_t cost = 0;
    for (int k = 0; k < count; ++k) {
        // Coverage is independent of layer alpha. Compute it only once, even if the first layer is empty.
        cost += plan.apply(next.layers[indices[k]], !k && !mapped.empty() ? mapped.data() : nullptr);
    }
    // A narrow sliver of the bounding box may hit the canvas but contain no selected samples.
    if (clearSelection) {
        if (!mapped.empty() && std::none_of(mapped.begin(), mapped.end(), [](uint8_t a) { return a; })) return false;
        to = {};
    } else if (plan.translate) {
        to.shape = region.shape;
    } else if (!mapped.empty() && !to.assignMask(to.x, to.y, to.w, to.h, mapped.data())) {
        return false;
    }
    bool recorded = cost != 0;
    if (cost) {
        if (selected) next.selection = std::move(to);
        commit(std::move(next), cost, selected);
    } else if (selected) {
        recorded = commitSelection(std::move(to));
    }
    if (stashSelection && selected) stashTransformSelection(recorded);
    return true;
}

size_t DesktopRaster::Transform::apply(Layer &layer, uint8_t *mapped) const
{
    const auto &from = source;
    const auto &to = target;
    const auto &image = *layer.target();
    std::shared_ptr<Raster> output;
    const auto write = [&](int x, int y, Pixel color) {
        if (!output) output = std::make_shared<Raster>(image);
        output->setPixel(x, y, color);
    };
    // The destination loop covers the overlap. Clear only the remaining
    // source strips so widely separated small rectangles stay inexpensive.
    for (int y = from.y; !copy && y < from.y + from.h; ++y) {
        const auto clear = [&](int start, int end) {
            for (int x = start; x < end; ++x) {
                const auto original = image.pixel(x, y);
                if (!original) continue;
                const auto remainder = selectionBlend(original, 0, from.coverage(x, y));
                if (remainder != original) write(x, y, remainder);
            }
        };
        if (y < to.y || y >= to.y + to.h) {
            clear(from.x, from.x + from.w);
        } else {
            clear(from.x, std::min(from.x + from.w, to.x));
            clear(std::max(from.x, to.x + to.w), from.x + from.w);
        }
    }
    for (int y = to.y; y < to.y + to.h; ++y) {
        for (int x = to.x; x < to.x + to.w; ++x) {
            const auto before = image.pixel(x, y);
            auto *mask = mapped ? &mapped[(y - to.y) * to.w + x - to.x] : nullptr;
            const auto after = compose(image, before, x, y, mask);
            if (before != after) write(x, y, after);
        }
    }
    if (!output) return 0;
    return layer.applyPixelEdit(std::move(output));
}
} // namespace reverie::desktop
