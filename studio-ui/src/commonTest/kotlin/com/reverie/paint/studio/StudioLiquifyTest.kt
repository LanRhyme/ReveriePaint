// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import kotlin.test.*

class StudioLiquifyTest {
    @Test fun strengthAndBrushSizesStayIndependentOfLiquify() {
        val state = StudioState()
        state.tool = StudioTool.Liquify
        val original = state.diameter
        repeat(30) { state.resizeTip(1.2f) }
        assertEquals(1024f, state.cursorDiameter)
        repeat(50) { state.resizeTip(1f / 1.2f) }
        assertEquals(8f, state.cursorDiameter)
        state.tool = StudioTool.Brush
        assertEquals(original, state.cursorDiameter)
        assertEquals(1f, state.opacity)
    }

    @Test fun mirrorChangesDirectionalModesAndLogSliderIsReversible() {
        val mirrored = listOf(0, 1, 2, 4, 3, 6, 5)
        for (mode in WarpMode.entries) {
            val option = LiquifyOptions(mode)
            assertEquals(mode.id, option.modeForView(false))
            assertEquals(mirrored[mode.id], option.modeForView(true))
        }
        for (size in listOf(8f, 10f, 16f, 128f, 512f, 1024f)) {
            val option = LiquifyOptions(size = size)
            assertEquals(size, option.adjusted(option.position).size, .001f)
        }
    }
}
