// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopKritaInternal.h"
#include "DesktopKritaDynamics.h"
#include "DesktopKritaOptions.h"
#include "ReverieBrushResourcePool.h"
#include "AirbrushTickGate.h"
#include "StrokePaintInfo.h"
#include <KisFakeRunnableStrokeJobsExecutor.h>
#include <KisMaskingBrushRenderer.h>
#include <KisRunnableStrokeJobData.h>
#include <KisResourceLoaderRegistry.h>
#include <KisResourceTypes.h>
#include <kis_paintop_registry.h>
#include <KoCanvasResourcesIds.h>
#include <KoColor.h>
#include <KoLocalStrokeCanvasResources.h>
#include <resources/KoStopGradient.h>
#include <resources/KoPattern.h>
#include <QFileInfo>
#include <QFile>
#include <QPainter>
#include <algorithm>
#include <cmath>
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
    const bool preview = false;

    PresetLibrary()
    {
        pool->setSelfWeak(pool);
        pool->indexBrushDir(kritaRoot() + "/brushes");
        pool->indexPatternDir(kritaRoot() + "/patterns");
    }
    explicit PresetLibrary(const QSharedPointer<ReverieBrushResourcePool> &shared) : pool(shared), preview(true) {}
    ~PresetLibrary() { if (!preview) clearReverieMaskingBrushCloneCache(); }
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

// Follow ReverieCore::renderBrushStrokePreview's brush sizing, samples and alpha mask.
// Share only the resource index. Selection, preset dynamics, history and scratchpad stay untouched.
bool DesktopRaster::renderPresetPreview(const std::u16string &filename, const PresetSettings *edited,
                                        const std::u16string &dynamics, std::vector<uint8_t> &frame)
{
    if (painting() || (m_scratch && m_scratch->painting()) || m_current.layers.empty()) return false;
    constexpr int w = 360, h = 56;
    DesktopRaster strip;
    if (!strip.create(w, h, 0, {}, {})) return false;
    if (!m_library) m_library = std::make_shared<PresetLibrary>();
    strip.m_library = std::make_shared<PresetLibrary>(m_library->pool);
    PresetSettings config;
    if (!strip.loadPreset(filename, config) || !strip.setPresetDynamics(dynamics)) return false;
    if (edited) {
        if (std::any_of(edited->begin(), edited->end(), [](float f) { return !std::isfinite(f); })) return false;
        config = *edited;
    }
    auto preset = strip.m_library->active;
    auto s = preset->settings();
    const auto op = preset->paintOp().id();
    const bool myPaint = op == QStringLiteral("mypaintbrush");
    const bool eraser = s->effectivePaintOpCompositeOp() == QStringLiteral("erase");
    const bool samplesLayer = op == QStringLiteral("colorsmudge") || op == QStringLiteral("deformbrush") ||
                              op == QStringLiteral("filter") || s->getBool(QStringLiteral("HairyInk/soak"), false) ||
                              s->getBool(QStringLiteral("ColorOption/sampleInputColor"), false);
    auto seedLayer = [&] {
        QImage seed(w, h, QImage::Format_ARGB32);
        seed.fill(Qt::transparent);
        QPainter painter(&seed);
        if (eraser) {
            painter.fillRect(QRect(w / 20, h / 4, w * 9 / 10, h / 2), QColor(255, 255, 255, 170));
        } else {
            painter.setPen(Qt::NoPen);
            auto dab = [&](QPointF center, double radius, int peak, int mid) {
                QRadialGradient gradient(center, radius);
                gradient.setColorAt(0, QColor(255, 255, 255, peak));
                gradient.setColorAt(.65, QColor(255, 255, 255, mid));
                gradient.setColorAt(1, QColor(255, 255, 255, 0));
                painter.setBrush(gradient);
                painter.drawEllipse(center, radius, radius);
            };
            dab({w * .26, h * .39}, h * .34, 210, 130);
            dab({w * .48, h * .5}, h * .26, 150, 70);
        }
        painter.end();
        auto base = std::make_shared<Raster>(w, h);
        for (int y = 0; y < h; ++y) base->putRow(y, reinterpret_cast<const Pixel *>(seed.constScanLine(y)));
        strip.m_current.layers.front().image = std::move(base);
    };
    if (eraser) seedLayer();
    const float size = std::clamp(1.f + 2.7f * std::log2(1.f + (config[0] > 0 ? config[0] : 20.f)), 2.8f, 15.f);
    const float opacity = std::clamp(config[1], eraser ? .55f : .25f, 1.f);
    const Pixel ink = (Pixel(std::lround(opacity * 255.f)) << 24) | 0xffffff;
    const int count = myPaint ? 180 : 48;
    float points[180 * 3];
    int times[180];
    for (int i = 0; i < count; ++i) {
        times[i] = i * 8;
        const float t = float(i) / (count - 1);
        const float peak = myPaint ? .98f : .95f, end = myPaint ? .90f : .85f;
        points[i * 3] = w * (.08f + .84f * t);
        points[i * 3 + 1] = h * (.5f - .20f * std::sin(t * 6.28318530718f));
        points[i * 3 + 2] = t < .16f ? .15f + (peak - .15f) * t / .16f :
                            t <= .76f ? peak - (peak - end) * (t - .16f) / .60f :
                            end * (1.f - (t - .76f) / .24f) + .06f;
    }
    auto draw = [&](float flow) {
        if (!strip.beginPresetStroke(points[0], points[1], points[2], ink, size, flow, config[3],
                                     config[4], eraser, nullptr, 0) ||
            !strip.moveStroke(points + 3, count - 1, times + 1) || !strip.endStroke()) return false;
        strip.renderFrame();
        return true;
    };
    if (!draw(config[2])) return false;
    auto visible = [](Pixel pixel) { return (pixel >> 24) >= 12; };
    if (!eraser && std::count_if(strip.m_composite.begin(), strip.m_composite.end(), visible) < 16) {
        // Pure blenders need ink to sample. Only add a backdrop if the unseeded pass was empty.
        if (samplesLayer || myPaint) {
            if (!strip.create(w, h, 0, {}, {})) return false;
            seedLayer();
            if (!draw(config[2])) return false;
        } else if (!edited && s->hasMaskingSettings() && config[2] > 0 && config[2] < 1) {
            // At strip scale a dry mask may eliminate every dab. Normalize the preview's flow
            // in that case, without overwriting user settings or changing the drawing preset.
            if (!draw(1.f)) return false;
        }
    }
    frame = std::move(strip.m_frame);
    return true;
}

struct DesktopRaster::PresetStroke {
    struct Branch {
        KisPainter painter;
        KisDistanceInformation distance;
        KisPaintInformation last;
        std::unique_ptr<Branch> mask;
        reverie::StrokeSpeedSmoother speed;
        reverie::AirbrushTickGate gate;
        explicit Branch(Point p) : distance(QPointF(p.x, p.y), 0), last(QPointF(p.x, p.y), p.pressure)
        {
            speed.reset(last.pos(), 0., true);
            last.setRandomSource(new KisRandomSource());
            last.setPerStrokeRandomSource(new KisPerStrokeRandomSource());
        }
        ~Branch() { painter.end(); }

        void paint(KisPaintInformation next, bool dab)
        {
            if (dab) painter.paintAt(next, &distance);
            else painter.paintLine(last, next, &distance);
            last = next;
        }

        void advance(const QPointF &pos, double pressure, double timeMs, bool airbrush)
        {
            // Keep the engine timeline monotonic and bound the number of catch-up dabs after a stall.
            const auto ms = std::clamp(timeMs, last.currentTime(), last.currentTime() + 100.);
            const bool stationary = pos == last.pos();
            if (airbrush && stationary) {
                double start;
                if (!gate.poll(ms, start)) return;
            } else if (!stationary) {
                gate.onMotion(ms);
            }
            const double velocity = stationary ? 0. : speed.next(pos, ms / 1000.);
            if (stationary) speed.advanceLastTime(ms / 1000.);
            const reverie::StrokePaintSample sample{pos, pressure, 0., 0., 0., ms / 1000.};
            // Masked airbrush ticks stamp both tips, matching ReverieCore::strokeAirbrushTick.
            const bool dab = airbrush && stationary && mask;
            paint(reverie::makePaintInfo(sample, velocity, last.randomSource(), last.perStrokeRandomSource()), dab);
            if (mask) {
                mask->paint(reverie::makePaintInfo(sample, velocity, mask->last.randomSource(),
                                                  mask->last.perStrokeRandomSource()), dab);
            }
        }
    };
    bool airbrush = false;
    std::shared_ptr<KritaGraph> keyGraph;
    KisFakeRunnableStrokeJobsExecutor executor;
    KisPaintLayerSP maskNode;
    KisPaintDeviceSP temporary;
    std::unique_ptr<KisMaskingBrushRenderer> renderer;
    std::unique_ptr<KisPainter> composite;
    std::vector<std::unique_ptr<Branch>> branches;
    QVector<KisRunnableStrokeJobData *> jobs;
    void updateProjection(const QRect &rect, const KisPaintDeviceSP &base, KisPaintDeviceSP target)
    {
        if (renderer) renderer->updateProjection(rect);
        // A later mask dab can subtract coverage or overlap a symmetry branch.
        KisPainter::copyAreaOptimized(rect.topLeft(), base, target, rect);
        composite->bitBlt(rect.topLeft(), temporary, rect);

        // Alpha-darken can leave RGB in a transparent dab, including when the
        // final opacity rounds down to zero. Preserve existing hidden colors
        // instead of committing invisible paint that the preview never showed.
        auto output = target->createRandomAccessorNG();
        KisRandomConstAccessorSP input;
        for (int y = rect.top(); y <= rect.bottom(); ++y) {
            for (int x = rect.left(); x <= rect.right();) {
                output->moveTo(x, y);
                const int n = std::min(output->numContiguousColumns(x), rect.right() - x + 1);
                auto *pixels = reinterpret_cast<Pixel *>(output->rawData());
                const Pixel *original = nullptr;
                for (int i = 0; i < n; ++i) {
                    if (pixels[i] >> 24) continue;
                    if (!original) {
                        if (!input) input = base->createRandomConstAccessorNG();
                        input->moveTo(x, y);
                        original = reinterpret_cast<const Pixel *>(input->rawDataConst());
                    }
                    pixels[i] = original[i] >> 24 ? 0 : original[i];
                }
                x += n;
            }
        }
    }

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
    std::shared_ptr<const Raster> blank;
    if (!prepareStrokeTarget(blank) || !m_library || !m_library->active ||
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
    const bool airbrush = s->getBool(AIRBRUSH_ENABLED,
        s->getBool("AirbrushOption/isAirbrushing", s->getBool("Airbrush/isChecked")));
    if (airbrush) {
        const double rate = s->getDouble(AIRBRUSH_RATE, s->getDouble("AirbrushOption/rate", 30.));
        s->setProperty(AIRBRUSH_ENABLED, true);
        s->setProperty(AIRBRUSH_RATE, std::isfinite(rate) ? qBound(10., rate, 120.) : 30.);
    }
    // The tool is a temporary override. A brush can independently erase with its own tip and dynamics.
    if (erase) s->setEraserMode(true);
    // Eraser presets can request COMPOSITE_ERASE even with the regular brush tool.
    const auto op = s->effectivePaintOpCompositeOp();
    if (alphaLocked() && op == QStringLiteral("erase")) return false;
    bool gradientTip = false;
    if (auto *bs = dynamic_cast<KisBrushBasedPaintOpSettings *>(s.data())) {
        const auto tip = bs->brush();
        if (!tip) return false;
        gradientTip = tip->brushApplication() == GRADIENTMAP;
        const auto offset = s->getDouble("ReverieRotation", 0.);
        s->setPaintOpAngle(std::fmod(angle + qBound(0., offset, 360.) + 360., 360.));
        if (spacing > 0) {
            if (bs->autoSpacingActive()) bs->setAutoSpacing(true, spacing);
            else bs->setSpacing(spacing);
        }
    }
    auto stroke = std::make_shared<PresetStroke>();
    const auto &layer = m_current.layers[m_current.active];
    auto &graph = blank ? stroke->keyGraph : m_graph;
    if (blank) {
        // Some paintops sample the node or the projection as well as the target.
        // Keep their blank and its clones isolated from the editor's cached graph.
        auto frame = m_current;
        frame.layers[frame.active].image = blank;
        if (!frame.resolveNodes()) return false;
        syncGraph(frame, graph);
    } else {
        syncGraph(m_current);
    }
    KisPaintLayerSP node = dynamic_cast<KisPaintLayer *>(graph->layers[m_current.active].data());
    if (!node && layer.maskSelected) {
        // A group has no paint device. Give paintops a detached mask snapshot
        // for the lifetime of the stroke, without adding a node to the graph.
        KisPaintDeviceSP pixels = new KisPaintDevice(*layer.mask->device().pixels);
        stroke->maskNode = new KisPaintLayer(graph->image, {}, 255, pixels);
        node = stroke->maskNode;
    }
    if (!node) return false;
    auto preview = std::make_shared<Raster>(blank ? *blank : *layer.target());
    auto target = preview->device().pixels;
    const auto bounds = editBounds();
    KisSelectionSP selection = new KisSelection();
    if (m_current.selection.shape) {
        quint8 row[MaxSide];
        auto pixels = selection->pixelSelection();
        for (int y = bounds.y; y < bounds.y + bounds.h; ++y) {
            for (int dx = 0; dx < bounds.w; ++dx) {
                row[dx] = m_current.selection.coverage(bounds.x + dx, y);
            }
            pixels->writeBytes(row, bounds.x, y, bounds.w, 1);
        }
    } else selection->pixelSelection()->select(QRect(bounds.x, bounds.y, bounds.w, bounds.h));
    selection->updateProjection();
    auto finalOp = op.isEmpty() ? QStringLiteral("normal") : op;
    if (m_pigmentMixing && finalOp == QStringLiteral("normal")) {
        finalOp = pigmentOver(target->colorSpace());
        if (finalOp.isEmpty()) return false;
    }
    // Gradient textures and tips sample canvas resources even when no Qt canvas is present.
    // Keep the resources on this stroke's clone so previews cannot change the live brush.
    const auto source = s->getString("ColorSource/Type", "plain");
    QColor primaryColor = QColor::fromRgb(color);
    QColor secondaryColor = QColor::fromRgb(s->getInt("ReverieBackground", 0xffffff));
    if (preset->paintOp().id() == "paintbrush" && s->getBool("PressureDarken") &&
        !s->getBool("DarkenUseCurve", true) && !supportsDabDarkening()) {
        // Without a Lab transform, apply constant shading to both endpoints before mixing.
        const auto shade = 1. - qBound(0., s->getDouble("DarkenValue"), 1.);
        for (auto *ink : {&primaryColor, &secondaryColor}) {
            ink->setRgb(qRound(ink->red() * shade), qRound(ink->green() * shade), qRound(ink->blue() * shade));
        }
        s->setProperty("PressureDarken", false);
    }
    KoPatternSP pattern;
    if (source == "pattern" || source == "lockedpattern") {
        const auto name = QFileInfo(s->getString("Texture/Pattern/PatternFileName")).fileName();
        auto patterns = m_library->pool->source<KoPattern>(ResourceType::Patterns);
        if (!name.isEmpty()) pattern = patterns.bestMatch({}, name, {});
        if (!pattern) pattern = patterns.bestMatch({}, "01_canvas.png", {});
        if (!pattern || pattern->width() <= 0 || pattern->height() <= 0) return false;
    }
    KoAbstractGradientSP base;
    if (source == "gradient" || gradientTip ||
        (s->getBool("Texture/Pattern/Enabled") && s->getInt("Texture/Pattern/TexturingMode") == 3)) {
        KoLocalStrokeCanvasResourcesSP resources(new KoLocalStrokeCanvasResources());
        const KoColor foreground(primaryColor, target->colorSpace());
        const KoColor background(secondaryColor, target->colorSpace());
        auto gradient = QSharedPointer<KoStopGradient>::create();
        gradient->setStops({KoGradientStop(0, foreground), KoGradientStop(1, background)});
        base = gradient;
        resources->storeResource(KoCanvasResource::CurrentGradient, QVariant::fromValue(base));
        resources->storeResource(KoCanvasResource::CurrentEffectiveCompositeOp, finalOp);
        resources->storeResource(KoCanvasResource::ForegroundColor, QVariant::fromValue(foreground));
        resources->storeResource(KoCanvasResource::BackgroundColor, QVariant::fromValue(background));
        preset->setCanvasResourcesInterface(resources);
    }
    KisPaintOpPresetSP mask;
    const auto engine = preset->paintOp().id();
    const bool masking = engine != "colorsmudge" && s->hasMaskingSettings();
    const bool wash = engine == "paintbrush" && s->getInt("PaintOpAction", 2) == 2;
    if (wash || masking) stroke->temporary = new KisPaintDevice(target->colorSpace());
    if (masking) {
        mask = adaptMaskingPresetForAlpha8Mask(
            preset->createMaskingPreset(), reverieMaskingBrushMaskIsAlpha(), m_library->pool.data());
        if (!mask || !mask->settings()) return false;
        stroke->renderer = std::make_unique<KisMaskingBrushRenderer>(stroke->temporary, s->maskingBrushCompositeOp());
        if (!stroke->renderer->strokeDevice() || !stroke->renderer->maskDevice()) return false;
    }
    if (stroke->temporary) {
        // Wash and dual brush accumulate on transparent surfaces. Apply opacity
        // and channel locks once when combining the stroke with the layer.
        stroke->composite = std::make_unique<KisPainter>(target, selection);
        stroke->composite->setCompositeOpId(finalOp);
        stroke->composite->setOpacityF(double(color >> 24) / 255.);
        if (alphaLocked()) stroke->composite->setChannelFlags(node->channelLockFlags());
        s->setPaintOpOpacity(1.);
    }
    auto startBranch = [&](PresetStroke::Branch &branch, bool secondary) {
        auto &p = branch.painter;
        if (stroke->temporary) {
            auto device = stroke->temporary;
            if (stroke->renderer) {
                device = secondary ? stroke->renderer->maskDevice() : stroke->renderer->strokeDevice();
            }
            p.begin(device);
            p.setCompositeOpId(QStringLiteral("alphadarken"));
            p.setFillStyle(KisPainter::FillStyleForegroundColor);
            p.setStrokeStyle(KisPainter::StrokeStyleBrush);
        } else {
            p.begin(target, selection);
            p.setCompositeOpId(finalOp);
            if (alphaLocked()) p.setChannelFlags(node->channelLockFlags());
        }
        p.setRunnableStrokeJobsInterface(&stroke->executor);
        const auto *space = p.device()->colorSpace();
        p.setPaintColor(KoColor(secondary ? QColor(Qt::white) : primaryColor, space));
        p.setBackgroundColor(KoColor(secondary ? QColor(Qt::black) : secondaryColor, space));
        if (!secondary && base) p.setGradient(base);
        if (!secondary && pattern) p.setPattern(pattern);
        p.setOpacityToUnit();
        p.setPaintOpPreset(secondary ? mask : preset, node, graph->image);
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
    setStrokeBlank(std::move(blank));
    m_preview = std::move(preview);
    stroke->airbrush = airbrush;
    m_preset = std::move(stroke);
    m_brush = PresetBrush;
    m_copyCount = used;
    m_radius = size * .5f;
    movePreset(nullptr, 0);
    return true;
}

void DesktopRaster::movePreset(const float *samples, int count, const int *times)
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
            b.advance(pos, p.pressure, times ? times[j] : b.last.currentTime() + 8., m_preset->airbrush);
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
            if (m_preset->temporary) {
                const auto &base = strokeBase().device();
                m_preset->updateProjection(r, base.pixels, m_preview->device().pixels);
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
