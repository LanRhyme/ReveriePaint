// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import top.reverienook.revo.ui.RevoWaveLaunch
import top.reverienook.revo.ui.withoutMinimumGathering

internal const val immediateCanvasCreation = true

internal fun RevoWaveLaunch.forCreation() = withoutMinimumGathering()
