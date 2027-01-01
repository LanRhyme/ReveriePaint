// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Immutable

enum class HatchStyle(val wire: Int, val kppKey: String) {
    Parallel(0, "nocrosshatching"),
    Perpendicular(1, "perpendicular"),
    MinusFirst(2, "minusthenplus"),
    PlusFirst(3, "plusthenminus"),
    Moire(4, "moirepattern"),
}

/** Line pitch and width are document pixels, independent of the dab diameter. */
@Immutable
data class StampHatching(
    val angle: Float = -60f,
    val separation: Float = 6f,
    val thickness: Float = 1f,
    val originX: Float = 50f,
    val originY: Float = 50f,
    val style: HatchStyle = HatchStyle.Parallel,
    val intervals: Int = 2,
    val antialias: Boolean = false,
    val subpixel: Boolean = false,
    val background: Boolean = false,
    val randomCross: Boolean = false,
    // Checked constant controls also affect output when they have no pressure curve.
    val angleScale: Float = -1f,
    val separationScale: Float = -1f,
    val thicknessScale: Float = -1f,
    val crossScale: Float = -1f,
) {
    private fun strength(v: Float) = v == -1f || v in 0f..1f

    val valid get() = angle in ANGLES && separation in PIXELS && thickness in PIXELS &&
        originX in ORIGINS && originY in ORIGINS && intervals in 2..7 &&
        strength(angleScale) && strength(separationScale) && strength(thicknessScale) && strength(crossScale)

    /** An added pressure curve enables an unchecked sensor without changing its stored default. */
    fun scale(channel: StampChannel, pressure: Boolean): Float {
        val value = when (channel) {
            StampChannel.HatchAngle -> angleScale
            StampChannel.Separation -> separationScale
            StampChannel.Thickness -> thicknessScale
            StampChannel.Crosshatching -> crossScale
            else -> error("Unexpected hatch channel")
        }
        val active = pressure || channel == StampChannel.Crosshatching && randomCross
        return if (value < 0f && active) 1f else value
    }

    companion object {
        val ANGLES = -90f..90f
        val PIXELS = 1f..30f
        val ORIGINS = -300f..300f
    }
}
