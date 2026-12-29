/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

const val MAX_REFERENCE_IMAGES = 50

data class ReferenceViewState(
    val open: Boolean = false,
    val grayscale: Boolean = false,
    val flipped: Boolean = false,
    val tab: Int = 0,
    val collapsed: Boolean = false,
    val zoom: Float = 1f,
    val rotation: Float = 0f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    // 画布预览页独立视图变换: 与参考图片页互不影响 (issue #208)
    val canvasZoom: Float = 1f,
    val canvasRotation: Float = 0f,
    val canvasPanX: Float = 0f,
    val canvasPanY: Float = 0f,
)
