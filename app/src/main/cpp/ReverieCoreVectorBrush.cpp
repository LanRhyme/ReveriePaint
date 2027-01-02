// SPDX-License-Identifier: GPL-3.0-or-later
#include "ReverieCoreInternal.h"
#include "StrokePaintInfo.h"
#include "StrokeEndpoint.h"
#include "ReverieCoreLayerExtras.h"
#include <optional>
#include "VectorInk.h"

#include <KisFreehandStrokeInfo.h>
#include <KisResourceTypes.h>
#include <QDomDocument>
#include <QRandomGenerator>
#include <strokes/KisMaskedFreehandStrokePainter.h>
#include <strokes/KisMaskingBrushRenderer.h>

namespace {
using namespace reverie::ink;

bool readsPixels(const QString &id)
{
    return id == QLatin1String("colorsmudge") || id == QLatin1String("deformbrush") ||
           id == QLatin1String("filter") || id == QLatin1String("duplicate");
}

// Save the effective settings (including studio overrides), without a preset
// thumbnail or a dependency on Krita's desktop resource database.
QByteArray snapshot(const KisPaintOpPresetSP &preset, const QColor &secondary)
{
    QDomDocument doc;
    auto root = doc.createElement("Preset");
    doc.appendChild(root);
    root.setAttribute("name", preset->name());
    root.setAttribute("paintopid", preset->paintOp().id());
    root.setAttribute("secondary", secondary.name(QColor::HexArgb));
    preset->settings()->toXML(doc, root);
    for (const auto &link : preset->linkedResources(preset->resourcesInterface())) {
        const auto resource = link.resource();
        if (!resource || !resource->isSerializable()) continue;
        const auto type = resource->resourceType().first;
        if (type != ResourceType::Brushes && type != ResourceType::Patterns) continue;
        QBuffer buf;
        if (!buf.open(QIODevice::WriteOnly) || !resource->saveToDevice(&buf) ||
            buf.size() <= 0 || buf.size() > MaxPreset / 2) continue;
        auto asset = doc.createElement("asset");
        asset.setAttribute("type", type);
        asset.setAttribute("filename", QFileInfo(resource->filename()).fileName());
        asset.setAttribute("md5", resource->md5Sum());
        asset.setAttribute("name", resource->name());
        asset.appendChild(doc.createTextNode(QString::fromLatin1(buf.data().toBase64())));
        root.appendChild(asset);
    }
    const auto data = doc.toByteArray(-1);
    return data.size() <= MaxPreset ? data : QByteArray();
}

void bindTip(const KisPaintOpPresetSP &preset)
{
    injectBrushDefinitionProperties(dynamic_cast<KisBrushBasedPaintOpSettings *>(preset->settings().data()),
                                     preset->resourcesInterface());
}

} // namespace

// One session owns its paintop, spacing, sensor history, random sources and
// isolated device for the entire gesture. Only the engine thread touches it.
class VectorBrushStroke {
public:
    VectorBrushStroke(KisImageSP doc, KisPaintOpPresetSP brush, float diameter, QRgb argb,
                      QColor background, quint32 randomSeed)
        : image(doc), preset(brush), size(diameter), color(argb), secondary(background),
          seed(randomSeed), path{argb, {}, {}, {}} {}

    bool start(const Point &first);
    QRect advance(const QVector<Point> &points, bool bridge);
    bool capture(Stroke &line, bool bridge);

    KisImageSP image;
    KisPaintOpPresetSP preset;
    float size;
    QRgb color;
    QColor secondary;
    quint32 seed;
    quint64 gesture = 0;
    KisNodeSP owner;
    Snapshot baseline;
    Stroke path;
    std::unique_ptr<TrimSession> trim;
    std::unique_ptr<EraserMask> eraser;
    KisSelectionSP selection;
    QByteArray erasePixels;
    float trimRadius = 0;
    int received = 0;
    int painted = 0;
    QRect dirty;
    KisPaintDeviceSP target;
    qreal opacity = 1.;

private:
    bool indirect = false;
    KisPaintDeviceSP output;
    KisPaintLayerSP layer;
    ReverieCore::ParallelStrokeJobsExecutor executor;
    std::unique_ptr<KisMaskingBrushRenderer> renderer;
    std::unique_ptr<KisFreehandStrokeInfo> stroke, mask;
    std::unique_ptr<KisMaskedFreehandStrokePainter> painter;
    KisRandomSourceSP random;
    KisPerStrokeRandomSourceSP perStroke;
    reverie::StrokeSpeedSmoother speed;
    std::optional<KisPaintInformation> prev;
    double time = 0;
    QRect drain();
};

bool VectorBrushStroke::start(const Point &first)
{
    output = new KisPaintDevice(image->colorSpace());
    target = output;
    if (!preset) return true;
    auto settings = preset->settings();
    settings->setEraserMode(false);
    bindTip(preset);
    layer = new KisPaintLayer(image, QStringLiteral("Vector"), OPACITY_OPAQUE_U8, output);
    indirect = !settings->paintIncremental() || preset->hasMaskingPreset();
    if (indirect) {
        opacity = qAlpha(color) / 255.;
        target = output->createCompositionSourceDevice();
        if (!target) return false;
        target->setParentNode(layer.data());
        layer->setTemporaryTarget(target);
        layer->setTemporaryCompositeOp(QStringLiteral("normal"));
        layer->setTemporaryOpacity(opacity);
    }
    executor.setBrushDiameterHint(size);
    const KisDistanceInformation start(first.pos, 0.);
    stroke = std::make_unique<KisFreehandStrokeInfo>(start);
    auto setup = [&](KisPainter *painter, KisPaintDeviceSP device, KisPaintOpPresetSP brush, bool masking) {
        painter->begin(device, nullptr);
        painter->setRunnableStrokeJobsInterface(&executor);
        painter->setFillStyle(KisPainter::FillStyleForegroundColor);
        painter->setStrokeStyle(KisPainter::StrokeStyleBrush);
        painter->setPaintColor(KoColor(masking ? QColor(Qt::white) : QColor::fromRgb(color), device->colorSpace()));
        painter->setBackgroundColor(KoColor(masking ? QColor(Qt::black) : secondary, device->colorSpace()));
        painter->setOpacityToUnit();
        QString op = indirect ? settings->indirectPaintingCompositeOp() : QStringLiteral("normal");
        if (renderer) op = QStringLiteral("alphadarken");
        painter->setCompositeOpId(op.isEmpty() ? QStringLiteral("normal") : op);
        painter->setPaintOpPreset(brush, layer, image);
        return painter->paintOp() != nullptr;
    };

    if (preset->hasMaskingPreset()) {
        renderer = std::make_unique<KisMaskingBrushRenderer>(target, settings->maskingBrushCompositeOp());
        auto brush = preset->createMaskingPreset();
        if (brush && brush->settings() && renderer->strokeDevice() && renderer->maskDevice()) {
            bindTip(brush);
            brush = adaptMaskingPresetForAlpha8Mask(brush, reverieMaskingBrushMaskIsAlpha(),
                                                    preset->resourcesInterface().data());
            if (brush && brush->settings()) {
                bindTip(brush);
                mask = std::make_unique<KisFreehandStrokeInfo>(start);
                if (!setup(mask->painter, renderer->maskDevice(), brush, true)) return false;
            }
        }
        if (!mask) renderer.reset();
    }
    if (!setup(stroke->painter, renderer ? renderer->strokeDevice() : target, preset, false)) return false;
    painter = std::make_unique<KisMaskedFreehandStrokePainter>(stroke.get(), mask.get());
    random = new KisRandomSource(seed);
    perStroke = new KisPerStrokeRandomSource();
    return true;
}

QRect VectorBrushStroke::drain()
{
    executor.flushPendingJobs(size);
    while (true) {
        QVector<KisRunnableStrokeJobData *> jobs;
        const auto result = painter->doAsynchronousUpdate(jobs);
        reverieRunStrokeJobsBatch(jobs, size);
        if (jobs.isEmpty() || !result.second) break;
    }
    const auto regions = painter->takeDirtyRegion();
    if (renderer) return reverieMaskingBrushUpdateProjection(renderer.get(), regions);
    QRect changed;
    for (const auto &rect : regions) changed |= rect;
    return changed;
}

QRect VectorBrushStroke::advance(const QVector<Point> &points, bool bridge)
{
    if (painted >= points.size()) return {};
    QRect changed, span;
    for (int i = qMax(0, painted - 1); i < points.size(); ++i) {
        span |= QRect(points[i].pos.toPoint(), QSize(1, 1));
    }
    // Scatter and bristle engines can under-report their changed rectangle.
    const int pad = qCeil(size) + 2;
    span = span.adjusted(-pad, -pad, pad, pad) & image->bounds();
    if (!preset) {
        // Pixel-reading tools have the same round-line fallback as committed ink.
        path.updateBounds();
        const Drawing draft{{path}};
        for (int y = span.top(); y <= span.bottom(); y += 512) {
            for (int x = span.left(); x <= span.right(); x += 512) {
                const auto rect = span & QRect(x, y, 512, 512);
                QImage tile(rect.size(), QImage::Format_ARGB32);
                if (tile.isNull()) throw std::bad_alloc();
                render(draft, tile, rect.topLeft());
                output->convertFromQImage(tile, nullptr, x, y);
            }
        }
        painted = points.size();
        return span;
    }
    for (; painted < points.size(); ++painted) {
        const auto &p = points[painted];
        if (painted) {
            time = bridge ? QLineF(points.first().pos, p.pos).length() * .001
                          : qMax(time, p.elapsedMs * .001);
        }
        const reverie::StrokePaintSample sample{p.pos, p.pressure, p.tiltX, p.tiltY, p.rotation, time};
        auto cur = reverie::makePaintInfo(sample, speed.next(p.pos, time), random, perStroke);
        if (prev) painter->paintLine(*prev, cur);
        else if (!bridge) painter->paintAt(cur);
        prev = cur;
        if ((painted + 1) % 16 == 0 && painted + 1 < points.size()) changed |= drain();
    }
    return (changed | drain() | span) & image->bounds();
}

bool VectorBrushStroke::capture(Stroke &line, bool bridge)
{
    // Check the committed geometry even if the live preview already consumed the last sample.
    if (!bridge && stroke && painter && preset && line.points.size() > 1 &&
        preset->paintOp().id() == QStringLiteral("paintbrush") &&
        reverie::endpoint::uncovered(stroke->dragDistance, line.points.constLast().pos, size)) {
        const auto &p = line.points.constLast();
        const reverie::StrokePaintSample tip{p.pos, p.pressure, p.tiltX, p.tiltY, p.rotation, p.elapsedMs * .001};
        painter->paintAt(reverie::makePaintInfo(tip, 0., random, perStroke));
        drain();
    }
    const QRect bounds = target->exactBounds() & image->bounds();
    if (bounds.isEmpty()) return false;
    if (indirect) {
        KisPainter merge(output);
        merge.setCompositeOpId(QStringLiteral("normal"));
        merge.setOpacityF(opacity);
        merge.bitBlt(bounds.topLeft(), target, bounds);
        merge.end();
    }
    const auto occupied = output->region().toQRegion();
    for (int y = bounds.y(); y <= bounds.bottom(); y += TileSide) {
        for (int x = bounds.x(); x <= bounds.right(); x += TileSide) {
            const auto rect = bounds & QRect(x, y, TileSide, TileSide);
            if (!occupied.intersects(rect)) continue;
            QImage tile(rect.size(), QImage::Format_ARGB32);
            if (tile.isNull()) return false;
            if (output->pixelSize() == 4 && output->colorSpace() == KoColorSpaceRegistry::instance()->rgb8()) {
                output->readBytes(tile.bits(), x, y, rect.width(), rect.height());
            } else {
                tile = output->convertToQImage(nullptr, x, y, rect.width(), rect.height())
                           .convertToFormat(QImage::Format_ARGB32);
            }
            appendPatch(line.ink, tile, rect.topLeft());
        }
    }
    return !line.ink.isEmpty();
}

bool ReverieCore::previewVectorInk(quint64 id, quint64 gestureId, const float *samples,
                                   int offset, int count, float size, quint32 color, int action, float radius)
{
    const bool trimming = action == Trim;
    const bool erasing = action == Erase;
    if (action != Draw && !trimming && !erasing) return false;
    if (action == Draw && !qAlpha(color)) return false;
    if (!(radius >= .05f && radius <= 10000)) return false;
    const int index = m_currentLayer;
    if (!m_document || m_collabActive || m_strokeBatchOpen || m_pluginStrokeOpen ||
        !gestureId || !id || index <= 0 || index >= m_layers.size() || layerId(index) != id ||
        !(size >= .1f && size <= 2048)) return false;
    const auto &e = m_layers[index];
    if (e.nodeType != NodeTypeVector || e.locked || !e.node->isEditable() || (trimming && hasSelection())) return false;
    if (!offset) {
        cancelVectorPreview();
        KisPaintOpPresetSP preset;
        if (action == Draw && m_brushPreset && !readsPixels(m_brushPreset->paintOp().id())) {
            preset = m_brushPreset->clone().dynamicCast<KisPaintOpPreset>();
            if (!preset || !preset->valid() || !preset->settings()) return false;
        }
        m_vectorPreview = std::make_shared<VectorBrushStroke>(m_document, preset, size, color,
            m_brushSecondaryColor, QRandomGenerator::global()->generate());
        m_vectorPreview->gesture = gestureId;
        m_vectorPreview->owner = e.node;
        m_vectorPreview->baseline = reverie::vectorInk(e.node);
        if (!m_vectorPreview->baseline) return false;
        if (hasSelection()) m_vectorPreview->selection = m_selection;
        if (erasing) {
            m_vectorPreview->eraser = std::make_unique<EraserMask>(radius);
        } else if (trimming) {
            m_vectorPreview->trim = std::make_unique<TrimSession>(*m_vectorPreview->baseline, radius);
            m_vectorPreview->trimRadius = radius;
        }
        m_vectorPreview->path.points.reserve(256);
    }
    const auto &live = m_vectorPreview;
    if (!live || live->gesture != gestureId || live->owner.data() != e.node || live->received != offset ||
        live->baseline != reverie::vectorInk(e.node) || bool(live->trim) != trimming ||
        bool(live->eraser) != erasing || !appendSamples(live->path, samples, count, size, action == Draw)) return false;
    live->received += count;
    QRect changed;
    if (erasing) {
        const QRect canvas = m_document->bounds();
        auto dev = layerPaintDeviceFor(e);
        if (!dev || !live->eraser->advance(live->path.points, canvas)) return false;
        if (!live->target) {
            live->target = new KisPaintDevice(*dev);
            live->erasePixels.resize(TileSide * TileSide * dev->pixelSize());
        }
        // Always sample the original tile. Repeated visits must not apply
        // selection feathering more than once or accumulate preview rounding.
        const auto mask = live->eraser->region(vectorSelectionRegion(live->selection, canvas));
        auto *pixels = reinterpret_cast<quint8 *>(live->erasePixels.data());
        for (const auto origin : std::as_const(live->eraser->changed)) {
            const auto tile = QRect(origin, QSize(TileSide, TileSide)) & canvas;
            if (!tile.intersects(mask.bounds)) continue;
            const auto alpha = mask.tile(origin);
            if (alpha.isNull()) continue;
            dev->readBytes(pixels, tile.x(), tile.y(), tile.width(), tile.height());
            for (int y = 0; y < tile.height(); ++y) {
                auto *row = pixels + y * tile.width() * dev->pixelSize();
                dev->colorSpace()->applyInverseAlphaU8Mask(row, alpha.constScanLine(y), tile.width());
            }
            live->target->writeBytes(pixels, tile.x(), tile.y(), tile.width(), tile.height());
            changed |= tile;
        }
    } else if (trimming) {
        if (live->trimRadius != radius || !live->trim->advance(live->path.points, changed)) return false;
        changed &= m_document->bounds();
        if (changed.isEmpty()) return true;
        if (!live->target) {
            auto dev = layerPaintDeviceFor(e);
            if (!dev) return false;
            live->target = new KisPaintDevice(*dev);
        }
        if (!renderVectorRegion(*live->trim->result(), live->target, changed)) return false;
    } else {
        if (!offset && !live->start(live->path.points.first())) return false;
        changed = live->advance(live->path.points, false);
    }
    if (!changed.isEmpty()) {
        live->dirty |= changed;
        markStrokeDirty(changed);
    }
    return true;
}

Snapshot finishVectorTrim(const std::shared_ptr<VectorBrushStroke> &live, const Drawing &before,
                          const float *samples, int count, float radius, QRect &dirty, bool localErase)
{
    if (!live || live->baseline.get() != &before || !samples ||
        count < live->received || count > MaxSamples) return {};
    if (localErase && (!live->eraser || radius != live->eraser->radius)) return {};
    if (!localErase && (!live->trim || radius != live->trimRadius)) return {};
    if (count > live->received &&
        !appendSamples(live->path, samples + live->received * SampleStride, count - live->received,
                       live->size, false)) return {};
    if (localErase) {
        const auto canvas = live->image->bounds();
        if (!live->eraser->advance(live->path.points, canvas)) return {};
        auto after = std::make_shared<Drawing>();
        const auto region = live->eraser->region(vectorSelectionRegion(live->selection, canvas));
        if (!splitRegion(before, region, after.get(), nullptr, dirty) || dirty.isEmpty()) return {};
        return after;
    }
    if (!live->trim->advance(live->path.points, dirty)) return {};
    dirty |= live->dirty;
    return live->trim->result();
}

std::shared_ptr<VectorBrushStroke> ReverieCore::takeVectorPreview(quint64 gestureId)
{
    if (!m_vectorPreview || (gestureId && m_vectorPreview->gesture != gestureId)) return {};
    auto live = std::move(m_vectorPreview);
    if (!live->dirty.isEmpty()) markStrokeDirty(live->dirty);
    return live;
}

void ReverieCore::cancelVectorPreview(quint64 gestureId)
{
    takeVectorPreview(gestureId);
}

KisPaintDeviceSP ReverieCore::displayLayerDeviceFor(const LayerEntry &e) const
{
    if (m_vectorTrimDisplay && e.node == m_layers[m_currentLayer].node) return m_vectorTrimDisplay;
    return layerPaintDeviceFor(e);
}

KisPaintLayer *ReverieCore::attachVectorPreview()
{
    const auto &live = m_vectorPreview;
    if (!live || !live->target || m_currentLayer < 0 || m_currentLayer >= m_layers.size() ||
        live->owner.data() != m_layers[m_currentLayer].node ||
        live->baseline != reverie::vectorInk(live->owner.data())) return nullptr;
    auto *layer = dynamic_cast<KisPaintLayer *>(live->owner.data());
    if (!layer || layer->hasTemporaryTarget()) return nullptr;
    // A trim preview replaces this layer's pixels, including the transparent gaps.
    // Only display composition can read the copy. Saves still see the original.
    if (live->trim || live->eraser) {
        m_vectorTrimDisplay = live->target;
        return nullptr;
    }
    layer->setTemporaryTarget(live->target);
    layer->setTemporaryCompositeOp(QStringLiteral("normal"));
    layer->setTemporaryOpacity(live->opacity);
    layer->setTemporaryChannelFlags(QBitArray());
    layer->setTemporarySelection(nullptr);
    return layer;
}

bool paintVectorBrush(Stroke &line, bool bridge, const Drawing &before, const KisPaintOpPresetSP &active,
                      const KisResourcesInterfaceSP &resources, KisImageSP image, float size, const QColor &secondary,
                      const std::shared_ptr<VectorBrushStroke> &live)
{
    if (!image || line.points.isEmpty()) return false;
    const auto original = line.points.constFirst().brush;
    KisPaintOpPresetSP preset;
    QColor background = secondary;
    quint32 seed = QRandomGenerator::global()->generate();
    if (live) {
        if (live->trim || live->eraser || live->baseline.get() != &before || live->image != image ||
            live->size != size || live->color != line.color || live->painted > line.points.size()) return false;
        if (!live->preset) return true;
        preset = live->preset;
        background = live->secondary;
        seed = live->seed;
    } else if (bridge) {
        if (!original || original->preset.isEmpty()) return false;
        preset = loadVectorPreset(original->preset, resources);
        if (!preset || !preset->valid()) return false;
        size = original->size;
        seed = original->seed;
        background = QColor(preset->settings()->getString("reverieSecondary"));
        if (!background.isValid()) background = Qt::white;
    } else {
        if (!active || readsPixels(active->paintOp().id())) return true;
        preset = active->clone().dynamicCast<KisPaintOpPreset>();
    }
    if (!preset || !preset->valid() || !preset->settings() || readsPixels(preset->paintOp().id())) return false;
    if (bridge) {
        const qreal diameter = preset->settings()->paintOpSize();
        if (!(diameter > 0 && diameter <= 2048)) return false;
    }
    if (!bridge) {
        auto data = snapshot(preset, background);
        // Share identical settings in memory as well as in the on-disk palette.
        for (auto it = before.strokes.crbegin(); it != before.strokes.crend(); ++it) {
            const auto &brush = it->points.first().brush;
            if (brush && brush->preset == data) {
                data = brush->preset;
                break;
            }
        }
        const auto brush = std::make_shared<Brush>(Brush{data, seed, size});
        for (auto &point : line.points) point.brush = brush;
    }
    // Finalise the live paintop itself. Only a connector or a non-interactive
    // draw needs a fresh brush, so random dabs never restart on pen-up.
    auto session = live;
    if (!session) {
        session = std::make_shared<VectorBrushStroke>(image, preset, size, line.color, background, seed);
        if (!session->start(line.points.first())) return false;
    }
    session->advance(line.points, bridge);
    if (!session->capture(line, bridge)) return false;
    if (bridge) {
        // A width correction changes geometry only. Match the connector to
        // that correction independently of the captured pressure sensors.
        QVector<float> scales;
        for (const auto &p : std::as_const(line.points)) {
            const float nominal = qMax(.1f, size * qMax(.05f, p.pressure));
            scales.append(qBound(.5f, p.width / nominal, 2.f));
        }
        if (scales.first() != 1 || scales.last() != 1) scaleInk(line, scales);
    }
    line.updateBounds();
    return true;
}
