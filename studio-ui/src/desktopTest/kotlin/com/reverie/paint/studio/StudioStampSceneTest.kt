// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioStampSceneTest {
    private class Library(width: Int = 1020, height: Int = 1150, count: Int = 2, abr: Boolean = false) : AutoCloseable {
        val state = StudioState().apply {
            tip = BrushTip.Calligraphy
            diameter = 72f
            tool = StudioTool.Eraser
            diameter = 51f
            val image = ImageBitmap(48, 12)
            Canvas(image).drawRect(0f, 0f, 48f, 12f, Paint().apply { color = Color.White })
            val entries = List(count) { StudioStamp("id$it", "Tip $it", image, 480, 120) }
            stamps.restore(entries, "id0")
            stamps.managing = true
        }
        val library = state.stamps
        var imported = false
        var brushes = false
        var exported: StudioStamp? = null
        var sequence: StudioStamp? = null
        private var time = 0L
        private val scene = ImageComposeScene(width, height, Density(1.5f)) {
            if (library.managing) {
                StudioStampDialog(
                    state, { library.managing = false }, { imported = true }, { exported = it },
                    importPresets = if (abr) ({ brushes = true }) else null,
                    exportPipe = { sequence = it },
                )
            } else StudioStampButton(state)
        }

        init { render(32) }

        fun render(frames: Int = 4) {
            repeat(frames) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000
                scene.render(time).close()
            }
        }

        fun find(matches: (SemanticsConfiguration) -> Boolean): SemanticsNode {
            fun visit(node: SemanticsNode): SemanticsNode? =
                if (matches(node.config)) node else node.children.firstNotNullOfOrNull(::visit)
            return assertNotNull(
                scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull { visit(it.rootSemanticsNode) },
            )
        }

        fun control(id: StringResource) = control(runBlocking { getString(id) })

        fun control(label: String) = find { config ->
            config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                (SemanticsActions.OnClick in config &&
                    config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true)
        }

        fun click(node: SemanticsNode) {
            assertFalse(SemanticsProperties.Disabled in node.config)
            assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        fun click(id: StringResource) = click(control(id))

        fun adjust(id: StringResource, value: Float) {
            assertTrue(control(id).config[SemanticsActions.SetProgress].action?.invoke(value) == true)
            render()
        }

        fun enter(value: String) {
            val input = find { SemanticsActions.SetText in it }
            assertTrue(input.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(value)) == true)
            render()
        }

        fun scrollToEnd() {
            val column = find { SemanticsProperties.VerticalScrollAxisRange in it }
            assertTrue(column.config[SemanticsActions.ScrollBy].action?.invoke(0f, 5000f) == true)
            render(60)
        }

        fun pixels(): PixelMap {
            time += 16_000_000
            return scene.render(time).use { it.toComposeImageBitmap().toPixelMap() }
        }

        override fun close() = scene.close()
    }

    @Test fun choosingATipKeepsTheBuiltInBrushAndDiameterAndCanBeUndone() {
        Library(count = 64).use { ui ->
            assertTrue(SemanticsProperties.Disabled in ui.control(Res.string.stamps_import).config)
            val grid = ui.find { SemanticsActions.ScrollToIndex in it }
            assertTrue(grid.config[SemanticsActions.ScrollToIndex].action?.invoke(63) == true)
            ui.render()
            ui.click(ui.control("Tip 63"))
            assertEquals("id63", ui.library.selectedId)
            assertEquals(StudioTool.Brush, ui.state.tool)
            ui.click(Res.string.stamps_done)
            assertFalse(ui.library.managing)
            assertFalse(ui.state.editingText)
            ui.click(Res.string.stamps_title)
            assertTrue(ui.library.managing)
            assertTrue(ui.state.editingText)
            ui.click(Res.string.stamps_builtin)
            assertNull(ui.library.current)
            assertEquals(BrushTip.Calligraphy, ui.state.tip)
            assertEquals(72f, ui.state.diameter)
            assertEquals(51f, ui.state.diameterFor(StudioTool.Eraser))
        }
    }

    @Test fun anAnimatedTipOffersTheWholePipeAndTheStaticFrameAsSeparateExports() {
        Library().use { ui ->
            val current = assertNotNull(ui.library.custom)
            val animated = current.copy(pipe = "Line.gih")
            ui.library.restore(listOf(animated), animated.id)
            ui.render()
            ui.click(Res.string.stamps_export_pipe)
            assertSame(animated, ui.sequence)
            assertNull(ui.exported)
            ui.click(Res.string.stamps_export)
            assertSame(animated, ui.exported)
        }
    }

    @Test fun numericalEntriesAndNamesAreValidatedAndRemovalRequiresConfirmation() {
        Library().use { ui ->
            ui.click(ui.control("25%"))
            ui.enter("201")
            assertTrue(SemanticsProperties.Disabled in ui.control(Res.string.confirm).config)
            ui.enter("37,5")
            ui.click(Res.string.confirm)
            assertEquals(.375f, ui.library.current?.spacing)
            ui.click(ui.control("0°"))
            ui.enter("-70")
            ui.click(Res.string.confirm)
            assertEquals(-70f, ui.library.current?.angle)
            ui.click(Res.string.stamps_rename)
            assertTrue(ui.state.editingText)
            ui.enter("  羽毛  ")
            ui.click(Res.string.confirm)
            assertEquals("羽毛", ui.library.current?.name)
            ui.click(Res.string.stamps_export)
            assertEquals(ui.library.current, ui.exported)
            assertTrue(ui.library.managing)
            ui.click(Res.string.stamps_delete)
            ui.click(Res.string.cancel)
            assertEquals(2, ui.library.items.size)
            ui.click(Res.string.stamps_delete)
            ui.click(Res.string.stamps_delete)
            assertEquals("id1", ui.library.items.single().id)
            assertNull(ui.library.current)
            assertTrue(ui.state.editingText)
        }
    }

    @Test fun slidersRotateThePreviewAndChangeStrokeSpacingWithoutReplacingTheMask() {
        Library().use { ui ->
            val image = assertNotNull(ui.library.current).preview
            val sample = ui.control(Res.string.stamps_sample).boundsInRoot
            val x = sample.center.x.toInt()
            val y = sample.center.y.toInt()
            val delta = (sample.width * .25f).toInt()
            val before = ui.pixels()
            val ink = before[x, y]
            assertEquals(ink, before[x + delta, y])
            assertNotEquals(ink, before[x, y + delta])
            val strip = ui.control(Res.string.stamps_stroke).boundsInRoot
            fun marks(pixels: PixelMap): Int {
                val row = strip.center.y.toInt()
                return (strip.left.toInt() + 1 until strip.right.toInt()).count {
                    pixels[it, row] == ink && pixels[it - 1, row] != ink
                }
            }
            assertEquals(1, marks(before))
            ui.adjust(Res.string.stamps_spacing, 2f)
            assertTrue(marks(ui.pixels()) > 1)
            ui.adjust(Res.string.stamps_angle, 90f)
            val rotated = ui.pixels()
            assertNotEquals(ink, rotated[x + delta, y])
            assertEquals(ink, rotated[x, y + delta])
            assertEquals(90f, ui.library.current?.angle)
            assertSame(image, ui.library.current?.preview)
        }
    }

    @Test fun scatterChangesOnlyTheStrokeStripAndKeepsItStableBetweenFrames() {
        Library().use { ui ->
            val sample = ui.control(Res.string.stamps_sample).boundsInRoot
            val strip = ui.control(Res.string.stamps_stroke).boundsInRoot
            fun pixels(frame: PixelMap, area: androidx.compose.ui.geometry.Rect) = buildList {
                for (y in area.top.toInt() + 2 until area.bottom.toInt() - 2) {
                    for (x in area.left.toInt() + 2 until area.right.toInt() - 2) add(frame[x, y])
                }
            }
            val before = ui.pixels()
            ui.library.setScatter(.95f)
            ui.render()
            val both = ui.pixels()
            assertEquals(pixels(before, sample), pixels(both, sample))
            assertNotEquals(pixels(before, strip), pixels(both, strip))
            assertEquals(pixels(both, strip), pixels(ui.pixels(), strip))
            ui.library.setScatterBothAxes(false)
            ui.render()
            assertNotEquals(pixels(both, strip), pixels(ui.pixels(), strip))
        }
    }

    @Test fun portableWorkbenchPicksACompositeAndRevertsTheDefaultEraserTogetherWithIt() {
        val state = StudioState()
        val preset = StampPreset(16f, 1f, 1f, 0f, 1f, 1f)
        val stamp = StudioStamp("tip", "Ink", ImageBitmap(2, 2), 2, 2, preset = preset)
        state.stamps.restore(listOf(stamp), stamp.id)
        state.layerBlendModes = listOf(LayerMode.Normal, LayerMode.Multiply, LayerMode.Erase)
        val window = object : WindowInfo { override val isWindowFocused = true }
        Panel(940, 930) {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
            }
        }.use { panel ->
            panel.click(Res.string.brush_studio_composite_op)
            panel.settleDialog()
            panel.click(Res.string.blend_multiply)
            panel.settleDialog()
            assertEquals(LayerMode.Multiply, state.stamps.current?.preset?.composite)
            panel.click(Res.string.brush_studio_eraser_mode)
            assertTrue(state.brushEraseMode)
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals(stamp, state.stamps.current)
            assertFalse(state.brushEraseMode)
        }
    }

    @Test fun strokeTabEditsAndResetsTheMainStampWithoutChangingTheMask() {
        val state = StudioState()
        val stamp = StudioStamp("tip", "Ink", ImageBitmap(2, 2), 2, 2, scatter = .23f)
        val mask = RasterSurface(masking = true, scatter = .41f)
        state.stamps.restore(listOf(stamp), stamp.id)
        state.rasterSurface = mask
        val window = object : WindowInfo { override val isWindowFocused = true }
        Panel(840, 880) {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
            }
        }.use { panel ->
            panel.click(Res.string.brush_studio_tab_stroke)
            panel.settleBrushTab()
            val number = panel.text("23%").boundsInRoot.center
            panel.click(number.x, number.y)
            panel.settleDialog()
            panel.type("75")
            panel.click(Res.string.confirm)
            panel.settleDialog()
            panel.click(Res.string.brush_studio_scatter_normal)
            assertEquals(stamp.copy(scatter = .75f, scatterBothAxes = false), state.stamps.current)
            assertEquals(mask, state.rasterSurface)
            panel.click(Res.string.common_reset)
            assertEquals(stamp.copy(scatter = 0f), state.stamps.current)
            assertEquals(mask, state.rasterSurface)
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals(stamp, state.stamps.current)
            assertEquals(mask, state.rasterSurface)
        }
    }

    @Test fun importingBrushSettingsIsDistinctFromImportingOnlyTheTipAndHonorsTheLimit() {
        for (count in listOf(0, 3, StudioStamps.MAX_STAMPS)) {
            Library(count = count, abr = true).use { ui ->
                val preset = ui.control(Res.string.abr_import_brushes)
                assertTrue(preset.boundsInRoot.height > 0)
                if (count == StudioStamps.MAX_STAMPS) {
                    assertTrue(SemanticsProperties.Disabled in preset.config)
                    assertTrue(SemanticsProperties.Disabled in ui.control(Res.string.stamps_import).config)
                } else {
                    ui.click(preset)
                    assertTrue(ui.brushes)
                    assertFalse(ui.imported)
                    ui.click(Res.string.stamps_import)
                    assertTrue(ui.imported)
                }
            }
        }
        Library(480, 405, count = 0, abr = true).use { ui ->
            ui.scrollToEnd()
            val button = ui.control(Res.string.abr_import_brushes)
            assertTrue(button.boundsInRoot.height > 0)
            ui.click(button)
            assertTrue(ui.brushes)
        }
    }

    @Test fun shortHighDpiDialogsKeepDoneVisibleAndCanReachImportAndExport() {
        for (count in listOf(0, 3)) {
            Library(480, 405, count).use { ui ->
                val done = ui.control(Res.string.stamps_done).boundsInRoot
                assertTrue(done.height > 0)
                ui.scrollToEnd()
                assertEquals(done, ui.control(Res.string.stamps_done).boundsInRoot)
                if (count == 0) {
                    val button = ui.control(Res.string.stamps_import)
                    assertTrue(button.boundsInRoot.height > 0)
                    ui.click(button)
                    assertTrue(ui.imported)
                    assertTrue(ui.library.managing)
                } else {
                    val button = ui.control(Res.string.stamps_export)
                    assertTrue(button.boundsInRoot.height > 0)
                    ui.click(button)
                    assertEquals(ui.library.current, ui.exported)
                }
            }
        }
    }
}
