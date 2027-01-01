// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Immutable

/** Curvebrush uses the normal diameter for line width. The history counts pointer samples. */
@Immutable
data class StampCurveBrush(
    val history: Int = 30,
    val makeConnection: Boolean = false,
    val smoothing: Boolean = false,
    val curvesOpacity: Float = 1f,
    val widthScale: Float = 1f,
    val opacityScale: Float = 1f,
) {
    val valid get() = history in HISTORY && curvesOpacity in 0f..1f && widthScale in 0f..1f && opacityScale in 0f..1f

    companion object {
        val HISTORY = 2..300
    }
}
