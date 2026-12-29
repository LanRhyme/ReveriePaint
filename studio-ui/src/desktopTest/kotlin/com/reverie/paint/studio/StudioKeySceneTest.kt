// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class StudioKeySceneTest {
    private fun press(key: Key, ctrl: Boolean = false, shift: Boolean = false) =
        KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl, isShiftPressed = shift)

    @Test fun onlyGrowAndShrinkRepeatAndIncompleteLassosKeepTheirOwnUndo() {
        val state = StudioState()
        state.shortcutBehavior = state.shortcutBehavior.copy(autoRepeat = true)
        val keyboard = state.keyboard
        for (action in listOf(
            Command.ExpandSelection, Command.ContractSelection, Command.SmoothSelection,
            Command.FeatherSelection, Command.UndoLassoPoint, Command.FinishLasso, Command.CancelLasso,
        )) {
            assertTrue(StudioShortcuts.Default.keys(action).isEmpty())
            assertTrue(keyboard.accept(Key.F8, action, 0L))
            assertFalse(keyboard.accept(Key.F8, action, 1L))
            val repeats = action == Command.ExpandSelection || action == Command.ContractSelection
            assertEquals(repeats, keyboard.accept(Key.F8, action, 500L))
            keyboard.release(Key.F8)
        }
        state.document = StudioDocument(64, 64, listOf(StudioLayer(1, "Ink", true, false, 255)), 0, false, false, false)
        state.shortcuts = StudioShortcuts.decode(
            "selection_lasso_undo\tF6\nselection_lasso_finish\tF7\nselection_lasso_cancel\tF8",
        )
        val draft = state.lasso
        val calls = mutableListOf<Command>()
        fun send(key: Key) {
            studioKey(state, press(key), false, { fail() }) { calls += it }
            studioKey(state, KeyEvent(key, KeyEventType.KeyUp), false, { fail() }) { calls += it }
        }
        send(Key.F6)
        send(Key.F7)
        send(Key.F8)
        assertTrue(calls.isEmpty())
        draft.addVertex(state.document, Offset(10f, 10f))
        draft.addVertex(state.document, Offset(20f, 10f))
        send(Key.F7)
        assertEquals(listOf(Command.FinishLasso), calls)
        calls.clear()
        send(Key.F6)
        draft.addVertex(state.document, Offset(20f, 20f))
        send(Key.F7)
        send(Key.F8)
        assertEquals(listOf(Command.UndoLassoPoint, Command.FinishLasso, Command.CancelLasso), calls)
    }

    @Test fun zoomShortcutTogglesBackWithoutChangingTheGradientMode() {
        val state = StudioState()
        state.tool = StudioTool.LinearGradient
        state.gradient = state.gradient.copy(kind = 3)
        fun send(event: KeyEvent) = studioKey(state, event, false, { fail() }, { fail() })
        assertTrue(send(press(Key.Z)))
        send(KeyEvent(Key.Z, KeyEventType.KeyUp))
        assertEquals(StudioTool.Zoom, state.tool)
        assertTrue(send(press(Key.Z)))
        send(KeyEvent(Key.Z, KeyEventType.KeyUp))
        assertEquals(StudioTool.LinearGradient, state.tool)
        assertEquals(3, state.gradient.kind)
        assertTrue(send(press(Key.Spacebar, ctrl = true)))
        assertTrue(state.handHeld)
        assertTrue(send(KeyEvent(Key.Spacebar, KeyEventType.KeyUp)))
        assertFalse(state.handHeld)
    }

    @Test fun textAndDrawingSuppressAcceleratorsButReleaseAndEscapeCannotGetStuck() {
        val state = StudioState()
        val executed = mutableListOf<Command>()
        var cancels = 0
        fun send(event: KeyEvent, drawing: Boolean = false) =
            studioKey(state, event, drawing, { cancels++ }, executed::add)

        assertTrue(send(press(Key.Spacebar)))
        assertTrue(state.handHeld)
        state.editingText = true
        assertFalse(send(press(Key.E)))
        assertFalse(send(press(Key.Z, ctrl = true)))
        assertTrue(send(KeyEvent(Key.Spacebar, KeyEventType.KeyUp)))
        assertFalse(state.handHeld)
        state.editingText = false
        assertFalse(send(press(Key.E), drawing = true))
        assertTrue(send(press(Key.Escape), drawing = true))
        assertEquals(1, cancels)
        assertEquals(StudioTool.Brush, state.tool)
        assertTrue(executed.isEmpty())
        assertTrue(send(press(Key.Z, ctrl = true)))
        assertTrue(send(press(Key.Y, ctrl = true)))
        assertTrue(send(press(Key.Z, ctrl = true, shift = true)))
        assertEquals(listOf(Command.Undo, Command.Redo, Command.Redo), executed)
        state.shortcuts = state.shortcuts.assign(StudioTool.Eraser, 0, "Shift+V")
        assertFalse(send(press(Key.E)))
        assertTrue(send(press(Key.V, shift = true)))
        assertEquals(StudioTool.Eraser, state.tool)
        assertEquals("Ctrl+=", press(Key.NumPadAdd, ctrl = true).studioChord())
        assertEquals("Ctrl+=", press(Key.Equals, ctrl = true, shift = true).studioChord())
    }

    @Test fun recordShortcutConfirmConflictAndApplyThroughTheComposeFocusPath() {
        var saved: StudioShortcuts? = null
        var transfer = ""
        var apply = ""
        var reserved = ""
        val scene = ImageComposeScene(520, 410) {
            transfer = stringResource(Res.string.keys_move)
            apply = stringResource(Res.string.keys_apply)
            reserved = stringResource(Res.string.shortcut_modifier_reserved)
            Column(Modifier.fillMaxSize()) {
                ShortcutEditor(StudioShortcuts.Default, { fail("Unexpected dismiss") }) { saved = it }
            }
        }
        var time = 0L
        fun render() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000
                scene.render(time).close()
            }
        }
        fun labelNode(label: String): SemanticsNode {
            fun find(node: SemanticsNode): SemanticsNode? {
                val text = node.config.getOrNull(SemanticsProperties.Text)
                if (text?.any { it.text == label } == true) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, label)
        }
        fun click(label: String) {
            val node = generateSequence(labelNode(label)) { it.parent }.first { SemanticsActions.OnClick in it.config }
            assertTrue(node.boundsInRoot.center.y in 0f..410f)
            assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }
        try {
            render()
            click("B")
            assertTrue(scene.sendKeyEvent(press(Key.R)))
            render()
            labelNode(reserved)
            assertTrue(scene.sendKeyEvent(press(Key.Escape)))
            render()
            click("B")
            assertTrue(scene.sendKeyEvent(press(Key.E)))
            render()
            assertNull(saved)
            click(transfer)
            assertNull(saved)
            click(apply)
            val result = assertNotNull(saved)
            assertEquals(StudioTool.Brush, result.owner("E"))
            assertTrue(result.keys(StudioTool.Eraser).isEmpty())
            assertNull(result.owner("B"))
        } finally {
            scene.close()
        }
    }
}
