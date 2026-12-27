// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopKritaInternal.h"
#include "DesktopKritaDynamics.h"
#include "ReverieBrushResourcePool.h"
#include <KisFakeRunnableStrokeJobsExecutor.h>
#include <KisMaskingBrushRenderer.h>
#include <KisRunnableStrokeJobData.h>
#include <KisResourceLoaderRegistry.h>
#include <KisResourceTypes.h>
#include <kis_paintop_registry.h>
#include <KoColor.h>
#include <QFile>
#include <kis_brush_based_paintop_settings.h>
#include <kis_distance_information.h>
#include <kis_paint_information.h>
#include <kis_painter.h>
#include <kis_paintop.h>
#include <kis_paintop_preset.h>
#include <kis_pixel_selection.h>
#include <kis_selection.h>

// Android and desktop compile the same headless renderer and brush adaptation.
bool reverieMaskingBrushMaskIsAlpha();
void clearReverieMaskingBrushCloneCache();
KisPaintOpPresetSP adaptMaskingPresetForAlpha8Mask(KisPaintOpPresetSP, bool, KisResourcesInterface *);

namespace reverie::desktop {
struct DesktopRaster::PresetLibrary {
    QSharedPointer<ReverieBrushResourcePool> pool = QSharedPointer<ReverieBrushResourcePool>::create();
    KisPaintOpPresetSP original, active;
    std::u16string overrides;

    PresetLibrary()
    {
        pool->setSelfWeak(pool);
        pool->indexBrushDir(kritaRoot() + "/brushes");
        pool->indexPatternDir(kritaRoot() + "/patterns");
    }
    ~PresetLibrary() { clearReverieMaskingBrushCloneCache(); }
};

bool DesktopRaster::loadPreset(const std::u16string &filename, PresetSettings &out)
{
    const auto name = QString::fromStdU16String(filename);
    const bool myPaint = name.endsWith(".myb");
    if (painting() || (!name.endsWith(".kpp") && !myPaint) || name.contains('/') || name.contains('\\') ||
        name.contains(QChar::Null)) return false;
    ensureKritaApplication();
    QFile file(kritaRoot() + "/paintoppresets/" + name);
    if (!file.open(QIODevice::ReadOnly)) return false;
    if (!m_library) m_library = std::make_shared<PresetLibrary>();
    KisPaintOpPresetSP preset;
    if (myPaint) {
        KisPaintOpRegistry::instance(); // register the MyPaint resource loader
        auto *loader = KisResourceLoaderRegistry::instance()->loader(
            ResourceType::PaintOpPresets, QStringLiteral("application/x-mypaint-brush"));
        if (!loader) return false;
        preset = loader->load(name, file, m_library->pool).dynamicCast<KisPaintOpPreset>();
    } else {
        preset.reset(new KisPaintOpPreset(name));
        if (!preset->loadFromDevice(&file, m_library->pool)) return false;
    }
    if (!preset || !preset->valid()) return false;
    auto s = preset->settings();
    if (!s) return false;
    if (preset->paintOp().id() == QStringLiteral("colorsmudge") && !prepareSmudgeColorSpace()) return false;
    double spacing = 0;
    if (auto *bs = dynamic_cast<KisBrushBasedPaintOpSettings *>(s.data())) {
        // Generated tips are not file resources and need not have KoResource::valid set.
        auto tip = bs->brush();
        if (!tip || tip->width() <= 0 || tip->height() <= 0) return false;
        spacing = bs->autoSpacingActive() ? bs->autoSpacingCoeff() : bs->spacing();
    }
    out = {float(s->paintOpSize()), float(s->paintOpOpacity()), float(s->paintOpFlow()),
           float(std::remainder(s->paintOpAngle(), 360.0)), float(spacing)};
    if (std::any_of(out.begin(), out.end(), [](float f) { return !std::isfinite(f); })) return false;
    m_library->original = m_library->active = preset;
    m_library->overrides.clear();
    return true;
}

std::u16string DesktopRaster::presetDynamics() const
{
    return m_library && m_library->original ? readPresetDynamics(m_library->original) : std::u16string{};
}

bool DesktopRaster::setPresetDynamics(const std::u16string &config)
{
    if (painting() || !m_library || !m_library->original) return false;
    if (m_library->overrides == config) return true;
    auto next = withPresetDynamics(m_library->original, config);
    if (!next) return false;
    m_library->overrides = config;
    m_library->active = next;
    return true;
}

struct DesktopRaster::PresetStroke {
    struct Branch {
        KisPainter painter;
        KisDistanceInformation distance;
        KisPaintInformation last;
        std::unique_ptr<Branch> mask;
        explicit Branch(Point p) : distance(QPointF(p.x, p.y), 0), last(QPointF(p.x, p.y), p.pressure) {}
        ~Branch() { painter.end(); }
    };
    KisFakeRunnableStrokeJobsExecutor executor;
    KisPaintDeviceSP masked;
    std::unique_ptr<KisMaskingBrushRenderer> renderer;
    std::unique_ptr<KisPainter> composite;
    std::vector<std::unique_ptr<Branch>> branches;
    QVector<KisRunnableStrokeJobData *> jobs;
    void flush(KisPainter &painter)
    {
        // Match the Android scratchpad. Pixel paintops defer their dabs to
        // runnable jobs. Complete them before exposing dirty tiles to the UI.
        for (;;) {
            jobs.clear();
            const auto result = painter.paintOp()->doAsynchronousUpdate(jobs);
            for (auto *job : jobs) {
                job->run();
                delete job;
            }
            if (jobs.empty() || !result.second) break;
        }
    }
};

bool DesktopRaster::beginPresetStroke(float x, float y, float pressure, Pixel color, float size, float flow,
                                       float angle, float spacing, bool erase, const float *copies, int count)
{
    if (!editable() || !m_library || !m_library->active ||
        !(x >= 0 && y >= 0 && x < m_current.width && y < m_current.height &&
          pressure >= 0 && pressure <= 1 && size >= .5f && size <= 1024 && flow >= 0 && flow <= 1 &&
          std::abs(angle) <= 360 && spacing >= 0 && spacing <= 10)) return false;
    const int used = prepareCopies(copies, count);
    if (used < 0) return false;
    auto preset = qSharedPointerDynamicCast<KisPaintOpPreset>(m_library->active->clone());
    if (!preset || !preset->settings()) return false;
    auto s = preset->settings();
    s->setPaintOpSize(size);
    s->setPaintOpOpacity(double(color >> 24) / 255.);
    s->setPaintOpFlow(flow);
    s->setEraserMode(erase);
    // Eraser presets can request COMPOSITE_ERASE even with the regular brush tool.
    const auto op = s->effectivePaintOpCompositeOp();
    if (alphaLocked() && op == QStringLiteral("erase")) return false;
    if (auto *bs = dynamic_cast<KisBrushBasedPaintOpSettings *>(s.data())) {
        s->setPaintOpAngle(angle < 0 ? angle + 360 : angle);
        if (spacing > 0) {
            if (bs->autoSpacingActive()) bs->setAutoSpacing(true, spacing);
            else bs->setSpacing(spacing);
        }
    }
    syncGraph();
    KisPaintLayerSP node = dynamic_cast<KisPaintLayer *>(m_graph->layers[m_current.active].data());
    if (!node) return false;
    auto preview = std::make_shared<Raster>(*m_current.layers[m_current.active].image);
    auto target = preview->device().pixels;
    auto stroke = std::make_shared<PresetStroke>();
    const auto bounds = editBounds();
    KisSelectionSP selection = new KisSelection();
    selection->pixelSelection()->select(QRect(bounds.x, bounds.y, bounds.w, bounds.h));
    selection->updateProjection();
    const auto finalOp = op.isEmpty() ? QStringLiteral("normal") : op;
    KisPaintOpPresetSP mask;
    if (s->hasMaskingSettings()) {
        mask = adaptMaskingPresetForAlpha8Mask(
            preset->createMaskingPreset(), reverieMaskingBrushMaskIsAlpha(), m_library->pool.data());
        if (!mask || !mask->settings()) return false;
        stroke->masked = new KisPaintDevice(target->colorSpace());
        stroke->renderer = std::make_unique<KisMaskingBrushRenderer>(stroke->masked, s->maskingBrushCompositeOp());
        if (!stroke->renderer->strokeDevice() || !stroke->renderer->maskDevice()) return false;
        // Both paintops accumulate on transparent surfaces. Apply opacity and
        // channel locks once, when combining the masked paint with the layer.
        stroke->composite = std::make_unique<KisPainter>(target, selection);
        stroke->composite->setCompositeOpId(finalOp);
        stroke->composite->setOpacityF(double(color >> 24) / 255.);
        if (node->alphaLocked()) stroke->composite->setChannelFlags(node->channelLockFlags());
        s->setPaintOpOpacity(1.);
    }
    auto startBranch = [&](PresetStroke::Branch &branch, bool secondary) {
        auto &p = branch.painter;
        if (stroke->renderer) {
            p.begin(secondary ? stroke->renderer->maskDevice() : stroke->renderer->strokeDevice());
            p.setCompositeOpId(QStringLiteral("alphadarken"));
            p.setFillStyle(KisPainter::FillStyleForegroundColor);
            p.setStrokeStyle(KisPainter::StrokeStyleBrush);
        } else {
            p.begin(target, selection);
            p.setCompositeOpId(finalOp);
            if (node->alphaLocked()) p.setChannelFlags(node->channelLockFlags());
        }
        p.setRunnableStrokeJobsInterface(&stroke->executor);
        const auto *space = p.device()->colorSpace();
        p.setPaintColor(KoColor(secondary ? QColor(Qt::white) : QColor::fromRgb(color), space));
        p.setBackgroundColor(KoColor(secondary ? Qt::black : Qt::white, space));
        p.setOpacityToUnit();
        p.setPaintOpPreset(secondary ? mask : preset, node, m_graph->image);
        if (!p.paintOp()) return false;
        p.paintAt(branch.last, &branch.distance);
        return true;
    };
    const Point start{x, y, pressure};
    for (int i = 0; i <= used; ++i) {
        Point first = i ? m_copies[i - 1].map(start) : start;
        const float margin = size + 2;
        first.x = std::clamp(first.x, -margin, m_current.width + margin);
        first.y = std::clamp(first.y, -margin, m_current.height + margin);
        auto branch = std::make_unique<PresetStroke::Branch>(first);
        if (!startBranch(*branch, false)) return false;
        if (mask) {
            branch->mask = std::make_unique<PresetStroke::Branch>(first);
            if (!startBranch(*branch->mask, true)) return false;
        }
        stroke->branches.push_back(std::move(branch));
    }
    m_preview = std::move(preview);
    m_preset = std::move(stroke);
    m_brush = PresetBrush;
    m_copyCount = used;
    m_radius = size * .5f;
    movePreset(nullptr, 0);
    return true;
}

void DesktopRaster::movePreset(const float *samples, int count)
{
    m_preview->device(); // release any read cursor used by the last preview
    const auto bounds = editBounds();
    const QRect clip(bounds.x, bounds.y, bounds.w, bounds.h);
    for (int i = 0; i <= m_copyCount; ++i) {
        auto &b = *m_preset->branches[i];
        for (int j = 0; j < count; ++j) {
            const float *sample = samples + 3 * j;
            Point p{sample[0], sample[1], sample[2]};
            if (i) p = m_copies[i - 1].map(p);
            // Captured pointers may move far outside the image while zoomed out.
            // Bound paintLine subdivision even when the selection clips every dab.
            const auto margin = 2 * m_radius + 2;
            const QPointF pos(std::clamp(p.x, -margin, m_current.width + margin),
                              std::clamp(p.y, -margin, m_current.height + margin));
            KisPaintInformation next(pos, p.pressure);
            b.painter.paintLine(b.last, next, &b.distance);
            b.last = next;
            if (b.mask) {
                KisPaintInformation maskNext(pos, p.pressure);
                b.mask->painter.paintLine(b.mask->last, maskNext, &b.mask->distance);
                b.mask->last = maskNext;
            }
        }
        m_preset->flush(b.painter);
        auto regions = b.painter.takeDirtyRegion();
        if (b.mask) {
            m_preset->flush(b.mask->painter);
            regions += b.mask->painter.takeDirtyRegion();
        }
        for (const auto &dirty : regions) {
            const auto r = dirty.intersected(clip);
            if (r.isEmpty()) continue;
            if (m_preset->renderer) {
                // Each preview replaces the previous one, even if a later
                // mask dab subtracts coverage or overlaps a symmetry branch.
                m_preset->renderer->updateProjection(r);
                const auto &base = m_current.layers[m_current.active].image->device();
                KisPainter::copyAreaOptimized(r.topLeft(), base.pixels, m_preview->device().pixels, r);
                m_preset->composite->bitBlt(r.topLeft(), m_preset->masked, r);
            }
            const DirtyRect rect{r.x(), r.y(), r.width(), r.height()};
            m_preview->touched(rect);
            maskBounds(rect);
        }
    }
    // bitBlt tracks its own dirty rectangles as well. They are already
    // represented above and must not accumulate over a long stroke.
    if (m_preset->composite) m_preset->composite->takeDirtyRegion();
}
} // namespace reverie::desktop
