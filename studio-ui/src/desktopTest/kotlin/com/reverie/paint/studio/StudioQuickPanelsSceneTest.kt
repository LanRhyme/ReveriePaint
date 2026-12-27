// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.workspace.DockItem.*
import com.reverie.paint.model.workspace.RailFlow
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoIconButton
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

        fun scrollTo(index: Int) {
            fun find(node: SemanticsNode): SemanticsNode? {
                if (SemanticsActions.ScrollToIndex in node.config) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            val list = assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) })
            assertTrue(list.config[SemanticsActions.ScrollToIndex].action?.invoke(index) == true)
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

    @Test fun anEmptyEditableGridCanPopulateAndScrollWithoutMovingItsHeader() {
        var count by mutableIntStateOf(0)
        var chosen = -1
        Panel(260, 170) {
            DockQuickGrid(count, 38.dp, header = {
                RevoIconButton("edit $count", { count = 120 }, size = 28.dp) { _, _ -> }
            }) { index ->
                RevoIconButton("item $index", { chosen = index }, size = 38.dp) { _, _ -> }
            }
        }.use { panel ->
            val edit = panel.control("edit 0")
            val bounds = edit.boundsInRoot
            assertEquals(6f, bounds.top)
            panel.click(edit)
            val first = panel.control("item 0").boundsInRoot
            assertEquals(bounds.bottom + 4f, first.top)
            assertEquals(first.right + 4f, panel.control("item 1").boundsInRoot.left)
            panel.scrollTo(119)
            panel.click(panel.control("item 119"))
            assertEquals(119, chosen)
            assertEquals(bounds, panel.control("edit 120").boundsInRoot)
        }
    }

    @Test fun scrollingLongBrushStripsKeepsBothManagementButtonsPinned() {
        for (vertical in listOf(true, false)) {
            val clicks = mutableListOf<Int>()
            Panel(if (vertical) 48 else 220, if (vertical) 220 else 48) {
                DockBrushStrip(
                    vertical, count = 100,
                    library = { RevoIconButton("open", { clicks += -1 }, size = 38.dp) { _, _ -> } },
                    manage = { RevoIconButton("edit", { clicks += -2 }, size = 34.dp) { _, _ -> } },
                ) { index ->
                    RevoIconButton("brush $index", { clicks += index }, size = 34.dp) { _, _ -> }
                }
            }.use { panel ->
                val start = panel.control("open").boundsInRoot
                val end = panel.control("edit").boundsInRoot
                val first = panel.control("brush 0").boundsInRoot
                val next = panel.control("brush 1").boundsInRoot
                assertEquals(3f, if (vertical) next.top - first.bottom else next.left - first.right)
                panel.scrollTo(99)
                panel.click(panel.control("brush 99"))
                assertEquals(start, panel.control("open").boundsInRoot)
                assertEquals(end, panel.control("edit").boundsInRoot)
                panel.click(panel.control("open"))
                panel.click(panel.control("edit"))
                assertEquals(listOf(99, -1, -2), clicks)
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

    @Test fun quickLayerMenuTargetsTheActiveLayerAndCreatesANamedEmptyGroup() {
        val state = ready()
        val edits = mutableListOf<LayerEdit>()
        val more = Res.string.layer_more_types
        val clip = Res.string.layer_op_clip
        val inherit = Res.string.layer_op_alpha_inherit
        val group = Res.string.layer_add_group
        val details = Res.string.layer_settings_title
        Panel(280, 480, more, clip, inherit, group, details, Res.string.common_back) {
            StudioQuickLayers(state, {}, edits::add)
        }.use { panel ->
            for (item in listOf(clip, inherit, group, details)) {
                panel.click(panel.control(more))
                panel.click(panel.control(item))
                repeat(12) { panel.render() }
            }
            panel.click(panel.control(Res.string.common_back))
            panel.control(more)
            assertEquals(LayerEdit.Node(1, NodeAction.SetAlpha, LayerAlpha.Clip.code), edits[0])
            assertEquals(LayerEdit.Node(1, NodeAction.SetAlpha, LayerAlpha.Inherit.code), edits[1])
            val command = assertIs<LayerEdit.Branches>(edits[2])
            assertEquals(NodeAction.Group, command.action)
            assertTrue(command.name.isNotBlank())
            assertTrue(command.indices.isEmpty())
            assertEquals(3, edits.size)
        }
    }

    @Test fun quickLayersProtectsPaperButAllowsTogglingItsVisibility() {
        val state = ready()
        val paper = state.document.layers.first().copy(isBackground = true)
        state.document = state.document.copy(layers = listOf(paper), active = 0)
        val edits = mutableListOf<LayerEdit>()
        Panel(280, 350, Res.string.layer_hidden, Res.string.layer_unlock, Res.string.alpha_lock) {
            StudioQuickLayers(state, {}, edits::add)
        }.use { panel ->
            assertTrue(SemanticsProperties.Disabled in panel.control(Res.string.layer_unlock).config)
            assertTrue(SemanticsProperties.Disabled in panel.control(Res.string.alpha_lock).config)
            panel.click(panel.control(Res.string.layer_hidden))
            assertEquals(listOf<LayerEdit>(LayerEdit.Show(0, false)), edits)
        }
    }

    @Test fun layerButtonsAddressTheVisibleTopmostLayerAndEmitOnlyHostCallbacks() {
        val state = ready()
        val commands = mutableListOf<Command>()
        val edits = mutableListOf<LayerEdit>()
        val original = state.document
        Panel(212, 350, Res.string.layer_hidden, Res.string.layer_unlock,
            Res.string.alpha_lock, Command.AddLayer.title) {
            StudioQuickLayers(state, { commands += it }, { edits += it })
        }.use { panel ->
            panel.click(panel.control("Paper"))
            panel.click(panel.control(Res.string.layer_hidden))
            panel.click(panel.control(Res.string.layer_unlock))
            panel.click(panel.control(Res.string.alpha_lock))
            panel.click(panel.control(Command.AddLayer.title))
            assertEquals(listOf(Command.AddLayer), commands)
            assertEquals(
                listOf(LayerEdit.Select(0), LayerEdit.Show(1, false),
                    LayerEdit.Lock(0, false), LayerEdit.AlphaLock(1, true)),
                edits,
            )
            assertSame(original, state.document)
        }
    }
}
