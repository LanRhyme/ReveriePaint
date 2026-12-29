// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class PaintingSavedSelectionsSceneTest {
    @Test fun selectionLayerNamesUseTheInsertedIndexAndNotTheAndroidFormatToken() = runBlocking {
        val name = getString(Res.string.layer_default_selection, 17)
        assertTrue("17" in name)
        assertFalse('%' in name)
    }

    @Test fun selectionMessagesUseTheSharedCanvasNotice() {
        val actions = StudioActions()
        actions.emptySelection()
        assertEquals(Res.string.toast_selection_empty_pixels, actions.message)
        assertEquals(Res.drawable.ic_lasso, actions.icon)
        actions.copyOverlaps()
        assertEquals(Res.string.toast_transform_copy_overlaps, actions.message)
        assertEquals(Res.drawable.ic_copy, actions.icon)
    }

    private class Panel(width: Int = 540) : AutoCloseable {
        var items by mutableStateOf<List<PaintingSavedSelection>>(emptyList())
        var saves = 0
        var dismissals = 0
        var guarded = false
        val loads = mutableListOf<Pair<String, Int>>()
        val renames = mutableListOf<Pair<String, String>>()
        val updates = mutableListOf<String>()
        val deletes = mutableListOf<String>()
        private var time = 1000L
        private val scene = ImageComposeScene(width, 540, coroutineContext = Dispatchers.Unconfined) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                PaintingSavedSelectionsPopup(
                    items = items, onSave = { saves++ },
                    onLoad = { id, mode -> loads += id to mode },
                    onRename = { id, name -> renames += id to name },
                    onUpdate = { updates += it }, onDelete = { deletes += it }, onDismiss = { dismissals++ },
                    textInputGuard = {
                        DisposableEffect(Unit) {
                            guarded = true
                            onDispose { guarded = false }
                        }
                    },
                )
            }
        }

        fun render() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000).close()
            }
        }

        private fun control(label: String, matches: (SemanticsConfiguration) -> Boolean): SemanticsNode {
            fun find(node: SemanticsNode): SemanticsNode? =
                if (matches(node.config)) node else node.children.firstNotNullOfOrNull(::find)
            return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, label)
        }

        fun click(label: StringResource, vararg args: Any) = click(runBlocking { getString(label, *args) })

        fun click(value: String) {
            val node = control(value) {
                it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == value } == true ||
                    it.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true
            }
            val point = node.boundsInRoot.center
            for (type in listOf(PointerEventType.Press, PointerEventType.Release)) {
                scene.sendPointerEvent(
                    type, point, type = PointerType.Mouse, timeMillis = time,
                    buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press),
                    button = PointerButton.Primary,
                )
                render()
            }
        }

        fun type(value: String) {
            val field = control(value) { SemanticsActions.SetText in it }
            assertTrue(field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(value)) == true)
            render()
        }

        override fun close() = scene.close()
    }

    @Test fun emptyHistoryForwardsSaveRequestsAndKeepsTheCloseButton() {
        Panel(width = 225).use { panel ->
            panel.render()
            panel.click(Res.string.selection_save_current)
            panel.click(Res.string.common_close)
            assertEquals(1, panel.saves)
            assertEquals(1, panel.dismissals)
        }
    }

    @Test fun savedSelectionRowTakesPriorityWhereItOverlapsTheUndoSlider() {
        val state = StudioState()
        val edits = mutableListOf<SavedSelectionEdit>()
        val targets = mutableListOf<Int>()
        val row = PaintingSavedSelection("a", "First", null)
        state.savedSelections.publish(listOf(row), reset = true)
        state.savedSelections.open = true
        state.history.scrubTo = { targets.add(it) }
        state.history.session.requestShow()
        state.history.session.align(1, 5, 0L)
        val window = object : WindowInfo { override val isWindowFocused = true }
        PaintingPanelSceneTest.Panel(360, 540) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                CompositionLocalProvider(LocalWindowInfo provides window) {
                    Box(Modifier.fillMaxSize()) {
                        SavedSelectionHud(state, edits::add) { fail() }
                        StudioHistoryHud(state)
                    }
                }
            }
        }.use { panel ->
            val label = runBlocking { getString(Res.string.undo_bar_a11y) }
            val slider = panel.control {
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
            }.boundsInRoot
            val overlap = slider.intersect(panel.text(row.name).boundsInRoot)
            assertFalse(overlap.isEmpty)
            val point = overlap.center
            panel.click(point.x, point.y)
            assertEquals(listOf<SavedSelectionEdit>(SavedSelectionEdit.Load(row.id, 0)), edits)
            assertTrue(targets.isEmpty())

            state.savedSelections.open = false
            panel.settleDialog()
            panel.click(point.x, point.y)
            assertTrue(targets.isNotEmpty())
        }
    }

    @Test fun missingSelectionExplainsSaveOverwriteAndClipboardActionsWithoutDispatchingEdits() {
        val state = StudioState().apply {
            tool = StudioTool.Select
            document = StudioDocument(
                640, 420, listOf(StudioLayer(1L, "Ink", true, false, 255)),
                active = 0, canUndo = false, canRedo = false, modified = false,
            )
        }
        val saved = state.savedSelections
        val row = PaintingSavedSelection("a", "First", null)
        saved.publish(listOf(row), reset = true)
        val edits = mutableListOf<SavedSelectionEdit>()
        val commands = mutableListOf<Command>()
        val prompt = runBlocking { getString(Res.string.toast_selection_required) }
        val menu = runBlocking { getString(Res.string.selection_item_actions, row.name) }
        PaintingPanelSceneTest.Panel(1024, 640) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                CompositionLocalProvider(LocalToolPopupCount provides state.toolPopupCount) {
                    Box(Modifier.fillMaxSize()) {
                        StudioSelectionPanel(state, commands::add, null, savedEnabled = true)
                        SavedSelectionHud(state, edits::add) { fail() }
                    }
                }
            }
        }.use { panel ->
            // The toolbar text and popup icon both read "Save Selection" in English.
            val title = runBlocking { getString(Res.string.selection_history_title) }
            val saveIcon = runBlocking { getString(Res.string.selection_save_current) }
            fun save() {
                fun icon(node: SemanticsNode): SemanticsNode? {
                    val names = node.config.getOrNull(SemanticsProperties.ContentDescription)
                    if (names?.contains(saveIcon) == true) return node
                    return node.children.firstNotNullOfOrNull(::icon)
                }
                val header = assertNotNull(panel.text(title).parent)
                val point = assertNotNull(icon(header)).boundsInRoot.center
                panel.click(point.x, point.y)
            }
            fun openMenu() {
                val point = panel.control {
                    it.getOrNull(SemanticsProperties.ContentDescription)?.contains(menu) == true
                }.boundsInRoot.center
                panel.click(point.x, point.y)
                assertTrue(state.toolPopupOpen)
            }
            fun overwrite() {
                openMenu()
                panel.click(Res.string.selection_op_overwrite)
                assertFalse(state.toolPopupOpen)
            }
            panel.click(Res.string.selection_bottom_action_save)
            assertTrue(saved.open)
            panel.settleDialog()
            save()
            assertEquals(1L, saved.serial)
            panel.settleDialog()
            panel.text(prompt)
            overwrite()
            assertEquals(2L, saved.serial)
            assertTrue(saved.open)
            openMenu()
            panel.click(Res.string.selection_op_rename)
            panel.settleDialog()
            assertTrue(state.toolPopupOpen)
            panel.click(Res.string.common_cancel)
            panel.settleDialog()
            assertFalse(state.toolPopupOpen)
            assertTrue(saved.open)
            panel.click(Res.string.common_close)
            for (action in listOf(
                Res.string.selection_copy_new, Res.string.selection_copy_cur,
                Res.string.selection_cut_new, Res.string.selection_cut_cur,
            )) {
                panel.click(Res.string.selection_copy_cut)
                assertTrue(state.toolPopupOpen)
                panel.click(action)
                assertFalse(state.toolPopupOpen)
            }
            assertEquals(6L, saved.serial)
            panel.text(prompt)
            assertTrue(edits.isEmpty())
            assertTrue(commands.isEmpty())
            state.document = state.document.copy(selection = CanvasArea(2, 3, 10, 10))
            panel.settleDialog()
            panel.click(Res.string.selection_copy_cut)
            panel.click(Res.string.selection_copy_cur)
            assertEquals(listOf(Command.CopySelectionHere), commands)
            panel.click(Res.string.selection_bottom_action_save)
            save()
            overwrite()
            assertIs<SavedSelectionEdit.Save>(edits.first())
            assertEquals(SavedSelectionEdit.Update("a"), edits.last())
            assertEquals(2, edits.size)
            assertEquals(6L, saved.serial)
        }
    }

    @Test fun rowsAndMenusRouteAllFourLoadModesOverwriteAndDeleteById() {
        Panel().use { panel ->
            val a = PaintingSavedSelection("a", "First", null)
            val b = PaintingSavedSelection("b", "Second", ImageBitmap(64, 64))
            panel.items = listOf(a, b)
            panel.render()
            panel.click(b.name)
            val modes = listOf(
                Res.string.selection_op_add, Res.string.selection_op_subtract, Res.string.selection_op_intersect,
            )
            for (label in modes) {
                panel.click(Res.string.selection_item_actions, b.name)
                panel.click(label)
            }
            assertEquals((0..3).map { "b" to it }, panel.loads)
            panel.click(Res.string.selection_item_actions, b.name)
            panel.click(Res.string.selection_op_overwrite)
            assertEquals(listOf("b"), panel.updates)
            panel.click(Res.string.selection_item_actions, a.name)
            panel.click(Res.string.common_delete)
            assertEquals(listOf("a"), panel.deletes)
        }
    }

    @Test fun renameFollowsTheIdAcrossReorderingAndClosesWhenTheTargetDisappears() {
        Panel().use { panel ->
            val a = PaintingSavedSelection("a", "First", null)
            val b = PaintingSavedSelection("b", "Second", null)
            panel.items = listOf(a, b)
            panel.render()
            panel.click(Res.string.selection_item_actions, b.name)
            panel.click(Res.string.selection_op_rename)
            assertTrue(panel.guarded)
            panel.type("  ")
            panel.click(Res.string.common_confirm)
            assertTrue(panel.renames.isEmpty())
            panel.type("  New name  ")
            panel.items = listOf(b, a)
            panel.render()
            panel.click(Res.string.common_confirm)
            assertEquals(listOf("b" to "New name"), panel.renames)
            assertFalse(panel.guarded)
            // Advance the platform Dialog's exit before tapping through to the underlying panel.
            repeat(5) { panel.render() }
            panel.click(Res.string.selection_item_actions, a.name)
            panel.click(Res.string.selection_op_rename)
            assertTrue(panel.guarded)
            panel.items = listOf(b)
            panel.render()
            assertFalse(panel.guarded)
            assertEquals(1, panel.renames.size)
        }
    }
}
