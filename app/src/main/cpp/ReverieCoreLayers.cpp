/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

/* ============================================================
 * ReverieCoreLayers.cpp - Layer list management: add/remove/reorder, visibility, blend modes, groups, masks, locking
 * (part of the ReverieCore module split; shared helpers live in
 * ReverieCoreInternal.h, public API in ReverieCore.h)
 * ============================================================ */
#include "ReverieCoreInternal.h"
#include "ScopedImageBarrierLock.h"
#include "ReverieCoreLayerExtras.h"
#include "ReverieSparseLayers.h"
#include <QRegion>
#include "InfiniteEdit.h"
#include "RenderLockGate.h"
#include <kis_datamanager.h>
#include <functional>
#include <QSet>

int ReverieCore::indexOfNode(KisNode *node) const
{
    for (int i = 0; i < m_layers.size(); ++i) {
        if (m_layers[i].node == node) {
            return i;
        }
    }
    return -1;
}

bool ReverieCore::isLayerEditable(int index) const
{
    if (index < 0 || index >= m_layers.size()) {
        return false;
    }
    const auto &e = m_layers[index];
    return !(e.isGroup || e.background || e.locked || e.nodeType == NodeTypeAdjustment ||
             e.nodeType == NodeTypeVector);
}

KisPaintDeviceSP ReverieCore::layerPaintDeviceFor(const LayerEntry &entry) const
{
    if (!entry.node || entry.nodeType == NodeTypeAdjustment) {
        return nullptr;
    }
    if (KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(entry.node)) {
        return pl->paintDevice();
    }
    if (dynamic_cast<KisAdjustmentLayer *>(entry.node)) {
        return nullptr;
    }
    if (KisMask *m = dynamic_cast<KisMask *>(entry.node)) {
        return m->paintDevice();
    }
    if (KisLayer *l = dynamic_cast<KisLayer *>(entry.node)) {
        return l->projection();
    }
    return nullptr;
}


// KisImageChangeVisibilityCommand is not exported from libkritaimage (no
// KRITAIMAGE_EXPORT on its header), so provide a small local command with
// identical semantics: redo()/undo() flip the node's visibility and the
// caller marks the projection dirty.

static QString defaultPaintLayerName(const QVector<ReverieCore::LayerEntry> &layers)
{
    int n = 1;
    for (const auto &e : layers) {
        // parse trailing number of "颜料图层 N"
        const int sp = e.name.lastIndexOf(QLatin1Char(' '));
        if (sp >= 0) {
            bool ok = false;
            const int num = e.name.mid(sp + 1).toInt(&ok);
            if (ok) {
                n = qMax(n, num + 1);
            }
        }
    }
    return QStringLiteral("颜料图层 %1").arg(n);
}


void currentInsertPosition(const QVector<ReverieCore::LayerEntry> &layers, int current,
                           KisNodeSP &above, KisNodeSP &parent, KisImageSP image,
                           ReverieCore::GroupInsertion insertion)
{
    if (current >= 0 && current < int(layers.size())) {
        const auto &e = layers[current];
        if (e.node) {
            // 排队期间索引和选中层都可能变化。只对点击时的组应用折叠状态。
            const bool selectedGroup = insertion.groupId == reinterpret_cast<quintptr>(e.node);
            if (e.isGroup && !(selectedGroup && insertion.aboveGroup)) {
                parent = KisNodeSP(e.node);
                // 图层面板自上而下显示, 最后一个孩子紧挨展开的组标题。
                above = selectedGroup ? parent->lastChild() : KisNodeSP();
                return;
            }
            above = KisNodeSP(e.node);
            // 蒙版绑定保护: 若当前节点紧邻附着蒙版，新图层必须插入在所有附属蒙版上方
            while (above->nextSibling() && (reverie::layerProperty(&*above->nextSibling(), "reverie_is_transparency_mask").toBool() || dynamic_cast<KisMask *>(above->nextSibling().data()))) {
                above = above->nextSibling();
            }
            parent = above->parent();
            if (parent) {
                return;
            }
        }
    }
    above = KisNodeSP();
    parent = image ? KisNodeSP(image->rootLayer()) : KisNodeSP();
}

void applyAutoClipIfBetweenClipped(KisNodeSP newNode, const KisNodeSP &above)
{
    if (!newNode || !above) {
        return;
    }
    KisNodeSP nextSib = above->nextSibling();
    // 跳过附着在 above 上的蒙版节点, 检查其上方真正的同级图层是否处于剪切蒙版状态
    while (nextSib && (reverie::layerProperty(&*nextSib, "reverie_is_transparency_mask").toBool()
                       || dynamic_cast<KisMask *>(nextSib.data()))) {
        nextSib = nextSib->nextSibling();
    }
    if (!nextSib) {
        return;
    }
    const KisLayer *nextLayer = dynamic_cast<const KisLayer *>(nextSib.data());
    if (!nextLayer || !nextLayer->clippingEnabled()) {
        return;
    }
    if (KisLayer *newLayer = dynamic_cast<KisLayer *>(newNode.data())) {
        newLayer->enableClippingLayer(true);
    }
}

void ReverieCore::collabAdjustProtectedInsertPosition(KisImageSP image,
                                                      KisNodeSP &parent,
                                                      KisNodeSP &above) const
{
    if (!image || !m_collabActive || !parent) return;
    KisNodeSP root(image->rootLayer());
    if (parent == root) return;
    const int pIdx = indexOfNode(parent.data());
    if (pIdx >= 0 && !collabCanInsertIntoGroup(pIdx)) {
        parent = root;
        above = root ? root->lastChild() : KisNodeSP();
    }
}

void ReverieCore::collabSyncAddedLayerPlacement(int idx, int addOpKind,
                                                const QString &layerName, int extraInt)
{
    if (idx <= 0) return;
    collabEmitLayerOp(addOpKind, idx, layerName, 0.0, extraInt);
    if (idx - 1 >= 0 && idx < m_layers.size() &&
        (m_layers[idx].depth < m_layers[idx - 1].depth ||
         (m_layers[idx - 1].isGroup && m_layers[idx].depth <= m_layers[idx - 1].depth)) &&
        m_layers[idx].node) {
        collabEmitLayerMoved({m_layers[idx].node});
    }
    if (idx < m_layers.size() && layerClipped(idx)) {
        collabEmitLayerOp(CollabLayerClipped, idx, QString(), 0.0, 1);
    }
}

int ReverieCore::addLayer(const QString &name)
{
    CollabLayerEdit edit(*this);
    KisImageSP image = m_document;
    if (!image) {
        return -1;
    }
    if (!m_previewTransactions.isEmpty() || m_previewTransaction) {
        cancelTransformPreview();
    }
    const KoColorSpace *cs = image->colorSpace();
    QString layerName = name.isEmpty() ? defaultPaintLayerName(m_layers) : name;

    // Ensure unique name to prevent duplicate layer name crashes in UI
    QSet<QString> existingNames;
    for (const LayerEntry &l : m_layers) {
        existingNames.insert(l.name);
    }
    if (existingNames.contains(layerName)) {
        int n = 2;
        while (existingNames.contains(layerName + QStringLiteral(" ") + QString::number(n))) {
            n++;
        }
        layerName = layerName + QStringLiteral(" ") + QString::number(n);
    }

    KisPaintLayerSP newLayer = new KisPaintLayer(image, layerName, 255, cs);
    if (!newLayer) {
        return -1;
    }

    // Insert directly above the current layer (inside its group if any)
    KisNodeSP above;
    KisNodeSP parent;
    currentInsertPosition(m_layers, m_currentLayer, above, parent, image);
    if (!parent) {
        parent = KisNodeSP(image->rootLayer());
    }
    if (m_collabActive && !m_collabSuppressEmit) {
        collabAdjustProtectedInsertPosition(image, parent, above);
    }
    if (!parent) {
        return -1;
    }

    applyAutoClipIfBetweenClipped(newLayer, above);

    // Krita-native undo: push a layer-add command through the undo adapter.
    // KUndo2Stack::push executes redo() (which performs the addNode).
    pushUndoCommand(new KisImageLayerAddCommand(image, newLayer, parent, above));
    recompositeProjection();
    syncLayersFromImage();
    const int idx = indexOfNode(newLayer.data());
    if (idx < 0) {
        return -1;
    }
    m_currentLayer = idx;
    markDirty();
    if (m_collabActive && !m_collabSuppressEmit) {
        collabSyncAddedLayerPlacement(idx, CollabLayerAddPaint, layerName);
    }
    return m_currentLayer;
}

int ReverieCore::addGroupLayer(const QString &name)
{
    CollabLayerEdit edit(*this);
    KisImageSP image = m_document;
    if (!image) {
        return -1;
    }
    QString groupName = name.isEmpty() ? QStringLiteral("图层组") : name;
    QSet<QString> existingGroupNames;
    for (const LayerEntry &l : m_layers) {
        existingGroupNames.insert(l.name);
    }
    if (existingGroupNames.contains(groupName)) {
        int n = 2;
        while (existingGroupNames.contains(groupName + QStringLiteral(" ") + QString::number(n))) {
            n++;
        }
        groupName = groupName + QStringLiteral(" ") + QString::number(n);
    }
    KisGroupLayerSP group = new KisGroupLayer(image, groupName, 255, image->colorSpace());
    if (!group) {
        return -1;
    }
    KisNodeSP above;
    KisNodeSP parent;
    currentInsertPosition(m_layers, m_currentLayer, above, parent, image);
    if (!parent) {
        parent = KisNodeSP(image->rootLayer());
    }
    if (m_collabActive && !m_collabSuppressEmit) {
        collabAdjustProtectedInsertPosition(image, parent, above);
    }
    if (!parent) {
        return -1;
    }
    applyAutoClipIfBetweenClipped(group, above);
    pushUndoCommand(new KisImageLayerAddCommand(image, group, parent, above));
    recompositeProjection();
    syncLayersFromImage();
    const int idx = indexOfNode(group.data());
    if (idx < 0) {
        return -1;
    }
    m_currentLayer = idx;
    markDirty();
    if (m_collabActive && !m_collabSuppressEmit) {
        collabSyncAddedLayerPlacement(idx, CollabLayerAddGroup, groupName);
    }
    return m_currentLayer;
}

bool ReverieCore::addLayerWithType(const QString &name, int type, quint32 fillColor, GroupInsertion insertion)
{
    CollabLayerEdit edit(*this);
    KisImageSP image = m_document;
    if (!image) {
        return false;
    }
    if (m_collabActive && !m_collabSuppressEmit &&
        type != LayerTypePaint && type != LayerTypeGroup && type != LayerTypeFill) {
        return false;
    }
    if (!m_previewTransactions.isEmpty() || m_previewTransaction) {
        cancelTransformPreview();
    }
    const int count = m_layers.size();
    QString finalName = name;
    if (finalName.isEmpty()) {
        switch (type) {
        case LayerTypePaint: finalName = QString("颜料图层 %1").arg(count); break;
        case LayerTypeGroup: finalName = QString("图层组 %1").arg(count); break;
        case LayerTypeFill: finalName = QString("填充图层 %1").arg(count); break;
        case LayerTypeAdjustment: finalName = QString("调整图层 %1").arg(count); break;
        case LayerTypeVector: finalName = QString("矢量图层 %1").arg(count); break;
        case LayerTypeClone: finalName = QString("克隆图层 %1").arg(count); break;
        case LayerTypeStroke: finalName = QString("描边图层 %1").arg(count); break;
        default: finalName = QString("图层 %1").arg(count); break;
        }
    }
    QSet<QString> existingTypeNames;
    for (const LayerEntry &l : m_layers) {
        existingTypeNames.insert(l.name);
    }
    if (existingTypeNames.contains(finalName)) {
        int n = 2;
        while (existingTypeNames.contains(finalName + QStringLiteral(" ") + QString::number(n))) {
            n++;
        }
        finalName = finalName + QStringLiteral(" ") + QString::number(n);
    }

    KisNodeSP above;
    KisNodeSP parent;
    currentInsertPosition(m_layers, m_currentLayer, above, parent, image, insertion);
    if (!parent) {
        parent = KisNodeSP(image->rootLayer());
    }
    if (m_collabActive && !m_collabSuppressEmit) {
        collabAdjustProtectedInsertPosition(image, parent, above);
    }
    if (!parent) {
        return false;
    }

    KisNodeSP newNode;
    if (type == LayerTypeGroup) {
        newNode = new KisGroupLayer(image, finalName, 255, image->colorSpace());
    } else if (type == LayerTypeClone) {
        const int selIdx = qBound(0, m_currentLayer, m_layers.size() - 1);
        KisLayerSP srcLayer = dynamic_cast<KisLayer *>(m_layers[selIdx].node);
        if (srcLayer) {
            newNode = new KisCloneLayer(srcLayer, image, finalName, 255);
        } else {
            newNode = new KisPaintLayer(image, finalName, 255, image->colorSpace());
        }
    } else if (type == LayerTypeStroke) {
        const KoColorSpace *cs = image->colorSpace();
        KisPaintLayerSP paintLayer = new KisPaintLayer(image, finalName, 255, cs);
        newNode = paintLayer;
    } else {
        const KoColorSpace *cs = image->colorSpace();
        KisPaintLayerSP paintLayer = new KisPaintLayer(image, finalName, 255, cs);
        if (type == LayerTypeVector) {
            reverie::setVectorInk(paintLayer.data(), std::make_shared<reverie::ink::Drawing>());
            newNode = paintLayer;
        } else if (type == LayerTypeFill) {
            // 保留预填色颜料层实现，用显式标记区分类型，不能依赖可编辑名称
            reverie::setLayerProperty(&*paintLayer, "reverie_is_fill", true);
            reverie::setLayerProperty(&*paintLayer, "reverie_fill_color", (quint32)fillColor);
            QColor qc = QColor::fromRgba(fillColor);
            paintLayer->original()->fill(QRect(0, 0, image->width(), image->height()), KoColor(qc, cs));
            paintLayer->original()->setDirty();
            newNode = paintLayer;
        } else if (type == LayerTypeAdjustment) {
            // 兼容旧录制/旧入口: 建中性 reverie-f0 配置的真调整层
            // (带参创建走 createAdjustmentLayer); 注册表不可用时回退旧伪实现
            if (KisFilterConfigurationSP cfg = reverieMakeConfig(0, 0.0, 0.0, 0.0, 0.0, QByteArray())) {
                newNode = new KisAdjustmentLayer(image, finalName, cfg, nullptr);
            } else {
                paintLayer->setCompositeOpId(QStringLiteral("overlay"));
                newNode = paintLayer;
            }
        } else {
            newNode = paintLayer;
        }
    }

    applyAutoClipIfBetweenClipped(newNode, above);
    pushUndoCommand(new KisImageLayerAddCommand(image, newNode, parent, above));
    recompositeProjection();
    syncLayersFromImage();
    const int idx = indexOfNode(newNode.data());
    if (idx >= 0) {
        m_currentLayer = idx;
        if (type == LayerTypeStroke) {
            m_layers[idx].isStrokeLayer = true;
            m_layers[idx].nodeType = NodeTypeStroke;
            m_layers[idx].strokeSize = 6;
            m_layers[idx].strokeColor = 0xFF000000;
            m_layers[idx].strokePosition = 0;
            m_layers[idx].strokeOpacity = 100;
            if (newNode) {
                reverie::setLayerProperty(&*newNode, "reverie_is_stroke", true);
                reverie::setLayerProperty(&*newNode, "reverie_stroke_size", 6);
                reverie::setLayerProperty(&*newNode, "reverie_stroke_color", 0xFF000000u);
                reverie::setLayerProperty(&*newNode, "reverie_stroke_pos", 0);
                reverie::setLayerProperty(&*newNode, "reverie_stroke_opacity", 100);
            }
        }
        if (m_collabActive && !m_collabSuppressEmit) {
            if (type == LayerTypeGroup) {
                collabSyncAddedLayerPlacement(idx, CollabLayerAddGroup, finalName);
            } else if (type == LayerTypeFill) {
                collabSyncAddedLayerPlacement(idx, CollabLayerAddFill, finalName, static_cast<int>(fillColor));
            } else {
                collabSyncAddedLayerPlacement(idx, CollabLayerAddPaint, finalName);
            }
        }
    }
    markDirty();
    return idx >= 0;
}

int ReverieCore::copyLayer(int index)
{
    CollabLayerEdit edit(*this);
    if (index <= 0 || index >= m_layers.size()) {
        return -1;  // background cannot be copied
    }
    if (m_collabActive && !m_collabSuppressEmit && !collabCanCopySubtree(index)) {
        return -1;
    }
    LayerEntry &src = m_layers[index];
    if (!src.node) return -1;
    KisImageSP image = m_document;
    if (!image) return -1;

    // 关键1: 等待正在进行的渲染或重投影完成, 避免 clone 瓦片时并发冲突
    // 图像被撤销宏锁住 (对称笔画进行中) 时不等: 锁住的调度器排不空, waitForDone 会卡死;
    // 锁住期间也没有 worker 在跑, 不存在要等的并发写者 (见 RenderLockGate.h)。
    if (reverie::mayWaitForImage(image->locked())) {
        image->waitForDone();
    }

    KisNodeSP cloned = src.node->clone();
    if (!cloned) return -1;
    cloned->setImage(image);
    // 附加属性 (NodeExtra) 不随 KisNode::clone() 复制, 按节点结构显式搬过去 (含各级子层)
    reverie::copyLayerProperties(src.node, cloned.data());

    // 关键2: 计算全局唯一的副本名称, 避免连续复制时重名造成索引错乱
    QSet<QString> existingNames;
    for (const LayerEntry &l : m_layers) {
        existingNames.insert(l.name);
    }
    QString candidateName = src.name + QStringLiteral(" 副本");
    if (existingNames.contains(candidateName)) {
        int copySeq = 2;
        while (existingNames.contains(src.name + QStringLiteral(" 副本 ") + QString::number(copySeq))) {
            copySeq++;
        }
        candidateName = src.name + QStringLiteral(" 副本 ") + QString::number(copySeq);
    }
    cloned->setName(candidateName);

    const bool wasStroke = src.isStrokeLayer || src.nodeType == NodeTypeStroke;
    const int sSize = src.strokeSize;
    const quint32 sCol = src.strokeColor;
    const int sPos = src.strokePosition;
    const int sOp = src.strokeOpacity;

    KisNodeSP above = KisNodeSP(src.node);
    KisNodeSP parent = above ? above->parent() : KisNodeSP(image->rootLayer());

    // 检查并收集父图层紧邻附属的所有蒙版
    QVector<KisNodeSP> attachedMasks;
    KisNodeSP checkNode = src.node ? src.node->nextSibling() : KisNodeSP();
    while (checkNode && (reverie::layerProperty(&*checkNode, "reverie_is_transparency_mask").toBool() || dynamic_cast<KisMask *>(checkNode.data()))) {
        attachedMasks.append(checkNode);
        checkNode = checkNode->nextSibling();
    }
    if (!attachedMasks.isEmpty()) {
        above = attachedMasks.last();
    }

    QVector<KisNodeSP> clonedMasks;
    for (KisNodeSP srcMask : attachedMasks) {
        KisNodeSP cMask = srcMask->clone();
        if (cMask) {
            cMask->setImage(image);
            if (reverie::layerProperty(&*srcMask, "reverie_is_transparency_mask").toBool()) {
                reverie::setLayerProperty(&*cMask, "reverie_is_transparency_mask", true);
            }
            cMask->setName(QString("%1 %2").arg(srcMask->name().contains("选区") ? "局部选区" : "蒙版").arg(candidateName));
            clonedMasks.append(cMask);
        }
    }

    if (!clonedMasks.isEmpty()) {
        beginUndoMacro(QStringLiteral("Copy Layer with Masks"));
        pushUndoCommand(new KisImageLayerAddCommand(image, cloned, parent, above));
        KisNodeSP prevMaskNode = cloned;
        for (KisNodeSP cMask : clonedMasks) {
            pushUndoCommand(new KisImageLayerAddCommand(image, cMask, parent, prevMaskNode));
            prevMaskNode = cMask;
        }
        endUndoMacro();
    } else {
        pushUndoCommand(new KisImageLayerAddCommand(image, cloned, parent, above));
    }
    recompositeProjection();
    syncLayersFromImage();
    const int idx = indexOfNode(cloned.data());
    if (idx >= 0) {
        m_currentLayer = idx;
        if (wasStroke) {
            m_layers[idx].isStrokeLayer = true;
            m_layers[idx].nodeType = NodeTypeStroke;
            m_layers[idx].strokeSize = sSize;
            m_layers[idx].strokeColor = sCol;
            m_layers[idx].strokePosition = sPos;
            m_layers[idx].strokeOpacity = sOp;
            if (cloned) {
                reverie::setLayerProperty(&*cloned, "reverie_is_stroke", true);
                reverie::setLayerProperty(&*cloned, "reverie_stroke_size", sSize);
                reverie::setLayerProperty(&*cloned, "reverie_stroke_color", sCol);
                reverie::setLayerProperty(&*cloned, "reverie_stroke_pos", sPos);
                reverie::setLayerProperty(&*cloned, "reverie_stroke_opacity", sOp);
            }
        }
        if (m_collabActive && !m_collabSuppressEmit) {
            collabEmitLayerTreeAdded(idx);
        }
    }
    markDirty();
    return m_currentLayer;
}

int ReverieCore::copySelectionToNewLayer(bool cut)
{
    CollabLayerEdit edit(*this);
    KisImageSP image = m_document;
    if (!image) return -1;
    if (!hasSelection()) return -1;
    if (m_currentLayer < 0 || m_currentLayer >= m_layers.size()) return -1;
    if (cut && !collabCanEditLayerIndex(m_currentLayer)) return -1;

    const int srcLayerIdx = m_currentLayer;
    LayerEntry &src = m_layers[srcLayerIdx];
    KisPaintDeviceSP srcDev = layerPaintDeviceFor(src);
    if (!srcDev) return -1;

    const QRect canvasRect = paintingBounds();
    QRect selBounds = m_selection->selectedExactRect().intersected(canvasRect);
    if (selBounds.isEmpty() || !selBounds.isValid()) return -1;

    const KoColorSpace *cs = image->colorSpace();
    QString newName = QStringLiteral("选区 ") + QString::number(m_layers.size());
    KisPaintLayerSP newLayer = new KisPaintLayer(image, newName, 255, cs);
    if (!newLayer) return -1;

    KisPaintDeviceSP dstDev = newLayer->paintDevice();
    if (!dstDev) return -1;

    KUndo2Command *vectorCut = nullptr;
    if (src.nodeType == NodeTypeVector) {
        if (m_collabActive) return -1;
        bool ok = false;
        vectorCut = makeVectorSelectionCommand(KisNodeSP(src.node), newLayer, m_selection, canvasRect, cut, ok);
        if (!ok) return -1;
        if (cut) bumpLayerThumbGen(src.node);
    } else {
        KisPainter p(dstDev);
        reverie::edit::blit(p, srcDev, selBounds, m_infiniteCanvas, m_selection);
        p.end();
        if (m_infiniteCanvas && dstDev->exactBounds().isEmpty()) return -1;
        dstDev->setDirty(selBounds);
    }

    KisPaintDeviceSP cutCollabBefore = cut ? collabSnapshotLayerBefore(srcLayerIdx) : KisPaintDeviceSP();
    KisNodeSP sourceNode = src.node;
    if (cut && !vectorCut) {
        invalidateRedoState("cut-selection");
        KisTransaction *cutTxn = new KisTransaction(kundo2_i18n("Cut Selection"), srcDev, nullptr, -1, nullptr);
        reverie::edit::erase(srcDev, m_selection, m_infiniteCanvas);
        srcDev->setDirty(selBounds);
        pushUndoCommand(cutTxn->endAndTake());
        delete cutTxn;
    }

    KisNodeSP above;
    KisNodeSP parent;
    currentInsertPosition(m_layers, m_currentLayer, above, parent, image);
    applyAutoClipIfBetweenClipped(newLayer, above);
    auto *add = new KisImageLayerAddCommand(image, newLayer, parent, above);
    if (vectorCut) pushUndoCommand(new ReverieCompositeCommand(kundo2_i18n("Cut Selection"), {vectorCut, add}));
    else pushUndoCommand(add);

    // 图像被撤销宏锁住 (对称笔画进行中) 时不等: 锁住的调度器排不空, waitForDone 会卡死;
    // 锁住期间也没有 worker 在跑, 不存在要等的并发写者 (见 RenderLockGate.h)。
    if (reverie::mayWaitForImage(image->locked())) {
        image->waitForDone();
    }
    recompositeProjection();
    syncLayersFromImage();

    const int idx = indexOfNode(newLayer.data());
    if (idx >= 0) {
        m_currentLayer = idx;
    }
    if (m_collabActive && !m_collabSuppressEmit) {
        if (cut && cutCollabBefore) {
            const int updatedSrcIdx = indexOfNode(sourceNode.data());
            const int cutIdx = (updatedSrcIdx >= 0) ? updatedSrcIdx : srcLayerIdx;
            collabRecordLayerPixelEdit(cutIdx, cutCollabBefore, selBounds, true);
        }
        if (idx >= 0) {
            collabSyncAddedLayerPlacement(idx, CollabLayerAddPaint, newName);
            collabEmitLayerPixelsInitial(idx);
        }
    }
    markDirty();
    return m_currentLayer;
}

int ReverieCore::canvasClipboardCapabilities() const
{
    if (!m_document) return 0;
    int flags = m_canvasClipboard ? 4 : 0;
    if (m_currentLayer < 0 || m_currentLayer >= m_layers.size()) return flags;
    const LayerEntry &src = m_layers[m_currentLayer];
    auto *layer = dynamic_cast<KisPaintLayer *>(src.node);
    if (!layer || src.isStrokeLayer) return flags;
    const auto dev = layer->paintDevice();
    if (!dev) return flags;
    QRect bounds = dev->exactBounds().intersected(paintingBounds());
    if (hasSelection()) bounds = bounds.intersected(m_selection->selectedExactRect());
    if (bounds.isEmpty()) return flags;
    flags |= 1;
    bool locked = src.background || src.locked || layer->alphaLocked();
    for (KisNodeSP n = layer->parent(); n; n = n->parent()) locked |= n->userLocked();
    if (!locked) flags |= 2;
    return flags;
}

bool ReverieCore::copyCanvasToClipboard(bool cut)
{
    if (!(canvasClipboardCapabilities() & (cut ? 2 : 1))) return false;
    if (cut && !collabCanEditLayerIndex(m_currentLayer)) return false;
    KisPaintDeviceSP srcDev = dynamic_cast<KisPaintLayer *>(m_layers[m_currentLayer].node)->paintDevice();
    QRect bounds = srcDev->exactBounds().intersected(paintingBounds());
    const KisSelectionSP selection = hasSelection() ? m_selection : KisSelectionSP();
    if (selection) bounds = bounds.intersected(selection->selectedExactRect());
    KisPaintDeviceSP copied = new KisPaintDevice(srcDev->colorSpace());
    KisPainter painter(copied);
    reverie::edit::blit(painter, srcDev, bounds, m_infiniteCanvas, selection);
    painter.end();
    // Do not replace a valid clipboard or cut pixels on an empty selection.
    if (copied->exactBounds().isEmpty()) return false;
    if (cut && m_layers[m_currentLayer].nodeType == NodeTypeVector) {
        if (m_collabActive) return false;
        auto *node = m_layers[m_currentLayer].node;
        bool ok = false;
        auto *command = makeVectorSelectionCommand(KisNodeSP(node), {}, selection, paintingBounds(), true, ok);
        if (!ok || !command) return false;
        pushUndoCommand(command);
        bumpLayerThumbGen(node);
        markDirty(bounds);
    } else if (cut) {
        KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(m_currentLayer);
        KisTransaction txn(kundo2_i18n("Cut"), srcDev);
        if (selection) reverie::edit::erase(srcDev, selection, m_infiniteCanvas);
        else if (m_infiniteCanvas) srcDev->clear();
        else srcDev->clear(bounds);
        srcDev->setDirty(bounds);
        pushUndoCommand(txn.endAndTake());
        recompositeProjection();
        markDirty();
        collabRecordLayerPixelEdit(m_currentLayer, collabBefore, bounds, true);
    }
    m_canvasClipboard = copied;
    return true;
}

int ReverieCore::pasteCanvasClipboard()
{
    CollabLayerEdit edit(*this);
    if (!m_document || !m_canvasClipboard) return -1;
    const QRect bounds = m_canvasClipboard->exactBounds().intersected(paintingBounds());
    if (bounds.isEmpty()) return -1;
    KisPaintLayerSP layer = new KisPaintLayer(m_document, QStringLiteral("Pasted"), 255, m_document->colorSpace());
    KisPainter painter(layer->paintDevice());
    // Clipboard pixels already contain the selection alpha. Do not mask them a second time.
    reverie::edit::blit(painter, m_canvasClipboard, bounds, m_infiniteCanvas);
    painter.end();
    layer->paintDevice()->setDirty(bounds);
    // Paste at root level so a locked/hidden group cannot trap the new editable layer.
    pushUndoCommand(new KisImageLayerAddCommand(m_document, layer, m_document->rootLayer(),
                                                 m_document->rootLayer()->lastChild()));
    // 图像被撤销宏锁住 (对称笔画进行中) 时不等: 锁住的调度器排不空, waitForDone 会卡死;
    // 锁住期间也没有 worker 在跑, 不存在要等的并发写者 (见 RenderLockGate.h)。
    if (reverie::mayWaitForImage(m_document->locked())) {
        m_document->waitForDone();
    }
    recompositeProjection();
    syncLayersFromImage();
    const int index = indexOfNode(layer.data());
    if (index < 0) return -1;
    m_currentLayer = index;
    markDirty();
    if (m_collabActive && !m_collabSuppressEmit) {
        collabEmitLayerTreeAdded(index);
    }
    return index;
}

int ReverieCore::stampVisibleLayers()
{
    CollabLayerEdit edit(*this);
    KisImageSP image = m_document;
    if (!image) {
        return -1;
    }
    KisPaintLayerSP nl = new KisPaintLayer(image, QStringLiteral("盖印可见图层"), 255, image->colorSpace());
    if (!nl) {
        return -1;
    }
    if (m_infiniteCanvas) {
        // Infinite paper is a projection colour. Baking it into individual
        // tiles would leave opaque rectangles when the stamp is moved.
        const auto region = infiniteLayerRegion(1, m_layers.size());
        reverie::sparse::forEachBlock(region, [&](const QRect &part) {
            compositeLayersRange(nl->original(), 1, m_layers.size(), part);
        });
        nl->original()->purgeDefaultPixels();
        if (!region.isEmpty()) nl->original()->setDirty(QVector<QRect>(region.begin(), region.end()));
    } else {
        const QRect bounds(0, 0, image->width(), image->height());
        KisPaintDeviceSP proj = mergedProjectionDevice(bounds, /*refreshNative=*/true);
        if (!proj) return -1;
        nl->original()->makeCloneFrom(proj, bounds);
        nl->original()->setDirty(bounds);
    }

    KisNodeSP above;
    KisNodeSP parent;
    currentInsertPosition(m_layers, m_currentLayer, above, parent, image);
    if (!parent) {
        parent = KisNodeSP(image->rootLayer());
    }
    if (m_collabActive && !m_collabSuppressEmit) {
        collabAdjustProtectedInsertPosition(image, parent, above);
    }
    applyAutoClipIfBetweenClipped(nl, above);
    pushUndoCommand(new KisImageLayerAddCommand(image, nl, parent, above));
    recompositeProjection();
    syncLayersFromImage();
    const int idx = indexOfNode(nl.data());
    if (idx < 0) {
        return -1;
    }
    m_currentLayer = idx;
    markDirty();
    if (m_collabActive && !m_collabSuppressEmit) {
        collabEmitLayerTreeAdded(idx);
    }
    return m_currentLayer;
}

void ReverieCore::removeLayer(int index)
{
    CollabLayerEdit edit(*this);
    if (index <= 0 || index >= m_layers.size()) {
        return;  // background (0) is protected
    }
    if (m_liquifyTxnActive) {
        liquifyCancel();
    }
    // Groups CAN be deleted (removeNode removes the whole subtree), but
    // locked layers cannot. isLayerEditable() also excludes groups, so it
    // must not gate deletion.
    const LayerEntry &e = m_layers[index];
    if (e.background || e.locked) {
        return;
    }
    if (m_collabActive && !m_collabSuppressEmit) {
        if (!collabCanDeleteLayer(index)) {
            return;
        }
        if (e.isGroup) {
            const int rootDepth = e.depth;
            for (int k = index + 1; k < m_layers.size() && m_layers[k].depth > rootDepth; ++k) {
                if (m_layers[k].locked || !collabCanDeleteLayer(k)) {
                    return;
                }
            }
        }
    }
    const QString removedUuid = e.uuid;
    KisImageSP image = m_document;
    if (!image || !m_layers[index].node) {
        return;
    }
    KisNode *targetNode = m_layers[index].node;
    if (!targetNode->parent()) {
        return;
    }

    // Remote edits and playback bypass KisLegacyUndoAdapter's barrier.
    ScopedImageBarrierLock barrier(image);
    QVector<KUndo2Command *> undoCmds;

    // If a base layer is removed, unclip layers that were clipped to it
    if (!e.clipped) {
        int spanEnd = index + 1;
        if (e.isGroup) {
            while (spanEnd < m_layers.size() && m_layers[spanEnd].depth > e.depth) {
                ++spanEnd;
            }
        }
        int nextIdx = spanEnd;
        while (nextIdx < m_layers.size() && m_layers[nextIdx].depth == e.depth && m_layers[nextIdx].clipped) {
            if (KisLayer *clipL = dynamic_cast<KisLayer *>(m_layers[nextIdx].node)) {
                undoCmds.append(new ReverieNodeClippingCommand(KisLayerSP(clipL), false));
                clipL->enableClippingLayer(false);
            }
            m_layers[nextIdx].clipped = false;
            if (m_layers[nextIdx].isGroup) {
                int gEnd = nextIdx + 1;
                while (gEnd < m_layers.size() && m_layers[gEnd].depth > e.depth) ++gEnd;
                nextIdx = gEnd;
            } else {
                ++nextIdx;
            }
        }
    }

    // 若删除的不是蒙版，将其附属的所有蒙版联动一并删除
    if (e.nodeType < NodeTypeTransparencyMask || e.nodeType > NodeTypeSelectionMask) {
        KisNode *n = m_layers[index].node;
        if (n) {
            KisNodeSP sib = n->nextSibling();
            while (sib && (reverie::layerProperty(&*sib, "reverie_is_transparency_mask").toBool() || dynamic_cast<KisMask *>(sib.data()))) {
                if (sib->parent()) {
                    undoCmds.append(new KisImageLayerRemoveCommand(image, sib));
                }
                sib = sib->nextSibling();
            }
        }
    }

    // Krita-native undo: a layer-remove command (undo re-inserts the node)
    if (targetNode->parent()) {
        undoCmds.append(new KisImageLayerRemoveCommand(image, KisNodeSP(targetNode)));
    }
    if (undoCmds.isEmpty()) {
        return;
    }
    if (undoCmds.size() == 1) {
        pushUndoCommand(undoCmds.first());
    } else {
        pushUndoCommand(new ReverieCompositeCommand(kundo2_i18n("Remove Layer"), undoCmds));
    }
    barrier.release();
    recompositeProjection();
    syncLayersFromImage();
    if (m_currentLayer >= m_layers.size()) {
        m_currentLayer = qMax(0, m_layers.size() - 1);
    } else if (m_currentLayer == index) {
        m_currentLayer = qMax(0, index - 1);
    }
    markDirty();
    if (m_collabActive && !m_collabSuppressEmit && !removedUuid.isEmpty()) {
        collabEmitLayerOp(CollabLayerRemove, -1, removedUuid);
    }
}

bool ReverieCore::clearLayer(int index)
{
    if (index >= 0 && index < m_layers.size() && m_layers[index].nodeType == NodeTypeVector) {
        return editVectorInk(index, reverie::ink::Clear, nullptr, 0, 0, 0, 0);
    }
    if (!m_document || !isLayerEditable(index) || !collabCanEditLayerIndex(index)) {
        return false;
    }
    KisPaintDeviceSP dev = layerPaintDeviceFor(m_layers[index]);
    if (!dev || (index == m_currentLayer && (m_strokeBatchOpen || m_pluginStrokeOpen))) {
        return false;
    }
    // 同一设备不能嵌套 KisTransaction。变换预览已暂时移走原图，另开事务会
    // 提交预览的临时清空，导致取消预览和撤销清空都无法恢复原图。
    const auto data = dev->dataManager();
    if (!data || data->hasCurrentMemento()) {
        return false;
    }
    const bool transparencyMask = m_layers[index].nodeType == NodeTypeTransparencyMask;
    // 开事务前排除空操作，避免多压一步 Clear 或丢失重做分支。
    // 蒙版即使没有瓦片，仍可能需要改变默认遮罩值。
    if (data->extent().isEmpty() &&
        ((!transparencyMask && dev->pixelSize() == 4) ||
         (transparencyMask && dev->pixelSize() == 1 && *dev->defaultPixel().data() == 255))) {
        return false;
    }
    KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(index);
    // Krita-native undo: wrap the pixel clear in a transaction
    KisTransaction txn(kundo2_i18n("Clear"), dev);
    if (transparencyMask) {
        if (dev->pixelSize() == 1) {
            // KisPixelSelection::clear() 会把默认值置零，清完瓦片再恢复全透光。
            dev->clear();
            KoColor white(dev->colorSpace());
            *white.data() = 255;
            dev->setDefaultPixel(white);
        } else {
            // 旧式 RGBA 蒙版: 重置为全白 (Alpha 255, White)
            dev->fill(QRect(0, 0, m_document->width(), m_document->height()), KoColor(Qt::white, dev->colorSpace()));
        }
    } else {
        dev->clear();
    }
    dev->setDirty();
    bumpLayerThumbGen(m_layers[index].node);
    finishPixelTransaction(txn);
    // Content became empty: dirty-region projection leaf updates do not
    // recomposite regions whose content is now empty, so the cleared layer
    // would keep showing its old pixels until a later full recomposite.
    // Force a full subtree walk + merge so the projection matches.
    recompositeProjection();
    markDirty();
    collabRecordLayerPixelEdit(index, collabBefore, QRect(), !transparencyMask);
    return true;
}

// 与 clearLayer 的语义差异: clearLayer 对透明度蒙版做 "清空=重置为无遮罩" 特判
// (fill 全画布白, Alpha 255); 本函数去掉该特判, 一律 dev->clear() 真清空并释放
// 全部瓦片。供分格稀疏蒙版兜底重画用: 蒙版透明≡遮挡 (PixelAlpha::applyMaskModulation
// 对蒙版 alpha==0 按 factor=0 处理), 只需保留白 quad 像素, 若用 clearLayer 会
// 铺全画布白底, 等于关掉分格裁剪
void ReverieCore::clearLayerToTransparent(int index)
{
    if (!isLayerEditable(index) || !collabCanEditLayerIndex(index)) {
        return;
    }
    KisPaintDeviceSP dev = layerPaintDeviceFor(m_layers[index]);
    if (!dev) {
        return;
    }
    KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(index);
    // Krita-native undo: wrap the pixel clear in a transaction
    KisTransaction txn(kundo2_i18n("Clear"), dev);
    if (dev->pixelSize() == 1) {
        // 原生 alpha8 分格蒙版: 瓦片外按 defaultPixel 读取, 置黑(0)=遮挡,
        // 清空瓦片后整幅即"全遮挡", 随后 paintPanelQuad 涂白 quad 恢复格内透光
        KoColor black(dev->colorSpace());
        *black.data() = 0;
        dev->setDefaultPixel(black);
    }
    dev->clear();
    dev->setDirty();
    finishPixelTransaction(txn);
    // 同 clearLayer: 内容变空后脏区投影叶更新不会重合成已变空的区域, 强制
    // 全子树重走 + 合并保证投影一致
    recompositeProjection();
    markDirty();
    collabRecordLayerPixelEdit(index, collabBefore, QRect(), true);
}

void ReverieCore::setCurrentLayer(int index)
{
    if (index < 0 || index >= m_layers.size() || index == m_currentLayer) {
        return;
    }
    cancelVectorPreview();
    // 切换图层前收尾尚未结束的笔画事务, 避免事务绑定在旧层设备上跨层存活
    if (m_strokeBatchOpen || m_strokeTxnActive) {
        touchStrokeEnd();
    }
    m_currentLayer = index;
    // 切换图层使静态底图失效，杜绝旧图层底图缓存污染新图层绘制
    invalidateStaticUnderlay();
    // 切换图层时清理各层可能残留的湿笔高度图，防止常驻内存膨胀与陈旧跨层累积
    for (const auto &e : m_layers) {
        if (e.node) {
            auto dev = e.node->paintDevice();
            if (dev && dev->interstrokeData()) {
                KUndo2Command *cmd = dev->createChangeInterstrokeDataCommand(KisInterstrokeDataSP());
                if (cmd) {
                    cmd->redo();
                    delete cmd;
                }
            }
        }
    }
    if (m_onionSkinActive) {
        // 洋葱皮只渲染当前选中轨道: 换层后把渲染门搬到新层 (旧层擦掉叠影,
        // 新层画出叠影)。笔触洋葱皮缓存按图层索引作 key, 换层后同一索引
        // 指向别的图层, 必须整体作废。
        applyOnionSkinGate(false);
        invalidateStrokeOnionCache();
        markRegionDirty(QRect(0, 0, m_docWidth, m_docHeight));
    }
}

QString ReverieCore::layerName(int index) const
{
    if (index < 0 || index >= m_layers.size()) {
        return QString();
    }
    return m_layers[index].name;
}

void ReverieCore::setLayerName(int index, const QString &name)
{
    if (index <= 0 || index >= m_layers.size() || name.isEmpty()) {
        return;  // background cannot be renamed
    }
    if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(index)) {
        return;
    }
    if (m_layers[index].node) {
        const QString oldName = m_layers[index].name;
        pushUndoCommand(new KisNodeRenameCommand(
            KisNodeSP(m_layers[index].node), oldName, name));
        m_layers[index].name = name;
        if (m_collabActive && !m_collabSuppressEmit) {
            collabEmitLayerOp(CollabLayerRename, index, name);
        }
    }
}

void ReverieCore::setLayerVisible(int index, bool visible)
{
    if (index < 0 || index >= m_layers.size()) {
        return;
    }
    if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(index)) {
        return;
    }
    if (m_layers[index].visible != visible && m_layers[index].node) {
        reverie::PerfTimer perf("toggleVisible");
        // Krita-native undo: the visibility command redo() flips the flag
        // (local command - KisImageChangeVisibilityCommand is not exported)
        pushUndoCommand(new ReverieNodeVisibleCommand(
            KisNodeSP(m_layers[index].node), visible,
            kundo2_i18n("Layer Visibility")));
        perf.phase("cmd");
        m_layers[index].visible = visible;
        if (m_layers[index].background && m_document) {
            const KoColorSpace *cs = m_document->colorSpace();
            if (visible) {
                m_document->setDefaultProjectionColor(KoColor(m_backgroundColor, cs));
            } else {
                m_document->setDefaultProjectionColor(KoColor(Qt::transparent, cs));
            }
        }
        // 显隐是**节点属性**改动: 只把这个节点标脏, 变更矩形由 Krita 调度器按
        // N_FILTHY / N_ABOVE_FILTHY 从它往父级传播 (与桌面 Krita 的
        // KisNodePropertyListCommand::doUpdate 同款)。原先这里做的是整棵树按整幅
        // 画布重合成 —— 24MP / 22 节点工程实测 11~17 秒 (issue #139), 而节点级
        // 传播只需要"该节点 + 上方祖先"的合成代价。
        // 背景层还牵动"投影默认像素"(空图区域画布底色), 它不是节点像素, 节点级标脏
        // 覆盖不到 —— 这一支保持整树重合成 (背景只有一层, 代价与画布大小同阶)。
        if (reverie::scopedProjectionRefreshEnabled() && !m_layers[index].background) {
            markNodeDirtyAndFlush(m_layers[index].node);
            perf.phase("nodeScoped");
        } else {
            recompositeProjection();
            perf.phase("recomposite");
        }
        markProjectionDirty();
        perf.phase("markDirty");
        perf.note("idx", index);
        perf.note("visible", visible ? 1 : 0);
        if (m_collabActive && !m_collabSuppressEmit) {
            collabEmitLayerOp(CollabLayerVisible, index, QString(), 0.0, visible ? 1 : 0);
        }
    }
}

bool ReverieCore::layerVisible(int index) const
{
    if (index < 0 || index >= m_layers.size()) {
        return true;
    }
    if (index < m_layerCompMirror.size()) return m_layerCompMirror.at(index).visible;
    return m_layers[index].visible;
}

bool ReverieCore::layerLocked(int index) const
{
    if (index < 0 || index >= m_layers.size()) {
        return false;
    }
    return m_layers[index].locked;
}

void ReverieCore::setLayerLocked(int index, bool locked)
{
    if (index <= 0 || index >= m_layers.size()) {
        return;  // background is always locked
    }
    if (m_collabActive && !m_collabSuppressEmit && !collabCanManageLayerOwnership(index)) {
        return;
    }
    // 以节点真实状态为准 (镜像可能落后), 与桌面端"状态没变就不入栈"一致
    if (m_layers[index].node && m_layers[index].node->userLocked() != locked) {
        // 桌面 Krita 把 userLocked 记进撤销栈 (KisNodePropertyListCommand); 这里同款
        pushUndoCommand(new ReverieNodeFlagCommand(
            KisNodeSP(m_layers[index].node), ReverieNodeFlagCommand::UserLocked, locked,
            kundo2_i18n("Toggle Layer Lock")));
        m_layers[index].locked = locked;
        if (m_collabActive && !m_collabSuppressEmit) {
            collabEmitLayerOp(CollabLayerLocked, index, QString(), 0.0, locked ? 1 : 0);
        }
    }
}

bool ReverieCore::layerAlphaLocked(int index) const
{
    if (index < 0 || index >= m_layers.size()) {
        return false;
    }
    return m_layers[index].alphaLocked;
}

void ReverieCore::setLayerAlphaLocked(int index, bool locked)
{
    if (index <= 0 || index >= m_layers.size() || m_layers[index].nodeType == NodeTypeVector) {
        return;  // background is always alpha-locked
    }
    if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(index)) {
        return;
    }
    KisPaintLayer *pl = m_layers[index].isGroup ? nullptr
                                               : dynamic_cast<KisPaintLayer *>(m_layers[index].node);
    if (pl) {
        // 以节点真实状态为准 (镜像可能落后)
        if (pl->alphaLocked() == locked) {
            m_layers[index].alphaLocked = locked;
            return;
        }
        // 桌面 Krita 的"锁定透明度"是撤销步; 命令只翻节点属性, 命令外的临时通道
        // 位图重置照旧留在下面 (撤销/重做会各自走一遍)。
        pushUndoCommand(new ReverieNodeFlagCommand(
            KisNodeSP(m_layers[index].node), ReverieNodeFlagCommand::AlphaLocked, locked,
            kundo2_i18n("Toggle Alpha Lock")));
        m_layers[index].alphaLocked = locked;
        if (!locked) {
            pl->setTemporaryChannelFlags(QBitArray());
            if (m_strokePainter && index == m_currentLayer) {
                m_strokePainter->setChannelFlags(QBitArray());
            }
        }
        if (m_collabActive && !m_collabSuppressEmit) {
            collabEmitLayerOp(CollabLayerAlphaLocked, index, QString(), 0.0, locked ? 1 : 0);
        }
    }
}

qreal ReverieCore::layerOpacity(int index) const
{
    if (index < 0 || index >= m_layers.size() || !m_layers[index].node) {
        return 1.0;
    }
    if (index < m_layerCompMirror.size()) return m_layerCompMirror.at(index).opacity / 255.0;
    return qreal(m_layers[index].node->opacity()) / 255.0;
}

void ReverieCore::setLayerOpacity(int index, qreal opacity)
{
    if (index <= 0 || index >= m_layers.size() || !m_layers[index].node) {
        return;  // background stays opaque
    }
    if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(index)) {
        return;
    }
    const quint8 o = quint8(qBound<qreal>(0.0, opacity, 1.0) * 255.0);
    // Krita-native undo: the opacity command redo() applies the value
    pushUndoCommand(new KisNodeOpacityCommand(KisNodeSP(m_layers[index].node), o));
    if (m_layers[index].nodeType == NodeTypeAdjustment) {
        recompositeProjection();
    } else {
        // 只标该节点自己的内容边界 (组取子层并集), 不再按整幅画布标脏:
        // 稀疏线稿层在 24MP 画布上没必要让整棵树重算一遍 (issue #139)。
        markNodeDirtyAndFlush(m_layers[index].node);
    }
    markProjectionDirty();
    if (m_collabActive && !m_collabSuppressEmit) {
        collabEmitLayerOp(CollabLayerOpacity, index, QString(), opacity, 0);
    }
}

// Opacity change WITHOUT pushing an undo command - used while the user is
// dragging the opacity slider (many values per second). The slider commit on
// release goes through setLayerOpacity() above, so the whole drag collapses
// into a single undo step.
// Do NOT call node->setDirty here: dragging the slider is high-frequency (60+ fps)
// and synchronous compositeLayersRange will composite the preview in <0.5ms without
// flooding Krita's async scheduler.
void ReverieCore::setLayerOpacityDirect(int index, qreal opacity)
{
    if (index <= 0 || index >= m_layers.size() || !m_layers[index].node) {
        return;  // background stays opaque
    }
    if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(index)) {
        return;
    }
    const quint8 o = quint8(qBound<qreal>(0.0, opacity, 1.0) * 255.0);
    if (m_layers[index].node->opacity() != o) {
        m_layers[index].node->setOpacity(o);
        if (m_layers[index].nodeType == NodeTypeAdjustment) {
            recompositeProjection();
        }
        markProjectionDirty();
    }
}

void ReverieCore::setLayerBlendMode(int index, const QString &opId)
{
    if (index <= 0 || index >= m_layers.size()) {
        return;  // background is always 'normal'
    }
    if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(index)) {
        return;
    }
    if (m_layers[index].node) {
        const QString effectiveOp = (opId == "difference") ? COMPOSITE_DIFF : opId;
        // Krita-native undo: the composite-op command redo() applies the op
        pushUndoCommand(new KisNodeCompositeOpCommand(KisNodeSP(m_layers[index].node), effectiveOp));
        if (m_layers[index].nodeType == NodeTypeAdjustment) {
            recompositeProjection();
        } else {
            // 同 setLayerOpacity: 节点级变更矩形, 不按整幅画布标脏 (issue #139)
            markNodeDirtyAndFlush(m_layers[index].node);
        }
        markBlendChanged(index);
        if (m_collabActive && !m_collabSuppressEmit) {
            collabEmitLayerOp(CollabLayerBlend, index, effectiveOp);
        }
    }
}

QString ReverieCore::layerBlendMode(int index) const
{
    if (index < 0 || index >= m_layers.size() || !m_layers[index].node) {
        return QStringLiteral("normal");
    }
    if (index < m_layerCompMirror.size()) return m_layerCompMirror.at(index).blendMode;
    return m_layers[index].node->compositeOpId();
}

int ReverieCore::layerColorLabel(int index) const
{
    if (index < 0 || index >= m_layers.size()) {
        return 0;
    }
    return m_layers[index].colorLabel;
}

void ReverieCore::setLayerColorLabel(int index, int label)
{
    if (index < 0 || index >= m_layers.size() || !m_layers[index].node) {
        return;
    }
    if (index == 0) return;
    if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(index)) {
        return;
    }
    // 以节点真实状态为准 (镜像可能落后)
    if (m_layers[index].node->colorLabelIndex() == label) {
        m_layers[index].colorLabel = label;
        return;
    }
    pushUndoCommand(new ReverieNodeColorLabelCommand(
        KisNodeSP(m_layers[index].node), label, kundo2_i18n("Color Label")));
    m_layers[index].colorLabel = label;
    if (m_collabActive && !m_collabSuppressEmit) {
        collabEmitLayerOp(CollabLayerColorLabel, index, QString(), 0.0, label);
    }
}

bool ReverieCore::layerIsGroup(int index) const
{
    if (index < 0 || index >= m_layers.size()) {
        return false;
    }
    return m_layers[index].isGroup;
}

int ReverieCore::layerNodeType(int index) const
{
    if (index < 0 || index >= m_layers.size()) {
        return -1;
    }
    return m_layers[index].nodeType;
}

int ReverieCore::layerDepth(int index) const
{
    if (index < 0 || index >= m_layers.size()) {
        return 0;
    }
    return m_layers[index].depth;
}

bool ReverieCore::layerBackground(int index) const
{
    if (index < 0 || index >= m_layers.size()) {
        return false;
    }
    return m_layers[index].background;
}

bool ReverieCore::layerClipped(int index) const
{
    if (index < 0 || index >= m_layers.size()) {
        return false;
    }
    if (KisLayer *layer = dynamic_cast<KisLayer *>(m_layers[index].node)) {
        return layer->clippingEnabled();
    }
    return m_layers[index].clipped;
}

void ReverieCore::setLayerClipped(int index, bool clipped)
{
    if (index <= 0 || index >= m_layers.size()) {
        return;
    }
    if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(index)) {
        return;
    }
    if (clipped) {
        KisNode *node = m_layers[index].node;
        if (!node || !node->prevSibling()) {
            return;
        }
    }
    if (KisLayer *layer = dynamic_cast<KisLayer *>(m_layers[index].node)) {
        if (layer->clippingEnabled() != clipped) {
            // 互斥: 开启剪切蒙版时自动关闭继承透明度
            if (clipped && layer->alphaChannelDisabled()) {
                QVector<KUndo2Command *> children;
                children.append(new ReverieNodeAlphaInheritCommand(KisLayerSP(layer), false));
                children.append(new ReverieNodeClippingCommand(KisLayerSP(layer), true));
                layer->disableAlphaChannel(false);
                layer->enableClippingLayer(true);
                pushUndoCommand(new ReverieCompositeCommand(kundo2_i18n("Clipping Mask"), children));
                m_layers[index].alphaInherited = false;
                m_layers[index].clipped = true;
            } else {
                // Capture the old flag before applying the change. Replay still
                // applies immediately even when pushUndoCommand discards history.
                auto *command = new ReverieNodeClippingCommand(
                    KisLayerSP(layer), clipped, kundo2_i18n("Clipping Mask"));
                layer->enableClippingLayer(clipped);
                pushUndoCommand(command);
                m_layers[index].clipped = clipped;
            }
            recompositeProjection();
            markDirty();
            if (m_collabActive && !m_collabSuppressEmit) {
                collabEmitLayerOp(CollabLayerClipped, index, QString(), 0.0, clipped ? 1 : 0);
            }
        }
    }
}

bool ReverieCore::layerAlphaInherited(int index) const
{
    if (index < 0 || index >= m_layers.size()) {
        return false;
    }
    if (KisLayer *layer = dynamic_cast<KisLayer *>(m_layers[index].node)) {
        return layer->alphaChannelDisabled();
    }
    return m_layers[index].alphaInherited;
}

void ReverieCore::setLayerAlphaInherited(int index, bool enable)
{
    if (index <= 0 || index >= m_layers.size()) {
        return;
    }
    if (m_collabActive && !m_collabSuppressEmit && !collabCanModifyLayerProps(index)) {
        return;
    }
    if (KisLayer *layer = dynamic_cast<KisLayer *>(m_layers[index].node)) {
        if (layer->alphaChannelDisabled() != enable) {
            // 互斥: 开启继承透明度时自动关闭剪切蒙版
            if (enable && layer->clippingEnabled()) {
                QVector<KUndo2Command *> children;
                children.append(new ReverieNodeClippingCommand(KisLayerSP(layer), false));
                children.append(new ReverieNodeAlphaInheritCommand(KisLayerSP(layer), true));
                layer->enableClippingLayer(false);
                layer->disableAlphaChannel(true);
                pushUndoCommand(new ReverieCompositeCommand(kundo2_i18n("Inherit Alpha"), children));
                m_layers[index].clipped = false;
                m_layers[index].alphaInherited = true;
            } else {
                auto *command = new ReverieNodeAlphaInheritCommand(
                    KisLayerSP(layer), enable, kundo2_i18n("Inherit Alpha"));
                layer->disableAlphaChannel(enable);
                pushUndoCommand(command);
                m_layers[index].alphaInherited = enable;
            }
            recompositeProjection();
            markDirty();
            if (m_collabActive && !m_collabSuppressEmit) {
                collabEmitLayerOp(CollabLayerAlphaInherited, index, QString(), 0.0, enable ? 1 : 0);
            }
        }
    }
}

bool ReverieCore::isLayerStroke(int index) const
{
    if (index < 0 || index >= m_layers.size()) return false;
    const LayerEntry &e = m_layers[index];
    return e.isStrokeLayer || e.nodeType == NodeTypeStroke;
}

namespace {
class SetStrokeParamsCommand : public KUndo2Command {
public:
    SetStrokeParamsCommand(ReverieCore *core, KisNodeSP node,
                           int oldSize, quint32 oldColor, int oldPos, int oldOp,
                           int newSize, quint32 newColor, int newPos, int newOp)
        : KUndo2Command(kundo2_i18n("Change Stroke Style"))
        , m_core(core), m_node(node)
        , m_oldSize(oldSize), m_oldColor(oldColor), m_oldPos(oldPos), m_oldOp(oldOp)
        , m_newSize(newSize), m_newColor(newColor), m_newPos(newPos), m_newOp(newOp)
    {}

    void undo() override {
        if (!m_core || !m_node) return;
        int idx = m_core->indexOfNode(m_node.data());
        if (idx >= 0) {
            m_core->applyStrokeParamsInternal(idx, m_oldSize, m_oldColor, m_oldPos, m_oldOp);
        }
    }
    void redo() override {
        if (!m_core || !m_node) return;
        int idx = m_core->indexOfNode(m_node.data());
        if (idx >= 0) {
            m_core->applyStrokeParamsInternal(idx, m_newSize, m_newColor, m_newPos, m_newOp);
        }
    }

private:
    ReverieCore *m_core;
    KisNodeSP m_node;
    int m_oldSize; quint32 m_oldColor; int m_oldPos; int m_oldOp;
    int m_newSize; quint32 m_newColor; int m_newPos; int m_newOp;
};

class RasterizeStrokeCommand : public KUndo2Command {
public:
    RasterizeStrokeCommand(ReverieCore *core, KisNodeSP node,
                           int size, quint32 color, int position, int opacity)
        : KUndo2Command(kundo2_i18n("Rasterize Stroke"))
        , m_core(core), m_node(node)
        , m_size(size), m_color(color), m_position(position), m_opacity(opacity)
    {}

    void undo() override {
        if (!m_core || !m_node) return;
        int idx = m_core->indexOfNode(m_node.data());
        if (idx >= 0) {
            m_core->applyStrokeParamsInternal(idx, m_size, m_color, m_position, m_opacity);
        }
    }
    void redo() override {
        if (!m_core || !m_node) return;
        int idx = m_core->indexOfNode(m_node.data());
        if (idx >= 0) {
            m_core->disableStrokeLayerInternal(idx);
        }
    }

private:
    ReverieCore *m_core;
    KisNodeSP m_node;
    int m_size; quint32 m_color; int m_position; int m_opacity;
};
}

void ReverieCore::disableStrokeLayerInternal(int index)
{
    if (index < 0 || index >= m_layers.size()) return;
    LayerEntry &e = m_layers[index];
    e.isStrokeLayer = false;
    e.nodeType = NodeTypePaint;
    if (e.node) {
        reverie::setLayerProperty(&*e.node, "reverie_is_stroke", false);
    }
    markDirty();
}

void ReverieCore::applyStrokeParamsInternal(int index, int size, quint32 color, int position, int opacity)
{
    if (index < 0 || index >= m_layers.size()) return;
    LayerEntry &e = m_layers[index];
    const int oldSize = e.strokeSize;
    e.strokeSize = qBound(1, size, 100);
    e.strokeColor = color;
    e.strokePosition = qBound(0, position, 2);
    e.strokeOpacity = qBound(0, opacity, 100);
    e.isStrokeLayer = true;
    e.nodeType = NodeTypeStroke;

    if (e.node) {
        reverie::setLayerProperty(&*e.node, "reverie_is_stroke", true);
        reverie::setLayerProperty(&*e.node, "reverie_stroke_size", e.strokeSize);
        reverie::setLayerProperty(&*e.node, "reverie_stroke_color", e.strokeColor);
        reverie::setLayerProperty(&*e.node, "reverie_stroke_pos", e.strokePosition);
        reverie::setLayerProperty(&*e.node, "reverie_stroke_opacity", e.strokeOpacity);
    }

    KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(e.node);
    if (pl && pl->paintDevice() && m_document) {
        QRect bounds = pl->paintDevice()->exactBounds();
        if (pl->hasTemporaryTarget() && pl->temporaryTarget()) {
            bounds = bounds.united(pl->temporaryTarget()->exactBounds());
        }
        if (!bounds.isEmpty()) {
            const int extra = qMax(oldSize, e.strokeSize) + 4;
            const QRect dirty = bounds.adjusted(-extra, -extra, extra, extra).intersected(
                QRect(0, 0, m_document->width(), m_document->height()));
            markRegionDirty(dirty);
        }
    }
    markDirty();
}

bool ReverieCore::setLayerStrokeParams(int index, int size, quint32 color, int position, int opacity)
{
    if (index < 0 || index >= m_layers.size()) return false;
    const LayerEntry &e = m_layers[index];
    if (!e.isStrokeLayer && e.nodeType != NodeTypeStroke) return false;
    KisNode *node = e.node;

    int oldSize = e.strokeSize;
    quint32 oldColor = e.strokeColor;
    int oldPos = e.strokePosition;
    int oldOp = e.strokeOpacity;

    if (node && m_strokeParamsDragStarts.contains(node)) {
        const auto snap = m_strokeParamsDragStarts.take(node);
        oldSize = snap.size;
        oldColor = snap.color;
        oldPos = snap.position;
        oldOp = snap.opacity;
    }

    const int newSize = qBound(1, size, 100);
    const int newPos = qBound(0, position, 2);
    const int newOp = qBound(0, opacity, 100);

    if (oldSize == newSize && oldColor == color && oldPos == newPos && oldOp == newOp) {
        applyStrokeParamsInternal(index, newSize, color, newPos, newOp);
        return true;
    }

    pushUndoCommand(new SetStrokeParamsCommand(
        this, KisNodeSP(node),
        oldSize, oldColor, oldPos, oldOp,
        newSize, color, newPos, newOp));

    applyStrokeParamsInternal(index, newSize, color, newPos, newOp);
    return true;
}

bool ReverieCore::setLayerStrokeParamsDirect(int index, int size, quint32 color, int position, int opacity)
{
    if (index < 0 || index >= m_layers.size()) return false;
    const LayerEntry &e = m_layers[index];
    if (!e.isStrokeLayer && e.nodeType != NodeTypeStroke) return false;

    if (e.node && !m_strokeParamsDragStarts.contains(e.node)) {
        m_strokeParamsDragStarts.insert(e.node, {e.strokeSize, e.strokeColor, e.strokePosition, e.strokeOpacity});
    }

    applyStrokeParamsInternal(index, size, color, position, opacity);
    return true;
}

bool ReverieCore::getLayerStrokeParams(int index, int &size, quint32 &color, int &position, int &opacity) const
{
    if (index < 0 || index >= m_layers.size()) return false;
    const LayerEntry &e = m_layers[index];
    if (e.isStrokeLayer || e.nodeType == NodeTypeStroke) {
        size = e.strokeSize;
        color = e.strokeColor;
        position = e.strokePosition;
        opacity = e.strokeOpacity;
        return true;
    }
    return false;
}

bool ReverieCore::rasterizeLayerStroke(int index)
{
    if (index < 0 || index >= m_layers.size()) return false;
    if (m_layers[index].background || !collabCanEditLayerIndex(index)) return false;
    KisImageSP image = m_document;
    if (!image) return false;
    LayerEntry &e = m_layers[index];
    if (!e.isStrokeLayer && e.nodeType != NodeTypeStroke) return false;

    KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(e.node);
    if (!pl || !pl->paintDevice()) return false;

    KisPaintDeviceSP dev = pl->paintDevice();
    const QRect bounds = dev->exactBounds();
    if (!bounds.isEmpty()) {
        const int extra = e.strokeSize + 4;
        const QRegion region = m_infiniteCanvas
            ? reverie::sparse::strokeRegion(dev, extra, paintingBounds())
            : QRegion(bounds.adjusted(-extra, -extra, extra, extra).intersected(paintingBounds()));
        if (region.isEmpty()) return false;
        const QRect dirty = region.boundingRect();

        KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(index);
        KisPaintDeviceSP styledDev(new KisPaintDevice(image->colorSpace()));
        if (m_infiniteCanvas) {
            reverie::sparse::forEachBlock(region, [&](const QRect &part) {
                compositeStrokeLayer(styledDev, e, part, true);
            });
        } else {
            compositeStrokeLayer(styledDev, e, dirty);
        }

        const int oldSize = e.strokeSize;
        const quint32 oldColor = e.strokeColor;
        const int oldPos = e.strokePosition;
        const int oldOp = e.strokeOpacity;

        beginUndoMacro(QStringLiteral("栅格化描边"));
        KisTransaction txn(kundo2_i18n("Rasterize Stroke"), dev);
        dev->clear();
        reverie::sparse::copyToEmpty(styledDev, dev, region);
        finishPixelTransaction(txn);
        pushUndoCommand(new RasterizeStrokeCommand(this, KisNodeSP(e.node), oldSize, oldColor, oldPos, oldOp));
        endUndoMacro();
        collabRecordLayerPixelEdit(index, collabBefore, dirty);

        for (const auto &part : region) markRegionDirty(part);
    } else {
        disableStrokeLayerInternal(index);
    }

    markDirty();
    return true;
}

QVector<int> ReverieCore::findLayersAtPoint(int x, int y, int radius)
{
    QVector<int> result;
    KisImageSP image = m_document;
    if (!image) return result;

    const QRect docRect = paintingBounds();
    const int r = qMax(0, radius);
    const QRect sampleRect = QRect(x - r, y - r, 2 * r + 1, 2 * r + 1).intersected(docRect);
    if (sampleRect.isEmpty()) return result;

    std::lock_guard<std::mutex> mirrorLock(m_layerMirrorMutex);
    // 自顶向下遍历图层 (m_layers 从底到顶排列，故逆序遍历)
    for (int i = m_layers.size() - 1; i >= 0; --i) {
        const LayerEntry &e = m_layers[i];
        if (!e.node) continue;
        // 过滤背景层
        if (e.background) continue;
        // 过滤组图层与各类蒙版 (仅命中实际图层)
        if (e.isGroup || e.nodeType == NodeTypeGroup || e.nodeType >= NodeTypeTransparencyMask) continue;
        // 过滤不可见与完全透明图层
        if (!e.visible || e.node->opacity() == 0) continue;

        // 若祖先组不可见，该图层在画布上实际不参与显示，跳过
        bool ancestorVisible = true;
        KisNode *parent = e.node->parent().data();
        while (parent && parent != image->rootLayer().data()) {
            if (!parent->visible()) {
                ancestorVisible = false;
                break;
            }
            parent = parent->parent().data();
        }
        if (!ancestorVisible) continue;

        KisPaintDeviceSP dev = layerPaintDeviceFor(e);
        if (!dev) continue;

        const QRect exact = dev->exactBounds();
        KisPaintDeviceSP targetDev = dev;
        if (exact.isEmpty() || !sampleRect.intersects(exact)) {
            // 考虑运笔临时目标
            KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(e.node);
            if (pl && pl->hasTemporaryTarget() && pl->temporaryTarget()) {
                const QRect tempExact = pl->temporaryTarget()->exactBounds();
                if (tempExact.isEmpty() || !sampleRect.intersects(tempExact)) {
                    continue;
                }
                targetDev = pl->temporaryTarget();
            } else {
                continue;
            }
        }

        const QRect checkRect = sampleRect.intersected(targetDev->exactBounds());
        if (checkRect.isEmpty()) continue;

        const int w = checkRect.width();
        const int h = checkRect.height();
        QByteArray buf(w * h * 4, 0);
        targetDev->readBytes(reinterpret_cast<quint8 *>(buf.data()), checkRect.x(), checkRect.y(), w, h);
        const quint8 *ptr = reinterpret_cast<const quint8 *>(buf.constData());
        const int totalPixels = w * h;
        bool hasAlpha = false;
        for (int p = 0; p < totalPixels; ++p) {
            if (ptr[p * 4 + 3] > 0) { // Alpha > 0
                hasAlpha = true;
                break;
            }
        }
        if (hasAlpha) {
            result.append(i);
        }
    }
    return result;
}

QString ReverieCore::layerUuid(int index) const
{
    std::lock_guard<std::mutex> mirrorLock(m_layerMirrorMutex);
    if (index < 0 || index >= m_layers.size()) return QString();
    return m_layers[index].uuid;
}

int ReverieCore::layerIndexByUuid(const QString &uuid) const
{
    if (uuid.isEmpty()) return -1;
    return m_uuidToLayerIndex.value(uuid, -1);
}

QString ReverieCore::layerOwnerPeerId(int index) const
{
    std::lock_guard<std::mutex> mirrorLock(m_layerMirrorMutex);
    if (index < 0 || index >= m_layers.size()) return QString();
    return m_layers[index].ownerPeerId;
}

void ReverieCore::setLayerOwnerPeerId(int index, const QString &ownerPeerId)
{
    if (index <= 0 || index >= m_layers.size() || !m_layers[index].node) return;
    if (m_collabActive && !m_collabSuppressEmit && !collabCanManageLayerOwnership(index)) return;
    {
        std::lock_guard<std::mutex> mirrorLock(m_layerMirrorMutex);
        m_layers[index].ownerPeerId = ownerPeerId;
        reverie::setLayerProperty(m_layers[index].node, "reverie_owner", ownerPeerId);
    }
    if (m_collabActive && !m_collabSuppressEmit) {
        collabEmitLayerOp(CollabLayerOwnerPerm, index, ownerPeerId, 0.0, m_layers[index].collabPermission);
    }
}

int ReverieCore::layerCollabPermission(int index) const
{
    std::lock_guard<std::mutex> mirrorLock(m_layerMirrorMutex);
    if (index < 0 || index >= m_layers.size()) return 0;
    return m_layers[index].collabPermission;
}

void ReverieCore::setLayerCollabPermission(int index, int permission)
{
    if (index <= 0 || index >= m_layers.size() || !m_layers[index].node) return;
    if (m_collabActive && !m_collabSuppressEmit && !collabCanManageLayerOwnership(index)) return;
    const int clamped = qBound(0, permission, 2);
    {
        std::lock_guard<std::mutex> mirrorLock(m_layerMirrorMutex);
        m_layers[index].collabPermission = clamped;
        reverie::setLayerProperty(m_layers[index].node, "reverie_collab_perm", clamped);
    }
    if (m_collabActive && !m_collabSuppressEmit) {
        collabEmitLayerOp(CollabLayerOwnerPerm, index, m_layers[index].ownerPeerId, 0.0, clamped);
    }
}

