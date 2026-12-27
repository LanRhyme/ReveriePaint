// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import kotlin.test.*

class StudioShortcutsTest {
    @Test fun everyDefaultHasOneOwnerAndStableIdsAreUnique() {
        val actions = StudioShortcuts.actions
        val defaults = StudioShortcuts.Default
        assertEquals(actions.size, actions.distinctBy { it.bindingId }.size)
        assertEquals("", defaults.encode())
        for (action in actions) for (key in action.defaults) {
            assertEquals(action, defaults.owner(key))
            assertSame(defaults, defaults.assign(action, 0, key))
        }
    }

    @Test fun explicitTransferKeepsTheOtherKeyAndPersistsUnbinding() {
        val initial = StudioShortcuts.Default
        assertFailsWith<IllegalArgumentException> { initial.assign(StudioTool.Brush, 1, "Ctrl+Y") }
        val next = initial.assign(StudioTool.Brush, 1, "Ctrl+Y", transfer = true)
            .assign(Command.Undo, 0, null)
        val result = StudioShortcuts.decode(next.encode())
        assertEquals(listOf("B", "Ctrl+Y"), result.keys(StudioTool.Brush))
        assertEquals(listOf("Ctrl+Shift+Z"), result.keys(Command.Redo))
        assertEquals(StudioTool.Brush, result.owner("Ctrl+Y"))
        assertNull(result.owner("Ctrl+Z"))
        assertEquals("", result.primary(Command.Undo))
        assertEquals(Command.Redo, initial.owner("Ctrl+Y"))
        assertEquals(Command.Undo, initial.owner("Ctrl+Z"))
        val back = result.assign(Command.Undo, 0, "Ctrl+Z").assign(Command.Redo, 1, "Ctrl+Y", transfer = true)
        assertEquals("", back.encode())
    }

    @Test fun oldBindingsKeepTheirPunctuationKeysAfterFrameCommandsAreAdded() {
        val restored = StudioShortcuts.decode("tool_brush\t,\t.\nundo\tCtrl+U")
        assertEquals(StudioTool.Brush, restored.owner(","))
        assertEquals(StudioTool.Brush, restored.owner("."))
        assertEquals(Command.Undo, restored.owner("Ctrl+U"))
        assertEquals("", restored.primary(Command.PreviousFrame))
        assertEquals("", StudioShortcuts.decode(restored.encode()).primary(Command.NextFrame))
    }

    @Test fun mobileAliasesAndInvalidOverridesAreHandledWithoutStealingKeys() {
        val mobile = "#ReveriePaint Shortcuts v1\nundo\tLeftShift + LeftCtrl + U\nplugin_sc:x\tQ"
        val decoded = StudioShortcuts.decode(mobile)
        assertEquals(Command.Undo, decoded.owner("Ctrl+Shift+U"))
        assertNull(decoded.owner("Ctrl+Z"))
        assertNull(decoded.owner("Q"))
        assertEquals(Command.Undo, StudioShortcuts.decode("undo\tAlt+F4").owner("Ctrl+Z"))
        assertEquals(Command.Save, StudioShortcuts.decode("undo\tCtrl+S").owner("Ctrl+S"))
        assertFailsWith<IllegalArgumentException> { decoded.assign(Command.Undo, 0, "Space") }
    }
}
