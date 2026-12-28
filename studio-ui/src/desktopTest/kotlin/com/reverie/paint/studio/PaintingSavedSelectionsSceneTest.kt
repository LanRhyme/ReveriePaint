// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.*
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
        var hasSelection by mutableStateOf(false)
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
                    items = items, hasSelection = hasSelection, onSave = { saves++ },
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

    @Test fun emptyHistoryKeepsTheCloseButtonAndWaitsForASelectionBeforeSaving() {
        Panel(width = 225).use { panel ->
            panel.render()
            panel.click(Res.string.selection_save_current)
            assertEquals(0, panel.saves)
            panel.hasSelection = true
            panel.render()
            panel.click(Res.string.selection_save_current)
            panel.click(Res.string.common_close)
            assertEquals(1, panel.saves)
            assertEquals(1, panel.dismissals)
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
            assertTrue(panel.updates.isEmpty())
            panel.hasSelection = true
            panel.render()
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
