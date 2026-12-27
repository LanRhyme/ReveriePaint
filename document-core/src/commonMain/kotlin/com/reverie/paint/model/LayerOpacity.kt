/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import kotlin.math.roundToInt

/**
 * 行内不透明度药丸: 起手百分比 + 横向位移 -> 新百分比 (0..100, 已 clamp)。
 *
 * [fullRangePx] = 走满 100% 需要的横向像素。位移是**起手点到当前点的总位移**
 * 而不是逐帧累加, 所以手指来回抖动不会漂移; 超出两端 clamp 住,
 * 手指退回时数值立即跟回 (和拖动滑杆的手感一致)。
 *
 * 沿用可滚动容器中滑块的手势约定，纵向位移让给列表滚动，横向位移才调节不透明度。
 */
fun layerOpacityScrubPercent(
    startPercent: Int,
    dxPx: Float,
    fullRangePx: Float,
): Int {
    val start = startPercent.coerceIn(0, 100)
    if (!fullRangePx.isFinite() || fullRangePx <= 0f) return start
    val next = start + dxPx / fullRangePx * 100f
    if (!next.isFinite()) return start
    return next.roundToInt().coerceIn(0, 100)
}
