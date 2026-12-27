// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import com.reverie.paint.model.workspace.DockItem.*
import kotlin.test.*

class PaintingBarsTest {
    @Test fun customSliderSpanIncludesBothControlsAndStaysBounded() {
        for (mode in listOf(WorkspaceMode.ATTACHED, WorkspaceMode.FLOATING)) {
            fun length(value: Int): Float {
                val bars = paintingBars(mode, FloatingUiConfig(), false, 2000f, 1500f, sliderLength = value)
                val rect = bars.getValue(SLIDERS)
                return maxOf(rect.w, rect.h)
            }
            assertEquals(length(100), length(-1))
            assertEquals(length(260), length(Int.MAX_VALUE))
            assertTrue(length(100) < length(175))
            assertTrue(length(175) < length(260))
        }
    }

    @Test fun invalidBoundsAndStudioHaveNoExtraBars() {
        for (size in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            for (mode in WorkspaceMode.entries) {
                assertTrue(paintingBars(mode, FloatingUiConfig(), false, size, 500f).isEmpty())
                assertTrue(paintingBars(mode, FloatingUiConfig(), true, 500f, size).isEmpty())
            }
        }
        assertTrue(paintingBars(WorkspaceMode.STUDIO, FloatingUiConfig(), true, 800f, 540f).isEmpty())
    }

    @Test fun everyCombinationOfSlotsKeepsTheFiveFixedButtonsAndDisjointBounds() {
        val positions = PanelEdge.entries.flatMap { edge -> PanelAlignment.entries.map { PanelPosition(edge, it) } }
        for (top in positions) for (tools in positions) for (sliders in positions) {
            val config = FloatingUiConfig(
                topBarPosition = top, toolRailPosition = tools, sliderRailPosition = sliders,
                marginDp = 48, scale = 1.4f,
            )
            for ((width, height) in listOf(800f to 540f, 400f to 650f, 1200f to 800f)) {
                val bars = paintingBars(WorkspaceMode.FLOATING, config, false, width, height)
                assertEquals(setOf(TOP, TOOLS, SLIDERS), bars.keys)
                for ((item, rect) in bars) {
                    assertTrue(rect.x >= 0 && rect.y >= 0 && rect.w > 0 && rect.h > 0)
                    assertTrue(rect.x + rect.w <= width && rect.y + rect.h <= height)
                    if (item == TOP) {
                        assertTrue(maxOf(rect.w, rect.h) >= minOf(rect.w, rect.h) * 176f / 36f - .01f)
                    }
                    for ((other, b) in bars) {
                        if (other == item) continue
                        assertTrue(
                            rect.x + rect.w <= b.x || rect.y + rect.h <= b.y ||
                                b.x + b.w <= rect.x || b.y + b.h <= rect.y,
                        )
                    }
                }
            }
        }
    }
}
