// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class SharedShortcutDragStateTest {
    private val keys = ShortcutDragState()
    private val defaults: (DragKey) -> DragAction = { it.default }

    @Test fun normalizedAliasesAndStoredSlotsUseTheSameOverridesOnBothHosts() {
        assertEquals(DragKey.SIZE, DragKey.forKey("RightAlt + Command"))
        assertEquals(DragKey.ZOOM, DragKey.forKey("Space + LeftCtrl"))
        assertEquals(DragKey.ALT, DragKey.forKey("Option"))
        assertNull(DragKey.forKey("Shift + R"))
        val overrides = mapOf("global:SIZE" to DragAction.ROTATE, "brush:SIZE" to DragAction.OFF)
        assertEquals("brush:SIZE", DragKey.SIZE.slot("brush"))
        assertEquals(DragAction.OFF, DragKey.SIZE.resolve(overrides, "brush"))
        assertEquals(DragAction.ROTATE, DragKey.SIZE.resolve(overrides, "eraser"))
        assertEquals(DragAction.PALETTE, DragKey.Q.resolve(overrides, "brush"))
    }

    @Test fun disabledBaseAllowsAChordWhileAnOrdinaryBindingReservesTheKey() {
        assertFalse(keys.press(DragButton.SPACE) { null })
        assertFalse(keys.hasCapture)
        assertFalse(keys.press(DragButton.SPACE) { DragAction.OFF })
        assertTrue(keys.hasCapture)
        assertTrue(keys.press(DragButton.META_RIGHT, resolve = defaults))
        assertEquals(DragAction.ZOOM, keys.action)
        assertTrue(keys.release(DragButton.META_RIGHT) { DragAction.OFF })
        assertEquals(DragAction.OFF, keys.action)
        keys.release(DragButton.SPACE, resolve = defaults)
        assertFalse(keys.hasCapture)
    }

    @Test fun pendingActionsWaitForPointerUpAndRepeatsNeverReorderHeldKeys() {
        keys.inContact = true
        assertTrue(keys.press(DragButton.R, resolve = defaults))
        assertTrue(keys.press(DragButton.Q, resolve = defaults))
        assertTrue(keys.press(DragButton.R, repeat = true) { fail("Repeated key was resolved twice") })
        assertEquals(DragAction.OFF, keys.action)
        keys.inContact = false
        assertEquals(DragAction.PALETTE, keys.action)
        keys.inContact = true
        assertTrue(keys.release(DragButton.Q, resolve = defaults))
        assertEquals(DragAction.PALETTE, keys.action)
        keys.inContact = false
        assertEquals(DragAction.ROTATE, keys.action)
        assertTrue(keys.release(DragButton.R, resolve = defaults))
        assertFalse(keys.hasCapture)
    }

    @Test fun bothSidesOfModifiersRemainIndependentUntilFocusLoss() {
        assertTrue(keys.press(DragButton.ALT_RIGHT, resolve = defaults))
        assertTrue(keys.press(DragButton.CTRL_LEFT, resolve = defaults))
        assertTrue(keys.press(DragButton.CTRL_RIGHT, resolve = defaults))
        assertTrue(keys.release(DragButton.CTRL_LEFT, resolve = defaults))
        assertEquals(DragAction.SIZE, keys.action)
        keys.inContact = true
        assertTrue(keys.release(DragButton.CTRL_RIGHT, resolve = defaults))
        assertEquals(DragAction.SIZE, keys.action)
        keys.reset()
        assertFalse(keys.hasCapture)
        assertFalse(keys.inContact)
        assertEquals(DragAction.OFF, keys.action)
        assertFalse(keys.release(DragButton.ALT_RIGHT, resolve = defaults))
    }

    @Test fun unmarkedRepeatAndPointerCancellationKeepTemporaryDragUntilThePhysicalRelease() {
        val actions = listOf(
            DragButton.SPACE to DragAction.PAN,
            DragButton.R to DragAction.ROTATE,
            DragButton.ALT_LEFT to DragAction.PICK,
            DragButton.ALT_RIGHT to DragAction.PICK,
            DragButton.Q to DragAction.PALETTE,
        )
        for ((button, expected) in actions) {
            assertTrue(keys.press(button, resolve = defaults))
            repeat(2) {
                keys.inContact = true
                assertTrue(keys.press(button, repeat = false) { fail("Duplicate DOWN must retain the capture") })
                assertEquals(expected, keys.action)
                keys.inContact = false
                assertEquals(expected, keys.action)
            }
            keys.inContact = true
            assertTrue(keys.release(button, resolve = defaults))
            assertEquals(expected, keys.action)
            keys.inContact = false
            assertFalse(keys.hasCapture)
            assertEquals(DragAction.OFF, keys.action)
        }
    }

    @Test fun modifierReportedOnlyAsAFlagStillReleasesBackToTheHeldTool() {
        val controls = listOf(DragButton.CTRL_LEFT, DragButton.CTRL_RIGHT, DragButton.META_LEFT, DragButton.META_RIGHT)
        for (control in controls) {
            for (base in listOf(DragButton.SPACE, DragButton.ALT_LEFT, DragButton.ALT_RIGHT)) {
                assertTrue(keys.press(base, ctrl = true, resolve = defaults))
                assertEquals(if (base == DragButton.SPACE) DragAction.ZOOM else DragAction.SIZE, keys.action)
                assertTrue(keys.release(control, resolve = defaults))
                assertEquals(base.base?.default, keys.action)
                assertTrue(keys.release(base, resolve = defaults))
                assertFalse(keys.hasCapture)
            }
        }
    }
}
