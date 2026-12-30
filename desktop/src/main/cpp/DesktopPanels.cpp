// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopPanels.h"
#include <algorithm>
#include <iterator>

namespace reverie::desktop {
namespace {

bool validMetadata(const PanelJson &value)
{
    return value && !value->empty() && value->size() <= MaxPanelLength;
}

bool validLabel(const std::u16string &value)
{
    return !value.empty() && value.size() <= MaxNameLength;
}

bool editableDecoration(const Document &doc, int group, int index)
{
    if (index < 0 || doc.parentOf(index) != group || !doc.unlocked(index)) return false;
    const auto &node = doc.layers[index];
    return node.kind == LayerKind::Paint && !node.alphaLocked && !node.background && !node.reference &&
           !node.textJson && !node.stroke && !node.track && !node.motion && !node.mask;
}

bool repaint(Document &doc, const PanelChange &change, size_t &cost)
{
    if (change.groups.size() != 1) return false;
    const int group = doc.indexOf(change.groupId);
    const int fill = doc.indexOf(change.fillId);
    const int border = doc.indexOf(change.borderId);
    if (group < 0 || fill == border || !editableDecoration(doc, group, fill) ||
        !editableDecoration(doc, group, border)) return false;
    auto &owner = doc.layers[group];
    if (owner.kind != LayerKind::Group || !owner.panelJson || !owner.mask || owner.maskLocked ||
        owner.motion || !doc.unlocked(group)) return false;
    const auto &spec = change.groups.front();
    if (!validMetadata(spec.metadata)) return false;
    PanelPixels pixels;
    if (!paintPanel(doc.width, doc.height, spec.contours, pixels)) return false;
    // Only replace the generated pixels. Keep identifiers, masks, child drawings and the active row.
    cost = owner.mask->changeCost(*pixels.mask) + doc.layers[fill].image->changeCost(*pixels.fill) +
           doc.layers[border].image->changeCost(*pixels.border);
    owner.panelJson = spec.metadata;
    owner.mask = std::move(pixels.mask);
    owner.maskEnabled = spec.crop;
    owner.maskDefaultBlack = true;
    if (!spec.crop) owner.maskSelected = false;
    doc.layers[fill].image = std::move(pixels.fill);
    doc.layers[border].image = std::move(pixels.border);
    return true;
}

bool insert(Document &doc, const PanelChange &change, int64_t &nextId)
{
    const auto &groups = change.groups;
    const bool createRoot = change.rootId == 0;
    if (groups.empty() || groups.size() > size_t(MaxLayers / 5) || change.fillId || change.borderId ||
        !validLabel(change.fillName) || !validLabel(change.contentName) || !validLabel(change.borderName) ||
        !doc.fitsCanvas(doc.width, doc.height, int(groups.size()) * 5 + int(createRoot))) return false;
    int before = int(doc.layers.size());
    int depth = 1;
    if (createRoot) {
        if (!validLabel(change.rootName) || !validMetadata(change.defaults)) return false;
    } else {
        const int root = doc.indexOf(change.rootId);
        if (root < 0 || doc.layers[root].kind != LayerKind::Group || !doc.unlocked(root, true)) return false;
        depth = doc.layers[root].depth + 1;
        if (depth + 1 > MaxDepth) return false;
        // Cross-panel drawings belong at the top of Android's root group.
        before = doc.firstInBranch(root);
    }

    std::vector<Layer> added;
    added.reserve(groups.size() * 4 + int(createRoot));
    const auto add = [&](const std::u16string &name, int level, std::shared_ptr<const Raster> plane) -> Layer & {
        auto &node = added.emplace_back();
        node.id = nextId++;
        node.name = name;
        node.depth = level;
        if (plane) node.image = std::move(plane);
        else node.kind = LayerKind::Group;
        return node;
    };
    // Keep the editor's top-first ordering in the bottom-first native tree.
    for (auto it = groups.rbegin(); it != groups.rend(); ++it) {
        if (!validLabel(it->name) || !validMetadata(it->metadata)) return false;
        PanelPixels pixels;
        if (!paintPanel(doc.width, doc.height, it->contours, pixels)) return false;
        add(change.fillName, depth + 1, std::move(pixels.fill));
        doc.active = before + int(added.size());
        add(change.contentName, depth + 1, std::make_shared<Raster>(doc.width, doc.height));
        add(change.borderName, depth + 1, std::move(pixels.border));
        auto &owner = add(it->name, depth, {});
        owner.panelJson = it->metadata;
        owner.mask = std::move(pixels.mask);
        owner.maskId = nextId++;
        owner.maskDefaultBlack = true;
        owner.maskEnabled = it->crop;
    }
    if (createRoot) add(change.rootName, 0, {}).panelJson = change.defaults;
    doc.layers.insert(doc.layers.begin() + before, std::make_move_iterator(added.begin()),
                      std::make_move_iterator(added.end()));
    return true;
}

} // namespace

bool DesktopRaster::applyPanels(int64_t revision, const PanelChange &change)
{
    if (painting() || m_current.revision != revision || m_current.layers.empty()) return false;
    auto next = m_current;
    auto nextId = m_nextId;
    size_t cost = 0;
    if (change.groupId) {
        if (!repaint(next, change, cost)) return false;
    } else if (!insert(next, change, nextId)) return false;
    if (!next.resolveNodes(true) || !next.updateTimelineRange()) return false;
    commit(std::move(next), cost);
    m_nextId = nextId;
    return true;
}

} // namespace reverie::desktop
