/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import kotlin.math.exp

/**
 * 纯 Kotlin、热路径零分配的时域压感低通滤波器。
 *
 * 按输入事件时间差 [dtMs] 归一化指数平滑系数 (`alpha = 1 - exp(-dt / tau)`),
 * 使 60Hz / 120Hz / 240Hz / 360Hz 手写笔在相同平滑强度下具有一致的滤波响应。
 */
object PressureSmoothingMath {

    private const val MAX_TAU_MS = 160.0
    private const val DISABLED_THRESHOLD = 0.001f

    /**
     * 将平滑强度 `[0f, 1f]` 映射为时间常数 tau (毫秒)。
     * 采用平方映射让低档位 (10%~40%) 具有细腻微调空间, 高档位 (70%~100%) 提供强力抑抖。
     */
    fun timeConstantMs(strength: Float): Double {
        if (strength <= DISABLED_THRESHOLD) return 0.0
        val s = strength.coerceIn(0f, 1f).toDouble()
        return s * s * MAX_TAU_MS
    }

    /**
     * 根据平滑强度与样本时间差 [dtMs] 计算归一化 EMA 系数 `(0.0, 1.0]`。
     * 强度 <= 0.001 时返回 1.0 (完全直通)。
     */
    fun computeAlpha(strength: Float, dtMs: Long): Double {
        val tau = timeConstantMs(strength)
        if (tau <= 0.0) return 1.0
        val safeDt = dtMs.coerceIn(1L, 100L).toDouble()
        return 1.0 - exp(-safeDt / tau)
    }

    /** 单步递推平滑输出, 仅做标量运算无任何堆分配。 */
    fun step(
        previous: Double,
        target: Double,
        strength: Float,
        dtMs: Long,
    ): Double {
        val alpha = computeAlpha(strength, dtMs)
        if (alpha >= 1.0) return target
        return previous + (target - previous) * alpha
    }
}
