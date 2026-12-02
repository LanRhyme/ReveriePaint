/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

#include "ReverieCore.h"
#include "ReverieCoreInternal.h"
#include "RenderLockGate.h"
#include "PuppetWarpEngine.h"

#include <kis_image.h>
#include <kis_paint_device.h>
#include <kis_paint_layer.h>
#include <kis_painter.h>
#include <kis_selection.h>
#include <kis_pixel_selection.h>
#include <kis_transaction.h>
#include <kis_default_bounds.h>
#include <kis_undo_adapter.h>
#include <KoCompositeOpRegistry.h>

#include <cstring>
#include <vector>

namespace {
class ScopedImageBarrierLock {
public:
    explicit ScopedImageBarrierLock(KisImageSP image) : m_image(image)
    {
        if (m_image) {
            if (reverie::mayWaitForImage(m_image->locked())) {
                m_image->waitForDone();
            }
            m_image->barrierLock(m_image->locked());
        }
    }
    ~ScopedImageBarrierLock() { release(); }
    ScopedImageBarrierLock(const ScopedImageBarrierLock &) = delete;
    ScopedImageBarrierLock &operator=(const ScopedImageBarrierLock &) = delete;
    void release()
    {
        if (m_image) {
            m_image->unlock();
            m_image = KisImageSP();
        }
    }
private:
    KisImageSP m_image;
};
} // namespace

static std::vector<PuppetWarpEngine::Pin> parsePuppetPins(const float *pinsFlat, int pinCount)
{
    std::vector<PuppetWarpEngine::Pin> pins;
    if (!pinsFlat || pinCount <= 0) return pins;
    pins.reserve(size_t(pinCount));
    for (int i = 0; i < pinCount; ++i) {
        const float *p = pinsFlat + i * 7;
        PuppetWarpEngine::Pin pin;
        pin.restX = p[0];
        pin.restY = p[1];
        pin.curX = p[2];
        pin.curY = p[3];
        pin.rotRad = p[4];
        pin.rotLocked = (p[5] != 0.0f);
        pin.depth = int(std::lround(p[6]));
        pins.push_back(pin);
    }
    return pins;
}

void ReverieCore::puppetWarpClear()
{
    if (m_puppetEngine) {
        delete m_puppetEngine;
        m_puppetEngine = nullptr;
    }
}

bool ReverieCore::puppetWarpBuildMesh(int density, float expansion,
                                      int &outNumVerts, int &outNumTris,
                                      QVector<float> &outVerts, QVector<int> &outTriIndices)
{
    outNumVerts = 0;
    outNumTris = 0;
    outVerts.clear();
    outTriIndices.clear();

    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image || !m_previewTempDevice) {
        return false;
    }

    const QRect canvasRect(0, 0, image->width(), image->height());
    const QRect srcRect = m_previewTempDevice->exactBounds().intersected(canvasRect);
    if (srcRect.isEmpty() || m_previewTempDevice->pixelSize() != 4) {
        return false;
    }

    const int sw = srcRect.width();
    const int sh = srcRect.height();
    std::vector<uint8_t> srcBgra(size_t(sw) * sh * 4);
    m_previewTempDevice->readBytes(srcBgra.data(), srcRect.x(), srcRect.y(), sw, sh);

    if (!m_puppetEngine) {
        m_puppetEngine = new PuppetWarpEngine();
    }
    if (!m_puppetEngine->buildMeshFromRgbaBounds(srcBgra.data(), sw * 4, srcRect, density, expansion)) {
        puppetWarpClear();
        return false;
    }

    outNumVerts = m_puppetEngine->numVerts();
    outNumTris = m_puppetEngine->numTris();
    RPC_LOG("PuppetWarp buildMesh: src=(%d,%d %dx%d) density=%d verts=%d tris=%d comps=%d fbQuads=%d",
            srcRect.x(), srcRect.y(), sw, sh, density, outNumVerts, outNumTris,
            m_puppetEngine->numComponents(), m_puppetEngine->fallbackQuadsAdded());
    const auto &rv = m_puppetEngine->restVerts();
    outVerts.resize(int(rv.size()));
    std::memcpy(outVerts.data(), rv.data(), rv.size() * sizeof(float));

    const auto &tris = m_puppetEngine->tris();
    outTriIndices.resize(outNumTris * 3);
    for (int t = 0; t < outNumTris; ++t) {
        outTriIndices[t * 3] = tris[t].v[0];
        outTriIndices[t * 3 + 1] = tris[t].v[1];
        outTriIndices[t * 3 + 2] = tris[t].v[2];
    }
    return true;
}

bool ReverieCore::puppetWarpSolve(const float *pinsFlat, int pinCount,
                                  QVector<float> &outDeformedVerts, QVector<int> &outTriOrder)
{
    if (!m_puppetEngine) {
        return false;
    }
    const auto pins = parsePuppetPins(pinsFlat, pinCount);
    if (!m_puppetEngine->solve(pins, /*iterations=*/6)) {
        return false;
    }
    const auto &dv = m_puppetEngine->deformedVerts();
    outDeformedVerts.resize(int(dv.size()));
    std::memcpy(outDeformedVerts.data(), dv.data(), dv.size() * sizeof(float));

    const auto &order = m_puppetEngine->triOrder();
    outTriOrder.resize(int(order.size()));
    std::memcpy(outTriOrder.data(), order.data(), order.size() * sizeof(int));
    return true;
}

bool ReverieCore::puppetWarpCommitLayers(const QVector<int> &layers, const float *pinsFlat, int pinCount)
{
    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image || !m_puppetEngine) {
        return false;
    }
    const auto pins = parsePuppetPins(pinsFlat, pinCount);
    if (!m_puppetEngine->solve(pins, /*iterations=*/12)) {
        return false;
    }

    const QRect canvasRect(0, 0, image->width(), image->height());
    const QRect dstBounds = m_puppetEngine->computeDeformedBounds().intersected(canvasRect);

    // Clipboard paste path (when m_isClipboardTransform is active)
    if (m_isClipboardTransform && m_previewTempDevice) {
        const QRect srcRect = m_previewTempDevice->exactBounds().intersected(canvasRect);
        KisPaintDeviceSP dstTemp = new KisPaintDevice(image->colorSpace());
        dstTemp->setDefaultBounds(new KisDefaultBounds(image));
        if (!srcRect.isEmpty() && !dstBounds.isEmpty() && m_previewTempDevice->pixelSize() == 4) {
            std::vector<uint8_t> srcBgra(size_t(srcRect.width()) * srcRect.height() * 4);
            m_previewTempDevice->readBytes(srcBgra.data(), srcRect.x(), srcRect.y(), srcRect.width(), srcRect.height());
            std::vector<uint8_t> dstBgra(size_t(dstBounds.width()) * dstBounds.height() * 4, 0);
            m_puppetEngine->rasterizeToBgra(srcBgra.data(), srcRect.width() * 4, srcRect,
                                            dstBgra.data(), dstBounds.width() * 4, dstBounds);
            dstTemp->writeBytes(dstBgra.data(), dstBounds.x(), dstBounds.y(), dstBounds.width(), dstBounds.height());
        }
        puppetWarpClear();
        return commitClipboardTransformDevice(dstTemp);
    }

    if (!m_previewTransactions.isEmpty() || m_previewTransaction) {
        cancelTransformPreview();
    }

    QVector<KisPaintDeviceSP> devices;
    QVector<int> deviceLayerIndices;
    collectTransformTargets(layers, devices, deviceLayerIndices);
    if (devices.isEmpty()) {
        puppetWarpClear();
        return false;
    }

    QVector<KisPaintDeviceSP> deviceCollabBefore;
    deviceCollabBefore.reserve(deviceLayerIndices.size());
    for (int idx : deviceLayerIndices) {
        deviceCollabBefore.append(collabSnapshotLayerBefore(idx));
    }

    const bool activeSel = hasSelection();
    invalidateRedoState("transform-puppet-warp");

    QVector<KUndo2Command *> children;
    QVector<QPair<int, KisPaintDeviceSP>> collabBatch;
    {
        ScopedImageBarrierLock lock(image);
        for (int di = 0; di < devices.size(); ++di) {
            KisPaintDeviceSP device = devices[di];
            if (!device) continue;
            const quint32 pixSize = device->pixelSize();
            KisTransaction *txn = nullptr;

            if (activeSel) {
                const QRect selBounds = m_selection->selectedExactRect().intersected(canvasRect);
                if (selBounds.isEmpty()) continue;

                KisPaintDeviceSP temp = new KisPaintDevice(device->colorSpace());
                temp->setDefaultBounds(new KisDefaultBounds(image));
                {
                    KisPainter p0(temp);
                    p0.setSelection(m_selection);
                    p0.bitBlt(selBounds.topLeft(), device, selBounds);
                    p0.end();
                }
                const QRect srcRect = temp->exactBounds().intersected(canvasRect);
                if (srcRect.isEmpty()) continue;

                txn = new KisTransaction(kundo2_i18n("Puppet Warp"), device, nullptr, -1, nullptr);
                device->clearSelection(m_selection);

                if (!dstBounds.isEmpty()) {
                    if (pixSize == 4) {
                        std::vector<uint8_t> srcBgra(size_t(srcRect.width()) * srcRect.height() * 4);
                        temp->readBytes(srcBgra.data(), srcRect.x(), srcRect.y(), srcRect.width(), srcRect.height());
                        std::vector<uint8_t> dstBgra(size_t(dstBounds.width()) * dstBounds.height() * 4, 0);
                        m_puppetEngine->rasterizeToBgra(srcBgra.data(), srcRect.width() * 4, srcRect,
                                                        dstBgra.data(), dstBounds.width() * 4, dstBounds);
                        KisPaintDeviceSP dstTemp = new KisPaintDevice(device->colorSpace());
                        dstTemp->setDefaultBounds(new KisDefaultBounds(image));
                        dstTemp->writeBytes(dstBgra.data(), dstBounds.x(), dstBounds.y(),
                                            dstBounds.width(), dstBounds.height());
                        KisPainter p2(device);
                        p2.setCompositeOpId(COMPOSITE_OVER);
                        p2.bitBlt(dstBounds.topLeft(), dstTemp, dstBounds);
                        p2.end();
                    } else if (pixSize == 1) {
                        std::vector<uint8_t> srcA(size_t(srcRect.width()) * srcRect.height());
                        temp->readBytes(srcA.data(), srcRect.x(), srcRect.y(), srcRect.width(), srcRect.height());
                        std::vector<uint8_t> dstA(size_t(dstBounds.width()) * dstBounds.height(), 0);
                        m_puppetEngine->rasterizeToAlpha8(srcA.data(), srcRect.width(), srcRect,
                                                          dstA.data(), dstBounds.width(), dstBounds);
                        KisPaintDeviceSP dstTemp = new KisPaintDevice(device->colorSpace());
                        dstTemp->setDefaultBounds(new KisDefaultBounds(image));
                        dstTemp->writeBytes(dstA.data(), dstBounds.x(), dstBounds.y(),
                                            dstBounds.width(), dstBounds.height());
                        KisPainter p2(device);
                        p2.setCompositeOpId(COMPOSITE_OVER);
                        p2.bitBlt(dstBounds.topLeft(), dstTemp, dstBounds);
                        p2.end();
                    }
                }
            } else {
                const QRect srcRect = device->exactBounds().intersected(canvasRect);
                if (srcRect.isEmpty()) continue;

                txn = new KisTransaction(kundo2_i18n("Puppet Warp"), device, nullptr, -1, nullptr);
                if (pixSize == 4) {
                    std::vector<uint8_t> srcBgra(size_t(srcRect.width()) * srcRect.height() * 4);
                    device->readBytes(srcBgra.data(), srcRect.x(), srcRect.y(), srcRect.width(), srcRect.height());
                    device->clear();
                    if (!dstBounds.isEmpty()) {
                        std::vector<uint8_t> dstBgra(size_t(dstBounds.width()) * dstBounds.height() * 4, 0);
                        m_puppetEngine->rasterizeToBgra(srcBgra.data(), srcRect.width() * 4, srcRect,
                                                        dstBgra.data(), dstBounds.width() * 4, dstBounds);
                        device->writeBytes(dstBgra.data(), dstBounds.x(), dstBounds.y(),
                                           dstBounds.width(), dstBounds.height());
                    }
                } else if (pixSize == 1) {
                    std::vector<uint8_t> srcA(size_t(srcRect.width()) * srcRect.height());
                    device->readBytes(srcA.data(), srcRect.x(), srcRect.y(), srcRect.width(), srcRect.height());
                    device->clear();
                    if (!dstBounds.isEmpty()) {
                        std::vector<uint8_t> dstA(size_t(dstBounds.width()) * dstBounds.height(), 0);
                        m_puppetEngine->rasterizeToAlpha8(srcA.data(), srcRect.width(), srcRect,
                                                          dstA.data(), dstBounds.width(), dstBounds);
                        device->writeBytes(dstA.data(), dstBounds.x(), dstBounds.y(),
                                           dstBounds.width(), dstBounds.height());
                    }
                }
            }

            device->setDirty();
            if (txn) {
                children << txn->endAndTake();
                delete txn;
                if (deviceCollabBefore[di]) {
                    collabBatch.append(qMakePair(deviceLayerIndices[di], deviceCollabBefore[di]));
                }
            }
        }

        if (!children.isEmpty() && activeSel && m_selection && m_selection->pixelSelection()) {
            KisPixelSelectionSP sel = m_selection->pixelSelection();
            const QRect selSrcRect = sel->selectedExactRect().intersected(canvasRect);
            if (!selSrcRect.isEmpty()) {
                std::vector<uint8_t> srcA(size_t(selSrcRect.width()) * selSrcRect.height());
                sel->readBytes(srcA.data(), selSrcRect.x(), selSrcRect.y(), selSrcRect.width(), selSrcRect.height());
                sel->clear();
                if (!dstBounds.isEmpty()) {
                    std::vector<uint8_t> dstA(size_t(dstBounds.width()) * dstBounds.height(), 0);
                    m_puppetEngine->rasterizeToAlpha8(srcA.data(), selSrcRect.width(), selSrcRect,
                                                      dstA.data(), dstBounds.width(), dstBounds);
                    sel->writeBytes(dstA.data(), dstBounds.x(), dstBounds.y(),
                                    dstBounds.width(), dstBounds.height());
                }
                m_selection->updateProjection();
            }
        }
        lock.release();
    }

    puppetWarpClear();

    if (children.isEmpty()) {
        return false;
    }

    recompositeProjection();
    markDirty();
    if (m_undoCaptureEnabled) {
        image->undoAdapter()->addCommand(
            new ReverieCompositeCommand(kundo2_i18n("Puppet Warp"), children));
        m_redoCount = 0;
    } else {
        qDeleteAll(children);
    }
    if (!collabBatch.isEmpty()) {
        collabRecordLayerPixelBatch(collabBatch);
    }
    return true;
}
