/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

/* ============================================================
 * ReverieCoreLayerOps.cpp - Layer operations: copy, merge, rasterize, flatten, flip, pass-through, solo, background
 * (part of the ReverieCore module split; shared helpers live in
 * ReverieCoreInternal.h, public API in ReverieCore.h)
 * ============================================================ */
#include "ReverieCoreInternal.h"
#include "ReverieCoreLayerExtras.h"
#include "ReverieCoreFilterKernels.h"
#include "PixelAlpha.h"
#include "ReverieSparseLayers.h"
#include <QRegion>
#include <kis_adjustment_layer.h>
#include <kis_transparency_mask.h>
#include <kis_mask.h>
#include <filter/kis_filter_configuration.h>
#include <functional>

KoColor reveriePaintColorForDevice(const QColor &c, const KoColorSpace *cs)
{
    if (cs && cs->pixelSize() == 1) {
        KoColor k(cs);
        *k.data() = PixelAlpha::maskValueFromQColor(c.red(), c.green(), c.blue(), c.alpha());
        return k;
    }
    return KoColor(c, cs);
}

// 透明度蒙版现为宿主图层的原生 KisTransparencyMask 子节点 (alpha8); 滤镜/变换/
// 选区蒙版同为 KisMask 子节点。旧存档的 Layer-as-Mask (带侧表标记的同级 KisPaintLayer)
// 在加载时已转换, 运行期仅保留识别兜底。蒙版不是可独立换位的图层: 移动宿主时子节点自动跟随。
static bool isAttachedMaskNode(const KisNodeSP &node)
{
    return node && (reverie::layerProperty(&*node, "reverie_is_transparency_mask").toBool()
                    || dynamic_cast<const KisMask *>(node.data()));
}

// 蒙版的宿主: 原生 KisMask 子节点的宿主是其父图层; 旧式同级蒙版的宿主是其下方
// 最近的普通兄弟节点 (中间可能夹着多个附属蒙版)。
static KisNodeSP maskHostNode(const KisNodeSP &mask)
{
    if (!mask) return KisNodeSP();
    if (dynamic_cast<const KisMask *>(mask.data()) && mask->parent()) {
        return mask->parent();
    }
    KisNodeSP host = mask->prevSibling();
    while (host && isAttachedMaskNode(host)) {
        host = host->prevSibling();
    }
    return host;
}

void ReverieCore::flipLayerHorizontal(int index)
{
    if (index > 0 && index < m_layers.size() && m_layers[index].nodeType == NodeTypeVector) {
        flipVectorLayer(index, true);
        return;
    }
    if (!isLayerEditable(index) || !collabCanEditLayerIndex(index)) {
        return;
    }
    KisPaintDeviceSP dev = layerPaintDeviceFor(m_layers[index]);
    if (!dev) {
        return;
    }
    KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(index);
    // Krita-native undo: wrap the pixel flip in a transaction
    KisTransaction txn(kundo2_i18n("FlipH"), dev);
    flipDevice(dev, true);
    recompositeProjection();
    markDirty();
    finishPixelTransaction(txn);
    collabRecordLayerPixelEdit(index, collabBefore, QRect());
}

void ReverieCore::flipLayerVertical(int index)
{
    if (index > 0 && index < m_layers.size() && m_layers[index].nodeType == NodeTypeVector) {
        flipVectorLayer(index, false);
        return;
    }
    if (!isLayerEditable(index) || !collabCanEditLayerIndex(index)) {
        return;
    }
    KisPaintDeviceSP dev = layerPaintDeviceFor(m_layers[index]);
    if (!dev) {
        return;
    }
    KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(index);
    // Krita-native undo: wrap the pixel flip in a transaction
    KisTransaction txn(kundo2_i18n("FlipV"), dev);
    flipDevice(dev, false);
    recompositeProjection();
    markDirty();
    finishPixelTransaction(txn);
    collabRecordLayerPixelEdit(index, collabBefore, QRect());
}

// Preserve the source tiles through a copy-on-write snapshot. Two tiny marks
// at opposite corners must not allocate a buffer for the rectangle between.
void flipDevice(KisPaintDeviceSP dev, bool horizontal, const QRect &frame)
{
    const QRect axis = frame.isEmpty() ? dev->exactBounds() : frame;
    const int ps = int(dev->pixelSize());
    if (axis.isEmpty() || ps <= 0) return;
    const QRegion occupied = dev->region().toQRegion();
    if (occupied.isEmpty()) return;
    KisPaintDeviceSP source(new KisPaintDevice(*dev));
    dev->clear();
    // KisPixelSelection::clear resets its outside colour to black.
    dev->setDefaultPixel(source->defaultPixel());
    QByteArray src, dst;
    QVector<QRect> dirty;
    reverie::sparse::forEachBlock(occupied, [&](const QRect &r) {
        const int w = r.width(), h = r.height();
        src.resize(w * h * ps);
        dst.resize(src.size());
        source->readBytes(reinterpret_cast<quint8 *>(src.data()), r.x(), r.y(), w, h);
        for (int y = 0; y < h; ++y) {
            const char *row = src.constData() + (horizontal ? y : h - 1 - y) * w * ps;
            char *out = dst.data() + y * w * ps;
            if (horizontal) {
                for (int x = 0; x < w; ++x) {
                    memcpy(out + x * ps, row + (w - 1 - x) * ps, ps);
                }
            } else {
                memcpy(out, row, w * ps);
            }
        }
        const int x = horizontal ? axis.left() + axis.right() - r.right() : r.left();
        const int y = horizontal ? r.top() : axis.top() + axis.bottom() - r.bottom();
        dev->writeBytes(reinterpret_cast<const quint8 *>(dst.constData()), x, y, w, h);
        dirty << r << QRect(x, y, w, h);
    });
    // A mirror axis can split a 64px tile across two tiles. Discard the
    // default-only fringes so repeated flips do not expand the occupied set.
    dev->purgeDefaultPixels();
    dev->setDirty(dirty);
}

// Shared body of flipCanvasHorizontal/flipCanvasVertical: one composite undo
// step wrapping per-device transactions over every paintable layer entry
// (groups have no device; background/locked layers must flip with the canvas).
void ReverieCore::flipCanvasCommon(bool horizontal)
{
    KisImageSP image = m_document;
    if (!image) {
        return;
    }
    const int docW = image->width();
    const int docH = image->height();
    const KUndo2MagicString magic =
        horizontal ? kundo2_i18n("Flip Canvas H") : kundo2_i18n("Flip Canvas V");
    QVector<KUndo2Command *> children;
    QVector<QPair<int, KisPaintDeviceSP>> collabBatch;
    for (int idx = 0; idx < m_layers.size(); ++idx) {
        const LayerEntry &e = m_layers[idx];
        if (e.isGroup) {
            continue;
        }
        if (m_collabActive && !collabCanEditLayerIndex(idx)) {
            continue;
        }
        KisPaintDeviceSP dev = layerPaintDeviceFor(e);
        if (!dev) {
            continue;
        }
        KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(idx);
        invalidateRedoState("flip-canvas");
        KisTransaction *txn = new KisTransaction(magic, dev, nullptr, -1, nullptr);
        if (e.nodeType == NodeTypeVector) {
            children << makeVectorMirrorCommand(KisNodeSP(e.node), horizontal, QRect(0, 0, docW, docH));
        }
        flipDevice(dev, horizontal, QRect(0, 0, docW, docH));
        children << txn->endAndTake();
        delete txn;
        if (collabBefore) {
            collabBatch.append(qMakePair(idx, collabBefore));
        }
    }
    if (children.isEmpty()) {
        return;
    }
    recompositeProjection();
    markDirty();
    if (m_document) {
        pushUndoCommand(new ReverieCompositeCommand(magic, children));
    } else {
        qDeleteAll(children);
    }
    if (!collabBatch.isEmpty()) {
        collabRecordLayerPixelBatch(collabBatch);
    }
}

void ReverieCore::flipCanvasHorizontal()
{
    flipCanvasCommon(true);
}

void ReverieCore::flipCanvasVertical()
{
    flipCanvasCommon(false);
}

// Legacy L_FILL_LAYER recordings (empty argument) use the recorded foreground
// colour, opacity and selection. New explicit-colour events and the layer-detail
// panel use setFillLayerColor instead; keep these two semantics separate.
void ReverieCore::fillLayer(int index)
{
    if (!isLayerEditable(index) || !collabCanEditLayerIndex(index)) {
        return;
    }
    KisImageSP image = m_document;
    if (!image) {
        return;
    }
    KisPaintDeviceSP dev = layerPaintDeviceFor(m_layers[index]);
    if (!dev) {
        return;
    }
    KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(index);
    KisTransaction txn(kundo2_i18n("Fill Layer"), dev);
    QColor qColor(m_brushColor);
    if (!qColor.isValid()) qColor = Qt::black;
    KoColor koColor(qColor, image->colorSpace());
    const QRect docRect(0, 0, int(image->width()), int(image->height()));
    KisFillPainter painter(dev);
    // Opacity belongs to the painter; applying it to the color as well squares it.
    painter.setOpacityF(qBound<qreal>(0.0, m_brushOpacity, 1.0));
    painter.setCompositeOpId(COMPOSITE_OVER);
    if (m_selection) {
        painter.setSelection(m_selection);
    }
    KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(m_layers[index].node);
    if (pl && pl->alphaLocked()) {
        painter.setChannelFlags(pl->channelLockFlags());
    }
    // paintRect() needs a fill style or a brush preset and otherwise paints nothing.
    // fillSelection() uses bitBlt, preserving selection, channel locks and compositing.
    painter.fillSelection(docRect, koColor);
    dev->setDirty(docRect);
    bumpLayerThumbGen(m_layers[index].node);
    recompositeProjection();
    markDirty();
    finishPixelTransaction(txn);
    collabRecordLayerPixelEdit(index, collabBefore, docRect);
}

static void applyMaskBlocks(KisPaintDeviceSP layer, KisPaintDeviceSP mask, const QRegion &region);

bool ReverieCore::mergeDown(int index)
{
    CollabLayerEdit edit(*this);
    if (index <= 0 || index >= m_layers.size()) {
        return false;
    }
    LayerEntry e = m_layers[index];
    if (e.isGroup || e.locked || e.nodeType == NodeTypeAdjustment) {
        return false;
    }
    // 蒙版防护: 若在透明度蒙版图层上执行向下合并，语义即为应用蒙版至其宿主图层
    if (e.nodeType == NodeTypeTransparencyMask) {
        return applyMask(index);
    }
    if (e.nodeType >= NodeTypeTransparencyMask) return false;
    // The flattened list puts mask children directly above their host. Never
    // paint the upper layer's colour pixels into a single-channel mask.
    int ti = index - 1;
    while (ti > 0 && m_layers[ti].isGroup) {
        --ti;
    }
    if (ti > 0 && m_layers[ti].nodeType == NodeTypeTransparencyMask) {
        ti = indexOfNode(maskHostNode(KisNodeSP(m_layers[ti].node)).data());
    }
    if (ti < 0 || m_layers[ti].isGroup || m_layers[ti].locked || m_layers[ti].nodeType == NodeTypeVector) {
        return false;
    }
    if (m_layers[ti].nodeType >= NodeTypeTransparencyMask) return false;
    if (m_collabActive && !m_collabSuppressEmit &&
        (!collabCanDeleteLayer(index) || !collabCanEditLayerIndex(ti))) {
        return false;
    }
    if (m_liquifyTxnActive) {
        liquifyCancel();
    }
    if (!e.node || !e.node->parent() || !m_layers[ti].node || !m_layers[ti].node->parent()) {
        return false;
    }
    KisImageSP image = m_document;
    if (!image) {
        return false;
    }
    // Resolve both masks before editing either layer. Bake each mask only
    // into its own pixels, so the lower mask cannot hide the incoming paint.
    KisPaintDeviceSP dst = layerPaintDeviceFor(m_layers[ti]);
    KisPaintDeviceSP src = layerPaintDeviceFor(e);
    if (!src || !dst || src->pixelSize() != 4 || dst->pixelSize() != 4) return false;
    struct MergeMask {
        KisNodeSP node;
        KisPaintDeviceSP coverage;
        QString uuid;
    } lower, upper;
    auto resolveMask = [&](int host, MergeMask &mask) {
        for (int i = host + 1; i < m_layers.size() && m_layers[i].depth > m_layers[host].depth; ++i) {
            const auto &entry = m_layers[i];
            if (!entry.node || entry.nodeType != NodeTypeTransparencyMask || mask.node || entry.locked) return false;
            if (m_collabActive && !m_collabSuppressEmit && !collabCanDeleteLayer(i)) return false;
            mask.node = entry.node;
            mask.uuid = entry.uuid;
            if (entry.visible) {
                mask.coverage = layerPaintDeviceFor(entry);
                if (!mask.coverage || (mask.coverage->pixelSize() != 1 && mask.coverage->pixelSize() != 4)) {
                    return false;
                }
            }
        }
        return true;
    };
    if (!resolveMask(ti, lower) || !resolveMask(index, upper)) return false;
    KisPaintDeviceSP styledDev;
    if (e.isStrokeLayer || e.nodeType == NodeTypeStroke) {
        styledDev = new KisPaintDevice(image->colorSpace());
        const QRect exact = src->exactBounds();
        if (!exact.isEmpty()) {
            const int extra = e.strokeSize + 4;
            if (m_infiniteCanvas) {
                const auto region = reverie::sparse::strokeRegion(src, extra, paintingBounds());
                if (region.isEmpty()) return false;
                reverie::sparse::forEachBlock(region, [&](const QRect &part) {
                    compositeStrokeLayer(styledDev, e, part, true);
                });
            } else {
                compositeStrokeLayer(styledDev, e, exact.adjusted(-extra, -extra, extra, extra)
                                     .intersected(paintingBounds()));
            }
            src = styledDev;
        }
    }
    if (upper.coverage) {
        if (src != styledDev) src = new KisPaintDevice(*src);
        applyMaskBlocks(src, upper.coverage, src->region().toQRegion());
    }
    KisNode *targetNode = m_layers[ti].node;
    const quint8 targetOpacity = targetNode->opacity();
    const quint8 srcOpacity = e.node->opacity();
    const QString removedUuid = e.uuid;
    KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(ti);

    // Krita-native undo: the pixel merge is one transaction, the layer
    // removal is a remove command. Commit order matters: txn first, remove
    KisTransaction txn(kundo2_i18n("Merge Down"), dst);

    QRegion changed;
    if (lower.coverage) {
        changed = dst->region().toQRegion();
        applyMaskBlocks(dst, lower.coverage, changed);
    }
    auto mergePixels = [&](KisPainter &painter, KisPaintDeviceSP source, const QRect &bounds) {
        if (m_infiniteCanvas) {
            const auto region = source->region().toQRegion().intersected(bounds);
            reverie::sparse::forEachBlock(region, [&](const QRect &part) {
                painter.bitBlt(part.topLeft(), source, part);
            });
            changed += region;
        } else {
            painter.bitBlt(bounds.topLeft(), source, bounds);
            changed += bounds;
        }
    };
    if (targetOpacity < 255) {
        const QRect dstBounds = dst->exactBounds();
        if (!dstBounds.isEmpty()) {
            KisPaintDeviceSP tempDst = new KisPaintDevice(*dst);
            dst->clear();
            KisPainter p(dst);
            p.setOpacityF(qreal(targetOpacity) / 255.0);
            mergePixels(p, tempDst, dstBounds);
            p.end();
        }
    }

    const QRect ext = src->exactBounds();
    if (!ext.isEmpty()) {
        KisPainter painter(dst);
        painter.setOpacityF(qreal(srcOpacity) / 255.0);
        painter.setCompositeOpId(e.node->compositeOpId());
        if (e.clipped) {
            painter.setChannelFlags(dst->colorSpace()->channelFlags(true, false));
        }
        mergePixels(painter, src, ext);
    }

    const QRect fullExt = changed.boundingRect();
    if (!changed.isEmpty()) dst->setDirty(QVector<QRect>(changed.begin(), changed.end()));

    beginUndoMacro(QStringLiteral("向下合并"));
    pushUndoCommand(txn.endAndTake());
    if (targetOpacity < 255) {
        pushUndoCommand(new KisNodeOpacityCommand(KisNodeSP(targetNode), OPACITY_OPAQUE_U8));
    }
    if (lower.node) pushUndoCommand(new KisImageLayerRemoveCommand(image, lower.node));
    // The upper mask is a child of the removed layer and returns with it on undo.
    pushUndoCommand(new KisImageLayerRemoveCommand(image, KisNodeSP(e.node)));
    endUndoMacro();
    recompositeProjection();
    syncLayersFromImage();
    m_currentLayer = indexOfNode(targetNode);
    bumpLayerThumbGen(targetNode);
    markDirty();
    if (m_collabActive && !m_collabSuppressEmit) {
        if (m_currentLayer >= 0 && collabBefore) {
            collabRecordLayerPixelEdit(m_currentLayer, collabBefore, fullExt);
        }
        if (targetOpacity < 255 && m_currentLayer >= 0) {
            collabEmitLayerOp(CollabLayerOpacity, m_currentLayer, QString(), 1.0);
        }
        if (!lower.uuid.isEmpty()) collabEmitLayerOp(CollabLayerRemove, -1, lower.uuid);
        if (!removedUuid.isEmpty()) {
            collabEmitLayerOp(CollabLayerRemove, -1, removedUuid);
        }
    }
    return true;
}

bool ReverieCore::moveLayer(int fromIndex, int toIndex)
{
    CollabLayerEdit edit(*this);
    if (fromIndex <= 0 || fromIndex >= m_layers.size()) {
        return false;  // background (index 0) is never moved
    }
    if (toIndex <= 0 || toIndex >= m_layers.size()) {
        return false;
    }
    if (fromIndex == toIndex) {
        return true;
    }
    const LayerEntry &src = m_layers[fromIndex];
    if (src.locked || src.background) {
        return false;
    }
    if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(fromIndex)) {
        return false;
    }
    KisNodeSP node(src.node);
    // 蒙版与宿主是一体, 不能单独换位 (拖拽已禁用, 这里兜住快捷键/脚本路径)
    if (isAttachedMaskNode(node)) {
        return false;
    }
    const LayerEntry &dst = m_layers[toIndex];
    KisNodeSP parent(dst.node->parent() ? dst.node->parent() : m_document->root());
    if (m_collabActive && !m_collabSuppressEmit && parent && parent.data() != m_document->root().data()) {
        const int pIdx = indexOfNode(parent.data());
        if (pIdx >= 0 && !collabCanInsertIntoGroup(pIdx)) {
            return false;
        }
    }
    // never move a group into its own subtree
    if (src.isGroup) {
        KisNodeSP p(dst.node->parent());
        while (p) {
            if (p == node) {
                return false;
            }
            p = p->parent();
        }
    }
    const quint32 index = parent->index(dst.node);
    // 桌面 Krita 的图层拖拽排序是一步撤销 (KisImageLayerMoveCommand 的
    // "移动到下标" 重载); 直接调 image->moveNode() 会把这一步从撤销栈里漏掉。
    pushUndoCommand(new KisImageLayerMoveCommand(m_document, node, parent, index));
    syncLayersFromImage();
    recompositeProjection();
    markDirty();
    if (m_collabActive && !m_collabSuppressEmit) {
        collabEmitLayerMoved({node.data()});
    }
    return true;
}

bool ReverieCore::moveLayerAbove(int fromIndex, int aboveIndex)
{
    CollabLayerEdit edit(*this);
    if (fromIndex <= 0 || fromIndex >= m_layers.size()) {
        return false;  // background (index 0) is never moved
    }
    if (aboveIndex < -1 || aboveIndex >= m_layers.size()) {
        return false;
    }
    if (aboveIndex >= 0 && fromIndex == aboveIndex) {
        return false;
    }
    // 普通"移到某层上方"与批量移动共用一套宿主+蒙版绑定逻辑 (issue #216)
    if (aboveIndex >= 0) {
        return moveLayersRelative(QVector<int>{fromIndex}, aboveIndex, true);
    }
    const LayerEntry &src = m_layers[fromIndex];
    if (src.locked || src.background) {
        return false;
    }
    if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(fromIndex)) {
        return false;
    }
    KisNodeSP node(src.node);
    if (!node || isAttachedMaskNode(node)) {
        return false;  // 蒙版不能脱离宿主单独移动
    }

    // A remove/add pair detaches descendants of a group. Move the whole tree
    // relative to the top-level sibling, just like a drag in the layer panel.
    if (m_collabActive) {
        if (!m_document) return false;
        KisNodeSP root = m_document->rootLayer();
        if (!root) return false;
        auto top = root->lastChild();
        while (top && isAttachedMaskNode(top)) top = top->prevSibling();
        return top == node || (top && moveLayersRelative({fromIndex}, indexOfNode(top.data()), true));
    }

    // aboveIndex == -1: move to the very top of the root.
    // moveNode's newIndex semantics are relative to the PRE-removal tree,
    // so it cannot express "land at index childCount"; remove + add to the
    // end instead (addNode(node, parent) appends at the visual top).
    KisNodeSP parent = m_document->root();
    if (!parent) {
        return false;
    }
    if (parent->lastChild() == node) {
        return true;  // already at the top
    }
    if (src.isGroup) {
        KisNodeSP p = node->parent();
        while (p) {
            if (p == node) {
                return false;
            }
            p = p->parent();
        }
    }

    // 宿主附带的蒙版必须一起搬到顶部，否则会留在原地并与其它图层重新配对 (issue #216)。
    // Krita-native undo: 整个搬移包在一个宏里，撤销一次即可完整还原。
    QVector<KisNodeSP> attachedMasks;
    for (KisNodeSP sib = node->nextSibling(); sib && isAttachedMaskNode(sib); sib = sib->nextSibling()) {
        attachedMasks.append(sib);
    }
    beginUndoMacro(QStringLiteral("Move Layers"));
    pushUndoCommand(new KisImageLayerRemoveCommand(m_document, node));
    for (KisNodeSP mask : attachedMasks) {
        pushUndoCommand(new KisImageLayerRemoveCommand(m_document, mask));
    }
    pushUndoCommand(new KisImageLayerAddCommand(
        m_document, node, parent, KisNodeSP()));
    KisNodeSP above = node;
    for (KisNodeSP mask : attachedMasks) {
        pushUndoCommand(new KisImageLayerAddCommand(m_document, mask, parent, above));
        above = mask;
    }
    endUndoMacro();
    syncLayersFromImage();
    recompositeProjection();
    markDirty();
    if (m_collabActive && !m_collabSuppressEmit) {
        QVector<KisNode *> movedPtrs;
        movedPtrs.append(node.data());
        for (KisNodeSP mask : attachedMasks) movedPtrs.append(mask.data());
        collabEmitLayerMoved(movedPtrs);
    }
    return true;
}

bool ReverieCore::moveLayerToGroup(int fromIndex, int groupIndex)
{
    return moveLayersToGroup(QVector<int>{fromIndex}, groupIndex);
}

bool ReverieCore::moveLayersToGroup(const QVector<int> &fromIndices, int groupIndex)
{
    CollabLayerEdit edit(*this);
    if (groupIndex <= 0 || groupIndex >= m_layers.size() || !m_document) {
        return false;
    }
    const LayerEntry &grp = m_layers[groupIndex];
    if (grp.locked || !grp.isGroup || !grp.node) {
        return false;
    }
    if (m_collabActive && !m_collabSuppressEmit && !collabCanInsertIntoGroup(groupIndex)) {
        return false;
    }
    KisNodeSP group(grp.node);

    QVector<int> sortedIndices = fromIndices;
    std::sort(sortedIndices.begin(), sortedIndices.end());

    QVector<KisNodeSP> nodesToMove;
    for (int idx : sortedIndices) {
        if (idx <= 0 || idx >= m_layers.size()) continue;
        if (idx == groupIndex) continue;
        const LayerEntry &src = m_layers[idx];
        if (src.locked || src.background || !src.node) continue;
        if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(idx)) continue;

        KisNodeSP node(src.node);
        // 蒙版与宿主是一体: 单独把蒙版拖进组会撕裂绑定, 跳过 (宿主进组时下面成对携带)
        if (isAttachedMaskNode(node)) {
            // 原生 KisMask 子节点随宿主自动移动, 无需 (也不能) 单独入移动集
            if (dynamic_cast<const KisMask *>(node.data())) continue;
            KisNodeSP host = maskHostNode(node);
            if (!host || !fromIndices.contains(indexOfNode(host.data()))) continue;
        }
        if (src.isGroup) {
            KisNodeSP p(group->parent());
            bool isAncestor = false;
            while (p) {
                if (p == node) {
                    isAncestor = true;
                    break;
                }
                p = p->parent();
            }
            if (isAncestor) continue;
        }
        nodesToMove.append(node);
    }

    // 确保若移动父图层，其附属的所有蒙版紧随其后成对移动到组内
    QVector<KisNodeSP> finalNodesToMove;
    for (KisNodeSP node : nodesToMove) {
        const bool isMask = isAttachedMaskNode(node);
        if (!isMask) {
            finalNodesToMove.append(node);
            KisNodeSP sib = node->nextSibling();
            while (isAttachedMaskNode(sib)) {
                if (!finalNodesToMove.contains(sib)) {
                    finalNodesToMove.append(sib);
                }
                sib = sib->nextSibling();
            }
        } else if (!finalNodesToMove.contains(node)) {
            finalNodesToMove.append(node);
        }
    }
    nodesToMove = finalNodesToMove;

    if (nodesToMove.isEmpty()) return false;

    beginUndoMacro(QStringLiteral("Move Layers to Group"));
    for (KisNodeSP node : nodesToMove) {
        pushUndoCommand(new KisImageLayerMoveCommand(
            m_document, node, group, group->childCount()));
    }
    endUndoMacro();

    syncLayersFromImage();
    const int grpIdx = indexOfNode(group.data());
    if (grpIdx >= 0) m_currentLayer = grpIdx;
    recompositeProjection();
    markDirty();
    if (m_collabActive && !m_collabSuppressEmit) {
        QVector<KisNode *> movedPtrs;
        movedPtrs.reserve(nodesToMove.size());
        for (KisNodeSP n : nodesToMove) movedPtrs.append(n.data());
        collabEmitLayerMoved(movedPtrs);
    }
    return true;
}

bool ReverieCore::moveLayersRelative(const QVector<int> &fromIndices, int targetIndex, bool placeAbove)
{
    CollabLayerEdit edit(*this);
    if (targetIndex < 0 || targetIndex >= m_layers.size() || !m_document) {
        return false;
    }
    const LayerEntry &dst = m_layers[targetIndex];
    if (!dst.node) return false;

    // Background layer protection: cannot place anything visually below background
    if (dst.background && !placeAbove) {
        placeAbove = true;
    }

    KisNodeSP target(dst.node);
    // 蒙版与宿主是一体: 落到蒙版下方 == 落到宿主下方; 绝不允许把兄弟插进两者之间 (issue #216)
    if (!placeAbove && isAttachedMaskNode(target)) {
        KisNodeSP host = maskHostNode(target);
        if (host) {
            target = host;
        }
    }
    KisNodeSP parent = target->parent() ? target->parent() : KisNodeSP(m_document->rootLayer());
    if (!parent) parent = m_document->rootLayer();
    if (m_collabActive && !m_collabSuppressEmit && parent && parent.data() != m_document->rootLayer().data()) {
        const int pIdx = indexOfNode(parent.data());
        if (pIdx >= 0 && !collabCanInsertIntoGroup(pIdx)) {
            return false;
        }
    }
    const int effectiveTargetIndex = indexOfNode(target.data());

    // Sort fromIndices ascending (composition order: 0 is lowest, N is highest)
    QVector<int> sortedIndices = fromIndices;
    std::sort(sortedIndices.begin(), sortedIndices.end());

    QVector<KisNodeSP> nodesToMove;
    for (int idx : sortedIndices) {
        if (idx <= 0 || idx >= m_layers.size()) continue;
        if (idx == targetIndex || idx == effectiveTargetIndex) continue;
        const LayerEntry &src = m_layers[idx];
        if (src.locked || src.background || !src.node) continue;
        if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(idx)) continue;

        KisNodeSP node(src.node);

        // Prevent moving an ancestor into its own descendant
        if (src.isGroup) {
            KisNodeSP p(parent);
            bool isAncestor = false;
            while (p) {
                if (p == node) {
                    isAncestor = true;
                    break;
                }
                p = p->parent();
            }
            if (isAncestor) continue;
        }
        nodesToMove.append(node);
    }

    // 蒙版不能脱离宿主单独移动: 宿主不在移动集合里时丢弃该蒙版 (拖拽已禁止, 这里兜底快捷键/批量路径)
    {
        QVector<KisNodeSP> filtered;
        for (KisNodeSP node : nodesToMove) {
            if (isAttachedMaskNode(node)) {
                // 原生 KisMask 子节点随宿主自动移动, 不单独入移动集
                if (dynamic_cast<const KisMask *>(node.data())) continue;
                KisNodeSP host = maskHostNode(node);
                if (!host || !nodesToMove.contains(host)) continue;
            }
            filtered.append(node);
        }
        nodesToMove = filtered;
    }

    // 确保若移动父图层，其附属的所有蒙版紧随其后成对移动
    QVector<KisNodeSP> finalNodesToMove;
    for (KisNodeSP node : nodesToMove) {
        const bool isMask = reverie::layerProperty(&*node, "reverie_is_transparency_mask").toBool() || dynamic_cast<KisMask *>(node.data());
        if (!isMask) {
            finalNodesToMove.append(node);
            KisNodeSP sib = node->nextSibling();
            while (sib && (reverie::layerProperty(&*sib, "reverie_is_transparency_mask").toBool() || dynamic_cast<KisMask *>(sib.data()))) {
                if (!finalNodesToMove.contains(sib)) {
                    finalNodesToMove.append(sib);
                }
                sib = sib->nextSibling();
            }
        } else if (!finalNodesToMove.contains(node)) {
            finalNodesToMove.append(node);
        }
    }
    nodesToMove = finalNodesToMove;

    if (nodesToMove.isEmpty()) return false;

    beginUndoMacro(QStringLiteral("Move Layers"));

    KisNodeSP currentAbove;
    if (placeAbove) {
        // Visually ABOVE target: 若 target 拥有紧随的透明度蒙版/滤镜等附属蒙版，越过蒙版插入在整个子树上方
        KisNodeSP actualTarget = target;
        while (actualTarget->nextSibling() &&
               (reverie::layerProperty(&*actualTarget->nextSibling(), "reverie_is_transparency_mask").toBool() ||
                dynamic_cast<KisMask *>(actualTarget->nextSibling().data())) &&
               !nodesToMove.contains(actualTarget->nextSibling())) {
            actualTarget = actualTarget->nextSibling();
        }
        currentAbove = actualTarget;
    } else {
        // Visually BELOW target: in composition stack, place directly below target
        // (i.e. directly above target's previous sibling)
        KisNodeSP prev = target->prevSibling();
        while (prev && nodesToMove.contains(prev)) {
            prev = prev->prevSibling();
        }
        currentAbove = prev;
    }

    for (KisNodeSP node : nodesToMove) {
        pushUndoCommand(new KisImageLayerMoveCommand(m_document, node, parent, currentAbove));
        currentAbove = node;
    }

    endUndoMacro();

    syncLayersFromImage();
    const int idx = indexOfNode(nodesToMove.last().data());
    if (idx >= 0) m_currentLayer = idx;
    recompositeProjection();
    markDirty();
    if (m_collabActive && !m_collabSuppressEmit) {
        QVector<KisNode *> movedPtrs;
        movedPtrs.reserve(nodesToMove.size());
        for (KisNodeSP n : nodesToMove) movedPtrs.append(n.data());
        collabEmitLayerMoved(movedPtrs);
    }
    return true;
}

bool ReverieCore::moveLayerRelative(int fromIndex, int targetIndex, bool placeAbove)
{
    return moveLayersRelative(QVector<int>{fromIndex}, targetIndex, placeAbove);
}

bool ReverieCore::moveLayerUp(int index)
{
    if (index <= 0 || index >= m_layers.size() - 1) return false;
    return moveLayer(index, index + 1);
}

bool ReverieCore::moveLayerDown(int index)
{
    if (index <= 1 || index >= m_layers.size()) return false;
    return moveLayer(index, index - 1);
}

bool ReverieCore::moveLayerOut(int index)
{
    CollabLayerEdit edit(*this);
    if (index <= 0 || index >= m_layers.size()) return false;
    if (m_layers[index].depth <= 0 || m_layers[index].locked) return false;
    KisImageSP image = m_document;
    if (!image) return false;
    KisNodeSP node(m_layers[index].node);
    if (!node || isAttachedMaskNode(node)) return false;

    KisNodeSP parent = node->parent();
    if (!parent) return false;
    if (m_collabActive && !m_collabSuppressEmit) {
        if (!collabCanModifyLayerProps(index)) return false;
        const int pIdx = indexOfNode(parent.data());
        if (pIdx >= 0 && !collabCanInsertIntoGroup(pIdx)) return false;
    }

    QVector<KisNodeSP> attachedMasks;
    for (KisNodeSP sib = node->nextSibling(); sib && isAttachedMaskNode(sib); sib = sib->nextSibling()) {
        attachedMasks.append(sib);
    }

    if (attachedMasks.isEmpty()) {
        pushUndoCommand(new KisImageLayerMoveCommand(image, node, image->rootLayer(), parent));
    } else {
        beginUndoMacro(QStringLiteral("Move Out of Group"));
        pushUndoCommand(new KisImageLayerMoveCommand(image, node, image->rootLayer(), parent));
        KisNodeSP prev = node;
        for (const KisNodeSP &mask : attachedMasks) {
            pushUndoCommand(new KisImageLayerMoveCommand(image, mask, image->rootLayer(), prev));
            prev = mask;
        }
        endUndoMacro();
    }
    syncLayersFromImage();
    const int idx = indexOfNode(node.data());
    if (idx >= 0) m_currentLayer = idx;
    recompositeProjection();
    markDirty();
    if (m_collabActive && !m_collabSuppressEmit) {
        QVector<KisNode *> movedPtrs;
        movedPtrs.append(node.data());
        for (KisNodeSP m : attachedMasks) movedPtrs.append(m.data());
        collabEmitLayerMoved(movedPtrs);
    }
    return true;
}

bool ReverieCore::addMaskToLayer(int layerIndex, int maskType)
{
    CollabLayerEdit edit(*this);
    if (layerIndex <= 0 || layerIndex >= m_layers.size()) return false;
    if (m_collabActive && !m_collabSuppressEmit) {
        if (maskType != MaskTypeTransparency || !collabCanModifyLayerProps(layerIndex)) {
            return false;
        }
    }
    KisImageSP image = m_document;
    if (!image) return false;
    KisNode *target = m_layers[layerIndex].node;
    if (!target) return false;

    const QString maskName = QString("蒙版 %1").arg(m_layers[layerIndex].name);

    if (maskType == MaskTypeTransparency) {
        // 原生 KisTransparencyMask (alpha8 单通道): 作为宿主的子节点挂载, Krita 原生
        // 投影经 KisLayer::applyMasks 自动调制宿主 alpha。空蒙版按 defaultPixel(白)
        // 读取为全透光, 无需铺全画布白底, 较 RGBA 蒙版省 4 倍内存且 KRA/PSD 往返保真。
        KisLayerSP hostLayer = dynamic_cast<KisLayer *>(target);
        if (!hostLayer) return false;
        // 宿主已有附属透明度蒙版时不再叠第二张, 直接切换为当前编辑目标
        for (KisNodeSP child = hostLayer->firstChild(); child; child = child->nextSibling()) {
            if (dynamic_cast<const KisTransparencyMask *>(child.data())) {
                const int existingIdx = indexOfNode(child.data());
                if (existingIdx >= 0) m_currentLayer = existingIdx;
                return true;
            }
        }
        KisTransparencyMaskSP tmask = new KisTransparencyMask(image, maskName);
        if (!tmask) return false;
        tmask->initSelection(hostLayer);
        pushUndoCommand(new KisImageLayerAddCommand(image, tmask, KisNodeSP(target), KisNodeSP()));
        recompositeProjection();
        syncLayersFromImage();
        const int maskIdx = indexOfNode(tmask.data());
        if (maskIdx >= 0) {
            m_currentLayer = maskIdx;
        }
        markDirty();
        if (m_collabActive && !m_collabSuppressEmit && maskIdx > 0) {
            collabEmitLayerOp(CollabLayerAddMask, maskIdx, maskName);
        }
        return true;
    }

    KisMaskSP mask;
    if (maskType == MaskTypeFilter) {
        const QString fName = QString("滤镜蒙版 %1").arg(m_layers[layerIndex].name);
        KisFilterMaskSP fmask = new KisFilterMask(image, fName);
        if (KisLayer *layer = dynamic_cast<KisLayer *>(target)) {
            fmask->initSelection(layer);
        }
        mask = fmask;
    } else if (maskType == MaskTypeTransform) {
        const QString tName = QString("变换蒙版 %1").arg(m_layers[layerIndex].name);
        KisTransformMaskSP txmask = new KisTransformMask(image, tName);
        mask = txmask;
    } else if (maskType == MaskTypeSelection) {
        const QString sName = QString("局部选区 %1").arg(m_layers[layerIndex].name);
        KisSelectionMaskSP smask = new KisSelectionMask(image);
        smask->setName(sName);
        if (m_selection) {
            smask->initSelection(m_selection, dynamic_cast<KisLayer *>(target));
        }
        mask = smask;
    }

    if (mask) {
        pushUndoCommand(new KisImageLayerAddCommand(image, mask, KisNodeSP(target), KisNodeSP()));
        recompositeProjection();
        syncLayersFromImage();
        const int maskIdx = indexOfNode(mask.data());
        if (maskIdx >= 0) {
            m_currentLayer = maskIdx;
        }
        markDirty();
        return true;
    }
    return false;
}

bool ReverieCore::removeMask(int layerIndex)
{
    CollabLayerEdit edit(*this);
    if (layerIndex <= 0 || layerIndex >= m_layers.size()) return false;
    if (m_liquifyTxnActive) {
        liquifyCancel();
    }
    KisImageSP image = m_document;
    if (!image) return false;
    KisNode *target = m_layers[layerIndex].node;
    if (!target || !target->parent()) return false;

    auto canRemoveResolvedMask = [&](int resolvedIdx) -> bool {
        if (resolvedIdx <= 0 || resolvedIdx >= m_layers.size()) return false;
        if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(resolvedIdx)) {
            return false;
        }
        return true;
    };

    // Case 1: The selected entry is directly the mask node (KisMask 或 KisPaintLayer 蒙版)
    const bool isPaintMask = reverie::layerProperty(&*target, "reverie_is_transparency_mask").toBool();
    if (dynamic_cast<KisMask *>(target) || isPaintMask) {
        if (!canRemoveResolvedMask(layerIndex)) return false;
        const QString maskUuid = m_layers[layerIndex].uuid;
        // 删除蒙版后切回宿主图层 (即 m_layers 中其前一个图层)
        const int pIdx = qMax(0, layerIndex - 1);
        pushUndoCommand(new KisImageLayerRemoveCommand(image, KisNodeSP(target)));
        recompositeProjection();
        syncLayersFromImage();
        if (pIdx < m_layers.size()) {
            m_currentLayer = pIdx;
        } else if (m_currentLayer >= m_layers.size()) {
            m_currentLayer = qMax(0, m_layers.size() - 1);
        }
        markDirty();
        if (m_collabActive && !m_collabSuppressEmit && !maskUuid.isEmpty()) {
            collabEmitLayerOp(CollabLayerRemoveMask, -1, maskUuid);
        }
        return true;
    }

    // Case 2: The selected entry is a host layer: 查找紧邻上方的 KisPaintLayer 蒙版或子 KisMask
    if (layerIndex + 1 < m_layers.size() &&
        m_layers[layerIndex + 1].nodeType == NodeTypeTransparencyMask &&
        m_layers[layerIndex + 1].node) {
        if (!canRemoveResolvedMask(layerIndex + 1)) return false;
        const QString maskUuid = m_layers[layerIndex + 1].uuid;
        KisNodeSP maskNode(m_layers[layerIndex + 1].node);
        if (!maskNode->parent()) return false;
        pushUndoCommand(new KisImageLayerRemoveCommand(image, maskNode));
        recompositeProjection();
        syncLayersFromImage();
        const int curIdx = indexOfNode(target);
        if (curIdx >= 0) {
            m_currentLayer = curIdx;
        }
        markDirty();
        if (m_collabActive && !m_collabSuppressEmit && !maskUuid.isEmpty()) {
            collabEmitLayerOp(CollabLayerRemoveMask, -1, maskUuid);
        }
        return true;
    }

    KisNodeSP child = target->firstChild();
    while (child) {
        if (dynamic_cast<KisMask *>(child.data()) || reverie::layerProperty(&*child, "reverie_is_transparency_mask").toBool()) {
            if (!child->parent()) return false;
            const int childIdx = indexOfNode(child.data());
            if (childIdx >= 0 && !canRemoveResolvedMask(childIdx)) return false;
            const QString maskUuid = (childIdx >= 0 && childIdx < m_layers.size()) ? m_layers[childIdx].uuid : QString();
            pushUndoCommand(new KisImageLayerRemoveCommand(image, child));
            recompositeProjection();
            syncLayersFromImage();
            const int pIdx = indexOfNode(target);
            if (pIdx >= 0) {
                m_currentLayer = pIdx;
            }
            markDirty();
            if (m_collabActive && !m_collabSuppressEmit && !maskUuid.isEmpty()) {
                collabEmitLayerOp(CollabLayerRemoveMask, -1, maskUuid);
            }
            return true;
        }
        child = child->nextSibling();
    }
    return false;
}

bool ReverieCore::invertMask(int layerIndex)
{
    if (layerIndex <= 0 || layerIndex >= m_layers.size()) return false;
    KisImageSP image = m_document;
    if (!image) return false;
    KisNode *target = m_layers[layerIndex].node;
    if (!target) return false;

    KisPaintDeviceSP dev;
    KisNode *maskNode = nullptr;
    int maskLayerIdx = -1;
    if (KisMask *mask = dynamic_cast<KisMask *>(target)) {
        dev = mask->paintDevice();
        maskNode = mask;
        maskLayerIdx = layerIndex;
    } else if (reverie::layerProperty(&*target, "reverie_is_transparency_mask").toBool()) {
        if (KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(target)) {
            dev = pl->paintDevice();
            maskNode = pl;
            maskLayerIdx = layerIndex;
        }
    } else if (layerIndex + 1 < m_layers.size() &&
               m_layers[layerIndex + 1].nodeType == NodeTypeTransparencyMask &&
               m_layers[layerIndex + 1].node) {
        dev = layerPaintDeviceFor(m_layers[layerIndex + 1]);
        maskNode = m_layers[layerIndex + 1].node;
        maskLayerIdx = layerIndex + 1;
    } else {
        // Check if target has a child mask
        KisNodeSP child = target->firstChild();
        while (child) {
            if (KisMask *m = dynamic_cast<KisMask *>(child.data())) {
                dev = m->paintDevice();
                maskNode = m;
                maskLayerIdx = indexOfNode(child.data());
                break;
            } else if (reverie::layerProperty(&*child, "reverie_is_transparency_mask").toBool()) {
                if (KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(child.data())) {
                    dev = pl->paintDevice();
                    maskNode = pl;
                    maskLayerIdx = indexOfNode(child.data());
                    break;
                }
            }
            child = child->nextSibling();
        }
    }
    if (!dev) return false;
    if (maskLayerIdx >= 0 && !collabCanEditLayerIndex(maskLayerIdx)) return false;

    const int pixelSize = int(dev->pixelSize());
    if (pixelSize != 1 && pixelSize != 4) return false;
    QRegion region(0, 0, image->width(), image->height());
    if (m_infiniteCanvas) {
        if (m_collabActive) {
            // Existing clients exchange pixel patches, not a new default value.
            // Include the host's out-of-frame tiles even if the mask is pristine.
            const int host = indexOfNode(maskHostNode(KisNodeSP(maskNode)).data());
            if (host > 0) {
                int end = host + 1;
                while (end < m_layers.size() && m_layers[end].depth > m_layers[host].depth) ++end;
                for (int i = host; i < end; ++i) {
                    if (m_layers[i].isGroup) continue;
                    if (auto source = layerPaintDeviceFor(m_layers[i])) region += source->region().toQRegion();
                }
            }
            region += dev->region().toQRegion();
        } else {
            region = dev->region().toQRegion();
        }
    }
    KisPaintDeviceSP collabBefore = (maskLayerIdx >= 0) ? collabSnapshotLayerBefore(maskLayerIdx) : KisPaintDeviceSP();
    KisTransaction txn(kundo2_i18n("Invert Mask"), dev);
    auto invert = [pixelSize](quint8 *bytes, int count) {
        if (pixelSize == 1) {
            for (int i = 0; i < count; ++i) bytes[i] = quint8(255 - bytes[i]);
        } else {
            for (int i = 0; i < count; ++i, bytes += 4) {
                for (int c = 0; c < 3; ++c) bytes[c] = quint8(255 - bytes[c]);
                bytes[3] = 255;
            }
        }
    };
    QVector<quint8> bytes;
    reverie::sparse::forEachBlock(region, [&](const QRect &r) {
        const int count = r.width() * r.height();
        bytes.resize(count * pixelSize);
        dev->readBytes(bytes.data(), r.x(), r.y(), r.width(), r.height());
        invert(bytes.data(), count);
        dev->writeBytes(bytes.constData(), r.x(), r.y(), r.width(), r.height());
    });
    // Only switch the implicit value once all reads of the old value are complete.
    if (!m_collabActive && (pixelSize == 1 || m_infiniteCanvas)) {
        KoColor def = dev->defaultPixel();
        invert(def.data(), 1);
        dev->setDefaultPixel(def);
    }
    dev->setDirty();
    if (maskNode) bumpLayerThumbGen(maskNode);
    finishPixelTransaction(txn);

    recompositeProjection();
    markDirty();
    if (collabBefore && maskLayerIdx >= 0) {
        collabRecordLayerPixelEdit(maskLayerIdx, collabBefore, region.boundingRect());
    }
    return true;
}

// Apply coverage only to existing content. A black default mask must also
// hide pixels in tiles where the mask itself has no allocated storage.
static void applyMaskBlocks(KisPaintDeviceSP layer, KisPaintDeviceSP mask, const QRegion &region)
{
    QVector<quint8> layerBytes, maskBytes;
    const int maskSize = int(mask->pixelSize());
    reverie::sparse::forEachBlock(region, [&](const QRect &r) {
        const int count = r.width() * r.height();
        layerBytes.resize(count * 4);
        maskBytes.resize(count * maskSize);
        layer->readBytes(layerBytes.data(), r.x(), r.y(), r.width(), r.height());
        mask->readBytes(maskBytes.data(), r.x(), r.y(), r.width(), r.height());
        if (maskSize == 4) {
            PixelAlpha::applyMaskModulation(layerBytes.data(), maskBytes.constData(), count);
        } else {
            PixelAlpha::applyMaskModulationA8(layerBytes.data(), maskBytes.constData(), count);
        }
        layer->writeBytes(layerBytes.constData(), r.x(), r.y(), r.width(), r.height());
    });
}

bool ReverieCore::applyMask(int layerIndex)
{
    CollabLayerEdit edit(*this);
    if (layerIndex <= 0 || layerIndex >= m_layers.size()) return false;
    if (m_liquifyTxnActive) {
        liquifyCancel();
    }
    KisImageSP image = m_document;
    if (!image) return false;
    KisNode *target = m_layers[layerIndex].node;
    if (!target) return false;

    KisNodeSP maskNode;
    KisLayerSP parentLayer;

    if (dynamic_cast<KisMask *>(target)) {
        maskNode = target;
        parentLayer = dynamic_cast<KisLayer *>(target->parent().data());
    } else if (reverie::layerProperty(&*target, "reverie_is_transparency_mask").toBool()) {
        maskNode = target;
        // 如果 target 是同级上方蒙版，宿主是其下方图层 (layerIndex - 1)
        if (layerIndex > 0) {
            parentLayer = dynamic_cast<KisLayer *>(m_layers[layerIndex - 1].node);
        }
        if (!parentLayer) {
            parentLayer = dynamic_cast<KisLayer *>(target->parent().data());
        }
    } else if (KisLayer *pl = dynamic_cast<KisLayer *>(target)) {
        parentLayer = pl;
        if (layerIndex + 1 < m_layers.size() &&
            m_layers[layerIndex + 1].nodeType == NodeTypeTransparencyMask &&
            m_layers[layerIndex + 1].node) {
            maskNode = m_layers[layerIndex + 1].node;
        } else {
            KisNodeSP child = target->firstChild();
            while (child) {
                if (reverie::layerProperty(&*child, "reverie_is_transparency_mask").toBool() || dynamic_cast<KisMask *>(child.data())) {
                    maskNode = child;
                    break;
                }
                child = child->nextSibling();
            }
        }
    }

    if (!maskNode || !parentLayer || !maskNode->parent()) return false;
    KisPaintLayer *paintLayer = dynamic_cast<KisPaintLayer *>(parentLayer.data());
    if (!paintLayer || reverie::vectorInk(paintLayer)) return false;

    KisPaintDeviceSP layerDev = paintLayer->paintDevice();
    KisPaintDeviceSP maskDev;
    if (KisPaintLayer *mpl = dynamic_cast<KisPaintLayer *>(maskNode.data())) {
        maskDev = mpl->paintDevice();
    } else if (KisMask *m = dynamic_cast<KisMask *>(maskNode.data())) {
        maskDev = m->paintDevice();
    }
    if (!layerDev || !maskDev) return false;

    if (layerDev->pixelSize() != 4 || (maskDev->pixelSize() != 1 && maskDev->pixelSize() != 4)) return false;
    const auto region = m_infiniteCanvas ? layerDev->region().toQRegion()
                                         : QRegion(0, 0, image->width(), image->height());
    const int hostIdx = indexOfNode(parentLayer.data());
    const int maskIdx = indexOfNode(maskNode.data());
    if (m_collabActive && (!collabCanEditLayerIndex(hostIdx) || (maskIdx >= 0 && !collabCanEditLayerIndex(maskIdx)))) {
        return false;
    }
    const QString maskUuid = (maskIdx >= 0 && maskIdx < m_layers.size()) ? m_layers[maskIdx].uuid : QString();
    KisPaintDeviceSP collabBefore = (hostIdx >= 0) ? collabSnapshotLayerBefore(hostIdx) : KisPaintDeviceSP();

    beginUndoMacro(QStringLiteral("应用蒙版"));

    KisTransaction txn(kundo2_i18n("Apply Mask"), layerDev);
    applyMaskBlocks(layerDev, maskDev, region);
    layerDev->setDirty();
    bumpLayerThumbGen(parentLayer.data());
    finishPixelTransaction(txn);

    pushUndoCommand(new KisImageLayerRemoveCommand(image, maskNode));
    endUndoMacro();

    recompositeProjection();
    syncLayersFromImage();
    const int newIdx = indexOfNode(parentLayer.data());
    if (newIdx >= 0) m_currentLayer = newIdx;
    markDirty();
    if (m_collabActive && !m_collabSuppressEmit) {
        if (newIdx >= 0 && collabBefore) {
            collabRecordLayerPixelEdit(newIdx, collabBefore, region.boundingRect());
        }
        if (!maskUuid.isEmpty()) {
            collabEmitLayerOp(CollabLayerRemove, -1, maskUuid);
        }
    }
    return true;
}

bool ReverieCore::rasterizeLayer(int index)
{
    CollabLayerEdit edit(*this);
    if (index <= 0 || index >= m_layers.size()) return false;
    KisImageSP image = m_document;
    if (!image) return false;
    KisNodeSP node(m_layers[index].node);
    if (!node) return false;

    if (m_collabActive && !m_collabSuppressEmit) {
        if (!collabCanDeleteLayer(index) || !collabIsNodeTypeSupported(m_layers[index].nodeType)) {
            return false;
        }
        if (m_layers[index].isGroup) {
            const int rootDepth = m_layers[index].depth;
            for (int k = index + 1; k < m_layers.size() && m_layers[k].depth > rootDepth; ++k) {
                if (!collabCanDeleteLayer(k) || !collabIsNodeTypeSupported(m_layers[k].nodeType)) {
                    return false;
                }
            }
        }
        KisNode *pNode = node->parent().data();
        if (pNode && pNode != image->rootLayer().data()) {
            const int pIdx = indexOfNode(pNode);
            if (pIdx >= 0 && !collabCanInsertIntoGroup(pIdx)) {
                return false;
            }
        }
    }

    if (isLayerStroke(index)) {
        return rasterizeLayerStroke(index);
    }

    if (m_layers[index].nodeType == NodeTypeVector) {
        if (!node->isEditable(false) || m_collabActive) return false;
        // The cache already holds the exact pixels. Keep the same node, including child masks.
        pushUndoCommand(makeVectorRasterizeCommand(node));
        syncLayersFromImage();
        markDirty();
        return true;
    }
    if (m_layers[index].nodeType == NodeTypeAdjustment) {
        if (hasVectorLayers()) return false;
        const int iw = image->width();
        const int ih = image->height();
        const QRect fullRect(0, 0, iw, ih);

        KisAdjustmentLayer *adj = dynamic_cast<KisAdjustmentLayer *>(node.data());
        KisFilterConfigurationSP config = adj ? adj->filter() : nullptr;
        const quint8 op = node->opacity();

        int type = 0;
        double p1 = 0.0, p2 = 0.0, p3 = 0.0, p4 = 0.0;
        QByteArray lut;
        if (config) {
            QVariant v;
            type = config->getProperty("reverieType", v) ? v.toInt() : 0;
            p1 = config->getProperty("p1", v) ? v.toDouble() : 0.0;
            p2 = config->getProperty("p2", v) ? v.toDouble() : 0.0;
            p3 = config->getProperty("p3", v) ? v.toDouble() : 0.0;
            p4 = config->getProperty("p4", v) ? v.toDouble() : 0.0;
            if (config->getProperty("lut", v)) {
                lut = v.toByteArray();
            }
        }

        // 栅格化滤镜图层: 保留下方各图层结构, 将同一作用域内受影响的可见内容图层
        // 分别永久烘焙上该滤镜效果(含不透明度), 然后移除滤镜图层本身
        KisNodeSP parent = node->parent() ? node->parent() : KisNodeSP(image->rootLayer());
        QVector<KisNodeSP> scopeSiblings;
        if (m_layers[index].clipped) {
            for (KisNodeSP cur = node->prevSibling(); cur; cur = cur->prevSibling()) {
                const int ci = indexOfNode(cur.data());
                if (ci <= 0 || ci >= m_layers.size()) break;
                scopeSiblings.append(cur);
                if (!m_layers[ci].clipped) break;
            }
        } else {
            KisNodeSP stopNode;
            if (parent.data() == image->rootLayer().data() && !m_layers.isEmpty() &&
                m_layers[0].node && m_layers[0].node->parent() == parent.data()) {
                stopNode = KisNodeSP(m_layers[0].node);
            }
            for (KisNodeSP cur = node->prevSibling(); cur && cur != stopNode; cur = cur->prevSibling()) {
                scopeSiblings.append(cur);
            }
        }

        QVector<KisPaintLayer *> targets;
        std::function<void(KisNodeSP)> collectTargets = [&](KisNodeSP n) {
            const int ti = indexOfNode(n.data());
            if (ti <= 0 || ti >= m_layers.size()) return;
            const LayerEntry &te = m_layers[ti];
            if (!te.visible || te.background || te.locked || te.nodeType == NodeTypeAdjustment) return;
            if (te.nodeType >= NodeTypeTransparencyMask && te.nodeType <= NodeTypeSelectionMask) return;
            if (te.isGroup) {
                for (KisNodeSP child = n->firstChild(); child; child = child->nextSibling()) {
                    collectTargets(child);
                }
                return;
            }
            if (KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(n.data())) {
                targets.append(pl);
            }
        };
        for (int s = scopeSiblings.size() - 1; s >= 0; --s) {
            collectTargets(scopeSiblings[s]);
        }

        const int margin = reverieFilterMargin(type);
        const bool fillsTransparent = (type == 8 && int(p2 + 0.5) != 2);

        beginUndoMacro(QStringLiteral("栅格化滤镜图层"));
        if (config && op > 0) {
            for (KisPaintLayer *pl : targets) {
                KisPaintDeviceSP dev = pl->paintDevice();
                if (!dev) continue;
                const QRect ext = dev->exactBounds().intersected(fullRect);
                if (ext.isEmpty()) continue;
                const QRect applyR = fillsTransparent
                    ? fullRect
                    : ext.adjusted(-margin, -margin, margin, margin).intersected(fullRect);
                if (applyR.isEmpty()) continue;

                KisTransaction txn(kundo2_i18n("Filter"), dev);
                QImage img(applyR.width(), applyR.height(), QImage::Format_ARGB32_Premultiplied);
                if (!img.isNull()) {
                    dev->readBytes(img.bits(), applyR.x(), applyR.y(), applyR.width(), applyR.height());
                    reverieApplyFilterWithOpacity(img, type, p1, p2, p3, p4, lut, op);
                    dev->writeBytes(img.constBits(), applyR.x(), applyR.y(), applyR.width(), applyR.height());
                    dev->setDirty(applyR);
                }
                if (KUndo2Command *cmd = txn.endAndTake()) {
                    pushUndoCommand(cmd);
                }
            }
        }
        pushUndoCommand(new KisImageLayerRemoveCommand(image, node));
        endUndoMacro();

        recompositeProjection();
        syncLayersFromImage();
        if (!m_layers.isEmpty()) {
            m_currentLayer = qBound(0, index - 1, m_layers.size() - 1);
        }
        markDirty();
        return true;
    }

    const QString removedUuid = m_layers[index].uuid;
    const bool wasClipped = m_layers[index].clipped;
    const bool wasAlphaInherited = m_layers[index].alphaInherited;
    const int wasColorLabel = m_layers[index].colorLabel;
    const bool wasVisible = m_layers[index].visible;
    const bool wasGroup = m_layers[index].isGroup;
    const QString newName = wasGroup
        ? m_layers[index].name
        : (m_layers[index].name + QStringLiteral(" (栅格化)"));
    KisPaintLayerSP paintLayer = new KisPaintLayer(image, newName, m_layers[index].node->opacity(), image->colorSpace());
    KisPaintDeviceSP dev;
    if (wasGroup) {
        int groupEnd = index + 1;
        const int rootDepth = m_layers[index].depth;
        while (groupEnd < m_layers.size() && m_layers[groupEnd].depth > rootDepth) {
            ++groupEnd;
        }
        if (m_infiniteCanvas) {
            // Composite the children's pixels independently of the group's
            // visibility and opacity. These stay on the replacement layer.
            const auto parts = infiniteLayerRegion(index + 1, groupEnd);
            dev = new KisPaintDevice(image->colorSpace());
            reverie::sparse::forEachBlock(parts, [&](const QRect &part) {
                compositeLayersRange(dev, index + 1, groupEnd, part);
            });
            for (int i = index + 1; i < groupEnd; ++i) {
                const auto &child = m_layers[i];
                if (child.depth != rootDepth + 1 || !child.visible ||
                    child.nodeType != NodeTypeTransparencyMask) continue;
                auto mask = layerPaintDeviceFor(child);
                if (!mask || (mask->pixelSize() != 1 && mask->pixelSize() != 4)) return false;
                applyMaskBlocks(dev, mask, parts);
                break;
            }
        } else if (hasSpecialCompositeLayer(index + 1, groupEnd)) {
            const QRect fullRect(0, 0, image->width(), image->height());
            KisPaintDeviceSP compDev(new KisPaintDevice(image->colorSpace()));
            compDev->clear(fullRect);
            compositeLayersRange(compDev, index + 1, groupEnd, fullRect);
            dev = compDev;
        }
    }
    if (!dev) {
        dev = layerPaintDeviceFor(m_layers[index]);
    }
    if (m_infiniteCanvas) {
        if (!dev) return false;
        const auto parts = dev->region().toQRegion();
        if (!parts.isEmpty()) reverie::sparse::copyToEmpty(dev, paintLayer->paintDevice(), parts);
    } else if (dev) {
        const QRect ext = dev->exactBounds();
        if (!ext.isEmpty()) {
            KisPainter::copyAreaOptimized(ext.topLeft(), dev, paintLayer->paintDevice(), ext);
            paintLayer->paintDevice()->setDirty(ext);
        }
    }
    paintLayer->setCompositeOpId(m_layers[index].node->compositeOpId());
    if (!wasVisible) paintLayer->setVisible(false);
    if (wasClipped) paintLayer->enableClippingLayer(true);
    if (wasAlphaInherited) paintLayer->disableAlphaChannel(true);
    if (wasColorLabel != 0) paintLayer->setColorLabelIndex(wasColorLabel);

    KisNodeSP parent = node->parent();
    KisNodeSP above = node->prevSibling();

    beginUndoMacro(wasGroup ? QStringLiteral("合并图层组") : QStringLiteral("栅格化图层"));
    pushUndoCommand(new KisImageLayerRemoveCommand(image, node));
    pushUndoCommand(new KisImageLayerAddCommand(image, paintLayer, parent, above));
    endUndoMacro();
    recompositeProjection();
    syncLayersFromImage();
    const int idx = indexOfNode(paintLayer.data());
    if (idx >= 0) m_currentLayer = idx;
    markDirty();
    if (m_collabActive && !m_collabSuppressEmit && idx > 0) {
        collabEmitLayerTreeAdded(idx);
        if (!removedUuid.isEmpty()) {
            collabEmitLayerOp(CollabLayerRemove, -1, removedUuid);
        }
    }
    return true;
}

bool ReverieCore::flattenGroup(int index)
{
    if (index <= 0 || index >= m_layers.size()) return false;
    if (!m_layers[index].isGroup) return false;
    return rasterizeLayer(index);
}

bool ReverieCore::setGroupPassThrough(int index, bool passThrough)
{
    if (index <= 0 || index >= m_layers.size()) return false;
    if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(index)) {
        return false;
    }
    KisGroupLayer *grp = dynamic_cast<KisGroupLayer *>(m_layers[index].node);
    if (!grp) return false;
    if (grp->passThroughMode() == passThrough) return true;
    // 穿透会改变整棵投影的合成结果 -> 交给命令顺带 refreshGraphAsync
    pushUndoCommand(new ReverieGroupPassThroughCommand(
        m_document, KisGroupLayerSP(grp), passThrough, kundo2_i18n("Pass Through")));
    recompositeProjection();
    markDirty();
    if (m_collabActive && !m_collabSuppressEmit) {
        collabEmitLayerOp(CollabLayerGroupPassThrough, index, QString(), 0.0, passThrough ? 1 : 0);
    }
    return true;
}

bool ReverieCore::groupPassThrough(int index) const
{
    if (index <= 0 || index >= m_layers.size()) return false;
    if (KisGroupLayer *grp = dynamic_cast<KisGroupLayer *>(m_layers[index].node)) {
        return grp->passThroughMode();
    }
    return false;
}

// ---- Solo mode (render-filter only) ----
// Closing solo / switching solo targets never touches any layer state: the
// document is exactly as it was, so there is nothing to restore
void ReverieCore::restoreSolo()
{
    m_soloedNode = nullptr;
    m_soloKeepNodes.clear();
    m_soloRawMode = false;
    invalidateSoloProjection();
    markDirty();
}

bool ReverieCore::soloRawMode() const
{
    return m_soloRawMode;
}

// Switch the soloed layer between its original look (常规) and the pure-color
// raw mode (取消所有效果): rendered with 100% opacity + Normal blend at
// composite time - the layer itself is never modified
void ReverieCore::toggleSoloRawMode()
{
    if (m_soloedNode) {
        m_soloRawMode = !m_soloRawMode;
        invalidateSoloProjection();
        // Force a full-frame recomposite (the raw switch affects every pixel
        // of the soloed layer, not just the current dirty region)
        markDirty();
    }
}

int ReverieCore::soloedIndex() const
{
    if (!m_soloedNode) {
        return -1;
    }
    for (int i = 0; i < m_layers.size(); ++i) {
        if (m_layers[i].node == m_soloedNode) {
            return i;
        }
    }
    return -1;
}

// Rebuild the keep set (soloed layer + ancestor groups + descendants +
// background) from the current m_layers, keyed by node so layer ops that
// rebuild m_layers cannot invalidate it
void ReverieCore::computeSoloKeep()
{
    invalidateSoloProjection();
    m_soloKeepNodes.clear();
    const int idx = soloedIndex();
    if (idx < 0) {
        return;
    }
    const int td = m_layers[idx].depth;
    m_soloKeepNodes.append(m_layers[idx].node);
    // Keep the background (index 0) visible: on mobile the white canvas is the
    // background layer, so hiding it turns the canvas into a transparent
    // checkerboard which reads as a broken render
    if (!m_layers.isEmpty() && m_layers[0].background) {
        m_soloKeepNodes.append(m_layers[0].node);
    }
    // Ancestors: nearest preceding entries with strictly decreasing depth
    int curDepth = td;
    for (int i = idx - 1; i >= 0 && curDepth > 0; --i) {
        if (m_layers[i].depth < curDepth) {
            m_soloKeepNodes.append(m_layers[i].node);
            curDepth = m_layers[i].depth;
        }
    }
    // Descendants: contiguous following entries with depth > td
    for (int i = idx + 1; i < m_layers.size() && m_layers[i].depth > td; ++i) {
        m_soloKeepNodes.append(m_layers[i].node);
    }
}

// Keep set as layer indices (used by the layer panel to gray out the rows
// that solo mode hides at render time)
QVector<int> ReverieCore::soloKeepIndices() const
{
    QVector<int> out;
    for (KisNode *n : m_soloKeepNodes) {
        for (int i = 0; i < m_layers.size(); ++i) {
            if (m_layers[i].node == n) {
                out.append(i);
                break;
            }
        }
    }
    return out;
}

void ReverieCore::soloLayer(int index)
{
    if (index < 0 || index >= m_layers.size()) {
        return;
    }
    if (m_layers[index].node == m_soloedNode) {
        // Tapping the soloed layer again closes solo mode
        restoreSolo();
        return;
    }
    // Solo another layer while one is active: switch the target
    restoreSolo();
    m_soloedNode = m_layers[index].node;
    m_soloRawMode = false;   // 默认常规：不改变目标层的效果
    computeSoloKeep();
    markDirty();
}

bool ReverieCore::layerSoloed(int index) const
{
    return index >= 0 && index < m_layers.size() && m_layers[index].node == m_soloedNode;
}

bool ReverieCore::soloActive() const
{
    return m_soloedNode != nullptr;
}

