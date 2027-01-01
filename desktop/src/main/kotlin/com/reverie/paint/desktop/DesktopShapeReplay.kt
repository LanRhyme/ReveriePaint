// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.QuickShapeMorph
import com.reverie.paint.model.QuickShapeReplay
import com.reverie.paint.model.QuickShapeResult
import com.reverie.paint.studio.ShapePreviewTarget
import kotlin.math.hypot
import kotlin.math.roundToInt

internal fun interface BrushStart {
    fun open(x: Float, y: Float, pressure: Float, tilt: PenTilt): Boolean
}

/**
 * The engine owns the original pixels. The EDT only replaces a single pending target.
 * A slow preview never builds a queue of intermediate edits. Commit checks the last one again.
 */
internal class DesktopShapeReplay(
    private val original: FloatArray,
    private val recognized: QuickShapeResult,
    private val pressure: Boolean,
    timed: Boolean,
) {
    @Volatile private var latest: ShapePreviewTarget? = null
    private var rendered: ShapePreviewTarget? = null
    private var interpolating: ShapePreviewTarget? = null
    private var morph: QuickShapeMorph? = null
    private var fraction = -1f
    private var stashed = false
    private var unavailable = false
    private val batch = FloatArray(Core.MAX_BATCH * 3)
    private val tilts = StrokeTilts()
    private val times = if (timed) IntArray(Core.MAX_BATCH) else null

    fun request(shape: ShapePreviewTarget) {
        latest = shape
    }

    fun update(brush: BrushStart, final: Boolean = false): Boolean {
        val target = latest ?: return false
        val progress = if (final) 1f else target.progress
        if (unavailable || progress <= 0f || (rendered === target && fraction == progress)) return false
        if (interpolating !== target) {
            interpolating = target
            morph = if (progress == 1f) null else {
                QuickShapeMorph(original, recognized, target.previous, target.shape, pressure)
            }
        }
        val points = morph?.frame(progress) ?: QuickShapeReplay.samples(original, target.shape, pressure, recognized)
        if (points.size < 12 || points.size % 6 != 0) return false
        if (!stashed) {
            stashed = Core.stashFreehand()
            unavailable = !stashed
            if (unavailable) return false
        } else {
            Core.cancelStroke()
        }
        rendered = null
        if (!brush.open(points[0], points[1], points[2], PenTilt.of(points[3], points[4], points[5]))) return false
        // Restart on each preview. Rounding individual segments or batches would drift on dense paths.
        var distance = 0.0
        var i = 6
        while (i < points.size) {
            var count = 0
            while (i < points.size && count < Core.MAX_BATCH) {
                val offset = count * 3
                batch[offset] = points[i]
                batch[offset + 1] = points[i + 1]
                batch[offset + 2] = points[i + 2]
                tilts[count] = PenTilt.of(points[i + 3], points[i + 4], points[i + 5])
                if (times != null) {
                    distance += hypot(
                        points[i].toDouble() - points[i - 6], points[i + 1].toDouble() - points[i - 5],
                    )
                    times[count] = (distance * 1000.0 / QuickShapeReplay.PIXELS_PER_SECOND).roundToInt()
                }
                i += 6
                count++
            }
            if (!Core.moveStroke(batch, count, times, tilts.input)) {
                Core.cancelStroke()
                return false
            }
        }
        rendered = target
        fraction = progress
        return true
    }

    /** False signals that the edited preview was rejected and the original was committed instead. */
    fun finish(brush: BrushStart, keepOriginal: Boolean): Boolean {
        if (!keepOriginal) {
            update(brush, final = true)
            if (stashed && rendered === latest && fraction == 1f && Core.endStroke()) return true
        }
        check(if (stashed) Core.restoreFreehand() else Core.endStroke())
        return keepOriginal
    }

    fun recover(): Boolean = stashed && Core.restoreFreehand()
}
