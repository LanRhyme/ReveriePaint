// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.QuickShapeGeometry
import com.reverie.paint.model.QuickShapeHold
import com.reverie.paint.model.QuickShapeResult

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
    private var wasConstrained = false
    private var start = Point2D(0f, 0f)
    private var base: QuickShapeResult? = null
    private var handle = -1
    private var preview: ((QuickShapeResult) -> Unit)? = null
    private var finish: ((Boolean) -> Unit)? = null

    fun begin(
        result: QuickShapeResult,
        anchor: Point2D,
        settings: QuickShapeOptions,
        onPreview: (QuickShapeResult) -> Unit,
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
        change(initial)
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
        var nearest = 24f * unitsPerDp
        QuickShapeGeometry.handles(current, options.boxHandles).forEachIndexed { index, point ->
            val distance = point.distanceTo(start)
            if (distance <= nearest) {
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
                    change(QuickShapeHold.transform(origin, start, to, constrained, options.snap))
                }
                wasConstrained = constrained
            }
            ShapeStage.Editing -> change(
                QuickShapeGeometry.drag(
                    origin, handle, start, to, options.snap, constrained, options.boxHandles, origin.contourCurved,
                ),
            )
            ShapeStage.Ready -> Unit
        }
    }

    fun up() {
        base = null
        constrained = false
        wasConstrained = false
        if (stage == ShapeStage.Holding) stage = ShapeStage.Ready
    }

    internal fun change(next: QuickShapeResult) {
        if (next == shape || preview == null) return
        shape = next
        preview?.invoke(next)
    }

    fun accept() { finish?.invoke(false) }
    fun keepFreehand() { finish?.invoke(true) }

    fun reset() {
        finish = null
        preview = null
        base = null
        shape = null
        constrained = false
        wasConstrained = false
        stage = ShapeStage.Holding
    }
}
