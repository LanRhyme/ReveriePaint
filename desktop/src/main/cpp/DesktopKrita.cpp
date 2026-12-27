// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#ifdef REVERIE_KRITA
#include "DesktopKritaInternal.h"
#include <QCoreApplication>
#include <QFileInfo>
#include <KoJsonTrader.h>
#include <KisResourceLoaderRegistry.h>
#include <dlfcn.h>
#include <filter/kis_filter_registry.h>
#include <generator/kis_generator_registry.h>
#include <kis_circle_mask_generator.h>
#include <kis_gauss_circle_mask_generator.h>
#include <kis_rect_mask_generator.h>
#endif

namespace reverie::desktop {

bool hasKritaBrushes()
{
#ifdef REVERIE_KRITA
    return true;
#else
    return false;
#endif
}

#ifdef REVERIE_KRITA
QString kritaRoot()
{
    Dl_info info{};
    if (!dladdr(reinterpret_cast<void *>(&kritaRoot), &info)) return {};
    return QFileInfo(QString::fromLocal8Bit(info.dli_fname)).absolutePath();
}

// Only called by the serialized engine worker. The application lives for the JVM lifetime,
// as on Android. No GUI application, window system or event loop needed.
void ensureKritaApplication()
{
    if (QCoreApplication::instance()) return;
    static int argc = 1;
    static char name[] = "ReveriePaint";
    static char *argv[] = {name, nullptr};
    new QCoreApplication(argc, argv);
    // KoJsonTrader snapshots its search directory on construction. Isolate
    // the bundled engines from host Krita plugins with a different ABI.
    const auto previous = qgetenv("KRITA_PLUGIN_PATH");
    qputenv("KRITA_PLUGIN_PATH", (kritaRoot() + "/paintops").toLocal8Bit());
    KoJsonTrader::instance();
    if (previous.isNull()) qunsetenv("KRITA_PLUGIN_PATH");
    else qputenv("KRITA_PLUGIN_PATH", previous);

    // Like Android, attach Krita's qApp-owned registries on the thread that created qApp.
    // A later session may run on another worker. Qt would refuse cross-thread parenting,
    // making each lookup see an empty registry instead of the MyPaint loader or brush filters.
    KisResourceLoaderRegistry::instance();
    KisFilterRegistry::instance();
    KisGeneratorRegistry::instance();
}

namespace {
// This cache owns only a brush tip. The document, symmetry, clipping, preview and history
// all stay in the same raster session as imported tips. Never allocate per sample or dab.
struct AutoTip {
    static constexpr int Side = 256;
    uint8_t pixels[Side * Side];
    int shape = -1;
    float ratio = 0;
    float fade = 0;

    void prepare(int kind, float aspect, float hardness)
    {
        if (shape == kind && ratio == aspect && fade == hardness) return;
        ensureKritaApplication();
        std::unique_ptr<KisMaskGenerator> generator;
        if (kind == 0) {
            generator = std::make_unique<KisCircleMaskGenerator>(Side, aspect, hardness, hardness, 2, true);
        } else if (kind == 1) {
            generator = std::make_unique<KisRectangleMaskGenerator>(Side, aspect, hardness, hardness, 2, true);
        } else {
            generator = std::make_unique<KisGaussCircleMaskGenerator>(Side, aspect, hardness, hardness, 2, true);
        }
        generator->setScale(1, 1);
        shape = -1;
        constexpr double center = (Side - 1) * .5;
        for (int y = 0; y < Side; ++y) {
            for (int x = 0; x < Side; ++x) {
                // Krita's mask is transparency. The desktop stamp consumes coverage.
                pixels[y * Side + x] = 255 - generator->valueAt(x - center, y - center);
            }
        }
        shape = kind;
        ratio = aspect;
        fade = hardness;
    }
};
} // namespace
#endif

bool DesktopRaster::beginKritaStroke(float x, float y, float pressure, Pixel color, float size,
                                     int kind, float ratio, float hardness, float spacing, float angle,
                                     bool erase, const float *copies, int count)
{
#ifdef REVERIE_KRITA
    if (kind < 0 || kind > 2 || !(ratio >= .08f && ratio <= 1 && hardness >= .01f && hardness <= 1)) return false;
    static AutoTip tip;
    tip.prepare(kind, ratio, hardness);
    return beginStampStroke(x, y, pressure, color, size, tip.Side, tip.Side, tip.pixels, spacing, angle, erase,
                            copies, count);
#else
    (void)x; (void)y; (void)pressure; (void)color; (void)size; (void)kind; (void)ratio; (void)hardness;
    (void)spacing; (void)angle; (void)erase; (void)copies; (void)count;
    return false;
#endif
}

} // namespace reverie::desktop
