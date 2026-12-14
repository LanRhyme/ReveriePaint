/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.model.*
import com.reverie.paint.core.PaintViewModel.FloatingGrip

// 拆分自 PaintViewModel.kt: 同域实现集中于此 (AGENTS.md §6 单文件行数上限)

internal fun PaintViewModel.persistQuickActionsState(updateAnchor: Boolean = false) {
    if (!isAppContextReady()) return
    try {
        if (updateAnchor && isFloatingWindowPositioned(quickActionWindowX, quickActionWindowY)) {
            if (isLandscapeMode) {
                quickActionWindowX_land = quickActionWindowX
                quickActionWindowY_land = quickActionWindowY
            } else {
                quickActionWindowX_port = quickActionWindowX
                quickActionWindowY_port = quickActionWindowY
            }
            captureQuickWindowAnchor(
                quickActionWindowX, quickActionWindowY,
                quickActionGeometry(quickWindowDensity()),
                quickActionAnchors,
                saveToCurrentSlot = true,
            )
        }
        val p = prefs.edit()
        p.putBoolean("quick_action_open", quickActionWindowOpen)
        p.putFloat("quick_action_x_land", quickActionWindowX_land)
        p.putFloat("quick_action_y_land", quickActionWindowY_land)
        p.putFloat("quick_action_x_port", quickActionWindowX_port)
        p.putFloat("quick_action_y_port", quickActionWindowY_port)
        p.putFloat("quick_action_x", quickActionWindowX)
        p.putFloat("quick_action_y", quickActionWindowY)
        quickActionAnchors.land?.let { p.putString("quick_action_anchor_land", it.encode()) }
            ?: p.remove("quick_action_anchor_land")
        quickActionAnchors.port?.let { p.putString("quick_action_anchor_port", it.encode()) }
            ?: p.remove("quick_action_anchor_port")
        p.putBoolean("quick_action_collapsed", quickActionCollapsed)
        p.putString("quick_action_layout", quickActionsConfig.layoutMode.id)
        p.putBoolean("quick_action_show_labels", quickActionsConfig.showLabels)
        p.putFloat("quick_action_ui_scale", quickActionsConfig.uiScale.coerceIn(0.7f, 1.35f))
        p.putInt(
            "quick_action_max_visible",
            QuickActionScrollSpec.clampVisibleCount(quickActionsConfig.maxVisibleCount),
        )
        val actionsStr = quickActionsConfig.actionIds.joinToString(",")
        p.putString("quick_action_actions", actionsStr)
        p.apply()
    } catch (_: Exception) {}
}

internal fun PaintViewModel.persistQuickBrushState(updateAnchor: Boolean = false) {
    if (!isAppContextReady()) return
    try {
        if (updateAnchor && isFloatingWindowPositioned(quickBrushWindowX, quickBrushWindowY)) {
            if (isLandscapeMode) {
                quickBrushWindowX_land = quickBrushWindowX
                quickBrushWindowY_land = quickBrushWindowY
            } else {
                quickBrushWindowX_port = quickBrushWindowX
                quickBrushWindowY_port = quickBrushWindowY
            }
            captureQuickWindowAnchor(
                quickBrushWindowX, quickBrushWindowY,
                quickBrushGeometry(quickWindowDensity()),
                quickBrushAnchors,
                saveToCurrentSlot = true,
            )
        }
        if (isLandscapeMode) {
            quickBrushOrientation_land = quickBrushOrientation
        } else {
            quickBrushOrientation_port = quickBrushOrientation
        }
        val p = prefs.edit()
        p.putBoolean("quick_brush_open", quickBrushWindowOpen)
        p.putFloat("quick_brush_x_land", quickBrushWindowX_land)
        p.putFloat("quick_brush_y_land", quickBrushWindowY_land)
        p.putString("quick_brush_orientation_land", quickBrushOrientation_land)
        p.putFloat("quick_brush_x_port", quickBrushWindowX_port)
        p.putFloat("quick_brush_y_port", quickBrushWindowY_port)
        p.putString("quick_brush_orientation_port", quickBrushOrientation_port)
        p.putFloat("quick_brush_x", quickBrushWindowX)
        p.putFloat("quick_brush_y", quickBrushWindowY)
        quickBrushAnchors.land?.let { p.putString("quick_brush_anchor_land", it.encode()) }
            ?: p.remove("quick_brush_anchor_land")
        quickBrushAnchors.port?.let { p.putString("quick_brush_anchor_port", it.encode()) }
            ?: p.remove("quick_brush_anchor_port")
        p.putBoolean("quick_brush_collapsed", quickBrushCollapsed)
        p.putString("quick_brush_orientation", quickBrushOrientation)
        p.putInt("quick_brush_max_length", quickBrushMaxLength)
        p.putFloat("quick_brush_ui_scale", quickBrushUiScale.coerceIn(0.7f, 1.35f))
        if (brushIdPrefsLoaded) {
            p.putString(com.reverie.paint.core.brushstore.BrushIdPrefs.QUICK_IDS, com.reverie.paint.core.brushstore.BrushIdPrefs.encodeList(quickBrushOrder))
        }
        p.apply()
    } catch (_: Exception) {}
}

internal fun PaintViewModel.updateQuickColorFollowsStylus(enabled: Boolean) {
    quickColorFollowsStylus = enabled
    persistQuickColorState()
}

internal fun PaintViewModel.updateQuickColorAutoHideOnStroke(enabled: Boolean) {
    quickColorAutoHideOnStroke = enabled
    persistQuickColorState()
}

internal fun PaintViewModel.persistQuickColorState(updateAnchor: Boolean = false) {
    if (!isAppContextReady()) return
    try {
        if (updateAnchor && isFloatingWindowPositioned(quickColorWindowX, quickColorWindowY)) {
            if (isLandscapeMode) {
                quickColorWindowX_land = quickColorWindowX
                quickColorWindowY_land = quickColorWindowY
            } else {
                quickColorWindowX_port = quickColorWindowX
                quickColorWindowY_port = quickColorWindowY
            }
            captureQuickWindowAnchor(
                quickColorWindowX, quickColorWindowY,
                quickColorGeometry(quickWindowDensity()),
                quickColorAnchors,
                saveToCurrentSlot = true,
            )
        }
        val p = prefs.edit()
        p.putBoolean("quick_color_open", quickColorWindowOpen && !quickColorEphemeral)
        p.putBoolean("quick_color_follows_stylus", quickColorFollowsStylus)
        p.putBoolean("quick_color_auto_hide_on_stroke", quickColorAutoHideOnStroke)
        p.putFloat("quick_color_x_land", quickColorWindowX_land)
        p.putFloat("quick_color_y_land", quickColorWindowY_land)
        p.putFloat("quick_color_x_port", quickColorWindowX_port)
        p.putFloat("quick_color_y_port", quickColorWindowY_port)
        p.putFloat("quick_color_x", quickColorWindowX)
        p.putFloat("quick_color_y", quickColorWindowY)
        quickColorAnchors.land?.let { p.putString("quick_color_anchor_land", it.encode()) }
            ?: p.remove("quick_color_anchor_land")
        quickColorAnchors.port?.let { p.putString("quick_color_anchor_port", it.encode()) }
            ?: p.remove("quick_color_anchor_port")
        p.putBoolean("quick_color_collapsed", quickColorCollapsed)
        p.putInt("quick_color_tab", quickColorTab)
        p.apply()
    } catch (_: Exception) {}
}

/**
 * 开关快捷调色盘。
 *
 * @param atPointer 首次兜底时是否以笔尖为参照
 * @param ephemeral 是否为笔手势唤起的临时态（是否落笔收起再由用户偏好决定）
 */
internal fun PaintViewModel.toggleQuickColor(atPointer: Boolean = false, ephemeral: Boolean = false) {
    var anchoredToPointer = false
    if (quickColorWindowOpen) {
        quickColorWindowOpen = false
        quickColorEphemeral = false
    } else {
        // 随笔尖弹出(默认) → 每次唤出都定位到笔尖附近，便于就近取色；
        // 固定模式 → 沿用上次拖动位置；从未定位过时仍按笔尖兜底，避免落在屏幕角落。
        anchoredToPointer = atPointer &&
            (quickColorFollowsStylus || isFloatingWindowUnpositioned(quickColorWindowX, quickColorWindowY))
        if (anchoredToPointer) {
            lastPointerScreenPosition?.let { pos ->
                var nx = (pos.x - 110f).coerceAtLeast(0f)
                var ny = (pos.y - 120f).coerceAtLeast(0f)
                val hostW = floatingHostWidthPx
                val hostH = floatingHostHeightPx
                if (hostW > 0f && hostH > 0f) {
                    val geom = quickColorGeometry(quickWindowDensity())
                    if (geom.w <= hostW) nx = nx.coerceIn(0f, hostW - geom.w)
                    if (geom.h <= hostH) ny = ny.coerceIn(0f, hostH - geom.h)
                    captureEdgeAnchor(nx, ny, geom.w, geom.h, hostW, hostH)?.let { anchor ->
                        if (ephemeral) {
                            quickColorAnchors.active = anchor
                        } else {
                            quickColorAnchors.setForOrientation(isLandscapeMode, anchor)
                        }
                    }
                }
                quickColorWindowX = nx
                quickColorWindowY = ny
            } ?: run { anchoredToPointer = false }
        }
        quickColorEphemeral = ephemeral
        quickColorWindowOpen = true
    }
    persistQuickColorState(updateAnchor = anchoredToPointer && !ephemeral)
}

/**
 * 收起「临时态」快捷调色盘(笔手势唤起的那一个)。
 *
 * 由落笔触发，但**是否真的收起取决于用户偏好** [quickColorAutoHideOnStroke]
 * (默认关闭) —— 很多用户要把面板留在画布上随时取色。
 * 常驻态(工具栏打开)始终不受影响。
 */
internal fun PaintViewModel.dismissEphemeralQuickColor() {
    if (quickColorWindowOpen && quickColorEphemeral && quickColorAutoHideOnStroke) {
        toggleQuickColor()
    }
}

internal fun PaintViewModel.swapColors() {
    val c1 = brushColor
    val c2 = brushSecondaryColor
    updateBrushColor(c2)
    updateBrushSecondaryColor(c1)
}

internal fun PaintViewModel.persistQuickOklchState(updateAnchor: Boolean = false) {
    if (!isAppContextReady()) return
    try {
        if (updateAnchor && isFloatingWindowPositioned(quickOklchWindowX, quickOklchWindowY)) {
            if (isLandscapeMode) {
                quickOklchWindowX_land = quickOklchWindowX
                quickOklchWindowY_land = quickOklchWindowY
            } else {
                quickOklchWindowX_port = quickOklchWindowX
                quickOklchWindowY_port = quickOklchWindowY
            }
            captureQuickWindowAnchor(
                quickOklchWindowX, quickOklchWindowY,
                quickOklchGeometry(quickWindowDensity()),
                quickOklchAnchors,
                saveToCurrentSlot = true,
            )
        }
        val p = prefs.edit()
        p.putBoolean("quick_oklch_open", quickOklchWindowOpen)
        p.putFloat("quick_oklch_x_land", quickOklchWindowX_land)
        p.putFloat("quick_oklch_y_land", quickOklchWindowY_land)
        p.putFloat("quick_oklch_x_port", quickOklchWindowX_port)
        p.putFloat("quick_oklch_y_port", quickOklchWindowY_port)
        p.putFloat("quick_oklch_x", quickOklchWindowX)
        p.putFloat("quick_oklch_y", quickOklchWindowY)
        quickOklchAnchors.land?.let { p.putString("quick_oklch_anchor_land", it.encode()) }
            ?: p.remove("quick_oklch_anchor_land")
        quickOklchAnchors.port?.let { p.putString("quick_oklch_anchor_port", it.encode()) }
            ?: p.remove("quick_oklch_anchor_port")
        p.putBoolean("quick_oklch_collapsed", quickOklchCollapsed)
        p.apply()
    } catch (_: Exception) {}
}

internal fun PaintViewModel.toggleQuickOklch(atPointer: Boolean = false) {
    var anchoredToPointer = false
    if (quickOklchWindowOpen) {
        quickOklchWindowOpen = false
    } else {
        if (atPointer) {
            lastPointerScreenPosition?.let { pos ->
                var nx = (pos.x - 110f).coerceAtLeast(0f)
                var ny = (pos.y - 120f).coerceAtLeast(0f)
                val hostW = floatingHostWidthPx
                val hostH = floatingHostHeightPx
                if (hostW > 0f && hostH > 0f) {
                    val geom = quickOklchGeometry(quickWindowDensity())
                    if (geom.w <= hostW) nx = nx.coerceIn(0f, hostW - geom.w)
                    if (geom.h <= hostH) ny = ny.coerceIn(0f, hostH - geom.h)
                }
                quickOklchWindowX = nx
                quickOklchWindowY = ny
                anchoredToPointer = true
            }
        }
        quickOklchWindowOpen = true
    }
    persistQuickOklchState(updateAnchor = anchoredToPointer)
}

internal fun PaintViewModel.persistQuickLayerState(updateAnchor: Boolean = false) {
    if (!isAppContextReady()) return
    try {
        if (updateAnchor && isFloatingWindowPositioned(quickLayerWindowX, quickLayerWindowY)) {
            if (isLandscapeMode) {
                quickLayerWindowX_land = quickLayerWindowX
                quickLayerWindowY_land = quickLayerWindowY
            } else {
                quickLayerWindowX_port = quickLayerWindowX
                quickLayerWindowY_port = quickLayerWindowY
            }
            captureQuickWindowAnchor(
                quickLayerWindowX, quickLayerWindowY,
                quickLayerGeometry(quickWindowDensity()),
                quickLayerAnchors,
                saveToCurrentSlot = true,
            )
        }
        val p = prefs.edit()
        p.putBoolean("quick_layer_open", quickLayerWindowOpen)
        p.putFloat("quick_layer_x_land", quickLayerWindowX_land)
        p.putFloat("quick_layer_y_land", quickLayerWindowY_land)
        p.putFloat("quick_layer_x_port", quickLayerWindowX_port)
        p.putFloat("quick_layer_y_port", quickLayerWindowY_port)
        p.putFloat("quick_layer_x", quickLayerWindowX)
        p.putFloat("quick_layer_y", quickLayerWindowY)
        quickLayerAnchors.land?.let { p.putString("quick_layer_anchor_land", it.encode()) }
            ?: p.remove("quick_layer_anchor_land")
        quickLayerAnchors.port?.let { p.putString("quick_layer_anchor_port", it.encode()) }
            ?: p.remove("quick_layer_anchor_port")
        p.putBoolean("quick_layer_collapsed", quickLayerCollapsed)
        p.putBoolean("quick_layer_pinned", quickLayerPinned)
        p.apply()
    } catch (_: Exception) {}
}

internal fun PaintViewModel.toggleQuickLayer() {
    quickLayerWindowOpen = !quickLayerWindowOpen
    persistQuickLayerState()
}

private data class QuickWindowGeom(
    val w: Float,
    val h: Float,
    val gripLeft: Float,
    val gripTop: Float,
    val gripW: Float,
    val gripH: Float,
)

private fun PaintViewModel.quickWindowDensity(): Float =
    if (isAppContextReady()) appContext.resources.displayMetrics.density.coerceAtLeast(1f) else 1f

private fun PaintViewModel.resolveGeomWithGrip(
    grip: FloatingGrip,
    w: Float,
    h: Float,
    fallbackLeft: Float,
    fallbackTop: Float,
    fallbackW: Float,
    fallbackH: Float,
): QuickWindowGeom = if (grip.placed) {
    QuickWindowGeom(w, h, grip.left, grip.top, grip.width, grip.height)
} else {
    QuickWindowGeom(w, h, fallbackLeft, fallbackTop, fallbackW, fallbackH)
}

private fun PaintViewModel.referenceGeometry(density: Float): QuickWindowGeom {
    if (referenceWindowCollapsed) {
        val ball = 46f * density
        return resolveGeomWithGrip(referenceGrip, ball, ball, 0f, 0f, ball, ball)
    }
    val w = referenceWindowWidth * density
    val gripW = minOf(DragGripSpec.EXTERNAL_PILL_WIDTH_DP * density, w)
    val gripH = DragGripSpec.EXTERNAL_PILL_HEIGHT_DP * density
    val h = referenceWindowHeight * density + gripH
    val gripLeft = ((w - gripW) / 2f).coerceAtLeast(0f)
    return resolveGeomWithGrip(referenceGrip, w, h, gripLeft, 0f, gripW, gripH)
}

private fun PaintViewModel.quickActionGeometry(density: Float): QuickWindowGeom {
    val scale = quickActionsConfig.uiScale.coerceIn(0.7f, 1.35f)
    val hostW = when {
        floatingHostWidthPx > 0f -> floatingHostWidthPx / density
        isAppContextReady() -> appContext.resources.displayMetrics.widthPixels / density
        else -> 800f
    }
    val hostH = when {
        floatingHostHeightPx > 0f -> floatingHostHeightPx / density
        isAppContextReady() -> appContext.resources.displayMetrics.heightPixels / density
        else -> 600f
    }
    val stripMaxDp = QuickActionScrollSpec.maxStripLengthDp(
        maxVisibleCount = quickActionsConfig.maxVisibleCount,
        layoutMode = quickActionsConfig.layoutMode,
        showLabels = quickActionsConfig.showLabels,
        uiScale = scale,
        hostWidthDp = hostW,
        hostHeightDp = hostH,
    )
    val fallbackW = when {
        quickActionCollapsed -> 106f * density
        quickActionsConfig.layoutMode == QuickActionLayoutMode.COLUMN ->
            (if (quickActionsConfig.showLabels) 64f else 52f) * scale * density
        quickActionsConfig.layoutMode == QuickActionLayoutMode.ROW ->
            (stripMaxDp + 32f * scale) * density
        quickActionsConfig.layoutMode == QuickActionLayoutMode.GRID_2 ->
            (if (quickActionsConfig.showLabels) 120f else 108f) * scale * density
        else -> (if (quickActionsConfig.showLabels) 176f else 156f) * scale * density
    }
    val fallbackH = when {
        quickActionCollapsed -> 42f * density
        quickActionsConfig.layoutMode == QuickActionLayoutMode.COLUMN ->
            (stripMaxDp + 32f * scale) * density
        quickActionsConfig.layoutMode == QuickActionLayoutMode.ROW ->
            (if (quickActionsConfig.showLabels) 56f else 48f) * scale * density
        else -> minOf(stripMaxDp + 44f * scale, hostH * 0.6f) * density
    }
    val w = if (quickActionWindowWidth > 0f) quickActionWindowWidth else fallbackW
    val h = if (quickActionWindowHeight > 0f) quickActionWindowHeight else fallbackH
    val gripLeft: Float
    val gripTop: Float
    val gripW: Float
    val gripH: Float
    when {
        quickActionCollapsed -> {
            gripLeft = 0f
            gripTop = 0f
            gripW = w
            gripH = h
        }
        quickActionsConfig.layoutMode == QuickActionLayoutMode.ROW -> {
            val barH = DragGripSpec.QUICK_BRUSH_SIDE_HEIGHT_DP * scale * density
            gripW = minOf(DragGripSpec.QUICK_BRUSH_SIDE_WIDTH_DP * scale * density, w)
            gripH = minOf(barH, h)
            gripLeft = DragGripSpec.QUICK_BRUSH_SIDE_INSET_DP * scale * density
            gripTop = ((h - barH) / 2f).coerceAtLeast(0f)
        }
        quickActionsConfig.layoutMode == QuickActionLayoutMode.COLUMN -> {
            val barW = DragGripSpec.QUICK_BRUSH_TOP_WIDTH_DP * scale * density
            gripW = minOf(barW, w)
            gripH = minOf(DragGripSpec.QUICK_BRUSH_TOP_HEIGHT_DP * scale * density, h)
            gripLeft = ((w - barW) / 2f).coerceAtLeast(0f)
            gripTop = 0f
        }
        else -> {
            gripLeft = 0f
            gripTop = 0f
            gripW = w
            gripH = minOf(DragGripSpec.QUICK_ACTION_TOP_BAR_HEIGHT_DP * scale * density, h)
        }
    }
    return resolveGeomWithGrip(quickActionGrip, w, h, gripLeft, gripTop, gripW, gripH)
}

private fun PaintViewModel.quickBrushGeometry(density: Float): QuickWindowGeom {
    val scale = quickBrushUiScale.coerceIn(0.7f, 1.35f)
    val hostW = when {
        floatingHostWidthPx > 0f -> floatingHostWidthPx / density
        isAppContextReady() -> appContext.resources.displayMetrics.widthPixels / density
        else -> 800f
    }
    val hostH = when {
        floatingHostHeightPx > 0f -> floatingHostHeightPx / density
        isAppContextReady() -> appContext.resources.displayMetrics.heightPixels / density
        else -> 600f
    }
    val stripMaxDp = QuickActionScrollSpec.maxStripLengthDp(
        maxVisibleCount = quickBrushMaxLength,
        layoutMode = if (quickBrushOrientation == "vertical") {
            QuickActionLayoutMode.COLUMN
        } else {
            QuickActionLayoutMode.ROW
        },
        showLabels = false,
        uiScale = scale,
        hostWidthDp = hostW,
        hostHeightDp = hostH,
    )
    val fallbackW = when {
        quickBrushCollapsed -> 106f * density
        quickBrushOrientation == "vertical" -> 48f * scale * density
        else -> (stripMaxDp + 32f * scale) * density
    }
    val fallbackH = when {
        quickBrushCollapsed -> 42f * density
        quickBrushOrientation == "vertical" -> (stripMaxDp + 32f * scale) * density
        else -> 48f * scale * density
    }
    val w = if (quickBrushWindowWidth > 0f) quickBrushWindowWidth else fallbackW
    val h = if (quickBrushWindowHeight > 0f) quickBrushWindowHeight else fallbackH
    val gripLeft: Float
    val gripTop: Float
    val gripW: Float
    val gripH: Float
    when {
        quickBrushCollapsed -> {
            gripLeft = 0f
            gripTop = 0f
            gripW = w
            gripH = h
        }
        quickBrushOrientation == "vertical" -> {
            val barW = DragGripSpec.QUICK_BRUSH_TOP_WIDTH_DP * scale * density
            gripW = minOf(barW, w)
            gripH = minOf(DragGripSpec.QUICK_BRUSH_TOP_HEIGHT_DP * scale * density, h)
            gripLeft = ((w - barW) / 2f).coerceAtLeast(0f)
            gripTop = 0f
        }
        else -> {
            val barH = DragGripSpec.QUICK_BRUSH_SIDE_HEIGHT_DP * scale * density
            gripW = minOf(DragGripSpec.QUICK_BRUSH_SIDE_WIDTH_DP * scale * density, w)
            gripH = minOf(barH, h)
            gripLeft = DragGripSpec.QUICK_BRUSH_SIDE_INSET_DP * scale * density
            gripTop = ((h - barH) / 2f).coerceAtLeast(0f)
        }
    }
    return resolveGeomWithGrip(quickBrushGrip, w, h, gripLeft, gripTop, gripW, gripH)
}

private fun PaintViewModel.quickColorGeometry(density: Float): QuickWindowGeom {
    val fallbackW = if (quickColorCollapsed) 46f * density else 212f * density
    val fallbackH = if (quickColorCollapsed) 46f * density else 272f * density
    val w = if (quickColorWindowWidth > 0f) quickColorWindowWidth else fallbackW
    val h = if (quickColorWindowHeight > 0f) quickColorWindowHeight else fallbackH
    val gripLeft: Float
    val gripW: Float
    val gripH: Float
    if (quickColorCollapsed) {
        gripLeft = 0f
        gripW = w
        gripH = h
    } else {
        val barW = DragGripSpec.EXTERNAL_PILL_WIDTH_DP * density
        gripW = minOf(barW, w)
        gripH = minOf(DragGripSpec.EXTERNAL_PILL_HEIGHT_DP * density, h)
        gripLeft = ((w - barW) / 2f).coerceAtLeast(0f)
    }
    return resolveGeomWithGrip(quickColorGrip, w, h, gripLeft, 0f, gripW, gripH)
}

private fun PaintViewModel.quickOklchGeometry(density: Float): QuickWindowGeom {
    val fallbackW = if (quickOklchCollapsed) 46f * density else 256f * density
    val fallbackH = if (quickOklchCollapsed) 46f * density else 320f * density
    val w = if (quickOklchWindowWidth > 0f) quickOklchWindowWidth else fallbackW
    val h = if (quickOklchWindowHeight > 0f) quickOklchWindowHeight else fallbackH
    val gripLeft: Float
    val gripW: Float
    val gripH: Float
    if (quickOklchCollapsed) {
        gripLeft = 0f
        gripW = w
        gripH = h
    } else {
        val barW = DragGripSpec.EXTERNAL_PILL_WIDTH_DP * density
        gripW = minOf(barW, w)
        gripH = minOf(DragGripSpec.EXTERNAL_PILL_HEIGHT_DP * density, h)
        gripLeft = ((w - barW) / 2f).coerceAtLeast(0f)
    }
    return resolveGeomWithGrip(quickOklchGrip, w, h, gripLeft, 0f, gripW, gripH)
}

private fun PaintViewModel.quickLayerGeometry(density: Float): QuickWindowGeom {
    val fallbackW = if (quickLayerCollapsed) 46f * density else 156f * density
    val fallbackH = if (quickLayerCollapsed) 46f * density else 290f * density
    val w = if (quickLayerWindowWidth > 0f) quickLayerWindowWidth else fallbackW
    val h = if (quickLayerWindowHeight > 0f) quickLayerWindowHeight else fallbackH
    val gripH = if (quickLayerCollapsed) {
        h
    } else {
        minOf(DragGripSpec.QUICK_LAYER_TOP_BAR_HEIGHT_DP * density, h)
    }
    return resolveGeomWithGrip(quickLayerGrip, w, h, 0f, 0f, w, gripH)
}

private fun PaintViewModel.countdownGeometry(density: Float): QuickWindowGeom {
    val w = if (countdownWindowWidth > 0f) countdownWindowWidth else 156f * density
    val h = if (countdownWindowHeight > 0f) countdownWindowHeight else 42f * density
    return QuickWindowGeom(w, h, 0f, 0f, w, h)
}

private fun PaintViewModel.captureQuickWindowAnchor(
    x: Float,
    y: Float,
    geom: QuickWindowGeom,
    slots: PaintViewModel.QuickWindowAnchorSlots,
    saveToCurrentSlot: Boolean,
) {
    val hostW = floatingHostWidthPx
    val hostH = floatingHostHeightPx
    if (hostW <= 0f || hostH <= 0f) return
    val anchor = captureEdgeAnchor(x, y, geom.w, geom.h, hostW, hostH) ?: return
    if (saveToCurrentSlot) {
        slots.setForOrientation(isLandscapeMode, anchor)
    } else {
        slots.active = anchor
    }
}

private fun PaintViewModel.reapplyAnchorForWindow(
    curX: Float,
    curY: Float,
    geom: QuickWindowGeom,
    slots: PaintViewModel.QuickWindowAnchorSlots,
    density: Float,
    write: (Float, Float) -> Unit,
) {
    val anchor = slots.active ?: return
    val hostW = floatingHostWidthPx
    val hostH = floatingHostHeightPx
    if (hostW <= 0f || hostH <= 0f || isFloatingWindowUnpositioned(curX, curY)) return
    resolveEdgeAnchor(
        anchor, geom.w, geom.h, hostW, hostH,
        geom.gripLeft, geom.gripTop, geom.gripW, geom.gripH,
        48f * density, clampScratch,
    )
    if (clampScratch.x != curX || clampScratch.y != curY) {
        write(clampScratch.x, clampScratch.y)
    }
}

internal fun PaintViewModel.reapplyReferenceAnchor(density: Float) =
    reapplyAnchorForWindow(
        referenceWindowX, referenceWindowY, referenceGeometry(density), referenceAnchors, density,
    ) { nx, ny -> referenceWindowX = nx; referenceWindowY = ny }

internal fun PaintViewModel.reapplyQuickActionAnchor(density: Float) =
    reapplyAnchorForWindow(
        quickActionWindowX, quickActionWindowY, quickActionGeometry(density), quickActionAnchors, density,
    ) { nx, ny -> quickActionWindowX = nx; quickActionWindowY = ny }

internal fun PaintViewModel.reapplyQuickBrushAnchor(density: Float) =
    reapplyAnchorForWindow(
        quickBrushWindowX, quickBrushWindowY, quickBrushGeometry(density), quickBrushAnchors, density,
    ) { nx, ny -> quickBrushWindowX = nx; quickBrushWindowY = ny }

internal fun PaintViewModel.reapplyQuickColorAnchor(density: Float) =
    reapplyAnchorForWindow(
        quickColorWindowX, quickColorWindowY, quickColorGeometry(density), quickColorAnchors, density,
    ) { nx, ny -> quickColorWindowX = nx; quickColorWindowY = ny }

internal fun PaintViewModel.reapplyQuickOklchAnchor(density: Float) =
    reapplyAnchorForWindow(
        quickOklchWindowX, quickOklchWindowY, quickOklchGeometry(density), quickOklchAnchors, density,
    ) { nx, ny -> quickOklchWindowX = nx; quickOklchWindowY = ny }

internal fun PaintViewModel.reapplyQuickLayerAnchor(density: Float) =
    reapplyAnchorForWindow(
        quickLayerWindowX, quickLayerWindowY, quickLayerGeometry(density), quickLayerAnchors, density,
    ) { nx, ny -> quickLayerWindowX = nx; quickLayerWindowY = ny }

internal fun PaintViewModel.reapplyCountdownAnchor(density: Float) =
    reapplyAnchorForWindow(
        countdownWindowX, countdownWindowY, countdownGeometry(density), countdownAnchors, density,
    ) { nx, ny -> countdownWindowX = nx; countdownWindowY = ny }

/**
 * 宿主测量尺寸变化或方向变化时，统一从准确视口尺寸解析所有悬浮小窗位置。
 * 宿主尺寸更新后会重基所有使用边缘锚点的窗口，不覆写持久化槽位。
 */
internal fun PaintViewModel.onFloatingHostResized(
    hostW: Float,
    hostH: Float,
    isLandscape: Boolean,
    density: Float,
) {
    if (hostW <= 0f || hostH <= 0f) return
    floatingHostWidthPx = hostW
    floatingHostHeightPx = hostH
    applyOrientationAndResolveWindows(
        newIsLandscape = isLandscape,
        viewportW = hostW,
        viewportH = hostH,
        density = density,
        isExactHostMeasure = true,
    )
}

/**
 * 处理屏幕方向（横屏 / 竖屏）切换或屏幕尺寸变动。
 *
 * 注意：此方法常在 Compose 重新测量前由 `MainActivity.onConfigurationChanged` 调用，
 * 严禁在内部读取尚未更新的 [floatingHostWidthPx] / [floatingHostHeightPx]（否则会用旧方向宽高
 * 挤压新方向坐标），必须直接使用本次传入的 [screenWidthPx] / [screenHeightPx] 临时解析；
 * 随后宿主 `onSizeChanged` 再通过 [onFloatingHostResized] 用精确宿主尺寸刷新。
 */
internal fun PaintViewModel.handleOrientationChange(
    newIsLandscape: Boolean,
    screenWidthPx: Float,
    screenHeightPx: Float,
    density: Float,
) {
    if (screenWidthPx <= 0f || screenHeightPx <= 0f) return
    applyOrientationAndResolveWindows(
        newIsLandscape = newIsLandscape,
        viewportW = screenWidthPx,
        viewportH = screenHeightPx,
        density = density,
        isExactHostMeasure = false,
    )
}

private fun PaintViewModel.applyOrientationAndResolveWindows(
    newIsLandscape: Boolean,
    viewportW: Float,
    viewportH: Float,
    density: Float,
    isExactHostMeasure: Boolean,
) {
    if (viewportW <= 0f || viewportH <= 0f) return

    if (newIsLandscape != isLandscapeMode) {
        val oldLand = isLandscapeMode

        // 1. 若离开方向尚未晋升为边缘锚点但已有上次有效视口尺寸，先为其补存边缘锚点，防止切走时丢失旧位置
        if (lastFloatingViewportW > 0f && lastFloatingViewportH > 0f) {
            fun backfillOldAnchor(
                x: Float,
                y: Float,
                geom: QuickWindowGeom,
                slots: PaintViewModel.QuickWindowAnchorSlots,
                saveSlotXY: (Float, Float) -> Unit,
            ) {
                if (slots.forOrientation(oldLand) == null && isFloatingWindowPositioned(x, y)) {
                    saveSlotXY(x, y)
                    captureEdgeAnchor(x, y, geom.w, geom.h, lastFloatingViewportW, lastFloatingViewportH)?.let {
                        slots.setForOrientation(oldLand, it)
                    }
                }
            }
            backfillOldAnchor(referenceWindowX, referenceWindowY, referenceGeometry(density), referenceAnchors) { x, y ->
                if (oldLand) { referenceWindowX_land = x; referenceWindowY_land = y }
                else { referenceWindowX_port = x; referenceWindowY_port = y }
            }
            backfillOldAnchor(quickActionWindowX, quickActionWindowY, quickActionGeometry(density), quickActionAnchors) { x, y ->
                if (oldLand) { quickActionWindowX_land = x; quickActionWindowY_land = y }
                else { quickActionWindowX_port = x; quickActionWindowY_port = y }
            }
            backfillOldAnchor(quickBrushWindowX, quickBrushWindowY, quickBrushGeometry(density), quickBrushAnchors) { x, y ->
                if (oldLand) { quickBrushWindowX_land = x; quickBrushWindowY_land = y }
                else { quickBrushWindowX_port = x; quickBrushWindowY_port = y }
            }
            if (!quickColorEphemeral) {
                backfillOldAnchor(quickColorWindowX, quickColorWindowY, quickColorGeometry(density), quickColorAnchors) { x, y ->
                    if (oldLand) { quickColorWindowX_land = x; quickColorWindowY_land = y }
                    else { quickColorWindowX_port = x; quickColorWindowY_port = y }
                }
            }
            backfillOldAnchor(quickOklchWindowX, quickOklchWindowY, quickOklchGeometry(density), quickOklchAnchors) { x, y ->
                if (oldLand) { quickOklchWindowX_land = x; quickOklchWindowY_land = y }
                else { quickOklchWindowX_port = x; quickOklchWindowY_port = y }
            }
            backfillOldAnchor(quickLayerWindowX, quickLayerWindowY, quickLayerGeometry(density), quickLayerAnchors) { x, y ->
                if (oldLand) { quickLayerWindowX_land = x; quickLayerWindowY_land = y }
                else { quickLayerWindowX_port = x; quickLayerWindowY_port = y }
            }
            backfillOldAnchor(countdownWindowX, countdownWindowY, countdownGeometry(density), countdownAnchors) { x, y ->
                if (oldLand) { countdownWindowX_land = x; countdownWindowY_land = y }
                else { countdownWindowX_port = x; countdownWindowY_port = y }
            }
        }

        // 2. 切换快捷笔刷横竖排记忆（排布变更时清空旧测量宽高与把手，防止第一帧按旧尺寸计算边缘）
        if (oldLand) quickBrushOrientation_land = quickBrushOrientation
        else quickBrushOrientation_port = quickBrushOrientation
        val nextBrushOrient = if (newIsLandscape) quickBrushOrientation_land else quickBrushOrientation_port
        if (nextBrushOrient != quickBrushOrientation) {
            quickBrushOrientation = nextBrushOrient
            quickBrushWindowWidth = 0f
            quickBrushWindowHeight = 0f
            quickBrushGrip.clear()
        }

        // 3. 更新方向状态
        isLandscapeMode = newIsLandscape

        // 插件悬浮小窗仍走横竖屏独立坐标槽位 (尚未迁移到边缘锚点)
        if (isFloatingWindowPositioned(pluginWindowX, pluginWindowY)) {
            if (oldLand) {
                pluginWindowX_land = pluginWindowX
                pluginWindowY_land = pluginWindowY
            } else {
                pluginWindowX_port = pluginWindowX
                pluginWindowY_port = pluginWindowY
            }
        }
        val pluginSlotX = if (newIsLandscape) pluginWindowX_land else pluginWindowX_port
        val pluginSlotY = if (newIsLandscape) pluginWindowY_land else pluginWindowY_port
        if (isFloatingWindowPositioned(pluginSlotX, pluginSlotY)) {
            pluginWindowX = pluginSlotX
            pluginWindowY = pluginSlotY
        }
        persistPluginWindowState()

        // 4. 切换各常驻浮窗到目标方向的独立槽位；目标方向从未定制过时仅将另一方向锚点挂到 active，
        //    保持跟随而不覆写新方向的持久槽位
        fun switchSlot(
            slots: PaintViewModel.QuickWindowAnchorSlots,
            slotX: Float,
            slotY: Float,
            writeXY: (Float, Float) -> Unit,
        ) {
            val slotAnchor = slots.forOrientation(newIsLandscape)
            if (slotAnchor != null) {
                slots.active = slotAnchor
            } else if (isFloatingWindowPositioned(slotX, slotY)) {
                writeXY(slotX, slotY)
                slots.active = null
            } else {
                slots.active = slots.forOrientation(!newIsLandscape)
            }
        }

        switchSlot(
            referenceAnchors,
            if (newIsLandscape) referenceWindowX_land else referenceWindowX_port,
            if (newIsLandscape) referenceWindowY_land else referenceWindowY_port,
        ) { nx, ny -> referenceWindowX = nx; referenceWindowY = ny }

        switchSlot(
            quickActionAnchors,
            if (newIsLandscape) quickActionWindowX_land else quickActionWindowX_port,
            if (newIsLandscape) quickActionWindowY_land else quickActionWindowY_port,
        ) { nx, ny -> quickActionWindowX = nx; quickActionWindowY = ny }

        switchSlot(
            quickBrushAnchors,
            if (newIsLandscape) quickBrushWindowX_land else quickBrushWindowX_port,
            if (newIsLandscape) quickBrushWindowY_land else quickBrushWindowY_port,
        ) { nx, ny -> quickBrushWindowX = nx; quickBrushWindowY = ny }

        switchSlot(
            quickColorAnchors,
            if (newIsLandscape) quickColorWindowX_land else quickColorWindowX_port,
            if (newIsLandscape) quickColorWindowY_land else quickColorWindowY_port,
        ) { nx, ny -> quickColorWindowX = nx; quickColorWindowY = ny }

        switchSlot(
            quickOklchAnchors,
            if (newIsLandscape) quickOklchWindowX_land else quickOklchWindowX_port,
            if (newIsLandscape) quickOklchWindowY_land else quickOklchWindowY_port,
        ) { nx, ny -> quickOklchWindowX = nx; quickOklchWindowY = ny }

        switchSlot(
            quickLayerAnchors,
            if (newIsLandscape) quickLayerWindowX_land else quickLayerWindowX_port,
            if (newIsLandscape) quickLayerWindowY_land else quickLayerWindowY_port,
        ) { nx, ny -> quickLayerWindowX = nx; quickLayerWindowY = ny }

        switchSlot(
            countdownAnchors,
            if (newIsLandscape) countdownWindowX_land else countdownWindowX_port,
            if (newIsLandscape) countdownWindowY_land else countdownWindowY_port,
        ) { nx, ny -> countdownWindowX = nx; countdownWindowY = ny }

        // 5. 同步钉住主面板的横竖屏活跃锚点
        brushPanelAnchors.active = brushPanelAnchors.forOrientation(newIsLandscape)
            ?: brushPanelAnchors.forOrientation(!newIsLandscape)
        layerPanelAnchors.active = layerPanelAnchors.forOrientation(newIsLandscape)
            ?: layerPanelAnchors.forOrientation(!newIsLandscape)
        colorPanelAnchors.active = colorPanelAnchors.forOrientation(newIsLandscape)
            ?: colorPanelAnchors.forOrientation(!newIsLandscape)
    }

    // 6. 在目标视口尺寸下按边缘锚点或保底规则解析每个常驻浮窗（绝不覆写持久槽位）
    val keepInside = 48f * density
    fun resolveWindow(
        curX: Float,
        curY: Float,
        geom: QuickWindowGeom,
        slots: PaintViewModel.QuickWindowAnchorSlots,
        allowPromoteSlot: Boolean = true,
        writeXY: (Float, Float) -> Unit,
        writeLegacySlot: (Float, Float) -> Unit,
        persistPromoted: () -> Unit,
    ) {
        val activeAnchor = slots.active
        if (activeAnchor != null) {
            resolveEdgeAnchor(
                activeAnchor, geom.w, geom.h, viewportW, viewportH,
                geom.gripLeft, geom.gripTop, geom.gripW, geom.gripH,
                keepInside, clampScratch,
            )
            if (clampScratch.x != curX || clampScratch.y != curY) {
                writeXY(clampScratch.x, clampScratch.y)
            }
        } else if (isFloatingWindowPositioned(curX, curY)) {
            val nx: Float
            val ny: Float
            if (curX >= 0f && curY >= 0f && geom.w <= viewportW && geom.h <= viewportH) {
                nx = curX.coerceIn(0f, viewportW - geom.w)
                ny = curY.coerceIn(0f, viewportH - geom.h)
            } else {
                clampPlacedWindowOrigin(
                    curX, curY, viewportW, viewportH,
                    geom.gripLeft, geom.gripTop, geom.gripW, geom.gripH,
                    keepInside, clampScratch,
                )
                nx = clampScratch.x
                ny = clampScratch.y
            }
            if (nx != curX || ny != curY) {
                writeXY(nx, ny)
            }
            if (isExactHostMeasure && allowPromoteSlot) {
                val inferred = captureEdgeAnchor(nx, ny, geom.w, geom.h, viewportW, viewportH)
                if (inferred != null) {
                    slots.setForOrientation(isLandscapeMode, inferred)
                    writeLegacySlot(nx, ny)
                    persistPromoted()
                }
            }
        }
    }

    resolveWindow(
        referenceWindowX, referenceWindowY, referenceGeometry(density), referenceAnchors,
        writeXY = { nx, ny -> referenceWindowX = nx; referenceWindowY = ny },
        writeLegacySlot = { nx, ny ->
            if (isLandscapeMode) { referenceWindowX_land = nx; referenceWindowY_land = ny }
            else { referenceWindowX_port = nx; referenceWindowY_port = ny }
        },
        persistPromoted = { persistReferenceState(updateAnchor = false) },
    )
    resolveWindow(
        quickActionWindowX, quickActionWindowY, quickActionGeometry(density), quickActionAnchors,
        writeXY = { nx, ny -> quickActionWindowX = nx; quickActionWindowY = ny },
        writeLegacySlot = { nx, ny ->
            if (isLandscapeMode) { quickActionWindowX_land = nx; quickActionWindowY_land = ny }
            else { quickActionWindowX_port = nx; quickActionWindowY_port = ny }
        },
        persistPromoted = { persistQuickActionsState(updateAnchor = false) },
    )
    resolveWindow(
        quickBrushWindowX, quickBrushWindowY, quickBrushGeometry(density), quickBrushAnchors,
        writeXY = { nx, ny -> quickBrushWindowX = nx; quickBrushWindowY = ny },
        writeLegacySlot = { nx, ny ->
            if (isLandscapeMode) { quickBrushWindowX_land = nx; quickBrushWindowY_land = ny }
            else { quickBrushWindowX_port = nx; quickBrushWindowY_port = ny }
        },
        persistPromoted = { persistQuickBrushState(updateAnchor = false) },
    )
    resolveWindow(
        quickColorWindowX, quickColorWindowY, quickColorGeometry(density), quickColorAnchors,
        allowPromoteSlot = !quickColorEphemeral,
        writeXY = { nx, ny -> quickColorWindowX = nx; quickColorWindowY = ny },
        writeLegacySlot = { nx, ny ->
            if (isLandscapeMode) { quickColorWindowX_land = nx; quickColorWindowY_land = ny }
            else { quickColorWindowX_port = nx; quickColorWindowY_port = ny }
        },
        persistPromoted = { persistQuickColorState(updateAnchor = false) },
    )
    resolveWindow(
        quickOklchWindowX, quickOklchWindowY, quickOklchGeometry(density), quickOklchAnchors,
        writeXY = { nx, ny -> quickOklchWindowX = nx; quickOklchWindowY = ny },
        writeLegacySlot = { nx, ny ->
            if (isLandscapeMode) { quickOklchWindowX_land = nx; quickOklchWindowY_land = ny }
            else { quickOklchWindowX_port = nx; quickOklchWindowY_port = ny }
        },
        persistPromoted = { persistQuickOklchState(updateAnchor = false) },
    )
    resolveWindow(
        quickLayerWindowX, quickLayerWindowY, quickLayerGeometry(density), quickLayerAnchors,
        writeXY = { nx, ny -> quickLayerWindowX = nx; quickLayerWindowY = ny },
        writeLegacySlot = { nx, ny ->
            if (isLandscapeMode) { quickLayerWindowX_land = nx; quickLayerWindowY_land = ny }
            else { quickLayerWindowX_port = nx; quickLayerWindowY_port = ny }
        },
        persistPromoted = { persistQuickLayerState(updateAnchor = false) },
    )
    resolveWindow(
        countdownWindowX, countdownWindowY, countdownGeometry(density), countdownAnchors,
        writeXY = { nx, ny -> countdownWindowX = nx; countdownWindowY = ny },
        writeLegacySlot = { nx, ny ->
            if (isLandscapeMode) { countdownWindowX_land = nx; countdownWindowY_land = ny }
            else { countdownWindowX_port = nx; countdownWindowY_port = ny }
        },
        persistPromoted = { persistCountdownWindowState(updateAnchor = false) },
    )

    // 插件悬浮小窗: 整窗夹取 (无边缘锚点), 未定位哨兵不夹
    if (isFloatingWindowPositioned(pluginWindowX, pluginWindowY)) {
        val pluginW = if (pluginWindowWidth > 0f) pluginWindowWidth else 240f * density
        val pluginH = if (pluginWindowHeight > 0f) pluginWindowHeight else 160f * density
        val nextX = pluginWindowX.coerceIn(0f, (viewportW - pluginW).coerceAtLeast(0f))
        val nextY = pluginWindowY.coerceIn(0f, (viewportH - pluginH).coerceAtLeast(0f))
        if (nextX != pluginWindowX || nextY != pluginWindowY) {
            pluginWindowX = nextX
            pluginWindowY = nextY
            persistPluginWindowState()
        }
    }

    if (isExactHostMeasure) {
        lastFloatingViewportW = viewportW
        lastFloatingViewportH = viewportH
    }
}

/**
 * 夹一个窗: 有实测把手就用实测矩形, 没有时用 [fallbackLeft]/[fallbackTop]/[fallbackW]/[fallbackH]。
 *
 * 实测把手总是缺一帧 —— 宿主 Box 在 measure 阶段就回调 onSizeChanged, 而子节点的把手要到
 * place 阶段才 onGloballyPositioned, 所以首帧/方向切换时走兜底。兜底几何统一引用 DragGripSpec,
 * 与 ui 侧实际尺寸同源, 不会悄悄漂移。
 */
internal fun PaintViewModel.applyGripClamp(
    x: Float,
    y: Float,
    grip: FloatingGrip,
    fallbackLeft: Float,
    fallbackTop: Float,
    fallbackW: Float,
    fallbackH: Float,
    parentW: Float,
    parentH: Float,
    keepInside: Float,
    persist: Boolean,
    write: (Float, Float) -> Unit,
    save: () -> Unit,
) {
    val gripLeft: Float
    val gripTop: Float
    val gripW: Float
    val gripH: Float
    if (grip.placed) {
        gripLeft = grip.left
        gripTop = grip.top
        gripW = grip.width
        gripH = grip.height
    } else {
        gripLeft = fallbackLeft
        gripTop = fallbackTop
        gripW = fallbackW
        gripH = fallbackH
    }
    clampPlacedWindowOrigin(
        x, y, parentW, parentH, gripLeft, gripTop, gripW, gripH, keepInside, clampScratch,
    )
    val nx = clampScratch.x
    val ny = clampScratch.y
    if (nx != x || ny != y) {
        write(nx, ny)
        if (persist) save()
    }
}

/**
 * 将各悬浮快捷小窗按绘画页布局夹取: 左右可出界但留住 48dp 拖把手, 顶部不允许滑出。
 * 已测量的把手优先; 未测量时用各窗布局对应的把手 fallback。
 * persist=false 用于拖拽过程中的实时夹取: 只改内存坐标, 不落盘 (落盘仍由松手时的 onDragEnd 负责)。
 * 通过 [isFloatingWindowPositioned] 跳过「未定位」哨兵 (-1,-1), 避免把未打开过的窗夹到左上角,
 * 同时保留合法的左沿/左上角负坐标继续参与夹取。
 */
internal fun PaintViewModel.clampQuickWindowsToSafeArea(
    parentW: Float,
    parentH: Float,
    density: Float,
    persist: Boolean = true,
) {
    if (parentW <= 0f || parentH <= 0f) return
    val keepInside = 48f * density

    // 1. Reference Window: 顶栏整宽 (展开 38dp / 收起 28dp 拖动条)。未定位哨兵不夹。
    if (isFloatingWindowPositioned(referenceWindowX, referenceWindowY)) {
        val geom = referenceGeometry(density)
        applyGripClamp(
            referenceWindowX, referenceWindowY, referenceGrip,
            geom.gripLeft, geom.gripTop, geom.gripW, geom.gripH,
            parentW, parentH, keepInside, persist,
            { nx, ny -> referenceWindowX = nx; referenceWindowY = ny },
            ::persistReferenceState,
        )
    }

    // 2. Quick Action Window: 顶栏整宽 (展开 24dp), 折叠时把手就是整窗
    if (isFloatingWindowPositioned(quickActionWindowX, quickActionWindowY)) {
        val geom = quickActionGeometry(density)
        applyGripClamp(
            quickActionWindowX, quickActionWindowY, quickActionGrip,
            geom.gripLeft, geom.gripTop, geom.gripW, geom.gripH,
            parentW, parentH, keepInside, persist,
            { nx, ny -> quickActionWindowX = nx; quickActionWindowY = ny },
            ::persistQuickActionsState,
        )
    }

    // 3. Quick Brush Window: 折叠整窗; 竖向顶部握把; 横向左端握把
    if (isFloatingWindowPositioned(quickBrushWindowX, quickBrushWindowY)) {
        val geom = quickBrushGeometry(density)
        applyGripClamp(
            quickBrushWindowX, quickBrushWindowY, quickBrushGrip,
            geom.gripLeft, geom.gripTop, geom.gripW, geom.gripH,
            parentW, parentH, keepInside, persist,
            { nx, ny -> quickBrushWindowX = nx; quickBrushWindowY = ny },
            ::persistQuickBrushState,
        )
    }

    // 4. Quick Color Window: 折叠整窗 46dp; 展开居中 60x16 小横条
    if (isFloatingWindowPositioned(quickColorWindowX, quickColorWindowY)) {
        val geom = quickColorGeometry(density)
        applyGripClamp(
            quickColorWindowX, quickColorWindowY, quickColorGrip,
            geom.gripLeft, geom.gripTop, geom.gripW, geom.gripH,
            parentW, parentH, keepInside, persist,
            { nx, ny -> quickColorWindowX = nx; quickColorWindowY = ny },
            ::persistQuickColorState,
        )
    }

    // 5. Quick OKLCH Window: 折叠整窗 46dp; 展开宽 256dp, 把手同颜色窗
    if (isFloatingWindowPositioned(quickOklchWindowX, quickOklchWindowY)) {
        val geom = quickOklchGeometry(density)
        applyGripClamp(
            quickOklchWindowX, quickOklchWindowY, quickOklchGrip,
            geom.gripLeft, geom.gripTop, geom.gripW, geom.gripH,
            parentW, parentH, keepInside, persist,
            { nx, ny -> quickOklchWindowX = nx; quickOklchWindowY = ny },
            ::persistQuickOklchState,
        )
    }

    // 6. Quick Layer Window: 折叠整窗 46dp; 展开顶栏 38dp
    if (isFloatingWindowPositioned(quickLayerWindowX, quickLayerWindowY)) {
        val geom = quickLayerGeometry(density)
        applyGripClamp(
            quickLayerWindowX, quickLayerWindowY, quickLayerGrip,
            geom.gripLeft, geom.gripTop, geom.gripW, geom.gripH,
            parentW, parentH, keepInside, persist,
            { nx, ny -> quickLayerWindowX = nx; quickLayerWindowY = ny },
            ::persistQuickLayerState,
        )
    }

    if (isFloatingWindowPositioned(countdownWindowX, countdownWindowY)) {
        val geom = countdownGeometry(density)
        val maxX = (parentW - geom.w).coerceAtLeast(0f)
        val maxY = (parentH - geom.h).coerceAtLeast(0f)
        val nextX = countdownWindowX.coerceIn(0f, maxX)
        val nextY = countdownWindowY.coerceIn(0f, maxY)
        if (nextX != countdownWindowX || nextY != countdownWindowY) {
            countdownWindowX = nextX
            countdownWindowY = nextY
            if (persist) persistCountdownWindowState()
        }
    }

    // 插件悬浮小窗: 整窗夹取 (同倒计时窗), 未定位哨兵不夹
    if (isFloatingWindowPositioned(pluginWindowX, pluginWindowY)) {
        val width = if (pluginWindowWidth > 0f) pluginWindowWidth else 240f * density
        val height = if (pluginWindowHeight > 0f) pluginWindowHeight else 160f * density
        val maxX = (parentW - width).coerceAtLeast(0f)
        val maxY = (parentH - height).coerceAtLeast(0f)
        val nextX = pluginWindowX.coerceIn(0f, maxX)
        val nextY = pluginWindowY.coerceIn(0f, maxY)
        if (nextX != pluginWindowX || nextY != pluginWindowY) {
            pluginWindowX = nextX
            pluginWindowY = nextY
            if (persist) persistPluginWindowState()
        }
    }
}

internal fun PaintViewModel.getOrderedFavoriteBrushes(): List<BrushPresetInfo> {
    val favs = brushPresets.filter { isFavoriteBrush(it.id) }
    if (quickBrushOrder.isEmpty()) return favs
    val orderMap = quickBrushOrder.withIndex().associate { it.value to it.index }
    return favs.sortedWith(compareBy({ orderMap[it.id] ?: Int.MAX_VALUE }, { it.name }))
}

internal fun PaintViewModel.executeQuickActionById(actionId: String) {
    if (actionId.startsWith(PLUGIN_SHORTCUT_ID_PREFIX)) {
        executePluginShortcutAction(actionId)
        return
    }
    if (actionId.startsWith(com.reverie.paint.model.QuickActionCatalog.PLUGIN_ID_PREFIX)) {
        executePluginQuickAction(actionId)
        return
    }
    val builtIn = com.reverie.paint.model.QuickAction.fromId(actionId)
    if (builtIn != null) {
        executeQuickAction(builtIn)
        return
    }
    if (com.reverie.paint.model.QuickActionCatalog.resolveShortcut(actionId) != null) {
        executeShortcutAction(actionId)
    }
}

/**
 * 插件动态快捷动作分派 (≈Krita Extension.createAction 的动作集合)
 *
 * - `plugin:<id>` → 脚本插件走主入口 (main), 滤镜插件打开当前层滤镜会话
 * - `plugin:<id>:<actionId>` → 按 manifest.actions 执行指定入口
 * - `plugin:<id>:tool:<toolId>` / `plugin:<id>:panel:<panelId>` / `plugin:<id>:dialog:<dialogId>` → 工具/面板/对话框分派
 *   (必须带 `plugin:` 前缀; `panel:<pluginId>:<panelId>` 是面板 key/prefs 命名空间, 不是快捷动作 id)
 * 动作 id 已失效 (插件升级/声明删除) 时不执行, 避免误跑成另一个动作
 */
private fun PaintViewModel.executePluginQuickAction(actionId: String) {
    val ref = com.reverie.paint.model.QuickActionCatalog.parsePluginQuickActionId(actionId) ?: return
    val plugin = installedPlugins.find { it.id == ref.pluginId } ?: return
    if (plugin.isBroken || !plugin.enabled) return
    val manifest = plugin.manifest ?: return
    val subId = ref.actionId
    if (subId == null) {
        when (manifest.type) {
            com.reverie.paint.model.plugin.PluginType.SCRIPT_JS -> {
                pluginScriptEntry = null
                executePluginScript(ref.pluginId)
            }
            com.reverie.paint.model.plugin.PluginType.FILTER_SHADER,
            com.reverie.paint.model.plugin.PluginType.PIXEL_WASM,
            -> {
                if (currentLayerIndex >= 0) {
                    beginPluginFilter(ref.pluginId, intArrayOf(currentLayerIndex))
                }
            }
            else -> Unit
        }
        return
    }
    val actionEntry = manifest.actions.firstOrNull { it.id == subId }?.entry
    if (actionEntry != null) {
        pluginScriptEntry = actionEntry
        executePluginScript(ref.pluginId)
        return
    }
    val sep = subId.indexOf(':')
    if (sep > 0 && sep < subId.lastIndex) {
        val kind = subId.substring(0, sep)
        val itemId = subId.substring(sep + 1)
        when (kind) {
            PLUGIN_SHORTCUT_KIND_TOOL -> {
                if (manifest.tools.any { it.id == itemId }) {
                    selectPluginToolKey(pluginToolKey(ref.pluginId, itemId))
                }
            }
            PLUGIN_SHORTCUT_KIND_PANEL -> {
                if (manifest.panels.any { it.id == itemId }) {
                    togglePluginPanel(pluginPanelKey(ref.pluginId, itemId))
                }
            }
            PLUGIN_SHORTCUT_KIND_DIALOG -> {
                if (manifest.dialogs.any { it.id == itemId }) {
                    openPluginDialog(pluginDialogKey(ref.pluginId, itemId))
                }
            }
        }
    }
}

internal fun PaintViewModel.executeQuickAction(action: com.reverie.paint.model.QuickAction) {
    when (action) {
        com.reverie.paint.model.QuickAction.LOCK_VIEW -> {
            isViewTransformLocked = !isViewTransformLocked
        }
        com.reverie.paint.model.QuickAction.FLIP_H -> {
            // 快捷面板固定为"视图翻转": 这里要的是随时可切回的临时镜像,
            // 完全翻转要逐层改像素且进撤销栈, 放快捷面板上容易误触。
            toggleViewFlipHorizontal()
        }
        com.reverie.paint.model.QuickAction.FLIP_V -> {
            toggleViewFlipVertical()
        }
        com.reverie.paint.model.QuickAction.RESET_VIEW -> {
            requestUiCommand("reset_view")
        }
        com.reverie.paint.model.QuickAction.ZOOM_IN -> requestUiCommand(CanvasViewportStep.ZOOM_IN.command)
        com.reverie.paint.model.QuickAction.ZOOM_OUT -> requestUiCommand(CanvasViewportStep.ZOOM_OUT.command)
        com.reverie.paint.model.QuickAction.ROTATE_CCW -> requestUiCommand(CanvasViewportStep.ROTATE_CCW.command)
        com.reverie.paint.model.QuickAction.ROTATE_CW -> requestUiCommand(CanvasViewportStep.ROTATE_CW.command)
        com.reverie.paint.model.QuickAction.UNDO -> {
            undoFromPanel()
        }
        com.reverie.paint.model.QuickAction.REDO -> {
            redoFromPanel()
        }
        com.reverie.paint.model.QuickAction.TOGGLE_ERASER -> {
            if (currentToolId == "eraser") {
                applyTool("brush")
            } else {
                applyTool("eraser")
            }
        }
        com.reverie.paint.model.QuickAction.ERASER_MODE -> {
            toggleEraserMode()
        }
        com.reverie.paint.model.QuickAction.LAST_TOOL -> {
            val t = lastToolId
            if (t.isNotEmpty() && t != currentToolId) {
                applyTool(t)
            }
        }
        com.reverie.paint.model.QuickAction.PICK_COLOR -> {
            applyTool("picker")
        }
        com.reverie.paint.model.QuickAction.SWAP_COLOR -> {
            swapColors()
        }
        com.reverie.paint.model.QuickAction.BRUSH_SIZE_INC -> {
            val newSize = (brushSize * 1.25).coerceAtMost(effectiveBrushMaxSize)
            updateBrushSize(newSize)
        }
        com.reverie.paint.model.QuickAction.BRUSH_SIZE_DEC -> {
            val minL = brushMinSizeLimit.coerceAtLeast(0.5)
            val newSize = (brushSize / 1.25).coerceAtLeast(minL)
            updateBrushSize(newSize)
        }
        com.reverie.paint.model.QuickAction.ALPHA_LOCK -> {
            val idx = currentLayerIndex
            val layer = layers.firstOrNull { it.index == idx }
            if (layer != null && !layer.isBackground && layer.nodeType != 3) {
                val curr = layer.alphaLocked
                setLayerAlphaLocked(idx, !curr)
            }
        }
        com.reverie.paint.model.QuickAction.NEW_LAYER -> {
            addLayer()
        }
        com.reverie.paint.model.QuickAction.DUPLICATE_LAYER -> {
            copyLayer(currentLayerIndex)
        }
        com.reverie.paint.model.QuickAction.MERGE_DOWN -> {
            mergeDown(currentLayerIndex)
        }
        com.reverie.paint.model.QuickAction.CLEAR_LAYER -> {
            clearLayer(currentLayerIndex)
        }
        com.reverie.paint.model.QuickAction.DISABLE_TOUCH -> {
            isCanvasTouchDisabled = !isCanvasTouchDisabled
        }
        com.reverie.paint.model.QuickAction.TOGGLE_QUICK_COLOR -> {
            toggleQuickColor(atPointer = true)
        }
        com.reverie.paint.model.QuickAction.TOGGLE_QUICK_OKLCH -> {
            toggleQuickOklch(atPointer = true)
        }
        com.reverie.paint.model.QuickAction.TOGGLE_QUICK_LAYER -> {
            toggleQuickLayer()
        }
        com.reverie.paint.model.QuickAction.SHADING_ASSIST -> {
            openShadingAssist()
        }
        com.reverie.paint.model.QuickAction.PAN -> {
            if (currentToolId == "pan") {
                applyTool(if (lastToolId.isNotEmpty() && lastToolId != "pan") lastToolId else "brush")
            } else {
                applyTool("pan")
            }
        }
        com.reverie.paint.model.QuickAction.PLUGIN_WINDOW -> {
            togglePluginWindow()
        }
    }
}
