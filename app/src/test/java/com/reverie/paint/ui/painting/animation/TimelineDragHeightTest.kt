// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.animation

import org.junit.Assert.assertEquals
import org.junit.Test

class TimelineDragHeightTest {
    @Test fun `the up sample can cross the collapse threshold or reverse the last movement`() {
        val start = 440f
        assertEquals(170f, timelineDragHeightPx(start, 270f, 67f, 870f), 0f)
        assertEquals(98f, timelineDragHeightPx(start, 342f, 67f, 870f), 0f)
        assertEquals(240f, timelineDragHeightPx(start, 200f, 67f, 870f), 0f)
    }

    @Test fun `travel stops at either height limit and an invalid sample stays at pickup`() {
        assertEquals(67f, timelineDragHeightPx(440f, 700f, 67f, 870f), 0f)
        assertEquals(870f, timelineDragHeightPx(440f, -800f, 67f, 870f), 0f)
        assertEquals(440f, timelineDragHeightPx(440f, Float.NaN, 67f, 870f), 0f)
    }
}
