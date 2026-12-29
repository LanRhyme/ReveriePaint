/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.canvas

import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import com.reverie.paint.core.*
import com.reverie.paint.model.*
import com.reverie.paint.studio.GradientHandleGeometry
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

// 拆分自 CanvasTouchView.kt: 同域实现集中于此 (AGENTS.md §6 单文件行数上限)

/** 文档坐标到屏幕像素的等效缩放倍率 (兼容大画布渲染降采样时的 scX != 1) */
private fun CanvasTouchView.shapeDocScale(): Float {
    val v = vm
    val grid = v?.displayTiles?.drawable()?.grid
    val bmp = if (grid != null) null else (v?.displayBitmap ?: docBitmap)
    val bmpW = grid?.width ?: bmp?.width ?: v?.docWidth ?: 1
    val dw = v?.docWidth?.takeIf { it > 0 } ?: bmpW
    val scX = (bmpW.toFloat() / dw.toFloat()).coerceAtLeast(0.01f)
    return maxOf(0.01f, canvasZoom * canvasFitScale * scX)
}

internal fun CanvasTouchView.handleShapeDown(docPos: Offset) {
    val v = vm ?: return
    v.shapeState.down(docPos, shapeDocScale(), density, v.brushSize.toFloat(), this::snapPointToPanelBorders) {
        v.commitActiveShape()
    }
}

internal fun CanvasTouchView.handleShapeMove(docPos: Offset) {
    vm?.shapeState?.move(docPos)
}

internal fun CanvasTouchView.handleShapeUp(docPos: Offset) {
    vm?.shapeState?.up(this::snapPointToPanelBorders)
}

internal fun CanvasTouchView.cancelPendingShapeGesture() {
    val v = vm ?: return
    v.shapeState.cancelGesture()
    cancelPendingGradientGesture()

    if (isPolyPointPendingOnTouch) {
        onPolyPopPoint?.invoke()
        isPolyPointPendingOnTouch = false
    }

    liveShapeStart?.value = null
    liveShapeEnd?.value = null
    textPendingNewOnTap = false
    textDraggedDuringGesture = false
    if (lassoPoints.isNotEmpty()) {
        lassoPoints.clear()
        liveSelectionPath?.value = null
    }

    invalidate()
}

internal fun CanvasTouchView.hitTestTextHandle(
    cfg: TypographyConfig,
    docPos: Offset,
    density: Float,
    currentScale: Float,
): Int {
    val hitDist = (28f * density) / maxOf(0.01f, currentScale)
    val v = vm ?: return -1
    val paint = TypographyEngine.createTextPaint(cfg, v.brushOpacity)
    val targetW = TypographyEngine.resolveTargetWidth(cfg)
    val layout = TypographyEngine.createLayout(cfg, paint, targetW)
    val w = layout.width.toFloat()
    val h = layout.height.toFloat()

    val left = cfg.posX
    val top = cfg.posY
    val right = left + w
    val bottom = top + h
    val cx = left + w / 2f
    val cy = top + h / 2f

    val localPt = if (abs(cfg.rotationDeg) > 0.01f) {
        ShapeGeometry.rotatePoint(Point2D(docPos.x, docPos.y), Point2D(cx, cy), -cfg.rotationDeg)
    } else Point2D(docPos.x, docPos.y)
    val localPos = Offset(localPt.x, localPt.y)

    // 1. 顶部旋转手柄
    val rotPos = Offset(cx, top - (24f * density) / maxOf(0.01f, currentScale))
    if (hypot(localPos.x - rotPos.x, localPos.y - rotPos.y) < hitDist) {
        return -20
    }

    // 2. 右下角尺寸缩放手柄
    if (hypot(localPos.x - right, localPos.y - bottom) < hitDist) {
        return -30
    }

    // 3. 文本框内部拖拽平移
    val moveMargin = TextLayerHitPolicy.activeTextBoxMoveMarginDocPx(density, currentScale)
    if (localPos.x in (left - moveMargin)..(right + moveMargin) && localPos.y in (top - moveMargin)..(bottom + moveMargin)) {
        return -10
    }

    return -1
}

internal fun CanvasTouchView.hitTestText(
    cfg: TypographyConfig,
    docPos: Offset,
    density: Float,
    currentScale: Float,
    brushOpacity: Double = 1.0,
): Boolean {
    if (cfg.text.isBlank()) return false
    val hitDist = TextLayerHitPolicy.textHitMarginDocPx(density, currentScale)
    val paint = TypographyEngine.createTextPaint(cfg, brushOpacity)
    val targetW = TypographyEngine.resolveTargetWidth(cfg)
    val layout = TypographyEngine.createLayout(cfg, paint, targetW)
    val w = layout.width.toFloat()
    val h = layout.height.toFloat()

    val left = cfg.posX
    val top = cfg.posY
    val right = left + w
    val bottom = top + h
    val cx = left + w / 2f
    val cy = top + h / 2f

    val localPt = if (abs(cfg.rotationDeg) > 0.01f) {
        ShapeGeometry.rotatePoint(Point2D(docPos.x, docPos.y), Point2D(cx, cy), -cfg.rotationDeg)
    } else Point2D(docPos.x, docPos.y)
    val localPos = Offset(localPt.x, localPt.y)

    return localPos.x in (left - hitDist)..(right + hitDist) && localPos.y in (top - hitDist)..(bottom + hitDist)
}

internal fun CanvasTouchView.findHitText(
    docPos: Offset,
    density: Float,
    currentScale: Float,
): Pair<PaintViewModel.LayerUiState, TypographyConfig>? {
    val v = vm ?: return null
    val candidateIndices = TextLayerHitPolicy.candidateLayerIndicesForHitTest(
        layerCount = v.layers.size,
        currentLayerIndex = v.currentLayerIndex,
        isCurrentLayerText = v.isCurrentLayerText,
        isTextLayerAt = { idx -> v.activeTextLayers.containsKey(v.layers[idx].id) },
        isLockedAt = { idx -> v.layers[idx].locked },
        isEffectivelyHiddenAt = { idx -> v.isLayerEffectivelyHidden(idx) },
    )
    for (idx in candidateIndices) {
        val layer = v.layers[idx]
        val items = v.activeTextLayers[layer.id] ?: continue
        for (cfg in items.asReversed()) {
            if (hitTestText(cfg, docPos, density, currentScale, v.brushOpacity)) {
                return layer to cfg
            }
        }
    }
    return null
}

internal fun CanvasTouchView.handleTextDown(docPos: Offset) {
    val v = vm ?: return
    val currentScale = maxOf(0.01f, canvasZoom * canvasFitScale)

    textTouchDownDocPos = docPos
    textSelectedBeforeDown = v.isTypographyEditing
    textDraggedDuringGesture = false
    textPendingNewOnTap = false

    if (v.isTypographyEditing) {
        val hit = hitTestTextHandle(v.typographyConfig, docPos, density, currentScale)
        if (hit != -1) {
            activeTextHandle = hit
            textDragStartDocPos = docPos
            textDragStartCfg = v.typographyConfig
            v.typographySnapGuides = emptyList()
            return
        }

        // 点击外部：若当前文本有内容，自动提交；若为空文本则取消编辑
        if (v.typographyConfig.text.isNotBlank()) {
            v.commitTypographyToCanvas()
        } else {
            v.cancelTypographyEditing()
        }
    }

    // 检查是否点中了画布上现存的某个文字块
    val hitEntry = findHitText(docPos, density, currentScale)
    if (hitEntry != null) {
        val (hitLayer, hitCfg) = hitEntry
        v.startEditingTextLayer(hitLayer.id, hitCfg.id)
        activeTextHandle = -10
        textDragStartDocPos = docPos
        textDragStartCfg = v.typographyConfig
        v.typographySnapGuides = emptyList()
        lastTextTapTimeMs = 0L
        return
    }

    // 若之前正在编辑文字，点击画布空白处已在上面提交，此时仅取消选中，不新建文字
    if (textSelectedBeforeDown) {
        activeTextHandle = -1
        lastTextTapTimeMs = 0L
        return
    }

    // 之前未选中任何文字且点击空白处：
    // 延迟到抬起时确认是干净单击再新建文字图层，避免双指缩放或系统导航手势误触。
    textPendingNewOnTap = true
    activeTextHandle = -1
    lastTextTapTimeMs = 0L
}

internal fun CanvasTouchView.handleTextMove(docPos: Offset) {
    val v = vm ?: return
    val currentScale = maxOf(0.01f, canvasZoom * canvasFitScale)
    val tapSlop = (8f * density) / currentScale
    if (textPendingNewOnTap) {
        if (!textDraggedDuringGesture) {
            val moveDist = hypot(docPos.x - textTouchDownDocPos.x, docPos.y - textTouchDownDocPos.y)
            if (moveDist > tapSlop) {
                textDraggedDuringGesture = true
            }
        }
        return
    }
    if (!v.isTypographyEditing || activeTextHandle == -1) return

    if (!textDraggedDuringGesture) {
        val moveDist = hypot(docPos.x - textTouchDownDocPos.x, docPos.y - textTouchDownDocPos.y)
        if (moveDist <= tapSlop) return
        textDraggedDuringGesture = true
    }

    when (activeTextHandle) {
        -10 -> {
            val delta = docPos - textDragStartDocPos
            val rawLeft = textDragStartCfg.posX + delta.x
            val rawTop = textDragStartCfg.posY + delta.y

            if (textDragStartCfg.snapEnabled) {
                val paint = TypographyEngine.createTextPaint(textDragStartCfg, v.brushOpacity)
                val targetW = TypographyEngine.resolveTargetWidth(textDragStartCfg)
                val layout = TypographyEngine.createLayout(textDragStartCfg, paint, targetW)
                val textW = layout.width.toFloat()
                val textH = layout.height.toFloat()

                val snapThreshold = (16f * density) / currentScale
                val margin = minOf(v.docWidth, v.docHeight) * 0.05f
                val snapResult = com.reverie.paint.model.TypographySnapHelper.calculateSnap(
                    boxLeft = rawLeft,
                    boxTop = rawTop,
                    boxWidth = textW,
                    boxHeight = textH,
                    canvasWidth = v.docWidth,
                    canvasHeight = v.docHeight,
                    threshold = snapThreshold,
                    safeMargin = margin,
                )
                v.typographyConfig = textDragStartCfg.copy(
                    posX = snapResult.snappedLeft,
                    posY = snapResult.snappedTop,
                )
                v.typographySnapGuides = snapResult.guides
            } else {
                v.typographyConfig = textDragStartCfg.copy(
                    posX = rawLeft,
                    posY = rawTop,
                )
                v.typographySnapGuides = emptyList()
            }
        }
        -20 -> {
            val paint = TypographyEngine.createTextPaint(textDragStartCfg, v.brushOpacity)
            val targetW = TypographyEngine.resolveTargetWidth(textDragStartCfg)
            val layout = TypographyEngine.createLayout(textDragStartCfg, paint, targetW)
            val cx = textDragStartCfg.posX + layout.width / 2f
            val cy = textDragStartCfg.posY + layout.height / 2f
            val angleRad = atan2(docPos.y - cy, docPos.x - cx)
            val deg = Math.toDegrees(angleRad.toDouble()).toFloat() + 90f
            v.typographyConfig = textDragStartCfg.copy(rotationDeg = deg)
        }
        -30 -> {
            val deltaX = docPos.x - textDragStartDocPos.x
            val deltaY = docPos.y - textDragStartDocPos.y
            val localDelta = if (abs(textDragStartCfg.rotationDeg) > 0.01f) {
                ShapeGeometry.rotatePoint(Point2D(deltaX, deltaY), Point2D(0f, 0f), -textDragStartCfg.rotationDeg)
            } else Point2D(deltaX, deltaY)

            if (textDragStartCfg.isVertical) {
                val baseH = if (textDragStartCfg.boxHeight > 0f) {
                    textDragStartCfg.boxHeight
                } else {
                    val paint = TypographyEngine.createTextPaint(textDragStartCfg, v.brushOpacity)
                    val targetW = TypographyEngine.resolveTargetWidth(textDragStartCfg)
                    TypographyEngine.createLayout(textDragStartCfg, paint, targetW).height.toFloat()
                }
                val minH = maxOf(24f, textDragStartCfg.fontSize * 1.2f)
                val newH = maxOf(minH, baseH + localDelta.y)
                v.typographyConfig = textDragStartCfg.copy(boxHeight = newH)
            } else {
                val minW = maxOf(24f, textDragStartCfg.fontSize * 1.1f)
                val newW = maxOf(minW, textDragStartCfg.boxWidth + localDelta.x)
                v.typographyConfig = textDragStartCfg.copy(boxWidth = newW)
            }
        }
    }
}

internal fun CanvasTouchView.handleTextUp(
    docPos: Offset,
    isCancel: Boolean = false,
    isMultiTouch: Boolean = false,
) {
    val v = vm ?: return
    val now = SystemClock.uptimeMillis()
    val currentScale = maxOf(0.01f, canvasZoom * canvasFitScale)
    val tapDist = (24f * density) / currentScale

    if (textPendingNewOnTap) {
        val shouldCreate = !isCancel && !isMultiTouch && !textDraggedDuringGesture
        textPendingNewOnTap = false
        if (shouldCreate) {
            val curLayer = v.layers.getOrNull(v.currentLayerIndex)
            val canAppendToCurrentTextLayer = curLayer != null &&
                v.activeTextLayers.containsKey(curLayer.id) &&
                !curLayer.locked &&
                !v.isLayerEffectivelyHidden(curLayer.index)
            if (curLayer != null && v.activeTextLayers.containsKey(curLayer.id) && !canAppendToCurrentTextLayer) {
                activeTextHandle = -1
                textDraggedDuringGesture = false
                textDragStartDocPos = Offset.Zero
                return
            }
            val targetLayerId = if (canAppendToCurrentTextLayer) curLayer!!.id else null

            v.startNewTextItem(targetLayerId, textTouchDownDocPos)
            textDragStartDocPos = textTouchDownDocPos
            textDragStartCfg = v.typographyConfig
            v.typographySnapGuides = emptyList()
            activeTextHandle = -1
            lastTextTapTimeMs = 0L
            onTextRequested?.invoke(textTouchDownDocPos.x, textTouchDownDocPos.y)
        }
        activeTextHandle = -1
        textDraggedDuringGesture = false
        textDragStartDocPos = Offset.Zero
        return
    }

    if (textDraggedDuringGesture) {
        lastTextTapTimeMs = 0L
    } else if (activeTextHandle == -10 && v.isTypographyEditing) {
        // 仅在选中状态下发生干净双击时才弹出输入法
        if (textSelectedBeforeDown &&
            now - lastTextTapTimeMs < 350L &&
            hypot(docPos.x - lastTextTapDocPos.x, docPos.y - lastTextTapDocPos.y) < tapDist
        ) {
            onTextRequested?.invoke(v.typographyConfig.posX, v.typographyConfig.posY)
            lastTextTapTimeMs = 0L
        } else {
            lastTextTapTimeMs = now
            lastTextTapDocPos = docPos
        }
    }

    activeTextHandle = -1
    textDraggedDuringGesture = false
    textDragStartDocPos = Offset.Zero
    v.typographySnapGuides = emptyList()
}

internal fun CanvasTouchView.cancelPendingGradientGesture() {
    val v = vm ?: return
    val state = v.gradientState
    if (state.active) {
        if (gradientCreatedOnCurrentTouch) {
            state.clear()
        } else if (state.activeHandle != GradientHandleId.NONE) {
            state.finishHandleDrag(cancel = true)
        }
    }
    gradientCreatedOnCurrentTouch = false
}

internal fun CanvasTouchView.handleGradientDown(docPos: Offset) {
    val v = vm ?: return
    val state = v.gradientState
    val currentScale = maxOf(0.01f, canvasZoom * canvasFitScale)

    if (state.active) {
        val custom = !state.isDynamicFgBg && !state.isDynamicFgTrans
        val hit = GradientHandleGeometry.hit(
            state.p1, state.p2, docPos, density, currentScale, if (custom) state.stops else emptyList(), state.reverse,
        )
        if (hit != GradientHandleId.NONE) {
            state.beginHandleDrag(docPos, hit)
            gradientCreatedOnCurrentTouch = false
            return
        }
        // 未命中现有手柄：先自动提交前序渐变
        val len = hypot(state.p2.x - state.p1.x, state.p2.y - state.p1.y)
        if (len > 4f) {
            v.commitActiveGradient()
        }
    }

    // 新建渐变
    state.reset(docPos, docPos)
    state.beginHandleDrag(docPos, GradientHandleId.END)
    gradientCreatedOnCurrentTouch = true
}

internal fun CanvasTouchView.handleGradientMove(docPos: Offset) {
    val v = vm ?: return
    val state = v.gradientState
    if (!state.active) return

    when (state.activeHandle) {
        GradientHandleId.START -> state.p1 = docPos
        GradientHandleId.END -> state.p2 = docPos
        GradientHandleId.MID_BODY -> {
            val delta = docPos - state.dragStartDocPos
            state.p1 = state.dragOriginalP1 + delta
            state.p2 = state.dragOriginalP2 + delta
        }
        else -> if (state.activeHandle >= GradientHandleId.STOP_BASE) {
            val position = GradientHandleGeometry.stopPosition(state.p1, state.p2, docPos, state.reverse) ?: return
            state.moveStop(position)
        }
    }
}

internal fun CanvasTouchView.handleGradientUp(docPos: Offset) {
    val v = vm ?: return
    val state = v.gradientState
    if (!state.active) return

    state.finishHandleDrag(cancel = false)
    if (gradientCreatedOnCurrentTouch) {
        gradientCreatedOnCurrentTouch = false
        state.p2 = GradientHandleGeometry.endAfterCreation(state.p1, state.p2, canvasZoom * canvasFitScale)
    }
}
