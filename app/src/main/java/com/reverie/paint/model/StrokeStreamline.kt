// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.exp
import kotlin.math.hypot

/** 基础防抖与笔刷流线共用。每个输入会话独占一个实例，落笔重置，不预测后续位置。 */
internal class StrokeStreamline {
    var x = 0.0
        private set
    var y = 0.0
        private set

    // 较慢的指数平滑点只用来估计运笔方向，不能当作抬笔补线的起点。
    private var anchorX = 0.0
    private var anchorY = 0.0

    fun begin(px: Float, py: Float) {
        x = px.toDouble()
        y = py.toDouble()
        anchorX = x
        anchorY = y
    }

    /** 更新落墨点，返回未加速的系数，避免位置追赶改变压感响应。 */
    fun move(px: Float, py: Float, strength: Double, docToDpScale: Float): Float {
        if (!strength.isFinite() || strength <= 0.0) {
            begin(px, py)
            return 1f
        }
        val s = strength.coerceAtMost(1.0)
        val dx = px - x
        val dy = py - y
        val distance = hypot(dx, dy)
        val scale = if (docToDpScale.isFinite() && docToDpScale > 0f) docToDpScale else 1f
        val boost = (distance / 150.0).coerceAtMost(1.0) * 0.015
        val base = (exp(-s * 5.2) * 0.994 + 0.006 + boost).coerceAtMost(1.0)
        val lagDp = distance * (1.0 - base) * scale
        val thresholdDp = 6.0 + 6.0 * s
        if (lagDp <= thresholdDp) {
            x += dx * base
            y += dy * base
            anchorX = x
            anchorY = y
            return base.toFloat()
        }

        // 保留原有跟笔曲线。沿运笔方向把超出 k 的滞后 d 压缩到 2k - k²/d，避免抬笔补长直线。
        val excess = 1.0 - thresholdDp / lagDp
        val extra = (1.0 - base) * excess * excess
        val alpha = base + extra
        val vx = px - anchorX
        val vy = py - anchorY
        val lengthSq = vx * vx + vy * vy
        val dot = dx * vx + dy * vy
        x += dx * alpha
        y += dy * alpha
        if (dot <= 0.0) {
            // 折返或方向退化，放弃旧方向。
            anchorX = px.toDouble()
            anchorY = py.toDouble()
            return base.toFloat()
        }

        // 将位移分解到方向轴和横向。仅从额外的跟笔量中扣除横向抖动，保留基础平滑响应。
        val along = dot / lengthSq
        val sideX = dx - along * vx
        val sideY = dy - along * vy
        val radiusDp = 4.5 * s
        val deviationSq = (sideX * sideX + sideY * sideY) * scale * scale / (radiusDp * radiusDp)
        val straight = 1.0 / (1.0 + deviationSq * deviationSq)
        // 方向刚建立或采样跨度很大时，逐步降低方向约束，优先跟上笔尖。
        val confidence = minOf(1.0, (1.0 - along) * 1.5, 2.0 * (1.0 - alpha)).coerceAtLeast(0.0)
        val correction = extra * straight * confidence
        x -= correction * sideX
        y -= correction * sideY

        // 转弯时加快参考点更新，避免出弯后仍沿旧方向偏移。
        val turn = 1.0 - straight
        val follow = base + (1.0 - base) * turn * turn
        anchorX += vx * follow
        anchorY += vy * follow
        return base.toFloat()
    }
}
