// SPDX-License-Identifier: GPL-3.0-or-later
#include "ReverieCoreInternal.h"
#include "ReverieCoreLayerExtras.h"
#include <kis_datamanager.h>

namespace {
class InkCommand final : public KUndo2Command
{
public:
    InkCommand(KisNodeSP node, reverie::ink::Snapshot before, reverie::ink::Snapshot after)
        : KUndo2Command(after ? kundo2_i18n("Vector ink") : kundo2_i18n("栅格化图层"))
        , m_node(node), m_before(std::move(before)), m_after(std::move(after)) {}

    void redo() override { reverie::setVectorInk(m_node.data(), m_after); }
    void undo() override { reverie::setVectorInk(m_node.data(), m_before); }

private:
    KisNodeSP m_node;
    reverie::ink::Snapshot m_before, m_after;
};
} // namespace

KUndo2Command *makeVectorMirrorCommand(KisNodeSP node, bool horizontal, const QRect &bounds)
{
    const auto before = reverie::vectorInk(node.data());
    if (!before || bounds.isEmpty() || before->strokes.isEmpty()) return nullptr;
    auto after = std::make_shared<reverie::ink::Drawing>(*before);
    for (auto &stroke : after->strokes) {
        stroke.mirror(horizontal, bounds);
    }
    return new InkCommand(node, before, after);
}

KUndo2Command *makeVectorRasterizeCommand(KisNodeSP node)
{
    return new InkCommand(node, reverie::vectorInk(node.data()), nullptr);
}

void ReverieCore::flipVectorLayer(int index, bool horizontal)
{
    auto &e = m_layers[index];
    if (m_collabActive || e.locked || !e.node || m_strokeBatchOpen || m_pluginStrokeOpen) return;
    auto dev = layerPaintDeviceFor(e);
    if (!dev || !dev->dataManager() || dev->dataManager()->hasCurrentMemento()) return;
    const QRect bounds = dev->exactBounds();
    auto *mirror = makeVectorMirrorCommand(KisNodeSP(e.node), horizontal, bounds);
    if (!mirror) return;
    const auto label = horizontal ? kundo2_i18n("FlipH") : kundo2_i18n("FlipV");
    KisTransaction txn(label, dev);
    flipDevice(dev, horizontal);
    pushUndoCommand(new ReverieCompositeCommand(label, {txn.endAndTake(), mirror}));
    markDirty(bounds);
    bumpLayerThumbGen(e.node);
}

bool ReverieCore::hasVectorLayers() const
{
    for (const auto &e : m_layers) {
        if (e.nodeType == NodeTypeVector) return true;
    }
    return false;
}

bool ReverieCore::editVectorInk(int index, int action, const float *samples, int count,
                                float size, quint32 color, float radius, quint64 gestureId)
{
    using namespace reverie::ink;
    const auto live = gestureId ? takeVectorPreview(gestureId) : nullptr;
    if (gestureId && (!live || (action != Draw && action != Trim))) return false;
    if (!m_document || m_collabActive || index <= 0 || index >= m_layers.size() ||
        m_strokeBatchOpen || m_pluginStrokeOpen || action < Draw || action > Clear) return false;
    const LayerEntry &e = m_layers[index];
    if (!e.node || e.nodeType != NodeTypeVector || e.locked || e.background) return false;
    if (action != Clear && (index != m_currentLayer || !e.node->isEditable() || hasSelection())) return false;
    const auto before = reverie::vectorInk(e.node);
    auto dev = layerPaintDeviceFor(e);
    if (!before || !dev || !dev->dataManager() || dev->dataManager()->hasCurrentMemento()) return false;

    QRect dirty;
    auto paint = [&](Stroke &line, bool bridge) {
        return paintVectorBrush(line, bridge, *before, m_brushPreset, m_brushResources,
                                m_document, size, m_brushSecondaryColor, live);
    };
    const auto after = action == Trim && live
        ? finishVectorTrim(live, *before, samples, count, radius, dirty)
        : edit(*before, Action(action), samples, count, size, color, radius, dirty, paint);
    if (!after) return false;
    dirty &= QRect(0, 0, m_docWidth, m_docHeight);
    if (dirty.isEmpty() && action != Clear) return false;

    // The paint device is a derived cache for Krita compositing, thumbnails and PNG fallback.
    // Bound transient memory even for a diagonal line across a large canvas.
    const auto label = kundo2_i18n("Vector ink");
    KisTransaction txn(label, dev);
    if (!renderVectorRegion(*after, dev, dirty)) {
        txn.revert();
        return false;
    }
    // Both changes must be undone together, even after a copy, deletion or reorder.
    pushUndoCommand(new ReverieCompositeCommand(label, {
        txn.endAndTake(), new InkCommand(KisNodeSP(e.node), before, after)
    }));
    dev->setDirty(dirty);
    markDirty(dirty);
    bumpLayerThumbGen(e.node);
    return true;
}

bool renderVectorRegion(const reverie::ink::Drawing &drawing, KisPaintDeviceSP dev, const QRect &dirty)
{
    if (drawing.strokes.isEmpty()) {
        dev->clear();
    } else {
        constexpr int side = 512;
        for (int y = dirty.top(); y <= dirty.bottom(); y += side) {
            for (int x = dirty.left(); x <= dirty.right(); x += side) {
                const QRect rect = dirty.intersected(QRect(x, y, side, side));
                QImage tile(rect.size(), QImage::Format_ARGB32);
                if (tile.isNull()) return false;
                reverie::ink::render(drawing, tile, rect.topLeft());
                dev->convertFromQImage(tile, nullptr, x, y);
            }
        }
    }
    return true;
}
