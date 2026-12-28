// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.DragAction
import com.reverie.paint.model.DragKey
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioShortcutDragSceneTest {
    private val state = StudioState()
    private var dismissed = false
    private fun dialog() = Panel(660, 860) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) { ShortcutsDialog(state) { dismissed = true } }
    }.also { it.settleDialog() }

    private fun label(id: StringResource) = runBlocking { getString(id) }

    private fun Panel.chip(id: StringResource) {
        val point = text(label(id) + " ▾").boundsInRoot.center
        click(point.x, point.y)
        settleDialog()
    }

    private fun Panel.scrollToOptions() {
        val column = control { SemanticsProperties.VerticalScrollAxisRange in it }
        assertTrue(column.config[SemanticsActions.ScrollBy].action?.invoke(0f, 5000f) == true)
        settleBrushTab()
    }

    @Test fun cancelDiscardsDragAndGlobalOptionChanges() {
        val before = state.shortcutBehavior
        dialog().use { panel ->
            panel.click(Res.string.shortcut_mod_tab)
            panel.chip(Res.string.tool_pan)
            panel.click(Res.string.shortcut_drag_off)
            panel.settleDialog()
            panel.text(label(Res.string.shortcut_drag_off) + " ▾")
            panel.scrollToOptions()
            panel.click(Res.string.shortcut_auto_repeat)
            panel.click(Res.string.cancel)
        }
        assertTrue(dismissed)
        assertEquals(before, state.shortcutBehavior)
        assertTrue(state.shortcutDrags.isEmpty())
    }

    @Test fun toolCanInheritAgainAndResetOnlyClearsThatScope() {
        val brush = DragKey.SPACE.slot("brush")
        val eraser = DragKey.Q.slot("eraser")
        state.shortcutDrags = mapOf(brush to DragAction.OFF, eraser to DragAction.PICK)
        val before = state.shortcutBehavior
        dialog().use { panel ->
            panel.click(Res.string.shortcut_mod_tab)
            panel.chip(Res.string.tool_pan)
            panel.click(Res.string.shortcut_drag_rotate)
            panel.settleDialog()
            panel.click(Res.string.tool_brush)
            panel.text(label(Res.string.shortcut_drag_rotate))
            panel.chip(Res.string.shortcut_drag_off)
            panel.click(Res.string.shortcut_drag_inherit)
            panel.settleDialog()
            panel.click(Res.string.tool_eraser)
            panel.scrollToOptions()
            panel.click(Res.string.shortcut_auto_repeat)
            panel.click(Res.string.settings_shortcut_reset)
            assertEquals(before, state.shortcutBehavior)
            assertEquals(DragAction.OFF, state.shortcutDrags[brush])
            assertEquals(DragAction.PICK, state.shortcutDrags[eraser])
            panel.click(Res.string.keys_apply)
        }
        assertTrue(dismissed)
        assertEquals(mapOf(DragKey.SPACE.slot("global") to DragAction.ROTATE), state.shortcutDrags)
        assertEquals(before.copy(autoRepeat = !before.autoRepeat), state.shortcutBehavior)
    }

    @Test fun disablingGlobalDragDoesNotReleaseAKeyWithAnExplicitToolOverride() {
        val key = DragKey.R
        val disabled = mapOf(key.slot("global") to DragAction.OFF)
        assertFalse(key.activeInAnyScope(disabled))
        assertTrue(key.activeInAnyScope(disabled + (key.slot("brush") to DragAction.PICK)))
        assertTrue(key.activeInAnyScope(disabled + (key.slot("eraser") to DragAction.SIZE)))
    }

    @Test fun ordinaryBindingShowsConflictAndOnlyAllowsDisablingTheDrag() {
        state.shortcuts = state.shortcuts.assign(StudioTool.Rectangle, 0, "R", transfer = true)
        val warning = runBlocking { getString(Res.string.shortcut_drag_conflict, "R") }
        dialog().use { panel ->
            panel.click(Res.string.shortcut_mod_tab)
            panel.text(warning)
            panel.chip(Res.string.shortcut_drag_rotate)
            val action = panel.text(label(Res.string.tool_pan))
            assertTrue(generateSequence(action) { it.parent }.any { SemanticsProperties.Disabled in it.config })
            panel.click(Res.string.shortcut_drag_off)
            panel.settleDialog()
            panel.click(Res.string.keys_apply)
        }
        assertEquals(mapOf(DragKey.R.slot("global") to DragAction.OFF), state.shortcutDrags)
        assertEquals(StudioTool.Rectangle, state.shortcuts.owner("R"))
    }

    @Test fun lookupFindsHoldOnlyCombinationsAndReportsTheActiveToolsOverride() {
        for (ctrl in listOf(false, true)) {
            val alt = KeyEvent(Key.AltLeft, KeyEventType.KeyUp, isCtrlPressed = ctrl)
            val space = KeyEvent(Key.Spacebar, KeyEventType.KeyDown, isCtrlPressed = ctrl)
            assertEquals(if (ctrl) DragKey.SIZE.key else DragKey.ALT.key, alt.lookupChord())
            assertEquals(if (ctrl) DragKey.ZOOM.key else DragKey.SPACE.key, space.lookupChord())
        }
        state.tool = StudioTool.Eraser
        state.shortcutDrags = mapOf(DragKey.SIZE.slot("eraser") to DragAction.PAN)
        dialog().use { panel ->
            panel.type("Ctrl+Alt")
            panel.settleDialog()
            val source = panel.text(label(Res.string.shortcut_mod_tab) + " · " + label(Res.string.tool_pan))
            val point = source.boundsInRoot.center
            panel.click(point.x, point.y)
            panel.text(label(Res.string.shortcut_drag_title))
        }
    }
}
