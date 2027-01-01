// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import com.reverie.paint.core.BrushPresetInfo
import com.reverie.paint.model.BrushPanelViewMode
import com.reverie.paint.model.BrushReorderLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class BrushShelfPositionTest {
    private val brush = BrushPresetInfo(index = 0, id = "ink", name = "Ink")
    private val reordered = listOf(brush.copy(index = 15, id = "paper"), brush)

    @Test fun `locate follows the native index across a reorder even when names coincide`() {
        assertSame(brush, reordered.brushAtNativeIndex(0))
        assertSame(reordered.first(), reordered.brushAtNativeIndex(15))
        assertNull(reordered.brushAtNativeIndex(1))
        assertNull(emptyList<BrushPresetInfo>().brushAtNativeIndex(-1))
    }

    @Test fun `a duplicate display name never reorders the other preset`() {
        val other = brush.copy(index = 5, id = "other", name = "Other")
        val full = listOf(reordered.first(), other, brush)
        val order = BrushReorderLogic.commitMovedItemByKey(full, brush.id, listOf("ink", "paper")) { it.id }
        assertEquals(listOf(brush, reordered.first(), other), order)
        assertSame(brush, order.brushAtNativeIndex(0))
    }

    @Test fun `the visible brush stays on the same screen line in all five layouts`() {
        for (mode in BrushPanelViewMode.entries) {
            val result = brushShelfAnchor(mode, 13, 2, 23, 255, 68, 500)
            val row = when (mode) {
                BrushPanelViewMode.GRID -> 21
                BrushPanelViewMode.TWO_COLUMN -> 22
                else -> 23
            }
            assertEquals(BrushShelfAnchor(row, -255), result)
        }
    }

    @Test fun `unselected items and offscreen prefetch are ignored when changing columns`() {
        for ((index, top) in listOf(null to 120, 0 to -70, 42 to 500, -1 to 130)) {
            val result = brushShelfAnchor(BrushPanelViewMode.GRID, 17, 19, index, top, 70, 500)
            assertEquals(BrushShelfAnchor(15, 19), result)
        }
    }

    @Test fun `a selected brush clipped at the top returns fully visible`() {
        assertEquals(
            BrushShelfAnchor(14, 0),
            brushShelfAnchor(BrushPanelViewMode.TWO_COLUMN, 15, 56, 15, -56, 57, 460),
        )
    }

    @Test fun `the first row cannot shift below the top or leave a gap`() {
        assertEquals(
            BrushShelfAnchor(0, 0),
            brushShelfAnchor(BrushPanelViewMode.GRID, 0, 0, 2, 99, 42, 460),
        )
    }

    @Test fun `invalid saved positions and unmeasured bounds cannot scroll past the start`() {
        assertEquals(
            BrushShelfAnchor(0, 0),
            brushShelfAnchor(BrushPanelViewMode.LIST, -4, -1, 19, 0, 0, 0),
        )
    }

    @Test fun `a brush barely peeking from the bottom is brought back above the edge`() {
        assertEquals(
            BrushShelfAnchor(18, -400),
            brushShelfAnchor(BrushPanelViewMode.GRID, 12, 10, 20, 499, 100, 500),
        )
    }

    @Test fun `the quick strip scrolls only the clipped distance at either edge`() {
        assertEquals(0, brushRevealDelta(15, 40, 3, 58))
        assertEquals(0, brushRevealDelta(18, 40, 3, 58))
        assertEquals(-9, brushRevealDelta(-6, 40, 3, 58))
        assertEquals(32, brushRevealDelta(50, 40, 3, 58))
        assertEquals(110, brushRevealDelta(128, 40, 3, 58))
    }

    @Test fun `a strip shorter than one cell settles at its leading edge`() {
        assertEquals(0, brushRevealDelta(3, 65, 3, 58))
        assertEquals(9, brushRevealDelta(12, 65, 3, 58))
        assertEquals(0, brushRevealDelta(12, 0, 3, 58))
        assertEquals(0, brushRevealDelta(12, 40, 3, 3))
    }

    @Test fun `a cold collapsed strip brings a distant selection into its first layout`() {
        assertEquals(BrushShelfAnchor(7, -500), collapsedBrushAnchor(7, 0, 0, 90, 10, 590))
        assertEquals(BrushShelfAnchor(6, -480), collapsedBrushAnchor(6, 1, 2, 90, 10, 570))
        assertEquals(BrushShelfAnchor(2, 0), collapsedBrushAnchor(2, 2, 1, 90, 10, 570))
        assertEquals(BrushShelfAnchor(2, 0), collapsedBrushAnchor(2, 0, 0, 90, 10, 80))
    }

    @Test fun `an already visible favorite keeps its offset even after another pending request`() {
        assertNull(collapsedBrushAnchor(5, 0, 0, 90, 10, 590))
        assertNull(collapsedBrushAnchor(3, 1, 25, 90, 10, 590))
        assertNull(collapsedBrushAnchor(6, 7, -500, 90, 10, 590))
        assertNull(collapsedBrushAnchor(-1, 1, 25, 90, 10, 590))
        assertNull(collapsedBrushAnchor(9, 1, 25, 90, 10, 0))
    }

    @Test fun `edge scrolling is symmetric continuous and bounded in a short panel`() {
        assertEquals(0f, brushScrollFraction(4f, 0f, 40f), 0f)
        assertEquals(-1f, brushScrollFraction(-1f, 60f, 40f), 0f)
        assertEquals(-.5f, brushScrollFraction(15f, 60f, 40f), .001f)
        assertEquals(0f, brushScrollFraction(30f, 60f, 40f), .001f)
        assertEquals(.5f, brushScrollFraction(45f, 60f, 40f), .001f)
        assertEquals(1f, brushScrollFraction(63f, 60f, 40f), .001f)
        assertEquals(0f, brushScrollFraction(45f, 200f, 40f), 0f)
    }
}
