// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.workspace.DockItem.*
import com.reverie.paint.model.workspace.RailFlow
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.test.*

class StudioQuickPanelsSceneTest {
    private class Panel(
        width: Int,
        height: Int,
        vararg labels: StringResource,
        content: @Composable () -> Unit,
    ) : AutoCloseable {
        private var time = 0L
        private val titles = mutableMapOf<StringResource, String>()
        private val scene = ImageComposeScene(width, height) {
            for (label in labels) titles[label] = stringResource(label)
            content()
        }

        init { render() }

        fun render() {
            repeat(2) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000
                scene.render(time).close()
            }
        }

        fun control(resource: StringResource) = control(titles.getValue(resource))

        fun control(label: String): SemanticsNode {
            val controls = mutableMapOf<String, SemanticsNode>()
            fun visit(node: SemanticsNode) {
                if (SemanticsActions.OnClick in node.config) {
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach {
                        controls.putIfAbsent(it.substringBefore("  ("), node)
                    }
                    node.config.getOrNull(SemanticsProperties.Text)?.forEach { controls.putIfAbsent(it.text, node) }
                }
                node.children.forEach(::visit)
            }
            scene.semanticsOwners.forEach { visit(it.rootSemanticsNode) }
            return assertNotNull(controls[label], "Missing $label among ${controls.keys}")
        }

        fun click(control: SemanticsNode) {
            assertFalse(SemanticsProperties.Disabled in control.config)
            assertTrue(control.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        override fun close() = scene.close()
    }

    private fun ready() = StudioState().apply {
        document = StudioDocument(
            400, 320, listOf(
                StudioLayer(5L, "Paper", visible = true, locked = true, opacity = 255),
                StudioLayer(7L, "Linework", visible = true, locked = false, opacity = 230),
            ),
            active = 1, canUndo = true, canRedo = false, modified = true,
        )
    }

    @Test fun shortcutsHonorAvailabilityInCompactAndLabelledLayouts() {
        for ((width, height) in listOf(266 to 202, 540 to 400)) {
            val state = ready()
            val commands = mutableListOf<Command>()
            Panel(width, height, Command.Undo.title, Command.Redo.title) {
                StudioQuickActions(state) { commands += it }
            }.use { panel ->
                panel.click(panel.control(Command.Undo.title))
                assertEquals(listOf(Command.Undo), commands)
                assertTrue(SemanticsProperties.Disabled in panel.control(Command.Redo.title).config)
                state.busy = true
                panel.render()
                assertTrue(SemanticsProperties.Disabled in panel.control(Command.Undo.title).config)
            }
        }
    }

    @Test fun quickBrushIsUsableAsBothStripsAndAsAnExpandedGrid() {
        for ((width, height) in listOf(48 to 310, 310 to 48, 320 to 380)) {
            val state = ready()
            val eraser = StudioTool.Eraser.title
            val pencil = BrushTip.Pencil.title
            Panel(width, height, eraser, pencil, Res.string.quick_open_brushes) {
                StudioQuickBrushes(state, RailFlow(height > width && width == 48, 1))
            }.use { panel ->
                panel.click(panel.control(eraser))
                assertEquals(StudioTool.Eraser, state.tool)
                panel.click(panel.control(pencil))
                assertEquals(StudioTool.Brush, state.tool)
                assertEquals(BrushTip.Pencil, state.tip)
                panel.click(panel.control(Res.string.quick_open_brushes))
                assertTrue(state.workspace.visible(BRUSH))
            }
        }
    }

    @Test fun lockedHiddenLibraryOpensTemporarilyWithoutChangingTheDockTree() {
        val state = ready()
        val locked = state.workspace.hide(BRUSH).copy(locked = true)
        state.workspace = locked
        Panel(320, 480, Res.string.quick_open_brushes, Res.string.layout_close) {
            StudioQuickBrushes(state, RailFlow(false, 1))
        }.use { panel ->
            panel.click(panel.control(Res.string.quick_open_brushes))
            assertSame(locked, state.workspace)
            panel.click(panel.control(Res.string.layout_close))
            assertSame(locked, state.workspace)
        }
    }

    @Test fun swatchesSwapPreviousInkAndActivateTheEyedropper() {
        val state = ready()
        val initial = state.color
        Panel(280, 360, Res.string.palette_swap, StudioTool.Picker.title) { StudioQuickColor(state) }.use { panel ->
            panel.click(panel.control("#152031"))
            assertEquals(Color(0xFF152031), state.color)
            assertEquals(initial, state.previousColor)
            panel.click(panel.control(Res.string.palette_swap))
            assertEquals(initial, state.color)
            panel.click(panel.control(StudioTool.Picker.title))
            assertEquals(StudioTool.Picker, state.tool)
        }
    }

    @Test fun layerButtonsAddressTheVisibleTopmostLayerAndEmitOnlyHostCallbacks() {
        val state = ready()
        val commands = mutableListOf<Command>()
        val edits = mutableListOf<LayerEdit>()
        val original = state.document
        Panel(212, 350, Res.string.layer_hidden, Res.string.layer_unlock, Res.string.alpha_lock, Command.AddLayer.title) {
            StudioQuickLayers(state, { commands += it }, { edits += it })
        }.use { panel ->
            panel.click(panel.control("Paper"))
            panel.click(panel.control(Res.string.layer_hidden))
            panel.click(panel.control(Res.string.layer_unlock))
            panel.click(panel.control(Res.string.alpha_lock))
            panel.click(panel.control(Command.AddLayer.title))
            assertEquals(listOf(Command.AddLayer), commands)
            assertEquals(
                listOf(LayerEdit.Select(0), LayerEdit.Show(1, false), LayerEdit.Lock(0, false), LayerEdit.AlphaLock(1, true)),
                edits,
            )
            assertSame(original, state.document)
        }
    }
}
