/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.FloatingEdgeAnchor
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.clampPlacedWindowOrigin
import com.reverie.paint.model.resolveEdgeAnchor
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 从 `onGloballyPositioned` 的 root 坐标与当前 `.offset { IntOffset(offset.x.roundToInt(), ...) }`
 * 反推静止基点 `(restX, restY)`。
 *
 * 必须减去 `roundToInt()` 后的整数值，避免浮点偏移产生 `±0.5px` 取整抖动。
 */
internal fun computeFloatingRestOrigin(posInRoot: Offset, appliedOffset: Offset): Offset = Offset(
    posInRoot.x - appliedOffset.x.roundToInt(),
    posInRoot.y - appliedOffset.y.roundToInt(),
)

/**
 * 拖拽期间对相对基点 `(restX, restY)` + `offset` 型面板做屏幕坐标夹取，并返回新偏移。
 */
internal fun clampFloatingDragOffset(
    restX: Float,
    restY: Float,
    currentOffset: Offset,
    dragAmount: Offset,
    hostW: Float,
    hostH: Float,
    panelW: Float,
    panelH: Float,
    gripLeft: Float = 0f,
    gripTop: Float = 0f,
    gripW: Float = panelW,
    gripH: Float = panelH,
    keepInsidePx: Float,
    out: WindowOrigin,
): Offset {
    if (hostW <= 0f || hostH <= 0f || panelW <= 0f || panelH <= 0f) {
        return currentOffset + dragAmount
    }
    clampPlacedWindowOrigin(
        restX + currentOffset.x + dragAmount.x,
        restY + currentOffset.y + dragAmount.y,
        hostW,
        hostH,
        gripLeft,
        gripTop,
        gripW,
        gripH,
        keepInsidePx,
        out,
    )
    return Offset(out.x - restX, out.y - restY)
}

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

/**
 * 当宿主尺寸、屏幕方向、静止基点或面板自身尺寸变化时，按边缘锚点重算偏移，
 * 保持面板相对最近屏幕边缘的位置并在缩窄视口内安全夹取。
 */
@Composable
internal fun FloatingEdgeAnchorRebaseEffect(
    enabled: Boolean,
    isDragging: Boolean,
    anchor: FloatingEdgeAnchor?,
    hostW: Float,
    hostH: Float,
    isLandscape: Boolean,
    restX: Float,
    restY: Float,
    hasRestOrigin: Boolean,
    panelW: Float,
    panelH: Float,
    gripLeft: Float = 0f,
    gripTop: Float = 0f,
    gripW: Float = panelW,
    gripH: Float = panelH,
    keepInsidePx: Float,
    currentOffset: Offset,
    out: WindowOrigin,
    onApplyOffset: (Offset) -> Unit,
) {
    LaunchedEffect(
        enabled,
        isDragging,
        anchor,
        hostW,
        hostH,
        isLandscape,
        restX,
        restY,
        hasRestOrigin,
        panelW,
        panelH,
    ) {
        if (!enabled || isDragging || anchor == null) return@LaunchedEffect
        if (!hasRestOrigin || hostW <= 0f || hostH <= 0f || panelW <= 0f || panelH <= 0f) return@LaunchedEffect
        resolveEdgeAnchor(
            anchor = anchor,
            panelW = panelW,
            panelH = panelH,
            parentW = hostW,
            parentH = hostH,
            gripLeft = gripLeft,
            gripTop = gripTop,
            gripW = gripW,
            gripH = gripH,
            keepInsidePx = keepInsidePx,
            out = out,
        )
        val targetX = out.x - restX
        val targetY = out.y - restY
        if (abs(targetX - currentOffset.x) > 0.5f || abs(targetY - currentOffset.y) > 0.5f) {
            onApplyOffset(Offset(targetX, targetY))
        }
    }
}
