/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhysicalButtonTest {
    private val binding = ButtonMapping(click = "undo", doubleClick = "redo", hold = "pan", hover = "tool_picker")

    @Test
    fun volumeKeysAreOptInAndSingleClicksDoNotWaitByDefault() {
        for (up in listOf(true, false)) {
            val mapping = ButtonMapping.volume(up)
            assertFalse(mapping.enabled)
            assertEquals("none", mapping.doubleClick)
            val press = VolumePress()
            assertTrue(press.press())
            assertEquals("inherit", press.release(mapping))
            assertFalse(press.consumeSingle())
        }
    }

    @Test
    fun doubleClickOnlyConsumesTheFirstClickOnTheSameKey() {
        val up = VolumePress()
        val down = VolumePress()
        up.press()
        assertNull(up.release(binding))
        down.press()
        assertNull(down.release(binding))
        up.press()
        assertEquals("redo", up.release(binding))
        assertFalse(up.consumeSingle())
        assertTrue(down.consumeSingle())
        assertFalse(down.consumeSingle())
    }

    @Test
    fun holdingAndCancellationNeverSubmitAClick() {
        val press = VolumePress()
        press.press()
        assertFalse(press.press())
        assertTrue(press.startHold())
        assertFalse(press.startHold())
        assertNull(press.release(binding))
        assertFalse(press.consumeSingle())
        assertFalse(press.holding)
        press.press()
        assertNull(press.release(binding))
        press.reset()
        assertFalse(press.consumeSingle())
        assertFalse(press.startHold())
        assertNull(press.release(binding))
    }

    @Test
    fun temporaryToolWorksForASingleDotAndSuppressesReleaseAction() {
        val tracker = GenericSideButtonTracker()
        assertEquals(Tool.PAN, binding.temporaryTool)
        assertEquals(Tool.ERASER, binding.copy(hold = "erase").temporaryTool)
        assertEquals(Tool.PICKER, binding.copy(hold = "picker").temporaryTool)
        assertNull(binding.copy(hold = "none").temporaryTool)
        tracker.onPressed(1000)
        tracker.markToolContact()
        assertEquals(
            GenericButtonReleaseOutcome.SUPPRESSED_BY_ERASE_STROKE,
            tracker.onReleased(1600, holdToEraseEnabled = true, supportsDoubleClick = true, supportsLongPress = true),
        )
        assertFalse(tracker.consumePendingSingleClick())
    }

    @Test
    fun stylusButtonsCanMixInstantSingleDoubleAndHoverGestures() {
        val first = GenericSideButtonTracker()
        val second = GenericSideButtonTracker()
        val tail = GenericSideButtonTracker()
        second.onPressed(1000)
        assertEquals(GenericButtonReleaseOutcome.PENDING_SINGLE_CLICK, second.onReleased(1040, false, true, true))
        first.onPressed(1050)
        assertEquals(GenericButtonReleaseOutcome.SINGLE_CLICK, first.onReleased(1090, false, false, true))
        tail.onPressed(1100)
        second.onPressed(1150)
        assertEquals(GenericButtonReleaseOutcome.DOUBLE_CLICK, second.onReleased(1190, false, true, true))
        assertEquals(GenericButtonReleaseOutcome.LONG_PRESS, tail.onReleased(1550, true, true, true))
        assertFalse(second.consumePendingSingleClick())
    }
}
