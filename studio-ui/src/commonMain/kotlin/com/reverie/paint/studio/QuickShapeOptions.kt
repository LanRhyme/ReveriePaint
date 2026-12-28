// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.QuickShapeStrokeCapture

data class QuickShapeOptions(
    val enabled: Boolean = true,
    val delayMs: Int = QuickShapeStrokeCapture.DEFAULT_HOLD_DELAY_MS,
    val quadrilaterals: Boolean = false,
    val curves: Boolean = false,
    val arcs: Boolean = false,
    val relaxed: Boolean = false,
    val snap: Boolean = false,
    val perPointPressure: Boolean = false,
    val boxHandles: Boolean = false,
    val contour: Boolean = false,
)
