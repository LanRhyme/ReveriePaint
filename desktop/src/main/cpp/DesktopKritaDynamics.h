// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <kis_types.h>
#include <string>

namespace reverie::desktop {
std::u16string readPresetDynamics(const KisPaintOpPresetSP &preset);
KisPaintOpPresetSP withPresetDynamics(const KisPaintOpPresetSP &source, const std::u16string &config);
} // namespace reverie::desktop
