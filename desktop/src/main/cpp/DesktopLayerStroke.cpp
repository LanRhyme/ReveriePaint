// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>
#include <cmath>

namespace reverie::desktop {
namespace {
// Same squared Euclidean distance transform as ReverieCore::compositeStrokeLayer. A line is
// the lower envelope of parabolas centred on its samples (Felzenszwalb & Huttenlocher).
class StrokeField {
public:
    void measure(std::vector<float> &field, const Pixel *argb, int w, int h, bool inside)
    {
        const int length = std::max(w, h);
        sites.resize(length);
        edges.resize(length + 1);
        line.resize(length);
        field.resize(w * h);
        for (int x = 0; x < w; ++x) {
            for (int y = 0; y < h; ++y) {
                const unsigned alpha = argb[y * w + x] >> 24;
                const float coverage = float(inside ? 255 - alpha : alpha) / 255.f;
                const float gap = 0.5f - coverage;
                line[y] = gap <= 0 ? 0 : (coverage > 0 ? gap * gap : 1e8f);
            }
            transform(h, field.data() + x, w);
        }
        for (int y = 0; y < h; ++y) {
            auto *row = field.data() + y * w;
            std::copy_n(row, w, line.data());
            transform(w, row, 1);
        }
    }

private:
    void transform(int count, float *out, int stride)
    {
        int k = 0;
        sites[0] = 0;
        edges[0] = -1e20f;
        edges[1] = 1e20f;
        for (int i = 1; i < count; ++i) {
            const auto cross = [&](int p) {
                return ((line[i] + float(i * i)) - (line[p] + float(p * p))) / float(2 * (i - p));
            };
            while (k && cross(sites[k]) <= edges[k]) --k;
            edges[k + 1] = cross(sites[k]);
            sites[++k] = i;
            edges[k + 1] = 1e20f;
        }
        k = 0;
        for (int i = 0; i < count; ++i) {
            while (edges[k + 1] < i) ++k;
            const int distance = i - sites[k];
            out[i * stride] = float(distance * distance) + line[sites[k]];
        }
    }

    std::vector<int> sites;
    std::vector<float> edges, line;
};

// Limit intermediate storage independently of the canvas dimensions and the number of styled layers.
constexpr int ChunkWidth = 512;
constexpr int ChunkHeight = LayerStroke::BandHeight;
} // namespace

void LayerStroke::apply(Pixel *argb, int w, int h, double scale) const
{
    if (!opacity || !w || !h) return;
    // Solid opaque and empty tiles have no contour. An edge of the canvas isn't a transparent pixel.
    const unsigned first = argb[0] >> 24;
    if ((first == 0 || first == 255) &&
        std::all_of(argb + 1, argb + w * h, [first](Pixel p) { return p >> 24 == first; })) return;
    StrokeField field;
    std::vector<float> outside, inside;
    if (position != 1) field.measure(outside, argb, w, h, false);
    if (position != 0) field.measure(inside, argb, w, h, true);
    const float radius = float(size * scale) * (position == 2 ? 0.5f : 1.f);
    const float strength = float(opacity) / 100.f;
    const auto coverage = [=](float squared) {
        return strength * std::clamp(radius + 0.5f - std::sqrt(squared), 0.f, 1.f);
    };
    const auto byte = [](float value) { return Pixel(std::clamp(value + 0.5f, 0.f, 255.f)); };
    for (int i = 0; i < w * h; ++i) {
        const Pixel base = argb[i];
        const float a = float(base >> 24) / 255.f;
        const float outer = outside.empty() ? 0 : coverage(outside[i]) * (1.f - a);
        const float inner = inside.empty() ? 0 : coverage(inside[i]);
        if (!outer && !inner) continue;
        const float total = a + outer;
        if (total <= 0.001f) {
            argb[i] = 0;
            continue;
        }
        // Inside changes only the tint. Outside is behind the original ink. Android's opacity
        // control is independent of the high byte of strokeColor, which round-trips unchanged.
        const auto channel = [&](int shift) {
            const float ink = float((base >> shift) & 255);
            const float style = float((color >> shift) & 255);
            const float tinted = style * inner + ink * (1.f - inner);
            return byte((a * tinted + outer * style) / total) << shift;
        };
        argb[i] = (byte(total * 255.f) << 24) | channel(16) | channel(8) | channel(0);
    }
}

void DesktopRaster::drawLayerStroke(const Layer &layer, DirtyRect rect, Pixel *dst, int stride, const OnionLayer *onion)
{
    if (!layer.visible || !layer.opacity) return;
    // Evaluate live ink on transparent black before the effect. Reuse the group-mask path
    // to modulate the result, including edits on the mask, without applying the brush twice.
    auto ink = layer;
    ink.maskEnabled = false;
    ink.opacity = 255;
    ink.clipEnd = 0;
    Layer mask;
    if (layer.hasVisibleMask()) {
        mask.kind = LayerKind::Group;
        mask.mask = layer.mask;
        mask.maskEnabled = true;
        mask.maskSelected = layer.maskSelected;
        if (mask.maskSelected) mask.id = layer.id;
    }
    const int pad = layer.stroke->margin();
    std::vector<Pixel> pixels;
    for (int y = rect.y; y < rect.y + rect.h; y += ChunkHeight) {
        const int height = std::min(ChunkHeight, rect.y + rect.h - y);
        const int top = std::max(0, y - pad);
        const int h = std::min(m_current.height, y + height + pad) - top;
        for (int x = rect.x; x < rect.x + rect.w; x += ChunkWidth) {
            const int width = std::min(ChunkWidth, rect.x + rect.w - x);
            const int left = std::max(0, x - pad);
            const int w = std::min(m_current.width, x + width + pad) - left;
            pixels.assign(w * h, 0);
            for (int j = 0; j < h; ++j) {
                compositeLayer(ink, left, left + w, top + j, pixels.data() + j * w, onion);
            }
            layer.stroke->apply(pixels.data(), w, h);
            for (int j = 0; j < height; ++j) {
                auto *src = pixels.data() + (y + j - top) * w + x - left;
                auto *out = dst + (y + j - rect.y) * stride + x - rect.x;
                if (mask.mask) compositeLayer(mask, x, x + width, y + j, src);
                for (int i = 0; i < width; ++i) {
                    if (!(src[i] >> 24)) continue;
                    out[i] = layer.clipEnd >= 0 ? src[i] : layerPixel(out[i], src[i], layer);
                }
            }
        }
    }
}

void DesktopRaster::styledRows(const Layer &layer, const std::function<void(int, const Pixel *)> &consume)
{
    auto host = layer;
    host.id = 0; // Thumbnails and rasterization use committed pixels even during a temporary stroke.
    host.visible = true;
    host.opacity = 255;
    host.clipEnd = 0;
    host.maskEnabled = false;
    const int w = m_current.width;
    std::vector<Pixel> band;
    for (int y = 0; y < m_current.height; y += ChunkHeight) {
        const int height = std::min(ChunkHeight, m_current.height - y);
        band.assign(w * height, 0);
        drawLayerStroke(host, {0, y, w, height}, band.data(), w, nullptr);
        for (int j = 0; j < height; ++j) consume(y + j, band.data() + j * w);
    }
}

std::shared_ptr<Raster> DesktopRaster::styledImage(const Layer &layer)
{
    auto image = std::make_shared<Raster>(m_current.width, m_current.height);
    styledRows(layer, [&](int y, const Pixel *row) { image->putRow(y, row); });
    return image;
}

bool DesktopRaster::updateStrokeStyle(int64_t revision, int64_t layerId, LayerStroke style, bool preview)
{
    if (revision != m_current.revision || !style.valid() || m_timeline || m_media || !canChangeTime()) return false;
    const int index = m_current.indexOf(layerId);
    if (index < 0 || !m_current.unlocked(index)) return false;
    const auto &host = m_current.layers[index];
    if (!host.stroke || host.maskSelected) return false;
    if (!preview && style.packet() == host.stroke->packet()) return true;
    auto next = m_current;
    next.layers[index].stroke = style;
    if (preview) {
        if (!next.resolveNodes()) return false;
        refreshFilterTiles(next, {});
    } else {
        commit(std::move(next));
    }
    return true;
}
} // namespace reverie::desktop
