// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#include "DesktopTimelineOnion.h"

#include <algorithm>
#include <cmath>

namespace reverie::desktop {

// Per-projection only. One bounded source window per visible moving branch. A parent consumes
// its children before their buffers are released. No transformed image is attached to the document.
struct MotionSurface {
    DirtyRect rect;
    std::vector<Pixel> pixels;
    std::shared_ptr<const Raster> direct; // Whole-pixel translations can read straight from tiles.
    double c = 1, s = 0, ox = 0, oy = 0;

    void inverse(const MotionPose &pose, int width, int height)
    {
        // Pixel centres in document coordinates. The Y axis points down, as in QTransform.
        const double radians = std::remainder(pose.angle, 360.) * (std::acos(-1.) / 180.);
        c = std::cos(radians) / pose.scale;
        s = std::sin(radians) / pose.scale;
        const double dx = .5 - pose.px - pose.tx, dy = .5 - pose.py - pose.ty;
        ox = pose.px - .5 + c * dx + s * dy;
        oy = pose.py - .5 - s * dx + c * dy;
        // Clip in floating point before indexing a buffer. Leave room for the bilinear neighbour.
        const auto extent = [=](double origin, double x, double y, int limit) {
            x *= width - 1;
            y *= height - 1;
            const double lo = std::floor(origin + std::min(0., x) + std::min(0., y));
            const double hi = std::floor(origin + std::max(0., x) + std::max(0., y)) + 2;
            return std::pair{int(std::clamp(lo, 0., double(limit))), int(std::clamp(hi, 0., double(limit)))};
        };
        const auto x = extent(ox, c, s, width);
        const auto y = extent(oy, -s, c, height);
        rect = {x.first, y.first, x.second - x.first, y.second - y.first};
    }

    bool translation() const { return c == 1 && s == 0 && ox == std::floor(ox) && oy == std::floor(oy); }

    Pixel at(int x, int y) const
    {
        if (unsigned(x) >= unsigned(rect.w) || unsigned(y) >= unsigned(rect.h)) return 0;
        return pixels[y * rect.w + x];
    }

    Pixel sample(double x, double y) const
    {
        if (x <= -1 || x >= rect.w || y <= -1 || y >= rect.h) return 0;
        const int ix = int(std::floor(x)), iy = int(std::floor(y));
        const unsigned fx = unsigned((x - ix) * 256 + .5), fy = unsigned((y - iy) * 256 + .5);
        if (!fx && !fy) return at(ix, iy);
        // Blend coverage and premultiplied colour. Transparent RGB is never a colour contributor.
        unsigned alpha = 0;
        uint64_t red = 0, green = 0, blue = 0;
        const auto add = [&](Pixel p, unsigned weight) {
            const unsigned a = (p >> 24) * weight;
            alpha += a;
            red += ((p >> 16) & 255) * a;
            green += ((p >> 8) & 255) * a;
            blue += (p & 255) * a;
        };
        add(at(ix, iy), (256 - fx) * (256 - fy));
        add(at(ix + 1, iy), fx * (256 - fy));
        add(at(ix, iy + 1), (256 - fx) * fy);
        add(at(ix + 1, iy + 1), fx * fy);
        const auto a = (alpha + 32768) >> 16;
        if (!a) return 0;
        const auto channel = [&](uint64_t sum) { return Pixel((sum + alpha / 2) / alpha); };
        return (a << 24) | (channel(red) << 16) | (channel(green) << 8) | channel(blue);
    }
};

bool DesktopRaster::motionSource(const Document &doc, int index, MotionSurface &surface, const OnionView *onions)
{
    const auto rect = surface.rect;
    if (dirtyRectEmpty(rect)) return true;
    auto host = doc.layers[index];
    const bool group = host.kind == LayerKind::Group;
    const auto *ghosts = onions ? onions->layers[index] : nullptr;
    if (!group && !host.stroke && !painting() && !ghosts && !host.hasVisibleMask() && surface.translation()) {
        surface.direct = host.image;
        return true;
    }

    surface.pixels.assign(rect.w * rect.h, 0);
    if (group) {
        const int first = doc.firstInBranch(index);
        if (first == index) return true;
        Document children;
        children.width = doc.width;
        children.height = doc.height;
        children.active = doc.active - first;
        children.layers.assign(doc.layers.begin() + first, doc.layers.begin() + index);
        for (auto &child : children.layers) {
            child.depth -= host.depth + 1;
            // An external clone already has a resolved plane. Keep its live source ID for strokes.
            if (child.kind == LayerKind::Clone) child.kind = LayerKind::Paint;
        }
        if (!children.resolveNodes()) return false;
        const int margin = children.filterMargin;
        const int left = std::max(0, rect.x - margin);
        const int right = std::min(doc.width, rect.x + rect.w + margin);
        const int band = std::max(children.strokeMargin ? LayerStroke::BandHeight : Raster::Side, margin);
        LayerArea area;
        for (int y = rect.y; y < rect.y + rect.h; y += band) {
            const int top = std::max(0, y - margin);
            const int end = std::min(y + band, rect.y + rect.h);
            const int bottom = std::min(doc.height, end + margin);
            projectArea(children, {left, top, right - left, bottom - top}, area, false, onions, first);
            for (int row = y; row < end; ++row) {
                std::copy_n(area.pixels.data() + (row - top) * (right - left) + rect.x - left, rect.w,
                            surface.pixels.data() + (row - rect.y) * rect.w);
            }
        }
        if (!host.hasVisibleMask()) return true;
    }
    // Isolate the local layer or apply the group mask, including live edits. Only the transformed
    // result participates in clipping, blend mode, inherited alpha and layer opacity.
    host.visible = true;
    host.opacity = 255;
    host.clipEnd = index;
    if (host.stroke) {
        drawLayerStroke(host, rect, surface.pixels.data(), rect.w, ghosts);
        return true;
    }
    for (int y = 0; y < rect.h; ++y) {
        compositeLayer(host, rect.x, rect.x + rect.w, rect.y + y, surface.pixels.data() + y * rect.w, ghosts);
    }
    return true;
}

bool DesktopRaster::prepareMotion(Document &doc, const OnionView *onions)
{
    bool changedGroups = false;
    for (int i = 0; i < int(doc.layers.size()); ++i) {
        auto &layer = doc.layers[i];
        if (!layer.motion || !layer.visible) continue;
        const auto pose = layer.motion->sample(std::max(0, doc.playhead()));
        if (!pose.tx && !pose.ty && pose.scale == 1 && !std::remainder(pose.angle, 360.)) continue;
        if (!layer.opacity) {
            // A moved pass-through group is isolated even at zero opacity. Its children must not
            // bypass it and leak into the parent backdrop.
            if (layer.passThrough) {
                layer.passThrough = false;
                changedGroups = true;
            }
            continue;
        }
        auto surface = std::make_shared<MotionSurface>();
        surface->inverse(pose, doc.width, doc.height);
        if (!motionSource(doc, i, *surface, onions)) return false;
        layer.projectedMotion = std::move(surface);
        if (layer.kind == LayerKind::Group) {
            // Android isolates a moving group even when the unposed group is pass-through.
            changedGroups = true;
            layer.passThrough = false;
            for (int j = doc.firstInBranch(i); j < i; ++j) {
                doc.layers[j].visible = false;
                doc.layers[j].projectedMotion.reset();
            }
        }
    }
    return !changedGroups || doc.resolveNodes();
}

void DesktopRaster::drawMotion(const Layer &layer, int left, int right, int y, Pixel *out)
{
    const auto &surface = *layer.projectedMotion;
    if (dirtyRectEmpty(surface.rect)) return;
    const auto blend = [&](int x, Pixel src) {
        if (!(src >> 24)) return;
        Pixel &dst = out[x - left];
        dst = layer.clipEnd >= 0 ? src : layerPixel(dst, src, layer);
    };
    if (surface.translation()) {
        const int dx = int(surface.ox), sy = y + int(surface.oy);
        const auto rect = surface.rect;
        if (sy < rect.y || sy >= rect.y + rect.h) return;
        const int limit = std::min(right, rect.x + rect.w - dx);
        for (int x = std::max(left, rect.x - dx); x < limit;) {
            const int sx = x + dx;
            const int count = std::min(limit - x, Raster::Side - sx % Raster::Side);
            const auto *row = surface.direct ? surface.direct->span(sx, sy)
                : surface.pixels.data() + (sy - rect.y) * rect.w + sx - rect.x;
            if (row) for (int i = 0; i < count; ++i) blend(x + i, row[i]);
            x += count;
        }
        return;
    }
    const double ox = surface.ox + surface.s * y - surface.rect.x;
    const double oy = surface.oy + surface.c * y - surface.rect.y;
    for (int x = left; x < right; ++x) blend(x, surface.sample(ox + surface.c * x, oy - surface.s * x));
}

DirtyRect DesktopRaster::motionBounds(int64_t layerId)
{
    const int index = m_current.indexOf(layerId);
    if (!canChangeTime() || m_timeline || index < 0 || !m_current.layers[index].canMove()) return {};
    MotionSurface source;
    source.rect = {0, 0, m_current.width, m_current.height};
    if (!motionSource(m_current, index, source, nullptr)) return {};
    if (source.direct) return source.direct->alphaBounds();
    DirtyRect bounds;
    for (int y = 0; y < source.rect.h; ++y) {
        const auto *row = source.pixels.data() + y * source.rect.w;
        int first = 0, end = source.rect.w;
        while (first < end && !(row[first] >> 24)) ++first;
        if (first == end) continue;
        while (!(row[end - 1] >> 24)) --end;
        bounds = dirtyRectUnited(bounds, {first, y, end - first, 1});
    }
    return bounds;
}
} // namespace reverie::desktop
