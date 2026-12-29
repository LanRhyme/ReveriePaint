/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * 形状工具的交互式编辑状态容器
 */
open class PaintingShapeState {
    /** 是否正处于交互手柄编辑模式 */
    var active by mutableStateOf(false)

    /** 当前编辑的形状类型 */
    var type by mutableStateOf(ShapeType.RECT)

    /** 样式填充模式: 仅描边 / 仅填充 / 描边与填充 */
    var fillMode by mutableStateOf(ShapeFillMode.STROKE)

    /** 独立描边粗细 (px) */
    var strokeWidth by mutableFloatStateOf(4f)

    /** 圆角矩形圆角半径 (px) */
    var cornerRadius by mutableFloatStateOf(16f)

    /** 正多边形边数 (3..16) */
    var polygonSides by mutableIntStateOf(5)

    /** 星形角数 (3..12) */
    var starPoints by mutableIntStateOf(5)

    /** 星形内径比 (0.1f..0.9f) */
    var starInnerRatio by mutableFloatStateOf(0.5f)

    /** 1:1 等比约束 (正方形 / 正圆) */
    var keepAspect by mutableStateOf(false)

    var fromCenter by mutableStateOf(false)
    var pivot by mutableStateOf(ShapePivot.AUTO)
    var centeredCopy by mutableStateOf(false)
    val effectivePivot: ShapePivot
        get() = if (pivot == ShapePivot.AUTO && (centeredCopy || fromCenter)) ShapePivot.CENTER else pivot

    fun box(a: Offset = p1, b: Offset = p2, angle: Float = rotationDegrees): ShapeBox {
        val start = Point2D(a.x, a.y)
        val end = ShapeGeometry.effectiveBoxEnd(start, Point2D(b.x, b.y), keepAspect)
        return ShapeBox.fromCorners(start, end, angle)
    }

    fun setBox(box: ShapeBox) {
        val first = box.first
        val second = box.second
        p1 = Offset(first.x, first.y)
        p2 = Offset(second.x, second.y)
        rotationDegrees = box.angle
    }

    /** 多段线/贝塞尔是否闭合 */
    var closed by mutableStateOf(false)

    /** 基础几何点 (文档坐标系) */
    var p1 by mutableStateOf(Offset.Zero)
    var p2 by mutableStateOf(Offset.Zero)

    /** 旋转角度 (度数) */
    var rotationDegrees by mutableFloatStateOf(0f)

    /** 多顶点序列 (用于折线、多边形、贝塞尔曲线) */
    val nodes = mutableStateListOf<ShapeNode>()

    /** 当前选中的节点索引 (用于贝塞尔手柄调节) */
    var selectedNodeIndex by mutableIntStateOf(-1)

    /** 当前激活拖拽的手柄标识 */
    var activeHandle by mutableIntStateOf(ShapeHandleId.NONE)

    var options: ShapeOptions
        get() = ShapeOptions(
            fillMode, strokeWidth, keepAspect, fromCenter, cornerRadius, polygonSides, starPoints, starInnerRatio,
        )
        set(value) {
            fillMode = value.fillMode
            strokeWidth = value.strokeWidth
            if (keepAspect != value.keepAspect) updateKeepAspect(value.keepAspect)
            fromCenter = value.fromCenter
            cornerRadius = value.cornerRadius
            polygonSides = value.polygonSides
            starPoints = value.starPoints
            starInnerRatio = value.starInnerRatio
        }

    fun updateKeepAspect(enabled: Boolean) {
        keepAspect = enabled
        if (!enabled || !active || !type.isBox) return
        val box = ShapeBox.fromCorners(p1.point(), p2.point(), rotationDegrees)
        val side = maxOf(box.width, box.height, 2f)
        setBox(box.resized(effectivePivot, side, side))
    }

    fun switchType(next: ShapeType) {
        val previous = type
        type = next
        if (next == ShapeType.POLYGON) closed = true
        if (!active || previous.hasNodes == next.hasNodes) return
        if (next.hasNodes) {
            nodes.clear()
            nodes.add(ShapeNode(p1.point()))
            nodes.add(ShapeNode(p2.point()))
            selectedNodeIndex = 1
        } else if (nodes.isNotEmpty()) {
            p1 = nodes.first().pos.offset()
            p2 = nodes.last().pos.offset()
        }
    }

    fun undoNode(): Boolean {
        if (nodes.isEmpty()) return false
        nodes.removeAt(nodes.lastIndex)
        selectedNodeIndex = nodes.lastIndex
        return true
    }

    // SnapshotStateList.toList() retains the immutable list in O(1) for the duration of a drag.
    private var dragStart = Offset.Zero
    private var dragAnchor = Offset.Zero
    private var dragP1 = Offset.Zero
    private var dragP2 = Offset.Zero
    private var dragRotation = 0f
    private var dragCornerRadius = 0f
    private var dragStarInnerRatio = .5f
    private var dragNodes: List<ShapeNode> = emptyList()
    private var creatingNode = false
    private var creatingShape = false
    private var lastTap: TimeMark? = null
    private var lastTapPosition = Offset.Zero

    fun reset(newType: ShapeType = type, initialPos: Offset = Offset.Zero) {
        clear()
        active = true
        type = newType
        p1 = initialPos
        p2 = initialPos
        rotationDegrees = 0f
        closed = type == ShapeType.POLYGON
        if (type.hasNodes) {
            nodes.add(ShapeNode(initialPos.point()))
            selectedNodeIndex = 0
        }
    }

    fun clear() {
        finishGesture()
        lastTap = null
        centeredCopy = false
        active = false
        nodes.clear()
        selectedNodeIndex = -1
    }

    /** The host has captured the stamp. Leave an editable copy at precisely the same location. */
    fun duplicate() {
        if (!active) return
        centeredCopy = true
        finishGesture()
    }

    /** Coordinates are in document pixels. The host must snapshot a preceding shape before returning. */
    fun down(pos: Offset, scale: Float, density: Float, commit: () -> Unit) =
        down(pos, scale, density, 4f, null, commit)

    /** Android supplies panel-border snapping for lines and a fallback width from the active brush. */
    fun down(
        pos: Offset, scale: Float, density: Float, brushWidth: Float,
        snap: ((Point2D) -> Point2D)?, commit: () -> Unit,
    ) {
        val dp = density / maxOf(.01f, scale)
        if (active) {
            val hit = hitHandle(pos, dp)
            if (hit != ShapeHandleId.NONE) {
                activeHandle = hit
                dragStart = pos
                dragP1 = p1
                dragP2 = p2
                dragRotation = rotationDegrees
                dragCornerRadius = cornerRadius
                dragStarInnerRatio = starInnerRatio
                dragNodes = nodes.toList()
                creatingNode = false
                creatingShape = false
                if (type.isBox) {
                    val end = ShapeGeometry.effectiveBoxEnd(p1.point(), p2.point(), keepAspect)
                    val corners = ShapeGeometry.getBoxCornersDoc(p1.point(), end, rotationDegrees)
                    dragAnchor = when (hit) {
                        ShapeHandleId.CORNER_TL -> corners[2].offset()
                        ShapeHandleId.CORNER_TR -> corners[3].offset()
                        ShapeHandleId.CORNER_BR -> corners[0].offset()
                        ShapeHandleId.CORNER_BL -> corners[1].offset()
                        else -> Offset.Zero
                    }
                }
                return
            }
            if (type.hasNodes) {
                val nearFirst = nodes.size >= 3 && (pos - nodes.first().pos.offset()).getDistance() < 28f * dp
                val doubleTap = (lastTap?.elapsedNow()?.inWholeMilliseconds ?: Long.MAX_VALUE) < 350L &&
                    (pos - lastTapPosition).getDistance() < 28f * dp
                if (nodes.size >= 3 && (nearFirst || doubleTap)) {
                    lastTap = null
                    closed = true
                    commit()
                    return
                }
                nodes.add(ShapeNode(pos.point()))
                beginNode(pos)
                return
            }
            if (hypot(p2.x - p1.x, p2.y - p1.y) > 4f) commit()
        }
        val start = if (type == ShapeType.LINE && snap != null) snap(pos.point()).offset() else pos
        reset(type, start)
        if (strokeWidth <= 0f) strokeWidth = brushWidth.coerceIn(1f, 100f)
        if (type.hasNodes) {
            beginNode(start)
        } else {
            activeHandle = if (type == ShapeType.LINE) ShapeHandleId.LINE_P2 else ShapeHandleId.CORNER_BR
            dragStart = start
            dragAnchor = start
            dragP1 = start
            dragP2 = start
            creatingShape = true
        }
    }

    private fun beginNode(pos: Offset) {
        selectedNodeIndex = nodes.lastIndex
        activeHandle = ShapeHandleId.NODE_ANCHOR_BASE + selectedNodeIndex
        dragStart = pos
        dragNodes = nodes.toList()
        creatingNode = true
        creatingShape = false
        lastTap = TimeSource.Monotonic.markNow()
        lastTapPosition = pos
    }

    fun move(pos: Offset) {
        if (!active || activeHandle == ShapeHandleId.NONE) return
        val delta = pos - dragStart
        when (val handle = activeHandle) {
            ShapeHandleId.TRANSLATE_BODY -> {
                p1 = dragP1 + delta
                p2 = dragP2 + delta
            }
            ShapeHandleId.LINE_P1, ShapeHandleId.LINE_P2 -> {
                val centered = fromCenter || (!creatingShape && centeredCopy)
                if (handle == ShapeHandleId.LINE_P1) {
                    p1 = dragP1 + delta
                    if (centered) p2 = dragP2 - delta
                } else {
                    p2 = dragP2 + delta
                    if (centered) p1 = dragP1 - delta
                }
            }
            ShapeHandleId.ROTATE -> {
                val initial = box(dragP1, dragP2, dragRotation)
                setBox(initial.rotate(effectivePivot, dragStart.point(), pos.point()))
            }
            ShapeHandleId.CORNER_BR, ShapeHandleId.CORNER_TL,
            ShapeHandleId.CORNER_TR, ShapeHandleId.CORNER_BL -> resize(handle, pos)
            ShapeHandleId.CORNER_RADIUS -> {
                val end = ShapeGeometry.effectiveBoxEnd(p1.point(), p2.point(), keepAspect)
                val (tl, br) = ShapeGeometry.normalizeRect(p1.point(), end)
                val center = Point2D((tl.x + br.x) / 2f, (tl.y + br.y) / 2f)
                val local = if (abs(rotationDegrees) > .01f) {
                    ShapeGeometry.rotatePoint(pos.point(), center, -rotationDegrees)
                } else pos.point()
                cornerRadius = ShapeGeometry.cornerRadiusFromLocalPoint(tl, br, local)
            }
            ShapeHandleId.STAR_OUTER -> {
                val center = (p1 + p2) / 2f
                val ray = pos - center
                val (first, second) = ShapeGeometry.boundsForOuterRadius(center.point(), hypot(ray.x, ray.y))
                p1 = first.offset()
                p2 = second.offset()
                rotationDegrees = ray.angle()
            }
            ShapeHandleId.STAR_INNER -> {
                val center = (p1 + p2) / 2f
                val outer = hypot(p2.x - p1.x, p2.y - p1.y) / 2f
                val radius = hypot(pos.x - center.x, pos.y - center.y)
                if (outer > 1f) starInnerRatio = (radius / outer).coerceIn(.1f, .9f)
            }
            else -> moveNode(handle, delta)
        }
    }

    private fun resize(handle: Int, pos: Offset) {
        val centered = creatingShape && fromCenter
        if (centered && (type == ShapeType.STAR || type == ShapeType.REGULAR_POLYGON)) {
            val delta = pos - dragStart
            p1 = dragStart - delta
            p2 = pos
            rotationDegrees = delta.angle()
        } else if (!creatingShape && type.isBox && effectivePivot != ShapePivot.AUTO) {
            val initial = box(dragP1, dragP2, dragRotation)
            setBox(initial.resize(effectivePivot, handle, dragStart.point(), pos.point(), keepAspect))
        } else {
            val anchor = if (centered) dragStart * 2f - pos else dragAnchor
            val (first, second) = ShapeGeometry.resizeBox(
                anchor.point(), pos.point(), rotationDegrees, type.isBox && keepAspect,
            )
            if (centered) {
                val half = (second.offset() - first.offset()) / 2f
                p1 = dragStart - half
                p2 = dragStart + half
            } else {
                p1 = first.offset()
                p2 = second.offset()
            }
        }
    }

    private fun moveNode(handle: Int, delta: Offset) {
        val base = when {
            handle >= ShapeHandleId.NODE_CP_OUT_BASE -> ShapeHandleId.NODE_CP_OUT_BASE
            handle >= ShapeHandleId.NODE_CP_IN_BASE -> ShapeHandleId.NODE_CP_IN_BASE
            handle >= ShapeHandleId.NODE_ANCHOR_BASE -> ShapeHandleId.NODE_ANCHOR_BASE
            else -> return
        }
        val index = handle - base
        if (index !in nodes.indices) return
        val node = dragNodes.getOrNull(index) ?: nodes[index]
        fun Point2D.moved() = Point2D(x + delta.x, y + delta.y)
        nodes[index] = when {
            base == ShapeHandleId.NODE_CP_OUT_BASE -> node.copy(cpOut = node.cpOut.moved())
            base == ShapeHandleId.NODE_CP_IN_BASE -> node.copy(cpIn = node.cpIn.moved())
            creatingNode && type == ShapeType.BEZIER -> ShapeNode(
                dragStart.point(), (dragStart - delta).point(), (dragStart + delta).point(),
            )
            else -> ShapeNode(node.pos.moved(), node.cpIn.moved(), node.cpOut.moved())
        }
    }

    fun up(snap: ((Point2D) -> Point2D)? = null) {
        if (active && type == ShapeType.LINE && snap != null) {
            val center = (p1 + p2) / 2f
            val centered = fromCenter || centeredCopy
            when (activeHandle) {
                ShapeHandleId.LINE_P1 -> {
                    p1 = snap(p1.point()).offset()
                    if (centered) p2 = center * 2f - p1
                }
                ShapeHandleId.LINE_P2 -> {
                    p2 = snap(p2.point()).offset()
                    if (centered) p1 = center * 2f - p2
                }
            }
        }
        finishGesture()
    }

    fun cancelGesture() {
        lastTap = null
        if (!active) return
        when {
            creatingNode && nodes.size > 1 -> undoNode()
            creatingNode || creatingShape -> clear()
            activeHandle != ShapeHandleId.NONE -> {
                p1 = dragP1
                p2 = dragP2
                rotationDegrees = dragRotation
                cornerRadius = dragCornerRadius
                starInnerRatio = dragStarInnerRatio
                if (dragNodes.isNotEmpty()) {
                    nodes.clear()
                    nodes.addAll(dragNodes)
                }
            }
        }
        finishGesture()
    }

    private fun finishGesture() {
        activeHandle = ShapeHandleId.NONE
        dragStart = Offset.Zero
        dragNodes = emptyList()
        creatingNode = false
        creatingShape = false
    }
}

private fun Offset.point() = Point2D(x, y)
private fun Point2D.offset() = Offset(x, y)
private fun Offset.angle() = (atan2(y, x) * (180.0 / PI)).toFloat() + 90f
