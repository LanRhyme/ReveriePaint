// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.QuickShapeResult
import com.reverie.paint.model.QuickShapeType
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.BrushPanelViewMode
import com.reverie.paint.model.BrushPressure
import com.reverie.paint.model.EncloseFillRegionMode
import com.reverie.paint.model.LassoSubMode
import com.reverie.paint.model.LayerSampling
import com.reverie.paint.model.brushTextureModes
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.home.PaintingTheme
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import kotlin.test.*

class PaintingPanelSceneTest {
    internal class Panel(width: Int, height: Int, content: @Composable () -> Unit) : AutoCloseable {
        // Snapshot notifications can resume an unconfined recomposer on AWT while the test
        // thread is rendering. Queue effects from either thread and drain only between frames.
        private val pending = ConcurrentLinkedQueue<Runnable>()
        private val dispatcher = Executor { pending.add(it) }.asCoroutineDispatcher()
        private val scene = ImageComposeScene(width, height, coroutineContext = dispatcher) { content() }
        private var time = 1000L

        init { render() }

        private fun drainEffects() {
            while (true) (pending.poll() ?: return).run()
        }

        private fun render() {
            repeat(3) {
                Snapshot.sendApplyNotifications()
                drainEffects()
                time += 16
                scene.render(time * 1_000_000).close()
                drainEffects()
            }
        }

        // Advance the scene clock through the tab transition before hitting a moving control.
        fun settleBrushTab() {
            // Recompose the incoming card and measure its content before advancing the spring.
            repeat(4) {
                render()
                time += 180L
            }
            render()
        }

        fun pixels() = scene.render(time * 1_000_000).use { it.toComposeImageBitmap().toPixelMap() }

        fun settleDialog() {
            render()
            time += 360L
            render()
        }

        fun pointer(type: PointerEventType, point: Offset) {
            scene.sendPointerEvent(
                type, point, type = PointerType.Mouse, timeMillis = time,
                buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                button = if (type == PointerEventType.Move) null else PointerButton.Primary,
            )
            render()
        }

        fun hover(point: Offset) {
            scene.sendPointerEvent(PointerEventType.Move, point, type = PointerType.Mouse, timeMillis = time)
            render()
        }

        fun click(x: Float, y: Float) {
            val point = Offset(x, y)
            pointer(PointerEventType.Press, point)
            pointer(PointerEventType.Release, point)
        }

        fun findControl(matches: (SemanticsConfiguration) -> Boolean): SemanticsNode? {
            fun find(node: SemanticsNode): SemanticsNode? =
                if (matches(node.config)) node else node.children.firstNotNullOfOrNull(::find)
            // The same translated label can also belong to a covered panel (e.g. OK and
            // Confirm in Chinese). Hit the frontmost popup or dialog first.
            return scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull { find(it.rootSemanticsNode) }
        }

        fun control(matches: (SemanticsConfiguration) -> Boolean) = assertNotNull(findControl(matches))

        fun text(value: String) = control {
            it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == value } == true
        }

        fun click(label: StringResource) {
            val value = runBlocking { getString(label) }
            val target = control {
                it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == value } == true ||
                    it.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true
            }
            val point = target.boundsInRoot.center
            click(point.x, point.y)
        }

        fun type(value: String) {
            val input = control { SemanticsActions.SetText in it }
            assertTrue(input.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(value)) == true)
            render()
        }

        override fun close() {
            scene.close()
            drainEffects()
        }
    }

    @Test fun opacityToastFormatsTheTemplateWithoutChangingPercentSignsInBrushNames() {
        val state = StudioState()
        state.actions.brushOpacity(.37)
        Panel(520, 140) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                Box(Modifier.fillMaxSize()) { StudioActionToast(state) }
            }
        }.use { panel ->
            val opacity = runBlocking { getString(Res.string.toast_brush_opacity, 37) }
            assertTrue("37%" in opacity && "%%" !in opacity)
            panel.text(opacity)
            val brush = "Graphite 100%%"
            state.actions.brushSelected(brush)
            panel.settleDialog()
            panel.text(runBlocking { getString(Res.string.brush_selection_notice, brush) })
        }
    }

    @Test fun quickShapeActionsStayInTheTopBarAndSquareIsAvailableBeforeExpanding() {
        val state = StudioState()
        val draft = state.quickShape
        val center = Point2D(120f, 112f)
        val shape = QuickShapeResult(QuickShapeType.RECTANGLE, emptyList(), center, 35f, 20f)
        var kept: Boolean? = null
        draft.begin(shape, center, QuickShapeOptions(), {}, { kept = it })
        val name = runBlocking { getString(Res.string.quick_shape_rectangle) }
        val holding = runBlocking { getString(Res.string.quick_shape_drag_hint, name) }
        val ready = runBlocking { getString(Res.string.quick_shape_edit_action, name) }
        Panel(420, 510) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                Box(Modifier.fillMaxSize()) { StudioQuickShapePanel(state, 48.dp) }
            }
        }.use { panel ->
            assertTrue(panel.text(holding).boundsInRoot.center.y in 48f..100f)
            draft.up()
            panel.settleDialog()
            val edit = panel.text(ready).boundsInRoot.center
            assertTrue(edit.y in 48f..100f)
            panel.click(edit.x, edit.y)
            assertEquals(ShapeStage.Editing, draft.stage)
            panel.click(Res.string.quick_shape_to_square)
            assertEquals(35f, assertNotNull(draft.shape).radiusY)
            panel.click(Res.string.selection_props)
            panel.click(Res.string.quick_shape_to_parallelogram)
            assertEquals(QuickShapeType.QUADRILATERAL, draft.shape?.type)
            panel.click(Res.string.common_done)
            assertEquals(false, kept)
        }
    }

    @Test fun encloseFillChangesSourceAndTargetIndependentlyAndAcceptsLargerGaps() {
        for (width in listOf(248, 860)) {
            val options = mutableStateOf(EncloseFillOptions(sampleLayers = LayerSampling.CURRENT))
            val ink = mutableStateOf(0xFF12A456.toInt())
            Panel(width, 560) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    PaintingToolFloatPanel {
                        PaintingEncloseFillPanel(options.value, { options.value = it }, ink.value)
                    }
                }
            }.use { panel ->
                val compact = width == 248
                panel.click(Res.string.enclose_fill_action_fill)
                panel.click(Res.string.enclose_fill_action_erase)
                assertTrue(options.value.erase)
                panel.click(if (compact) Res.string.selection_current_layer else Res.string.fill_sample_current_short)
                panel.click(Res.string.layer_reference)
                assertEquals(LayerSampling.REFERENCE, options.value.sampleLayers)
                panel.click(if (compact) Res.string.enclose_fill_mode_all else Res.string.enclose_fill_mode_all_short)
                panel.click(Res.string.enclose_fill_mode_except_specific_color)
                panel.click(Res.string.selection_props)
                panel.click(Res.string.enclose_fill_use_current_color)
                assertEquals(ink.value, options.value.specificColor)
                ink.value = 0xFF000000.toInt()
                panel.click(Res.string.enclose_fill_include_contour)
                for (text in listOf("4px", "3", "2")) {
                    val key = panel.text(text).boundsInRoot.center
                    panel.click(key.x, key.y)
                }
                panel.click(Res.string.confirm)
                panel.settleDialog()
                panel.click(Res.string.selection_collapse)
                assertEquals(
                    EncloseFillOptions(
                        sampleLayers = LayerSampling.REFERENCE, closeGap = 32,
                        regionMode = EncloseFillRegionMode.EXCEPT_SPECIFIC_COLOR,
                        specificColor = 0xFF12A456.toInt(), includeContour = true, erase = true,
                    ),
                    options.value,
                )
            }
        }
    }

    @Test fun fillPanelKeepsSamplingAndPropertiesReachableAndFiltersPatternModes() {
        for (width in listOf(248, 860)) {
            val settings = mutableStateOf(FillOptions())
            val pattern = mutableStateOf(false)
            var releases = 0
            Panel(width, 560) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    PaintingToolFloatPanel {
                        PaintingFillPanel(
                            settings.value, { settings.value = it }, pattern.value, { pattern.value = true },
                            onRelease = { releases++ }, supportedComposites = setOf("normal", "diff"),
                        )
                    }
                }
            }.use { panel ->
                // The same width can show the short caption in Chinese and only the icon in English.
                val short = runBlocking { getString(Res.string.fill_sample_all_short) }
                val caption = panel.findControl {
                    it.getOrNull(SemanticsProperties.ContentDescription)?.contains(short) == true
                }
                panel.click(if (caption == null) Res.string.selection_all_layers else Res.string.fill_sample_all_short)
                panel.click(Res.string.layer_reference)
                assertEquals(2, settings.value.sampleLayers)
                panel.click(Res.string.selection_props)
                for (label in listOf(
                    Res.string.fill_tolerance, Res.string.fill_expand, Res.string.fill_feather,
                    Res.string.fill_close_gap, Res.string.tool_rail_opacity,
                )) panel.text(runBlocking { getString(label) })
                val readout = panel.text("100%").boundsInRoot.center
                panel.click(readout.x, readout.y)
                val digit = panel.text("7").boundsInRoot.center
                panel.click(digit.x, digit.y)
                panel.click(Res.string.confirm)
                panel.settleDialog()
                assertEquals(.07, settings.value.opacity)
                assertEquals(1, releases)
                panel.click(Res.string.pattern_title)
                assertTrue(pattern.value)
                panel.text(runBlocking { getString(Res.string.pattern_opacity) })
                panel.click(Res.string.blend_normal)
                // Let the focusable popup finish positioning before reading item coordinates.
                panel.settleDialog()
                val unavailable = runBlocking { getString(Res.string.blend_multiply) }
                assertNull(panel.findControl { config ->
                    config.getOrNull(SemanticsProperties.Text)?.any { it.text == unavailable } == true
                })
                panel.click(Res.string.blend_difference)
                assertEquals("difference", settings.value.composite)
                assertEquals(2, releases)
                panel.click(Res.string.selection_collapse)
            }
        }
    }

    @Test fun fillPatternImportDefersCommitUntilApplyAndPreservesChoicesOnFailure() {
        val source = ImageBitmap(8, 4)
        var imported = false
        var scaled = false
        var selected: ImageBitmap? = null
        var dismissed = false
        val library = FillPatternLibrary(
            list = { if (imported) listOf(FillPatternEntry("1", "Tile", false)) else emptyList() },
            load = { source }, thumbnail = { source }, preview = { it },
            scaled = { image, percent, smooth ->
                assertSame(source, image)
                assertEquals(100f, percent)
                assertTrue(smooth)
                if (!scaled) {
                    scaled = true
                    error("Cannot write")
                }
                image
            },
            importPattern = { imported = true; source },
        )
        Panel(850, 760) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                PaintingFillPatternPicker(library, { selected = it }, { dismissed = true })
            }
        }.use { panel ->
            panel.text(runBlocking { getString(Res.string.pattern_empty) })
            panel.click(Res.string.pattern_import)
            panel.click(Res.string.common_cancel)
            panel.settleDialog()
            assertNull(selected)
            assertFalse(dismissed)
            val tile = panel.text("Tile").boundsInRoot.center
            panel.click(tile.x, tile.y)
            panel.settleDialog()
            panel.text(runBlocking { getString(Res.string.pattern_scale_title) })
            panel.text(runBlocking { getString(Res.string.pattern_scale_value, 100, 8, 4) })
            panel.click(Res.string.pattern_scale_smooth)
            panel.click(Res.string.common_apply)
            assertNull(selected)
            assertFalse(dismissed)
            panel.text(runBlocking { getString(Res.string.pattern_scale_failed) })
            panel.click(Res.string.common_apply)
            assertSame(source, selected)
            assertTrue(dismissed)
        }
    }

    @Test fun fillDeletionReportsFailureAndDoesNotRemoveTheTileOrChangeTheActiveFill() {
        val source = ImageBitmap(8, 4)
        var reset = false
        var dismissed = false
        var attempts = 0
        val library = FillPatternLibrary(
            list = { listOf(FillPatternEntry("id", "Tile")) },
            load = { source }, thumbnail = { source }, preview = { it }, scaled = { image, _, _ -> image },
            delete = { id -> assertEquals("id", id); attempts++; false },
        )
        Panel(840, 680) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                PaintingFillPatternPicker(library, { fail("Unexpected selection") }, { dismissed = true }) {
                    reset = true
                }
            }
        }.use { panel ->
            val label = runBlocking { getString(Res.string.pattern_delete_name, "Tile") }
            val delete = panel.control {
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
            }.boundsInRoot.center
            panel.click(delete.x, delete.y)
            assertEquals(0, attempts)
            panel.click(Res.string.common_delete)
            panel.settleDialog()
            assertEquals(1, attempts)
            panel.text(runBlocking { getString(Res.string.pattern_delete_failed) })
            panel.text("Tile")
            assertFalse(reset || dismissed)
            panel.click(Res.string.pattern_use_color)
            assertTrue(reset && dismissed)
        }
    }

    @Test fun fillScalePreservesAlphaAndUsesNearestNeighborUnlessSmoothingIsChosen() {
        val source = ImageBitmap(2, 1)
        Canvas(source).drawRect(0f, 0f, 1f, 1f, Paint().apply { color = Color.Red })
        assertSame(source, scaledFillPattern(source, 100f, false))
        val crisp = scaledFillPattern(source, 200f, false).toPixelMap()
        assertEquals(4, crisp.width)
        assertEquals(2, crisp.height)
        assertEquals(Color.Red, crisp[1, 0])
        assertEquals(0f, crisp[2, 0].alpha)
        val smooth = scaledFillPattern(source, 200f, true).toPixelMap()
        assertTrue(smooth[1, 0].alpha in 0.1f..0.9f)
        assertTrue(smooth[2, 0].alpha in 0.1f..0.9f)
    }

    @Test fun shapePropertiesSwitchTypesAndLeaveBrushDiameterAlone() {
        val state = StudioState()
        state.tool = StudioTool.Rectangle
        val brush = state.diameter
        Panel(920, 640) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioShapePanel(state)
            }
        }.use { panel ->
            panel.click(Res.string.shape_keep_aspect)
            panel.click(Res.string.shape_from_center_short)
            assertTrue(state.shapeOptions.keepAspect)
            assertTrue(state.shapeOptions.fromCenter)
            panel.click(Res.string.selection_props)
            val readout = panel.text("4px").boundsInRoot.center
            panel.click(readout.x, readout.y)
            val digit = panel.text("7").boundsInRoot.center
            panel.click(digit.x, digit.y)
            panel.click(Res.string.confirm)
            panel.settleDialog()
            assertEquals(7f, state.shapeOptions.strokeWidth)
            assertEquals(brush, state.diameter)
            panel.click(Res.string.shape_style_stroke)
            panel.click(Res.string.shape_style_fill)
            assertTrue(state.shapeOptions.filled(com.reverie.paint.model.ShapeType.RECT))
            panel.click(Res.string.shape_type_rect)
            panel.click(Res.string.shape_type_star)
            assertEquals(StudioTool.Star, state.tool)
            panel.text(runBlocking { getString(Res.string.shape_star_points) })
            panel.text(runBlocking { getString(Res.string.shape_star_inner_ratio) })
            panel.click(Res.string.shape_type_star)
            panel.click(Res.string.shape_type_line)
            assertEquals(StudioTool.Line, state.tool)
            panel.text("7px")
        }
    }

    @Test fun selectionPanelSlidesFromItsOwnEdgeAndStopsTakingClicksWhenLeaving() {
        val label = runBlocking { getString(Res.string.selection_invert) }
        for (motion in listOf(RevoMotion.Smooth, RevoMotion.Off)) {
            val state = StudioState()
            val offset = Offset(15f, -60f)
            state.savedSelections.panelOffset = offset
            val commands = mutableListOf<Command>()
            Panel(920, 480) {
                RevoTheme(RevoStyle(motion = motion)) {
                    StudioSelectionPanel(state, commands::add, null, false)
                }
            }.use { panel ->
                fun invert() = panel.findControl {
                    it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == label } == true ||
                        it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                }
                assertNull(invert())
                state.tool = StudioTool.Select
                panel.hover(Offset.Zero)
                val first = assertNotNull(invert()).boundsInRoot.center
                panel.settleBrushTab()
                val settled = assertNotNull(invert()).boundsInRoot.center
                if (motion == RevoMotion.Off) assertEquals(settled, first)
                else assertTrue(first.y > settled.y && first.y - settled.y < 100f)
                assertEquals(offset, state.savedSelections.panelOffset)
                panel.click(settled.x, settled.y)
                assertEquals(listOf(Command.InvertSelection), commands)
                state.tool = StudioTool.Brush
                panel.hover(Offset.Zero)
                assertNull(invert())
                panel.click(settled.x, settled.y)
                assertEquals(1, commands.size)
                state.tool = StudioTool.SelectEllipse
                panel.settleBrushTab()
                assertEquals(settled, assertNotNull(invert()).boundsInRoot.center)
                assertEquals(offset, state.savedSelections.panelOffset)
            }
        }
    }

    @Test fun pickerSlidesHalfAPanelAndReleasesItsPopupAsSoonAsTheToolChanges() {
        val label = runBlocking { getString(Res.string.picker_continue) }
        for (motion in listOf(RevoMotion.Smooth, RevoMotion.Off)) {
            val state = StudioState()
            val offset = Offset(15f, -60f)
            state.sampling.pickerOffset = offset
            Panel(920, 480) {
                RevoTheme(RevoStyle(motion = motion)) {
                    CompositionLocalProvider(LocalToolPopupCount provides state.toolPopupCount) {
                        StudioPickerPanel(state)
                    }
                }
            }.use { panel ->
                fun picker() = panel.findControl {
                    it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == label } == true ||
                        it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                }
                assertNull(picker())
                state.tool = StudioTool.Picker
                panel.hover(Offset.Zero)
                val first = assertNotNull(picker()).boundsInRoot.center
                panel.settleBrushTab()
                val settled = assertNotNull(picker()).boundsInRoot.center
                if (motion == RevoMotion.Off) assertEquals(settled, first)
                else {
                    // The full slide includes the outer 8 dp and inner 10 dp of vertical padding on each side.
                    assertTrue(first.y - settled.y in 38f..48f, "first=$first settled=$settled")
                }

                panel.click(settled.x, settled.y)
                assertTrue(state.toolPopupOpen)
                state.tool = StudioTool.MagicWand
                panel.hover(Offset.Zero)
                assertFalse(state.toolPopupOpen)
                assertNull(picker())
                panel.click(settled.x, settled.y)
                assertFalse(state.toolPopupOpen)
                state.tool = StudioTool.Picker
                panel.settleBrushTab()
                assertEquals(settled, assertNotNull(picker()).boundsInRoot.center)
                assertEquals(offset, state.sampling.pickerOffset)
                assertNull(state.sampling.after)
            }
        }
    }

    @Test fun selectionPropertiesKeepTheBaseWithoutAReferenceAndCommitModifiersEvenWhenEmpty() {
        for (width in listOf(288, 860)) {
            val state = StudioState()
            state.tool = StudioTool.MagicWand
            val applied = mutableListOf<SelectionOptions>()
            Panel(width, 480) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    StudioSelectionPanel(state, {}, null, false) { applied += it }
                }
            }.use { panel ->
                panel.click(Res.string.selection_props)
                assertTrue(state.selectionPropsOpen)
                panel.text(runBlocking { getString(Res.string.selection_tolerance) })
                panel.text(runBlocking { getString(Res.string.selection_close_gap) })
                panel.click(Res.string.selection_all_layers)
                panel.click(Res.string.selection_current_layer)
                panel.click(Res.string.selection_current_layer)
                panel.click(Res.string.layer_reference)
                assertEquals(0, state.selectionOptions.sampleLayers)
                assertEquals(Res.string.layer_reference_required, state.sampling.notice)
                state.sampling.syncReference(id = 42L)
                panel.click(Res.string.selection_current_layer)
                panel.click(Res.string.layer_reference)
                assertEquals(2, state.selectionOptions.sampleLayers)
                state.sampling.syncReference(id = null)
                assertEquals(0, state.selectionOptions.sampleLayers)
                val feather = panel.text(runBlocking { getString(Res.string.selection_feather) }).boundsInRoot
                val start = Offset(feather.right + 22f, feather.center.y)
                panel.pointer(PointerEventType.Press, start)
                panel.pointer(PointerEventType.Move, start.copy(x = start.x + 38f))
                assertTrue(applied.isEmpty())
                panel.pointer(PointerEventType.Release, start.copy(x = start.x + 38f))
                assertEquals(state.selectionOptions, applied.single())
                assertTrue(applied.single().feather > 0)
                val gap = runBlocking { getString(Res.string.selection_close_gap) }
                state.tool = StudioTool.SelectSimilar
                panel.hover(Offset.Zero)
                assertNull(panel.findControl { config ->
                    config.getOrNull(SemanticsProperties.Text)?.any { it.text == gap } == true
                })
                panel.text(runBlocking { getString(Res.string.selection_smooth) })
                panel.text(runBlocking { getString(Res.string.selection_expand_contract) })
                panel.click(Res.string.selection_collapse)
                assertFalse(state.selectionPropsOpen)
            }
        }
    }

    @Test fun selectionToleranceHudAndKeypad() {
        val state = StudioState()
        state.tool = StudioTool.MagicWand
        state.selectionPropsOpen = true
        val applied = mutableListOf<SelectionOptions>()
        Panel(850, 740) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                Box {
                    StudioSelectionPanel(state, {}, null, false) { applied += it }
                    StudioSamplingHud(state)
                }
            }
        }.use { panel ->
            state.toleranceDrag.begin(Offset(100f, 50f), 24)
            state.toleranceDrag.move(Offset(125f, 50f), 1f, state)
            state.toleranceDrag.move(Offset(140f, 50f), 1f, state)
            panel.hover(Offset.Zero)
            panel.text("30%")
            state.cancelSelectionTolerance()
            panel.hover(Offset.Zero)
            val value = panel.text("4px").boundsInRoot.center
            panel.click(value.x, value.y)
            panel.text(runBlocking {
                getString(Res.string.color_num_dialog_title, getString(Res.string.selection_close_gap))
            })
            val num = panel.text("6").boundsInRoot.center
            panel.click(num.x, num.y)
            panel.click(Res.string.confirm)
            assertEquals(6, state.selectionOptions.closeGap)
            assertTrue(applied.isEmpty())
        }
    }

    @Test fun selectionPolygonUsesVertexCounterAndOnlyFinishesAfterThreePoints() {
        val state = StudioState()
        state.tool = StudioTool.SelectPolygon
        state.document = StudioDocument(200, 200, emptyList(), -1, false, false, false)
        val commits = mutableListOf<List<Int>>()
        state.lasso.addVertex(state.document, Offset(10f, 10f))
        state.lasso.addVertex(state.document, Offset(120f, 10f))
        Panel(460, 300) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioSelectionPanel(state, {}, { points, _ -> commits += points.toList() }, false)
            }
        }.use { panel ->
            panel.text(runBlocking { getPluralString(Res.plurals.selection_count_vertices, 2, 2) })
            panel.click(Res.string.common_done)
            assertTrue(commits.isEmpty())
            assertFalse(state.lasso.active)
            assertNull(state.actions.message)
            state.lasso.addVertex(state.document, Offset(10f, 10f))
            state.lasso.addVertex(state.document, Offset(120f, 10f))
            state.lasso.addVertex(state.document, Offset(180f, 35f))
            panel.hover(Offset.Zero)
            panel.click(Res.string.common_undo)
            assertEquals(Res.string.toast_undo_vertex, state.actions.message)
            assertEquals(Res.drawable.ic_undo, state.actions.icon)
            state.lasso.addVertex(state.document, Offset(80f, 90f))
            panel.hover(Offset.Zero)
            panel.click(Res.string.common_done)
            assertEquals(listOf(10, 10, 120, 10, 80, 90), commits.single())
        }
    }

    @Test fun shortPolylineShowsMinimumOnlyOnDoneAndNeverCommits() {
        val state = StudioState()
        state.tool = StudioTool.Lasso
        state.document = StudioDocument(200, 200, emptyList(), -1, false, false, false)
        state.lasso.mode = LassoSubMode.POLYLINE
        val reject: (IntArray, StudioDocument) -> Unit = { _, _ -> fail("Incomplete lasso") }
        for (point in listOf(Offset(10f, 10f), Offset(120f, 10f))) {
            state.lasso.start(state.document, point, 0, 1f, reject)
            state.lasso.release(state.document, reject)
        }
        Panel(460, 300) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioSelectionPanel(state, {}, reject, false)
            }
        }.use { panel ->
            panel.click(Res.string.common_undo)
            assertEquals(1, state.lasso.count)
            assertNull(state.actions.message)
            panel.click(Res.string.common_done)
            assertFalse(state.lasso.active)
            assertEquals(Res.string.toast_selection_points_min, state.actions.message)
            assertEquals(Res.drawable.ic_lasso, state.actions.icon)
        }
    }

    @Test fun selectionBarPreservesModeAndClipboardActionsWhenFoldedAndWhenWide() {
        for (width in listOf(284, 960)) {
            var mode = -1
            var lasso = -1
            var saves = 0
            var erased = 0
            var inverted = 0
            var deselected = 0
            val clipboard = mutableListOf<Pair<Boolean, Boolean>>()
            Panel(width, 520) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    PaintingToolFloatPanel {
                        PaintingSelectionToolbar(
                            mode = 0, onMode = { mode = it }, onInvert = { inverted++ },
                            onErase = { erased++ }, onDeselect = { deselected++ },
                            canErase = false, onCopyOrCut = { cut, layer -> clipboard += cut to layer },
                            onSave = { saves++ }, onLassoMode = { lasso = it },
                        )
                    }
                }
            }.use { panel ->
                val folded = width < 300
                panel.click(Res.string.selection_mode_new)
                panel.click(Res.string.selection_mode_intersect)
                assertEquals(3, mode)
                panel.click(Res.string.selection_submode_freehand)
                panel.click(Res.string.selection_submode_hybrid)
                assertEquals(2, lasso)
                for (label in listOf(
                    Res.string.selection_copy_new, Res.string.selection_copy_cur,
                    Res.string.selection_cut_new, Res.string.selection_cut_cur,
                )) {
                    panel.click(if (folded) Res.string.common_more else Res.string.selection_copy_cut)
                    panel.click(label)
                }
                assertEquals(listOf(false to true, false to false, true to true, true to false), clipboard)
                if (folded) panel.click(Res.string.common_more)
                panel.click(Res.string.selection_invert)
                if (folded) panel.click(Res.string.common_more)
                panel.click(Res.string.selection_bottom_action_save)
                panel.click(Res.string.selection_erase_description)
                panel.click(Res.string.selection_deselect)
                assertEquals(1, inverted)
                assertEquals(1, saves)
                assertEquals(0, erased)
                assertEquals(1, deselected)
            }
        }
    }

    @Test fun selectionBarHidesUnavailableMenusAndKeepsPropertiesReachable() {
        var toggled = false
        var erased = false
        var inverted = false
        Panel(300, 150) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                PaintingToolFloatPanel {
                    PaintingSelectionToolbar(
                        mode = 0, onMode = {}, onInvert = { inverted = true }, onErase = { erased = true },
                        onDeselect = {}, propsOpen = true, onToggleProps = { toggled = true },
                    )
                }
            }
        }.use { panel ->
            val hidden = runBlocking {
                listOf(
                    Res.string.selection_submode_freehand, Res.string.selection_copy_cut, Res.string.common_edit,
                    Res.string.selection_bottom_action_save, Res.string.common_more,
                ).map { getString(it) }
            }
            assertNull(panel.findControl { c ->
                c.getOrNull(SemanticsProperties.ContentDescription)?.any { it in hidden } == true
            })
            panel.click(Res.string.selection_collapse)
            panel.click(Res.string.selection_invert)
            panel.click(Res.string.selection_erase_description)
            assertTrue(toggled && erased && inverted)
        }
    }

    @Test fun editingLassoKeepsUndoAndCancelAvailableWhenCompletionIsDisabled() {
        var undos = 0
        var cancels = 0
        var finishes = 0
        for (canFinish in listOf(false, true)) {
            Panel(256, 180) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    PaintingToolFloatPanel {
                        PaintingSelectionDrawingBar(
                            count = 1, segments = true, canFinish = canFinish,
                            onUndo = { undos++ }, onCancel = { cancels++ }, onFinish = { finishes++ },
                        )
                    }
                }
            }.use { panel ->
                panel.text(runBlocking { getPluralString(Res.plurals.selection_count_segments, 1, 1) })
                panel.click(Res.string.common_undo)
                panel.click(Res.string.common_discard)
                panel.click(Res.string.common_done)
                assertEquals(if (canFinish) 1 else 0, finishes)
            }
        }
        assertEquals(2, undos)
        assertEquals(2, cancels)
    }

    @Test fun wheelAndSquareShareSelectionAndDoubleTapSnapping() {
        for (wheel in listOf(false, true)) {
            val samples = mutableListOf<Pair<Float, Float>>()
            val hues = mutableListOf<Float>()
            var start = 0
            var end = 0
            val select = { s: Float, v: Float -> samples += s to v }
            Panel(240, 240) {
                if (wheel) {
                    PaintingColorWheel(0f, .5f, .5f, hues::add, select, { start++ }, { end++ })
                } else {
                    PaintingColorSquare(0f, .5f, .5f, select, { start++ }, { end++ })
                }
            }.use { panel ->
                panel.click(120f, 120f)
                assertEquals(.5f to .5f, samples.single())
                val corner = if (wheel) 60f else 20f
                panel.click(corner, corner)
                assertTrue(samples.last().first > 0f)
                panel.click(corner, corner)
                assertEquals(0f to 1f, samples.last())
                if (wheel) {
                    panel.click(232f, 120f)
                    assertEquals(180f, hues.single(), .01f)
                }
                assertEquals(start, end)
            }
        }
    }

    @Test fun defaultDockHeightShowsAllThreeHsvSlidersAboveTheTabBar() {
        val state = StudioState()
        Panel(320, 365) { StudioColorPanel(state) }.use { panel ->
            val bounds = listOf("H", "S", "V").map { channel ->
                panel.control {
                    it.getOrNull(SemanticsProperties.Text)?.any { label -> label.text == channel } == true
                }.boundsInRoot
            }
            assertTrue(bounds.all { it.height >= 10f && it.bottom <= 365f - 36f })
            assertTrue(bounds.zipWithNext().all { (a, b) -> a.bottom <= b.top })
        }
    }

    @Test fun swipingRightIncludesTheActiveRowAndSwipingItAgainRemovesItFromTheGroup() {
        val state = StudioState().apply {
            document = StudioDocument(
                64, 64, listOf("Base", "Paper", "Ink").mapIndexed { i, name ->
                    StudioLayer(i + 1L, name, true, false, 255)
                }, 2, false, false, false,
            )
        }
        val edits = mutableListOf<LayerEdit>()
        Panel(340, 400) { StudioLayers(state, {}, edits::add) }.use { panel ->
            panel.click(Res.string.layer_add_group)
            assertTrue(assertIs<LayerEdit.Branches>(edits.single()).indices.isEmpty())
            edits.clear()
            fun swipe(name: String) {
                val start = panel.text(name).boundsInRoot.center
                val end = start + Offset(58f, 0f)
                panel.pointer(PointerEventType.Press, start)
                panel.pointer(PointerEventType.Move, end)
                panel.pointer(PointerEventType.Release, end)
            }
            swipe("Paper")
            assertTrue(edits.isEmpty())
            panel.click(Res.string.layer_add_group)
            val change = assertIs<LayerEdit.Branches>(edits.single())
            assertEquals(com.reverie.paint.document.NodeAction.Group, change.action)
            assertEquals(listOf(1, 2), change.indices)
            edits.clear()
            swipe("Ink")
            panel.click(Res.string.layer_add_group)
            assertEquals(listOf(1), assertIs<LayerEdit.Branches>(edits.single()).indices)
        }
    }

    @Test fun batchMenuRetainsTheMovedRowsByIdInDockedAndFloatingLayerPanels() {
        val layers = listOf(
            StudioLayer(1, "Base", true, false, 255),
            StudioLayer(2, "Target", true, false, 255, node = LayerNode(LayerKind.Group, 1)),
            StudioLayer(3, "Outer", true, false, 255, node = LayerNode(LayerKind.Group)),
            StudioLayer(4, "Wash", true, false, 255),
            StudioLayer(5, "Other", true, false, 255),
            StudioLayer(6, "Ink", true, false, 255),
        )
        val before = StudioDocument(64, 64, layers, 5, false, false, false)
        val inside = before.copy(
            layers = listOf(
                layers[0], layers[3].copy(node = LayerNode(depth = 2)), layers[5].copy(node = LayerNode(depth = 2)),
                layers[1], layers[2], layers[4].copy(name = "Wash"),
            ),
            active = 2, canUndo = true,
        )
        for (mode in listOf(WorkspaceMode.STUDIO, WorkspaceMode.FLOATING)) {
            val state = StudioState().apply {
                applyStyle(style.selectMode(mode))
                showPanel(DockItem.LAYERS)
                document = before
                // Single-host actions must not displace the move commands in the batch menu.
                savedSelections.publish(listOf(PaintingSavedSelection("id", "Local", null, 6L)), reset = true)
            }
            val edits = mutableListOf<LayerEdit>()
            Panel(380, 840) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioLayers(state, {}, edits::add) }
            }.use { panel ->
                fun menu(action: StringResource) {
                    panel.click(Res.string.layer_more_types)
                    panel.settleDialog()
                    val batch = panel.text(runBlocking { getString(action) }).boundsInRoot
                    val fill = panel.text(runBlocking { getString(Res.string.layer_type_fill) }).boundsInRoot
                    assertTrue(batch.height > 0f && batch.bottom <= fill.top)
                    panel.click(action)
                    panel.settleDialog()
                }
                fun groupSelection(): List<Int> {
                    panel.click(Res.string.layer_add_group)
                    return assertIs<LayerEdit.Branches>(edits.last()).indices
                }
                val start = panel.text("Wash").boundsInRoot.center
                val end = start + Offset(58f, 0f)
                panel.pointer(PointerEventType.Press, start)
                panel.pointer(PointerEventType.Move, end)
                panel.pointer(PointerEventType.Release, end)
                menu(Res.string.layer_batch_move_into_group)
                val target = panel.text("Outer › Target").boundsInRoot.center
                panel.click(target.x, target.y)
                panel.settleDialog()
                assertEquals(LayerEdit.Branches(1, listOf(3, 5), NodeAction.MoveInto), edits.single())

                state.document = inside
                panel.settleDialog()
                menu(Res.string.layer_batch_move_out_group)
                assertEquals(LayerEdit.Branches(3, listOf(1, 2), NodeAction.MoveAbove), edits.last())
                state.document = before.copy(canRedo = true)
                panel.settleDialog()
                assertEquals(listOf(3, 5), groupSelection())
                state.document = inside.copy(layers = inside.layers.map {
                    if (it.id == 4L) it.copy(visible = false) else it
                })
                panel.settleDialog()
                assertEquals(listOf(1, 2), groupSelection())
                val ink = panel.text("Ink").boundsInRoot.center
                panel.click(ink.x + 120f, ink.y)
                assertTrue(groupSelection().isEmpty())
            }
        }
    }

    @Test fun removingRowsOrReplacingTheDocumentEndsTheBatchEvenIfUndoRestoresTheNames() {
        val layers = listOf("Base", "Wash", "Ink").mapIndexed { i, name ->
            StudioLayer(i + 1L, name, true, false, 255)
        }
        val before = StudioDocument(64, 64, layers, 2, false, false, false)
        val state = StudioState().apply { document = before }
        val edits = mutableListOf<LayerEdit>()
        Panel(380, 500) { StudioLayers(state, {}, edits::add) }.use { panel ->
            fun groupSelection(): List<Int> {
                panel.click(Res.string.layer_add_group)
                return assertIs<LayerEdit.Branches>(edits.last()).indices
            }
            for (replacement in listOf(
                before.copy(layers = layers.take(2), active = 1),
                before.copy(layers = layers.map { it.copy(id = it.id + 20) }),
            )) {
                val start = panel.text("Wash").boundsInRoot.center
                val end = start + Offset(58f, 0f)
                panel.pointer(PointerEventType.Press, start)
                panel.pointer(PointerEventType.Move, end)
                panel.pointer(PointerEventType.Release, end)
                assertEquals(listOf(1, 2), groupSelection())
                state.document = replacement
                panel.settleDialog()
                assertTrue(groupSelection().isEmpty())
                state.document = before
                panel.settleDialog()
                assertTrue(groupSelection().isEmpty())
            }
        }
    }

    @Test fun draggingBelowAnotherLayerCommitsOnReleaseAndLeavingTheListCancels() {
        val state = StudioState().apply {
            document = StudioDocument(
                64, 64, listOf(StudioLayer(1, "Paper", true, false, 255), StudioLayer(2, "Ink", true, false, 255)),
                1, false, false, false,
            )
        }
        val edits = mutableListOf<LayerEdit>()
        Panel(320, 400) { StudioLayers(state, {}, edits::add) }.use { panel ->
            val start = panel.text("Ink").boundsInRoot.center
            val end = panel.text("Paper").boundsInRoot.center + Offset(0f, 22f)
            for (outside in listOf(true, false)) {
                panel.pointer(PointerEventType.Press, start)
                panel.pointer(PointerEventType.Move, start + Offset(1f, 24f))
                panel.pointer(PointerEventType.Move, end)
                assertTrue(edits.isEmpty())
                panel.pointer(PointerEventType.Release, if (outside) Offset(-55f, end.y) else end)
                if (outside) assertTrue(edits.isEmpty())
            }
            assertEquals(LayerEdit.Node(1, com.reverie.paint.document.NodeAction.MoveBelow, 0), edits.single())
        }
    }

    @Test fun swipingRevealsShortcutsOnTheTouchedLayerWithoutMovingOrSelectingIt() {
        val state = StudioState().apply {
            document = StudioDocument(
                64, 64, listOf(StudioLayer(1, "Paper", true, false, 255), StudioLayer(2, "Ink", true, false, 255)),
                1, false, false, false,
            )
        }
        val edits = mutableListOf<LayerEdit>()
        val actions = mutableListOf<Pair<Long, LayerRowAction>>()
        Panel(340, 400) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                CompositionLocalProvider(LocalLayerRowAction provides { id, action -> actions.add(id to action) }) {
                    StudioLayers(state, {}, edits::add)
                }
            }
        }.use { panel ->
            fun reveal(name: String) {
                val point = Offset(230f, panel.text(name).boundsInRoot.center.y)
                panel.pointer(PointerEventType.Press, point)
                panel.pointer(PointerEventType.Move, point - Offset(88f, 0f))
                panel.pointer(PointerEventType.Release, point - Offset(90f, 0f))
                panel.settleBrushTab()
            }
            reveal("Paper")
            panel.click(Res.string.common_copy)
            assertEquals(1L to LayerRowAction.Duplicate, actions.single())
            reveal("Ink")
            panel.click(Res.string.layer_drawer_solo)
            assertEquals(2L to LayerRowAction.Solo, actions.last())
            assertTrue(edits.isEmpty())
            state.document = state.document.copy(layers = state.document.layers.take(1), active = 0)
            panel.settleBrushTab()
            reveal("Paper")
            panel.click(Res.string.layer_drawer_clear)
            assertEquals(1L to LayerRowAction.Clear, actions.last())
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun multiSelectionKeepsMaskDrawerActionsSeparateFromDeletingTheSelectedLayers() {
        val ink = StudioLayer(
            3, "Ink", true, false, 255, node = LayerNode(maskEnabled = true), maskPreview = ImageBitmap(2, 2),
        )
        val layers = listOf(StudioLayer(1, "Base", true, false, 255), StudioLayer(2, "Wash", true, false, 255), ink)
        val batchTitle = runBlocking { getString(Res.string.layer_batch_delete) }
        for (selectMask in listOf(true, false)) {
            val state = StudioState().apply {
                document = StudioDocument(64, 64, layers, 2, false, false, false)
            }
            val edits = mutableListOf<LayerEdit>()
            Panel(380, 500) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    CompositionLocalProvider(LocalLayerRowAction provides { _, action -> fail("Unexpected $action") }) {
                        StudioLayers(state, { fail("Unexpected $it") }, edits::add)
                    }
                }
            }.use { panel ->
                fun swipe(name: String, dx: Float) {
                    val start = Offset(210f, panel.text(name).boundsInRoot.center.y)
                    val end = start + Offset(dx, 0f)
                    panel.pointer(PointerEventType.Press, start)
                    panel.pointer(PointerEventType.Move, end)
                    panel.pointer(PointerEventType.Release, end)
                    panel.settleBrushTab()
                }
                if (selectMask) {
                    panel.click(Res.string.layer_mask_row_label)
                    assertEquals(LayerEdit.Node(2, NodeAction.SelectMask), edits.single())
                    edits.clear()
                    val selected = ink.copy(node = ink.node.copy(maskSelected = true))
                    state.document = state.document.copy(layers = layers.dropLast(1) + selected)
                    panel.settleDialog()
                }
                swipe("Wash", 58f)
                panel.control { it.getOrNull(SemanticsProperties.ContentDescription)?.contains(batchTitle) == true }
                swipe("Ink", -90f)
                assertTrue(edits.isEmpty())
                if (selectMask) {
                    panel.text(runBlocking { getString(Res.string.layer_op_invert_mask) })
                    panel.text(runBlocking { getString(Res.string.layer_op_apply_mask) })
                }
                panel.click(Res.string.common_delete)
                panel.settleDialog()
                if (selectMask) {
                    assertEquals(LayerEdit.Node(2, NodeAction.RemoveMask), edits.single())
                    val deleteTitle = runBlocking { getString(Res.string.delete_layer) }
                    assertNull(panel.findControl {
                        it.getOrNull(SemanticsProperties.Text)?.any { text ->
                            text.text == batchTitle || text.text == deleteTitle
                        } == true
                    })
                } else {
                    panel.text(batchTitle)
                    assertTrue(edits.isEmpty())
                    panel.click(Res.string.delete_layer)
                    assertEquals(LayerEdit.Branches(2, listOf(1, 2), NodeAction.DeleteBranches), edits.single())
                }
            }
        }
    }

    @Test fun draggingTheOpacityChipCommitsOnceOnReleaseWithoutSelectingOrMovingTheLayer() {
        val state = StudioState().apply {
            document = StudioDocument(
                128, 128, listOf(StudioLayer(1, "Layer", true, false, 255)), 0, false, false, false,
            )
        }
        val edits = mutableListOf<LayerEdit>()
        Panel(320, 400) { StudioLayers(state, {}, edits::add) }.use { panel ->
            val chip = panel.control {
                it.getOrNull(SemanticsProperties.ContentDescription)?.any { label -> label.endsWith("100%") } == true
            }
            val start = chip.boundsInRoot.center
            val end = start - Offset(80f, 0f)
            panel.pointer(PointerEventType.Press, start)
            panel.pointer(PointerEventType.Move, start - Offset(20f, 0f))
            panel.pointer(PointerEventType.Move, end)
            assertTrue(edits.isEmpty())
            panel.pointer(PointerEventType.Release, end)
            assertEquals(LayerEdit.Opacity(0, 153), edits.single())
        }
    }

    @Test fun wheelMenuOpensFromTheShapeButtonWithoutDependingOnTextGlyphs() {
        Panel(380, 650) { StudioColorPanel(remember { StudioState() }) }.use { panel ->
            panel.click(Res.string.wheel_inner_shape)
            panel.settleDialog()
            val label = runBlocking { getString(Res.string.wheel_triangle) }
            val option = panel.control { it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }
            assertTrue(option.boundsInRoot.width > 0f)
        }
    }

    @Test fun wheelShapesUseTheirOwnHitTestsAndNumericChannelsAreAvailable() {
        val state = StudioState()
        Panel(380, 650) { StudioColorPanel(state) }.use { panel ->
            for (model in listOf("v-hsv", "hsl", "hsy", "hsv")) {
                state.colorModel = model
                panel.click(180f, 166f)
                state.colorTab = StudioColorTab.Square
                panel.click(202f, 160f)
                state.colorTab = StudioColorTab.Wheel
            }
            for (shape in listOf("CIRCLE", "TRIANGLE")) {
                state.wheelShape = shape
                panel.click(190f, 190f)
                assertTrue(state.color.alpha > 0f)
            }
            state.colorTab = StudioColorTab.Sliders
            panel.click(0f, 0f)
            for (channel in "HSVRGBCMYK") assertTrue(panel.text(channel.toString()).boundsInRoot.height > 0f)
            state.colorTab = StudioColorTab.Harmony
            panel.click(0f, 0f)
            panel.click(Res.string.harmony_save)
            assertEquals(2, state.palettes.current?.colors?.size)
        }
    }

    @Test fun shadingSamplesDoNotFeedBackIntoTheBaseAndTheTrioUsesTheSamePalette() {
        val state = StudioState().apply { colorTab = StudioColorTab.Harmony }
        val original = state.color
        Panel(380, 650) { StudioColorPanel(state) }.use { panel ->
            panel.click(Res.string.color_harmony_subtab_sphere)
            assertEquals(original, state.sphereBase)
            panel.click(235f, 124f)
            assertNotEquals(original, state.color)
            panel.click(130f, 219f)
            assertEquals(original, state.sphereBase)
            panel.click(Res.string.harmony_save)
            val saved = assertNotNull(state.palettes.current)
            assertEquals(runBlocking { getString(Res.string.color_harmony_subtab_sphere) }, saved.name)
            val colors = saved.colors
            assertEquals(3, colors.size)
            assertEquals(original.paletteHex(), colors[1])
            panel.click(Res.string.color_sphere_base)
            assertEquals(state.color, state.sphereBase)
            panel.click(Res.string.color_harmony_subtab_wheel)
            assertFalse(state.shadingSphere)
        }
    }

    @Test fun groupDetailsFlattenTheWholeBranchInsteadOfTheAdjacentLayer() {
        val state = StudioState().apply {
            document = StudioDocument(
                64, 64, listOf(
                    StudioLayer(1, "Ink", true, false, 255, node = LayerNode(depth = 1)),
                    StudioLayer(2, "Stack", true, false, 255, node = LayerNode(LayerKind.Group)),
                ), 1, false, false, false,
            )
        }
        val edits = mutableListOf<LayerEdit>()
        Panel(380, 840) { StudioLayers(state, {}, edits::add) }.use { panel ->
            val point = panel.text("Stack").boundsInRoot.center
            panel.click(point.x + 120f, point.y)
            panel.click(Res.string.layer_op_merge_group)
            assertEquals(LayerEdit.Node(1, NodeAction.FlattenGroup), edits.single())
        }
    }

    @Test fun filterMenuOpensTheCatalogAndSearchRespectsFocus() {
        val state = StudioState().apply {
            document = StudioDocument(
                64, 64, listOf(StudioLayer(1, "Ink", true, false, 255)), 0, false, false, false,
            )
        }
        val requests = mutableListOf<LayerAdjustment?>()
        Panel(360, 460) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                CompositionLocalProvider(LocalLayerFilter provides { node ->
                    assertEquals(0, node.index)
                    assertEquals(NodeAction.AddAdjustment, node.action)
                    assertTrue(node.name.isNotBlank())
                    requests.add(LayerAdjustment.decode(node.value))
                }) { StudioLayers(state, {}, {}) }
            }
        }.use { panel ->
            panel.click(Res.string.layer_more_types)
            panel.settleBrushTab()
            panel.click(Res.string.layer_type_filter)
            panel.settleBrushTab()
            assertTrue(requests.isEmpty())
            panel.click(Res.string.filter_cat_adjust_color)
            panel.click(Res.string.filter_name_hsv)
            assertEquals(LayerAdjustment.Hsv, requests.single())
            panel.click(Res.string.common_back)
            panel.click(Res.string.common_search)
            panel.type("missing-filter-74219")
            panel.settleBrushTab()
            assertTrue(state.editingText)
            panel.text(runBlocking { getString(Res.string.filter_search_empty) })
            for ((label, filter) in listOf(
                Res.string.filter_name_gaussian_blur to LayerAdjustment.Gaussian,
                Res.string.filter_name_defocus to LayerAdjustment.Defocus,
                Res.string.filter_name_motion_blur to LayerAdjustment.MotionBlur,
            )) {
                panel.type(runBlocking { getString(label) })
                panel.settleBrushTab()
                panel.click(label)
                assertEquals(filter, requests.last())
            }
            panel.type(runBlocking { getString(Res.string.filter_name_gradient_map) })
            panel.settleBrushTab()
            panel.click(Res.string.filter_name_gradient_map)
            assertEquals(LayerAdjustment.GradientMap, requests.last())
            panel.type(runBlocking { getString(Res.string.filter_desc_noise) })
            panel.settleBrushTab()
            panel.click(Res.string.filter_name_noise)
            assertEquals(LayerAdjustment.Noise, requests.last())
            panel.click(Res.string.common_cancel)
            assertFalse(state.editingText)
            panel.click(Res.string.common_back)
            panel.text("Ink")
        }
    }

    @Test fun paintDetailsAndDirectFilterLibraryUseTheSameEditorWithoutCreatingANode() {
        val layer = StudioLayer(1, "Ink", true, false, 255)
        val state = StudioState().apply {
            document = StudioDocument(128, 96, listOf(layer), 0, false, false, false)
        }
        val opened = mutableListOf<Command>()
        Panel(380, 520) { StudioLayers(state, opened::add, { fail("Unexpected node edit") }) }.use { panel ->
            val point = panel.text("Ink").boundsInRoot.center
            panel.click(point.x + 120f, point.y)
            panel.click(Res.string.layer_filters_and_color)
            assertEquals(listOf(Command.Filters), opened)
        }
        val previews = mutableListOf<PixelFilterPreview>()
        val applied = mutableListOf<PixelFilterPlan>()
        Panel(860, 620) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                CanvasFilterOverlay(state, remember {
                    StudioCanvasFilter(
                        state.document, state.filterTargets(), { null },
                        previews::add, applied::add, { fail("Unexpected dismissal") },
                    )
                })
            }
        }.use { panel ->
            panel.click(Res.string.common_search)
            panel.type(runBlocking { getString(Res.string.filter_name_gradient_map) })
            panel.settleBrushTab()
            panel.click(Res.string.filter_name_gradient_map)
            panel.settleBrushTab()
            val plan = previews.last().filter
            assertEquals(LayerAdjustment.GradientMap.encode(), plan.value)
            assertEquals(LayerAdjustment.GradientMap, plan.mapping?.filter)
            assertTrue(applied.isEmpty())
            panel.click(Res.string.common_apply)
            assertEquals(plan, applied.single())
            assertEquals(listOf(layer), state.document.layers)
        }
        val mask = layer.copy(node = LayerNode(maskEnabled = true, maskSelected = true))
        state.document = state.document.copy(layers = listOf(mask))
        assertFalse(state.available(Command.Filters))
    }

    @Test fun portraitFilterEditorOpensTheSharedControlDrawerAndDiscardsTheDraft() {
        val layer = LayerNode(LayerKind.Adjustment, argument = LayerAdjustment.Luminosity.encode())
        val state = StudioState().apply {
            document = StudioDocument(
                64, 64, listOf(
                    StudioLayer(1, "Ink", true, false, 255),
                    StudioLayer(2, "Light", true, false, 255, node = layer),
                ), 1, false, false, false,
            )
        }
        val previews = mutableListOf<LayerFilterPreview>()
        var cancelled = false
        Panel(340, 650) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                CanvasFilterOverlay(state, remember {
                    StudioCanvasFilter.layer(
                        state.document, 1, { null }, previews::add,
                        apply = { fail("Discard should leave the layer stack unchanged") },
                        dismiss = { cancelled = true },
                    )
                })
            }
        }.use { panel ->
            assertEquals(LayerAdjustment.Luminosity.encode(), previews.last().node.value)
            panel.click(Res.string.filter_params)
            panel.click(Res.string.filter_lum_opacity_default)
            assertEquals(LayerAdjustment.Luminosity.encode(listOf(1)), previews.last().node.value)
            panel.click(Res.string.common_discard)
            assertTrue(cancelled)
        }
    }

    @Test fun adjustmentDialogPreviewsExistingValuesAndAppliesOnlyWhenRequested() {
        val orig = LayerAdjustment.Temperature.encode(listOf(-20, 31))
        val filter = LayerNode(LayerKind.Adjustment, argument = orig)
        val state = StudioState().apply {
            document = StudioDocument(
                64, 64, listOf(
                    StudioLayer(1, "Ink", true, false, 255),
                    StudioLayer(2, "Result", true, false, 255, node = filter),
                ), 1, false, false, false,
            )
        }
        val previews = mutableListOf<LayerFilterPreview>()
        val applied = mutableListOf<LayerEdit.Node>()
        Panel(900, 840) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                CanvasFilterOverlay(state, remember {
                    StudioCanvasFilter.layer(
                        state.document, 1, { null }, previews::add, applied::add, {},
                    )
                })
            }
        }.use { panel ->
            panel.settleBrushTab()
            assertEquals(orig, previews.last().node.value)
            val hold = panel.text(runBlocking { getString(Res.string.filter_compare_diff) }).boundsInRoot.center
            panel.pointer(PointerEventType.Press, hold)
            assertTrue(previews.last().original)
            panel.pointer(PointerEventType.Release, hold)
            assertFalse(previews.last().original)
            panel.click(Res.string.reset)
            assertEquals(LayerAdjustment.Temperature.encode(), previews.last().node.value)
            assertTrue(applied.isEmpty())
            panel.click(Res.string.common_apply)
            assertEquals(previews.last().node, applied.single())
        }
    }

    @Test fun layerLabelsWrapOnNarrowPanelsAndAllowClearingTheColor() {
        for (width in listOf(188, 300)) {
            val label = mutableStateOf(0)
            Panel(width, 120) {
                PaintingLayerLabels(label.value) { label.value = it }
            }.use { panel ->
                fun center(name: StringResource): Offset {
                    val description = runBlocking { getString(name) }
                    return panel.control {
                        it.getOrNull(SemanticsProperties.ContentDescription)?.contains(description) == true
                    }.boundsInRoot.center
                }
                val none = center(Res.string.layer_label_none)
                val last = center(Res.string.layer_label_gray)
                assertEquals(width == 188, last.y > none.y)
                panel.click(Res.string.layer_label_gray)
                assertEquals(8, label.value)
                panel.click(Res.string.layer_label_none)
                assertEquals(0, label.value)
            }
        }
    }

    @Test fun layerDetailsUseTheCurrentLayerForColorDuplicationVisibilityAndSelection() {
        val source = StudioLayer(2, "Ink", true, false, 255, colorLabel = 1)
        val state = StudioState().apply {
            document = StudioDocument(
                64, 64, listOf(StudioLayer(1, "Paper", true, false, 255), source), 1, false, false, false,
            )
        }
        val edits = mutableListOf<LayerEdit>()
        val commands = mutableListOf<Command>()
        var closed = 0
        Panel(300, 474) {
            StudioLayerPanel(state, commands::add, edits::add, closeQuickDetails = { closed++ })
        }.use { panel ->
            panel.click(Res.string.layer_label_red)
            assertTrue(edits.isEmpty())
            panel.click(Res.string.layer_label_blue)
            assertEquals(LayerEdit.ColorLabel(1, 5), edits.single())
            panel.click(Res.string.layer_op_duplicate)
            assertEquals(Command.Duplicate, commands.single())
            val column = panel.control { SemanticsProperties.VerticalScrollAxisRange in it }
            assertTrue(column.config[SemanticsActions.ScrollBy].action?.invoke(0f, 1000f) == true)
            panel.settleBrushTab()
            panel.click(Res.string.layer_visible)
            assertEquals(LayerEdit.Show(1, false), edits.last())
            panel.click(Res.string.layer_op_select_from_layer)
            assertEquals(LayerEdit.FromLayer(1), edits.last())
            assertEquals(1, closed)
        }
    }

    @Test fun backgroundPickerUsesTheProtectedPaperColorAndConfirmsOnceFromTheQuickPanel() {
        val paper = StudioLayer(
            1, "Paper", false, true, 255, isBackground = true, backgroundColor = 0xff123456.toInt(),
        )
        val state = StudioState().apply {
            document = StudioDocument(64, 64, listOf(paper), 0, false, false, false)
            color = Color.Blue
            colorTab = StudioColorTab.Palette
        }
        val edits = mutableListOf<LayerEdit>()
        Panel(390, 640) {
            StudioTheme(state, painting = true) { StudioLayerPanel(state, {}, edits::add, closeQuickDetails = {}) }
        }.use { panel ->
            panel.text(runBlocking { getString(Res.string.layer_bg_settings_title) })
            panel.text("#123456")
            val blendLabel = runBlocking { getString(Res.string.style_blend) }
            assertNull(panel.findControl { cfg ->
                cfg.getOrNull(SemanticsProperties.Text)?.any { it.text == blendLabel } == true
            })
            fun pick() {
                panel.click(Res.string.layer_bg_color)
                panel.settleDialog()
                panel.text(runBlocking { getString(Res.string.layer_bg_set_dialog_title) })
                val swatch = panel.control { cfg ->
                    cfg.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith("#152031") } == true
                }.boundsInRoot.center
                panel.click(swatch.x, swatch.y)
                panel.text("#152031")
            }
            pick()
            panel.click(Res.string.common_cancel)
            panel.settleDialog()
            assertTrue(edits.isEmpty())
            pick()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals(LayerEdit.Node(0, NodeAction.SetBackground, 0xff152031.toInt()), edits.single())
            assertEquals(Color.Blue, state.color)
            pick()
            state.document = state.document.copy(layers = listOf(paper.copy(backgroundColor = null)))
            panel.settleDialog()
            val label = runBlocking { getString(Res.string.layer_bg_color) }
            assertNull(panel.findControl { cfg ->
                cfg.getOrNull(SemanticsProperties.Text)?.any { it.text == label || it.text == "#152031" } == true
            })
            assertEquals(1, edits.size)
        }
    }

    @Test fun fillLayerPickerPreservesTheBrushAndOnlyConfirmsChangedRgb() {
        val fill = LayerNode(LayerKind.Fill, argument = 0x60123456)
        val layer = StudioLayer(1, "Fill", true, false, 255, node = fill)
        val state = StudioState().apply {
            document = StudioDocument(64, 64, listOf(layer), 0, false, false, false)
            color = Color.Blue
            previousColor = Color.Yellow
            colorTab = StudioColorTab.Palette
        }
        val edits = mutableListOf<LayerEdit>()
        Panel(390, 640) {
            StudioTheme(state, painting = true) { StudioLayerPanel(state, {}, edits::add, closeQuickDetails = {}) }
        }.use { panel ->
            fun open() {
                panel.click(Res.string.layer_fill_color)
                panel.settleDialog()
                panel.text("#123456")
            }
            open()
            val swatch = panel.control { config ->
                config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith("#152031") } == true
            }.boundsInRoot.center
            panel.click(swatch.x, swatch.y)
            panel.text("#152031")
            panel.click(Res.string.common_cancel)
            panel.settleDialog()
            open()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertTrue(edits.isEmpty())
            open()
            val hex = panel.text("#123456").boundsInRoot.center
            panel.click(hex.x, hex.y)
            panel.settleDialog()
            panel.type("#AA44EE")
            panel.click(Res.string.confirm)
            panel.settleDialog()
            panel.text("#AA44EE")
            assertTrue(edits.isEmpty())
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals(LayerEdit.Node(0, NodeAction.SetFill, 0x60AA44EE), edits.single())
            assertEquals(Color.Blue, state.color)
            assertEquals(Color.Yellow, state.previousColor)
            assertFalse(state.editingText)
            state.document = state.document.copy(layers = listOf(layer.copy(locked = true)))
            panel.settleDialog()
            panel.click(Res.string.layer_fill_color)
            panel.settleDialog()
            assertNull(panel.findControl { cfg ->
                cfg.getOrNull(SemanticsProperties.Text)?.any { it.text == "#123456" } == true
            })
        }
    }

    @Test fun layerDetailsOpacityKeypadOnlyCommitsOnConfirm() {
        val state = StudioState().apply {
            document = StudioDocument(
                64, 64, listOf(StudioLayer(1, "Ink", true, false, 255)), 0, false, false, false,
            )
        }
        val edits = mutableListOf<LayerEdit>()
        Panel(300, 524) {
            StudioTheme(state, painting = true) {
                StudioLayerPanel(state, {}, edits::add, closeQuickDetails = {})
            }
        }.use { panel ->
            fun enter() {
                val readout = panel.text("100%").boundsInRoot.center
                panel.click(readout.x, readout.y)
                panel.settleDialog()
                val digit = panel.text("7").boundsInRoot.center
                panel.click(digit.x, digit.y)
            }
            enter()
            panel.click(Res.string.cancel)
            panel.settleDialog()
            assertTrue(edits.isEmpty())
            enter()
            panel.click(Res.string.confirm)
            assertEquals(LayerEdit.Opacity(0, 18), edits.single())
        }
    }

    @Test fun layerSelectionDialogCommitsOnlyAnExplicitModeAndAcceptsGroupsAndMasks() {
        val state = StudioState()
        val edits = mutableListOf<LayerEdit>()
        var closed = 0
        val modes = listOf(
            Res.string.selection_mode_replace, Res.string.selection_op_add,
            Res.string.selection_op_subtract, Res.string.selection_op_intersect,
        )
        val sources = listOf(
            LayerNode(), LayerNode(LayerKind.Group), LayerNode(maskEnabled = true, maskSelected = true),
            LayerNode(LayerKind.Clone),
        )
        for ((mode, node) in sources.withIndex()) {
            val paper = StudioLayer(1, "Paper", true, false, 255, node = LayerNode(depth = if (node.group) 1 else 0))
            val source = StudioLayer(2, "Ink", true, false, 255, node = node)
            state.document = StudioDocument(
                64, 64, listOf(paper, source), 1, false, false, false, CanvasArea(0, 0, 4, 4),
            )
            Panel(380, 840) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    StudioLayerPanel(state, {}, edits::add, closeQuickDetails = { closed++ })
                }
            }.use { panel ->
                val action = if (node.group) Res.string.layer_op_select_from_group else
                    Res.string.layer_op_select_from_layer
                panel.click(action)
                panel.settleDialog()
                panel.click(Res.string.common_cancel)
                panel.settleDialog()
                assertEquals(mode, edits.size)
                assertEquals(mode, closed)
                panel.click(action)
                panel.settleDialog()
                panel.click(modes[mode])
                assertEquals(LayerEdit.FromLayer(1, mode), edits.last())
                assertEquals(mode + 1, closed)
            }
        }
    }

    @Test fun adjustmentLayerDetailsOpenTheEditorAndProtectPaintOnlyActions() {
        val filter = LayerNode(LayerKind.Adjustment, argument = LayerAdjustment.Invert.encode())
        val state = StudioState().apply {
            document = StudioDocument(
                64, 64, listOf(
                    StudioLayer(1, "Ink", true, false, 255),
                    StudioLayer(2, "Result", true, false, 255, node = filter),
                ), 1, false, false, false,
            )
        }
        assertTrue(state.available(Command.Filters))
        assertTrue(state.available(Command.Invert))
        for (command in listOf(Command.Copy, Command.Tone, Command.MergeDown, Command.Animation)) {
            assertFalse(state.available(command))
        }
        val actions = mutableListOf<Pair<Int, NodeAction>>()
        val edits = mutableListOf<LayerEdit>()
        Panel(380, 840) {
            CompositionLocalProvider(LocalLayerFilter provides { actions.add(it.index to it.action) }) {
                StudioLayers(state, {}, edits::add)
            }
        }.use { panel ->
            val point = panel.text("Result").boundsInRoot.center
            panel.click(point.x + 120f, point.y)
            panel.click(Res.string.layer_op_select_from_layer)
            assertTrue(edits.isEmpty())
            panel.click(Res.string.layer_filter_adjust_title)
            assertEquals(listOf(1 to NodeAction.SetAdjustment), actions)
        }
    }

    @Test fun layerHeaderAndDetailsSetTheSameAlphaMode() {
        val state = StudioState().apply {
            document = StudioDocument(
                64, 64, listOf(StudioLayer(1, "Base", true, false, 255), StudioLayer(2, "Ink", true, false, 255)),
                1, false, false, false,
            )
        }
        val edits = mutableListOf<LayerEdit>()
        fun mode(alpha: LayerAlpha): LayerEdit = LayerEdit.Node(1, NodeAction.SetAlpha, alpha.code)
        Panel(380, 840) { StudioLayers(state, {}, edits::add) }.use { panel ->
            panel.click(Res.string.layer_op_clip)
            assertEquals(mode(LayerAlpha.Clip), edits.single())
            val point = panel.text("Ink").boundsInRoot.center
            panel.click(point.x + 120f, point.y)
            panel.click(Res.string.layer_op_alpha_inherit)
            assertEquals(mode(LayerAlpha.Inherit), edits.last())
        }
        state.layerHeaderInheritAlpha = true
        Panel(380, 400) { StudioLayers(state, {}, edits::add) }.use { panel ->
            panel.click(Res.string.layer_op_alpha_inherit)
            assertEquals(listOf(mode(LayerAlpha.Clip), mode(LayerAlpha.Inherit), mode(LayerAlpha.Inherit)), edits)
        }
    }

    @Test fun activeLayerOpensSharedSettingsAndOnlyDesktopBlendModesAreOffered() {
        val state = StudioState().apply {
            document = StudioDocument(
                128, 128, listOf(StudioLayer(1, "Paper", true, false, 255)), 0, false, false, false,
            )
        }
        val edits = mutableListOf<LayerEdit>()
        Panel(380, 520) { StudioLayers(state, {}, edits::add) }.use { panel ->
            val point = panel.text("Paper").boundsInRoot.center
            // A name click waits for a possible double click. The row itself opens details immediately.
            panel.click(point.x + 120f, point.y)
            // The Filters & Adjustments row moves Alpha Lock below the fold on short screens.
            fun scrollDetails(delta: Float) {
                val column = panel.control { SemanticsProperties.VerticalScrollAxisRange in it }
                assertTrue(column.config[SemanticsActions.ScrollBy].action?.invoke(0f, delta) == true)
                panel.settleBrushTab()
            }
            scrollDetails(160f)
            panel.click(Res.string.layer_op_alpha_lock)
            assertEquals(LayerEdit.AlphaLock(0, true), edits.single())
            scrollDetails(-160f)
            panel.click(Res.string.style_blend)
            panel.click(Res.string.blend_multiply)
            assertEquals(LayerEdit.Blend(0, LayerMode.Multiply), edits.last())
            panel.click(Res.string.common_back)
            panel.click(Res.string.common_back)
            assertTrue(panel.text("Paper").boundsInRoot.width > 0f)
        }
    }

    @Test fun inactiveLayerUsesSharedBlendListAndTracksTheLayerWhenReordered() {
        val state = StudioState().apply {
            val layers = listOf(
                StudioLayer(7, "Ink", true, false, 255, blend = LayerMode.Multiply),
                StudioLayer(8, "Paper", true, false, 255),
            )
            document = StudioDocument(128, 128, layers, 1, false, false, false)
        }
        val edits = mutableListOf<LayerEdit>()
        Panel(380, 520) { StudioLayers(state, {}, edits::add) }.use { panel ->
            panel.click(Res.string.blend_multiply)
            state.document = state.document.copy(layers = state.document.layers.reversed(), active = 0)
            panel.click(0f, 0f)
            panel.click(Res.string.blend_screen)
            assertEquals(LayerEdit.Blend(1, LayerMode.Screen), edits.single())
            panel.click(Res.string.common_back)
            assertTrue(panel.text("Ink").boundsInRoot.width > 0f)
        }
    }

    @Test fun customNamesLocateTheBrushAndPreserveTheStableIdAcrossRenames() {
        val state = StudioState()
        val manager = StudioBrushLibrary(state)
        state.presets.names = listOf("b)_Basic-1.kpp", "Ink_line.kpp")
        state.presets.select = { state.presets.active = StudioPreset(it, .6f, 0f, .1f) }
        assertTrue(manager.folder("Sketchbook"))
        val folder = state.presets.category
        assertTrue(manager.create("Cloud pen"))
        val id = assertNotNull(state.activePreset).filename
        state.presets.select("Ink_line.kpp")
        Panel(360, 380) { StudioPresetBrowser(state) {} }.use { panel ->
            val point = panel.text("Cloud pen").boundsInRoot.center
            panel.click(point.x, point.y)
            assertEquals(id, state.activePreset?.filename)
            panel.click(Res.string.brush_fav_add)
            assertEquals(setOf(id), state.presets.favorites)
            assertTrue(manager.rename(id, "Storm pen"))
            panel.click(Res.string.brush_tab_fav)
            val renamed = panel.control {
                it.getOrNull(SemanticsProperties.Text)?.any { line -> line.text.startsWith("Storm pen") } == true
            }
            assertTrue(renamed.boundsInRoot.width > 0f)
            panel.click(Res.string.brush_locate_current_preset)
            assertEquals(folder, state.presets.category)
            assertEquals(id, state.activePreset?.filename)
        }
    }

    @Test fun brushSearchCanBroadenTheCategoryAndReleasesItsShortcutGuard() {
        val state = StudioState().apply {
            presets.names = listOf("Basic_circle.kpp", "Ink_line.kpp")
            presets.translations = mapOf("Ink_line.kpp" to "Fine nib")
        }
        Panel(440, 520) { StudioPresetBrowser(state) {} }.use { panel ->
            panel.click(Res.string.brush_cat_basic)
            panel.click(Res.string.brush_search_hint)
            assertTrue(state.editingText)
            panel.type("  NIB ")
            val all = runBlocking { getString(Res.string.brush_search_in_all_count, 1) }
            val point = panel.text(all).boundsInRoot.center
            panel.click(point.x, point.y)
            // Stroke views place the translated name and category on the same line as the title.
            val translated = panel.control {
                it.getOrNull(SemanticsProperties.Text)?.any { line ->
                    line.text.startsWith("Ink_line") && line.text.contains("Fine nib")
                } == true
            }
            assertTrue(translated.boundsInRoot.width > 0f)
            panel.type("unknown name")
            val empty = runBlocking { getString(Res.string.brush_search_empty_title) }
            assertTrue(panel.text(empty).boundsInRoot.width > 0f)
            panel.click(Res.string.brush_search_clear)
            assertTrue(panel.text("Basic_circle").boundsInRoot.width > 0f)
            assertTrue(state.editingText)
            panel.click(Res.string.common_cancel)
            assertFalse(state.editingText)
            panel.click(Res.string.brush_search_hint)
            assertTrue(state.editingText)
        }
        assertFalse(state.editingText)
    }

    @Test fun everyLibraryLayoutCanSelectAPresetAndOnlyStrokeLayoutsRequestAPreview() {
        for (mode in BrushPanelViewMode.entries) {
            val rendered = mutableListOf<String>()
            var selected = ""
            val state = StudioState().apply {
                presets.names = listOf("Ink_line.kpp")
                presets.mode = mode
                presets.stroke = { name, _ -> rendered += name; null }
                presets.select = { selected = it }
            }
            Panel(360, 320) { StudioPresetBrowser(state) {} }.use { panel ->
                val point = panel.text("Ink_line").boundsInRoot.center
                panel.click(point.x, point.y)
                assertEquals("Ink_line.kpp", selected, mode.name)
                assertEquals(if (mode.showsStrokePreview) listOf(selected) else emptyList(), rendered, mode.name)
            }
        }
    }

    @Test fun presetPageBindsTheSharedIconAndAttributionWithoutRequiringPrecisionSupport() {
        val id = "Basic_circle.kpp"
        val digest = "a".repeat(64)
        var loaded: String? = null
        val state = StudioState().apply {
            presets.names = listOf(id)
            presets.active = StudioPreset(id, .64f, 0f, .1f)
            presets.importThumbnail = { _, choose -> choose(digest) }
            presets.customThumbnail = { loaded = it; null }
            document = document.copy(width = 151, height = 90)
        }
        Panel(820, 960) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
        }.use { panel ->
            panel.click(Res.string.brush_studio_tab_engine)
            panel.settleBrushTab()
            assertTrue(panel.text("Krita").boundsInRoot.width > 0f)
            val locked = runBlocking { getString(Res.string.brush_studio_prop_builtin_locked) }
            assertTrue(panel.text(locked).boundsInRoot.width > 0f)
            val limit = runBlocking { getString(Res.string.brush_studio_engine_max_size_by_canvas) }
            assertTrue(panel.text(limit).boundsInRoot.width > 0f)
            assertFalse(SemanticsActions.OnClick in panel.text("75.5 px").config)
            state.brushSizeScalesWithCanvas = false
            panel.settleBrushTab()
            assertTrue(SemanticsActions.OnClick in panel.text("512 px").config)
            panel.click(Res.string.brush_studio_import_thumbnail)
            assertEquals(digest, state.presets.catalog.icons[id])
            assertEquals(digest, loaded)
        }
    }

    @Test fun libraryStartsAtFirstPresetAndRemembersLocatedPositionAcrossCategoryChanges() {
        val state = StudioState().apply {
            presets.names = List(40) { "Basic$it.kpp" } + "Ink.kpp"
            presets.active = StudioPreset("Basic27.kpp", .9f, 0f, .1f)
        }
        val active = "Basic27  " + runBlocking { getString(Res.string.brush_in_use_hint) }
        Panel(360, 320) { StudioPresetBrowser(state) {} }.use { panel ->
            panel.click(Res.string.brush_cat_basic)
            assertTrue(panel.text("Basic0").boundsInRoot.width > 0f)
            panel.click(Res.string.brush_locate_current_preset)
            assertTrue(panel.text(active).boundsInRoot.width > 0f)
            panel.click(Res.string.brush_tab_all)
            assertTrue(panel.text("Basic0").boundsInRoot.width > 0f)
            panel.click(Res.string.brush_cat_basic)
            assertTrue(panel.text(active).boundsInRoot.width > 0f)
        }
        Panel(360, 320) { StudioPresetBrowser(state) {} }.use { panel ->
            assertTrue(panel.text(active).boundsInRoot.width > 0f)
        }
    }

    @Test fun selectingAPresetTwiceOpensTheSharedBrushParameters() {
        val state = StudioState().apply {
            kritaAvailable = true
            presets.names = listOf("Basic_circle.kpp", "Basic_mix.kpp")
            presets.select = { presets.active = StudioPreset(it, .64f, 0f, .1f) }
        }
        Panel(380, 640) {
            // Exercise disabled motion too. Other brush scenarios keep the animated transition.
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushPanel(state) }
        }.use { panel ->
            panel.click(Res.string.brush_cat_basic)
            panel.click(Res.string.brush_fav_add)
            panel.click(Res.string.brush_tab_fav)
            assertEquals(setOf("Basic_circle.kpp"), state.presets.favorites)
            panel.click(Res.string.brush_tab_all)
            val title = panel.text("Basic_mix").boundsInRoot.center
            panel.click(title.x, title.y)
            assertEquals("Basic_mix.kpp", state.activePreset?.filename)
            panel.click(title.x, title.y)
            assertTrue(panel.text("64%").boundsInRoot.width > 0f)
            panel.click(Res.string.brush_card_open_studio)
            panel.settleBrushTab()
            assertTrue(panel.text("64%").boundsInRoot.width > 0f)
            panel.click(Res.string.brush_studio_tab_tip)
            panel.settleBrushTab()
            assertTrue(panel.text("10%").boundsInRoot.width > 0f)
            panel.click(Res.string.preset_library)
            panel.click(Res.string.common_back)
            assertTrue(panel.text("Basic_circle").boundsInRoot.width > 0f)
        }
    }

    private fun customAssetLabel(name: String) = runBlocking {
        getString(Res.string.brush_studio_asset_custom_prefix, name)
    }

    @Test fun textureAndTipPickersReportImportsAndPreserveSelectionOnCancelOrFailure() {
        for (pattern in listOf(true, false)) {
            val filename = "rp_${if (pattern) "p" else "b"}_${"a".repeat(64)}.png"
            val library = StudioPresets()
            val selections = mutableListOf<String>()
            var attempts = 0
            val choose: (String, (String?) -> Unit) -> Unit = { _, result ->
                when (++attempts) {
                    1 -> Unit // File dialog cancelled.
                    4 -> result(null)
                    else -> {
                        val entry = mapOf(filename to "Stencil")
                        if (pattern) library.customPatterns = entry else library.customMaskTips = entry
                        result(filename)
                    }
                }
            }
            if (pattern) library.importPattern = choose else library.importMaskTip = choose
            val button = if (pattern) Res.string.brush_studio_pattern_import else Res.string.brush_studio_tip_import_btn
            val success = runBlocking {
                if (pattern) getString(Res.string.brush_studio_pattern_toast_imported, "Stencil.png")
                else getString(Res.string.brush_studio_toast_tip_imported)
            }
            val failure = runBlocking {
                if (pattern) getString(Res.string.brush_studio_pattern_toast_failed)
                else getString(Res.string.brush_studio_toast_tip_import_failed)
            }
            Panel(720, 560) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    val selected = remember { mutableStateOf("") }
                    val select = { name: String ->
                        selections += name
                        selected.value = name
                    }
                    val dismiss: () -> Unit = { fail("Import should keep the picker open") }
                    if (pattern) StudioPatternPicker(library, selected.value, select, dismiss)
                    else StudioBrushTipPicker(library, selected.value, select, dismiss)
                }
            }.use { panel ->
                panel.settleDialog()
                panel.click(button)
                panel.settleDialog()
                assertEquals(1, attempts)
                assertTrue(selections.isEmpty())
                assertNull(panel.findControl { config ->
                    config.getOrNull(SemanticsProperties.Text)?.any { it.text == success || it.text == failure } == true
                })
                repeat(2) {
                    panel.click(button)
                    panel.settleDialog()
                    panel.text(success)
                }
                panel.click(button)
                panel.settleDialog()
                panel.text(failure)
                assertEquals(listOf(filename, filename), selections)
            }
        }
    }

    @Test fun overlappingImportsIgnoreOlderResultsButNotABusyClick() {
        val library = StudioPresets()
        val callbacks = mutableListOf<(String?) -> Unit>()
        library.importMaskTip = { _, done -> callbacks += done }
        val importer = StudioPickerImport(library, pattern = false)
        val selections = mutableListOf<String>()
        val choose = assertNotNull(importer.action("Import") { selections += it })
        choose()
        choose()
        callbacks[1]("Second.png")
        callbacks[0]("First.png")
        choose()
        library.importMaskTip = { _, _ -> }
        assertNotNull(importer.action("Import") { selections += it }).invoke()
        callbacks[2]("Third.png")
        assertEquals(listOf("Second.png", "Third.png"), selections)
    }

    @Test fun aLateImportCannotOverrideATileSelectionOrAClosedPicker() {
        for (field in listOf(PresetField.Pattern, PresetField.Tip, PresetField.MaskTip)) {
            val pattern = field == PresetField.Pattern
            val builtin = if (pattern) "Linen.pat" else "A_Linen.gbr"
            val library = StudioPresets()
            val open = mutableStateOf(true)
            val selections = mutableListOf<String>()
            val callbacks = mutableListOf<(String?) -> Unit>()
            if (pattern) {
                library.patterns = listOf(builtin)
                library.importPattern = { _, done -> callbacks += done }
            } else {
                library.maskTips = listOf(builtin)
                library.importMaskTip = { _, done -> callbacks += done }
            }
            val button = if (pattern) Res.string.brush_studio_pattern_import else Res.string.brush_studio_tip_import_btn
            Panel(720, 560) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    val select = { file: String -> selections += file }
                    val dismiss = { open.value = false }
                    if (open.value) {
                        if (pattern) StudioPatternPicker(library, "", select, dismiss)
                        else StudioBrushTipPicker(library, "", select, dismiss, automatic = field == PresetField.MaskTip)
                    }
                }
            }.use { panel ->
                panel.settleDialog()
                panel.click(button)
                val tile = panel.text("Linen").boundsInRoot.center
                panel.click(tile.x, tile.y)
                assertFalse(open.value)
                assertEquals(listOf(builtin), selections)
                panel.settleDialog()
                open.value = true
                panel.settleDialog()
                panel.click(button)
                val entry = mapOf("Stencil.png" to "Stencil")
                if (pattern) library.customPatterns = entry else library.customMaskTips = entry
                callbacks[0]("Stencil.png")
                panel.settleDialog()
                panel.text(customAssetLabel("Stencil"))
                assertEquals(listOf(builtin), selections)
                panel.click(Res.string.common_close)
                assertFalse(open.value)
                callbacks[1]("Late.png")
                assertEquals(listOf(builtin), selections)
            }
        }
    }

    @Test fun textureAndBothTipPickersKeepTheirCategoryWhenImportChangesTheSelection() {
        for (field in listOf(PresetField.Pattern, PresetField.Tip, PresetField.MaskTip)) {
            val pattern = field == PresetField.Pattern
            val builtin = if (pattern) "Linen.pat" else "A_Linen.gbr"
            val library = StudioPresets()
            val selected = mutableStateOf(builtin)
            var dismissed = false
            val choose: (String, (String?) -> Unit) -> Unit = { _, result ->
                val custom = if (pattern) library.customPatterns else library.customMaskTips
                val name = if (custom.isEmpty()) "Stencil" else "Stripes"
                val file = "$name.png"
                val next = custom + (file to name)
                if (pattern) library.customPatterns = next else library.customMaskTips = next
                result(file)
            }
            if (pattern) {
                library.patterns = listOf(builtin)
                library.importPattern = choose
            } else {
                library.maskTips = listOf(builtin)
                library.importMaskTip = choose
            }
            val button = if (pattern) Res.string.brush_studio_pattern_import else Res.string.brush_studio_tip_import_btn
            Panel(720, 560) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    val select = { file: String -> selected.value = file }
                    val dismiss = { dismissed = true }
                    if (pattern) StudioPatternPicker(library, selected.value, select, dismiss)
                    else StudioBrushTipPicker(
                        library, selected.value, select, dismiss, automatic = field == PresetField.MaskTip,
                    )
                }
            }.use { panel ->
                fun assertHidden(label: String) {
                    assertNull(panel.findControl {
                        it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true
                    }, "$field should hide $label")
                }
                panel.settleDialog()
                panel.click(Res.string.brush_studio_tip_filter_custom)
                panel.click(button)
                panel.settleDialog()
                assertEquals("Stencil.png", selected.value)
                panel.text(customAssetLabel("Stencil"))
                assertHidden("Linen")

                panel.click(Res.string.brush_studio_tip_filter_builtin)
                panel.click(button)
                panel.settleDialog()
                assertEquals("Stripes.png", selected.value)
                panel.text("Linen")
                assertHidden(customAssetLabel("Stripes"))
                assertFalse(dismissed)

                panel.click(Res.string.brush_studio_tip_filter_custom)
                panel.text(customAssetLabel("Stripes"))
                val first = panel.text(customAssetLabel("Stencil")).boundsInRoot.center
                panel.click(first.x, first.y)
                assertEquals("Stencil.png", selected.value)
                assertTrue(dismissed)
            }
        }
    }

    @Test fun workbenchBackDismissesTextureMaskTipAndRevertBeforeLeaving() {
        val state = StudioState()
        var exits = 0
        var back: (() -> Unit)? = null
        Panel(860, 1200) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioBrushWorkbench(state, onBack = { exits++ }, registerBack = { back = it })
            }
        }.use { panel ->
            fun dismiss(label: StringResource) {
                panel.settleDialog()
                val value = runBlocking { getString(label) }
                fun control() = panel.findControl {
                    it.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true ||
                        it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == value } == true
                }
                assertNotNull(control(), value)
                assertNotNull(back).invoke()
                panel.settleDialog()
                assertNull(control(), value)
                assertEquals(0, exits)
            }
            panel.click(Res.string.brush_studio_tab_texture)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_tex_enable)
            dismiss(Res.string.common_close)
            assertEquals(RasterSurface(), state.rasterSurface)
            panel.click(Res.string.brush_studio_tab_masking)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_masking_enable)
            panel.click(Res.string.brush_studio_masking_tip_choose)
            dismiss(Res.string.common_close)
            panel.click(Res.string.brush_studio_revert_changes)
            dismiss(Res.string.brush_studio_revert_confirm)
            assertEquals(RasterSurface(masking = true), state.rasterSurface)
            assertNotNull(back).invoke()
            assertEquals(1, exits)
        }
        assertNull(back)
    }

    @Test fun rasterTextureRequiresAnImageAndRetainsItsSettingsWhileDisabled() {
        val pattern = "rp_p_${"a".repeat(64)}.png"
        val state = StudioState()
        var imported: ((String) -> Unit)? = null
        state.presets.importPattern = { _, select -> imported = select }
        Panel(860, 1200) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
        }.use { panel ->
            panel.click(Res.string.brush_studio_tab_texture)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_tex_enable)
            panel.settleDialog()
            panel.click(Res.string.common_close)
            panel.settleDialog()
            assertEquals(RasterSurface(), state.rasterSurface)
            panel.click(Res.string.brush_studio_tex_enable)
            panel.settleDialog()
            panel.click(Res.string.brush_studio_pattern_import)
            state.rasterSurface = state.rasterSurface.copy(masking = true)
            state.presets.customPatterns = mapOf(pattern to "Canvas")
            assertNotNull(imported).invoke(pattern)
            panel.settleDialog()
            panel.click(Res.string.common_close)
            panel.settleDialog()
            panel.text(customAssetLabel("Canvas"))
            val selected = RasterSurface(texture = true, pattern = pattern, masking = true)
            assertEquals(selected, state.rasterSurface)
            val strength = panel.text("50%").boundsInRoot.center
            panel.click(strength.x, strength.y)
            panel.settleDialog()
            panel.type("75")
            panel.click(Res.string.confirm)
            panel.settleDialog()
            val expected = selected.copy(strength = .75f)
            assertEquals(expected, state.rasterSurface)
            val label = runBlocking { getString(Res.string.brush_studio_tex_depth_min) }
            assertNull(panel.findControl { config ->
                config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
            })
            panel.click(Res.string.brush_studio_tex_soft)
            panel.click(Res.string.brush_studio_tex_invert)
            panel.click(Res.string.brush_studio_tex_enable)
            assertEquals(expected.copy(texture = false, invert = true, textureSoft = true), state.rasterSurface)
            panel.click(Res.string.brush_studio_tex_enable)
            assertEquals(expected.copy(invert = true, textureSoft = true), state.rasterSurface)
            panel.click(Res.string.brush_studio_tex_soft)
            assertEquals(expected.copy(invert = true), state.rasterSurface)
            panel.click(Res.string.common_reset)
            assertEquals(RasterSurface(masking = true), state.rasterSurface)
        }
    }

    @Test fun rasterTexturePickerUsesEveryAndroidModeAndRetainsSoftnessAcrossPatternChanges() {
        val paper = "rp_p_${"a".repeat(64)}.png"
        val linen = "rp_p_${"b".repeat(64)}.png"
        val original = RasterSurface(texture = true, pattern = paper, masking = true, blend = "subtract")
        val state = StudioState().apply {
            presets.customPatterns = mapOf(paper to "Paper", linen to "Linen")
            rasterSurface = original
        }
        Panel(860, 1200) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
        }.use { panel ->
            panel.click(Res.string.brush_studio_tab_texture)
            panel.settleBrushTab()
            panel.text(runBlocking { getString(Res.string.brush_studio_texmode_multiply) })
            panel.click(Res.string.brush_studio_tex_soft)
            assertEquals(16, brushTextureModes.size)
            brushTextureModes.forEachIndexed { index, mode ->
                panel.click(Res.string.brush_studio_tex_blend_mode)
                panel.settleDialog()
                val list = generateSequence(panel.text(brushTextureModes.first())) { it.parent }
                    .first { SemanticsActions.ScrollToIndex in it.config }
                assertTrue(list.config[SemanticsActions.ScrollToIndex].action?.invoke(index) == true)
                panel.settleDialog()
                val row = panel.text(mode).boundsInRoot.center
                panel.click(row.x, row.y)
                panel.settleDialog()
                assertEquals(original.copy(textureMode = index, textureSoft = true), state.rasterSurface, mode)
            }
            panel.text(runBlocking { getString(Res.string.brush_studio_texmode_linear_height_photoshop) })
            panel.click(Res.string.brush_studio_pattern_choose)
            panel.settleDialog()
            val replacement = panel.text(customAssetLabel("Linen")).boundsInRoot.center
            panel.click(replacement.x, replacement.y)
            panel.settleDialog()
            assertEquals(original.copy(pattern = linen, textureMode = 15, textureSoft = true), state.rasterSurface)
            panel.click(Res.string.common_reset)
            assertEquals(RasterSurface(masking = true, blend = "subtract"), state.rasterSurface)
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals(original, state.rasterSurface)
        }
    }

    @Test fun rasterPressureDepthSurvivesChangingCustomTexturesAndCanBeSwitchedOff() {
        val paper = "rp_p_${"a".repeat(64)}.png"
        val linen = "rp_p_${"b".repeat(64)}.png"
        val original = RasterSurface(texture = true, pattern = paper, brightness = .2f, masking = true, fade = .6f)
        val state = StudioState().apply {
            presets.customPatterns = mapOf(paper to "Paper", linen to "Linen")
            rasterSurface = original
        }
        Panel(860, 1200) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
        }.use { panel ->
            panel.click(Res.string.brush_studio_tab_texture)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_tex_depth_pressure)
            assertEquals(original.copy(textureMinimum = 0f), state.rasterSurface)
            val label = runBlocking { getString(Res.string.brush_studio_tex_depth_min) }
            panel.text(label)
            val minimum = panel.text("0%").boundsInRoot.center
            panel.click(minimum.x, minimum.y)
            panel.settleDialog()
            panel.type("37")
            panel.click(Res.string.confirm)
            panel.settleDialog()
            assertEquals(original.copy(textureMinimum = .37f), state.rasterSurface)
            panel.click(Res.string.brush_studio_pattern_choose)
            panel.settleDialog()
            val replacement = panel.text(customAssetLabel("Linen")).boundsInRoot.center
            panel.click(replacement.x, replacement.y)
            panel.settleDialog()
            val changed = original.copy(pattern = linen, textureMinimum = .37f)
            assertEquals(changed, state.rasterSurface)
            panel.text("37%")
            panel.click(Res.string.brush_studio_tex_depth_pressure)
            assertEquals(changed.copy(textureMinimum = -1f), state.rasterSurface)
            assertNull(panel.findControl {
                it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == label } == true
            })
            panel.click(Res.string.brush_studio_tex_depth_pressure)
            assertEquals(changed.copy(textureMinimum = 0f), state.rasterSurface)
            panel.click(Res.string.common_reset)
            assertEquals(RasterSurface(masking = true, fade = .6f), state.rasterSurface)
        }
    }

    @Test fun rasterStampUsesAnIndependentMaskTipAndWorkbenchRevertRestoresTheSurface() {
        val state = StudioState()
        val stamp = StudioStamp("main", "Primary", ImageBitmap(2, 2), 2, 2)
        state.stamps.restore(listOf(stamp), stamp.id)
        val mask = "rp_b_${"b".repeat(64)}.png"
        state.presets.importMaskTip = { _, select ->
            state.presets.customMaskTips = mapOf(mask to "Stencil")
            select(mask)
        }
        val window = object : WindowInfo { override val isWindowFocused = true }
        Panel(860, 1200) {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
            }
        }.use { panel ->
            panel.click(Res.string.brush_studio_tab_masking)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_masking_enable)
            panel.click(Res.string.brush_studio_tip_square)
            val spacing = panel.text("10%").boundsInRoot.center
            panel.click(spacing.x, spacing.y)
            panel.settleDialog()
            panel.type("42")
            panel.click(Res.string.confirm)
            panel.settleDialog()
            panel.click(Res.string.brush_studio_masking_mode)
            panel.settleDialog()
            panel.click(Res.string.brush_studio_blend_overlay)
            panel.settleDialog()
            panel.text(runBlocking { getString(Res.string.brush_studio_masking_fade) })
            val fade = panel.text("100%").boundsInRoot.center
            panel.click(fade.x, fade.y)
            panel.settleDialog()
            panel.type("37")
            panel.click(Res.string.confirm)
            panel.settleDialog()
            val initial = RasterSurface(masking = true, shape = 1, spacing = .42f, blend = "overlay", fade = .37f)
            assertEquals(initial, state.rasterSurface)
            assertTrue(initial.scatterBothAxes)
            panel.click(Res.string.brush_studio_scatter_normal)
            assertEquals(initial.copy(scatterBothAxes = false), state.rasterSurface)
            val scatter = panel.text("0%").boundsInRoot.center
            panel.click(scatter.x, scatter.y)
            panel.settleDialog()
            panel.type("68")
            panel.click(Res.string.confirm)
            panel.settleDialog()
            panel.text("68%")
            val square = initial.copy(scatter = .68f, scatterBothAxes = false)
            assertEquals(square, state.rasterSurface)
            panel.click(Res.string.brush_studio_tip_flip_x)
            assertEquals(square.copy(flipX = true), state.rasterSurface)
            panel.click(Res.string.brush_studio_masking_tip_choose)
            panel.settleDialog()
            panel.click(Res.string.brush_studio_tip_import_btn)
            panel.settleDialog()
            panel.click(Res.string.common_close)
            panel.settleDialog()
            panel.text(customAssetLabel("Stencil"))
            val stencil = square.copy(maskTip = mask, flipX = true)
            assertEquals(stencil, state.rasterSurface)
            panel.text(runBlocking { getString(Res.string.brush_gate_auto_tip_only) })
            panel.text(runBlocking { getString(Res.string.brush_studio_masking_softness) })
            val gated = panel.text("37%").boundsInRoot.center
            panel.click(gated.x, gated.y)
            panel.settleDialog()
            assertNull(panel.findControl { SemanticsActions.SetText in it })
            assertEquals(stencil, state.rasterSurface)
            panel.click(Res.string.brush_studio_scatter_both)
            assertEquals(stencil.copy(scatterBothAxes = true), state.rasterSurface)
            panel.click(Res.string.brush_studio_scatter_normal)
            panel.click(Res.string.brush_studio_tip_flip_y)
            assertEquals(stencil.copy(flipY = true), state.rasterSurface)
            panel.click(Res.string.brush_studio_tip_flip_x)
            val maskLabel = runBlocking { getString(Res.string.brush_studio_masking_enable) }
            val switch = panel.text(maskLabel).boundsInRoot
            val on = Offset(switch.right - 14f, switch.center.y)
            val off = on - Offset(20f, 0f)
            val imported = square.copy(maskTip = mask, flipY = true)
            panel.pointer(PointerEventType.Press, on)
            panel.pointer(PointerEventType.Move, off)
            assertEquals(imported, state.rasterSurface)
            panel.pointer(PointerEventType.Move, on)
            panel.pointer(PointerEventType.Release, on)
            assertEquals(imported, state.rasterSurface)
            panel.pointer(PointerEventType.Press, on)
            panel.pointer(PointerEventType.Move, off)
            panel.pointer(PointerEventType.Release, off)
            assertEquals(imported.copy(masking = false), state.rasterSurface)
            val flip = runBlocking { getString(Res.string.brush_studio_tip_flip_y) }
            assertNull(panel.findControl {
                it.getOrNull(SemanticsProperties.Text)?.any { label -> label.text == flip } == true
            })
            panel.click(Res.string.brush_studio_masking_enable)
            assertEquals(square.copy(maskTip = mask, flipY = true), state.rasterSurface)
            panel.click(Res.string.brush_studio_masking_tip_choose)
            panel.settleDialog()
            panel.click(Res.string.brush_studio_prop_auto_vector)
            panel.settleDialog()
            assertEquals(square.copy(flipY = true), state.rasterSurface)
            panel.text(runBlocking { getString(Res.string.brush_studio_masking_fade) })
            panel.text("37%")
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals(RasterSurface(), state.rasterSurface)
            assertEquals(stamp, state.stamps.current)
            assertNull(state.activePreset)
        }
    }

    @Test fun importedTextureAndMaskUseDisplayNamesAndKeepThePickerOpenUntilSelection() {
        val tip = "rp_b_${"b".repeat(64)}.png"
        val pattern = "rp_p_${"a".repeat(64)}.png"
        val state = StudioState().apply {
            kritaAvailable = true
            presets.importMaskTip = { _, select ->
                presets.customMaskTips = mapOf(tip to "Fireworks")
                select(tip)
            }
            presets.importPattern = { _, select ->
                presets.customPatterns = mapOf(pattern to "InkPaw")
                select(pattern)
            }
            val options = PresetDynamics.load(
                "mask=1\n@MaskTip=auto\n@MaskShape=0\n@MaskMode=multiply\n@Texture=1\n@Pattern=Paper.pat",
            )
            presets.active = StudioPreset("Basic_circle.kpp", 1f, 0f, .1f, options)
        }
        Panel(860, 1200) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
        }.use { panel ->
            panel.click(Res.string.brush_studio_tab_texture)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_pattern_choose)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_pattern_import)
            panel.settleBrushTab()
            assertEquals(pattern, state.activePreset?.dynamics?.get(PresetField.Pattern))
            panel.click(Res.string.brush_studio_tip_filter_custom)
            panel.click(Res.string.common_close)
            panel.settleBrushTab()
            panel.text(customAssetLabel("InkPaw"))
            panel.click(Res.string.brush_studio_tab_masking)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_masking_tip_choose)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_tip_import_btn)
            panel.settleBrushTab()
            assertEquals(tip, state.activePreset?.dynamics?.get(PresetField.MaskTip))
            panel.click(Res.string.brush_studio_tip_filter_custom)
            panel.click(Res.string.common_close)
            panel.settleBrushTab()
            panel.text(customAssetLabel("Fireworks"))
            panel.text("Fireworks.png")
            panel.click(Res.string.brush_studio_masking_tip_choose)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_prop_auto_vector)
            panel.settleBrushTab()
            assertEquals("auto", state.activePreset?.dynamics?.get(PresetField.MaskTip))
            panel.click(Res.string.brush_studio_tip_square)
            assertEquals("1", state.activePreset?.dynamics?.get(PresetField.MaskShape))
        }
    }

    @Test fun textureGridFiltersByOriginAndSelectsTheOriginalResourceName() {
        val items = listOf(BrushPatternItem("ink_dots.pat"), BrushPatternItem("my.png", "Custom ink", true))
        val chosen = mutableListOf<String>()
        val library = StudioPresets()
        val loaded = mutableListOf<String>()
        library.patternThumbnail = {
            loaded += it
            null
        }
        Panel(480, 380) {
            Column {
                PaintingPatternGrid(items, "ink_dots.pat", chosen::add, allowCustom = true) {
                    StudioPatternThumb(library, it.filename)
                }
            }
        }.use { panel ->
            assertEquals(items.map { it.filename }.toSet(), loaded.toSet())
            panel.click(Res.string.brush_studio_tip_filter_custom)
            val custom = panel.text(customAssetLabel("Custom ink")).boundsInRoot.center
            panel.click(custom.x, custom.y)
            panel.click(Res.string.brush_studio_tip_filter_builtin)
            val builtin = panel.text("ink dots").boundsInRoot.center
            panel.click(builtin.x, builtin.y)
            assertEquals(listOf("my.png", "ink_dots.pat"), chosen)
        }
    }

    @Test fun tipAndTextureRowsReserveTheSameLabelHeightAcrossWritingSystems() {
        val labels = listOf("\u7eb8", "Ink", "Step", "\u73af")
        val entries = labels.map { BrushPatternItem("$it.png", it) }
        for (tip in listOf(false, true)) for (scale in listOf(1f, 1.5f)) {
            val selected = mutableListOf<String>()
            Panel(110, 510) {
                PaintingTheme(RevoStyle(motion = RevoMotion.Off)) {
                    CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = scale)) {
                        Column {
                            PaintingPatternGrid(entries, "", selected::add, allowCustom = false, tipPicker = tip) {}
                        }
                    }
                }
            }.use { panel ->
                val centers = labels.map { panel.text(it).boundsInRoot.center }
                // Padding 12, thumbnail 56, gap 4, label at least 14 sp, grid spacing 8.
                centers.zipWithNext().forEach { (first, second) ->
                    assertTrue(second.y - first.y >= 80f + 14f * scale, "scale=$scale tip=$tip centers=$centers")
                }
                panel.click(centers[2].x, centers[2].y)
                assertEquals(listOf("Step.png"), selected)
            }
        }
    }

    @Test fun tipGridKeepsImportedLabelsAndSelectsTheUnderlyingFile() {
        val tips = brushTipItems(listOf("A_Chalk.gbr"), mapOf("rp_b_42.png" to "Custom tip"))
        val chosen = mutableListOf<String>()
        val loaded = mutableListOf<String>()
        Panel(480, 380) {
            Column {
                PaintingPatternGrid(tips, "A_Chalk.gbr", chosen::add, allowCustom = true) { item ->
                    PaintingPatternThumbnail(item.filename, item.name) {
                        loaded += it
                        null
                    }
                }
            }
        }.use { panel ->
            assertEquals(tips.map { it.filename }.toSet(), loaded.toSet())
            panel.click(Res.string.brush_studio_tip_filter_custom)
            val custom = panel.text(customAssetLabel("Custom tip")).boundsInRoot.center
            panel.click(custom.x, custom.y)
            panel.click(Res.string.brush_studio_tip_filter_builtin)
            val builtin = panel.text("Chalk").boundsInRoot.center
            panel.click(builtin.x, builtin.y)
            assertEquals(listOf("rp_b_42.png", "A_Chalk.gbr"), chosen)
        }
    }

    @Test fun workbenchEditsPrimaryTipWithoutReplacingTheActivePreset() {
        val state = StudioState().apply {
            kritaAvailable = true
            presets.customMaskTips = mapOf("rp_b_42.png" to "Custom tip")
            val options = PresetDynamics.load(
                "mask=-1\n@Tip=rp_b_42.png\n@TipShape=0\n@TipMask=0\n@TipFlipX=0\n@TipFlipY=0\n" +
                    "@TipApplication=0\n@TipRatio=1\n@TipAntiAlias=1\nLightnessStrength|0|pressure|1|0,0;1,1;",
            )
            presets.active = StudioPreset("Basic_circle.kpp", .8f, -45f, .1f, options)
        }
        Panel(860, 1540) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
        }.use { panel ->
            panel.click(Res.string.brush_studio_tab_tip)
            panel.settleBrushTab()
            assertTrue(panel.text(customAssetLabel("Custom tip")).boundsInRoot.width > 0)
            panel.click(Res.string.brush_studio_dyn_lightness)
            assertTrue(state.activePreset?.dynamics?.options?.get("LightnessStrength")?.enabled == true)
            panel.click(Res.string.brush_studio_tip_app_gradient)
            assertEquals("3", state.activePreset?.dynamics?.get(PresetField.TipApplication))
            panel.click(Res.string.brush_studio_prop_auto_vector)
            panel.click(Res.string.brush_studio_tip_mask_gauss)
            panel.click(Res.string.brush_studio_tip_square)
            panel.click(Res.string.brush_studio_tip_antialias_enable)
            panel.click(Res.string.brush_studio_tip_flip_y)
            val active = assertNotNull(state.activePreset)
            assertEquals("Basic_circle.kpp", active.filename)
            assertEquals(-45f, active.angle)
            assertEquals(.1f, active.spacing)
            assertEquals("auto", active.dynamics[PresetField.Tip])
            assertEquals("1", active.dynamics[PresetField.TipMask])
            assertEquals("1", active.dynamics[PresetField.TipShape])
            assertEquals("0", active.dynamics[PresetField.TipAntiAlias])
            assertEquals("0", active.dynamics[PresetField.TipFlipX])
            assertEquals("1", active.dynamics[PresetField.TipFlipY])
        }
    }

    @Test fun dualBrushLocksWashAndRetainsTheSelectedModeWhenSwitchedOff() {
        val state = StudioState().apply {
            val options = PresetDynamics.load(
                "mask=0\n@Engine=paintbrush\n@PaintingMode=2\n@Composite=normal\n@Eraser=0\n@SmudgeMode=0",
            )
            presets.active = StudioPreset("Basic_circle.kpp", .8f, 0f, .1f, options)
        }
        Panel(820, 960) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
        }.use { panel ->
            panel.click(Res.string.brush_studio_painting_buildup)
            assertEquals(1, state.activePreset?.dynamics?.paintingMode)
            panel.click(Res.string.brush_studio_tab_masking)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_masking_enable)
            assertEquals(true, state.activePreset?.dynamics?.masking)
            panel.click(Res.string.brush_studio_tab_general)
            panel.settleBrushTab()
            panel.text(runBlocking { getString(Res.string.brush_studio_painting_masking_locked) })
            panel.click(Res.string.brush_studio_painting_wash)
            assertEquals(1, state.activePreset?.dynamics?.paintingMode)
            panel.click(Res.string.brush_studio_tab_masking)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_masking_enable)
            assertEquals(false, state.activePreset?.dynamics?.masking)
            panel.click(Res.string.brush_studio_tab_engine)
            panel.settleBrushTab()
            panel.text(runBlocking { getString(Res.string.brush_studio_engine_pixel) })
            panel.click(Res.string.brush_studio_engine_picker_title)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_engine_smudge)
            panel.settleBrushTab()
            assertEquals("colorsmudge", state.activePreset?.dynamics?.engine)
            panel.text(runBlocking { getString(Res.string.brush_studio_engine_smudge) })
            panel.click(Res.string.brush_studio_tab_masking)
            panel.settleBrushTab()
            panel.text(runBlocking { getString(Res.string.brush_studio_masking_smudge_hint) })
        }
    }

    @Test fun maskingWorkbenchEditsTheSecondaryShapeAndMirrorsOnlyTheRequestedAxis() {
        val state = StudioState().apply {
            kritaAvailable = true
            val options = PresetDynamics.load(
                "mask=1\n@MaskTip=auto\n@MaskShape=0\n@MaskMode=multiply\n@MaskFlipX=0\n@MaskFlipY=0\n@MaskAxisX=1",
            )
            presets.active = StudioPreset("Basic_circle.kpp", .8f, 0f, .1f, options)
        }
        Panel(860, 1200) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
        }.use { panel ->
            panel.click(Res.string.brush_studio_tab_masking)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_tip_square)
            panel.click(Res.string.brush_studio_tip_flip_x)
            panel.click(Res.string.brush_studio_scatter_normal)
            val applied = assertNotNull(state.activePreset).dynamics
            assertEquals("1", applied[PresetField.MaskShape])
            assertEquals("1", applied[PresetField.MaskFlipX])
            assertEquals("0", applied[PresetField.MaskFlipY])
            assertEquals("0", applied[PresetField.MaskAxisX])
        }
    }

    @Test fun strokeControlsAndBitmapMaskUseTheSameDisplayedValuesAsAndroid() {
        val state = StudioState().apply {
            val options = PresetDynamics.load(
                "mask=1\n@StrokeAuto=0\n@SpeedSize=0.75\n@Airbrush=0\n@AirbrushRate=30" +
                    "\n@MaskTip=Ink.png\n@MaskMode=multiply\n@MaskRatio=1\n@MaskFade=1\n@MaskSoftness=0",
            )
            presets.active = StudioPreset("Basic_circle.kpp", 1f, 0f, .1f, options)
        }
        Panel(860, 1200) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
        }.use { panel ->
            panel.click(Res.string.brush_studio_tab_stroke)
            panel.settleBrushTab()
            panel.text(runBlocking { getString(Res.string.brush_studio_press_speed) })
            panel.text("75%")
            panel.click(Res.string.brush_studio_dynamics_airbrush_enable)
            panel.settleBrushTab()
            assertEquals(33, state.activePreset?.dynamics?.airbrushIntervalMs)
            panel.text("30.00")
            panel.click(Res.string.brush_studio_tab_masking)
            panel.settleBrushTab()
            panel.text("1.00")
            panel.text(runBlocking { getString(Res.string.brush_studio_masking_softness) })
            panel.text("0%")
            assertEquals("1", state.activePreset?.dynamics?.get(PresetField.MaskFade))
        }
    }

    @Test fun workbenchUsesTheSharedSpacingAndColorControlsAndRestoresTheOriginalStep() {
        val state = StudioState().apply {
            kritaAvailable = true
            val options = PresetDynamics.load(
                "mask=-1\n@StrokeAuto=0\n@StrokeIsotropic=0\n@StrokeAxisX=1\n@SizeJitter=0\n@TipScatter=0" +
                    "\n@ColorSource=plain\n@PressureMix=0\n@SecondaryMix=0\n@HueJitter=0",
            )
            val basic = StudioPreset("Basic_circle.kpp", .8f, 0f, .02f, options)
            presets.active = basic
            presets.defaults = StudioPresetSettings(basic, 20f, 1f)
        }
        Panel(850, 960) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
        }.use { panel ->
            panel.click(Res.string.brush_studio_tab_stroke)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_use_auto_spacing)
            assertEquals(.05f, state.activePreset?.spacing)
            panel.click(Res.string.brush_studio_isotropic_spacing)
            panel.click(Res.string.brush_studio_scatter_normal)
            assertEquals("1", state.activePreset?.dynamics?.get(PresetField.StrokeAuto))
            assertEquals("1", state.activePreset?.dynamics?.get(PresetField.StrokeIsotropic))
            assertEquals("0", state.activePreset?.dynamics?.get(PresetField.StrokeAxisX))
            panel.click(Res.string.common_reset)
            assertEquals(state.presets.defaults?.preset, state.activePreset)
            panel.click(Res.string.brush_studio_tab_color)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_color_pressure_mix)
            assertEquals("1", state.activePreset?.dynamics?.get(PresetField.PressureMix))
        }
    }

    @Test fun workbenchGeneralEditsEraserAndCanReturnToGlobalStabilization() {
        val state = StudioState().apply {
            kritaAvailable = true
            val options = PresetDynamics.load("mask=-1\n@Composite=normal\n@Eraser=0")
            presets.active = StudioPreset("Basic_mix.kpp", .64f, 0f, .1f, options, streamline = .5f)
        }
        Panel(850, 960) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
        }.use { panel ->
            panel.click(Res.string.brush_studio_eraser_mode)
            assertEquals(true, state.activePreset?.dynamics?.eraser)
            assertEquals("normal", state.activePreset?.dynamics?.composite)
            panel.click(Res.string.smoothing_custom_brush)
            assertEquals(state.smoothing, state.activePreset?.smoothing)
            assertEquals(0.0, state.activePreset?.effectiveSmoothing(state.smoothing)?.strength)
            panel.click(Res.string.brush_studio_tab_stroke)
            panel.settleBrushTab()
            panel.click(Res.string.smoothing_follow_global)
            assertNull(state.activePreset?.smoothing)
            assertEquals(.5, state.activePreset?.effectiveSmoothing(state.smoothing)?.strength)
            assertEquals(true, state.activePreset?.dynamics?.eraser)
        }
    }

    @Test fun workbenchPressureRemainsEditableWithoutPerSensorControlsAndResetsToImportedInput() {
        val initial = StudioPreset("Imported.myb", 1f, 0f, 0f, pressure = BrushPressure(false, 2))
        val state = StudioState().apply {
            kritaAvailable = true
            presets.names = listOf(initial.filename)
            presets.defaults = StudioPresetSettings(initial, 18f, .9f)
            presets.active = initial
        }
        Panel(850, 640) { StudioBrushWorkbench(state, onBack = {}) }.use { panel ->
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_tab_dynamics)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_press_enable)
            assertEquals(BrushPressure(curve = 2), state.activePreset?.pressure)
            panel.click(Res.string.brush_studio_press_soft)
            assertEquals(BrushPressure(curve = 1), state.activePreset?.pressure)
            panel.click(Res.string.brush_studio_press_enable)
            assertEquals(BrushPressure(false, 1), state.activePreset?.pressure)
            panel.click(Res.string.common_reset)
            assertEquals(initial, state.activePreset)
        }
        assertFalse(StudioTab.DYNAMICS in (null as StudioPreset?).editorTabs())
    }

    @Test fun presetCapabilitiesExposeSharedDynamicsAndMaskControls() {
        val state = StudioState().apply {
            kritaAvailable = true
            presets.names = listOf("Basic_mix.kpp")
            val options = PresetDynamics.load("mask=0\nSize|0|pressure|1|0,0;1,1;")
            presets.active = StudioPreset(presets.names.single(), .64f, 0f, .1f, options)
        }
        Panel(850, 640) { StudioBrushPanel(state) }.use { panel ->
            val current = panel.control {
                it.getOrNull(SemanticsProperties.Text)?.any { line -> line.text.startsWith("Basic_mix") } == true
            }.boundsInRoot.center
            panel.click(current.x, current.y)
            panel.click(Res.string.brush_studio_title)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_tab_dynamics)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_dyn_size)
            assertTrue(state.activePreset!!.dynamics.options.getValue("Size").enabled)
            panel.click(Res.string.brush_studio_tab_masking)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_masking_enable)
            assertEquals(true, state.activePreset!!.dynamics.masking)
            assertTrue(state.activePreset!!.dynamics.options.getValue("Size").enabled)
        }
    }

    @Test fun wideWorkbenchUsesThePaintingLineHeightForAllEightTabTargets() {
        val state = StudioState()
        var selected = StudioTab.GENERAL
        Panel(850, 640) {
            StudioTheme(state, painting = true) {
                PaintingBrushNavigation(StudioTab.entries, selected, { selected = it }, vertical = true)
            }
        }.use { panel ->
            // Tap the same 1x coordinates as the Android workbench, relative to the 53 dp header.
            val centers = listOf(82, 125, 168, 210, 255, 297, 339, 383)
            StudioTab.entries.zip(centers).forEach { (tab, y) ->
                panel.click(60f, y - 53f)
                assertEquals(tab, selected)
            }
        }
    }

    @Test fun brushEditorUsesCompactAndWideNavigationAndCanSelectTheKritaGenerator() {
        for (width in listOf(390, 850)) {
            val state = StudioState().apply { kritaAvailable = true }
            Panel(width, 640) { StudioBrushPanel(state) }.use { panel ->
                panel.click(Res.string.brush_studio_tab_tip)
                panel.settleBrushTab()
                panel.click(Res.string.tip_krita)
                assertEquals(BrushTip.Krita, state.tip)
                panel.click(Res.string.tip_rectangle)
                assertEquals(KritaShape.Rectangle, state.autoTip.shape)
                panel.click(Res.string.brush_studio_tab_stroke)
                panel.settleBrushTab()
                panel.click(Res.string.brush_studio_tab_general)
                panel.settleBrushTab()
                assertTrue(panel.text("100%").boundsInRoot.height > 0f)
            }
        }
    }
}
