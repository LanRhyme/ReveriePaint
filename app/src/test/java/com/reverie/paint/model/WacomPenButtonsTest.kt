/* SPDX-License-Identifier: GPL-3.0-or-later */

package com.reverie.paint.model

import com.reverie.paint.model.GenericButtonKind.PRIMARY
import com.reverie.paint.model.GenericButtonKind.SECONDARY
import com.reverie.paint.model.GenericButtonKind.TERTIARY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WacomPenButtonsTest {
    private val pen = WacomPenButtons()

    @Test
    fun `only affected Wacom devices opt into chord decoding`() {
        assertTrue(WacomPenButtons.matches("Wacom HID 422 Pen", "DTH"))
        assertTrue(WacomPenButtons.matches("Wacom Pro Pen 3", ""))
        assertTrue(WacomPenButtons.matches("Virtual", "MovinkPad Pro 14"))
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
        pen.onKey(310, true)
        assertNull(pen.active)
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
        assertEquals(0, WacomPenButtons.motionBits(1, 0, 0))
        assertEquals(64, WacomPenButtons.motionBits(64 or 4, 7, 0))
        assertEquals(96, WacomPenButtons.motionBits(6, 7, 0))
        pen.onMotion(WacomPenButtons.motionBits(32, 11, 64))
        assertEquals(TERTIARY, pen.active)
        pen.onMotion(WacomPenButtons.motionBits(96, 12, 32))
        assertEquals(TERTIARY, pen.active)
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
