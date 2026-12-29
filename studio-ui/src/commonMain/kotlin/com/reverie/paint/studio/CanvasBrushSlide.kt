// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import com.reverie.paint.model.ThreeFingerSlide
import com.reverie.paint.model.ThreeFingerSlide.Adjustment
import kotlin.math.pow

/** The caller tracks three stable touch IDs and ends this group at the first lift. */
internal class CanvasBrushSlide(private val state: StudioState) {
    private val slide = ThreeFingerSlide()
    private var owner: StudioTool? = null
    private var start = Offset.Zero
    private var initialSize = 0.0
    private var initialOpacity = 0.0
    private val enabled get() = state.sampling.brushSlideAdjustEnabled && !state.busy && !state.touchDisabled

    // After an interruption keep consuming this group without writing to the new tool or preview.
    var active = false
        private set

    fun begin(center: Offset) {
        finish()
        if (!enabled || !center.isFinite) return
        owner = state.tool
        start = center
        initialSize = state.cursorDiameter.toDouble()
        initialOpacity = state.toolOpacity
    }

    fun move(center: Offset, density: Float): Boolean {
        val tool = owner ?: return active
        val preview = state.toolPreview
        val delta = center - start
        if (!enabled || tool != state.tool || !delta.isFinite || density <= 0f || !density.isFinite() ||
            active && (!preview.pinned || !slide.ownsPreview(preview.revision))
        ) {
            release()
            return active
        }
        if (!active) {
            if (delta.getDistance() <= 10f * density) return false
            slide.begin(delta.x, delta.y, liquify = tool == StudioTool.Liquify)
            active = true
        }
        if (slide.adjustment == Adjustment.OPACITY) {
            val opacity = (initialOpacity + delta.x / (260f * density)).coerceIn(.01, 1.0)
            state.updateToolOpacity(tool, opacity)
            preview.show(size = false, pinned = true)
            state.actions.brushOpacity(opacity)
        } else {
            val size = initialSize * 2.0.pow((-delta.y / (90f * density)).toDouble())
            if (slide.adjustment == Adjustment.LIQUIFY_SIZE) {
                val doc = state.document
                val maximum = (maxOf(doc.width, doc.height) * .5).coerceIn(16.0, LiquifyOptions.MAX.toDouble())
                val target = size.coerceIn(LiquifyOptions.MIN.toDouble(), maximum)
                state.liquify = state.liquify.copy(size = target.toFloat())
                preview.show(size = true, pinned = true)
                state.actions.brushSize(target, liquify = true)
            } else {
                val limits = state.brushLimits
                val target = size.coerceIn(limits.minimum, state.brushMaximum(limits))
                state.diameter = target.toFloat()
                preview.showBrushSize(pinned = true)
                state.actions.brushSize(target, liquify = false)
            }
        }
        slide.published(preview.revision)
        return true
    }

    private fun release() {
        owner = null
        val preview = state.toolPreview
        if (slide.finish(preview.revision) && preview.pinned) preview.clear()
    }

    fun finish() {
        release()
        active = false
    }
}
