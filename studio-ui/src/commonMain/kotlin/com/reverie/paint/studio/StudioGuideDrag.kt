// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset

/** Keep ownership until release. Closing the panel mid-drag must never turn the pointer into a stroke. */
internal class StudioGuideDrag private constructor(
    private val state: StudioState,
    private val handle: Int,
    private var last: Offset,
) {
    private val document = state.document
    private var expected = state.guides
    private var current = expected.resolve(document.width, document.height)
    private var stopped = false

    fun move(point: Offset) {
        if (stopped) return
        if (!state.guidePanelOpen || document !== state.document || state.guides !== expected) {
            stopped = true
            return
        }
        val next = PaintingGuideHandles.move(current, document.width, document.height, handle, point, last, false)
        last = point
        if (current == next) return
        current = next
        state.guides = expected.changed(next, document.width, document.height)
        expected = state.guides
    }

    companion object {
        fun begin(state: StudioState, point: Offset, density: Float): StudioGuideDrag? {
            if (!state.guidePanelOpen || !state.guides.linesVisible || state.quickShape.active ||
                state.busy || state.lasso.active
            ) return null
            val doc = state.document
            val guide = state.guides.resolve(doc.width, doc.height)
            val hit = PaintingGuideHandles.hit(
                guide, doc.width, doc.height, point, density, false, state.viewport::docToScreen,
            )
            if (hit < 0) return null
            val pos = FloatArray(2)
            state.viewport.screenToDoc(point.x, point.y, pos)
            return StudioGuideDrag(state, hit, Offset(pos[0], pos[1]))
        }
    }
}
