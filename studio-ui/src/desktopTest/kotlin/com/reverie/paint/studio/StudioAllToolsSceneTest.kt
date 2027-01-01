// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.reverie.paint.document.LayerNode
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.model.CustomToolIcon
import com.reverie.paint.model.ToolIconPack
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.workspace.RailFlow
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioAllToolsSceneTest {
    private class IconHost : StudioToolIcons {
        override var icons by mutableStateOf(StudioToolIconSet())
        val image = ImageBitmap(128, 128).also { bitmap ->
            Canvas(bitmap).drawRect(0f, 0f, 128f, 128f, Paint().apply { color = Color.Red })
        }
        var writes = 0
        var refuse = false
        var cancel = false
        var corrupt = false
        override fun normalize(text: String, clusters: Int) = text.trim().take(clusters)

        override fun chooseImage(title: String, state: PaintingIconImport<ImageBitmap>) {
            if (!cancel) state.read { image }
        }

        override fun choosePack(
            title: String, pack: ToolIconPack, state: PaintingIconImport<ToolIconPack.Preview<ImageBitmap>>,
        ) {
            if (cancel) return
            state.read {
                if (corrupt) throw ToolIconPack.TooLarge()
                ToolIconPack.Preview(
                    listOf(ToolIconPack.Match("brush", "sample/brush.png", image)),
                    listOf(ToolIconPack.Skipped("old.png", ToolIconPack.Reason.UNKNOWN)),
                )
            }
        }

        override suspend fun set(id: String, icon: CustomToolIcon?) {
            writes++
            icons = StudioToolIconSet(if (icon == null) emptyMap() else mapOf(id to icon))
        }

        override suspend fun setImages(images: Map<String, ImageBitmap>, tint: Boolean) {
            check(!refuse)
            writes++
            icons = StudioToolIconSet(
                images.keys.associateWith { CustomToolIcon.Image(ToolIconPack.filename(it), tint) },
                images.mapKeys { ToolIconPack.filename(it.key) },
            )
        }

        override fun reset() {
            icons = StudioToolIconSet()
        }
    }

    private class Rail(mode: WorkspaceMode, host: StudioToolIcons? = null) : AutoCloseable {
        val state = StudioState().apply {
            appearance.speed = UiAnimationSpeed.OFF
            toolIcons = host
            document = StudioDocument(32, 16, listOf(StudioLayer(1, "Ink", true, false, 255)), 0, false, false, false)
            applyStyle(StudioLayoutStyle(mode, leftHand = mode == WorkspaceMode.ATTACHED))
        }
        val commands = mutableListOf<Command>()
        private var time = 0L
        private val scene = ImageComposeScene(920, 830, coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state, painting = true) {
                Box(Modifier.size(36.dp, 200.dp)) {
                    StudioTools(state, RailFlow(vertical = true, lanes = 1), commands::add, LocalDensity.current)
                }
            }
        }
        init { render() }

        fun render() {
            repeat(3) {
                Snapshot.sendApplyNotifications()
                scene.render(time++ * 32_000_000L).close()
            }
        }

        fun brushPixel() = scene.render(time++ * 32_000_000L).use {
            it.toComposeImageBitmap().toPixelMap()[18, 18]
        }

        fun find(id: StringResource, unmerged: Boolean = false, toolCell: Boolean = false) =
            find(runBlocking { getString(id) }, unmerged, toolCell)

        fun find(label: String, unmerged: Boolean = false, toolCell: Boolean = false): SemanticsNode? {
            fun visit(node: SemanticsNode): SemanticsNode? {
                val config = node.config
                val matches = config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
                    config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                val cell = SemanticsProperties.Selected in config && SemanticsActions.OnClick in config
                if (matches && (!toolCell || cell)) return node
                return node.children.firstNotNullOfOrNull(::visit)
            }
            return scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull {
                visit(if (unmerged) it.unmergedRootSemanticsNode else it.rootSemanticsNode)
            }
        }

        fun toggleTint() {
            val label = runBlocking { getString(Res.string.tool_icon_image_tint) }
            fun toggle(node: SemanticsNode): SemanticsNode? {
                val config = node.config
                if (config.getOrNull(SemanticsProperties.Role) == Role.Switch &&
                    config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                ) return node
                return node.children.firstNotNullOfOrNull(::toggle)
            }
            val control = scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull {
                toggle(it.rootSemanticsNode)
            }
            tap(assertNotNull(control).boundsInRoot.center)
        }

        fun editIcon() {
            val label = runBlocking { getString(Res.string.tool_customize_edit_icon) }
            fun edit(node: SemanticsNode): Boolean {
                val click = node.config.getOrNull(SemanticsActions.OnClick)
                return click?.label == label && click.action?.invoke() == true || node.children.any(::edit)
            }
            assertTrue(scene.semanticsOwners.toList().asReversed().any { edit(it.rootSemanticsNode) })
            render()
        }

        fun click(id: StringResource) {
            val node = assertNotNull(find(id), id.toString())
            val action = generateSequence(node) { it.parent }
                .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
            assertTrue(assertNotNull(action, id.toString())())
            render()
        }

        private fun pointer(type: PointerEventType, at: Offset) {
            scene.sendPointerEvent(
                type, at, timeMillis = time * 32, type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                button = if (type == PointerEventType.Move) null else PointerButton.Primary,
            )
            render()
        }

        fun tap(at: Offset) {
            pointer(PointerEventType.Press, at)
            pointer(PointerEventType.Release, at)
        }

        fun dragPin(reverse: Boolean = false, cancel: Boolean = false) {
            val first = assertNotNull(find(Res.string.tool_customize_drag_reorder, unmerged = true)).boundsInRoot.center
            val second = first.copy(y = assertNotNull(find(Res.string.tool_eraser)).boundsInRoot.center.y)
            val start = if (reverse) second else first
            val target = if (reverse) first else second + Offset(0f, 6f)
            pointer(PointerEventType.Press, start)
            pointer(PointerEventType.Move, start + Offset(0f, if (reverse) -12f else 12f))
            pointer(PointerEventType.Move, target)
            // Moving one more pixel within the same row must not cross another slot.
            val end = target + Offset(0f, 1f)
            pointer(PointerEventType.Move, end)
            if (cancel) {
                assertReorderedDraft()
                // Dismiss through the dialog action while the pointer is still down.
                click(Res.string.common_close)
            }
            pointer(PointerEventType.Release, end)
        }

        fun assertReorderedDraft() {
            val brush = assertNotNull(find(Res.string.tool_brush)).boundsInRoot
            val eraser = assertNotNull(find(Res.string.tool_eraser)).boundsInRoot
            assertTrue(eraser.center.y < brush.center.y)
        }

        fun outside() = tap(Offset(460f, 420f))

        fun escape() {
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyUp))
            render()
        }

        override fun close() = scene.close()
    }

    @Test fun builtinCatalogueAndSharedToolbarIdsRemainUnique() {
        assertTrue(paintingBuiltinIcons.keys.containsAll(listOf("ic_brush", "ic_guide_lines", "ic_heart")))
        assertTrue(studioToolbarIconIds.containsAll(listOf("brush", "shapes", "radial_gradient", "zoom_in")))
        assertFalse(studioToolbarIconIds.contains("plugin"))
        assertEquals(studioToolbar.size, studioToolbar.map { it.id }.distinct().size)
    }

    @Test fun iconPackPreviewCancelRetryTintAndResetKeepTheOpenToolbarDraft() {
        val host = IconHost()
        Rail(WorkspaceMode.ATTACHED, host).use { rail ->
            val initial = rail.state.style.pinnedTools
            rail.click(Res.string.style_tools)
            rail.click(Res.string.tool_customize_bar)
            assertTrue(rail.state.editingText)
            rail.click(Res.string.tool_customize_disable_all)
            rail.click(Res.string.tool_icon_pack_import)
            assertNotNull(rail.find("brush.png"))
            host.corrupt = true
            rail.click(Res.string.tool_icon_pack_choose)
            assertNotNull(rail.find(Res.string.tool_icon_pack_limit))
            host.corrupt = false
            rail.click(Res.string.tool_icon_pack_choose)
            assertNotNull(rail.find("sample/brush.png"))
            assertNotNull(rail.find(Res.string.tool_icon_pack_unknown))
            rail.click(Res.string.common_cancel)
            assertEquals(0, host.writes)
            rail.click(Res.string.tool_icon_pack_import)
            rail.click(Res.string.tool_icon_pack_choose)
            host.cancel = true
            rail.click(Res.string.tool_icon_pack_change)
            assertNotNull(rail.find("sample/brush.png"))
            rail.toggleTint()
            host.refuse = true
            rail.click(Res.string.common_apply)
            assertNotNull(rail.find(Res.string.tool_icon_pack_write_failed))
            assertTrue(host.icons.values.isEmpty())
            host.refuse = false
            rail.click(Res.string.common_apply)
            assertEquals(CustomToolIcon.Image("brush.png", true), host.icons.values["brush"])
            assertEquals(1, host.writes)
            assertEquals(initial, rail.state.style.pinnedTools)
            assertEquals(1, rail.state.actions.argument)
            rail.click(Res.string.tool_customize_reset_icons)
            assertTrue(host.icons.values.isEmpty())
            rail.click(Res.string.common_done)
            assertTrue(rail.state.style.pinnedTools.isEmpty())
            assertFalse(rail.state.editingText)
        }
    }

    @Test fun editingAndRestoringOneIconDoesNotChangeTheToolOrSwallowItsSecondPress() {
        val host = IconHost()
        Rail(WorkspaceMode.STUDIO, host).use { rail ->
            rail.click(Res.string.style_tools)
            rail.click(Res.string.tool_customize_bar)
            rail.editIcon()
            assertNotNull(rail.find(Res.string.tool_icon_editor_title))
            rail.click(Res.string.tool_icon_apply)
            assertIs<CustomToolIcon.Text>(host.icons.values["brush"])
            rail.editIcon()
            rail.click(Res.string.tool_icon_tab_builtin)
            rail.click(Res.string.tool_icon_apply)
            assertEquals(CustomToolIcon.Builtin("ic_brush"), host.icons.values["brush"])
            rail.editIcon()
            rail.click(Res.string.tool_icon_tab_image)
            rail.click(Res.string.tool_icon_pick_image)
            rail.toggleTint()
            rail.click(Res.string.common_cancel)
            assertEquals(2, host.writes)
            rail.editIcon()
            rail.click(Res.string.tool_icon_tab_image)
            rail.click(Res.string.tool_icon_pick_image)
            rail.click(Res.string.tool_icon_apply)
            assertEquals(CustomToolIcon.Image("brush.png", false), host.icons.values["brush"])
            rail.click(Res.string.common_done)
            rail.outside()
            assertFalse(rail.state.editingText)
            assertEquals(Color.Red, rail.brushPixel())
            rail.tap(Offset(18f, 18f))
            assertTrue(rail.state.panelVisible(com.reverie.paint.model.workspace.DockItem.BRUSH))
            rail.click(Res.string.style_tools)
            rail.click(Res.string.tool_customize_bar)
            rail.editIcon()
            rail.click(Res.string.tool_icon_restore_default)
            assertTrue(host.icons.values.isEmpty())
            assertEquals(StudioTool.Brush, rail.state.tool)
        }
    }

    @Test fun imageTintAndResetRepaintThePinnedToolInPlaceAcrossLayouts() {
        for (mode in WorkspaceMode.entries) {
            val host = IconHost()
            Rail(mode, host).use { rail ->
                val original = rail.brushPixel()
                val images = mapOf("brush" to host.image)
                runBlocking { host.setImages(images, false) }
                rail.render()
                assertEquals(Color.Red, rail.brushPixel(), mode.name)
                runBlocking { host.setImages(images, true) }
                rail.render()
                assertNotEquals(Color.Red, rail.brushPixel(), mode.name)
                host.reset()
                rail.render()
                assertEquals(original, rail.brushPixel(), mode.name)
                assertEquals(StudioTool.Brush, rail.state.tool)
            }
        }
    }

    @Test fun smudgeOccupiesTheThirdRailSlotAndOpensTheBrushPanelInAllLayouts() {
        for (mode in WorkspaceMode.entries) Rail(mode).use { rail ->
            val button = Offset(18f, 84f)
            rail.tap(button)
            assertEquals(StudioTool.Smudge, rail.state.tool, mode.name)
            rail.tap(button)
            assertTrue(rail.state.panelVisible(com.reverie.paint.model.workspace.DockItem.BRUSH), mode.name)
            rail.state.applyStyle(rail.state.style.copy(pinnedTools = listOf("brush")))
            rail.state.tool = StudioTool.Brush
            rail.click(Res.string.style_tools)
            rail.click(Res.string.tool_smudge)
            assertEquals(StudioTool.Smudge, rail.state.tool)
            assertNull(rail.find(Res.string.tool_all_tools_title))
        }
    }

    @Test fun filterLibraryExplainsTextLayersAndStillAcceptsAMarkedPaintLayer() {
        Rail(WorkspaceMode.ATTACHED).use { rail ->
            val state = rail.state
            // Keep only the unpinnable library in the lazy grid.
            state.applyStyle(state.style.copy(pinnedTools = studioToolbar.map { it.id }))
            val ink = state.document.layers.single()
            val text = LayerNode(textItems = listOf(TypographyConfig(text = "Title")))
            state.document = state.document.copy(layers = listOf(ink.copy(id = 2, node = text), ink))
            rail.click(Res.string.style_tools)
            rail.click(Res.string.filter_library_title)
            assertEquals(Res.string.toast_text_layer_unsupported_op, state.actions.message)
            assertEquals(Res.drawable.ic_text, state.actions.icon)
            assertTrue(rail.commands.isEmpty())
            assertNotNull(rail.find(Res.string.tool_all_tools_title))

            state.markedLayerIds = setOf(ink.id)
            rail.render()
            rail.click(Res.string.filter_library_title)
            assertEquals(listOf(Command.Filters), rail.commands)
            assertNull(rail.find(Res.string.tool_all_tools_title))
        }
    }

    @Test fun reselectingEraserInAllToolsOpensItsCategoryWithoutMovingTheBrush() {
        for (mode in WorkspaceMode.entries) Rail(mode).use { rail ->
            val state = rail.state
            state.applyStyle(state.style.copy(pinnedTools = listOf("brush")))
            state.presets.category = BrushGroupIds.RECENT
            state.eraser.category = BrushGroupIds.ALL
            rail.click(Res.string.style_tools)
            rail.click(Res.string.tool_eraser)
            assertEquals(StudioTool.Eraser, state.tool, mode.name)
            assertEquals(BrushGroupIds.ALL, state.activeCategory)
            rail.click(Res.string.style_tools)
            rail.click(Res.string.tool_eraser)
            assertEquals(BrushGroupIds.ERASER, state.activeCategory)
            assertEquals(BrushGroupIds.RECENT, state.presets.category)
            assertTrue(state.panelVisible(com.reverie.paint.model.workspace.DockItem.BRUSH), mode.name)
            assertNull(rail.find(Res.string.tool_all_tools_title))
        }
    }

    @Test fun allLayoutsUseOneShapeLauncherAndReopenTheLastShape() {
        for (mode in WorkspaceMode.entries) Rail(mode).use { rail ->
            rail.state.tool = StudioTool.Polyline
            rail.state.tool = StudioTool.Brush
            rail.click(Res.string.style_tools)
            // The group heading and the button have the same name in English.
            val shapes = assertNotNull(rail.find(Res.string.tool_shapes, toolCell = true))
            rail.tap(shapes.boundsInRoot.center)
            assertEquals(StudioTool.Polyline, rail.state.tool, mode.name)
            assertNull(rail.find(Res.string.tool_all_tools_title))
        }
    }

    @Test fun allLayoutsShowPairsAndCloseOnSelectionAndOutsideClicks() {
        for (mode in WorkspaceMode.entries) Rail(mode).use { rail ->
            rail.click(Res.string.style_tools)
            // The bucket is pinned by default. Android orders enclosure before gradients.
            val first = assertNotNull(rail.find(Res.string.tool_enclose_fill)).boundsInRoot
            val second = assertNotNull(rail.find(Res.string.tool_linear_gradient)).boundsInRoot
            val radial = assertNotNull(rail.find(Res.string.tool_radial_gradient)).boundsInRoot
            assertEquals(first.top, second.top)
            assertTrue(first.right < second.left)
            assertEquals(first.left, radial.left)
            assertTrue(radial.top > first.bottom)
            if (mode == WorkspaceMode.ATTACHED) assertTrue(first.left > 600f)
            rail.tap(first.center)
            assertEquals(StudioTool.EncloseFill, rail.state.tool)
            assertNull(rail.find(Res.string.tool_all_tools_title))
            rail.click(Res.string.style_tools)
            rail.tap(assertNotNull(rail.find(Res.string.tool_radial_gradient)).boundsInRoot.center)
            assertEquals(StudioTool.RadialGradient, rail.state.tool)
            assertNull(rail.find(Res.string.tool_all_tools_title))
            rail.click(Res.string.style_tools)
            rail.click(Res.string.tool_measure)
            assertEquals(StudioTool.Measure, rail.state.tool)
            rail.click(Res.string.style_tools)
            rail.click(Res.string.tool_zoom)
            assertEquals(StudioTool.Zoom, rail.state.tool)
            assertNull(rail.find(Res.string.tool_all_tools_title))
            rail.click(Res.string.style_tools)
            rail.click(Res.string.tool_crop)
            assertEquals(listOf(Command.Crop), rail.commands)
            assertNull(rail.find(Res.string.tool_all_tools_title))
            rail.click(Res.string.style_tools)
            rail.outside()
            assertNull(rail.find(Res.string.tool_all_tools_title))
            rail.click(Res.string.style_tools)
            rail.escape()
            assertNull(rail.find(Res.string.tool_all_tools_title))
        }
    }

    @Test fun zoomToolCanBePinnedSeparatelyFromZoomIn() {
        Rail(WorkspaceMode.STUDIO).use { rail ->
            val pins = restoreToolPins("zoom,zoom_in")
            assertEquals(listOf("zoom", "zoom_in"), pins)
            rail.state.applyStyle(rail.state.style.copy(pinnedTools = pins))
            rail.outside()
            rail.tap(Offset(18f, 20f))
            assertEquals(StudioTool.Zoom, rail.state.tool)
            assertTrue(rail.commands.isEmpty())
            rail.tap(Offset(18f, 52f))
            assertEquals(listOf(Command.ZoomIn), rail.commands)
        }
    }

    @Test fun draggingReordersTheRailOnlyAfterDone() {
        for (reverse in listOf(false, true)) Rail(WorkspaceMode.ATTACHED).use { rail ->
            rail.click(Res.string.style_tools)
            rail.click(Res.string.tool_customize_bar)
            rail.dragPin(reverse)
            assertEquals(defaultToolPins, rail.state.style.pinnedTools)
            rail.assertReorderedDraft()
            rail.click(Res.string.common_done)
            assertEquals(listOf("eraser", "brush"), rail.state.style.pinnedTools.take(2))
        }
    }

    @Test fun closingDuringDragDiscardsThePendingOrder() = Rail(WorkspaceMode.ATTACHED).use { rail ->
        rail.click(Res.string.style_tools)
        rail.click(Res.string.tool_customize_bar)
        rail.dragPin(cancel = true)
        assertNull(rail.find(Res.string.tool_customize_disable_all))
        assertNotNull(rail.find(Res.string.tool_all_tools_title))
        assertEquals(defaultToolPins, rail.state.style.pinnedTools)
    }

    @Test fun disablingEveryToolAndFillingTheRailBothKeepMoreReachable() = Rail(WorkspaceMode.STUDIO).use { rail ->
        rail.click(Res.string.style_tools)
        rail.click(Res.string.tool_customize_bar)
        rail.click(Res.string.tool_customize_disable_all)
        rail.click(Res.string.common_done)
        assertTrue(rail.state.style.tools.isEmpty())
        rail.click(Res.string.tool_eraser)
        assertEquals(StudioTool.Eraser, rail.state.tool)
        rail.click(Res.string.style_tools)
        rail.click(Res.string.tool_customize_bar)
        rail.click(Res.string.tool_customize_enable_all)
        rail.click(Res.string.common_done)
        assertEquals(studioToolbar.size, rail.state.style.tools.size)
        rail.outside()
        val launcher = assertNotNull(rail.find(Res.string.style_tools))
        assertTrue(launcher.boundsInRoot.height > 0f && launcher.boundsInRoot.bottom <= 200f)
        rail.click(Res.string.style_tools)
        rail.click(Res.string.tool_customize_bar)
        rail.click(Res.string.tool_customize_reset_default)
        rail.click(Res.string.common_done)
        assertEquals(defaultToolPins, rail.state.style.pinnedTools)
    }
}
