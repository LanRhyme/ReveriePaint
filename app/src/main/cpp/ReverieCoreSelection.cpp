/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

/* ============================================================
 * ReverieCoreSelection.cpp - Selection state: replace/add/subtract, feather/expand/contract, storage, alpha-ops
 * (part of the ReverieCore module split; shared helpers live in
 * ReverieCoreInternal.h, public API in ReverieCore.h)
 * ============================================================ */
#include "ReverieCoreInternal.h"
#include "PreviewBudget.h"
#include "InfiniteEdit.h"
#include <kis_outline_generator.h>
#include <new>
#include <QUuid>

// The mask belongs to the selection, not to the initial paper rectangle. Keep
// undo snapshots as copy-on-write devices, including distant and negative tiles.
KisSelectionSP ReverieCore::mergedInfiniteSelection(KisSelectionSP before, KisSelectionSP next, int mode) const
{
    if (!before && (mode == SelSubtract || mode == SelIntersect)) return {};
    if (next && mode != SelReplace && before) {
        const auto src = before->pixelSelection();
        auto added = next->pixelSelection();
        const QRegion parts = (src->region().toQRegion() | added->region().toQRegion()).intersected(paintingBounds());
        QVector<quint8> a, b;
        reverie::sparse::forEachBlock(parts, [&](const QRect &r) {
            a.resize(r.width() * r.height());
            b.resize(a.size());
            src->readBytes(a.data(), r.x(), r.y(), r.width(), r.height());
            added->readBytes(b.data(), r.x(), r.y(), r.width(), r.height());
            const auto combined = combineSelectionMasks(a, b, mode);
            added->writeBytes(combined.constData(), r.x(), r.y(), r.width(), r.height());
        });
    }
    if (next && next->selectedExactRect().isEmpty()) return {};
    return next;
}

void ReverieCore::applyInfiniteSelection(KisSelectionSP next, int mode)
{
    const auto before = m_selection;
    next = mergedInfiniteSelection(before, next, mode);
    setSelection(next);
    pushUndoCommand(new ReverieSelectionCommand(this, before, {}, 0, 0, next));
    markDirty();
}

// Compute each block from the original mask, including all neighbours needed by
// grow/shrink, both smoothing passes and feather. Distant islands stay sparse.
KisSelectionSP ReverieCore::modifiedInfiniteSelection(KisSelectionSP source, int expand, int smooth, int feather) const
{
    if (!source) return {};
    expand = qBound(-64, expand, 64);
    smooth = qBound(0, smooth, 32);
    feather = qBound(0, feather, 64);
    const int margin = qAbs(expand) + 2 * smooth + feather;
    if (!margin) return new KisSelection(*source);

    KisSelectionSP result = new KisSelection(
        new KisSelectionDefaultBounds(m_document->projection()), toQShared(new KisImageResolutionProxy(m_document)));
    const auto pixels = source->pixelSelection();
    const auto parts = reverie::sparse::strokeRegion(pixels, qMax(0, expand) + feather, paintingBounds());
    QVector<quint8> mask;
    reverie::sparse::forEachBlock(parts, [&](const QRect &r) {
        const auto read = r.adjusted(-margin, -margin, margin, margin);
        mask.resize(read.width() * read.height());
        pixels->readBytes(mask.data(), read.x(), read.y(), read.width(), read.height());
        applySelectionModifierPipeline(mask, read.width(), read.height(), expand, smooth, feather);
        for (int y = 0; y < r.height(); ++y) {
            const auto *row = mask.constData() + (margin + y) * read.width() + margin;
            if (std::any_of(row, row + r.width(), [](quint8 a) { return a != 0; })) {
                result->pixelSelection()->writeBytes(row, r.x(), r.y() + y, r.width(), 1);
            }
        }
    });
    return result;
}

bool ReverieCore::selectionFromLayer(int index, int mode)
{
    if (index < 0 || index >= m_layers.size()) {
        return false;
    }
    KisImageSP image = m_document;
    if (!image) {
        return false;
    }

    KisPaintDeviceSP dev;
    if (m_layers[index].isGroup) {
        int j = index + 1;
        while (j < m_layers.size() && m_layers[j].depth > m_layers[index].depth) {
            ++j;
        }
        KisPaintDeviceSP compDev(new KisPaintDevice(image->colorSpace()));
        if (m_infiniteCanvas) {
            reverie::sparse::forEachBlock(infiniteLayerRegion(index + 1, j), [&](const QRect &r) {
                compositeLayersRange(compDev, index + 1, j, r);
            });
        } else {
            compositeLayersRange(compDev, index + 1, j, image->bounds());
        }
        dev = compDev;
    } else {
        dev = layerPaintDeviceFor(m_layers[index]);
    }
    if (!dev) {
        return false;
    }

    if (m_infiniteCanvas) {
        KisSelectionSP selected = new KisSelection(
            new KisSelectionDefaultBounds(image->projection()), toQShared(new KisImageResolutionProxy(image)));
        const auto parts = reverie::edit::occupied(dev, paintingBounds());
        reverie::sparse::forEachBlock(parts, [&](const QRect &r) {
            KisLsUtils::selectionFromAlphaChannel(dev, selected, r);
        });
        applyInfiniteSelection(selected, mode);
        return true;
    }
    const int iw = image->width();
    const int ih = image->height();
    const KisSelectionSP oldSel = m_selection;
    const QVector<quint8> oldMask = readSelectionMaskBytes(image, oldSel);

    if (mode == SelReplace || !m_selection || !hasSelection()) {
        KisSelectionSP sel = new KisSelection(
            new KisSelectionDefaultBounds(image->projection()),
            toQShared(new KisImageResolutionProxy(image)));
        KisLsUtils::selectionFromAlphaChannel(
            dev, sel, QRect(0, 0, iw, ih));
        setSelection(sel);
        pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
    } else {
        KisSelectionSP layerSel = new KisSelection(
            new KisSelectionDefaultBounds(image->projection()),
            toQShared(new KisImageResolutionProxy(image)));
        KisLsUtils::selectionFromAlphaChannel(
            dev, layerSel, QRect(0, 0, iw, ih));

        const QVector<quint8> existing = readSelectionMaskBytes(image, m_selection);
        const QVector<quint8> added = readSelectionMaskBytes(image, layerSel);
        const QVector<quint8> combined = combineSelectionMasks(existing, added, mode);
        KisSelectionSP newSel = selectionFromMask(image, combined);
        setSelection(newSel);
        pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
    }
    markDirty();
    return true;
}

bool ReverieCore::hasSelection() const
{
    return m_selection && m_selection->pixelSelection() && !m_selection->selectedRect().isEmpty();
}

void ReverieCore::clearSelection()
{
    KisImageSP image = m_document;
    if (!image) {
        return;
    }
    if (m_infiniteCanvas) {
        applyInfiniteSelection({}, SelReplace);
        return;
    }
    const KisSelectionSP oldSel = m_selection;
    const QVector<quint8> oldMask = readSelectionMaskBytes(image, oldSel);
    setSelection(nullptr);
    pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask,
                                                image->width(), image->height(),
                                                m_selection));
}

void ReverieCore::selectAll()
{
    KisImageSP image = m_document;
    if (!image) {
        return;
    }
    KisSelectionSP sel = new KisSelection(
        new KisSelectionDefaultBounds(image->projection()),
        toQShared(new KisImageResolutionProxy(image)));
    const KisSelectionSP oldSel = m_selection;
    const QVector<quint8> oldMask = readSelectionMaskBytes(image, oldSel);
    sel->pixelSelection()->select(
        QRect(0, 0, image->width(), image->height()), OPACITY_OPAQUE_U8);
    setSelection(sel);
    pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask,
                                                image->width(), image->height(),
                                                m_selection));
}

void ReverieCore::invertSelection()
{
    KisImageSP image = m_document;
    if (!image) {
        return;
    }
    const int iw = image->width();
    const int ih = image->height();
    const KisSelectionSP oldSel = m_selection;
    const QVector<quint8> oldMask = readSelectionMaskBytes(image, oldSel);
    QVector<quint8> mask(size_t(iw) * ih, 0);
    if (m_selection) {
        KisPixelSelectionSP ps = m_selection->pixelSelection();
        QVector<quint8> selBytes(size_t(iw) * ih);
        ps->readBytes(selBytes.data(), 0, 0, iw, ih);
        for (int i = 0; i < iw * ih; ++i) {
            mask[i] = selBytes[i] > 127 ? 0 : quint8(255);
        }
    } else {
        // No selection yet -> invert of "nothing selected" is everything
        for (int i = 0; i < iw * ih; ++i) {
            mask[i] = 255;
        }
    }
    setSelectionFromMask(this, image, mask, int(SelReplace));
    pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
    markDirty();
}

KisPixelSelectionSP ReverieCore::currentSelectionPixelSelection() const
{
    return m_selection ? m_selection->pixelSelection() : KisPixelSelectionSP();
}

void ReverieCore::setSelection(KisSelectionSP sel)
{
    // Deliberately NOT installing a KisSelectionMask on the layer tree:
    // that changes the projection composition (the mask would clip every
    // layer below it) and corrupts the render, which made brush strokes
    // ignore the selection while eraser strokes were clipped. Instead the
    // selection constrains painting at the KisPainter level (setSelection
    // applies to bltFixed/bitBlt), exactly like Krita's tools.
    m_selection = sel;
    markDirty();
}

void ReverieCore::featherSelection(int radius)
{
    KisImageSP image = m_document;
    if (!image || !m_selection || radius <= 0) {
        return;
    }
    if (m_infiniteCanvas) {
        applyInfiniteSelection(modifiedInfiniteSelection(m_selection, 0, 0, radius), SelReplace);
        return;
    }
    const int iw = image->width();
    const int ih = image->height();
    const KisSelectionSP oldSel = m_selection;
    const QVector<quint8> oldMask = readSelectionMaskBytes(image, oldSel);
    // Krita's feather is a uniform (box) kernel (KisGaussianKernel
    // createUniform2DKernel); run the same separable uniform blur on the raw
    // alpha8 mask at O(w*h) instead of a full 2D convolution
    QVector<quint8> mask = readSelectionMaskBytes(image, m_selection);
    featherMask(mask, iw, ih, radius);
    KisSelectionSP sel = selectionFromMask(image, mask);
    setSelection(sel);
    pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
}

void ReverieCore::expandSelection(int px)
{
    KisImageSP image = m_document;
    if (!image || !m_selection || px <= 0) {
        return;
    }
    if (m_infiniteCanvas) {
        applyInfiniteSelection(modifiedInfiniteSelection(m_selection, px, 0, 0), SelReplace);
        return;
    }
    const int iw = image->width();
    const int ih = image->height();
    const KisSelectionSP oldSel = m_selection;
    const QVector<quint8> oldMask = readSelectionMaskBytes(image, oldSel);
    // Same sliding-window grow semantics as KisGrowSelectionFilter, but
    // O(w*h) prefix-sum scans on the raw mask
    QVector<quint8> mask = readSelectionMaskBytes(image, m_selection);
    dilateMaskFast(mask, iw, ih, px);
    KisSelectionSP sel = selectionFromMask(image, mask);
    setSelection(sel);
    pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
}

void ReverieCore::contractSelection(int px)
{
    KisImageSP image = m_document;
    if (!image || !m_selection || px <= 0) {
        return;
    }
    if (m_infiniteCanvas) {
        applyInfiniteSelection(modifiedInfiniteSelection(m_selection, -px, 0, 0), SelReplace);
        return;
    }
    const int iw = image->width();
    const int ih = image->height();
    const KisSelectionSP oldSel = m_selection;
    const QVector<quint8> oldMask = readSelectionMaskBytes(image, oldSel);
    // Same sliding-window shrink semantics as KisShrinkSelectionFilter
    QVector<quint8> mask = readSelectionMaskBytes(image, m_selection);
    erodeMaskFast(mask, iw, ih, px);
    KisSelectionSP sel = selectionFromMask(image, mask);
    setSelection(sel);
    pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
}

void ReverieCore::applySelectionExpandContract(int px)
{
    applySelectionModifiers(px, 0, 0);
}

void ReverieCore::applySelectionModifiers(int expandPx, int smoothRadius, int featherRadius)
{
    KisImageSP image = m_document;
    if (!image || !m_selection) {
        return;
    }
    if (m_infiniteCanvas) {
        if (!m_selModBaselineValid || m_selection != m_selModResultSel || !m_selModInfiniteBase) {
            m_selModInfiniteBase = m_selection;
            m_selModInfiniteBefore.clear();
            m_selModMergeMode = SelReplace;
            m_selModBaselineValid = true;
        }
        const auto before = m_selection;
        auto next = modifiedInfiniteSelection(m_selModInfiniteBase, expandPx, smoothRadius, featherRadius);
        m_selModResultSel = mergedInfiniteSelection(m_selModInfiniteBefore, next, m_selModMergeMode);
        setSelection(m_selModResultSel);
        pushUndoCommand(new ReverieSelectionCommand(this, before, {}, 0, 0, m_selection));
        return;
    }
    const int iw = image->width();
    const int ih = image->height();
    if (!m_selModBaselineValid || m_selection != m_selModResultSel) {
        m_selModBaseMask = readSelectionMaskBytes(image, m_selection);
        m_selModHasMerge = false;
        m_selModPreMergeMask.clear();
        m_selModBaselineValid = true;
    }
    const KisSelectionSP oldSel = m_selection;
    const QVector<quint8> oldMask = readSelectionMaskBytes(image, oldSel);
    QVector<quint8> mask = m_selModBaseMask;
    applySelectionModifierPipeline(mask, iw, ih, expandPx, smoothRadius, featherRadius);
    if (m_selModHasMerge && !m_selModPreMergeMask.isEmpty()) {
        mask = combineSelectionMasks(m_selModPreMergeMask, mask, m_selModMergeMode);
    }
    KisSelectionSP sel = selectionFromMask(image, mask);
    m_selModResultSel = sel;
    setSelection(sel);
    pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
}

void ReverieCore::smoothSelection(int radius)
{
    KisImageSP image = m_document;
    if (!image || !m_selection || radius <= 0) {
        return;
    }
    if (m_infiniteCanvas) {
        applyInfiniteSelection(modifiedInfiniteSelection(m_selection, 0, radius, 0), SelReplace);
        return;
    }
    const int iw = image->width();
    const int ih = image->height();
    const KisSelectionSP oldSel = m_selection;
    const QVector<quint8> oldMask = readSelectionMaskBytes(image, oldSel);
    // Morphological close: erode removes specks, dilate restores the bulk
    QVector<quint8> mask = readSelectionMaskBytes(image, m_selection);
    erodeMaskFast(mask, iw, ih, radius);
    dilateMaskFast(mask, iw, ih, radius);
    KisSelectionSP sel = selectionFromMask(image, mask);
    setSelection(sel);
    pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
}

QByteArray ReverieCore::selectionMask() const
{
    KisImageSP image = m_document;
    if (!image) {
        return QByteArray();
    }
    const int iw = image->width();
    const int ih = image->height();
    if (!m_selection) {
        RPC_LOG("RPC selectionMask null selection");
        // No selection: return an EMPTY array so callers (floodFillAt,
        // applyTransform, clipEditToSelection) treat the operation as
        // unconstrained. Returning the full zero-filled document mask made
        // them read the seed pixel as "not selected" and abort the op.
        return QByteArray();
    }
    KisPixelSelectionSP ps = m_selection->pixelSelection();
    QByteArray mask(iw * ih, 0);
    QVector<quint8> bytes(size_t(iw) * ih);
    ps->readBytes(bytes.data(), 0, 0, iw, ih);
    int nonZero = 0;
    for (int i = 0; i < iw * ih; ++i) {
        mask[i] = bytes[i] > 127 ? char(255) : char(0);
        if (bytes[i] > 127) {
            ++nonZero;
        }
    }
    RPC_LOG("RPC selectionMask nonzero=%d of %d", nonZero, iw * ih);
    return mask;
}

std::unique_ptr<quint32[]> ReverieCore::trySelectionOverlayScaled(int vw, int vh) const
{
    KisImageSP image = m_document;
    if (!image || !m_selection) {
        return {};
    }
    KisPixelSelectionSP ps = m_selection->pixelSelection();
    if (!ps) {
        return {};
    }
    const int iw = image->width();
    const int ih = image->height();
    if (iw <= 0 || ih <= 0 || !reverie::preview::fitsOverlay(vw, vh)) {
        return {};
    }
    // Sample the selection mask at the viewport stride: reading only the
    // needed rows/columns avoids the full-document mask readBytes that made
    // the overlay refresh slow (Krita renders the selection outline on the
    // canvas device at the current zoom; this is the equivalent here)
    // Qt's fill constructor can assert on allocation failure in a fragmented 32-bit address space.
    // Keep scratch storage under 1 MiB for ordinary images; a missing overlay leaves the selection intact.
    std::unique_ptr<quint32[]> out(new (std::nothrow) quint32[size_t(vw) * vh]());
    if (!out) return {};
    const int chunkH = qMin(ih, qBound(1, (1024 * 1024) / iw, 256));
    std::unique_ptr<quint8[]> chunk(new (std::nothrow) quint8[size_t(iw) * chunkH]);
    if (!chunk) return {};
    int chunkBase = -1;
    const double stepY = double(ih) / vh;
    const double stepX = double(iw) / vw;
    bool any = false;
    for (int y = 0; y < vh; ++y) {
        const int srcY = qMin(ih - 1, int(y * stepY));
        const int b = srcY / chunkH;
        if (b != chunkBase) {
            chunkBase = b;
            const int ty = b * chunkH;
            const int h = qMin(chunkH, ih - ty);
            ps->readBytes(chunk.get(), 0, ty, iw, h);
        }
        const int rowOff = (srcY - chunkBase * chunkH) * iw;
        const size_t dstOff = size_t(y) * vw;
        for (int x = 0; x < vw; ++x) {
            const int srcX = qMin(iw - 1, int(x * stepX));
            const quint8 val = chunk[size_t(rowOff) + srcX];
            if (val != 0) {
                any = true;
            }
            // Procreate / 画世界 style: unselected area gets mask, selected area is clear/transparent
            const quint8 unselectedAlpha = 255 - val;
            if (unselectedAlpha != 0) {
                out[dstOff + x] = (static_cast<quint32>(unselectedAlpha) << 24) | 0x00FFFFFFu;
            }
        }
    }
    if (!any) {
        return {};
    }
    return out;
}

QVector<qint32> ReverieCore::selectionOutline() const
{
    if (!m_selection) {
        return {};
    }
    KisPixelSelectionSP ps = m_selection->pixelSelection();
    if (!ps || ps->isEmpty()) {
        return {};
    }
    QVector<QPolygon> polys;
    const QRect rect = ps->selectedExactRect();
    // Krita's outline() allocates width*height bytes in a signed int. Widely
    // separated islands must never enter that dense path.
    if (m_infiniteCanvas && qint64(rect.width()) * rect.height() > 4 * 1024 * 1024) {
        KisOutlineGenerator generator(ps->colorSpace(), 0);
        QVector<quint8> mask;
        const auto parts = reverie::edit::occupied(ps, rect);
        qsizetype count = 0;
        reverie::sparse::forEachBlock(parts, [&](const QRect &r) {
            if (count > 262144) return;
            mask.resize(r.width() * r.height());
            ps->readBytes(mask.data(), r.x(), r.y(), r.width(), r.height());
            const auto block = generator.outline(mask.data(), r.x(), r.y(), r.width(), r.height());
            for (const auto &poly : block) count += poly.size();
            polys += block;
        });
        if (count > 262144) polys = {QPolygon(rect, true)};
    } else {
        polys = ps->outline();
    }
    if (polys.isEmpty()) {
        return {};
    }
    int totalPts = 0;
    for (const QPolygon &p : polys) {
        totalPts += p.size();
    }
    QVector<qint32> out;
    out.reserve(1 + polys.size() + totalPts * 2);
    out.append(polys.size());
    for (const QPolygon &poly : polys) {
        out.append(poly.size());
        for (const QPoint &pt : poly) {
            out.append(pt.x());
            out.append(pt.y());
        }
    }
    return out;
}

QVector<quint32> ReverieCore::previewLassoOverlay(const QVector<QPoint> &points, int vw, int vh) const
{
    KisImageSP image = m_document;
    if (!image || points.size() < 3) {
        return {};
    }
    const int iw = image->width();
    const int ih = image->height();
    QVector<bool> mask;
    scanlineFillPolygon(points, iw, ih, mask);
    // Merge the drawn polygon into the CURRENT selection exactly like the
    // committed path does (setSelectionFromMask): otherwise the live fill
    // (a bare polygon) visibly differs from the committed selection in the
    // add / subtract / intersect modes, which is exactly what the user
    // reported ("real-time preview fill vs final selection differ")
    QVector<quint8> selMask(size_t(iw) * ih, 0);
    for (size_t i = 0; i < mask.size(); ++i) {
        selMask[i] = mask[i] ? 255 : 0;
    }
    if (m_selectionMode != SelReplace && hasSelection() && m_selection) {
        QVector<quint8> existing(size_t(iw) * ih, 0);
        KisPixelSelectionSP ps = m_selection->pixelSelection();
        if (ps) {
            ps->readBytes(existing.data(), 0, 0, iw, ih);
            selMask = combineSelectionMasks(existing, selMask, m_selectionMode);
        }
    } else if (m_selectionMode == SelSubtract || m_selectionMode == SelIntersect) {
        if (!hasSelection()) {
            selMask.fill(0);
        }
    }
    vw = qMax(1, vw);
    vh = qMax(1, vh);
    QVector<quint32> out(size_t(vw) * vh, 0);
    const double stepX = double(iw) / vw;
    const double stepY = double(ih) / vh;
    bool any = false;
    for (int y = 0; y < vh; ++y) {
        const int srcY = qMin(ih - 1, int(y * stepY));
        const size_t dstOff = size_t(y) * vw;
        for (int x = 0; x < vw; ++x) {
            const int srcX = qMin(iw - 1, int(x * stepX));
            if (selMask[size_t(srcY) * iw + srcX]) {
                out[dstOff + x] = 0xFFFFFFFFu;
                any = true;
            }
        }
    }
    if (!any) {
        return {};
    }
    return out;
}

// ---------------------------------------------------------------------------
// Stored Selections (选区历史与存储槽位实现)
// ---------------------------------------------------------------------------

int ReverieCore::saveCurrentSelection(const QString &name)
{
    KisImageSP image = m_document;
    if (!image || !m_selection || !hasSelection()) {
        return -1;
    }
    KisPixelSelectionSP ps = m_selection->pixelSelection();
    if (!ps) {
        return -1;
    }

    KisSelectionSP copySel = new KisSelection(
        new KisSelectionDefaultBounds(image->projection()),
        toQShared(new KisImageResolutionProxy(image)));
    if (m_infiniteCanvas) copySel = new KisSelection(*m_selection);
    else copySel->pixelSelection()->makeCloneFrom(ps, image->bounds());

    StoredSelection item;
    item.id = QUuid::createUuid().toString(QUuid::WithoutBraces);
    item.name = name.trimmed().isEmpty() ? QStringLiteral("选区 %1").arg(m_storedSelections.size() + 1) : name.trimmed();
    item.selection = copySel;
    m_storedSelections.append(item);
    return m_storedSelections.size() - 1;
}

bool ReverieCore::loadStoredSelection(int index, int mode)
{
    KisImageSP image = m_document;
    if (!image || index < 0 || index >= m_storedSelections.size()) {
        return false;
    }
    KisSelectionSP src = m_storedSelections[index].selection;
    if (!src || !src->pixelSelection()) {
        return false;
    }
    if (m_infiniteCanvas) {
        applyInfiniteSelection(new KisSelection(*src), mode);
        return true;
    }
    const int iw = image->width();
    const int ih = image->height();
    const KisSelectionSP oldSel = m_selection;
    const QVector<quint8> oldMask = readSelectionMaskBytes(image, oldSel);

    if (mode == SelReplace || !m_selection) {
        KisSelectionSP newSel = new KisSelection(
            new KisSelectionDefaultBounds(image->projection()),
            toQShared(new KisImageResolutionProxy(image)));
        newSel->pixelSelection()->makeCloneFrom(src->pixelSelection(), image->bounds());
        setSelection(newSel);
        pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
    } else {
        const QVector<quint8> existing = readSelectionMaskBytes(image, m_selection);
        const QVector<quint8> added = readSelectionMaskBytes(image, src);
        const QVector<quint8> combined = combineSelectionMasks(existing, added, mode);
        KisSelectionSP newSel = selectionFromMask(image, combined);
        setSelection(newSel);
        pushUndoCommand(new ReverieSelectionCommand(this, oldSel, oldMask, iw, ih, m_selection));
    }
    markDirty();
    return true;
}

bool ReverieCore::deleteStoredSelection(int index)
{
    if (index < 0 || index >= m_storedSelections.size()) {
        return false;
    }
    m_storedSelections.removeAt(index);
    return true;
}

bool ReverieCore::updateStoredSelection(int index)
{
    KisImageSP image = m_document;
    if (!image || !m_selection || !hasSelection() || index < 0 || index >= m_storedSelections.size()) {
        return false;
    }
    KisPixelSelectionSP ps = m_selection->pixelSelection();
    if (!ps) {
        return false;
    }

    KisSelectionSP copySel = new KisSelection(
        new KisSelectionDefaultBounds(image->projection()),
        toQShared(new KisImageResolutionProxy(image)));
    if (m_infiniteCanvas) copySel = new KisSelection(*m_selection);
    else copySel->pixelSelection()->makeCloneFrom(ps, image->bounds());
    m_storedSelections[index].selection = copySel;
    return true;
}

bool ReverieCore::renameStoredSelection(int index, const QString &name)
{
    if (index < 0 || index >= m_storedSelections.size() || name.trimmed().isEmpty()) {
        return false;
    }
    m_storedSelections[index].name = name.trimmed();
    return true;
}

int ReverieCore::storedSelectionCount() const
{
    return m_storedSelections.size();
}

QString ReverieCore::storedSelectionName(int index) const
{
    return (index >= 0 && index < m_storedSelections.size()) ? m_storedSelections[index].name : QString();
}

QString ReverieCore::storedSelectionId(int index) const
{
    return (index >= 0 && index < m_storedSelections.size()) ? m_storedSelections[index].id : QString();
}

void ReverieCore::clearStoredSelections()
{
    m_storedSelections.clear();
}

QVector<quint32> ReverieCore::storedSelectionThumbnail(int index, int thumbW, int thumbH) const
{
    if (index < 0 || index >= m_storedSelections.size() || !m_document) {
        return {};
    }
    KisSelectionSP sel = m_storedSelections[index].selection;
    if (!sel || !sel->pixelSelection()) {
        return {};
    }
    KisPixelSelectionSP ps = sel->pixelSelection();
    const int iw = m_document->width();
    const int ih = m_document->height();
    thumbW = qBound(16, thumbW, 256);
    thumbH = qBound(16, thumbH, 256);

    QVector<quint32> out(size_t(thumbW) * thumbH, 0);
    const double stepY = double(ih) / thumbH;
    const double stepX = double(iw) / thumbW;

    QVector<quint8> chunk;
    int chunkBase = -1;
    const int chunkH = 256;

    for (int y = 0; y < thumbH; ++y) {
        const int srcY = qMin(ih - 1, int(y * stepY));
        const int b = srcY / chunkH;
        if (b != chunkBase) {
            chunkBase = b;
            chunk.resize(size_t(iw) * chunkH);
            const int ty = b * chunkH;
            const int h = qMin(chunkH, ih - ty);
            ps->readBytes(chunk.data(), 0, ty, iw, h);
        }
        const int rowOff = (srcY - chunkBase * chunkH) * iw;
        const size_t dstOff = size_t(y) * thumbW;
        for (int x = 0; x < thumbW; ++x) {
            const int srcX = qMin(iw - 1, int(x * stepX));
            const quint8 val = chunk[size_t(rowOff) + srcX];
            bool check = ((x / 6) ^ (y / 6)) & 1;
            quint32 bg = check ? 0xFF2A2D32 : 0xFF222428;
            if (val > 127) {
                out[dstOff + x] = 0xFFD8D2C6;
            } else {
                out[dstOff + x] = bg;
            }
        }
    }
    return out;
}


KisPaintDeviceSP ReverieCore::currentPaintDevice()
{
    KisImageSP image = m_document;
    if (!image || m_layers.isEmpty()) {
        return KisPaintDeviceSP();
    }
    const int idx = qBound(0, m_currentLayer, m_layers.size() - 1);
    LayerEntry &entry = m_layers[idx];
    // Background, locked and adjustment layers or non-paintable masks are never paintable
    if (entry.isGroup || entry.background || entry.locked || entry.nodeType == NodeTypeAdjustment ||
        entry.nodeType == NodeTypeVector || entry.nodeType == NodeTypeSelectionMask ||
        entry.nodeType == NodeTypeTransformMask) {
        return KisPaintDeviceSP();
    }
    return layerPaintDeviceFor(entry);
}

// ---------------------------------------------------------------------------
// Krita brush engine
// ---------------------------------------------------------------------------

extern "C" void krita_register_default_paintops();
extern "C" void krita_register_colorsmudge_paintop();
extern "C" void krita_register_roundmarker_paintop();
extern "C" void krita_register_spray_paintop();
extern "C" void krita_register_sketch_paintop();
extern "C" void krita_register_deform_paintop();
extern "C" void krita_register_filter_paintop();
extern "C" void krita_register_grid_paintop();
extern "C" void krita_register_experiment_paintop();
extern "C" void krita_register_particle_paintop();
extern "C" void krita_register_curve_paintop();
extern "C" void krita_register_tangentnormal_paintop();
extern "C" void krita_register_hairy_paintop();
extern "C" void krita_register_hatching_paintop();

