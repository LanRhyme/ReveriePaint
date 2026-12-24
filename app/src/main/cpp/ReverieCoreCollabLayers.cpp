// SPDX-License-Identifier: GPL-3.0-or-later
#include "ReverieCoreInternal.h"
#include "ScopedImageBarrierLock.h"
#include "ReverieCoreCollabLayers.h"

namespace reverie {

CollabLayerHistory::Scene CollabLayerHistory::capture(const ReverieCore &core)
{
    Scene scene;
    QHash<KisNode *, QString> ids;
    for (const auto &entry : core.m_layers) ids.insert(entry.node, entry.uuid);
    for (const auto &entry : core.m_layers) {
        if (!entry.node || entry.background) continue;
        Item item;
        item.uuid = entry.uuid;
        item.node = entry.node;
        item.parent = ids.value(entry.node->parent().data());
        item.previous = ids.value(entry.node->prevSibling().data());
        item.opacity = entry.node->opacity();
        item.clipped = entry.clipped;
        scene.items.append(item);
    }
    if (core.m_currentLayer >= 0 && core.m_currentLayer < core.m_layers.size()) {
        scene.selection = core.m_layers[core.m_currentLayer].uuid;
    }
    return scene;
}

void CollabLayerHistory::finish(const ReverieCore &core)
{
    after = capture(core);
    auto reduce = [this](Scene &scene, const Scene &other) {
        QHash<QString, const Item *> byId;
        for (const auto &item : other.items) byId.insert(item.uuid, &item);
        QVector<Item> changes;
        QSet<QString> repositioned;
        for (auto item : scene.items) {
            const auto *peer = byId.value(item.uuid);
            if (!peer) {
                if (auto dev = item.node->paintDevice()) {
                    const QRect extent = dev->extent();
                    retainedBytes += qint64(extent.width()) * extent.height() * dev->pixelSize();
                }
            } else {
                // In a contiguous multi-selection the second layer still follows
                // the first. Both have to travel when replaying the move.
                item.move = item.parent != peer->parent || (moved.contains(item.uuid) &&
                    (item.previous != peer->previous || repositioned.contains(item.previous)));
                if (item.move) repositioned.insert(item.uuid);
                item.restoreOpacity = item.opacity != peer->opacity;
                item.restoreClip = item.clipped != peer->clipped;
                if (!item.move && !item.restoreOpacity && !item.restoreClip) continue;
                item.node.clear();
            }
            changes.append(item);
        }
        return changes;
    };
    auto previous = reduce(before, after);
    after.items = reduce(after, before);
    before.items = std::move(previous);
    moved.clear();
}

bool CollabLayerHistory::wouldRemove(const QString &uuid, bool redo) const
{
    const Scene &source = redo ? before : after;
    for (const auto &item : source.items) {
        if (item.node && item.uuid == uuid) return true;
    }
    return false;
}

bool CollabLayerHistory::canReplay(const ReverieCore &core, bool redo) const
{
    if (!core.m_document) return false;
    const Scene &source = redo ? before : after;
    const Scene &dest = redo ? after : before;
    QSet<QString> leaving;
    QSet<QString> moving;
    for (const auto &item : source.items) {
        const int i = core.layerIndexByUuid(item.uuid);
        if (i <= 0) return false;
        const auto &entry = core.m_layers[i];
        if (item.node) {
            if (!core.collabCanDeleteLayer(i) || entry.node != item.node.data()) return false;
            leaving.insert(item.uuid);
        } else {
            if (!core.collabCanModifyLayerProps(i)) return false;
            if (item.move) moving.insert(item.uuid);
            if (item.restoreOpacity && entry.node->opacity() != item.opacity) return false;
            if (item.restoreClip && entry.clipped != item.clipped) return false;
        }
    }
    // A collaborator may have inserted another child since this group was created.
    // Never let a recursive remove take that child with it.
    for (const auto &item : source.items) {
        if (!item.node) continue;
        for (auto child = item.node->firstChild(); child; child = child->nextSibling()) {
            const int i = core.indexOfNode(child.data());
            if (i < 0) return false;
            const QString &id = core.m_layers[i].uuid;
            if (!leaving.contains(id) && !moving.contains(id)) return false;
        }
    }
    QSet<QString> entering;
    for (const auto &item : dest.items) {
        if (item.node) {
            if (core.layerIndexByUuid(item.uuid) >= 0 || item.node->parent()) return false;
            entering.insert(item.uuid);
        }
        if ((!item.node && !item.move) || item.parent.isEmpty() || entering.contains(item.parent)) continue;
        const int p = core.layerIndexByUuid(item.parent);
        if (p <= 0 || leaving.contains(item.parent)) return false;
        if (core.m_layers[p].isGroup ? !core.collabCanInsertIntoGroup(p) : !core.collabCanModifyLayerProps(p)) {
            return false;
        }
        if (item.move) {
            const auto *node = core.m_layers[core.layerIndexByUuid(item.uuid)].node;
            for (KisNodeSP parent = core.m_layers[p].node; parent; parent = parent->parent()) {
                if (parent.data() == node) return false;
            }
        }
    }
    return true;
}

void CollabLayerHistory::replay(ReverieCore &core, bool redo) const
{
    ScopedImageBarrierLock barrier(core.m_document);
    const Scene &source = redo ? before : after;
    const Scene &dest = redo ? after : before;
    QHash<QString, KisNodeSP> nodes;
    for (const auto &entry : core.m_layers) nodes.insert(entry.uuid, entry.node);
    const KisNodeSP root = core.m_document->rootLayer();

    // The flat mirror is parent-first, bottom-to-top. Restore parents and preceding
    // siblings first. In particular, ungroup the existing children BEFORE deleting a group.
    for (const auto &item : dest.items) {
        if (item.node) nodes.insert(item.uuid, item.node);
        auto node = nodes.value(item.uuid);
        if (item.node || item.move) {
            const auto parent = item.parent.isEmpty() ? root : nodes.value(item.parent);
            auto previous = nodes.value(item.previous);
            if (previous && previous->parent() != parent) previous = nullptr;
            if (!previous && parent == root && !core.m_layers.isEmpty() && core.m_layers[0].background) {
                previous = core.m_layers[0].node;
            }
            if (item.node) {
                KisImageLayerAddCommand(core.m_document, node, parent, previous).redo();
            } else if (node->parent() != parent || node->prevSibling() != previous) {
                KisImageLayerMoveCommand(core.m_document, node, parent, previous).redo();
            }
        }
        if (item.restoreOpacity) node->setOpacity(item.opacity);
        if (item.restoreClip) {
            if (auto *layer = dynamic_cast<KisLayer *>(node.data())) layer->enableClippingLayer(item.clipped);
        }
    }
    QVector<QString> removed;
    for (const auto &item : source.items) {
        if (!item.node || !item.node->parent()) continue;
        KisImageLayerRemoveCommand(core.m_document, item.node, false).redo();
        removed.append(item.uuid);
    }
    core.syncLayersFromImage();
    const int current = core.layerIndexByUuid(dest.selection);
    if (current >= 0) core.m_currentLayer = current;
    barrier.release();
    core.recompositeProjection();
    core.markDirty();

    // Reuse the normal ordered protocol. Sending each restored node once also works
    // for a new group containing existing (moved) children.
    for (const auto &item : dest.items) {
        const int idx = core.layerIndexByUuid(item.uuid);
        if (idx < 0) continue;
        if (item.node) core.collabEmitNodeAdded(idx);
        if (item.move) core.collabEmitLayerMoved({core.m_layers[idx].node});
        if (item.restoreOpacity) {
            core.collabEmitLayerOp(ReverieCore::CollabLayerOpacity, idx, {}, item.opacity / 255.0);
        }
        if (item.restoreClip) {
            core.collabEmitLayerOp(ReverieCore::CollabLayerClipped, idx, {}, 0.0, item.clipped);
        }
    }
    for (const auto &id : removed) core.collabEmitLayerOp(ReverieCore::CollabLayerRemove, -1, id);
}

} // namespace reverie
