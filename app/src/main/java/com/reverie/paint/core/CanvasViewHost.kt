/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

/**
 * core 层对当前画布视图的最小契约 (视口状态 / 失效 / 手势收口)。
 *
 * 由 UI 层的 CanvasTouchView 实现并注册到 [CanvasViewHostRegistry],
 * 避免 core 直接引用 ui.painting.canvas.CanvasTouchView。
 */
interface CanvasViewHost {
    val canvasZoom: Float
    val canvasRotation: Float
    val canvasPanX: Float
    val canvasPanY: Float
    val canvasFitScale: Float
    val isInteracting: Boolean
    val isTransformActive: Boolean
    val isContinuousUndoing: Boolean

    fun applyViewTransform(zoom: Float, rotation: Float, panX: Float, panY: Float)
    fun panCenteringDocPoint(docX: Float, docY: Float): Pair<Float, Float>?
    fun viewGeometrySnapshot(): DoubleArray
    fun updateSystemGestureExclusion()
    fun invalidateFromRender()
    fun requestCanvasInvalidate()
    fun requestCanvasInvalidateOnAnimation()
    fun endGestureRotateHold()
    fun abortActiveStrokeForHistory(): Boolean
    fun onLiquifyPreviewUpdated()
}

object CanvasViewHostRegistry {
    @Volatile
    var active: CanvasViewHost? = null
}
