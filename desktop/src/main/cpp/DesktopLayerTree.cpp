// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#include <algorithm>

namespace reverie::desktop {
int Document::indexOf(int64_t id) const
{
    for (int i = 0; i < int(layers.size()); ++i) if (layers[i].id == id) return i;
    return -1;
}

int Document::firstInBranch(int index) const
{
    int first = index;
    while (first > 0 && layers[first - 1].depth > layers[index].depth) --first;
    return first;
}

int Document::parentOf(int index) const
{
    if (layers[index].depth) {
        for (int i = index + 1; i < int(layers.size()); ++i) {
            if (layers[i].depth < layers[index].depth) return i;
        }
    }
    return -1;
}

bool Document::unlocked(int index, bool requireVisible) const
{
    for (; index >= 0; index = parentOf(index)) {
        const auto &layer = layers[index];
        if (layer.locked || (requireVisible && !layer.visible)) return false;
    }
    return true;
}

bool Document::resolveNodes()
{
    // Reading top to bottom, only a group can introduce a deeper child level.
    int maxDepth = 0;
    hasGroups = false;
    structured = false;
    for (int i = int(layers.size()) - 1; i >= 0; --i) {
        auto &layer = layers[i];
        if (layer.depth < 0 || layer.depth > maxDepth || layer.depth > MaxDepth ||
            (layer.kind != LayerKind::Paint && layer.alphaLocked)) return false;
        maxDepth = layer.depth + int(layer.kind == LayerKind::Group);
        structured |= layer.kind != LayerKind::Paint;
        switch (layer.kind) {
        case LayerKind::Paint:
            if (!layer.image || !layer.image->fits(width, height)) return false;
            break;
        case LayerKind::Clone: {
            const int source = indexOf(layer.sourceId);
            if (source < 0 || layers[source].kind != LayerKind::Paint) return false;
            layer.image = layers[source].image;
            break;
        }
        case LayerKind::Group:
        case LayerKind::Fill:
            hasGroups |= layer.kind == LayerKind::Group;
            if (!layer.image || !layer.image->fits(width, height)) {
                layer.image = std::make_shared<Raster>(width, height, layer.fill);
            }
            break;
        default:
            return false;
        }
    }
    return true;
}

namespace {
bool shiftDepth(Document &doc, int first, int last, int delta)
{
    for (int i = first; i <= last; ++i) {
        doc.layers[i].depth += delta;
        if (doc.layers[i].depth > MaxDepth || doc.layers[i].depth < 0) return false;
    }
    return true;
}

// The insertion point is in the original array. Rotating keeps all children
// contiguous, even when the destination lies on the other side of a parent.
void moveBranch(Document &doc, int first, int last, int before)
{
    const int64_t selected = doc.layers[doc.active].id;
    const auto start = doc.layers.begin();
    if (before < first) {
        std::rotate(start + before, start + first, start + last + 1);
    } else if (before > last + 1) {
        std::rotate(start + first, start + last + 1, start + before);
    }
    doc.active = doc.indexOf(selected);
}
} // namespace

bool DesktopRaster::removeLayer(int index)
{
    if (painting() || !hasLayer(index) || !m_current.unlocked(index)) return false;
    const int first = m_current.firstInBranch(index);
    const int count = index - first + 1;
    if (count == int(m_current.layers.size())) return false;
    for (int i = 0; i < int(m_current.layers.size()); ++i) {
        const auto &layer = m_current.layers[i];
        if (i >= first && i <= index) {
            if (layer.locked) return false;
        } else if (layer.kind == LayerKind::Clone) {
            const int source = m_current.indexOf(layer.sourceId);
            if (source >= first && source <= index) return false;
        }
    }
    auto next = m_current;
    next.layers.erase(next.layers.begin() + first, next.layers.begin() + index + 1);
    if (next.active > index) next.active -= count;
    else if (next.active >= first) next.active = std::min(first, int(next.layers.size()) - 1);
    commit(std::move(next), size_t(count) * m_current.width * m_current.height * sizeof(Pixel));
    return true;
}

bool DesktopRaster::moveLayer(int from, int to)
{
    if (painting() || !hasLayer(from) || !hasLayer(to) ||
        m_current.parentOf(from) != m_current.parentOf(to)) return false;
    if (from == to) return true;
    if (!m_current.unlocked(from)) return false;
    auto next = m_current;
    moveBranch(next, next.firstInBranch(from), from, from < to ? to + 1 : next.firstInBranch(to));
    commit(std::move(next));
    return true;
}

bool DesktopRaster::duplicateLayer(int index, std::u16string name)
{
    if (painting() || !hasLayer(index) || name.size() > MaxNameLength ||
        !m_current.unlocked(m_current.parentOf(index))) return false;
    const int first = m_current.firstInBranch(index);
    const int count = index - first + 1;
    if (!validDimensions(m_current.width, m_current.height, int(m_current.layers.size()) + count)) return false;
    auto next = m_current;
    const auto start = m_current.layers.begin();
    next.layers.insert(next.layers.begin() + index + 1, start + first, start + index + 1);
    for (int offset = 0; offset < count; ++offset) {
        auto &copy = next.layers[index + 1 + offset];
        copy.id = m_nextId + offset;
        if (copy.kind == LayerKind::Clone) {
            const int source = m_current.indexOf(copy.sourceId);
            if (source >= first && source <= index) copy.sourceId = m_nextId + source - first;
        }
    }
    next.active = index + count;
    next.layers[next.active].name = std::move(name);
    commit(std::move(next));
    m_nextId += count;
    return true;
}

bool DesktopRaster::changeNode(int index, NodeAction action, int value, std::u16string name)
{
    if (painting() || !hasLayer(index) || name.size() > MaxNameLength) return false;
    const auto &selected = m_current.layers[index];
    const int first = m_current.firstInBranch(index);
    const bool group = selected.kind == LayerKind::Group;
    const bool adding = action == NodeAction::Group || action == NodeAction::AddFill || action == NodeAction::Clone;
    if (adding && !validDimensions(m_current.width, m_current.height, int(m_current.layers.size()) + 1)) return false;
    const int parent = m_current.parentOf(index);
    const bool sibling = action == NodeAction::Clone || (action == NodeAction::AddFill && !group);
    if (!m_current.unlocked(sibling ? parent : index)) return false;
    auto next = m_current;
    auto &layers = next.layers;
    next.active = index;
    size_t cost = 0;
    switch (action) {
    case NodeAction::Group:
    case NodeAction::AddFill:
    case NodeAction::Clone: {
        Layer node;
        node.name = std::move(name);
        node.id = m_nextId;
        node.depth = selected.depth;
        if (action == NodeAction::Group) {
            if (!shiftDepth(next, first, index, 1)) return false;
            node.kind = LayerKind::Group;
        } else if (action == NodeAction::AddFill) {
            node.kind = LayerKind::Fill;
            node.fill = Pixel(value);
            if (group && ++node.depth > MaxDepth) return false;
        } else {
            if (selected.kind != LayerKind::Paint) return false;
            node.kind = LayerKind::Clone;
            node.sourceId = selected.id;
        }
        if (node.depth == selected.depth) ++next.active;
        layers.insert(layers.begin() + next.active, std::move(node));
        break;
    }
    case NodeAction::Ungroup:
        if (!group || layers.size() == 1 || !shiftDepth(next, first, index - 1, -1)) return false;
        layers.erase(layers.begin() + index);
        next.active = std::max(0, index - 1);
        break;
    case NodeAction::MoveAbove:
    case NodeAction::MoveBelow: {
        if (!hasLayer(value) || (value >= first && value <= index) ||
            !m_current.unlocked(m_current.parentOf(value))) return false;
        // Resolve against the original tree. The anchor may itself contain the dragged branch.
        const int before = action == NodeAction::MoveAbove ? value + 1 : m_current.firstInBranch(value);
        const int delta = layers[value].depth - selected.depth;
        if (!delta && (before == first || before == index + 1)) return true;
        if (!shiftDepth(next, first, index, delta)) return false;
        moveBranch(next, first, index, before);
        break;
    }
    case NodeAction::MoveInto:
        if (!hasLayer(value) || layers[value].kind != LayerKind::Group ||
            (value >= first && value <= index) || !m_current.unlocked(value)) return false;
        if (value == index + 1 && parent == value) return true;
        if (!shiftDepth(next, first, index, layers[value].depth + 1 - selected.depth)) return false;
        moveBranch(next, first, index, value);
        break;
    case NodeAction::MoveOut:
        if (parent < 0 || !shiftDepth(next, first, index, -1)) return false;
        moveBranch(next, first, index, parent + 1);
        break;
    case NodeAction::SetFill:
        if (selected.kind != LayerKind::Fill) return false;
        if (selected.fill == Pixel(value)) return true;
        layers[index].fill = Pixel(value);
        layers[index].image.reset();
        cost = size_t(next.width) * next.height * sizeof(Pixel);
        break;
    case NodeAction::Rasterize:
        if (selected.kind != LayerKind::Clone && selected.kind != LayerKind::Fill) return false;
        layers[index].kind = LayerKind::Paint;
        layers[index].sourceId = 0;
        layers[index].fill = 0;
        break;
    default:
        return false;
    }
    commit(std::move(next), cost);
    if (adding) ++m_nextId;
    return true;
}
} // namespace reverie::desktop
