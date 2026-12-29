// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.CanvasEditAction
import com.reverie.paint.model.QuickAction
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class PaintingCanvasEditMenuSceneTest {
    private val copy = CanvasEditAction.Clipboard.COPY
    private val cut = CanvasEditAction.Clipboard.CUT
    private val paste = CanvasEditAction.Clipboard.PASTE
    private val undo = CanvasEditAction.Shortcut(QuickAction.UNDO)

    private class MenuScene(width: Int, content: @Composable () -> Unit) : AutoCloseable {
        private val state = StudioState().apply { appearance.speed = UiAnimationSpeed.OFF }
        val scene = ImageComposeScene(width, 740, coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state, painting = true) { content() }
        }
        private var frame = 0L

        fun render() {
            repeat(8) {
                Snapshot.sendApplyNotifications()
                scene.render(frame++ * 64_000_000L).close()
            }
        }

        fun text(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }

        fun find(id: StringResource, vararg args: Any): SemanticsNode? {
            val label = text(id, *args)
            fun visit(node: SemanticsNode): SemanticsNode? {
                val config = node.config
                if (config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
                    config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                ) return node
                return node.children.firstNotNullOfOrNull(::visit)
            }
            return scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
        }

        fun button(id: StringResource, vararg args: Any): SemanticsNode {
            val match = generateSequence(find(id, *args)) { it.parent }
                .firstOrNull { SemanticsActions.OnClick in it.config }
            return assertNotNull(match, text(id, *args))
        }

        fun click(id: StringResource, vararg args: Any) {
            val config = button(id, *args).config
            assertFalse(SemanticsProperties.Disabled in config)
            assertTrue(config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        fun verify(block: MenuScene.() -> Unit) = use {
            render()
            block()
        }

        override fun close() = scene.close()
    }

    @Test fun clipboardChecksPageNavigationAndActionDismissal() {
        val items = CanvasEditAction.available.take(7)
        var visible by mutableStateOf(true)
        var busy by mutableStateOf(true)
        val received = mutableListOf<CanvasEditAction>()
        MenuScene(840) {
            PaintingCanvasEditMenu(
                items, Offset(25f, 727f), capabilities = 1, busy = busy,
                clipboardAvailable = true, hasSelection = true,
                onAction = { received.add(it) }, onDismiss = { visible = false },
                onCustomize = { fail() }, visible = visible,
                clipboardHint = Res.string.canvas_edit_system_clipboard_hint,
            )
        }.verify {
            assertNotNull(find(Res.string.canvas_edit_loading))
            assertTrue(SemanticsProperties.Disabled in button(copy.titleRes).config)
            busy = false
            render()
            assertNotNull(find(Res.string.canvas_edit_selection_hint))
            assertNotNull(find(Res.string.canvas_edit_system_clipboard_hint))
            assertTrue(SemanticsProperties.Disabled in button(cut.titleRes).config)
            assertTrue(SemanticsProperties.Disabled in button(paste.titleRes).config)
            assertFalse(SemanticsProperties.Disabled in button(copy.titleRes).config)
            assertTrue(SemanticsProperties.Disabled in button(Res.string.canvas_edit_previous_page).config)
            click(Res.string.canvas_edit_next_page)
            assertNotNull(find(items.last().titleRes))
            assertNull(find(Res.string.canvas_edit_system_clipboard_hint))
            assertTrue(SemanticsProperties.Disabled in button(Res.string.canvas_edit_next_page).config)
            click(Res.string.canvas_edit_previous_page)
            click(copy.titleRes)
            assertFalse(visible)
            assertEquals(listOf<CanvasEditAction>(copy), received)
            assertNull(find(Res.string.canvas_edit_title))
        }
    }

    @Test fun emptyInputFallsBackToClipboardAndEscapeClosesThePopup() {
        var visible by mutableStateOf(true)
        MenuScene(350) {
            PaintingCanvasEditMenu(
                emptyList(), Offset.Unspecified, 0, false, false, false,
                onAction = { fail() }, onDismiss = { visible = false }, onCustomize = { fail() }, visible = visible,
            )
        }.verify {
            assertNotNull(find(Res.string.canvas_edit_unavailable))
            assertNotNull(find(Res.string.canvas_edit_clipboard_hint))
            assertNull(find(Res.string.canvas_edit_next_page))
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyUp))
            render()
            assertFalse(visible)
        }
    }

    @Test fun narrowEditorFiltersActionsAndOnlySavesTheFinalOrder() {
        var saved: List<CanvasEditAction>? = null
        var dismissed = false
        MenuScene(410) {
            PaintingCanvasEditMenuCustomizeDialog(
                actions = listOf(copy, paste), available = listOf(copy, paste, undo),
                onSave = { saved = it }, onDismiss = { dismissed = true },
            )
        }.verify {
            click(Res.string.canvas_edit_move_up, text(paste.titleRes))
            click(Res.string.canvas_edit_remove, text(copy.titleRes))
            val lastRemove = button(Res.string.canvas_edit_remove, text(paste.titleRes))
            assertTrue(SemanticsProperties.Disabled in lastRemove.config)
            click(Res.string.canvas_edit_available_tab, 2)
            assertNull(find(cut.titleRes))
            click(undo.titleRes)
            click(Res.string.canvas_edit_selected_tab, 2)
            click(Res.string.canvas_edit_move_down, text(paste.titleRes))
            assertNull(saved)
            assertFalse(dismissed)
            click(Res.string.canvas_edit_save)
            assertEquals(listOf<CanvasEditAction>(undo, paste), saved)
            assertTrue(dismissed)
        }
    }

    @Test fun restoringDefaultsIsAlsoDiscardedByCancel() {
        var dismissed = false
        MenuScene(800) {
            PaintingCanvasEditMenuCustomizeDialog(listOf(undo), { fail() }, { dismissed = true })
        }.verify {
            click(Res.string.quick_action_reset_default)
            assertNotNull(find(Res.string.canvas_edit_selected_tab, CanvasEditAction.defaults.size))
            click(Res.string.cancel)
            assertTrue(dismissed)
        }
    }
}
