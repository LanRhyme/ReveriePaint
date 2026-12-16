/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/** 视口尺寸和平移量使用屏幕像素，视口中心和文档尺寸使用文档像素。 */
data class CanvasViewportSnapshot(
    val zoom: Float,
    val fitScale: Float,
    val rotationDeg: Float,
    val panX: Float,
    val panY: Float,
    val viewportWidth: Int,
    val viewportHeight: Int,
    val docWidth: Int,
    val docHeight: Int,
    val viewportCenterDocX: Float,
    val viewportCenterDocY: Float,
    val flipX: Boolean,
    val flipY: Boolean,
) {
    val docToScreenScale: Float get() = zoom * fitScale
}
