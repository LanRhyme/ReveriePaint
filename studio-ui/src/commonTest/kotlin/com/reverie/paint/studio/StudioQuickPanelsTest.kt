// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.test.*

class StudioQuickPanelsTest {
    @Test fun eraserRoundTripKeepsDiameterAndNewTipsUseTheirOwnDefaults() {
        val state = StudioState().apply {
            tip = BrushTip.Round
            tool = StudioTool.Eraser
            diameter = 72.5f
            opacity = .65f
        }
        state.chooseQuickBrush(BrushTip.Round)
        assertEquals(StudioTool.Brush, state.tool)
        assertEquals(72.5f, state.diameter)
        state.chooseQuickBrush(BrushTip.Soft)
        assertEquals(BrushTip.Soft, state.tip)
        assertEquals(BrushTip.Soft.diameter, state.diameter)
        assertEquals(.65f, state.opacity)
    }

    @Test fun shadeRowIncludesCurrentInkAndTheHueRowWorksForGrays() {
        for (ink in listOf(Color.White, Color.Black, Color.Gray, Color(0xFF336699))) {
            for (requested in listOf(0, 3, 4, 7, 8, 12, 64)) {
                val colors = quickColorVariants(ink, requested)
                val count = requested.coerceIn(3, 12)
                assertEquals(count * 2, colors.size)
                assertEquals(Color.Black.toArgb(), colors.first().toArgb())
                assertEquals(ink, colors[count / 2])
                assertEquals(Color.White.toArgb(), colors[count - 1].toArgb())
                assertEquals(count, colors.drop(count).distinct().size)
            }
        }
    }
}
