// SPDX-License-Identifier: GPL-3.0-or-later
#include "ReverieCoreInternal.h"

namespace {
bool canReference(const ReverieCore::LayerEntry &e)
{
    return e.node && !e.background && !e.isGroup && !e.isStrokeLayer && !e.uuid.isEmpty() &&
           (e.nodeType == ReverieCore::NodeTypePaint || e.nodeType == ReverieCore::NodeTypeVector);
}

// A document has one reference. Switching it is a single undo step. UUIDs
// survive a reorder or undoing a deletion, and a duplicate gets a fresh UUID.
class ReferenceCommand final : public KUndo2Command {
public:
    ReferenceCommand(QString &current, const QString &next, std::mutex &mutex)
        : KUndo2Command(kundo2_i18n("Reference layer")), m_current(current),
          m_before(current), m_after(next), m_mutex(mutex) {}

    void redo() override { assign(m_after); }
    void undo() override { assign(m_before); }

private:
    void assign(const QString &id)
    {
        std::lock_guard<std::mutex> lock(m_mutex);
        m_current = id;
    }

    QString &m_current;
    const QString m_before, m_after;
    std::mutex &m_mutex;
};
}

int ReverieCore::referenceLayerIndex() const
{
    const int index = layerIndexByUuid(m_referenceLayerUuid);
    return index > 0 && index < m_layers.size() && canReference(m_layers[index]) ? index : -1;
}

bool ReverieCore::setReferenceLayer(quint64 id, bool enabled)
{
    if (!m_document || !id || m_collabActive || isTransformPreviewOpen()) return false;
    for (int index = 1; index < m_layers.size(); ++index) {
        const auto &entry = m_layers[index];
        if (layerId(index) != id || !canReference(entry)) continue;
        if (!enabled && entry.uuid != m_referenceLayerUuid) return false;
        const QString next = enabled ? entry.uuid : QString();
        if (next != m_referenceLayerUuid) {
            pushUndoCommand(new ReferenceCommand(m_referenceLayerUuid, next, m_layerMirrorMutex));
        }
        return true;
    }
    return false;
}

// Read only the named layer's ink, independent of visibility, opacity or locks.
// Never fall back to a different layer if the reference was removed in flight.
KisPaintDeviceSP ReverieCore::samplingDevice(int sampleLayers, KisPaintDeviceSP current)
{
    if (sampleLayers == SampleCurrent) return current;
    if (sampleLayers == SampleAll) return mergedProjectionDevice();
    if (sampleLayers != SampleReference) return {};
    const int index = referenceLayerIndex();
    return index < 0 ? KisPaintDeviceSP() : layerPaintDeviceFor(m_layers[index]);
}

quint32 ReverieCore::pickLayerArgb(int x, int y, int sampleLayers) const
{
    if (!m_document || !m_document->bounds().contains(x, y)) return 0;
    const int index = sampleLayers == SampleReference ? referenceLayerIndex() :
                      sampleLayers == SampleCurrent ? m_currentLayer : -1;
    if (index < 0 || index >= m_layers.size()) return 0;
    const auto dev = layerPaintDeviceFor(m_layers[index]);
    if (!dev) return 0;
    if (dev->pixelSize() == 1) {
        quint8 value = 0;
        dev->readBytes(&value, x, y, 1, 1);
        return qRgb(value, value, value);
    }
    if (dev->pixelSize() != 4) return 0;
    quint8 pixel[4];
    dev->readBytes(pixel, x, y, 1, 1);
    return pixel[3] ? qRgb(pixel[2], pixel[1], pixel[0]) : 0;
}
