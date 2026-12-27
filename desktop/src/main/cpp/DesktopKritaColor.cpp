// SPDX-License-Identifier: GPL-3.0-or-later
#include <KoColorSpaceRegistry.h>
#include <KoColorSpaceTraits.h>
#include <KoBgrColorSpaceTraits.h>
#include <compositeops/KoCompositeOps.h>

namespace reverie::desktop {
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
