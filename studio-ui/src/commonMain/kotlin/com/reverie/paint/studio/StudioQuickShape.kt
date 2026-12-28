// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.QuickShapeGeometry
import com.reverie.paint.model.QuickShapeHold
import com.reverie.paint.model.QuickShapeResult

/** The worker observes a single target and skips intermediate frames when rendering falls behind. */
class ShapePreviewTarget internal constructor(
    val previous: QuickShapeResult?,
    val shape: QuickShapeResult,
    animate: Boolean,
) {
    @kotlin.concurrent.Volatile
    var progress = if (animate) 0f else 1f
        internal set
}

enum class ShapeStage { Holding, Ready, Editing }

/** Draft points are in document pixels. Handle hit distances stay constant on screen. */
class StudioQuickShape {
    var shape by mutableStateOf<QuickShapeResult?>(null)
        private set
    val active get() = shape != null
    var stage by mutableStateOf(ShapeStage.Holding)
        private set
    internal var options = QuickShapeOptions()
        private set
    internal var constrained = false
    internal var reshapeHeld by mutableStateOf(false)
    internal var motion by mutableStateOf<ShapePreviewTarget?>(null)
        private set
    private var reshape = false
    private var moved = false
    private var slop = 0f
    private var wasConstrained = false
    private var start = Point2D(0f, 0f)
    private var base: QuickShapeResult? = null
    private var handle = -1
    private var preview: ((ShapePreviewTarget) -> Unit)? = null
    private var finish: ((Boolean) -> Unit)? = null

    fun begin(
        result: QuickShapeResult,
        anchor: Point2D,
        settings: QuickShapeOptions,
        onPreview: (ShapePreviewTarget) -> Unit,
        onFinish: (keepOriginal: Boolean) -> Unit,
    ) {
        check(!active)
        options = settings
        stage = ShapeStage.Holding
        preview = onPreview
        finish = onFinish
        start = anchor
        val initial = QuickShapeGeometry.snapLine(result, options.snap)
        base = initial
        animatedChange(initial)
    }

    fun edit() {
        if (stage == ShapeStage.Ready && active) stage = ShapeStage.Editing
    }

    fun down(x: Float, y: Float, unitsPerDp: Float) {
        if (stage != ShapeStage.Editing) return
        val current = shape ?: return
        start = Point2D(x, y)
        base = current
        handle = -1
        moved = false
        slop = 2f * unitsPerDp
        reshape = reshapeHeld || constrained
        var nearest = 24f * unitsPerDp
        QuickShapeGeometry.handles(current, options.boxHandles).forEachIndexed { index, point ->
            val distance = point.distanceTo(start)
            if (distance < nearest) {
                nearest = distance
                handle = index
            }
        }
    }

    fun drag(x: Float, y: Float) {
        val origin = base ?: return
        val to = Point2D(x, y)
        when (stage) {
            ShapeStage.Holding -> {
                if (wasConstrained && !constrained) {
                    base = shape
                    start = to
                } else {
                    val next = QuickShapeHold.transform(origin, start, to, constrained, options.snap)
                    if (!wasConstrained && constrained) animatedChange(next) else change(next)
                }
                wasConstrained = constrained
            }
            ShapeStage.Editing -> {
                if (reshape && !reshapeHeld && !constrained) {
                    base = null
                    return
                }
                if (!moved && start.distanceTo(to) <= slop) return
                moved = true
                change(
                    QuickShapeGeometry.drag(
                        origin, handle, start, to, options.snap, reshape, options.boxHandles, origin.contourCurved,
                    ),
                )
            }
            ShapeStage.Ready -> Unit
        }
    }

    internal fun interruptEdit() {
        if (stage == ShapeStage.Editing) base = null
    }

    fun up() {
        val confirm = base != null && stage == ShapeStage.Editing && !moved && !reshape && handle < 0
        base = null
        constrained = false
        wasConstrained = false
        if (stage == ShapeStage.Holding) stage = ShapeStage.Ready
        if (confirm) accept()
    }

    internal fun change(next: QuickShapeResult) = update(next, animate = false)

    internal fun animatedChange(next: QuickShapeResult) = update(next, animate = true)

    private fun update(next: QuickShapeResult, animate: Boolean) {
        if (next == shape || preview == null) return
        val target = ShapePreviewTarget(shape, next, animate)
        motion = if (animate) target else null
        shape = next
        preview?.invoke(target)
    }

    fun accept() { finish?.invoke(false) }
    fun keepFreehand() { finish?.invoke(true) }

    fun reset() {
        motion = null
        reshapeHeld = false
        finish = null
        preview = null
        base = null
        shape = null
        constrained = false
        wasConstrained = false
        stage = ShapeStage.Holding
    }
}
