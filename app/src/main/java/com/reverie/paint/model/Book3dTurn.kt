/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

/**
 * 一次翻页过渡: 与 UI 动效设置无关, 只描述书页自身的运动。
 *
 * @param destination 过渡结束后要落到哪个对开; 弹回原位时为 null
 * @param fromRest true = 从静止起步 (按钮/自动播放/慢速松手), 走缓入缓出;
 *                 false = 顺着手指甩出去的势头继续, 走缓出, 避免松手瞬间速度突变
 */
class Book3dTurnTransition(
    val start: Float,
    val end: Float,
    val startedAtNanos: Long,
    val destination: Int?,
    val fromRest: Boolean = false,
) {
    val durationNanos: Long = durationFor(end - start)

    fun valueAt(nowNanos: Long): Float {
        val t = ((nowNanos - startedAtNanos).toDouble() / durationNanos.toDouble()).coerceIn(0.0, 1.0)
        val eased = if (fromRest) easeInOutCubic(t) else easeOutCubic(t)
        return start + (end - start) * eased.toFloat()
    }

    fun isComplete(nowNanos: Long): Boolean = nowNanos >= startedAtNanos + durationNanos

    companion object {
        private const val MIN_SECONDS = 0.2
        private const val SECONDS_PER_UNIT = 0.45

        /** 翻得越远耗时越长, 最短 0.2s 避免短距离翻页一闪而过 */
        fun durationFor(delta: Float): Long =
            (max(MIN_SECONDS, SECONDS_PER_UNIT * abs(delta)) * 1_000_000_000.0).toLong()

        private fun easeOutCubic(t: Double): Double = 1.0 - (1.0 - t).pow(3)

        private fun easeInOutCubic(t: Double): Double =
            if (t < 0.5) 4.0 * t * t * t else 1.0 - (-2.0 * t + 2.0).pow(3) / 2.0
    }
}
