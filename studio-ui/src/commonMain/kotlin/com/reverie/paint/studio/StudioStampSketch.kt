// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Immutable

/** The brush diameter controls the neighborhood. Line width is independent, in document pixels. */
@Immutable
data class StampSketch(
    val lineWidth: Int = 1,
    val probability: Float = .5f,
    val offset: Float = .3f,
    val simpleMode: Boolean = false,
    val makeConnection: Boolean = true,
    val magnetify: Boolean = true,
    val randomRGB: Boolean = false,
    val randomOpacity: Boolean = false,
    val distanceOpacity: Boolean = false,
    val distanceDensity: Boolean = true,
    val antiAliasing: Boolean = false,
    val widthScale: Float = 1f,
    val densityScale: Float = 1f,
    val offsetScale: Float = 1f,
) {
    val valid get() = lineWidth in 1..100 && probability in 0f..1f && offset in 0f..2f &&
        widthScale in 0f..1f && densityScale in 0f..1f && offsetScale in 0f..1f
}
