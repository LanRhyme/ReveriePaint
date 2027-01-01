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

    @Test fun olderDesktopDefaultsNeverSilentlyDeleteOrClearALayer() {
        for (text in listOf(null, "", "layer_clear", "layer_clear\tnone", "undo\tCtrl+S")) {
            val migrated = StudioShortcuts.decode(text, legacyLayerKeys = true)
            val restored = StudioShortcuts.decode(migrated.encode())
            assertNull(restored.owner("Delete"))
            assertNull(restored.owner("Backspace"))
            assertTrue(restored.keys(Command.Clear).isEmpty())
            val reset = restored.reset(Command.DeleteLayer)
            assertEquals(Command.DeleteLayer, reset.owner("Delete"))
            assertEquals(Command.DeleteLayer, reset.owner("Backspace"))
        }
    }

    @Test fun existingAssignmentsSurviveLayerShortcutMigrationWithoutStealingEitherKey() {
        val old = "layer_clear\tDelete\nselection_erase\tBackspace\nundo\tCtrl+U"
        val migrated = StudioShortcuts.decode(old, legacyLayerKeys = true)
        val restored = StudioShortcuts.decode(migrated.encode())
        assertEquals(Command.Clear, restored.owner("Delete"))
        assertEquals(Command.EraseSelection, restored.owner("Backspace"))
        assertEquals(Command.Undo, restored.owner("Ctrl+U"))
        assertTrue(restored.keys(Command.DeleteLayer).isEmpty())
        val custom = StudioShortcuts.decode("layer_delete\tF7", legacyLayerKeys = true)
        assertEquals(Command.DeleteLayer, custom.owner("F7"))
        assertNull(custom.owner("Delete"))
        assertNull(custom.owner("Backspace"))
    }

    @Test fun importedDeletionAndSelectionEraseUseDistinctCommandsAndRespectExplicitUnbindings() {
        val existing = StudioShortcuts.decode("selection_erase\tDelete")
        assertEquals(Command.EraseSelection, existing.owner("Delete"))
        assertEquals(listOf("Backspace"), existing.keys(Command.DeleteLayer))
        assertNull(existing.merge("layer_delete\tDelete"))
        val imported = assertNotNull(existing.merge("layer_clear\tF7\nlayer_delete"))
        val restored = StudioShortcuts.decode(imported.encode())
        assertNull(restored.owner("Backspace"))
        assertEquals(Command.EraseSelection, restored.owner("Delete"))
        assertEquals(Command.Clear, restored.owner("F7"))
        val mobile = assertNotNull(restored.merge("layer_delete\tLeftCtrl + F6\tF8"))
        assertEquals(listOf("Ctrl+F6", "F8"), mobile.keys(Command.DeleteLayer))
        assertEquals(Command.Clear, mobile.owner("F7"))
    }

    @Test fun invalidDeleteBindingsNeverFallBackToDestructiveDefaults() {
        for (text in listOf("layer_delete\tAlt+F4", "layer_delete\tCtrl+S", "layer_delete\tDelete\nundo\tDelete")) {
            assertNull(StudioShortcuts.decodeOrNull(text))
            assertNull(StudioShortcuts.Default.merge(text))
            val shortcuts = StudioShortcuts.decode(text)
            assertTrue(shortcuts.keys(Command.DeleteLayer).isEmpty())
            assertEquals(Command.Save, shortcuts.owner("Ctrl+S"))
        }
    }

    @Test fun presetsApplyOnlyToAvailableCommandsAndHaveNoConflictingOwners() {
        for (preset in ShortcutPreset.entries) {
            val shortcuts = StudioShortcuts.preset(preset)
            assertEquals(preset, shortcuts.preset)
            assertEquals(listOf("Delete", "Backspace"), shortcuts.keys(Command.DeleteLayer))
            assertTrue(shortcuts.keys(Command.Clear).isEmpty())
            assertTrue(shortcuts.keys(Command.EraseSelection).isEmpty())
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

    @Test fun canvasOperationsRoundTripWithAndroidIdsAndReadExistingDesktopKeys() {
        val legacy = StudioShortcuts.decode("resize_canvas\tF2\nresize_image\tF3\nlock_view\tF4\ndrawing_guides\tF5")
        val wire = legacy.encode()
        assertTrue("canvas_adjust\tF2" in wire)
        assertTrue("canvas_resize\tF3" in wire)
        assertTrue("toggle_view_lock\tF4" in wire)
        assertTrue("panel_drawing_guide\tF5" in wire)
        val restored = StudioShortcuts.decode(wire)
        assertEquals(Command.ResizeCanvas, restored.owner("F2"))
        assertEquals(Command.ResizeImage, restored.owner("F3"))
        assertEquals(Command.LockView, restored.owner("F4"))
        assertEquals(Command.Guides, restored.owner("F5"))
        assertEquals("", assertNotNull(restored.merge("canvas_adjust\ncanvas_resize\ntoggle_view_lock\ntool_drawing_guide")).encode())
    }

    @Test fun guideAssistAndPanelDismissAreOptionalAndIndependentOfVisibilityAndPanelAliases() {
        val defaults = StudioShortcuts.Default
        assertTrue(defaults.keys(Command.GuideAssist).isEmpty())
        assertTrue(defaults.keys(Command.CloseGuidePanel).isEmpty())
        val bindings = "guide_assist\tF3\nguide_close_panel\tF4\ntool_drawing_guide\tF5\nguide_show\tF6"
        val restored = StudioShortcuts.decode(assertNotNull(defaults.merge(bindings)).encode())
        assertEquals(Command.GuideAssist, restored.owner("F3"))
        assertEquals(Command.CloseGuidePanel, restored.owner("F4"))
        assertEquals(Command.Guides, restored.owner("F5"))
        assertEquals(Command.GuideLines, restored.owner("F6"))
        assertNull(defaults.merge("guide_assist\tF4\nguide_close_panel\tF4"))
    }

    @Test fun bothGuideEntriesPreserveSupportedKeysAndRejectAmbiguousImports() {
        val defaults = StudioShortcuts.Default
        val both = "panel_drawing_guide\tF5\ntool_drawing_guide\tF6"
        val shortcuts = assertNotNull(defaults.merge(both))
        assertEquals(listOf("F5", "F6"), StudioShortcuts.decode(shortcuts.encode()).keys(Command.Guides))
        assertEquals(listOf("F5"), assertNotNull(defaults.merge("drawing_guides\tF5\ntool_drawing_guide\tF5")).keys(Command.Guides))
        assertNull(defaults.merge("$both\ndrawing_guides\tF7"))
        assertNull(defaults.merge("$both\nguide_show\tF5"))
        assertEquals(Command.Guides, assertNotNull(defaults.merge("tool_drawing_guide\tF6\npanel_drawing_guide")).owner("F6"))
    }

    @Test fun brushPresetsReplaceFrameKeysOnlyWhenTheChosenSchemeRequestsThem() {
        val defaults = StudioShortcuts.Default
        val photoshop = StudioShortcuts.preset(ShortcutPreset.PHOTOSHOP)
        val clip = StudioShortcuts.preset(ShortcutPreset.CLIP_STUDIO)
        assertEquals(Command.PreviousFrame, defaults.owner(","))
        assertEquals(Command.NextFrame, defaults.owner("."))
        assertEquals(InkAction.PreviousPreset, photoshop.owner(","))
        assertEquals(InkAction.NextPreset, photoshop.owner("."))
        assertTrue(photoshop.keys(Command.PreviousFrame).isEmpty())
        assertTrue(photoshop.keys(Command.NextFrame).isEmpty())
        assertEquals(InkAction.PreviousPreset, clip.owner("Shift+["))
        assertEquals(InkAction.NextPreset, clip.owner("Shift+]"))
        assertEquals(Command.PreviousFrame, clip.owner(","))
        assertEquals(Command.NextFrame, clip.owner("."))
        assertNull(defaults.merge("brush_next_preset\t."))
        assertEquals(InkAction.NextPreset, StudioShortcuts.decode(photoshop.encode()).owner("."))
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
