/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.reverie.paint.model.PuppetMeshData
import com.reverie.paint.model.PuppetPin
import com.reverie.paint.model.PuppetWarpGeometry
import com.reverie.paint.model.TransformGestureSnapshot
import com.reverie.paint.model.TransformHistory
import com.reverie.paint.model.TransformMode
import com.reverie.paint.model.TransformShape

/**
 * Observable state of the transform tool's rubber band (document coords)
 */
class TransformState {
    var active by mutableStateOf(false)
    var bounds by mutableStateOf(Rect.Zero)
    var mode by mutableStateOf(TransformMode.STANDARD)

    // Affine transform params (for Standard & Free)
    var scaleX by mutableStateOf(1f)
    var scaleY by mutableStateOf(1f)
    var rotation by mutableStateOf(0f)
    var tx by mutableStateOf(0f)
    var ty by mutableStateOf(0f)
    internal var shape by mutableStateOf(TransformShape<Offset>())
    private var startShape = shape
    internal val modifierKeys = TransformModifierKeys()
    internal var freeDrag: FreeTransformDrag? = null
    internal var operation by mutableStateOf<TransformOperation?>(null)
    internal var centered by mutableStateOf(false)
    internal val hasFrame get() = mode == TransformMode.STANDARD || mode == TransformMode.FREE
    internal val usesQuad get() = mode == TransformMode.PERSPECTIVE || (hasFrame && shape.corners != null)

    // 4 corners for Perspective mode: [0: TL, 1: TR, 2: BR, 3: BL]
    var quadCorners by mutableStateOf(listOf(Offset.Zero, Offset.Zero, Offset.Zero, Offset.Zero))

    // 16 control points for 3x3 Mesh Grid (Distort mode): row 0..3, col 0..3
    var meshPoints by mutableStateOf(List(16) { Offset.Zero })
    var origMeshPoints by mutableStateOf(List(16) { Offset.Zero })

    // Puppet Warp (silhouette mesh + pins)
    var puppetMesh: PuppetMeshData? by mutableStateOf(null)
    var puppetDeformedVerts by mutableStateOf(FloatArray(0))
    var puppetTriOrder by mutableStateOf(IntArray(0))
    var puppetMeshVersion by mutableIntStateOf(0)
    var puppetPins by mutableStateOf<List<PuppetPin>>(emptyList())
    var selectedPuppetPin by mutableIntStateOf(-1)
    var puppetShowMesh by mutableStateOf(true)
    var puppetDensity by mutableIntStateOf(PuppetWarpGeometry.DENSITY_NORMAL)
    var puppetExpansion by mutableStateOf(PuppetWarpGeometry.DEFAULT_EXPANSION)
    var puppetBuilding by mutableStateOf(false)

    // gesture-internal (dragging handle id, drag start, start values)
    var handle by mutableStateOf(-1)
    var dragStart by mutableStateOf(Offset.Zero)
    var startScaleX by mutableStateOf(1f)
    var startScaleY by mutableStateOf(1f)
    var startRotation by mutableStateOf(0f)
    var startTx by mutableStateOf(0f)
    var startTy by mutableStateOf(0f)
    var startQuadCorners by mutableStateOf(listOf(Offset.Zero, Offset.Zero, Offset.Zero, Offset.Zero))
    var startMeshPoints by mutableStateOf(List(16) { Offset.Zero })
    var startPuppetPins by mutableStateOf<List<PuppetPin>>(emptyList())
    var startSelectedPuppetPin by mutableIntStateOf(-1)
    var puppetDragSubMode by mutableIntStateOf(0) // 0: none, 1: pinMove, 2: pinRotate, 3: newlyAdded
    var puppetRotateStartPinAngle by mutableStateOf(0f)
    var puppetRotateStartPointerAngle by mutableStateOf(0f)

    // 会话级磁力/网格吸附开关 (reset 不清除) 及拖拽期瞬态参考线状态
    var snapEnabled by mutableStateOf(false)
    var snapGuideOrigin by mutableStateOf<Offset?>(null)
    var snapGuideAxisDeg by mutableStateOf<Float?>(null)
    var snapCenterX by mutableStateOf(false)
    var snapCenterY by mutableStateOf(false)

    // 会话内逐手势撤销栈 (不用 Compose State 包栈; 提交/取消后 reset 清掉)
    private val gestureUndoStack = TransformHistory<Offset>()
    private var nudgeGestureActive = false

    fun clearSnapGuides() {
        snapGuideOrigin = null
        snapGuideAxisDeg = null
        snapCenterX = false
        snapCenterY = false
    }

    fun beginNudgeGesture() {
        if (nudgeGestureActive) return
        nudgeGestureActive = true
        captureGestureStart()
    }

    internal fun captureGestureStart() {
        startShape = shape
        startScaleX = scaleX
        startScaleY = scaleY
        startRotation = rotation
        startTx = tx
        startTy = ty
        startQuadCorners = quadCorners.toList()
        startMeshPoints = meshPoints.toList()
        startPuppetPins = puppetPins.toList()
        startSelectedPuppetPin = selectedPuppetPin
    }

    fun nudgeBy(dx: Float, dy: Float) {
        tx += dx
        ty += dy
        if (mode == TransformMode.PERSPECTIVE) {
            quadCorners = quadCorners.map { Offset(it.x + dx, it.y + dy) }
        } else if (mode == TransformMode.DISTORT) {
            meshPoints = meshPoints.map { Offset(it.x + dx, it.y + dy) }
        } else if (mode == TransformMode.PUPPET) {
            val sel = selectedPuppetPin
            if (sel in puppetPins.indices) {
                val p = puppetPins[sel]
                puppetPins = puppetPins.toMutableList().apply {
                    this[sel] = p.copy(curX = p.curX + dx, curY = p.curY + dy)
                }
            } else if (puppetPins.isNotEmpty()) {
                puppetPins = puppetPins.map { it.copy(curX = it.curX + dx, curY = it.curY + dy) }
            }
        }
    }

    fun endNudgeGesture() {
        if (!nudgeGestureActive) return
        nudgeGestureActive = false
        val prevHandle = handle
        handle = 8
        pushGestureUndo()
        handle = prevHandle
    }

    fun pushPuppetPinSnapshot(prevPins: List<PuppetPin>, prevSelected: Int) {
        if (prevPins == puppetPins && prevSelected == selectedPuppetPin) return
        gestureUndoStack.push(
            TransformGestureSnapshot(
                scaleX = scaleX,
                scaleY = scaleY,
                rotation = rotation,
                tx = tx,
                ty = ty,
                quadCorners = quadCorners,
                meshPoints = meshPoints,
                puppetPins = prevPins,
                selectedPuppetPin = prevSelected,
                shape = shape,
            ),
        )
    }

    fun reset(b: Rect) {
        active = true
        bounds = b
        mode = TransformMode.STANDARD
        scaleX = 1f
        scaleY = 1f
        rotation = 0f
        tx = 0f
        ty = 0f
        shape = TransformShape()
        startShape = shape
        resetModeControls()
    }

    internal fun switchMode(next: TransformMode) {
        if (mode == next) return
        cancelDrag()
        val wasFrame = hasFrame
        mode = next
        // Standard and Free only differ in their aspect lock. Keep the same frame and undo history.
        if (!wasFrame || !hasFrame) resetModeControls()
    }

    private fun resetModeControls() {
        modifierKeys.clear()
        finishDrag()
        val b = bounds
        quadCorners = listOf(b.topLeft, b.topRight, b.bottomRight, b.bottomLeft)
        val mList = List(16) { idx ->
            val r = idx / 4
            val c = idx % 4
            Offset(
                b.left + b.width * (c / 3f),
                b.top + b.height * (r / 3f),
            )
        }
        meshPoints = mList
        origMeshPoints = mList
        puppetMesh = null
        puppetDeformedVerts = FloatArray(0)
        puppetTriOrder = IntArray(0)
        puppetPins = emptyList()
        selectedPuppetPin = -1
        puppetBuilding = false
        puppetMeshVersion++
        nudgeGestureActive = false
        clearGestureUndo()
    }

    /**
     * 抬笔且参数相对 start* 确有变化时, 把手势前状态压入会话撤销栈。
     * `handle == -1` 或参数全等则不入栈。
     */
    fun pushGestureUndo(): Boolean {
        if (handle == -1) return false
        if (scaleX == startScaleX &&
            scaleY == startScaleY &&
            rotation == startRotation &&
            tx == startTx &&
            ty == startTy &&
            shape == startShape &&
            quadCorners == startQuadCorners &&
            meshPoints == startMeshPoints &&
            puppetPins == startPuppetPins
        ) {
            return false
        }
        gestureUndoStack.push(
            TransformGestureSnapshot(
                scaleX = startScaleX,
                scaleY = startScaleY,
                rotation = startRotation,
                tx = startTx,
                ty = startTy,
                quadCorners = startQuadCorners,
                meshPoints = startMeshPoints,
                puppetPins = startPuppetPins,
                selectedPuppetPin = startSelectedPuppetPin,
                shape = startShape,
            ),
        )
        return true
    }

    /**
     * 弹出最近一次手势前快照并还原参数。栈空返回 false。
     */
    fun popGestureUndo(): Boolean {
        val snap = gestureUndoStack.pop() ?: return false
        scaleX = snap.scaleX
        scaleY = snap.scaleY
        rotation = snap.rotation
        tx = snap.tx
        ty = snap.ty
        shape = snap.shape
        quadCorners = snap.quadCorners.toList()
        meshPoints = snap.meshPoints.toList()
        puppetPins = snap.puppetPins.toList()
        selectedPuppetPin = snap.selectedPuppetPin
        return true
    }

    fun clearGestureUndo() {
        gestureUndoStack.clear()
    }

    /**
     * 中断并回滚尚未抬笔的单指变换拖拽 (如双指轻点撤销/双指捏合接管或系统取消手势),
     * 防止第一根手指落地后的微滑残留到变换参数中。
     */
    fun cancelDrag(): Boolean {
        if (handle == -1) return false
        scaleX = startScaleX
        scaleY = startScaleY
        rotation = startRotation
        tx = startTx
        ty = startTy
        shape = startShape
        if (startQuadCorners.size == 4) {
            quadCorners = startQuadCorners.toList()
        }
        if (startMeshPoints.size == 16) {
            meshPoints = startMeshPoints.toList()
        }
        if (mode == TransformMode.PUPPET) {
            puppetPins = startPuppetPins.toList()
            selectedPuppetPin = startSelectedPuppetPin
        }
        finishDrag()
        return true
    }

    internal fun finishDrag() {
        freeDrag = null
        operation = null
        centered = false
        puppetDragSubMode = 0
        handle = -1
        clearSnapGuides()
    }
}

// ---- Transform geometry helpers (relocated from the removed legacy
// CanvasGestures.kt; used by CanvasOverlay handle drawing and
// CanvasTouchView handle hit-testing) ----

internal fun tfHandles(tfState: TransformState): List<Offset> {
    if (tfState.mode == TransformMode.PERSPECTIVE) {
        return tfState.quadCorners
    }
    if (tfState.mode == TransformMode.DISTORT) {
        return tfState.meshPoints
    }
    if (tfState.mode == TransformMode.PUPPET) {
        return tfState.puppetPins.map { Offset(it.curX, it.curY) }
    }
    val pose = tfState.pose
    return pose.corners.map { pose.map(it) }
}

internal fun distanceToSegment(p: Offset, a: Offset, b: Offset): Float {
    val abx = b.x - a.x
    val aby = b.y - a.y
    val lenSq = abx * abx + aby * aby
    if (lenSq <= 1e-6f) {
        return kotlin.math.hypot(p.x - a.x, p.y - a.y)
    }
    val t = (((p.x - a.x) * abx + (p.y - a.y) * aby) / lenSq).coerceIn(0f, 1f)
    val projX = a.x + t * abx
    val projY = a.y + t * aby
    return kotlin.math.hypot(p.x - projX, p.y - projY)
}

/**
 * Moving Least Squares (MLS) 2D Rigid Deformation.
 * Replicates the exact algorithm in Krita's KisWarpTransformWorker::rigidTransformMath in C++.
 *
 * Provides smooth, continuous mesh warping without piecewise grid seams or tearing.
 */
internal object MlsWarp {
    fun evaluate(
        vx: Float,
        vy: Float,
        origPoints: List<Offset>,
        transfPoints: List<Offset>,
        alpha: Float = 1.0f,
        weights: DoubleArray? = null,
    ): Offset {
        val n = origPoints.size
        if (n < 2 || n != transfPoints.size) return Offset(vx, vy)

        val w = weights ?: DoubleArray(n)
        var sumW = 0.0
        var pStarX = 0.0
        var pStarY = 0.0
        var qStarX = 0.0
        var qStarY = 0.0

        for (i in 0 until n) {
            val pi = origPoints[i]
            val qi = transfPoints[i]
            val dx = pi.x - vx
            val dy = pi.y - vy
            val d2 = (dx * dx + dy * dy).toDouble()
            if (d2 < 1e-6) {
                return qi
            }
            val wi = if (alpha == 1.0f) 1.0 / d2 else 1.0 / Math.pow(d2, alpha.toDouble())
            w[i] = wi
            sumW += wi
            pStarX += wi * pi.x
            pStarY += wi * pi.y
            qStarX += wi * qi.x
            qStarY += wi * qi.y
        }

        if (sumW <= 0.0) return Offset(vx, vy)
        val invSumW = 1.0 / sumW
        pStarX *= invSumW
        pStarY *= invSumW
        qStarX *= invSumW
        qStarY *= invSumW

        var resTmpX = 0.0
        var resTmpY = 0.0
        for (i in 0 until n) {
            val phX = origPoints[i].x - pStarX
            val phY = origPoints[i].y - pStarY
            val qhX = transfPoints[i].x - qStarX
            val qhY = transfPoints[i].y - qStarY
            val wi = w[i]
            val qx = wi * qhX
            val qy = wi * qhY
            resTmpX += qx * phX + qy * phY
            resTmpY += qx * phY - qy * phX
        }

        val len = Math.hypot(resTmpX, resTmpY)
        val fX: Double
        val fY: Double
        if (len > 1e-8) {
            fX = resTmpX / len
            fY = resTmpY / len
        } else {
            fX = 1.0
            fY = 0.0
        }

        val vDiffX = vx - pStarX
        val vDiffY = vy - pStarY
        val rx = (fX * vDiffX + fY * vDiffY + qStarX).toFloat()
        val ry = (fX * vDiffY - fY * vDiffX + qStarY).toFloat()

        return Offset(rx, ry)
    }
}
