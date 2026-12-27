/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/**
 * 画布装饰层（辅助线、选区轮廓、像素网格）的可见性与几何口径。
 *
 * Compose 覆盖层（CanvasOverlay）、主画布（CanvasTouchView.drawCanvas）和前缓冲重放
 * （FrontBufferDecorRecorder）共用这里的判据，保证三处画的是同一份内容、同一套坐标。
 * 桌面端复用像素网格的阈值、透明度与旋转视口裁剪。
 */
object CanvasDecorGeometry {
    const val MAX_VISIBLE_GRID_LINES = 6000

    /** 缩小时始终过滤，避免最近邻跳过细线；放大时由用户选择。 */
    fun shouldFilterBitmap(scale: Float, magnificationInterpolation: Boolean): Boolean =
        scale < 1f || magnificationInterpolation

    /**
     * 绘图辅助线是否显示。只看 [GuideMode]，**不看** `assistedDrawing`：
     * 3D 透视时 assistedDrawing 可能为 false（只显示不吸附），辅助线照样要画。
     * 与 drawDrawingGuides 内部的门（CanvasGuidesOverlay.kt）是同一个判据。
     */
    fun guidesVisible(guide: DrawingGuideConfig): Boolean = guide.mode != GuideMode.OFF

    /**
     * 选区蚂蚁线是否显示（CanvasOverlay 原判据）：非变换工具、存在选区，
     * 且不是"正在用替换模式框新选区"。
     */
    fun selectionOutlineVisible(
        hasSelection: Boolean,
        isTransform: Boolean,
        isSelecting: Boolean,
        selectionMode: Int,
    ): Boolean = !isTransform && hasSelection && (!isSelecting || selectionMode != 0)

    /**
     * Compose 覆盖层的位图尺寸口径（fork 现状：renderW/H，未设置时退回文档尺寸）。
     * 上游 ed32b1a8 已改成"瓦片网格 → 整图 → 文档"；合并时只改这里，覆盖层与前缓冲重放一起跟着变。
     */
    fun overlayBitmapSize(renderSize: Int, docSize: Int): Int = if (renderSize > 0) renderSize else docSize

    /** 像素网格的显示阈值：缩放到 4 倍起才画。 */
    const val PIXEL_GRID_MIN_SCALE = 4f

    /** 像素网格透明度：4x 起从 0 线性升到 8x 的 0.15。低于阈值返回 0。 */
    fun pixelGridAlpha(scale: Float): Float {
        if (!(scale >= PIXEL_GRID_MIN_SCALE)) return 0f
        return ((scale - PIXEL_GRID_MIN_SCALE) / 4f).coerceIn(0f, 1f) * 0.15f
    }

    /** 像素网格是否值得画（透明度低于 0.01 视同不画）。 */
    fun pixelGridDrawn(enabled: Boolean, scale: Float): Boolean = enabled && pixelGridAlpha(scale) > 0.01f

    /** 可见区 `[gx0..gx1] x [gy0..gy1]` 的网格线条数（竖线 + 横线）。 */
    fun pixelGridLineCount(gx0: Int, gx1: Int, gy0: Int, gy1: Int): Int =
        (gx1 - gx0 + 1).coerceAtLeast(0) + (gy1 - gy0 + 1).coerceAtLeast(0)

    /**
     * 把可见区的网格线写进 [out]（`x0, y0, x1, y1` 一组，位图居中坐标），返回写入的 float 个数。
     * 调用方保证 `out.size >= pixelGridLineCount(...) * 4`。零分配。
     */
    fun fillPixelGridLines(
        out: FloatArray,
        gx0: Int,
        gx1: Int,
        gy0: Int,
        gy1: Int,
        halfW: Float,
        halfH: Float,
    ): Int {
        var idx = 0
        val y0 = gy0.toFloat() - halfH
        val y1 = gy1.toFloat() - halfH
        for (gx in gx0..gx1) {
            val x = gx.toFloat() - halfW
            out[idx++] = x
            out[idx++] = y0
            out[idx++] = x
            out[idx++] = y1
        }
        val x0 = gx0.toFloat() - halfW
        val x1 = gx1.toFloat() - halfW
        for (gy in gy0..gy1) {
            val y = gy.toFloat() - halfH
            out[idx++] = x0
            out[idx++] = y
            out[idx++] = x1
            out[idx++] = y
        }
        return idx
    }

    /**
     * 把像素网格线精确裁剪到旋转视口四边形 ([quadX], [quadY] 按顺/逆时针环绕 4 顶点, 位图坐标)
     * 与画布矩形 `[0, sceneW] x [0, sceneH]` 的交集, 避免 45° 旋转下大量空角线段与超长线段拖慢 GPU。
     * 零分配, 返回写入 [out] 的 float 个数。
     */
    fun fillClippedPixelGridLines(
        out: FloatArray,
        gx0: Int,
        gx1: Int,
        gy0: Int,
        gy1: Int,
        sceneW: Int,
        sceneH: Int,
        quadX: FloatArray,
        quadY: FloatArray,
        maxLines: Int = out.size / 4,
    ): Int {
        if (sceneW <= 0 || sceneH <= 0 || maxLines <= 0) return 0
        val halfW = sceneW / 2f
        val halfH = sceneH / 2f
        val maxXBound = sceneW.toFloat()
        val maxYBound = sceneH.toFloat()
        var idx = 0
        var emitted = 0

        for (gx in gx0..gx1) {
            if (emitted >= maxLines) break
            val x = gx.toFloat()
            var yMin = Float.POSITIVE_INFINITY
            var yMax = Float.NEGATIVE_INFINITY
            for (e in 0 until 4) {
                val next = (e + 1) and 3
                val ax = quadX[e]
                val ay = quadY[e]
                val bx = quadX[next]
                val by = quadY[next]
                val dx = bx - ax
                if (kotlin.math.abs(dx) < 1e-5f) {
                    if (kotlin.math.abs(x - ax) <= 0.5f) {
                        if (ay < yMin) yMin = ay
                        if (by < yMin) yMin = by
                        if (ay > yMax) yMax = ay
                        if (by > yMax) yMax = by
                    }
                } else {
                    val t = (x - ax) / dx
                    if (t in -1e-4f..1.0001f) {
                        val y = ay + t.coerceIn(0f, 1f) * (by - ay)
                        if (y < yMin) yMin = y
                        if (y > yMax) yMax = y
                    }
                }
            }
            val cy0 = yMin.coerceIn(0f, maxYBound)
            val cy1 = yMax.coerceIn(0f, maxYBound)
            if (cy1 > cy0) {
                val lx = x - halfW
                out[idx++] = lx
                out[idx++] = cy0 - halfH
                out[idx++] = lx
                out[idx++] = cy1 - halfH
                emitted++
            }
        }

        for (gy in gy0..gy1) {
            if (emitted >= maxLines) break
            val y = gy.toFloat()
            var xMin = Float.POSITIVE_INFINITY
            var xMax = Float.NEGATIVE_INFINITY
            for (e in 0 until 4) {
                val next = (e + 1) and 3
                val ax = quadX[e]
                val ay = quadY[e]
                val bx = quadX[next]
                val by = quadY[next]
                val dy = by - ay
                if (kotlin.math.abs(dy) < 1e-5f) {
                    if (kotlin.math.abs(y - ay) <= 0.5f) {
                        if (ax < xMin) xMin = ax
                        if (bx < xMin) xMin = bx
                        if (ax > xMax) xMax = ax
                        if (bx > xMax) xMax = bx
                    }
                } else {
                    val t = (y - ay) / dy
                    if (t in -1e-4f..1.0001f) {
                        val x = ax + t.coerceIn(0f, 1f) * (bx - ax)
                        if (x < xMin) xMin = x
                        if (x > xMax) xMax = x
                    }
                }
            }
            val cx0 = xMin.coerceIn(0f, maxXBound)
            val cx1 = xMax.coerceIn(0f, maxXBound)
            if (cx1 > cx0) {
                val ly = y - halfH
                out[idx++] = cx0 - halfW
                out[idx++] = ly
                out[idx++] = cx1 - halfW
                out[idx++] = ly
                emitted++
            }
        }
        return idx
    }
}
