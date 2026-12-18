/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.canvas

import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import com.reverie.paint.core.*
import com.reverie.paint.model.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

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

internal fun CanvasTouchView.hitTestShapeHandle(
    state: ShapeState,
    docPos: Offset,
    density: Float,
    docScale: Float,
): Int {
    val safeScale = maxOf(0.01f, docScale)
    val hitDist = (28f * density) / safeScale
    when (state.type) {
        ShapeType.LINE -> {
            val mid = (state.p1 + state.p2) / 2f
            val candidates = listOf(
                ShapeHandleId.LINE_P1 to hypot(docPos.x - state.p1.x, docPos.y - state.p1.y),
                ShapeHandleId.LINE_P2 to hypot(docPos.x - state.p2.x, docPos.y - state.p2.y),
                ShapeHandleId.TRANSLATE_BODY to hypot(docPos.x - mid.x, docPos.y - mid.y),
            )
            val best = candidates.filter { it.second < hitDist }.minByOrNull { it.second }
            if (best != null) return best.first
            val d = ShapeGeometry.distanceToSegment(Point2D(docPos.x, docPos.y), Point2D(state.p1.x, state.p1.y), Point2D(state.p2.x, state.p2.y))
            if (d < hitDist) return ShapeHandleId.TRANSLATE_BODY
        }
        ShapeType.RECT, ShapeType.ROUNDED_RECT, ShapeType.ELLIPSE -> {
            val p2 = ShapeGeometry.effectiveBoxEnd(Point2D(state.p1.x, state.p1.y), Point2D(state.p2.x, state.p2.y), state.keepAspect)
            val (tl, br) = ShapeGeometry.normalizeRect(Point2D(state.p1.x, state.p1.y), p2)
            val tr = Point2D(br.x, tl.y)
            val bl = Point2D(tl.x, br.y)
            val center = Point2D((tl.x + br.x) / 2f, (tl.y + br.y) / 2f)

            val localPos = if (abs(state.rotationDegrees) > 0.01f) {
                val rotated = ShapeGeometry.rotatePoint(Point2D(docPos.x, docPos.y), center, -state.rotationDegrees)
                Offset(rotated.x, rotated.y)
            } else docPos

            val rotPos = Offset(center.x, tl.y - (28f * density) / safeScale)
            val candidates = mutableListOf(
                ShapeHandleId.ROTATE to hypot(localPos.x - rotPos.x, localPos.y - rotPos.y),
                ShapeHandleId.CORNER_TL to hypot(localPos.x - tl.x, localPos.y - tl.y),
                ShapeHandleId.CORNER_TR to hypot(localPos.x - tr.x, localPos.y - tr.y),
                ShapeHandleId.CORNER_BR to hypot(localPos.x - br.x, localPos.y - br.y),
                ShapeHandleId.CORNER_BL to hypot(localPos.x - bl.x, localPos.y - bl.y),
            )

            if (state.type == ShapeType.ROUNDED_RECT) {
                val cr = state.cornerRadius.coerceIn(0f, minOf(br.x - tl.x, br.y - tl.y) / 2f)
                val minSep = (4f * density) / safeScale
                if (cr > minSep) {
                    val crPos = Offset(tl.x + cr, tl.y + cr)
                    candidates.add(ShapeHandleId.CORNER_RADIUS to hypot(localPos.x - crPos.x, localPos.y - crPos.y))
                }
            }

            val best = candidates.filter { it.second < hitDist }.minByOrNull { it.second }
            if (best != null) return best.first

            if (localPos.x in tl.x..br.x && localPos.y in tl.y..br.y) return ShapeHandleId.TRANSLATE_BODY
        }
        ShapeType.REGULAR_POLYGON -> {
            val center = (state.p1 + state.p2) / 2f
            val radius = hypot(state.p2.x - state.p1.x, state.p2.y - state.p1.y) / 2f
            val baseAngle = (-PI / 2.0).toFloat() + Math.toRadians(state.rotationDegrees.toDouble()).toFloat()
            val topH = Offset(center.x + radius * cos(baseAngle), center.y + radius * sin(baseAngle))
            val dTop = hypot(docPos.x - topH.x, docPos.y - topH.y)
            val dCenter = hypot(docPos.x - center.x, docPos.y - center.y)
            val best = listOf(ShapeHandleId.STAR_OUTER to dTop, ShapeHandleId.TRANSLATE_BODY to dCenter)
                .filter { it.second < hitDist }
                .minByOrNull { it.second }
            if (best != null) return best.first
            if (dCenter < radius) return ShapeHandleId.TRANSLATE_BODY
        }
        ShapeType.STAR -> {
            val center = (state.p1 + state.p2) / 2f
            val outerR = hypot(state.p2.x - state.p1.x, state.p2.y - state.p1.y) / 2f
            val innerR = outerR * state.starInnerRatio
            val baseAngle = (-PI / 2.0).toFloat() + Math.toRadians(state.rotationDegrees.toDouble()).toFloat()
            val outerH = Offset(center.x + outerR * cos(baseAngle), center.y + outerR * sin(baseAngle))
            val angleStep = (PI / state.starPoints).toFloat()
            val innerAngle = baseAngle + angleStep
            val innerH = Offset(
                center.x + innerR * cos(innerAngle),
                center.y + innerR * sin(innerAngle),
            )
            val dOuter = hypot(docPos.x - outerH.x, docPos.y - outerH.y)
            val dInner = hypot(docPos.x - innerH.x, docPos.y - innerH.y)
            val dCenter = hypot(docPos.x - center.x, docPos.y - center.y)
            val best = listOf(
                ShapeHandleId.STAR_OUTER to dOuter,
                ShapeHandleId.STAR_INNER to dInner,
                ShapeHandleId.TRANSLATE_BODY to dCenter,
            ).filter { it.second < hitDist }.minByOrNull { it.second }
            if (best != null) return best.first
            if (dCenter < outerR) return ShapeHandleId.TRANSLATE_BODY
        }
        ShapeType.POLYLINE, ShapeType.POLYGON -> {
            var bestIdx = -1
            var bestDist = hitDist
            for (i in state.nodes.indices) {
                val n = state.nodes[i]
                val d = hypot(docPos.x - n.pos.x, docPos.y - n.pos.y)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            if (bestIdx >= 0) {
                state.selectedNodeIndex = bestIdx
                return ShapeHandleId.NODE_ANCHOR_BASE + bestIdx
            }
        }
        ShapeType.BEZIER -> {
            // 仅当贝塞尔控制柄确实脱离锚点足够距离时才参与命中, 防止收起的 cpIn 抢占锚点拖拽
            val minHandleSep = (2f * density) / safeScale
            var bestHandle = ShapeHandleId.NONE
            var bestNodeIdx = -1
            var bestDist = hitDist

            for (i in state.nodes.indices) {
                val n = state.nodes[i]
                val dAnchor = hypot(docPos.x - n.pos.x, docPos.y - n.pos.y)
                if (dAnchor < bestDist) {
                    bestDist = dAnchor
                    bestHandle = ShapeHandleId.NODE_ANCHOR_BASE + i
                    bestNodeIdx = i
                }
                val cpInSep = hypot(n.cpIn.x - n.pos.x, n.cpIn.y - n.pos.y)
                if (cpInSep > minHandleSep) {
                    val dIn = hypot(docPos.x - n.cpIn.x, docPos.y - n.cpIn.y)
                    if (dIn < bestDist) {
                        bestDist = dIn
                        bestHandle = ShapeHandleId.NODE_CP_IN_BASE + i
                        bestNodeIdx = i
                    }
                }
                val cpOutSep = hypot(n.cpOut.x - n.pos.x, n.cpOut.y - n.pos.y)
                if (cpOutSep > minHandleSep) {
                    val dOut = hypot(docPos.x - n.cpOut.x, docPos.y - n.cpOut.y)
                    if (dOut < bestDist) {
                        bestDist = dOut
                        bestHandle = ShapeHandleId.NODE_CP_OUT_BASE + i
                        bestNodeIdx = i
                    }
                }
            }
            if (bestHandle != ShapeHandleId.NONE) {
                state.selectedNodeIndex = bestNodeIdx
                return bestHandle
            }
        }
    }
    return ShapeHandleId.NONE
}

internal fun CanvasTouchView.handleShapeDown(docPos: Offset) {
    val v = vm ?: return
    val state = v.shapeState
    val docScale = shapeDocScale()
    val hitDist = (28f * density) / docScale
    val now = SystemClock.uptimeMillis()

    if (state.active) {
        val hit = hitTestShapeHandle(state, docPos, density, docScale)
        if (hit != ShapeHandleId.NONE) {
            state.activeHandle = hit
            state.dragStartDocPos = docPos
            state.dragP1 = state.p1
            state.dragP2 = state.p2
            state.dragRotation = state.rotationDegrees
            state.dragCornerRadius = state.cornerRadius
            state.dragStarInnerRatio = state.starInnerRatio
            state.dragNodes = state.nodes.toList()
            state.isCreatingNewNode = false
            shapeCreatedOnCurrentTouch = false

            val isBoxShape = state.type == ShapeType.RECT ||
                state.type == ShapeType.ROUNDED_RECT ||
                state.type == ShapeType.ELLIPSE
            if (isBoxShape) {
                val p2Init = if (state.keepAspect) {
                    val pt = ShapeGeometry.constrainAspect(Point2D(state.p1.x, state.p1.y), Point2D(state.p2.x, state.p2.y))
                    Point2D(pt.x, pt.y)
                } else Point2D(state.p2.x, state.p2.y)
                val corners = ShapeGeometry.getBoxCornersDoc(Point2D(state.p1.x, state.p1.y), p2Init, state.rotationDegrees)
                state.dragAnchorDoc = when (hit) {
                    ShapeHandleId.CORNER_TL -> Offset(corners[2].x, corners[2].y)
                    ShapeHandleId.CORNER_TR -> Offset(corners[3].x, corners[3].y)
                    ShapeHandleId.CORNER_BR -> Offset(corners[0].x, corners[0].y)
                    ShapeHandleId.CORNER_BL -> Offset(corners[1].x, corners[1].y)
                    else -> Offset.Zero
                }
            }
        } else {
            if (state.type == ShapeType.POLYLINE || state.type == ShapeType.POLYGON || state.type == ShapeType.BEZIER) {
                if (state.nodes.size >= 3) {
                    val firstPos = state.nodes.first().pos
                    val isNearFirst = hypot(docPos.x - firstPos.x, docPos.y - firstPos.y) < hitDist
                    val isDoubleTap = now - lastShapeTapTimeMs < 350L &&
                        hypot(docPos.x - lastShapeTapDocPos.x, docPos.y - lastShapeTapDocPos.y) < hitDist
                    if (isNearFirst || isDoubleTap) {
                        lastShapeTapTimeMs = 0L
                        state.closed = true
                        v.commitActiveShape()
                        return
                    }
                }
                lastShapeTapTimeMs = now
                lastShapeTapDocPos = docPos

                state.nodes.add(ShapeNode(Point2D(docPos.x, docPos.y)))
                val newIdx = state.nodes.size - 1
                state.selectedNodeIndex = newIdx
                state.activeHandle = ShapeHandleId.NODE_ANCHOR_BASE + newIdx
                state.dragStartDocPos = docPos
                state.dragNodes = state.nodes.toList()
                state.isCreatingNewNode = true
                shapeCreatedOnCurrentTouch = false
            } else {
                // 连续绘制保障：若当前有尺寸有效的前序形状，自动提交上屏
                val shapeDist = hypot(state.p2.x - state.p1.x, state.p2.y - state.p1.y)
                if (shapeDist > 4f) {
                    v.commitActiveShape()
                }

                val targetType = state.type
                val targetDoc = if (targetType == ShapeType.LINE) {
                    val sp = snapPointToPanelBorders(Point2D(docPos.x, docPos.y))
                    Offset(sp.x, sp.y)
                } else docPos
                state.reset(targetType, targetDoc)
                if (state.strokeWidth <= 0f) {
                    state.strokeWidth = v.brushSize.toFloat().coerceIn(1f, 100f)
                }
                state.activeHandle = if (targetType == ShapeType.LINE) ShapeHandleId.LINE_P2 else ShapeHandleId.CORNER_BR
                state.dragStartDocPos = targetDoc
                state.dragAnchorDoc = targetDoc
                state.dragP1 = targetDoc
                state.dragP2 = targetDoc
                state.isCreatingNewNode = false
                shapeCreatedOnCurrentTouch = true
            }
        }
    } else {
        val targetType = state.type
        val targetDoc = if (targetType == ShapeType.LINE) {
            val sp = snapPointToPanelBorders(Point2D(docPos.x, docPos.y))
            Offset(sp.x, sp.y)
        } else docPos
        state.reset(targetType, targetDoc)
        if (state.strokeWidth <= 0f) {
            state.strokeWidth = v.brushSize.toFloat().coerceIn(1f, 100f)
        }
        if (targetType == ShapeType.POLYLINE || targetType == ShapeType.POLYGON || targetType == ShapeType.BEZIER) {
            state.activeHandle = ShapeHandleId.NODE_ANCHOR_BASE + 0
            state.selectedNodeIndex = 0
            state.dragStartDocPos = targetDoc
            state.dragNodes = state.nodes.toList()
            state.isCreatingNewNode = true
            shapeCreatedOnCurrentTouch = false
            lastShapeTapTimeMs = now
            lastShapeTapDocPos = targetDoc
        } else {
            state.activeHandle = if (targetType == ShapeType.LINE) ShapeHandleId.LINE_P2 else ShapeHandleId.CORNER_BR
            state.dragStartDocPos = targetDoc
            state.dragAnchorDoc = targetDoc
            state.dragP1 = targetDoc
            state.dragP2 = targetDoc
            state.isCreatingNewNode = false
            shapeCreatedOnCurrentTouch = true
        }
    }
}

private fun Offset.point() = Point2D(x, y)

internal fun CanvasTouchView.handleShapeMove(docPos: Offset) {
    val v = vm ?: return
    val state = v.shapeState
    if (state.active && state.activeHandle != ShapeHandleId.NONE) {
        val handle = state.activeHandle
        when {
            handle == ShapeHandleId.TRANSLATE_BODY -> {
                val delta = docPos - state.dragStartDocPos
                state.p1 = state.dragP1 + delta
                state.p2 = state.dragP2 + delta
            }
            handle == ShapeHandleId.LINE_P1 || handle == ShapeHandleId.LINE_P2 -> {
                val delta = docPos - state.dragStartDocPos
                val centered = if (shapeCreatedOnCurrentTouch) state.fromCenter else state.fromCenter || state.centeredCopy
                if (handle == ShapeHandleId.LINE_P1) {
                    state.p1 = state.dragP1 + delta
                    if (centered) state.p2 = state.dragP2 - delta
                } else {
                    state.p2 = state.dragP2 + delta
                    if (centered) state.p1 = state.dragP1 - delta
                }
            }
            handle == ShapeHandleId.ROTATE -> {
                val box = state.box(state.dragP1, state.dragP2, state.dragRotation)
                state.setBox(box.rotate(state.effectivePivot, state.dragStartDocPos.point(), docPos.point()))
            }
            shapeCreatedOnCurrentTouch && state.fromCenter &&
                (state.type == ShapeType.STAR || state.type == ShapeType.REGULAR_POLYGON) -> {
                val delta = docPos - state.dragStartDocPos
                state.p1 = state.dragStartDocPos - delta
                state.p2 = docPos
                state.rotationDegrees = Math.toDegrees(atan2(delta.y, delta.x).toDouble()).toFloat() + 90f
            }
            handle == ShapeHandleId.CORNER_BR || handle == ShapeHandleId.CORNER_TL ||
            handle == ShapeHandleId.CORNER_TR || handle == ShapeHandleId.CORNER_BL -> {
                val isBox = state.type == ShapeType.RECT || state.type == ShapeType.ROUNDED_RECT ||
                    state.type == ShapeType.ELLIPSE
                if (!shapeCreatedOnCurrentTouch && isBox && state.effectivePivot != ShapePivot.AUTO) {
                    val box = state.box(state.dragP1, state.dragP2, state.dragRotation)
                    state.setBox(
                        box.resize(
                            state.effectivePivot, handle, state.dragStartDocPos.point(), docPos.point(), state.keepAspect,
                        ),
                    )
                } else {
                    val anchor = if (shapeCreatedOnCurrentTouch && state.fromCenter) {
                        state.dragStartDocPos * 2f - docPos
                    } else state.dragAnchorDoc
                    val (first, second) = ShapeGeometry.resizeBox(
                        anchor.point(), docPos.point(), state.rotationDegrees, isBox && state.keepAspect,
                    )
                    if (shapeCreatedOnCurrentTouch && state.fromCenter) {
                        val w = (second.x - first.x) / 2f
                        val h = (second.y - first.y) / 2f
                        state.p1 = state.dragStartDocPos - Offset(w, h)
                        state.p2 = state.dragStartDocPos + Offset(w, h)
                    } else {
                        state.p1 = Offset(first.x, first.y)
                        state.p2 = Offset(second.x, second.y)
                    }
                }
            }
            handle == ShapeHandleId.CORNER_RADIUS -> {
                val p2Eff = ShapeGeometry.effectiveBoxEnd(
                    Point2D(state.p1.x, state.p1.y),
                    Point2D(state.p2.x, state.p2.y),
                    state.keepAspect,
                )
                val (tl, br) = ShapeGeometry.normalizeRect(Point2D(state.p1.x, state.p1.y), p2Eff)
                val center = Point2D((tl.x + br.x) / 2f, (tl.y + br.y) / 2f)
                val localPt = if (abs(state.rotationDegrees) > 0.01f) {
                    ShapeGeometry.rotatePoint(Point2D(docPos.x, docPos.y), center, -state.rotationDegrees)
                } else Point2D(docPos.x, docPos.y)
                state.cornerRadius = ShapeGeometry.cornerRadiusFromLocalPoint(tl, br, localPt)
            }
            handle == ShapeHandleId.STAR_OUTER -> {
                val center = Point2D((state.p1.x + state.p2.x) / 2f, (state.p1.y + state.p2.y) / 2f)
                val r = hypot(docPos.x - center.x, docPos.y - center.y)
                val (newP1, newP2) = ShapeGeometry.boundsForOuterRadius(center, r)
                state.p1 = Offset(newP1.x, newP1.y)
                state.p2 = Offset(newP2.x, newP2.y)
                val angleRad = atan2(docPos.y - center.y, docPos.x - center.x)
                state.rotationDegrees = Math.toDegrees(angleRad.toDouble()).toFloat() + 90f
            }
            handle == ShapeHandleId.STAR_INNER -> {
                val center = (state.p1 + state.p2) / 2f
                val outerR = hypot(state.p2.x - state.p1.x, state.p2.y - state.p1.y) / 2f
                val curR = hypot(docPos.x - center.x, docPos.y - center.y)
                if (outerR > 1f) state.starInnerRatio = (curR / outerR).coerceIn(0.1f, 0.9f)
            }
            handle >= ShapeHandleId.NODE_CP_OUT_BASE -> {
                val idx = handle - ShapeHandleId.NODE_CP_OUT_BASE
                if (idx in 0 until state.nodes.size) {
                    val base = state.dragNodes.getOrNull(idx) ?: state.nodes[idx]
                    val delta = docPos - state.dragStartDocPos
                    state.nodes[idx] = ShapeNode(
                        base.pos,
                        base.cpIn,
                        Point2D(base.cpOut.x + delta.x, base.cpOut.y + delta.y),
                    )
                }
            }
            handle >= ShapeHandleId.NODE_CP_IN_BASE -> {
                val idx = handle - ShapeHandleId.NODE_CP_IN_BASE
                if (idx in 0 until state.nodes.size) {
                    val base = state.dragNodes.getOrNull(idx) ?: state.nodes[idx]
                    val delta = docPos - state.dragStartDocPos
                    state.nodes[idx] = ShapeNode(
                        base.pos,
                        Point2D(base.cpIn.x + delta.x, base.cpIn.y + delta.y),
                        base.cpOut,
                    )
                }
            }
            handle >= ShapeHandleId.NODE_ANCHOR_BASE -> {
                val idx = handle - ShapeHandleId.NODE_ANCHOR_BASE
                if (idx in 0 until state.nodes.size) {
                    if (state.isCreatingNewNode && state.type == ShapeType.BEZIER) {
                        val center = state.dragStartDocPos
                        val deltaX = docPos.x - center.x
                        val deltaY = docPos.y - center.y
                        state.nodes[idx] = ShapeNode(
                            Point2D(center.x, center.y),
                            Point2D(center.x - deltaX, center.y - deltaY),
                            Point2D(center.x + deltaX, center.y + deltaY),
                        )
                    } else {
                        val base = state.dragNodes.getOrNull(idx) ?: state.nodes[idx]
                        val delta = docPos - state.dragStartDocPos
                        state.nodes[idx] = ShapeNode(
                            Point2D(base.pos.x + delta.x, base.pos.y + delta.y),
                            Point2D(base.cpIn.x + delta.x, base.cpIn.y + delta.y),
                            Point2D(base.cpOut.x + delta.x, base.cpOut.y + delta.y),
                        )
                    }
                }
            }
        }
    }
}

internal fun CanvasTouchView.handleShapeUp(docPos: Offset) {
    val v = vm ?: return
    val state = v.shapeState
    if (state.active && state.type == ShapeType.LINE) {
        val center = (state.p1 + state.p2) / 2f
        val centered = state.fromCenter || state.centeredCopy
        when (state.activeHandle) {
            ShapeHandleId.LINE_P1 -> {
                val sp = snapPointToPanelBorders(Point2D(state.p1.x, state.p1.y))
                state.p1 = Offset(sp.x, sp.y)
                if (centered) state.p2 = center * 2f - state.p1
            }
            ShapeHandleId.LINE_P2 -> {
                val sp = snapPointToPanelBorders(Point2D(state.p2.x, state.p2.y))
                state.p2 = Offset(sp.x, sp.y)
                if (centered) state.p1 = center * 2f - state.p2
            }
        }
    }
    state.activeHandle = ShapeHandleId.NONE
    state.dragStartDocPos = Offset.Zero
    state.dragNodes = emptyList()
    state.isCreatingNewNode = false
    shapeCreatedOnCurrentTouch = false
}

internal fun CanvasTouchView.cancelPendingShapeGesture() {
    val v = vm ?: return
    val state = v.shapeState
    lastShapeTapTimeMs = 0L

    if (state.active) {
        if (state.isCreatingNewNode) {
            if (state.nodes.size <= 1) {
                state.clear()
            } else {
                state.nodes.removeAt(state.nodes.size - 1)
                state.selectedNodeIndex = state.nodes.size - 1
                state.activeHandle = ShapeHandleId.NONE
                state.dragStartDocPos = Offset.Zero
                state.dragNodes = emptyList()
                state.isCreatingNewNode = false
            }
        } else if (shapeCreatedOnCurrentTouch) {
            state.clear()
        } else if (state.activeHandle != ShapeHandleId.NONE) {
            state.p1 = state.dragP1
            state.p2 = state.dragP2
            state.rotationDegrees = state.dragRotation
            state.cornerRadius = state.dragCornerRadius
            state.starInnerRatio = state.dragStarInnerRatio
            if (state.dragNodes.isNotEmpty()) {
                state.nodes.clear()
                state.nodes.addAll(state.dragNodes)
                state.dragNodes = emptyList()
            }
            state.activeHandle = ShapeHandleId.NONE
            state.dragStartDocPos = Offset.Zero
        }
    }

    shapeCreatedOnCurrentTouch = false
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
            state.p1 = state.dragOriginalP1
            state.p2 = state.dragOriginalP2
            state.activeHandle = GradientHandleId.NONE
        }
    }
    gradientCreatedOnCurrentTouch = false
}

internal fun CanvasTouchView.hitTestGradientHandle(
    state: GradientState,
    docPos: Offset,
    density: Float,
    currentScale: Float,
): Int {
    val hitDist = (28f * density) / maxOf(0.01f, currentScale)
    val lineVec = state.p2 - state.p1
    val lineLen = hypot(lineVec.x, lineVec.y)

    // 1. 中间色标手柄 (仅非动态自定义色标且色标数 > 2 时允许拖动中间手柄)
    if (lineLen > 10f && !state.isDynamicFgBg && !state.isDynamicFgTrans && state.stops.size > 2) {
        for (i in 1 until state.stops.size - 1) {
            val s = state.stops[i]
            val stopDocPos = state.p1 + lineVec * s.position
            if (hypot(docPos.x - stopDocPos.x, docPos.y - stopDocPos.y) < hitDist) {
                return GradientHandleId.STOP_BASE + i
            }
        }
    }

    // 2. 起点手柄
    if (hypot(docPos.x - state.p1.x, docPos.y - state.p1.y) < hitDist) {
        return GradientHandleId.START
    }

    // 3. 终点手柄
    if (hypot(docPos.x - state.p2.x, docPos.y - state.p2.y) < hitDist) {
        return GradientHandleId.END
    }

    // 4. 中心手柄及轴线拖拽
    val mid = (state.p1 + state.p2) / 2f
    if (hypot(docPos.x - mid.x, docPos.y - mid.y) < hitDist) {
        return GradientHandleId.MID_BODY
    }
    if (lineLen > 10f) {
        val d = ShapeGeometry.distanceToSegment(
            Point2D(docPos.x, docPos.y),
            Point2D(state.p1.x, state.p1.y),
            Point2D(state.p2.x, state.p2.y)
        )
        if (d < hitDist) {
            return GradientHandleId.MID_BODY
        }
    }

    return GradientHandleId.NONE
}

internal fun CanvasTouchView.handleGradientDown(docPos: Offset) {
    val v = vm ?: return
    val state = v.gradientState
    val currentScale = maxOf(0.01f, canvasZoom * canvasFitScale)

    if (state.active) {
        val hit = hitTestGradientHandle(state, docPos, density, currentScale)
        if (hit != GradientHandleId.NONE) {
            state.activeHandle = hit
            state.dragStartDocPos = docPos
            state.dragOriginalP1 = state.p1
            state.dragOriginalP2 = state.p2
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
    state.activeHandle = GradientHandleId.END
    state.dragStartDocPos = docPos
    state.dragOriginalP1 = docPos
    state.dragOriginalP2 = docPos
    gradientCreatedOnCurrentTouch = true
}

internal fun CanvasTouchView.handleGradientMove(docPos: Offset) {
    val v = vm ?: return
    val state = v.gradientState
    if (!state.active) return

    when (val handle = state.activeHandle) {
        GradientHandleId.START -> {
            state.p1 = docPos
        }
        GradientHandleId.END -> {
            state.p2 = docPos
        }
        GradientHandleId.MID_BODY -> {
            val delta = docPos - state.dragStartDocPos
            state.p1 = state.dragOriginalP1 + delta
            state.p2 = state.dragOriginalP2 + delta
        }
        else -> {
            if (handle >= GradientHandleId.STOP_BASE) {
                val idx = handle - GradientHandleId.STOP_BASE
                if (idx in 1 until state.stops.size - 1) {
                    val lineVec = state.p2 - state.p1
                    val lenSq = lineVec.x * lineVec.x + lineVec.y * lineVec.y
                    if (lenSq > 1f) {
                        val toPos = docPos - state.p1
                        val proj = (toPos.x * lineVec.x + toPos.y * lineVec.y) / lenSq
                        val newPos = proj.coerceIn(0.01f, 0.99f)
                        val stop = state.stops[idx]
                        state.stops[idx] = stop.copy(position = newPos)
                    }
                }
            }
        }
    }
}

internal fun CanvasTouchView.handleGradientUp(docPos: Offset) {
    val v = vm ?: return
    val state = v.gradientState
    if (!state.active) return

    state.activeHandle = GradientHandleId.NONE
    if (gradientCreatedOnCurrentTouch) {
        gradientCreatedOnCurrentTouch = false
        val len = hypot(state.p2.x - state.p1.x, state.p2.y - state.p1.y)
        if (len < 4f) {
            val defSpan = 150f / maxOf(0.1f, canvasZoom * canvasFitScale)
            state.p2 = state.p1 + Offset(defSpan, defSpan)
        }
    }
}
