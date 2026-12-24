// SPDX-License-Identifier: GPL-3.0-or-later
// Sparse, signed-coordinate rendering for exports and thumbnails. All work runs on the engine thread.
#include "ReverieCoreInternal.h"
#include "ReverieSparseLayers.h"
#include "PixelAlpha.h"
#include <kis_indirect_painting_support.h>
#include <QPainter>
#include <QScopeGuard>
#include <cmath>

namespace {
constexpr int maxPixels = 16777216;
constexpr int maxSide = 8192;
constexpr int rowsPerStrip = 64;
constexpr auto rgba = QImage::Format_RGBA8888_Premultiplied;

QSize fitted(const QSize &source, int maxEdge)
{
    if (source.isEmpty()) return {};
    const int edge = maxEdge > 0 ? std::min(maxSide, maxEdge) : maxSide;
    const double scale = std::min({1., double(edge) / std::max(source.width(), source.height()),
                                   std::sqrt(double(maxPixels) / source.width() / source.height())});
    return QSize(std::max(1, int(source.width() * scale)), std::max(1, int(source.height() * scale)));
}

// Read only occupied blocks. Empty space contributes the background without any canvas-sized buffers.
struct Source {
    QRegion region;
    QColor paper;
    std::function<bool(const QRect &, QImage &)> read;
};

bool readPixels(KisPaintDeviceSP dev, const QRect &rect, QImage &block, KisPaintDeviceSP mask = {})
{
    if (!dev || block.isNull()) return false;
    const int count = rect.width() * rect.height();
    auto *p = block.bits();
    if (dev->pixelSize() == 1) {
        dev->readBytes(p, rect.x(), rect.y(), rect.width(), rect.height());
        for (int i = count - 1; i >= 0; --i) {
            const quint8 gray = p[i];
            p[4*i] = p[4*i + 1] = p[4*i + 2] = gray;
            p[4*i + 3] = 255;
        }
        return true;
    }
    if (dev->pixelSize() != 4) return false;
    dev->readBytes(p, rect.x(), rect.y(), rect.width(), rect.height());
    if (mask && (mask->pixelSize() == 1 || mask->pixelSize() == 4)) {
        QVector<quint8> bytes(count * mask->pixelSize());
        mask->readBytes(bytes.data(), rect.x(), rect.y(), rect.width(), rect.height());
        if (mask->pixelSize() == 1) PixelAlpha::applyMaskModulationA8(p, bytes.constData(), count);
        else PixelAlpha::applyMaskModulation(p, bytes.constData(), count);
    }
    PixelAlpha::toDisplay(p, p, count);
    return true;
}

Source deviceSource(KisPaintDeviceSP dev, KisPaintDeviceSP mask = {})
{
    const auto pixel = dev->defaultPixel();
    const auto gray = pixel.data()[0];
    const QColor base = dev->pixelSize() == 1 ? QColor(gray, gray, gray) : pixel.toQColor();
    return {dev->region().toQRegion(), base, [dev, mask](const QRect &r, QImage &block) {
        return readPixels(dev, r, block, mask);
    }};
}

Source documentSource(ReverieCore *core, const QRegion &region, const QColor &paper, bool solo,
                      int first, int end)
{
    return {region, paper, [=](const QRect &r, QImage &block) {
        auto dev = core->borrowScratchDevice(r);
        const auto release = qScopeGuard([&] { core->returnScratchDevice(); });
        if (!dev) return false;
        if (paper.alpha()) dev->fill(r, KoColor(paper, dev->colorSpace()));
        if (solo) core->compositeSoloRange(dev, first, end, r);
        else core->compositeLayersRange(dev, first, end, r, 0);
        const bool ok = readPixels(dev, r, block);
        dev->clear();
        return ok;
    }};
}

// Trim by composited alpha on transparent paper. This excludes erased pixels, masked-out marks,
// hidden descendants and clipped areas, retaining the actual outline including antialiased edges.
QRect inkBounds(const Source &source)
{
    QRect bounds;
    bool ok = true;
    reverie::sparse::forEachBlock(source.region, [&](const QRect &r) {
        if (!ok || bounds.contains(r)) return;
        QImage block(r.size(), rgba);
        if (block.isNull() || !source.read(r, block)) { ok = false; return; }
        for (int y = 0; y < r.height(); ++y) {
            const auto *row = block.constScanLine(y);
            int x = 0;
            while (x < r.width() && !row[4*x + 3]) ++x;
            if (x == r.width()) continue;
            int end = r.width() - 1;
            while (end > x && !row[4*end + 3]) --end;
            bounds |= QRect(r.left() + x, r.top() + y, end - x + 1, 1);
        }
    });
    return ok ? bounds : QRect();
}

struct Sum {
    float values[4] = {};
};

// Accumulate fractions in output coordinates, always relative to the full signed source rectangle.
// At most two output bins per axis touch a source pixel. Adjacent strips use identical boundaries.
bool sampleStrip(const Source &source, const QRect &bounds, const QSize &output, int top,
                 QImage &target, bool thumbnail)
{
    const int w = output.width(), h = output.height(), sw = bounds.width(), sh = bounds.height();
    if (w <= 0 || h <= 0 || w > sw || h > sh || top < 0 || top >= h ||
        target.isNull() || target.format() != rgba || target.width() != w || target.height() > rowsPerStrip) {
        return false;
    }
    const int rows = std::min(h - top, target.height());
    target.fill(source.paper);
    const int begin = int(qint64(top) * sh / h);
    const int end = int((qint64(top + rows) * sh + h - 1) / h);
    const QRect slice(bounds.left(), bounds.top() + begin, sw, end - begin);
    const auto parts = source.region.intersected(slice);
    if (parts.isEmpty()) return true;
    const bool direct = output == bounds.size();
    const bool preserveMarks = thumbnail && (sw > 8 * w || sh > 8 * h);
    const auto *base = target.constBits();
    const int paper[] = {base[0], base[1], base[2], base[3]};
    QVector<Sum> sums(direct || preserveMarks ? 0 : w * rows);
    bool ok = true;
    reverie::sparse::forEachBlock(parts, [&](const QRect &r) {
        if (!ok) return;
        QImage block(r.size(), rgba);
        if (block.isNull() || !source.read(r, block)) { ok = false; return; }
        for (int y = 0; y < r.height(); ++y) {
            const quint8 *p = block.constScanLine(y);
            if (direct) {
                memcpy(target.scanLine(r.top() - slice.top() + y) + 4 * (r.left() - bounds.left()),
                       p, size_t(r.width()) * 4);
                continue;
            }
            const qint64 y0 = qint64(r.top() - bounds.top() + y) * h;
            const int firstY = std::max(top, int(y0 / sh));
            const int lastY = std::min(top + rows - 1, int((y0 + h - 1) / sh));
            for (int dy = firstY; dy <= lastY; ++dy) {
                const qint64 sy = qint64(dy) * sh;
                const float wy = float(std::min(sy + sh, y0 + h) - std::max(sy, y0)) / sh;
                qint64 x0 = qint64(r.left() - bounds.left()) * w;
                for (int x = 0; x < r.width(); ++x, x0 += w) {
                    const auto *pixel = p + 4*x;
                    if (preserveMarks) {
                        // Keep isolated ink legible even in a 56px preview of a very distant pair of marks.
                        auto *dst = target.scanLine(dy - top) + 4 * int((x0 + w / 2) / sw);
                        auto contrast = [&](const quint8 *v) {
                            return std::abs(v[0]-paper[0]) + std::abs(v[1]-paper[1]) +
                                   std::abs(v[2]-paper[2]) + std::abs(v[3]-paper[3]);
                        };
                        if (contrast(pixel) > contrast(dst)) memcpy(dst, pixel, 4);
                        continue;
                    }
                    const int dx = int(x0 / sw);
                    const qint64 right = qint64(dx + 1) * sw;
                    const auto add = [&](int column, qint64 span) {
                        Sum &sum = sums[(dy - top) * w + column];
                        const float weight = wy * float(span) / sw;
                        for (int c = 0; c < 4; ++c) sum.values[c] += (pixel[c] - paper[c]) * weight;
                    };
                    add(dx, std::min(right, x0 + w) - x0);
                    if (x0 + w > right) add(dx + 1, x0 + w - right);
                }
            }
        }
    });
    if (!ok) return false;
    if (!sums.isEmpty()) {
        for (int y = 0; y < rows; ++y) {
            auto *dst = target.scanLine(y);
            for (int x = 0; x < w; ++x) {
                const Sum &sum = sums[y*w+x];
                for (int c = 0; c < 4; ++c) dst[4*x+c] = quint8(qBound(0, qRound(paper[c]+sum.values[c]), 255));
            }
        }
    }
    return true;
}

QImage sampleImage(const Source &source, const QRect &bounds, const QSize &size, bool thumbnail)
{
    if (size.isEmpty() || size.width() > maxSide || size.height() > maxSide ||
        qint64(size.width()) * size.height() > maxPixels) return {};
    QImage image(size, rgba);
    if (image.isNull()) return {};
    for (int top = 0; top < size.height(); top += rowsPerStrip) {
        QImage strip(image.scanLine(top), size.width(), std::min(rowsPerStrip, size.height() - top),
                     image.bytesPerLine(), rgba);
        if (!sampleStrip(source, bounds, size, top, strip, thumbnail)) return {};
    }
    return image;
}
} // namespace

QRegion ReverieCore::infiniteLayerRegion(int first, int end) const
{
    QRegion result;
    if (!m_document || !m_infiniteCanvas) return result;
    end = qMin(end, int(m_layers.size()));
    for (int i = qMax(0, first); i < end; ++i) {
        const auto &e = m_layers[i];
        if (!e.node || e.background) continue;
        const bool solo = m_soloedNode && m_soloKeepNodes.contains(e.node);
        if (!solo && (!e.visible || !e.node->opacity())) {
            if (e.isGroup) while (i + 1 < end && m_layers[i + 1].depth > e.depth) ++i;
            continue;
        }
        if (e.isGroup || e.nodeType >= NodeTypeTransparencyMask) continue;
        const int pad = (e.isStrokeLayer || e.nodeType == NodeTypeStroke) ? e.strokeSize + 3 : 0;
        const auto add = [&](KisPaintDeviceSP dev) {
            if (!dev) return;
            const auto parts = dev->region().toQRegion();
            if (!pad) result += parts;
            else for (const auto &part : parts) result += part.adjusted(-pad, -pad, pad, pad);
        };
        add(displayLayerDeviceFor(e));
        auto *paint = dynamic_cast<KisPaintLayer *>(e.node);
        if (paint && paint->hasTemporaryTarget()) add(paint->temporaryTarget());
    }
    return result.intersected(paintingBounds());
}

QRect ReverieCore::infiniteContentBounds()
{
    const auto parts = infiniteLayerRegion(0, m_layers.size());
    return inkBounds(documentSource(this, parts, Qt::transparent, soloActive(), 0, m_layers.size()));
}

bool ReverieCore::renderInfiniteStrip(QImage &strip, const QRect &source, const QSize &output, int top)
{
    if (!m_document || !m_infiniteCanvas || source.isEmpty() || !paintingBounds().contains(source) ||
        output.isEmpty() || output.width() > maxSide || output.height() > maxSide ||
        qint64(output.width()) * output.height() > maxPixels) return false;
    const auto parts = infiniteLayerRegion(0, m_layers.size());
    const auto doc = documentSource(this, parts, infinitePaperColor(), soloActive(), 0, m_layers.size());
    return sampleStrip(doc, source, output, top, strip, false);
}

QImage ReverieCore::renderInfiniteComposite(int maxEdge, bool fallbackToFrame)
{
    if (!m_document || !m_infiniteCanvas) return {};
    const auto parts = infiniteLayerRegion(0, m_layers.size());
    const auto doc = documentSource(this, parts, infinitePaperColor(), soloActive(), 0, m_layers.size());
    QRect bounds = infiniteContentBounds();
    if (bounds.isEmpty() && fallbackToFrame) bounds = QRect(QPoint(), m_document->size());
    return sampleImage(doc, bounds, fitted(bounds.size(), maxEdge), maxEdge > 0);
}

QImage ReverieCore::renderInfiniteDevice(KisPaintDeviceSP device, const QRect &source, const QSize &size)
{
    if (!device || !m_infiniteCanvas || source.isEmpty() || !paintingBounds().contains(source)) return {};
    return sampleImage(deviceSource(device), source, size, true);
}

QImage ReverieCore::renderInfiniteLayerThumb(int index, const QSize &size)
{
    if (!m_document || !m_infiniteCanvas || index < 0 || index >= m_layers.size() || size.isEmpty()) return {};
    const auto &e = m_layers[index];
    if (!e.node) return {};
    QImage output(size, rgba);
    if (output.isNull()) return {};
    if (e.background) {
        output.fill(m_backgroundColor);
        return output;
    }
    output.fill(Qt::transparent);
    Source source;
    QRect bounds;
    if (e.isGroup || ((e.isStrokeLayer || e.nodeType == NodeTypeStroke) && e.visible)) {
        const int first = e.isGroup ? index + 1 : index;
        int end = index + 1;
        while (end < m_layers.size() && m_layers[end].depth > e.depth) ++end;
        source = documentSource(this, infiniteLayerRegion(first, end), Qt::transparent, false, first, end);
        bounds = inkBounds(source);
    } else {
        const auto dev = layerPaintDeviceFor(e);
        if (!dev) return {};
        KisPaintDeviceSP mask;
        if (index + 1 < m_layers.size()) {
            const auto &child = m_layers[index + 1];
            if (child.nodeType == NodeTypeTransparencyMask && child.visible && child.depth == e.depth + 1)
                mask = layerPaintDeviceFor(child);
        }
        source = deviceSource(dev, mask);
        if (dev->pixelSize() == 1) {
            bounds = source.region.boundingRect();
            if (index > 0) {
                const auto parent = layerPaintDeviceFor(m_layers[index - 1]);
                if (parent) bounds |= parent->exactBounds();
            }
            if (bounds.isEmpty()) output.fill(source.paper);
        } else {
            bounds = mask ? inkBounds(source) : dev->exactBounds();
        }
    }
    bounds = bounds.intersected(paintingBounds());
    if (bounds.isEmpty()) return output;
    const auto scaled = bounds.size().scaled(size, Qt::KeepAspectRatio).expandedTo(QSize(1, 1));
    const auto thumb = sampleImage(source, bounds, scaled.boundedTo(bounds.size()), true);
    if (thumb.isNull()) return {};
    QPainter painter(&output);
    const auto dest = QRect((size.width() - scaled.width()) / 2, (size.height() - scaled.height()) / 2,
                            scaled.width(), scaled.height());
    painter.drawImage(dest, thumb);
    return output;
}
