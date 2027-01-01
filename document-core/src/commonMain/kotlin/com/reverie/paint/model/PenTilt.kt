// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.jvm.JvmInline
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Screen-plane angles in degrees, positive right and down, plus clockwise barrel rotation.
 * Three signed fixed-point fields fit in one allocation-free event value. The two projections
 * use 23 bits each (±60°, 1/65536° steps), rotation uses 18 bits (±180°, 1/512° steps).
 */
@JvmInline
value class PenTilt private constructor(private val bits: Long) {
    val x: Float get() = (bits shr 41).toInt() / TILT_SCALE
    val y: Float get() = (bits shl 23 shr 41).toInt() / TILT_SCALE
    val rotation: Float get() = (bits shl 46 shr 46).toInt() / ROTATION_SCALE
    val hasTilt: Boolean get() = bits shr 18 != 0L

    /** Same normalized inputs as KisPaintInformation and the portable DesktopPenTilt sampler. */
    fun elevation(): Float {
        val u = x / 60.0
        val v = y / 60.0
        val cosine = sqrt((u * u + v * v) / (1 + minOf(u * u, v * v)))
        return (acos(cosine.coerceAtMost(1.0)) * 2 / PI).toFloat()
    }

    fun direction(): Float =
        if (!hasTilt) .25f else (.5 + atan2(-x.toDouble(), y.toDouble()) / (2 * PI)).toFloat()

    fun horizontal(): Float = 1f - abs(x) / 60f
    fun vertical(): Float = 1f - abs(y) / 60f

    companion object {
        private const val TILT_SCALE = 65536f
        private const val ROTATION_SCALE = 512f
        val Upright = PenTilt(0L)

        fun of(x: Float, y: Float): PenTilt = of(x, y, 0f)

        fun of(x: Float, y: Float, rotation: Float): PenTilt {
            if (x == 0f && y == 0f && rotation == 0f) return Upright
            val tx = (StrokeTiltPolicy.component(x) * TILT_SCALE).roundToInt().toLong()
            val ty = (StrokeTiltPolicy.component(y) * TILT_SCALE).roundToInt().toLong()
            val angle = if (rotation in -180f..180f) rotation
            else BarrelRotationPolicy.normalizeDegrees(rotation.toDouble()).toFloat()
            val turn = (angle * ROTATION_SCALE).roundToInt().toLong()
            return PenTilt((tx shl 41) or ((ty and 0x7fffffL) shl 18) or (turn and 0x3ffffL))
        }
    }
}
