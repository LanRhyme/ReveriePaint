/* SPDX-License-Identifier: GPL-3.0-or-later */

package com.reverie.paint.model

import com.reverie.paint.model.GenericButtonKind.PRIMARY
import com.reverie.paint.model.GenericButtonKind.SECONDARY
import com.reverie.paint.model.GenericButtonKind.TERTIARY
import com.reverie.paint.model.GenericStylusProtocol.ACTION_BUTTON_PRESS
import com.reverie.paint.model.GenericStylusProtocol.ACTION_BUTTON_RELEASE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WacomPenButtonsTest {
    private val pen = WacomPenButtons()

    @Test
    fun `only affected Wacom devices opt into Pro Pen decoding`() {
        assertTrue(WacomPenButtons.matches("Wacom HID 422 Pen", "DTH"))
        assertTrue(WacomPenButtons.matches("Wacom Pro Pen 3", ""))
        assertTrue(WacomPenButtons.matches("Virtual", "MovinkPad Pro 14"))
        assertTrue(WacomPenButtons.matches("Virtual", "DTHA140"))
        assertTrue(WacomPenButtons.matches(null, "DTHA140"))
        assertTrue(WacomPenButtons.matches("Virtual", "tablet", "Wacom HID 422 Pen"))
        assertFalse(WacomPenButtons.matches("Virtual", "tablet", "Wacom EMR"))
        assertFalse(WacomPenButtons.matches("Other pen", "DTHA140", "Wacom HID 422 Pen"))
        assertFalse(WacomPenButtons.matches("Bluetooth mouse", "MovinkPad Pro 14"))
        assertFalse(WacomPenButtons.matches("Wacom EMR", "Galaxy"))
        assertFalse(WacomPenButtons.matches("Other pen", ""))
    }

    @Test
    fun `single 309 remains secondary and single 308 remains primary`() {
        pen.onKey(309, true)
        assertEquals(SECONDARY, pen.active)
        pen.onKey(309, false)
        assertNull(pen.active)
        pen.onKey(308, true)
        assertEquals(PRIMARY, pen.active)
        pen.onKey(308, false)
        assertNull(pen.active)
    }

    @Test
    fun `third key and direct motion share one press in both release orders and exclude the tail`() {
        pen.onKey(311, true)
        assertNull(pen.active)
        pen.onKey(310, true)
        assertEquals(TERTIARY, pen.active)
        pen.onMotion(4)
        pen.onKey(310, false)
        assertEquals(TERTIARY, pen.active)
        pen.onMotion(0)
        assertNull(pen.active)
        pen.onMotion(4)
        pen.onKey(310, true)
        pen.onMotion(0)
        assertEquals(TERTIARY, pen.active)
        pen.onKey(310, false)
        assertNull(pen.active)
    }

    @Test
    fun `direct tertiary works as the very first hover tip or action button without a stylus bit`() {
        assertEquals(TERTIARY, pen.preview(0x05))
        assertNull(pen.active)
        pen.onMotion(0x04)
        assertEquals(TERTIARY, pen.active)
        pen.onMotion(0x05)
        assertEquals(TERTIARY, pen.active)
        pen.onMotion(1)
        assertNull(pen.active)
        for (state in listOf(0, 4)) {
            pen.onMotion(state, ACTION_BUTTON_PRESS, 4)
            assertEquals(TERTIARY, pen.active)
            pen.onMotion(state, ACTION_BUTTON_RELEASE, 4)
            assertNull(pen.active)
        }
        pen.onMotion(0x40)
        assertEquals(SECONDARY, pen.active)
    }

    @Test
    fun `a trailing mirror stays secondary and does not affect the next direct third click`() {
        pen.onMotion(0x44)
        assertEquals(SECONDARY, pen.active)
        assertEquals(SECONDARY, pen.preview(4))
        pen.onMotion(4)
        assertEquals(SECONDARY, pen.active)
        pen.onMotion(0)
        assertNull(pen.active)
        pen.onMotion(4)
        assertEquals(TERTIARY, pen.active)
        pen.reset()
        pen.onMotion(0x22)
        assertEquals(PRIMARY, pen.active)
    }

    @Test
    fun `both press and release orders keep the third button until the final release`() {
        val orders = listOf(308 to 309, 309 to 308)
        for ((first, second) in orders) for ((released, last) in orders) {
            pen.onKey(first, true)
            pen.onKey(second, true)
            pen.onKey(first, true)
            assertEquals(TERTIARY, pen.active)
            pen.onKey(released, false)
            assertEquals(TERTIARY, pen.active)
            pen.onKey(last, false)
            assertNull(pen.active)
        }
    }

    @Test
    fun `motion alone recognizes mirrored and mouse reports without treating tip as a side button`() {
        assertNull(pen.preview(1))
        assertEquals(SECONDARY, pen.preview(64 or 4, 7))
        assertEquals(TERTIARY, pen.preview(6, 7))
        pen.onMotion(32, ACTION_BUTTON_PRESS, 64)
        assertEquals(TERTIARY, pen.active)
        pen.onMotion(96, ACTION_BUTTON_RELEASE, 32)
        assertEquals(TERTIARY, pen.active)
        pen.onMotion(0)
        assertNull(pen.active)
    }

    @Test
    fun `separate press edges without full state form one chord until the last release`() {
        for ((a, b) in listOf(32 to 64, 64 to 32, 2 to 4, 4 to 2)) {
            for (edgeOnly in listOf(true, false)) for (firstUp in listOf(a, b)) {
                val lastUp = if (firstUp == a) b else a
                pen.onMotion(if (edgeOnly) 0 else a, ACTION_BUTTON_PRESS, a)
                val expected = when (a) {
                    4 -> TERTIARY
                    64 -> SECONDARY
                    else -> PRIMARY
                }
                assertEquals(expected, pen.active)
                pen.onMotion(if (edgeOnly) 0 else b, ACTION_BUTTON_PRESS, b)
                assertEquals(TERTIARY, pen.active)
                pen.onMotion(if (edgeOnly) 0 else lastUp, ACTION_BUTTON_RELEASE, firstUp)
                assertEquals(TERTIARY, pen.active)
                pen.onMotion(0, ACTION_BUTTON_RELEASE, lastUp)
                assertNull(pen.active)
            }
        }
    }

    @Test
    fun `split hover samples latch until neutral and preview leaves the next click untouched`() {
        pen.onMotion(32)
        assertEquals(TERTIARY, pen.preview(64))
        assertEquals(PRIMARY, pen.active)
        pen.onMotion(64)
        assertEquals(TERTIARY, pen.active)
        pen.onMotion(64)
        assertEquals(TERTIARY, pen.active)
        pen.onMotion(0)
        assertNull(pen.active)
        pen.onMotion(64)
        assertEquals(SECONDARY, pen.active)
        pen.onMotion(0)
        pen.onMotion(32)
        assertEquals(PRIMARY, pen.active)
    }

    @Test
    fun `release can reveal a missed chord edge but mirrored mouse bits do not`() {
        pen.onMotion(64, ACTION_BUTTON_RELEASE, 32)
        assertEquals(TERTIARY, pen.active)
        pen.onMotion(0, ACTION_BUTTON_RELEASE, 64)
        assertNull(pen.active)
        pen.onMotion(64 or 4, ACTION_BUTTON_PRESS, 4)
        assertEquals(SECONDARY, pen.active)
        pen.onMotion(0, ACTION_BUTTON_RELEASE, 4)
        assertNull(pen.active)
        pen.onMotion(0x44, ACTION_BUTTON_PRESS, 0x40)
        pen.onMotion(4, ACTION_BUTTON_RELEASE, 0x40)
        assertEquals(SECONDARY, pen.active)
        pen.onMotion(0, ACTION_BUTTON_RELEASE, 4)
        assertNull(pen.active)
        pen.onMotion(0x44, ACTION_BUTTON_PRESS, 0x40)
        pen.onMotion(0, ACTION_BUTTON_RELEASE, 4)
        assertNull(pen.active)
    }

    @Test
    fun `reset and neutral reports clear incomplete explicit button presses`() {
        pen.onMotion(0, ACTION_BUTTON_PRESS, 32)
        pen.reset()
        pen.onMotion(0, ACTION_BUTTON_PRESS, 64)
        assertEquals(SECONDARY, pen.active)
        pen.onMotion(0, ACTION_BUTTON_RELEASE, 0)
        assertNull(pen.active)
        pen.onMotion(0, ACTION_BUTTON_PRESS, 32)
        assertEquals(PRIMARY, pen.active)
        pen.onMotion(0)
        assertNull(pen.active)
    }

    @Test
    fun `interleaved hover and key edges give one release and the same tool at tip down`() {
        pen.onKey(308, true)
        assertEquals(TERTIARY, pen.preview(96))
        assertEquals(PRIMARY, pen.active)
        pen.onMotion(96)
        pen.onKey(309, true)
        pen.onKey(308, false)
        pen.onMotion(0)
        assertEquals(TERTIARY, pen.preview(0))
        pen.onKey(309, false)
        assertNull(pen.active)
        pen.onMotion(96)
        pen.reset()
        assertNull(pen.active)
        pen.onMotion(64)
        assertEquals(SECONDARY, pen.active)
    }

    @Test
    fun `discarding the first chord edge preserves an earlier click`() {
        val tracker = GenericSideButtonTracker()
        tracker.onPressed(1000)
        tracker.onReleased(1050, false, true, false)
        tracker.onPressed(1200)
        tracker.cancelPress()
        assertFalse(tracker.isDown)
        assertTrue(tracker.consumePendingSingleClick())
    }
}
