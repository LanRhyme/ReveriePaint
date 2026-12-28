// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.ShortcutPreset
import com.reverie.paint.model.shortcutMatchesQuery
import kotlin.test.*

class StudioShortcutSchemesTest {
    @Test fun zoomShortcutRespectsExistingBindings() {
        assertEquals(StudioTool.Zoom, StudioShortcuts.Default.owner("Z"))
        val custom = StudioShortcuts.decode("undo\tZ\ntool_brush\tQ")
        assertEquals(Command.Undo, custom.owner("Z"))
        assertEquals(StudioTool.Brush, custom.owner("Q"))
        assertTrue(custom.keys(StudioTool.Zoom).isEmpty())
        assertEquals(Command.Undo, StudioShortcuts.decode(custom.encode()).owner("Z"))
    }

    @Test fun presetsApplyOnlyToAvailableCommandsAndHaveNoConflictingOwners() {
        for (preset in ShortcutPreset.entries) {
            val shortcuts = StudioShortcuts.preset(preset)
            assertEquals(preset, shortcuts.preset)
            assertEquals(preset, StudioShortcuts.decode(shortcuts.encode()).preset)
            for (action in StudioShortcuts.actions) {
                for (key in shortcuts.keys(action)) {
                    assertEquals(action, shortcuts.owner(key))
                    if (preset == ShortcutPreset.ONE_HAND) assertFalse(key.contains("Ctrl"))
                }
            }
        }
        assertEquals(StudioTool.Brush, StudioShortcuts.preset(ShortcutPreset.CLIP_STUDIO).owner("P"))
        val oneHanded = StudioShortcuts.preset(ShortcutPreset.ONE_HAND)
        assertEquals(Command.Undo, oneHanded.owner("Z"))
        assertEquals(Command.Redo, oneHanded.owner("Shift+Z"))
        assertEquals(Command.AddLayer, oneHanded.owner("N"))
        assertTrue(StudioShortcuts.preset(ShortcutPreset.PHOTOSHOP).keys(Command.Mirror).isEmpty())
    }

    @Test fun mergeIsPartialAndUnrecognizedOrConflictingSchemesNeverStealKeys() {
        val initial = StudioShortcuts.Default.assign(StudioTool.Brush, 1, "Ctrl+Y", transfer = true)
        assertNull(initial.merge("garbage"))
        assertNull(initial.merge("undo\tAlt+F4"))
        assertNull(initial.merge("undo\tCtrl+S"))
        assertEquals(Command.Undo, initial.owner("Ctrl+Z"))
        assertEquals(Command.Save, initial.owner("Ctrl+S"))
        val merged = assertNotNull(initial.merge("undo\tLeftShift + LeftCtrl + U\ntool_fill\nplugin_sc:x\tQ"))
        assertEquals(Command.Undo, merged.owner("Ctrl+Shift+U"))
        assertEquals(StudioTool.Brush, merged.owner("Ctrl+Y"))
        assertNull(merged.owner("Q"))
        assertTrue(merged.keys(StudioTool.Fill).isEmpty())
        val reset = merged.reset(Command.Redo)
        assertEquals(Command.Redo, reset.owner("Ctrl+Y"))
        assertEquals(listOf("B"), reset.keys(StudioTool.Brush))
        assertEquals(2, merged.changedFrom(reset))
        assertNull(reset.preset)
    }

    @Test fun searchesMatchKeyAliasesAndStatusOptions() {
        val keys = listOf("Ctrl+Z")
        assertTrue(shortcutMatchesQuery("undo", "撤销", keys, "ctrl + z"))
        assertTrue(shortcutMatchesQuery("undo", "撤销", keys, "undo"))
        assertTrue(shortcutMatchesQuery("undo", "撤销", keys, "撤"))
        assertFalse(ShortcutStatus.MODIFIED.accepts(keys, false))
        assertTrue(ShortcutStatus.MODIFIED.accepts(emptyList(), true))
        assertTrue(ShortcutStatus.EMPTY.accepts(emptyList(), false))
        assertFalse(ShortcutStatus.BOUND.accepts(emptyList(), false))
    }
}
