// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import top.reverienook.revo.ui.RevoWaveLaunch

// Earlier launch builds resume the original clock but still require minimum gathering.
internal const val immediateCanvasCreation = false

internal fun RevoWaveLaunch.forCreation() = this
