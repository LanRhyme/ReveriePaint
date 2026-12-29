// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.key.Key
import com.reverie.paint.model.workspace.StudioTopAction
import kotlin.test.*

class StudioShortcutRotationTest {
    @Test fun androidSchemesKeepViewAndPixelRotationSeparateAcrossImportAndRestart() {
        val defaults = StudioShortcuts.Default
        assertEquals(Command.RotateQuarterLeft, defaults.owner("Shift+R"))
        assertEquals(Command.RotateLeft, defaults.owner("4"))
        assertEquals(Command.RotateRight, defaults.owner("6"))
        assertEquals(Command.RotateLeft, studioButtons.getValue(StudioTopAction.ROTATE_CCW.id).action)
        assertEquals(Command.RotateRight, studioButtons.getValue(StudioTopAction.ROTATE_CW.id).action)
        val actions = mapOf(
            "rotate_canvas" to Command.RotateQuarterRight,
            "rotate_canvas_ccw" to Command.RotateQuarterLeft,
            "rotate_fine_cw" to Command.RotateRight,
            "rotate_fine_ccw" to Command.RotateLeft,
            "rotate_reset" to Command.ResetRotation,
            "image_rotate_cw" to Command.CanvasCW,
            "image_rotate_ccw" to Command.CanvasCCW,
        )
        val text = actions.keys.mapIndexed { i, id -> "$id\tF${i + 3}" }.joinToString("\n")
        val imported = assertNotNull(defaults.merge(text))
        val restored = StudioShortcuts.decode(imported.encode())
        actions.values.forEachIndexed { i, command -> assertEquals(command, restored.owner("F${i + 3}")) }
        assertNull(restored.owner("4"))
        assertNull(restored.owner("6"))
        assertNull(restored.owner("Shift+R"))
    }

    @Test fun fineTurnsRepeatOnlyOutsideContactAndWithNavigationUnlocked() {
        val state = StudioState()
        val keyboard = state.keyboard
        assertTrue(keyboard.accept(Key.R, Command.RotateQuarterLeft, 100))
        assertFalse(keyboard.accept(Key.R, Command.RotateQuarterLeft, 400))
        keyboard.release(Key.R, 410)
        assertTrue(keyboard.accept(Key.Six, Command.RotateRight, 420))
        assertFalse(keyboard.accept(Key.Six, Command.RotateRight, 469))
        assertTrue(keyboard.accept(Key.Six, Command.RotateRight, 470))
        keyboard.release(Key.Six, 480)
        keyboard.down(StudioTool.Hand)
        assertFalse(keyboard.accept(Key.Four, Command.RotateLeft, 490))
        keyboard.up()
        state.viewport.locked = true
        assertFalse(keyboard.accept(Key.Four, Command.RotateLeft, 500))
    }
}
