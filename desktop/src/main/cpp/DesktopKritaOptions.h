// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <kis_types.h>
#include <QMap>
#include <QString>

namespace reverie::desktop {
// Option rows travel with the curves. Apply to an isolated clone, never the loaded factory preset.
bool supportsDabDarkening();
bool supportsPresetMask(const KisPaintOpPresetSP &preset);
bool configurePresetMask(const KisPaintOpPresetSP &preset, bool enabled);
void appendBrushOptions(QString &result, const KisPaintOpPresetSP &preset);
bool applyBrushOptions(const KisPaintOpPresetSP &preset, const QMap<QString, QString> &edits);
} // namespace reverie::desktop
