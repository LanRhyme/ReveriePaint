/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutDragStateTest {
    private val keys = ShortcutDragState()
    private var bindings = emptyMap<String, List<String>>()
    private var overrides = emptyMap<String, DragAction>()

    private fun resolve(key: DragKey) = key.availableAction(bindings, overrides, "brush")

    private fun press(button: DragButton) = keys.press(button, resolve = ::resolve)
    private fun release(button: DragButton) = keys.release(button, resolve = ::resolve)
    private fun expect(action: DragAction) = assertEquals(action, keys.action)

    @Test fun `zoom and resize accept both orders and release only the lifted key`() {
        for (ctrl in listOf(DragButton.CTRL_LEFT, DragButton.CTRL_RIGHT, DragButton.META_LEFT, DragButton.META_RIGHT)) {
            for (base in listOf(DragButton.SPACE, DragButton.ALT_LEFT, DragButton.ALT_RIGHT)) {
                val single = if (base == DragButton.SPACE) DragAction.PAN else DragAction.PICK
                val chord = if (base == DragButton.SPACE) DragAction.ZOOM else DragAction.SIZE
                for (ctrlFirst in listOf(false, true)) {
                    for (liftCtrlFirst in listOf(false, true)) {
                        press(if (ctrlFirst) ctrl else base)
                        expect(if (ctrlFirst) DragAction.OFF else single)
                        assertTrue(press(if (ctrlFirst) base else ctrl))
                        expect(chord)
                        release(if (liftCtrlFirst) ctrl else base)
                        expect(if (liftCtrlFirst) single else DragAction.OFF)
                        release(if (liftCtrlFirst) base else ctrl)
                        expect(DragAction.OFF)
                        assertFalse(keys.hasCapture)
                    }
                }
            }
        }
    }

    @Test fun `one side releasing does not cancel another physical modifier`() {
        press(DragButton.CTRL_LEFT)
        press(DragButton.ALT_RIGHT)
        press(DragButton.ALT_LEFT)
        press(DragButton.META_RIGHT)
        release(DragButton.CTRL_LEFT)
        release(DragButton.ALT_LEFT)
        expect(DragAction.SIZE)
        release(DragButton.META_RIGHT)
        expect(DragAction.PICK)
        release(DragButton.ALT_RIGHT)
        expect(DragAction.OFF)
    }

    @Test fun `keys pressed during a brush stroke take effect on the next contact`() {
        keys.inContact = true
        assertTrue(press(DragButton.SPACE))
        expect(DragAction.OFF)
        keys.inContact = false
        expect(DragAction.PAN)
        keys.inContact = true
        press(DragButton.CTRL_LEFT)
        expect(DragAction.PAN)
        keys.inContact = false
        expect(DragAction.ZOOM)
        keys.inContact = true
        release(DragButton.CTRL_LEFT)
        expect(DragAction.ZOOM)
        keys.inContact = false
        expect(DragAction.PAN)
    }

    @Test fun `repress before lifting supersedes the earlier release`() {
        press(DragButton.SPACE)
        keys.inContact = true
        release(DragButton.SPACE)
        expect(DragAction.PAN)
        press(DragButton.SPACE)
        keys.inContact = false
        expect(DragAction.PAN)
        keys.inContact = true
        release(DragButton.SPACE)
        expect(DragAction.PAN)
        keys.inContact = false
        expect(DragAction.OFF)
    }

    @Test fun `pointer end or cancellation and key repeats do not end a hold`() {
        for (button in listOf(DragButton.SPACE, DragButton.R, DragButton.ALT_LEFT, DragButton.Q)) {
            press(button)
            repeat(3) {
                keys.inContact = true
                keys.inContact = false
                assertTrue(keys.press(button, repeat = true) { error("repeat resolved a shortcut") })
                expect(button.base!!.default)
            }
            release(button)
            expect(DragAction.OFF)
        }
    }

    @Test fun `focus loss discards pending and active keys even without a key up`() {
        press(DragButton.SPACE)
        keys.inContact = true
        press(DragButton.CTRL_RIGHT)
        keys.reset()
        assertFalse(keys.inContact)
        assertFalse(keys.hasCapture)
        assertFalse(keys.press(DragButton.SPACE, repeat = true, resolve = ::resolve))
        expect(DragAction.OFF)
        press(DragButton.SPACE)
        expect(DragAction.PAN)
    }

    @Test fun `modifier flags can supply a missing initial control event`() {
        assertTrue(keys.press(DragButton.SPACE, ctrl = true, resolve = ::resolve))
        expect(DragAction.ZOOM)
        release(DragButton.CTRL_RIGHT)
        expect(DragAction.PAN)
        release(DragButton.SPACE)
        expect(DragAction.OFF)
    }

    @Test fun `Alt reported only in modifier flags still returns to picking on Ctrl up`() {
        assertTrue(keys.press(DragButton.CTRL_LEFT, alt = true, resolve = ::resolve))
        expect(DragAction.SIZE)
        keys.release(DragButton.CTRL_LEFT, alt = true, resolve = ::resolve)
        expect(DragAction.PICK)
        release(DragButton.ALT_RIGHT)
        expect(DragAction.OFF)
        assertFalse(keys.hasCapture)
    }

    @Test fun `disabling pan still allows adding Ctrl to a held space for zoom`() {
        overrides = mapOf("global:SPACE" to DragAction.OFF)
        assertFalse(press(DragButton.SPACE))
        expect(DragAction.OFF)
        assertTrue(press(DragButton.CTRL_RIGHT))
        expect(DragAction.ZOOM)
        release(DragButton.CTRL_RIGHT)
        expect(DragAction.OFF)
        release(DragButton.SPACE)
        assertFalse(keys.hasCapture)
    }

    @Test fun `ordinary bindings and shifted shortcuts never start a drag`() {
        bindings = mapOf("undo" to listOf("Ctrl + Space"))
        press(DragButton.CTRL_RIGHT)
        assertFalse(press(DragButton.SPACE))
        release(DragButton.CTRL_RIGHT)
        expect(DragAction.OFF)
        assertFalse(release(DragButton.SPACE))
        assertFalse(keys.press(DragButton.R, shift = true, resolve = ::resolve))
        assertFalse(keys.press(DragButton.Q, ctrl = true, resolve = ::resolve))
        assertFalse(keys.hasCapture)
        expect(DragAction.OFF)
    }

    @Test fun `returning to a single key respects per tool overrides and disabled actions`() {
        overrides = mapOf("brush:SPACE" to DragAction.ERASE, "brush:ALT" to DragAction.OFF)
        press(DragButton.CTRL_RIGHT)
        press(DragButton.SPACE)
        release(DragButton.CTRL_RIGHT)
        expect(DragAction.ERASE)
        release(DragButton.SPACE)
        assertFalse(press(DragButton.ALT_RIGHT))
        press(DragButton.CTRL_LEFT)
        expect(DragAction.SIZE)
        release(DragButton.CTRL_LEFT)
        expect(DragAction.OFF)
    }
}
