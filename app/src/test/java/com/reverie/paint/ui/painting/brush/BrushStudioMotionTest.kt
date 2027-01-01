// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import org.junit.Assert.assertEquals
import org.junit.Test

class BrushStudioMotionTest {
    @Test fun `visible tabs and tabs exactly on either edge do not scroll`() {
        assertEquals(40, brushTabScroll(40, 220, 40, 120))
        assertEquals(40, brushTabScroll(40, 220, 155, 260))
        assertEquals(40, brushTabScroll(40, 220, 70, 110))
    }

    @Test fun `revealing the selected tab moves only the clipped distance`() {
        assertEquals(7, brushTabScroll(42, 220, 7, 60))
        assertEquals(82, brushTabScroll(42, 220, 239, 302))
    }

    @Test fun `a wide translated name pins its leading edge and missing measurements do nothing`() {
        assertEquals(22, brushTabScroll(0, 130, 22, 212))
        assertEquals(45, brushTabScroll(45, 0, 102, 165))
        assertEquals(19, brushTabScroll(19, 140, 90, 90))
        assertEquals(0, brushTabScroll(-1, 100, -11, 75))
    }

    @Test fun `only the visible height changes when expanding and reversing`() {
        assertEquals(88, scratchpadVisibleHeight(168, 80, 40, -.05f))
        assertEquals(128, scratchpadVisibleHeight(168, 80, 40, .5f))
        assertEquals(168, scratchpadVisibleHeight(168, 80, 40, 1.02f))
        assertEquals(88, scratchpadVisibleHeight(168, 80, 40, 0f))
    }

    @Test fun `wrapping controls cannot squeeze the paper below the available minimum`() {
        assertEquals(40, scratchpadVisibleHeight(105, 80, 40, 0f))
        assertEquals(30, scratchpadVisibleHeight(30, 80, 40, .5f))
        assertEquals(0, scratchpadVisibleHeight(0, 80, 40, Float.NaN))
    }
}
