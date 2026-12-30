// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>
#include <cmath>

namespace reverie::desktop {

// A complete vector draft, including all guide branches, is one history entry.
// Fetch strips synchronously so a large rotated shape does not need a full-page transfer buffer.
bool DesktopRaster::stampShape(int x, int y, int width, int height, const ReadPixels &read)
{
    std::shared_ptr<const Raster> blank;
    if (!prepareStrokeTarget(blank) || !read || !validDimensions(width, height, 1) || x < 0 || y < 0 ||
        x > m_current.width - width || y > m_current.height - height) return false;
    const int rows = std::min(height, (1 << 20) / width);
    std::vector<Pixel> buffer(rows * width);
    const int active = m_current.active, time = m_current.playhead();
    const auto revision = m_current.revision, maskRevision = m_selectionRevision;
    const bool mask = m_current.layers[active].maskSelected;
    auto out = std::make_shared<Raster>(blank ? *blank : *m_current.layers[active].target());
    const auto &selection = m_current.selection;
    for (int first = 0; first < height; first += rows) {
        const int count = std::min(rows, height - first);
        if (!read(first * width, count * width, buffer.data())) return false;
        // The synchronous host callback can re-enter the engine. Never attach
        // this plane to a newly selected layer, mask or exposure.
        if (painting() || m_current.revision != revision || m_selectionRevision != maskRevision ||
            m_current.active != active || m_current.playhead() != time ||
            m_current.layers[active].maskSelected != mask) return false;
        for (int row = 0; row < count; ++row) {
            const int py = y + first + row;
            const auto *src = buffer.data() + row * width;
            for (int col = 0; col < width; ++col) {
                if (!(src[col] >> 24)) continue;
                const int px = x + col;
                const auto amount = selection.coverage(px, py);
                if (!amount) continue;
                const auto dst = out->pixel(px, py);
                const auto alpha = PixelAlpha::premultiply(src[col] >> 24, amount);
                const auto result = paintOver(dst, src[col], alpha);
                if (result != dst) out->setPixel(px, py, result);
            }
        }
    }
    return commitStrokeImage(std::move(out), blank.get(), {x, y, width, height});
}

bool DesktopRaster::beginShapeStroke(float x, float y, Pixel color, float size, int brush,
                                     bool fill, bool center, bool square, float cornerRadius,
                                     const float *vertices, int vertexCount, const float *copies, int count)
{
    const bool box = brush == Rectangle || brush == Ellipse;
    std::shared_ptr<const Raster> blank;
    if (!prepareStrokeTarget(blank) || !(x >= 0 && x < m_current.width && y >= 0 && y < m_current.height) ||
        !(size >= 1 && size <= 100) || !(cornerRadius >= 0 && cornerRadius <= 120) ||
        (!box && brush != Line && brush != Polygon) || (square && !box) ||
        (brush == Line && fill) || (brush != Rectangle && cornerRadius != 0)) return false;
    if (brush == Polygon) {
        if (!vertices || vertexCount < 3 || vertexCount > MaxShapeVertices) return false;
        for (int i = 0; i < vertexCount * 2; ++i) {
            if (!(std::abs(vertices[i]) <= 1)) return false;
        }
    } else if (vertexCount != 0) return false;

    const int used = prepareCopies(copies, count);
    if (used < 0) return false;
    setStrokeBlank(std::move(blank));
    m_brush = brush;
    m_color = color;
    m_radius = fill ? 0 : size * .5f;
    m_last = {x, y, 1};
    m_copyCount = used;
    m_shape = {fill, center, square, cornerRadius, vertexCount};
    for (int i = 0; i < vertexCount; ++i) {
        m_shape.vertices[i] = {vertices[i * 2], vertices[i * 2 + 1], 1};
    }
    return true;
}

void DesktopRaster::moveShape(Point end)
{
    Point start = m_last;
    float dx = end.x - start.x;
    float dy = end.y - start.y;
    if (dx == 0 && dy == 0) return;
    // Match ShapeGeometry.resizeBox: two document pixels per side even for axis-aligned drags.
    // A centered box uses half-extents. Lines and centered polygon tips follow the pointer directly.
    if (m_brush != Line && !(m_brush == Polygon && m_shape.center)) {
        const float minimum = m_shape.center ? 1.f : 2.f;
        const float width = std::max(minimum, std::abs(dx));
        const float height = std::max(minimum, std::abs(dy));
        const float side = std::max(width, height);
        dx = (dx < 0 ? -1.f : 1.f) * (m_shape.square ? side : width);
        dy = (dy < 0 ? -1.f : 1.f) * (m_shape.square ? side : height);
        end = {start.x + dx, start.y + dy, 1};
    }
    if (m_shape.center) start = {start.x - dx, start.y - dy, 1};
    if (m_brush == Line) {
        traceAll(start, end);
    } else if (m_brush == Polygon) {
        polygon(start, end);
    } else if (m_brush == Ellipse) {
        ellipse(start, end);
        for (int i = 0; i < m_copyCount; ++i) ellipse(start, end, &m_copies[i]);
    } else if (m_shape.fill || m_shape.cornerRadius > 0) {
        rectangle(start, end, nullptr);
        for (int i = 0; i < m_copyCount; ++i) rectangle(start, end, &m_copies[i]);
    } else {
        const Point horizontal{end.x, start.y, 1};
        const Point vertical{start.x, end.y, 1};
        traceAll(start, horizontal);
        traceAll(horizontal, end);
        traceAll(end, vertical);
        traceAll(vertical, start);
    }
}

// Signed distance to a rounded rectangle in local space. The fill edge is at zero and does
// not expand with the stroke width. Symmetric branches union into the same coverage plane.
void DesktopRaster::rectangle(Point a, Point b, const StrokeCopy *copy)
{
    const float rx = std::abs(b.x - a.x) * .5f;
    const float ry = std::abs(b.y - a.y) * .5f;
    if (m_shape.fill && (rx == 0 || ry == 0)) return;
    Point center{(a.x + b.x) * .5f, (a.y + b.y) * .5f, 1};
    if (copy) center = copy->map(center);
    const float pad = m_radius + .5f;
    const float w = pad + (copy ? std::abs(copy->a) * rx + std::abs(copy->b) * ry : rx);
    const float h = pad + (copy ? std::abs(copy->c) * rx + std::abs(copy->d) * ry : ry);
    const float r = std::min({rx, ry, m_shape.cornerRadius});
    const auto rect = editBounds();
    const int left = std::max(rect.x, int(std::floor(center.x - w)));
    const int top = std::max(rect.y, int(std::floor(center.y - h)));
    const int right = std::min(rect.x + rect.w, int(std::ceil(center.x + w)));
    const int bottom = std::min(rect.y + rect.h, int(std::ceil(center.y + h)));
    if (left >= right || top >= bottom) return;
    for (int y = top; y < bottom; ++y) {
        auto *row = m_coverage.data() + y * m_current.width;
        for (int x = left; x < right; ++x) {
            if (row[x] == 255) continue;
            float dx = x + .5f - center.x, dy = y + .5f - center.y;
            if (copy) copy->local(dx, dy, dx, dy);
            const float u = std::abs(dx) - (rx - r), v = std::abs(dy) - (ry - r);
            const float d = (u > 0 && v > 0 ? std::sqrt(u * u + v * v) : std::max(u, v)) - r;
            cover(x, y, m_shape.fill ? d : std::abs(d), 1);
        }
    }
    maskBounds({left, top, right - left, bottom - top});
}

void DesktopRaster::polygon(Point a, Point b)
{
    // ShapeGeometry supplies an upward-facing unit path. From center, its first tip follows the drag.
    const float cx = (a.x + b.x) * .5f, cy = (a.y + b.y) * .5f;
    const float dx = b.x - cx, dy = b.y - cy;
    const float radius = std::hypot(dx, dy);
    if (radius <= 1) return;
    const float u = m_shape.center ? -dy : radius;
    const float v = m_shape.center ? dx : 0;
    Point points[MaxShapeVertices];
    const int n = m_shape.count;
    for (int i = 0; i < n; ++i) {
        const auto &p = m_shape.vertices[i];
        points[i] = {cx + u * p.x - v * p.y, cy + u * p.y + v * p.x, 1};
    }
    if (!m_shape.fill) {
        for (int i = 0; i < n; ++i) traceAll(points[i], points[(i + 1) % n]);
        return;
    }
    fillPolygon(points, n);
    for (int i = 0; i < m_copyCount; ++i) {
        Point branch[MaxShapeVertices];
        for (int j = 0; j < n; ++j) branch[j] = m_copies[i].map(points[j]);
        fillPolygon(branch, n);
    }
}

void DesktopRaster::fillPolygon(const Point *vertices, int count)
{
    const auto rect = editBounds();
    int left = m_current.width, right = 0, top = m_current.height, bottom = 0;
    for (int i = 0; i < count; ++i) {
        left = std::min(left, int(std::floor(vertices[i].x)));
        right = std::max(right, int(std::ceil(vertices[i].x)));
        top = std::min(top, int(std::floor(vertices[i].y)));
        bottom = std::max(bottom, int(std::ceil(vertices[i].y)));
    }
    left = std::max(left, rect.x);
    right = std::min(right, rect.x + rect.w);
    top = std::max(top, rect.y);
    bottom = std::min(bottom, rect.y + rect.h);
    if (left >= right || top >= bottom) return;
    // Integrate fractional horizontal spans on four scanlines per row. Keep the temporary buffer
    // bounded by one canvas row even when the pointer is far outside the document.
    float row[MaxSide];
    float crossings[MaxShapeVertices];
    constexpr int samples = 4;
    for (int y = top; y < bottom; ++y) {
        std::fill(row + left, row + right, 0.f);
        for (int s = 0; s < samples; ++s) {
            const float py = y + (s + .5f) / samples;
            int used = 0;
            for (int i = 0, j = count - 1; i < count; j = i++) {
                const auto &a = vertices[i], &b = vertices[j];
                if ((a.y > py) == (b.y > py)) continue;
                crossings[used++] = a.x + (py - a.y) / (b.y - a.y) * (b.x - a.x);
            }
            std::sort(crossings, crossings + used);
            for (int i = 1; i < used; i += 2) {
                const float a = std::max(float(left), crossings[i - 1]);
                const float b = std::min(float(right), crossings[i]);
                if (a >= b) continue;
                for (int x = int(a); x < b; ++x) {
                    row[x] += std::min(x + 1.f, b) - std::max(float(x), a);
                }
            }
        }
        auto *dst = m_coverage.data() + y * m_current.width;
        for (int x = left; x < right; ++x) {
            const auto alpha = uint8_t(std::min(float(samples), row[x]) * (255.f / samples) + .5f);
            dst[x] = std::max(dst[x], alpha);
        }
    }
    maskBounds({left, top, right - left, bottom - top});
}
} // namespace reverie::desktop
