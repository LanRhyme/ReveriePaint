// SPDX-License-Identifier: GPL-3.0-or-later
#include "ReverieCoreInternal.h"
#include "ReverieCoreLayerExtras.h"
#include "InfiniteEdit.h"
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
    if (m_collabActive || !e.node || !e.node->isEditable(false) || m_strokeBatchOpen || m_pluginStrokeOpen) return;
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
    if (gestureId && (!live || (action != Draw && action != Trim && action != Erase))) return false;
    if (m_infiniteCanvas && action != Clear &&
        (count > MaxSamples || !reverie::edit::acceptsPath(samples, count, SampleStride))) return false;
    if (!m_document || m_collabActive || index <= 0 || index >= m_layers.size() ||
        m_strokeBatchOpen || m_pluginStrokeOpen || action < Draw || action > Clear) return false;
    const LayerEntry &e = m_layers[index];
    if (!e.node || e.nodeType != NodeTypeVector || e.locked || e.background) return false;
    if ((action != Clear && index != m_currentLayer) || !e.node->isEditable(action != Clear)) return false;
    if (action != Clear && action != Draw && action != Erase && hasSelection()) return false;
    const auto before = reverie::vectorInk(e.node);
    auto dev = layerPaintDeviceFor(e);
    if (!before || !dev || !dev->dataManager() || dev->dataManager()->hasCurrentMemento()) return false;

    QRect dirty;
    auto paint = [&](Stroke &line, bool bridge) {
        return paintVectorBrush(line, bridge, *before, m_brushPreset, m_brushResources,
                                m_document, paintingBounds(), size, m_brushSecondaryColor, live);
    };
    auto after = (action == Trim || action == Erase) && live
        ? finishVectorTrim(live, *before, samples, count, radius, dirty, action == Erase)
        : edit(*before, Action(action), samples, count, size, color, radius, dirty, paint);
    if (!after) return false;
    if (action == Draw && hasSelection()) {
        auto clipped = std::make_shared<Drawing>(*before);
        Drawing selected;
        const auto mask = vectorSelectionRegion(m_selection, paintingBounds());
        if (!splitRegion(Drawing{{after->strokes.last()}}, mask, nullptr, &selected, dirty) ||
            selected.strokes.isEmpty()) return false;
        clipped->strokes += selected.strokes;
        if (!validDrawing(*clipped)) return false;
        after = std::move(clipped);
    }
    dirty &= paintingBounds();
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

namespace {
bool smallRepaint(const QRect &dirty)
{
    return qint64(dirty.width()) * dirty.height() <= 1024 * 1024;
}

// A move can put the original and the replacement hundreds of thousands of
// pixels apart. Repaint old tiles (including erased ink) and new impressions
// without materializing the empty rectangle between them.
QRegion vectorRepaintArea(const reverie::ink::Drawing &drawing, KisPaintDeviceSP dev, const QRect &dirty)
{
    if (smallRepaint(dirty)) return QRegion(dirty);
    QRegion area = dev->region().toQRegion().intersected(dirty);
    for (const auto &line : drawing.strokes) {
        if (!line.bounds.intersects(dirty)) continue;
        if (!line.ink.isEmpty()) {
            for (const auto &patch : line.ink) area += patch.rect.intersected(dirty);
            continue;
        }
        // Untextured round ink has only a centreline. Bound each short
        // stretch separately so a diagonal does not allocate its entire box.
        for (int i = 0; i < line.points.size(); ++i) {
            const auto &a = line.points[qMax(i - 1, 0)];
            const auto &b = line.points[i];
            const auto delta = b.pos - a.pos;
            const int steps = qMax(1, qCeil(qMax(qAbs(delta.x()), qAbs(delta.y())) / 256));
            const double pad = .5 * qMax(a.width, b.width) + 1;
            QPointF start = a.pos;
            for (int j = 1; j <= steps; ++j) {
                const auto end = a.pos + delta * (double(j) / steps);
                area += QRectF(start, end).normalized().adjusted(-pad, -pad, pad, pad).toAlignedRect() & dirty;
                start = end;
            }
        }
    }
    return area;
}
} // namespace

bool renderVectorRegion(const reverie::ink::Drawing &drawing, KisPaintDeviceSP dev, const QRect &dirty)
{
    if (drawing.strokes.isEmpty()) {
        dev->clear();
        return true;
    }
    bool ok = true;
    reverie::sparse::forEachBlock(vectorRepaintArea(drawing, dev, dirty), [&](const QRect &rect) {
        if (!ok) return;
        QImage tile(rect.size(), QImage::Format_ARGB32);
        if (tile.isNull()) { ok = false; return; }
        reverie::ink::render(drawing, tile, rect.topLeft());
        dev->convertFromQImage(tile, nullptr, rect.x(), rect.y());
    });
    return ok;
}

reverie::ink::Region vectorSelectionRegion(KisSelectionSP selection, const QRect &canvas)
{
    using namespace reverie::ink;
    if (!selection) return {};
    auto pixels = selection->pixelSelection();
    return {selection->selectedExactRect() & canvas, [pixels](QPoint origin) {
        if (!pixels) return QImage();
        QImage alpha(TileSide, TileSide, QImage::Format_Alpha8);
        if (alpha.isNull()) throw std::bad_alloc();
        pixels->readBytes(alpha.bits(), origin.x(), origin.y(), TileSide, TileSide);
        return alpha;
    }};
}

namespace {
// Stage the replacement pixels before opening any document transactions.
// A failed split, invalid transform or oversized archive leaves every target intact.
struct VectorChange {
    KisNodeSP node;
    KisPaintDeviceSP device, pixels;
    reverie::ink::Snapshot before, after;
    QRect dirty;

    bool prepare(KisNodeSP target, reverie::ink::Snapshot updated, QRect area)
    {
        node = target;
        device = node->paintDevice();
        before = reverie::vectorInk(node.data());
        if (!before || !device || !device->dataManager() || device->dataManager()->hasCurrentMemento()) return false;
        after = std::move(updated);
        dirty = area;
        pixels = new KisPaintDevice(device->colorSpace());
        return renderVectorRegion(*after, pixels, dirty);
    }

    KUndo2Command *command()
    {
        const auto label = kundo2_i18n("Vector ink");
        KisTransaction txn(label, device);
        KisPainter painter(device);
        painter.setCompositeOpId(COMPOSITE_COPY);
        const auto parts = smallRepaint(dirty)
            ? QRegion(dirty)
            : (device->region().toQRegion() | pixels->region().toQRegion()).intersected(dirty);
        reverie::sparse::forEachBlock(parts, [&](const QRect &r) {
            painter.bitBlt(r.topLeft(), pixels, r);
        });
        painter.end();
        device->setDirty(QVector<QRect>(parts.begin(), parts.end()));
        return new ReverieCompositeCommand(label, {
            txn.endAndTake(), new InkCommand(node, before, after)
        });
    }
};
} // namespace

bool ReverieCore::prepareVectorTransforms(const QVector<int> &indices, const QTransform &matrix,
                                           bool copyOnly, QVector<KUndo2Command *> &children)
{
    using namespace reverie::ink;
    QVector<VectorChange> pending;
    const auto canvas = paintingBounds();
    for (int index : indices) {
        const auto &e = m_layers[index];
        if (e.nodeType != NodeTypeVector) continue;
        if (m_collabActive || !e.node || !e.node->isEditable()) return false;
        const auto before = reverie::vectorInk(e.node);
        if (!before) return false;
        const auto selection = hasSelection() ? vectorSelectionRegion(m_selection, canvas) : Region{};
        auto after = std::make_shared<Drawing>();
        QRect dirty;
        if (!transformRegion(*before, selection, matrix, copyOnly, *after, dirty)) return false;
        dirty &= canvas;
        if (dirty.isEmpty()) continue;
        VectorChange change;
        if (!change.prepare(KisNodeSP(e.node), after, dirty)) return false;
        pending.append(std::move(change));
    }
    for (auto &change : pending) {
        children.append(change.command());
        bumpLayerThumbGen(change.node.data());
    }
    return true;
}

KUndo2Command *makeVectorSelectionCommand(KisNodeSP source, KisNodeSP dest, KisSelectionSP selection,
                                         const QRect &canvas, bool cut, bool &success)
{
    using namespace reverie::ink;
    success = false;
    const auto before = reverie::vectorInk(source.data());
    if (!before || (cut && !source->isEditable())) return nullptr;
    auto remaining = std::make_shared<Drawing>();
    auto selected = std::make_shared<Drawing>();
    QRect dirty;
    if (!splitRegion(*before, vectorSelectionRegion(selection, canvas), cut ? remaining.get() : nullptr,
                     dest ? selected.get() : nullptr, dirty)) return nullptr;
    dirty &= canvas;
    if (dirty.isEmpty()) return nullptr;
    if (dest) {
        if (selected->strokes.isEmpty() || !renderVectorRegion(*selected, dest->paintDevice(), dirty))
            return nullptr;
        reverie::setVectorInk(dest.data(), selected);
        dest->paintDevice()->setDirty(dirty);
    }
    VectorChange change;
    if (cut && !change.prepare(source, remaining, dirty)) return nullptr;
    success = true;
    return cut ? change.command() : nullptr;
}

bool ReverieCore::clearVectorRegion(const QVector<QPoint> &points)
{
    using namespace reverie::ink;
    auto *node = m_layers[m_currentLayer].node;
    if (!m_document || m_collabActive || !node || !node->isEditable()) return false;
    const auto canvas = paintingBounds();
    auto before = reverie::vectorInk(node);
    if (!before) return false;
    const QPolygon polygon(points);
    const auto selection = hasSelection() ? vectorSelectionRegion(m_selection, canvas) : Region{};
    Region mask{polygon.boundingRect().intersected(canvas), [&](QPoint origin) {
        QImage alpha(TileSide, TileSide, QImage::Format_Alpha8);
        if (alpha.isNull()) throw std::bad_alloc();
        alpha.fill(0);
        QPainter painter(&alpha);
        painter.translate(-origin);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setPen(Qt::NoPen);
        painter.setBrush(Qt::white);
        painter.drawPolygon(polygon);
        if (selection.tile) {
            painter.setCompositionMode(QPainter::CompositionMode_DestinationIn);
            painter.drawImage(origin, selection.tile(origin));
        }
        painter.end();
        return alpha;
    }};
    auto after = std::make_shared<Drawing>();
    QRect dirty;
    if (!splitRegion(*before, mask, after.get(), nullptr, dirty) || dirty.isEmpty()) return false;
    VectorChange change;
    if (!change.prepare(KisNodeSP(node), after, dirty)) return false;
    pushUndoCommand(change.command());
    bumpLayerThumbGen(node);
    markDirty(dirty);
    return true;
}
