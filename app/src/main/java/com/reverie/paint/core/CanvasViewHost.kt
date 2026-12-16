/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import androidx.annotation.AnyThread
import androidx.annotation.MainThread
import com.reverie.paint.model.CanvasViewportSnapshot

/**
 * core 层对当前画布视图的最小契约 (视口状态 / 失效 / 手势收口)。
 *
 * 由 UI 层的 CanvasTouchView 实现并注册到 [CanvasViewHostRegistry],
 * 避免 core 直接引用 ui.painting.canvas.CanvasTouchView。
 */
interface CanvasViewHost {
    @get:MainThread val canvasZoom: Float
    @get:MainThread val canvasPanX: Float
    @get:MainThread val canvasPanY: Float
    @get:MainThread val canvasFitScale: Float
    @get:MainThread val isContinuousUndoing: Boolean

    // 主线程写入。崩溃抢救读取方向，自动保存在线程切换后复查交互状态。
    // 各字段独立发布，完整视口快照仍须在主线程获取。
    @get:AnyThread val canvasRotation: Float
    @get:AnyThread val isInteracting: Boolean
    @get:AnyThread val isTransformActive: Boolean

    @MainThread fun applyViewTransform(zoom: Float, rotation: Float, panX: Float, panY: Float)
    @MainThread fun panCenteringDocPoint(docX: Float, docY: Float): Pair<Float, Float>?
    @MainThread fun viewGeometrySnapshot(): CanvasViewportSnapshot
    @MainThread fun updateSystemGestureExclusion()
    @MainThread fun endGestureRotateHold()
    @MainThread fun abortActiveStrokeForHistory(): Boolean

    // 渲染线程可直接通知，宿主负责切回主线程处理 View 状态。
    @AnyThread fun invalidateFromRender()
    @AnyThread fun requestCanvasInvalidate()
    @AnyThread fun requestCanvasInvalidateOnAnimation()
    @AnyThread fun onLiquifyPreviewUpdated()
}

object CanvasViewHostRegistry {
    @Volatile
    var active: CanvasViewHost? = null
}
