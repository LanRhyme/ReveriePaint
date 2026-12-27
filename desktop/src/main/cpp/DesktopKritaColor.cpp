// SPDX-License-Identifier: GPL-3.0-or-later
#include "PigmentMix.h"
#include <KoColorSpaceRegistry.h>
#include <compositeops/KoCompositeOpAlphaBase.h>
#include <KoColorSpaceTraits.h>
#include <KoBgrColorSpaceTraits.h>
#include <compositeops/KoCompositeOps.h>

namespace reverie::desktop {
namespace {
// Let Krita handle source-over alpha, selections and channel locks. Only the
// color interpolation changes, sharing the same RGB weights as ReverieCore.
class DesktopPigmentOver final : public KoCompositeOpAlphaBase<KoBgrU8Traits, DesktopPigmentOver, false>
{
public:
    explicit DesktopPigmentOver(const KoColorSpace *space)
        : KoCompositeOpAlphaBase(space, QStringLiteral("reverie_pigment"), KoCompositeOp::categoryMix()) {}

    static quint8 selectAlpha(quint8 source, quint8) { return source; }
    static void composeColorChannels(quint8 weight, const quint8 *src, quint8 *dst, bool all, const QBitArray &flags)
    {
        if (!weight || (src[0] == dst[0] && src[1] == dst[1] && src[2] == dst[2])) return;
        const auto a = pigment::fromBgra(dst);
        const auto b = pigment::fromBgra(src);
        const auto curve = pigment::bend(pigment::encode(a), pigment::encode(b));
        const auto color = pigment::mix(a, b, weight * (1.f / 255.f), curve);
        for (int i = 0; i < 3; ++i) {
            if (all || flags.testBit(i)) dst[i] = pigment::channel(color[2 - i]);
        }
    }
};
} // namespace

QString pigmentOver(const KoColorSpace *space)
{
    if (!space || space != KoColorSpaceRegistry::instance()->rgb8()) return {};
    const auto id = QStringLiteral("reverie_pigment");
    if (!space->hasCompositeOp(id)) const_cast<KoColorSpace *>(space)->addCompositeOp(new DesktopPigmentOver(space));
    return space->hasCompositeOp(id) ? id : QString();
}

// As in ReverieCore::registerPaintOps, the headless RGB16 space needs
// its composite operations before a smudge strategy can use it.
bool prepareSmudgeColorSpace()
{
    const auto *cs = KoColorSpaceRegistry::instance()->rgb16();
    if (!cs) return false;
    if (!cs->hasCompositeOp(COMPOSITE_COPY)) {
        addStandardCompositeOps<KoBgrU16Traits>(const_cast<KoColorSpace *>(cs));
    }
    return cs->hasCompositeOp(COMPOSITE_COPY);
}
} // namespace reverie::desktop
