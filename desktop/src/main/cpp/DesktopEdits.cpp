// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopSelectionBlend.h"
#include "DesktopRaster.h"
#include "DesktopPattern.h"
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

bool isSolid(const Raster &image, Pixel color)
{
    Pixel row[MaxSide];
    for (int y = 0; y < image.height(); ++y) {
        image.readRow(y, row);
        if (std::any_of(row, row + image.width(), [color](Pixel p) { return p != color; })) return false;
    }
    return true;
}

size_t documentBytes(const Document &doc)
{
    return size_t(doc.storedPlaneCount()) * doc.width * doc.height * sizeof(Pixel);
}

void detachMask(Layer &layer)
{
    layer.mask.reset();
    layer.maskId = 0;
    layer.maskUuid.clear();
    layer.maskSelected = false;
    layer.maskEnabled = true;
    layer.maskLocked = false;
    layer.maskOpacity = 255;
    layer.maskDefaultBlack = false;
    layer.maskName.clear();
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

bool DesktopRaster::changeMask(int index, NodeAction action, int value, std::u16string name)
{
    const auto &layer = m_current.layers[index];
    if (!layer.supportsMask() || (!layer.mask && action != NodeAction::AddMask)) return false;
    if (action == NodeAction::SelectMask || (action == NodeAction::AddMask && layer.mask)) {
        // Switching edit targets is as transient as selecting another layer.
        if (!selectLayer(index)) return false;
        m_current.layers[index].maskSelected = true;
        return true;
    }
    // A mask owns its lock and label independently of the paint layer. Parent locks still
    // protect its pixels. A locked mask can be hidden and shown without editing its device.
    if (action != NodeAction::LockMask && action != NodeAction::RenameMask &&
        (!m_current.unlocked(index) || (layer.maskLocked && action != NodeAction::EnableMask))) return false;
    auto next = m_current;
    auto &target = next.layers[index];
    const auto bytes = size_t(next.width) * next.height * sizeof(Pixel);
    size_t cost = 0;
    switch (action) {
    case NodeAction::AddMask:
        if (!next.fitsCanvas(next.width, next.height, 1)) return false;
        next.active = index;
        target.maskSelected = true;
        target.maskId = m_nextId;
        target.maskOpacity = 255;
        target.maskDefaultBlack = false;
        target.mask = std::make_shared<Raster>(next.width, next.height, 0xffffffffu);
        break;
    case NodeAction::LockMask:
        if (value != 0 && value != 1) return false;
        if (layer.maskLocked == bool(value)) return true;
        target.maskLocked = bool(value);
        break;
    case NodeAction::RenameMask:
        if (name.empty()) return false;
        if (layer.maskName == name) return true;
        target.maskName = std::move(name);
        break;
    case NodeAction::SetMaskOpacity:
        if (value < 0 || value > 255) return false;
        if (layer.maskOpacity == value) return true;
        target.maskOpacity = value;
        break;
    case NodeAction::EnableMask:
        if (value != 0 && value != 1) return false;
        if (layer.maskEnabled == bool(value)) return true;
        target.maskEnabled = bool(value);
        break;
    case NodeAction::InvertMask:
        target.maskDefaultBlack = !layer.maskDefaultBlack;
        target.mask = makeRaster(next.width, next.height, [&](int x, int y) {
            return 0xff000000u | ((255 - Layer::coverage(layer.mask->pixel(x, y))) * 0x010101u);
        });
        cost = bytes;
        break;
    case NodeAction::ClearMask:
        if (!layer.maskDefaultBlack && isSolid(*layer.mask, 0xffffffffu)) return true;
        target.maskDefaultBlack = false;
        target.mask = std::make_shared<Raster>(next.width, next.height, 0xffffffffu);
        cost = bytes;
        break;
    case NodeAction::ApplyMask:
        // Removing a shared mask after baking just the exposed key would reveal all other keys.
        if (!layer.supportsPixelEdits() || layer.track || layer.textJson ||
            layer.alphaLocked || !layer.maskEnabled) return false;
        // Apply to the host even when the currently selected device is its mask.
        // A white mask can be removed without materializing a compact solid fill.
        target.maskSelected = false;
        if (layer.stroke) {
            // Applying the mask to raw ink and then recomputing the stroke would grow a new contour.
            auto image = std::make_shared<Raster>(next.width, next.height);
            Pixel row[MaxSide];
            styledRows(layer, [&](int y, const Pixel *src) {
                for (int x = 0; x < next.width; ++x) row[x] = Layer::masked(src[x], layer.mask->pixel(x, y));
                image->putRow(y, row);
            });
            target.stroke.reset();
            target.image = std::move(image);
            cost = bytes;
        } else {
            cost = target.applyPixelEdit(makeRaster(next.width, next.height, [&](int x, int y) {
                return Layer::masked(layer.image->pixel(x, y), layer.mask->pixel(x, y));
            }));
        }
        [[fallthrough]];
    case NodeAction::RemoveMask:
        detachMask(target);
        cost += bytes;
        break;
    default:
        return false;
    }
    commit(std::move(next), cost);
    if (action == NodeAction::AddMask) ++m_nextId;
    return true;
}

bool DesktopRaster::mergeDown(int index)
{
    if (painting() || index <= 0 || !hasLayer(index)) return false;
    const auto &upper = m_current.layers[index];
    const auto &lower = m_current.layers[index - 1];
    // Non-normal blending and clipping depend on the surrounding stack.
    const auto mergeable = [](const Layer &layer) {
        return layer.kind == LayerKind::Paint && !layer.textJson && !layer.background && !layer.track &&
            !layer.motion &&
            layer.visible && !layer.locked && !layer.alphaLocked && !layer.maskLocked && !layer.maskSelected &&
            layer.blendMode == BlendMode::Normal && layer.alpha == LayerAlpha::Normal && layer.clipEnd < 0;
    };
    if (!mergeable(upper) || !mergeable(lower) || upper.depth != lower.depth ||
        !m_current.unlocked(index, true)) return false;
    for (const auto &layer : m_current.layers) {
        if (layer.sourceId == upper.id || layer.sourceId == lower.id) return false;
    }
    // Project each host with its own enabled mask and opacity. Removing both
    // masks afterwards keeps the lower one from hiding the incoming paint.
    auto next = m_current;
    auto &merged = next.layers[index - 1];
    auto image = std::make_shared<Raster>(next.width, next.height);
    if (upper.stroke || lower.stroke) {
        Document pair;
        pair.width = next.width;
        pair.height = next.height;
        pair.layers = {lower, upper};
        for (auto &host : pair.layers) host.depth = 0;
        if (!pair.resolveNodes() || !renderDocumentRows(pair, [&](int y, const Pixel *row) {
            image->putRow(y, row);
            return true;
        })) return false;
        merged.stroke.reset();
    } else {
        Pixel row[MaxSide];
        for (int y = 0; y < next.height; ++y) {
            std::fill_n(row, next.width, 0u);
            compositeLayer(lower, 0, next.width, y, row);
            compositeLayer(upper, 0, next.width, y, row);
            image->putRow(y, row);
        }
    }
    merged.image = std::move(image);
    detachMask(merged);
    merged.opacity = 255;
    next.layers.erase(next.layers.begin() + index);
    next.active = index - 1;
    const size_t planes = 2 + bool(lower.mask) + bool(upper.mask);
    commit(std::move(next), size_t(m_current.width) * m_current.height * sizeof(Pixel) * planes);
    return true;
}

bool DesktopRaster::flipCanvas(bool horizontal)
{
    const int width = m_current.width, height = m_current.height;
    if (painting() || m_current.hasText || !m_current.fitsCanvas(width, height)) return false;

    auto next = m_current;
    if (!next.mapMotion(m_nextRevision, horizontal ? -1 : 1, horizontal ? 1 : -1,
                        horizontal ? width : 0, horizontal ? 0 : height)) return false;
    size_t bytes = 0;
    Pixel row[MaxSide];
    auto flip = [&](const Raster &plane) {
        auto out = std::make_shared<Raster>(width, height);
        for (int y = 0; y < height; ++y) {
            plane.readRow(y, row);
            if (horizontal) std::reverse(row, row + width);
            out->putRow(horizontal ? y : height - 1 - y, row);
        }
        bytes += size_t(width) * height * sizeof(Pixel);
        return out;
    };
    // Mirror all stored planes, including hidden/locked ones. commit rebinds clones to their sources.
    for (auto &layer : next.layers) {
        if (layer.kind == LayerKind::Pattern) {
            transformPattern(layer, false, [&](int x, int y) {
                return horizontal ? std::pair{width - 1 - x, y} : std::pair{x, height - 1 - y};
            });
            bytes += size_t(width) * height * sizeof(Pixel);
        }
        layer.mapImages(flip);
        if (layer.mask) layer.mask = flip(*layer.mask);
    }
    commit(std::move(next), bytes);
    return true;
}

// Layer details operate on the specified paint plane, independently of the canvas selection.
bool DesktopRaster::clearLayerAt(int index)
{
    if (!canEditWholeLayer(index)) return false;
    // A transparent pixel can still hold RGB data. Clear it too, but keep redo on a blank plane.
    if (isSolid(*m_current.layers[index].image, 0)) return true;
    commitLayerAt(index, std::make_shared<Raster>(m_current.width, m_current.height));
    return true;
}

bool DesktopRaster::flipLayerAt(int index, bool horizontal)
{
    if (!editable(index)) return false;
    const auto &layer = m_current.layers[index];
    if (layer.maskSelected) {
        // A white default includes the canvas in Krita's exact bounds. With a black default,
        // only the mask's non-zero coverage defines the axis, independently of the host paint.
        const auto bounds = layer.maskDefaultBlack ? layer.mask->maskCoverageBounds()
                                                   : DirtyRect{0, 0, m_current.width, m_current.height};
        return flipLayerRect(index, bounds, horizontal);
    }
    if (layer.alphaLocked) return false;
    return flipLayerRect(index, layer.image->alphaBounds(), horizontal);
}

bool DesktopRaster::flipLayer(bool horizontal)
{
    if (!editable() || alphaLocked()) return false;
    if (m_current.selection.shape) {
        return applyTransform({0, 0, horizontal ? -1.f : 1.f, horizontal ? 1.f : -1.f, 0, true});
    }
    return flipLayerRect(m_current.active, editBounds(), horizontal);
}

bool DesktopRaster::flipLayerRect(int index, DirtyRect rect, bool horizontal)
{
    if (dirtyRectEmpty(rect)) return true;
    const auto &image = *m_current.layers[index].target();
    auto out = std::make_shared<Raster>(image);
    // Visit each pair once. Equal pixels keep their shared tiles and do not consume undo history.
    const int endX = rect.x + (horizontal ? rect.w / 2 : rect.w);
    const int endY = rect.y + (horizontal ? rect.h : rect.h / 2);
    for (int y = rect.y; y < endY; ++y) {
        const int otherY = horizontal ? y : 2 * rect.y + rect.h - 1 - y;
        for (int x = rect.x; x < endX; ++x) {
            const int otherX = horizontal ? 2 * rect.x + rect.w - 1 - x : x;
            const Pixel a = image.pixel(x, y);
            const Pixel b = image.pixel(otherX, otherY);
            if (a == b) continue;
            out->setPixel(x, y, b);
            out->setPixel(otherX, otherY, a);
        }
    }
    commitLayerAt(index, std::move(out));
    return true;
}

bool DesktopRaster::filterLayer(int filter)
{
    enum Filter { Invert, Grayscale, Blur };
    if (!editable() || filter < Invert || filter > Blur) return false;
    const auto &image = *m_current.layers[m_current.active].target();
    auto out = std::make_shared<Raster>(image);
    const auto rect = editBounds();
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        for (int x = rect.x; x < rect.x + rect.w; ++x) {
            const auto amount = m_current.selection.coverage(x, y);
            if (!amount) continue;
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
            result = filterSelectionBlend(original, result, amount);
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
    if (painting() || m_current.hasText || m_current.layers.empty()) return false;
    auto next = m_current;
    std::swap(next.width, next.height);
    if (!next.mapMotion(m_nextRevision, clockwise ? -1 : 1, clockwise ? 1 : -1,
                        clockwise ? next.width : 0, clockwise ? 0 : next.height, true)) return false;
    if (!next.mapSelections([&](const SelectionRegion &mask, int x, int y) {
        return clockwise ? mask.coverage(y, m_current.height - 1 - x)
                         : mask.coverage(m_current.width - 1 - y, x);
    })) return false;
    for (auto &layer : next.layers) {
        if (layer.kind == LayerKind::Pattern) {
            transformPattern(layer, true, [&](int x, int y) {
                return clockwise ? std::pair{y, m_current.height - 1 - x}
                                 : std::pair{m_current.width - 1 - y, x};
            });
        }
        const auto rotate = [&](const Raster &plane) {
            return makeRaster(next.width, next.height, [&](int x, int y) {
                return clockwise ? plane.pixel(y, m_current.height - 1 - x)
                                 : plane.pixel(m_current.width - 1 - y, x);
            });
        };
        layer.mapImages(rotate);
        if (layer.mask) layer.mask = rotate(*layer.mask);
    }
    commit(std::move(next), documentBytes(m_current), true);
    return true;
}

bool DesktopRaster::cropCanvas(int x, int y, int width, int height)
{
    if (painting() || x < 0 || y < 0 || width < 1 || height < 1 ||
        x > m_current.width - width || y > m_current.height - height) return false;
    if (width == m_current.width && height == m_current.height) return true;
    if (m_current.hasText) return false;
    auto next = m_current;
    next.width = width;
    next.height = height;
    if (!next.mapMotion(m_nextRevision, 1, 1, -x, -y)) return false;
    if (!next.mapSelections([&](const SelectionRegion &mask, int col, int row) {
        return mask.coverage(x + col, y + row);
    })) return false;
    for (auto &layer : next.layers) {
        if (layer.kind == LayerKind::Pattern) translatePattern(layer, -x, -y);
        const auto crop = [&](const Raster &plane) {
            return makeRaster(width, height, [&](int col, int row) { return plane.pixel(x + col, y + row); });
        };
        layer.mapImages(crop);
        if (layer.mask) layer.mask = crop(*layer.mask);
    }
    commit(std::move(next), documentBytes(m_current), true);
    return true;
}
} // namespace reverie::desktop
