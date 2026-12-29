// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import kotlin.test.*

class StudioQuickPanelsTest {
    @Test fun eraserRoundTripKeepsDiameterAndNewTipsUseTheirOwnDefaults() {
        val state = StudioState().apply {
            tip = BrushTip.Round
            diameter = 72.5f
            opacity = .65f
            tool = StudioTool.Eraser
            diameter = 22f
            opacity = .25f
        }
        state.chooseQuickBrush(BrushTip.Round)
        assertEquals(StudioTool.Brush, state.tool)
        assertEquals(72.5f, state.diameter)
        state.chooseQuickBrush(BrushTip.Soft)
        assertEquals(BrushTip.Soft, state.tip)
        assertEquals(BrushTip.Soft.diameter, state.diameter)
        assertEquals(.65f, state.opacity)
        state.tool = StudioTool.Eraser
        assertEquals(22f, state.diameter)
        assertEquals(.25f, state.opacity)
    }

    @Test fun quickColorHeaderUsesTheActivePickerModel() {
        assertEquals("HSV", quickColorModelLabel("hsv"))
        assertEquals("v-HSV", quickColorModelLabel("v-hsv"))
        assertEquals("HSL", quickColorModelLabel("hsl"))
        assertEquals("HSY'", quickColorModelLabel("hsy"))
        assertEquals("HSV", quickColorModelLabel("unknown"))
    }
}
