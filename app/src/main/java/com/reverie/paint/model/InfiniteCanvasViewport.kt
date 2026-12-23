// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.cos
import kotlin.math.sin

/** 离散按钮与窗口尺寸变化共用。手势仍按触点计算，不经过这里。 */
internal object InfiniteCanvasViewport {
    fun pixelZoom(fit: Float): Float =
        if (fit.isFinite() && fit > 0f) (1f / fit).coerceAtMost(128f) else 1f

    /** 屏幕平移向量随实际倍率和角度一起变换，镜像状态保持不变。 */
    fun centered(
        zoom: Float,
        rotation: Float,
        panX: Float,
        panY: Float,
        fit: Float,
        newZoom: Float = zoom,
        newRotation: Float = rotation,
        newFit: Float = fit,
    ): CanvasViewportTransform {
        val next = newZoom.coerceIn(CanvasFit.minimumZoom(true, newFit), 128f)
        val ratio = next.toDouble() * newFit / (zoom.toDouble() * fit)
        val delta = Math.toRadians((newRotation.toDouble() - rotation) % 360.0)
        val c = cos(delta) * ratio
        val s = sin(delta) * ratio
        return CanvasViewportTransform(
            next, newRotation, (panX * c - panY * s).toFloat(), (panX * s + panY * c).toFloat(),
        )
    }
}
