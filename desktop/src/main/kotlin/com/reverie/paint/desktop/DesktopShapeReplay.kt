// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.QuickShapeReplay
import com.reverie.paint.model.QuickShapeResult

internal fun interface BrushStart {
    fun open(x: Float, y: Float, pressure: Float): Boolean
}

/**
 * The engine owns the original pixels. The EDT only replaces a single pending target.
 * A slow preview never builds a queue of intermediate edits. Commit checks the last one again.
 */
internal class DesktopShapeReplay(
    private val original: FloatArray,
    private val recognized: QuickShapeResult,
    private val pressure: Boolean,
) {
    @Volatile private var latest: QuickShapeResult? = null
    private var rendered: QuickShapeResult? = null
    private var stashed = false
    private var unavailable = false
    private val batch = FloatArray(Core.MAX_BATCH * 3)

    fun request(shape: QuickShapeResult) {
        latest = shape
    }

    fun update(brush: BrushStart): Boolean {
        val shape = latest ?: return false
        if (unavailable || rendered == shape) return false
        val points = QuickShapeReplay.samples(original, shape, pressure, recognized)
        if (points.size < 12 || points.size % 6 != 0) return false
        if (!stashed) {
            stashed = Core.stashFreehand()
            unavailable = !stashed
            if (unavailable) return false
        } else {
            Core.cancelStroke()
        }
        rendered = null
        if (!brush.open(points[0], points[1], points[2])) return false
        var i = 6
        while (i < points.size) {
            var count = 0
            while (i < points.size && count < Core.MAX_BATCH) {
                val offset = count * 3
                batch[offset] = points[i]
                batch[offset + 1] = points[i + 1]
                batch[offset + 2] = points[i + 2]
                i += 6
                count++
            }
            if (!Core.moveStroke(batch, count)) {
                Core.cancelStroke()
                return false
            }
        }
        rendered = shape
        return true
    }

    /** False signals that the edited preview was rejected and the original was committed instead. */
    fun finish(brush: BrushStart, keepOriginal: Boolean): Boolean {
        if (!keepOriginal) {
            update(brush)
            if (stashed && rendered != null && rendered == latest && Core.endStroke()) return true
        }
        check(if (stashed) Core.restoreFreehand() else Core.endStroke())
        return keepOriginal
    }

    fun recover(): Boolean = stashed && Core.restoreFreehand()
}
