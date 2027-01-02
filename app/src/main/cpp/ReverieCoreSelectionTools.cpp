/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

/* ============================================================
 * ReverieCoreSelectionTools.cpp - Selection tools: magic wand, select-similar, contiguous fill, color-distance
 * (part of the ReverieCore module split; shared helpers live in
 * ReverieCoreInternal.h, public API in ReverieCore.h)
 * ============================================================ */
#include "ReverieCoreInternal.h"
#include "RenderLockGate.h"
#include "InfiniteEdit.h"
#include "ReverieCoreColorSpaceHook.h"

namespace {
template<class Paint>
void selectSparsePath(ReverieCore *core, KisImageSP image, const QRect &bounds, Paint paint)
{
    const int mode = core->selectionMode();
    if (!core->hasSelection() && (mode == ReverieCore::SelSubtract || mode == ReverieCore::SelIntersect)) return;
    const auto area = bounds.intersected(core->paintingBounds());
    if (area.isEmpty() || qint64(area.width()) * area.height() > 64 * 1024 * 1024) return;
    KisSelectionSP selection = new KisSelection(
        new KisSelectionDefaultBounds(image->projection()), toQShared(new KisImageResolutionProxy(image)));
    QImage mask(512, 512, QImage::Format_Alpha8);
    if (mask.isNull()) return;
    reverie::sparse::forEachBlock(QRegion(area), [&](const QRect &r) {
        mask.fill(0);
        QPainter painter(&mask);
        painter.setRenderHint(QPainter::Antialiasing, true);
        painter.setBrush(Qt::white);
        painter.setPen(Qt::NoPen);
        painter.translate(-r.topLeft());
        paint(painter);
        painter.end();
        if (r.width() == mask.bytesPerLine()) {
            selection->pixelSelection()->writeBytes(mask.constBits(), r);
        } else {
            for (int row = 0; row < r.height(); ++row) {
                selection->pixelSelection()->writeBytes(mask.constScanLine(row), r.x(), r.y() + row, r.width(), 1);
            }
        }
    });
    core->applyInfiniteSelection(selection, mode);
}
} // namespace

void ReverieCore::selectShape(int kind, int x1, int y1, int x2, int y2)
{
    KisImageSP image = m_document;
    if (!image) return;
    if (m_infiniteCanvas) {
        const auto area = paintingBounds();
        const int left = qBound(area.left(), qMin(x1, x2), area.right());
        const int top = qBound(area.top(), qMin(y1, y2), area.bottom());
        const int right = qBound(left + 1, qMax(x1, x2), area.right() + 1);
        const int bottom = qBound(top + 1, qMax(y1, y2), area.bottom() + 1);
        const QRect rect(left, top, right - left, bottom - top);
        selectSparsePath(this, image, rect, [&](QPainter &p) {
            if (kind == 1) p.drawEllipse(rect);
            else p.drawRect(rect);
        });
        return;
    }
    const int iw = image->width();
    const int ih = image->height();
    const KisSelectionSP oldSel = m_selection;
    const QVector<quint8> oldMask = readSelectionMaskBytes(image, oldSel);
    const int rx = qBound(0, qMin(x1, x2), iw - 1);
    const int ry = qBound(0, qMin(y1, y2), ih - 1);
    const int rw = qBound(1, qAbs(x2 - x1), iw - rx);
    const int rh = qBound(1, qAbs(y2 - y1), ih - ry);

    QImage maskImg(iw, ih, QImage::Format_Alpha8);
    maskImg.fill(Qt::transparent);

    QPainter painter(&maskImg);
    painter.setRenderHint(QPainter::Antialiasing, true);
    painter.setBrush(Qt::white);
    painter.setPen(Qt::NoPen);

    QRect r(rx, ry, rw, rh);
    if (kind == 1) { // Ellipse
        painter.drawEllipse(r);
    } else { // Rect
        painter.drawRect(r);
    }
    painter.end();

    const QVector<quint8> mask = qimageAlpha8ToMask(maskImg);

    QVector<quint8> finalMask;
    const int selMode = qBound(0, (int)m_selectionMode, 3);
    bool hasOld = hasSelection() && !oldMask.isEmpty();
    if (hasOld) {
        bool anyNonZero = false;
        for (quint8 b : oldMask) {
            if (b > 0) {
                anyNonZero = true;
                break;
            }
        }
        hasOld = anyNonZero;
    }
    if (selMode == ReverieCore::SelReplace || !hasOld) {
        if (selMode == ReverieCore::SelSubtract || selMode == ReverieCore::SelIntersect) {
            finalMask = QVector<quint8>(mask.size(), 0);
        } else {
            finalMask = mask;
        }
    } else {
        finalMask = combineSelectionMasks(oldMask, mask, selMode);
    }
    setSelection(selectionFromMask(image, finalMask, false));
    pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
    markDirty();
}


void ReverieCore::selectPolygon(const QVector<QPoint> &points)
{
    if (points.size() < 3) return;
    KisImageSP image = m_document;
    if (!image) return;
    if (m_infiniteCanvas) {
        const QPolygon polygon(points);
        selectSparsePath(this, image, polygon.boundingRect(), [&](QPainter &p) { p.drawPolygon(polygon); });
        return;
    }
    const int iw = image->width();
    const int ih = image->height();
    const KisSelectionSP oldSel = m_selection;
    const QVector<quint8> oldMask = readSelectionMaskBytes(image, oldSel);

    QImage maskImg(iw, ih, QImage::Format_Alpha8);
    maskImg.fill(Qt::transparent);

    QPainter painter(&maskImg);
    painter.setRenderHint(QPainter::Antialiasing, true);
    painter.setBrush(Qt::white);
    painter.setPen(Qt::NoPen);

    QPolygon poly;
    for (const QPoint &p : points) {
        poly << p;
    }
    painter.drawPolygon(poly);
    painter.end();

    const QVector<quint8> mask = qimageAlpha8ToMask(maskImg);

    QVector<quint8> finalMask;
    const int selMode = qBound(0, (int)m_selectionMode, 3);
    bool hasOld = hasSelection() && !oldMask.isEmpty();
    if (hasOld) {
        bool anyNonZero = false;
        for (quint8 b : oldMask) {
            if (b > 0) {
                anyNonZero = true;
                break;
            }
        }
        hasOld = anyNonZero;
    }
    if (selMode == ReverieCore::SelReplace || !hasOld) {
        if (selMode == ReverieCore::SelSubtract || selMode == ReverieCore::SelIntersect) {
            finalMask = QVector<quint8>(mask.size(), 0);
        } else {
            finalMask = mask;
        }
    } else {
        finalMask = combineSelectionMasks(oldMask, mask, selMode);
    }
    setSelection(selectionFromMask(image, finalMask, false));
    pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
    markDirty();
}



// Build a selection from a boolean mask (BFS / global scan results).
// Install a new selection from a mask, honouring the current merge mode

void ReverieCore::selectContiguousAt(int x, int y, int tolerance, int sampleLayers, int expand, int feather, int closeGap, int smooth)
{
    if (m_infiniteCanvas) {
        if (beginSelectionPreview(false, x, y, tolerance, sampleLayers, expand, feather, closeGap, smooth))
            commitSelectionPreview();
        return;
    }
    ensureRgbU8DifferenceHook();
    KisImageSP image = m_document;
    if (!image) {
        return;
    }
    const int iw = image->width();
    const int ih = image->height();
    if (x < 0 || y < 0 || x >= iw || y >= ih) {
        return;
    }

    // A selection writes only to its mask. The current layer may itself be locked or vector ink.
    KisPaintDeviceSP sourceDevice = samplingDevice(sampleLayers, currentPaintDevice());
    if (!sourceDevice) return;

    const KisSelectionSP oldSel = m_selection;
    const QVector<quint8> oldMask = readSelectionMaskBytes(image, oldSel);
    bool hasOld = hasSelection() && !oldMask.isEmpty();
    if (hasOld) {
        bool any = false;
        for (quint8 b : oldMask) {
            if (b > 0) { any = true; break; }
        }
        hasOld = any;
    }

    const int clampedTol = qBound(1, tolerance, 100);

    KisPixelSelectionSP newPixelSel = new KisPixelSelection(new KisSelectionDefaultBounds(sourceDevice));
    KisFillPainter fillPainter(sourceDevice);
    fillPainter.setWidth(iw);
    fillPainter.setHeight(ih);
    fillPainter.setFillThreshold(clampedTol);
    fillPainter.setOpacitySpread(100);
    fillPainter.setAntiAlias(true);
    fillPainter.setFeather(0);
    fillPainter.setCloseGap(qBound(0, closeGap, 32));
    fillPainter.setSizemod(0);
    fillPainter.setUseCompositing(true);

    fillPainter.createFloodSelection(newPixelSel, x, y, sourceDevice,
        (m_selection ? m_selection->pixelSelection() : KisPixelSelectionSP()));

    QVector<quint8> rawMask(size_t(iw) * ih, 0);
    newPixelSel->readBytes(rawMask.data(), 0, 0, iw, ih);

    m_selModBaseMask = rawMask;
    m_selModHasMerge = (int(m_selectionMode) != int(SelReplace) && hasOld);
    m_selModMergeMode = int(m_selectionMode);
    m_selModPreMergeMask = m_selModHasMerge ? oldMask : QVector<quint8>();

    QVector<quint8> modMask = rawMask;
    applySelectionModifierPipeline(modMask, iw, ih, expand, smooth, feather);

    setSelectionFromMask(this, image, modMask, int(m_selectionMode));
    m_selModResultSel = m_selection;
    m_selModBaselineValid = true;
    pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
    markDirty();
}

void ReverieCore::selectSimilarAt(int x, int y, int tolerance, int sampleLayers, int expand, int feather, int smooth)
{
    if (m_infiniteCanvas) {
        if (beginSelectionPreview(true, x, y, tolerance, sampleLayers, expand, feather, 0, smooth))
            commitSelectionPreview();
        return;
    }
    KisImageSP image = m_document;
    if (!image) {
        return;
    }
    const int iw = image->width();
    const int ih = image->height();
    const KisSelectionSP oldSel = m_selection;
    const QVector<quint8> oldMask = readSelectionMaskBytes(image, oldSel);
    bool hasOld = hasSelection() && !oldMask.isEmpty();
    if (hasOld) {
        bool any = false;
        for (quint8 b : oldMask) {
            if (b > 0) { any = true; break; }
        }
        hasOld = any;
    }
    if (x < 0 || y < 0 || x >= iw || y >= ih) {
        return;
    }
    KisPaintDeviceSP device = samplingDevice(sampleLayers, currentPaintDevice());
    if (!device) return;
    // 图像被撤销宏锁住 (对称笔画进行中) 时不等: 锁住的调度器排不空, waitForDone 会卡死;
    // 锁住期间也没有 worker 在跑, 不存在要等的并发写者 (见 RenderLockGate.h)。
    if (sampleLayers != SampleAll && reverie::mayWaitForImage(image->locked())) {
        image->waitForDone();
    }
    QVector<quint8> bytes(size_t(iw) * ih * 4);
    device->readBytes(bytes.data(), 0, 0, iw, ih);
    const int tolSq = tolerance * tolerance;
    const int o0 = (y * iw + x) * 4;
    const int sR = bytes[o0 + 2];
    const int sG = bytes[o0 + 1];
    const int sB = bytes[o0];
    const int sA = bytes[o0 + 3];

    // Global scan: every pixel whose color is within tolerance (Krita's
    // similar-color selection, not connected-region limited). Direct byte
    // access avoids per-pixel qRgba/colorDistance overhead.
    QVector<quint8> rawMask(size_t(iw) * ih, 0);
    const size_t nPix = size_t(iw) * ih;
    size_t matched = 0;
    for (size_t i = 0; i < nPix; ++i) {
        const int o = int(i * 4);
        const int tA = bytes[o + 3];
        if (sA == 0 && tA == 0) {
            rawMask[i] = 255;
            ++matched;
            continue;
        }
        const int dr = bytes[o + 2] - sR, dg = bytes[o + 1] - sG, db = bytes[o] - sB;
        const int da = tA - sA;
        if (dr * dr + dg * dg + db * db + da * da <= tolSq) {
            rawMask[i] = 255;
            ++matched;
        }
    }
    m_selModBaseMask = rawMask;
    m_selModHasMerge = (int(m_selectionMode) != int(SelReplace) && hasOld);
    m_selModMergeMode = int(m_selectionMode);
    m_selModPreMergeMask = m_selModHasMerge ? oldMask : QVector<quint8>();

    if (matched == nPix && expand == 0 && smooth == 0 && feather == 0 && int(m_selectionMode) == int(SelReplace)) {
        this->setSelection(selectionFromMask(image, rawMask, true));
        m_selModResultSel = m_selection;
        m_selModBaselineValid = true;
        pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
        markDirty();
        return;
    }
    QVector<quint8> modMask = rawMask;
    applySelectionModifierPipeline(modMask, iw, ih, expand, smooth, feather);
    setSelectionFromMask(this, image, modMask, int(m_selectionMode));
    m_selModResultSel = m_selection;
    m_selModBaselineValid = true;
    pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
    markDirty();
}

bool ReverieCore::beginSelectionPreview(bool isSimilar, int x, int y, int tolerance, int sampleLayers,
                                        int expand, int feather, int closeGap, int smooth)
{
    ensureRgbU8DifferenceHook();
    KisImageSP image = m_document;
    if (!image) return false;
    if (m_selPreview.active) {
        cancelSelectionPreview();
    }
    QRect window = image->bounds(), openLimit;
    KisPaintDeviceSP sourceDevice;
    if (m_infiniteCanvas) {
        if (!prepareInfiniteSample(x, y, sampleLayers, currentPaintDevice(), false,
                                   window, openLimit, sourceDevice)) return false;
    } else {
        if (!window.contains(x, y)) return false;
        sourceDevice = samplingDevice(sampleLayers, currentPaintDevice());
    }
    if (!sourceDevice || (isSimilar && sourceDevice->pixelSize() != 4 && sourceDevice->pixelSize() != 1)) {
        return false;
    }
    const int iw = window.width(), ih = window.height();

    m_selPreview.active = true;
    m_selPreview.window = window;
    m_selPreview.openLimit = openLimit;
    m_selPreview.isSimilar = isSimilar;
    m_selPreview.x = x - window.x();
    m_selPreview.y = y - window.y();
    m_selPreview.expand = expand;
    m_selPreview.feather = feather;
    m_selPreview.closeGap = closeGap;
    m_selPreview.smooth = smooth;
    m_selPreview.oldSel = m_selection;
    m_selPreview.oldMask = m_infiniteCanvas ? QVector<quint8>() : readSelectionMaskBytes(image, m_selection);
    m_selPreview.oldHasSelection = hasSelection() && !m_selPreview.oldMask.isEmpty();
    if (m_selPreview.oldHasSelection) {
        bool any = false;
        for (quint8 b : m_selPreview.oldMask) {
            if (b > 0) { any = true; break; }
        }
        m_selPreview.oldHasSelection = any;
    }
    m_selPreview.rawMask.clear();
    m_selPreview.sourceDevice = sourceDevice;
    m_selPreview.similarSourceBytes.clear();

    if (isSimilar) {
        if (sampleLayers != SampleAll && reverie::mayWaitForImage(image->locked())) {
            image->waitForDone();
        }
        m_selPreview.similarSourceBytes.resize(size_t(iw) * ih * 4);
        sourceDevice->readBytes(m_selPreview.similarSourceBytes.data(), 0, 0, iw, ih);
        if (sourceDevice->pixelSize() == 1) {
            auto *p = m_selPreview.similarSourceBytes.data();
            for (int i = iw * ih - 1; i >= 0; --i) {
                const auto gray = p[i];
                p[4*i] = p[4*i + 1] = p[4*i + 2] = gray;
                p[4*i + 3] = 255;
            }
        }
    }

    updateSelectionPreview(tolerance);
    return true;
}

void ReverieCore::updateSelectionPreview(int tolerance)
{
    if (!m_selPreview.active || !m_document) return;
    KisImageSP image = m_document;
    const int iw = m_selPreview.window.width();
    const int ih = m_selPreview.window.height();
    const auto &sourceDevice = m_selPreview.sourceDevice;
    if (!sourceDevice) return;

    // Restore pre-preview selection so setSelectionFromMask / createFloodSelection
    // combines against the original selection state rather than the previous preview.
    if (!m_infiniteCanvas) {
        if (m_selPreview.oldSel && !m_selPreview.oldMask.isEmpty()) {
            auto ps = m_selPreview.oldSel->pixelSelection();
            if (ps) ps->writeBytes(m_selPreview.oldMask.constData(), 0, 0, iw, ih);
        }
        setSelection(m_selPreview.oldSel);
    }

    const int clampedTol = qBound(1, tolerance, 100);
    if (!m_selPreview.isSimilar) {
        KisPixelSelectionSP newPixelSel = new KisPixelSelection(new KisSelectionDefaultBounds(sourceDevice));
        KisFillPainter fillPainter(sourceDevice);
        fillPainter.setWidth(iw);
        fillPainter.setHeight(ih);
        fillPainter.setFillThreshold(clampedTol);
        fillPainter.setOpacitySpread(100);
        fillPainter.setAntiAlias(true);
        fillPainter.setFeather(0);
        fillPainter.setCloseGap(qBound(0, m_selPreview.closeGap, 32));
        fillPainter.setSizemod(0);
        fillPainter.setUseCompositing(true);

        fillPainter.createFloodSelection(
            newPixelSel, m_selPreview.x, m_selPreview.y, m_selPreview.sourceDevice,
            (!m_infiniteCanvas && m_selection ? m_selection->pixelSelection() : KisPixelSelectionSP()));

        QVector<quint8> rawMask(size_t(iw) * ih, 0);
        newPixelSel->readBytes(rawMask.data(), 0, 0, iw, ih);
        m_selPreview.rawMask = rawMask;
        if (m_infiniteCanvas) return updateInfiniteSelectionPreview();
        QVector<quint8> modMask = rawMask;
        applySelectionModifierPipeline(modMask, iw, ih, m_selPreview.expand, m_selPreview.smooth, m_selPreview.feather);
        setSelectionFromMask(this, image, modMask, int(m_selectionMode));
    } else {
        const QVector<quint8> &bytes = m_selPreview.similarSourceBytes;
        const size_t nPix = size_t(iw) * ih;
        if (bytes.size() < int(nPix * 4)) return;
        const int tolSq = clampedTol * clampedTol;
        const int o0 = (m_selPreview.y * iw + m_selPreview.x) * 4;
        const int sR = bytes[o0 + 2];
        const int sG = bytes[o0 + 1];
        const int sB = bytes[o0];
        const int sA = bytes[o0 + 3];

        QVector<quint8> rawMask(nPix, 0);
        size_t matched = 0;
        for (size_t i = 0; i < nPix; ++i) {
            const int o = int(i * 4);
            const int tA = bytes[o + 3];
            if (sA == 0 && tA == 0) {
                rawMask[i] = 255;
                ++matched;
                continue;
            }
            const int dr = bytes[o + 2] - sR;
            const int dg = bytes[o + 1] - sG;
            const int db = bytes[o] - sB;
            const int da = tA - sA;
            if (dr * dr + dg * dg + db * db + da * da <= tolSq) {
                rawMask[i] = 255;
                ++matched;
            }
        }
        m_selPreview.rawMask = rawMask;
        if (m_infiniteCanvas) return updateInfiniteSelectionPreview();
        if (matched == nPix && m_selPreview.expand == 0 && m_selPreview.smooth == 0 &&
            m_selPreview.feather == 0 && int(m_selectionMode) == int(SelReplace)) {
            setSelection(selectionFromMask(image, rawMask, true));
        } else {
            QVector<quint8> modMask = rawMask;
            applySelectionModifierPipeline(modMask, iw, ih, m_selPreview.expand, m_selPreview.smooth, m_selPreview.feather);
            setSelectionFromMask(this, image, modMask, int(m_selectionMode));
        }
    }
    markDirty();
}

void ReverieCore::updateInfiniteSelectionPreview()
{
    auto &session = m_selPreview;
    const auto &mask = session.rawMask;
    const auto &window = session.window;
    const int w = window.width(), h = window.height();
    // A flood touching the sampling edge may be unbounded. Use the same
    // viewport limit as fill while retaining closed areas outside the view.
    bool open = false;
    for (int x = 0; x < w && !open; ++x) open = mask[x] || mask[(h - 1) * w + x];
    for (int y = 0; y < h && !open; ++y) open = mask[y * w] || mask[y * w + w - 1];
    const auto area = open ? window.intersected(session.openLimit) : window;
    KisSelectionSP raw = new KisSelection(
        new KisSelectionDefaultBounds(m_document->projection()), toQShared(new KisImageResolutionProxy(m_document)));
    for (int y = area.top(); y <= area.bottom(); ++y) {
        const auto *row = mask.constData() + (y - window.top()) * w + (area.left() - window.left());
        const auto *end = row + area.width();
        const auto *first = std::find_if(row, end, [](quint8 a) { return a != 0; });
        if (first == end) continue;
        while (end[-1] == 0) --end;
        raw->pixelSelection()->writeBytes(first, area.left() + int(first - row), y, int(end - first), 1);
    }
    session.rawSelection = raw;
    auto next = modifiedInfiniteSelection(raw, session.expand, session.smooth, session.feather);
    setSelection(mergedInfiniteSelection(session.oldSel, next, m_selectionMode));
}

void ReverieCore::commitSelectionPreview()
{
    if (!m_selPreview.active || !m_document) return;
    if (m_infiniteCanvas) {
        m_selModInfiniteBase = m_selPreview.rawSelection;
        m_selModInfiniteBefore = m_selPreview.oldSel;
        m_selModMergeMode = m_selectionMode;
        m_selModResultSel = m_selection;
        m_selModBaselineValid = true;
    } else if (!m_selPreview.rawMask.isEmpty()) {
        m_selModBaseMask = m_selPreview.rawMask;
        m_selModHasMerge = (int(m_selectionMode) != int(SelReplace) && m_selPreview.oldHasSelection);
        m_selModMergeMode = int(m_selectionMode);
        m_selModPreMergeMask = m_selModHasMerge ? m_selPreview.oldMask : QVector<quint8>();
        m_selModResultSel = m_selection;
        m_selModBaselineValid = true;
    }
    pushUndoCommand(new ReverieSelectionCommand(
        this, m_selPreview.oldSel, m_selPreview.oldMask,
        m_document->width(), m_document->height(), m_selection));
    m_selPreview = {};
}

void ReverieCore::cancelSelectionPreview()
{
    if (!m_selPreview.active) return;
    if (m_document) {
        if (!m_selPreview.oldSel) {
            setSelection(KisSelectionSP());
        } else {
            KisPixelSelectionSP ps = m_selPreview.oldSel->pixelSelection();
            if (ps && !m_selPreview.oldMask.isEmpty()) {
                ps->writeBytes(m_selPreview.oldMask.constData(), 0, 0,
                               m_document->width(), m_document->height());
            }
            setSelection(m_selPreview.oldSel);
        }
        markDirty();
    }
    if (!m_infiniteCanvas) {
        m_selModBaselineValid = false;
        m_selModResultSel.clear();
    }
    m_selPreview = {};
}

void ReverieCore::moveLayerContent(int dx, int dy)
{
    KisImageSP image = m_document;
    if (!image) return;
    if (m_infiniteCanvas && hasSelection()) {
        moveLayerContentLayers({m_currentLayer}, dx, dy);
        return;
    }
    if (!collabCanEditLayerIndex(m_currentLayer)) return;
    KisPaintDeviceSP device = currentPaintDevice();
    if (!device) return;
    if (dx == 0 && dy == 0) return;

    KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(m_currentLayer);
    const bool activeSel = hasSelection();

    if (activeSel) {
        // Krita MoveSelectionStrokeStrategy: cut selected pixels, shift them,
        // paste back, then shift the selection mask to follow.
        QRect selBounds = m_selection->selectedExactRect()
                              .intersected(paintingBounds());
        if (selBounds.isEmpty()) {
            return;
        }
        // 事务开在空选区校验之后(提前 return 会析构未提交事务并连带清掉撤销 revision)
        KisTransaction txn(kundo2_i18n("Move"), device);

        // 1. Extract selected pixels into a temporary device
        KisPaintDeviceSP temp = new KisPaintDevice(image->colorSpace());
        KisPainter gc(temp);
        reverie::edit::blit(gc, device, selBounds, m_infiniteCanvas, m_selection);
        gc.end();

        // 2. Clear the selected area on the original device
        reverie::edit::erase(device, m_selection, m_infiniteCanvas);

        // 3. Shift the temp pixels by (dx, dy) and composite back
        KisPainter p2(device);
        p2.setCompositeOpId(COMPOSITE_OVER);
        QRect tempBounds = temp->exactBounds();
        reverie::edit::blit(p2, temp, tempBounds, m_infiniteCanvas, {}, QPoint(dx, dy));
        p2.end();

        // 4. Shift the selection mask to follow the moved pixels
        KisPixelSelectionSP ps = m_selection->pixelSelection();
        if (ps) {
            KisPaintDeviceSP selTemp = new KisPaintDevice(*ps);
            ps->clear();
            KisPainter selP(ps);
            QRect stBounds = selTemp->exactBounds();
            reverie::edit::blit(selP, selTemp, stBounds, m_infiniteCanvas, {}, QPoint(dx, dy));
            selP.end();
            m_selection->updateProjection();
        }

        device->setDirty();
        recompositeProjection();
        markDirty();
        finishPixelTransaction(txn);
        collabRecordLayerPixelEdit(m_currentLayer, collabBefore, QRect());
    } else {
        // Krita MoveNormalNodeStrategy: shift the paint device offset.
        // This is a metadata-only operation — no pixel resampling, no artifacts.
        // We wrap it in a KisTransaction so undo restores the original offset.
        KisTransaction txn(kundo2_i18n("Move"), device);
        if (m_collabActive) {
            // 协同模式维持画布坐标系一致, 在像素级平移避免本地与远端偏移量错位
            KisPaintDeviceSP src(new KisPaintDevice(*device));
            const QRect ext = src->exactBounds();
            device->clear();
            if (!ext.isEmpty()) {
                KisPainter p(device);
                reverie::edit::blit(p, src, ext, m_infiniteCanvas, {}, QPoint(dx, dy));
                p.end();
            }
        } else {
            device->moveTo(device->x() + dx, device->y() + dy);
        }
        device->setDirty();
        recompositeProjection();
        markDirty();
        finishPixelTransaction(txn);
        collabRecordLayerPixelEdit(m_currentLayer, collabBefore, QRect());
    }
}

// Move several layers' content at once (multi-select): one composite undo
// step. An empty list moves the current layer only (same behaviour as
// moveLayerContent). Selection handling mirrors the single-layer path; the
// selection mask itself shifts only once for the whole group.
// ignoreSelection=true 时忽略用户选区, 始终整层平移 (分格内容移动等工具路径
// 使用, 避免工具行为被用户选区劫持); 默认 false 行为不变。
void ReverieCore::moveLayerContentLayers(const QVector<int> &layers, int dx, int dy, bool ignoreSelection)
{
    KisImageSP image = m_document;
    if (!image) return;
    if (dx == 0 && dy == 0) return;

    // Resolve target devices (deduped, groups skipped)
    QVector<KisPaintDeviceSP> devices;
    QVector<int> deviceLayerIndices;
    QVector<KisPaintDeviceSP> deviceCollabBefore;
    QVector<int> targets = layers.isEmpty() ? QVector<int>{m_currentLayer} : layers;
    for (int idx : targets) {
        if (idx < 0 || idx >= m_layers.size()) continue;
        if (m_layers[idx].nodeType == NodeTypeVector || !collabCanEditLayerIndex(idx)) continue;
        KisPaintDeviceSP dev = layerPaintDeviceFor(m_layers[idx]);
        if (!dev) continue;
        bool dup = false;
        for (const KisPaintDeviceSP &d : devices) {
            if (d.data() == dev.data()) {
                dup = true;
                break;
            }
        }
        if (!dup) {
            devices.append(dev);
            deviceLayerIndices.append(idx);
            deviceCollabBefore.append(collabSnapshotLayerBefore(idx));
        }
    }
    if (devices.isEmpty()) return;

    const bool activeSel = !ignoreSelection && hasSelection();
    QVector<KUndo2Command *> children;
    if (activeSel && m_infiniteCanvas && !m_selection->selectedExactRect().intersects(paintingBounds())) return;

    for (KisPaintDeviceSP device : devices) {
        invalidateRedoState("move-selection");
        KisTransaction *txn = new KisTransaction(kundo2_i18n("Move"), device, nullptr, -1, nullptr);
        if (activeSel) {
            // Krita MoveSelectionStrokeStrategy: cut selected pixels, shift
            // them, paste back
            QRect selBounds = m_selection->selectedExactRect()
                                  .intersected(paintingBounds());
            if (!selBounds.isEmpty()) {
                KisPaintDeviceSP temp = new KisPaintDevice(image->colorSpace());
                KisPainter gc(temp);
                reverie::edit::blit(gc, device, selBounds, m_infiniteCanvas, m_selection);
                gc.end();

                reverie::edit::erase(device, m_selection, m_infiniteCanvas);

                KisPainter p2(device);
                p2.setCompositeOpId(COMPOSITE_OVER);
                QRect tempBounds = temp->exactBounds();
                reverie::edit::blit(p2, temp, tempBounds, m_infiniteCanvas, {}, QPoint(dx, dy));
                p2.end();
            }
        } else if (m_collabActive) {
            KisPaintDeviceSP src(new KisPaintDevice(*device));
            const QRect ext = src->exactBounds();
            device->clear();
            if (!ext.isEmpty()) {
                KisPainter p(device);
                reverie::edit::blit(p, src, ext, m_infiniteCanvas, {}, QPoint(dx, dy));
                p.end();
            }
        } else {
            // Krita MoveNormalNodeStrategy: metadata-only offset shift
            device->moveTo(device->x() + dx, device->y() + dy);
        }
        device->setDirty();
        children << txn->endAndTake();
        delete txn;
    }

    // Shift the selection mask once so it follows the moved pixels
    if (activeSel && m_infiniteCanvas) {
        // Old undo entries may share this selection. Move a copy once for all layers.
        KisSelectionSP moved = new KisSelection(*m_selection);
        auto ps = moved->pixelSelection();
        ps->moveTo(QPoint(ps->x() + dx, ps->y() + dy));
        moved->updateProjection();
        children << new ReverieSelectionCommand(this, m_selection, {}, 0, 0, moved);
    } else if (activeSel) {
        KisPixelSelectionSP ps = m_selection->pixelSelection();
        if (ps) {
            KisPaintDeviceSP selTemp = new KisPaintDevice(*ps);
            ps->clear();
            KisPainter selP(ps);
            QRect stBounds = selTemp->exactBounds();
            reverie::edit::blit(selP, selTemp, stBounds, m_infiniteCanvas, {}, QPoint(dx, dy));
            selP.end();
            m_selection->updateProjection();
        }
    }

    recompositeProjection();
    markDirty();
    pushUndoCommand(new ReverieCompositeCommand(kundo2_i18n("Move"), children));
    if (m_collabActive) {
        QVector<QPair<int, KisPaintDeviceSP>> collabBatch;
        for (int i = 0; i < deviceLayerIndices.size(); ++i) {
            if (deviceCollabBefore[i]) {
                collabBatch.append(qMakePair(deviceLayerIndices[i], deviceCollabBefore[i]));
            }
        }
        if (!collabBatch.isEmpty()) {
            collabRecordLayerPixelBatch(collabBatch);
        }
    }
}

QRect ReverieCore::contentBounds(const QVector<int> &layers)
{
    KisImageSP image = m_document;
    if (!image) {
        return QRect();
    }
    // 图像被撤销宏锁住 (对称笔画进行中) 时不等: 锁住的调度器排不空, waitForDone 会卡死;
    // 锁住期间也没有 worker 在跑, 不存在要等的并发写者 (见 RenderLockGate.h)。
    if (reverie::mayWaitForImage(image->locked())) {
        image->waitForDone();
    }
    // The edit target set (multi-select union, else the current layer) must
    // match applyTransformLayers so the rubber band + preview center agree
    // with the commit center
    QVector<int> targets = layers.isEmpty() ? QVector<int>{m_currentLayer} : layers;
    auto ancestorChainVisible = [&](KisNode *node) -> bool {
        if (!node) return false;
        KisNode *p = node->parent().data();
        KisNode *root = image->rootLayer().data();
        while (p && p != root) {
            if (!p->visible()) return false;
            p = p->parent().data();
        }
        return true;
    };
    QRect visibleNonMaskUnion;
    QRect allUnion;
    for (int idx : targets) {
        if (idx < 0 || idx >= m_layers.size()) continue;
        const LayerEntry &e = m_layers[idx];
        if (e.isGroup || e.background || e.locked || e.nodeType == NodeTypeAdjustment || e.nodeType == NodeTypeClone ||
            e.nodeType == NodeTypeFilterMask || e.nodeType == NodeTypeTransformMask || e.nodeType == NodeTypeSelectionMask) {
            continue;
        }
        KisPaintDeviceSP dev = layerPaintDeviceFor(e);
        if (!dev) continue;
        QRect eb = dev->exactBounds();
        if (eb.isEmpty() || !eb.isValid()) continue;
        allUnion = allUnion.isNull() ? eb : allUnion.united(eb);
        if (e.visible && e.nodeType != NodeTypeTransparencyMask && ancestorChainVisible(e.node)) {
            visibleNonMaskUnion = visibleNonMaskUnion.isNull() ? eb : visibleNonMaskUnion.united(eb);
        }
    }
    QRect unionRect = !visibleNonMaskUnion.isNull() ? visibleNonMaskUnion : allUnion;

    // 注意: 这里**不能**用 selectedRect() 判空 —— 它的实现是 KisPixelSelection::extent()
    // (设备范围, 缓存口径), 与"选区里到底有没有像素"不是一回事。早期拿它当闸门,
    // 一旦 extent 为空/落后, 整个选区分支被跳过, 返回的是编辑目标层的像素包围盒:
    // 变换工具的框与轴心就落在整层内容中心, 翻转/旋转会把选区内容甩到镜像位置
    // (用户报的"选区的东西随机漂移", 纯平移不受影响所以拖动时看不出问题)。
    // 直接看像素推出来的 exactRect。
    if (m_selection && m_selection->pixelSelection()) {
        QRect sr = m_selection->selectedExactRect().intersected(paintingBounds());
        if (!sr.isEmpty() && sr.isValid()) {
            if (!unionRect.isNull() && !unionRect.isEmpty()) {
                QRect contentInSel = sr.intersected(unionRect);
                if (!contentInSel.isEmpty() && contentInSel.isValid()) {
                    return contentInSel;
                }
            }
            return sr;
        }
    }
    if (!unionRect.isNull()) {
        return unionRect;
    }
    // Fallback if the target layers are empty
    return QRect(0, 0, image->width(), image->height());
}

