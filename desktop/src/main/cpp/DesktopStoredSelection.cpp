// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>

namespace reverie::desktop {
namespace {
bool sameCoverage(const SelectionRegion &a, const SelectionRegion &b)
{
    if (a.x != b.x || a.y != b.y || a.w != b.w || a.h != b.h) return false;
    return a.shape == b.shape || (a.shape && b.shape && a.shape->bits == b.shape->bits &&
                                   a.shape->alpha == b.shape->alpha);
}

size_t snapshotBytes(const Document &doc, const Document &other)
{
    if (!doc.selections) return 0;
    size_t cost = sizeof(StoredSelections);
    for (const auto &item : *doc.selections) {
        cost += sizeof(StoredSelection) + (item.name.size() + item.id.size()) * sizeof(char16_t);
        const auto &shape = item.region.shape;
        if (!shape) continue;
        const auto *peer = other.findSelection(item.id);
        if (peer && peer->region.shape == shape) continue;
        cost += shape->bytes();
    }
    return cost;
}
} // namespace

const StoredSelection *Document::findSelection(const std::u16string &id) const
{
    if (selections) {
        for (const auto &item : *selections) if (item.id == id) return &item;
    }
    return nullptr;
}

bool Document::validSelections() const
{
    if (!selections) return true;
    if (selections->size() > MaxStoredSelections || !validDimensions(width, height, int(selections->size()))) {
        return false;
    }
    for (const auto &item : *selections) {
        const auto &r = item.region;
        if (item.id.empty() || item.name.empty() || item.id.size() > MaxNameLength ||
            item.name.size() > MaxNameLength || findSelection(item.id) != &item ||
            dirtyRectEmpty(r) || r.x < 0 || r.y < 0 || r.x > width - r.w || r.y > height - r.h) return false;
    }
    return true;
}

size_t Document::selectionChangeCost(const Document &next) const
{
    // Ordinary paint edits only share a pointer. Charge changed masks for both undo and redo.
    if (selections == next.selections) return 0;
    return snapshotBytes(*this, next) + snapshotBytes(next, *this);
}

void StoredSelection::maskRow(int width, int y, uint8_t *out) const
{
    std::fill_n(out, width, 0);
    if (y < region.y || y >= region.y + region.h) return;
    for (int x = region.x; x < region.x + region.w; ++x) {
        out[x] = region.coverage(x, y);
    }
}

void StoredSelection::thumbnail(int width, int height, uint32_t *out) const
{
    // Same top-left sampling, foreground and 6 px checkerboard as Android's storedSelectionThumbnail.
    constexpr int side = SelectionThumbnailSide;
    for (int y = 0; y < side; ++y) {
        for (int x = 0; x < side; ++x) {
            const uint32_t background = ((x / 6) ^ (y / 6)) & 1 ? 0xff2a2d32u : 0xff222428u;
            const auto value = region.coverage(x * width / side, y * height / side);
            out[y * side + x] = value > 127 ? 0xffd8d2c6u : background;
        }
    }
}

bool DesktopRaster::saveSelection(std::u16string id, std::u16string name)
{
    if (painting() || dirtyRectEmpty(m_current.selection)) return false;
    auto items = m_current.selections ? *m_current.selections : StoredSelections{};
    items.push_back({std::move(id), std::move(name), m_current.selection});
    return commitSelections(std::move(items));
}

bool DesktopRaster::renameSelection(const std::u16string &id, std::u16string name)
{
    const auto *item = m_current.findSelection(id);
    if (painting() || !item) return false;
    if (name == item->name) return true;
    auto items = *m_current.selections;
    items[item - m_current.selections->data()].name = std::move(name);
    return commitSelections(std::move(items));
}

bool DesktopRaster::updateSelection(const std::u16string &id)
{
    const auto *item = m_current.findSelection(id);
    if (painting() || !item || dirtyRectEmpty(m_current.selection)) return false;
    if (sameCoverage(item->region, m_current.selection)) return true;
    auto items = *m_current.selections;
    items[item - m_current.selections->data()].region = m_current.selection;
    return commitSelections(std::move(items));
}

bool DesktopRaster::deleteSelection(const std::u16string &id)
{
    const auto *item = m_current.findSelection(id);
    if (painting() || !item) return false;
    auto items = *m_current.selections;
    items.erase(items.begin() + (item - m_current.selections->data()));
    return commitSelections(std::move(items));
}
} // namespace reverie::desktop
