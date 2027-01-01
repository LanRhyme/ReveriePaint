// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.jvm.JvmInline
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.sqrt

/** Screen-plane angles in degrees, positive right and down. A value class keeps pen events allocation-free. */
@JvmInline
value class PenTilt private constructor(private val bits: Long) {
    val x: Float get() = Float.fromBits((bits ushr 32).toInt())
    val y: Float get() = Float.fromBits(bits.toInt())

    /** Same normalized inputs as KisPaintInformation and the portable DesktopPenTilt sampler. */
    fun elevation(): Float {
        val u = x / 60.0
        val v = y / 60.0
        val cosine = sqrt((u * u + v * v) / (1 + minOf(u * u, v * v)))
        return (acos(cosine.coerceAtMost(1.0)) * 2 / PI).toFloat()
    }

    fun direction(): Float =
        if (this == Upright) .25f else (.5 + atan2(-x.toDouble(), y.toDouble()) / (2 * PI)).toFloat()

    fun horizontal(): Float = 1f - abs(x) / 60f
    fun vertical(): Float = 1f - abs(y) / 60f

    companion object {
        val Upright = PenTilt(0L)

        fun of(x: Float, y: Float): PenTilt {
            val tx = StrokeTiltPolicy.component(x)
            val ty = StrokeTiltPolicy.component(y)
            if (tx == 0f && ty == 0f) return Upright
            return PenTilt((tx.toBits().toLong() shl 32) or (ty.toBits().toLong() and 0xffffffffL))
        }
    }
}
