// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.jvm.JvmInline

/** Screen-plane angles in degrees, positive right and down. A value class keeps pen events allocation-free. */
@JvmInline
value class PenTilt private constructor(private val bits: Long) {
    val x: Float get() = Float.fromBits((bits ushr 32).toInt())
    val y: Float get() = Float.fromBits(bits.toInt())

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
