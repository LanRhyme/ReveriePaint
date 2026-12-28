/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

/**
 * 计算顶部居中 [ExternalFloatingPillHandle] 相对面板原点的把手矩形。
 */
internal fun topCenteredPillGrip(
    panelW: Float,
    panelH: Float,
    density: Float,
    outRect: FloatArray,
) {
    val panelWidthDp = if (density > 0f) panelW / density else 0f
    val barW = externalPillTouchWidthDp(panelWidthDp) * density
    val barH = EXTERNAL_PINNED_TOP_BAR_HEIGHT_DP * density
    outRect[0] = ((panelW - barW) / 2f).coerceAtLeast(0f)
    outRect[1] = 0f
    outRect[2] = minOf(barW, panelW)
    outRect[3] = minOf(barH, panelH)
}
