// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#include "PixelAlpha.h"

#include <algorithm>

namespace reverie::desktop {
namespace {

template<class Read>
std::shared_ptr<Raster> makeRaster(int width, int height, Read read)
{
    auto out = std::make_shared<Raster>(width, height);
    Pixel row[MaxSide];
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) row[x] = read(x, y);
        out->putRow(y, row);
    }
    return out;
}

size_t documentBytes(const Document &doc)
{
    return doc.layers.size() * doc.width * doc.height * sizeof(Pixel);
}

// 3x3 Gaussian, weighted in associated color space to keep hidden RGB out of translucent edges.
Pixel blur(const Raster &image, DirtyRect bounds, int x, int y)
{
    unsigned a = 0;
    unsigned r = 0;
    unsigned g = 0;
    unsigned b = 0;
    for (int dy = -1; dy <= 1; ++dy) {
        const int row = std::clamp(y + dy, bounds.y, bounds.y + bounds.h - 1);
        for (int dx = -1; dx <= 1; ++dx) {
            const int col = std::clamp(x + dx, bounds.x, bounds.x + bounds.w - 1);
            const auto color = image.pixel(col, row);
            const unsigned weight = (color >> 24) * (dx ? 1 : 2) * (dy ? 1 : 2);
            a += weight;
            r += ((color >> 16) & 255) * weight;
            g += ((color >> 8) & 255) * weight;
            b += (color & 255) * weight;
        }
    }
    const unsigned alpha = (a + 8) / 16;
    if (!alpha) return 0;
    return (alpha << 24) | (((r + a / 2) / a) << 16) | (((g + a / 2) / a) << 8) | ((b + a / 2) / a);
}

} // namespace

bool DesktopRaster::duplicateLayer(int index, std::u16string name)
{
    if (painting() || !hasLayer(index) || name.size() > MaxNameLength ||
        !validDimensions(m_current.width, m_current.height, int(m_current.layers.size()) + 1)) return false;
    auto next = m_current;
    Layer copy = m_current.layers[index];
    copy.name = std::move(name);
    copy.id = m_nextId++;
    next.active = index + 1;
    next.layers.insert(next.layers.begin() + next.active, std::move(copy));
    commit(std::move(next));
    return true;
}

bool DesktopRaster::mergeDown(int index)
{
    if (painting() || index <= 0 || !hasLayer(index)) return false;
    const auto &upper = m_current.layers[index];
    const auto &lower = m_current.layers[index - 1];
    // A blend mode depends on all lower layers. Flattening an isolated pair
    // would change the projection where other layers show through.
    if (upper.locked || upper.alphaLocked || !upper.visible || upper.blendMode != BlendMode::Normal ||
        lower.locked || lower.alphaLocked || !lower.visible || lower.blendMode != BlendMode::Normal) return false;
    auto next = m_current;
    auto &merged = next.layers[index - 1];
    merged.image = makeRaster(next.width, next.height, [&](int x, int y) {
        const auto base = lower.image->pixel(x, y);
        const auto top = upper.image->pixel(x, y);
        const auto dst = over(0, base, PixelAlpha::premultiply(base >> 24, lower.opacity));
        return over(dst, top, PixelAlpha::premultiply(top >> 24, upper.opacity));
    });
    merged.opacity = 255;
    next.layers.erase(next.layers.begin() + index);
    next.active = index - 1;
    commit(std::move(next), size_t(m_current.width) * m_current.height * sizeof(Pixel) * 2);
    return true;
}

bool DesktopRaster::flipLayer(bool horizontal)
{
    if (!editable() || alphaLocked()) return false;
    const auto &image = *m_current.layers[m_current.active].image;
    auto out = std::make_shared<Raster>(image);
    const auto rect = editBounds();
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        for (int x = rect.x; x < rect.x + rect.w; ++x) {
            const auto color = horizontal ? image.pixel(2 * rect.x + rect.w - 1 - x, y)
                                          : image.pixel(x, 2 * rect.y + rect.h - 1 - y);
            if (color != image.pixel(x, y)) out->setPixel(x, y, color);
        }
    }
    commitLayer(std::move(out));
    return true;
}

bool DesktopRaster::filterLayer(int filter)
{
    enum Filter { Invert, Grayscale, Blur };
    if (!editable() || filter < Invert || filter > Blur) return false;
    const auto &image = *m_current.layers[m_current.active].image;
    auto out = std::make_shared<Raster>(image);
    const auto rect = editBounds();
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        for (int x = rect.x; x < rect.x + rect.w; ++x) {
            const auto original = image.pixel(x, y);
            Pixel result;
            if (filter == Blur) {
                if (alphaLocked() && !(original >> 24)) continue;
                result = blur(image, rect, x, y);
                if (alphaLocked()) {
                    if (!(result >> 24)) continue;
                    result = (original & 0xff000000u) | (result & 0xffffffu);
                }
            } else if (!(original >> 24)) {
                continue;
            } else if (filter == Invert) {
                result = original ^ 0xffffff;
            } else {
                const auto gray = PixelAlpha::maskValueFromQColor((original >> 16) & 255, (original >> 8) & 255,
                                                                 original & 255, 255);
                result = (original & 0xff000000u) | (gray * 0x010101u);
            }
            if (result != original) out->setPixel(x, y, result);
        }
    }
    commitLayer(std::move(out));
    return true;
}

// Camera rotation belongs to the host. These commands transform the entire document,
// never just unlocked layers. Neither rotation nor cropping increases the pixel count.
bool DesktopRaster::rotateCanvas(bool clockwise)
{
    if (painting() || m_current.layers.empty()) return false;
    auto next = m_current;
    std::swap(next.width, next.height);
    for (auto &layer : next.layers) {
        layer.image = makeRaster(next.width, next.height, [&](int x, int y) {
            return clockwise ? layer.image->pixel(y, m_current.height - 1 - x)
                             : layer.image->pixel(m_current.width - 1 - y, x);
        });
    }
    next.selection = {};
    commit(std::move(next), documentBytes(m_current), true);
    return true;
}

bool DesktopRaster::cropCanvas(int x, int y, int width, int height)
{
    if (painting() || x < 0 || y < 0 || width < 1 || height < 1 ||
        x > m_current.width - width || y > m_current.height - height) return false;
    if (width == m_current.width && height == m_current.height) return true;
    auto next = m_current;
    next.width = width;
    next.height = height;
    for (auto &layer : next.layers) {
        layer.image = makeRaster(width, height, [&](int col, int row) { return layer.image->pixel(x + col, y + row); });
    }
    next.selection = {};
    commit(std::move(next), documentBytes(m_current), true);
    return true;
}
} // namespace reverie::desktop
