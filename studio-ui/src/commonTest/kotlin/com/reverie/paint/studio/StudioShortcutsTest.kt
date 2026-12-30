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

    @Test fun olderCtrlHBindingWinsWithoutLosingOtherKeysOrHidingExplicitConflicts() {
        val legacy = "undo\tCtrl+H\nredo\tF7"
        val restored = assertNotNull(StudioShortcuts.decodeOrNull(legacy))
        assertTrue(restored.keys(Command.ToggleLayerVisibility).isEmpty())
        val saved = assertNotNull(StudioShortcuts.decodeOrNull(restored.encode()))
        assertEquals(Command.Undo, saved.owner("Ctrl+H"))
        assertEquals(Command.Redo, saved.owner("F7"))
        assertTrue(saved.keys(Command.ToggleLayerVisibility).isEmpty())
        assertNull(StudioShortcuts.decodeOrNull("$legacy\nlayer_toggle_vis\tCtrl+H"))
        val moved = assertNotNull(StudioShortcuts.decodeOrNull("$legacy\nlayer_toggle_vis\tF6"))
        assertEquals(Command.ToggleLayerVisibility, moved.owner("F6"))
        assertEquals(Command.Undo, moved.owner("Ctrl+H"))
    }

    @Test fun drawingAndSelectionCommandsFollowTheSharedAndroidDefaults() {
        val defaults = StudioShortcuts.Default
        assertEquals(StudioTool.Fill, defaults.owner("G"))
        assertEquals(StudioTool.LinearGradient, defaults.owner("Shift+G"))
        assertEquals(StudioTool.Select, defaults.owner("M"))
        assertEquals(StudioTool.MagicWand, defaults.owner("W"))
        assertEquals(StudioTool.Lasso, defaults.owner("L"))
        assertEquals(Command.Crop, defaults.owner("C"))
        assertEquals(Command.Mirror, defaults.owner("Shift+H"))
        assertEquals(listOf("V", "Ctrl+T"), defaults.keys(Command.Transform))
        val photoshop = StudioShortcuts.preset(com.reverie.paint.model.ShortcutPreset.PHOTOSHOP)
        assertEquals(StudioTool.LinearGradient, photoshop.owner("G"))
    }

    @Test fun selectLayerCanvasAndSaveKeepDistinctAndroidShortcutIds() {
        val defaults = StudioShortcuts.Default
        assertEquals(Command.SelectAll, defaults.owner("Ctrl+A"))
        val extra = listOf(Command.SelectAllCanvas, Command.LayerToSelection, Command.SaveSelection)
        assertTrue(extra.all { defaults.keys(it).isEmpty() })
        val text = "select_all_canvas\tF6\nlayer_to_selection\tF7\nselection_save\tF8"
        val restored = StudioShortcuts.decode(StudioShortcuts.decode(text).encode())
        assertEquals(Command.SelectAll, restored.owner("Ctrl+A"))
        extra.forEachIndexed { idx, action -> assertEquals(action, restored.owner("F${idx + 6}")) }
    }

    @Test fun existingCustomKeysKeepPriorityAndOldDesktopIdsRoundTripToTheAndroidNames() {
        val old = "tool_liquify\tW\ntool_move\tV\ncanvas_crop\tShift+C\ntool_linear_gradient\tF\nflip_canvas_v\tShift+M"
        val restored = StudioShortcuts.decode(old)
        assertEquals(StudioTool.Liquify, restored.owner("W"))
        assertEquals(StudioTool.Move, restored.owner("V"))
        assertEquals(listOf("Ctrl+T"), restored.keys(Command.Transform))
        assertEquals(Command.Crop, restored.owner("Shift+C"))
        assertEquals(Command.FlipVertical, restored.owner("Shift+M"))
        assertEquals(StudioTool.LinearGradient, restored.owner("F"))
        assertTrue(restored.keys(StudioTool.MagicWand).isEmpty())
        val saved = restored.encode()
        assertTrue("tool_gradient\tF" in saved)
        assertTrue("tool_crop\tShift+C" in saved)
        assertEquals(saved, StudioShortcuts.decode(saved).encode())
    }

    @Test fun flowShortcutsRoundTripWithTheMobileIdsAndLeaveOpacityAlone() {
        val state = StudioState()
        assertTrue(StudioShortcuts.Default.keys(InkAction.IncreaseFlow).isEmpty())
        val custom = assertNotNull(StudioShortcuts.Default.merge("brush_flow_inc\tF5\nbrush_flow_dec\tF6"))
        val saved = StudioShortcuts.decode(custom.encode())
        val inc = assertNotNull(saved.owner("F5"))
        val dec = assertNotNull(saved.owner("F6"))
        assertEquals(InkAction.IncreaseFlow, inc)
        assertEquals(InkAction.DecreaseFlow, dec)
        state.opacity = .4f
        state.brushFlow = .35f
        state.activate(inc) { fail() }
        assertEquals(.45f, state.brushFlow, .0001f)
        assertTrue(state.toolPreview.flow)
        repeat(10) { state.activate(dec) { fail() } }
        assertEquals(.01f, state.brushFlow)
        repeat(11) { state.activate(inc) { fail() } }
        assertEquals(1f, state.brushFlow)
        assertEquals(.4f, state.opacity)
    }

    @Test fun brushControlsUseMobileIdsAndDoNotOverrideExistingCustomBindings() {
        val defaults = StudioShortcuts.Default
        assertEquals(InkAction.DecreaseOpacity, defaults.owner("Ctrl+["))
        assertEquals(InkAction.IncreaseOpacity, defaults.owner("Ctrl+]"))
        assertEquals(InkAction.ToggleEraser, defaults.owner("PageDown"))
        val legacy = StudioShortcuts.decode("undo\tCtrl+[\nredo\tCtrl+]\ntool_brush\tPageDown")
        assertEquals(Command.Undo, legacy.owner("Ctrl+["))
        assertEquals(Command.Redo, legacy.owner("Ctrl+]"))
        assertEquals(StudioTool.Brush, legacy.owner("PageDown"))
        assertTrue(legacy.keys(InkAction.DecreaseOpacity).isEmpty())
        val saved = StudioShortcuts.decode(legacy.encode())
        assertEquals(legacy.encode(), saved.encode())
        val custom = assertNotNull(defaults.merge("brush_opacity_inc\tF5\ntoggle_eraser\tF6"))
        assertEquals(InkAction.IncreaseOpacity, custom.owner("F5"))
        assertNull(custom.owner("Ctrl+]"))
        assertEquals(InkAction.ToggleEraser, custom.owner("F6"))
        assertNull(custom.owner("PageDown"))
        val oneHand = StudioShortcuts.preset(com.reverie.paint.model.ShortcutPreset.ONE_HAND)
        assertNull(oneHand.owner("Ctrl+["))
    }

    @Test fun colorShortcutsMatchAndroidAndExistingOverridesTakePriorityOverNewDefaults() {
        assertEquals(InkAction.Swap, StudioShortcuts.Default.owner("X"))
        assertEquals(InkAction.ResetColors, StudioShortcuts.Default.owner("D"))
        val old = StudioShortcuts.decode("tool_brush\tD")
        assertEquals(StudioTool.Brush, old.owner("D"))
        assertTrue(old.keys(InkAction.ResetColors).isEmpty())
        val custom = StudioShortcuts.decode("reset_colors\tF6")
        assertNull(custom.owner("D"))
        assertEquals(InkAction.ResetColors, StudioShortcuts.decode(custom.encode()).owner("F6"))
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
