// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>

namespace reverie::desktop {
namespace {
void clearRect(Raster &image, DirtyRect rect)
{
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        for (int x = rect.x; x < rect.x + rect.w; ++x) {
            if (image.pixel(x, y)) image.setPixel(x, y, 0);
        }
    }
}
} // namespace

DirtyRect DesktopRaster::editBounds() const
{
    if (!dirtyRectEmpty(m_current.selection)) return m_current.selection;
    return {0, 0, m_current.width, m_current.height};
}

bool DesktopRaster::setSelection(int x, int y, int width, int height)
{
    if (painting() || x < 0 || y < 0 || width < 1 || height < 1 ||
        x > m_current.width - width || y > m_current.height - height) return false;
    m_current.selection = {x, y, width, height};
    return true;
}

bool DesktopRaster::deselect()
{
    if (painting() || m_current.layers.empty()) return false;
    m_current.selection = {};
    return true;
}

bool DesktopRaster::clearLayer()
{
    if (!editable() || alphaLocked()) return false;
    const auto &layer = m_current.layers[m_current.active];
    const auto rect = editBounds();
    if (rect.w == m_current.width && rect.h == m_current.height) {
        if (layer.maskSelected) return changeMask(m_current.active, NodeAction::ClearMask, 0);
        commitLayer(std::make_shared<Raster>(m_current.width, m_current.height));
    } else {
        auto out = std::make_shared<Raster>(*layer.target());
        if (layer.maskSelected) {
            for (int y = rect.y; y < rect.y + rect.h; ++y) {
                out->fillSpan(rect.x, rect.x + rect.w, y, 0xffffffffu);
            }
        } else {
            clearRect(*out, rect);
        }
        commitLayer(std::move(out));
    }
    return true;
}

bool DesktopRaster::moveSelection(int dx, int dy)
{
    const auto rect = m_current.selection;
    if (!editable() || alphaLocked() || dirtyRectEmpty(rect) ||
        dx < -rect.x || dx > m_current.width - rect.x - rect.w ||
        dy < -rect.y || dy > m_current.height - rect.y - rect.h) return false;
    if (!dx && !dy) return true;
    // Always sample the unmodified source, including in the overlapping region.
    const auto &source = *m_current.layers[m_current.active].target();
    auto out = std::make_shared<Raster>(source);
    clearRect(*out, rect);
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        for (int x = rect.x; x < rect.x + rect.w; ++x) {
            const auto src = source.pixel(x, y);
            if (!(src >> 24)) continue;
            const auto dst = out->pixel(x + dx, y + dy);
            out->setPixel(x + dx, y + dy, over(dst, src, src >> 24));
        }
    }
    const DirtyRect moved{rect.x + dx, rect.y + dy, rect.w, rect.h};
    commitLayer(std::move(out), &moved);
    return true;
}

bool DesktopRaster::pasteSelection(int x, int y, const Raster &source)
{
    // Validate the overlap before arithmetic on untrusted clipboard offsets.
    if (!editable() || !validDimensions(source.width(), source.height(), 1) ||
        x <= -source.width() || y <= -source.height() || x >= m_current.width || y >= m_current.height) return false;
    const int left = std::max(0, x);
    const int top = std::max(0, y);
    const int right = std::min(x + source.width(), m_current.width);
    const int bottom = std::min(y + source.height(), m_current.height);
    auto out = std::make_shared<Raster>(*m_current.layers[m_current.active].target());
    for (int row = top; row < bottom; ++row) {
        for (int col = left; col < right; ++col) {
            const auto src = source.pixel(col - x, row - y);
            if (!(src >> 24)) continue;
            const auto dst = out->pixel(col, row);
            const auto color = paintOver(dst, src, src >> 24);
            if (color != dst) out->setPixel(col, row, color);
        }
    }
    const DirtyRect pasted{left, top, right - left, bottom - top};
    commitLayer(std::move(out), &pasted);
    return true;
}
} // namespace reverie::desktop
