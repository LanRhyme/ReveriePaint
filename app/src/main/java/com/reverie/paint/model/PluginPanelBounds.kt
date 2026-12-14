/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPanelBounds.kt - 运行时插件浮动面板尺寸边界与锚点定位纯算法 (无 Android 依赖)
 */
package com.reverie.paint.model

import kotlin.math.roundToInt

/** 运行时 panel.setBounds / panel.open 可调节的宽度范围 (dp) */
val PLUGIN_PANEL_RUNTIME_WIDTH_RANGE: IntRange = 120..560

/** 运行时 panel.setBounds / panel.open 可调节的高度范围 (dp) */
val PLUGIN_PANEL_RUNTIME_HEIGHT_RANGE: IntRange = 96..640

/** 运行时面板锚点集合 */
val PLUGIN_PANEL_ANCHORS: Set<String> = setOf(
    "cursor",
    "center",
    "top_left",
    "top_right",
    "bottom_left",
    "bottom_right",
)

/**
 * 解析并夹取插件浮动面板在宿主可视区域内的左上角像素坐标 (px)。
 *
 * - 当提供显式 [x] / [y] 时按 [unit] (`dp` / `ratio` / `px`) 转换后再与偏移叠加
 * - 当提供 [anchor] 时按锚点计算参考原点:
 *   - `cursor`: 优先对齐 [cursorPx] (水平居中于笔尖, 垂直置于笔尖下方/上方避让区域); 无有效笔尖位置时回落 `center`
 *   - `center` / `top_left` / `top_right` / `bottom_left` / `bottom_right`: 贴合宿主对应位置
 * - 最终结果始终被安全夹取在宿主范围内
 */
fun resolvePluginPanelAnchorOrigin(
    anchor: String?,
    x: Float?,
    y: Float?,
    unit: String,
    offsetXDp: Float,
    offsetYDp: Float,
    cursorPx: Pair<Float, Float>?,
    panelWidthPx: Float,
    panelHeightPx: Float,
    hostWidthPx: Float,
    hostHeightPx: Float,
    density: Float,
    marginDp: Float = 12f,
): Pair<Float, Float> {
    val safeDensity = density.coerceAtLeast(0.5f)
    val safeHostW = hostWidthPx.coerceAtLeast(1f)
    val safeHostH = hostHeightPx.coerceAtLeast(1f)
    val safeW = panelWidthPx.coerceAtLeast(1f)
    val safeH = panelHeightPx.coerceAtLeast(1f)
    val marginPx = marginDp * safeDensity
    val offXPx = offsetXDp * safeDensity
    val offYPx = offsetYDp * safeDensity

    fun axisToPx(raw: Float, hostSpan: Float): Float = when (unit.trim().lowercase()) {
        "ratio" -> raw * hostSpan
        "px" -> raw
        else -> raw * safeDensity
    }

    val maxX = (safeHostW - safeW).coerceAtLeast(0f)
    val maxY = (safeHostH - safeH).coerceAtLeast(0f)

    if (x != null || y != null) {
        val baseCenter = (safeHostW - safeW) / 2f to (safeHostH - safeH) / 2f
        val rawX = if (x != null && x.isFinite()) axisToPx(x, safeHostW) + offXPx else baseCenter.first + offXPx
        val rawY = if (y != null && y.isFinite()) axisToPx(y, safeHostH) + offYPx else baseCenter.second + offYPx
        return rawX.coerceIn(0f, maxX) to rawY.coerceIn(0f, maxY)
    }

    val normalizedAnchor = anchor?.trim()?.lowercase()?.ifEmpty { null }
    val rawOrigin: Pair<Float, Float> = when (normalizedAnchor) {
        "cursor" -> {
            val cur = cursorPx
            if (cur != null && cur.first.isFinite() && cur.second.isFinite()) {
                val gap = 18f * safeDensity
                val desiredX = cur.first - safeW / 2f
                val fitsBelow = cur.second + gap + safeH <= safeHostH - marginPx
                val desiredY = if (fitsBelow) {
                    cur.second + gap
                } else {
                    (cur.second - safeH - gap).coerceAtLeast(marginPx)
                }
                desiredX to desiredY
            } else {
                (safeHostW - safeW) / 2f to (safeHostH - safeH) / 2f
            }
        }
        "top_left" -> marginPx to marginPx
        "top_right" -> (safeHostW - safeW - marginPx) to marginPx
        "bottom_left" -> marginPx to (safeHostH - safeH - marginPx)
        "bottom_right" -> (safeHostW - safeW - marginPx) to (safeHostH - safeH - marginPx)
        else -> (safeHostW - safeW) / 2f to (safeHostH - safeH) / 2f
    }

    val finalX = (rawOrigin.first + offXPx).coerceIn(0f, maxX)
    val finalY = (rawOrigin.second + offYPx).coerceIn(0f, maxY)
    return finalX.roundToInt().toFloat() to finalY.roundToInt().toFloat()
}
