// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.PaintingTheme
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle

class StudioPatternLayerSceneTest {
    private val edits = mutableListOf<LayerEdit>()
    private val paint = StudioLayer(1, "Ink", true, false, 255)
    private val fill = StudioLayer(
        9, "Wash", true, false, 255, node = LayerNode(LayerKind.Fill, argument = 0xff001122.toInt()),
    )
    private val patterned = fill.copy(node = LayerNode(LayerKind.Pattern, argument = (8 shl 16) or 4))
    private val bucket = ImageBitmap(2, 2)
    private val source = ImageBitmap(8, 4)
    private val prepared = ImageBitmap(8, 4)
    private val state = StudioState().apply {
        document = StudioDocument(64, 64, listOf(paint, fill), 1, false, false, false)
        color = Color.Blue
        colorTab = StudioColorTab.Palette
        sampling.pattern = bucket
    }

    @Test fun fillTilesKeepUniformRowsAndLoadTheOriginalIdForShortenedNames() {
        val longName = "abcdefghijklmnopqrstuvwxy.png"
        val tiles = List(8) { i -> FillPatternEntry("id-$i", if (i == 4) longName else "Ink $i", false) }
        for (scale in listOf(1f, 1.5f)) {
            var loaded: String? = null
            val library = FillPatternLibrary(
                list = { tiles }, thumbnail = { source }, load = { loaded = it; source },
                preview = { it }, scaled = { image, _, _ -> image },
            )
            Panel(950, 800) {
                PaintingTheme(RevoStyle(motion = RevoMotion.Off)) {
                    CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = scale)) {
                        PaintingFillPatternPicker(library, {}, {})
                    }
                }
            }.use { panel ->
                panel.settleDialog()
                val first = panel.text("Ink 0").boundsInRoot.center
                val second = panel.text(longName.take(24)).boundsInRoot.center
                assertEquals(first.x, second.x, 1f)
                // Cell width includes the thumbnail padding. Leave 4 dp above the name and 12 dp between rows.
                val pitch = panel.text("Ink 1").boundsInRoot.center.x - first.x
                assertTrue(second.y - first.y >= pitch + 4f + 20f * scale - 1f, "scale=$scale $first $second $pitch")
                panel.click(second.x, second.y)
                assertEquals("id-4", loaded)
            }
        }
    }

    private fun panel(onScale: () -> Unit = {}): Panel {
        state.sampling.patterns = FillPatternLibrary(
            list = { listOf(FillPatternEntry("tile", "Lines", false)) },
            load = { source }, thumbnail = { source }, preview = { it },
            scaled = { image, percent, _ ->
                assertSame(source, image)
                assertEquals(100f, percent)
                onScale()
                prepared
            },
            importPattern = { source },
        )
        return Panel(810, 760) {
            StudioTheme(state, painting = true) {
                StudioLayerPanel(state, {}, edits::add, closeQuickDetails = {})
            }
        }
    }

    private fun Panel.absent(label: StringResource) {
        val name = runBlocking { getString(label) }
        assertNull(findControl { config ->
            config.getOrNull(SemanticsProperties.Text)?.any { it.text == name } == true
        }, name)
    }

    private fun Panel.open() {
        click(Res.string.pattern_layer_choose)
        settleDialog()
        text("Lines")
        absent(Res.string.pattern_use_color)
    }

    @Test fun layerHeaderTogglesAlphaOnMarkedFillsButNotOnPatternGeneratorsOrLockedRows() {
        Panel(480, 720) {
            PaintingTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioLayers(state, {}, edits::add)
            }
        }.use { ui ->
            fun toggle(layer: StudioLayer): LayerEdit? {
                state.document = state.document.copy(layers = listOf(paint, layer))
                ui.settleDialog()
                edits.clear()
                ui.click(Res.string.layer_op_alpha_lock)
                return if (edits.isEmpty()) null else edits.single()
            }
            val painted = fill.copy(node = fill.node.copy(kind = LayerKind.PaintedFill))
            for (layer in listOf(fill, painted)) {
                assertEquals(LayerEdit.AlphaLock(1, true), toggle(layer))
                assertEquals(LayerEdit.AlphaLock(1, false), toggle(layer.copy(alphaLocked = true)))
                assertNull(toggle(layer.copy(locked = true)))
            }
            assertNull(toggle(patterned))
        }
    }

    @Test fun fillDetailsOfferPixelOperationsAlphaLockAndMaskWithoutReference() {
        val commands = mutableListOf<Command>()
        Panel(480, 1120) {
            PaintingTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioLayerPanel(state, commands::add, edits::add, closeQuickDetails = {})
            }
        }.use { ui ->
            val painted = fill.copy(node = fill.node.copy(kind = LayerKind.PaintedFill))
            for (layer in listOf(fill, painted, patterned)) {
                state.document = state.document.copy(layers = listOf(paint, layer))
                ui.settleDialog()
                ui.absent(Res.string.layer_op_reference)
                if (layer == patterned) {
                    ui.absent(Res.string.layer_op_add_mask)
                    ui.absent(Res.string.layer_op_alpha_lock)
                    ui.absent(Res.string.layer_filters_and_color)
                    ui.absent(Res.string.layer_clear)
                    ui.absent(Res.string.layer_op_flip_h)
                    ui.absent(Res.string.layer_op_flip_v)
                    continue
                }
                edits.clear()
                commands.clear()
                ui.click(Res.string.layer_filters_and_color)
                ui.click(Res.string.layer_clear)
                ui.click(Res.string.layer_op_flip_h)
                ui.click(Res.string.layer_op_flip_v)
                assertEquals(listOf(Command.Filters), commands)
                val expected = listOf(Command.Clear, Command.FlipLayerH, Command.FlipLayerV)
                assertEquals<List<LayerEdit>>(expected.map { LayerEdit.Action(1, layer.id, it) }, edits)
                edits.clear()
                ui.click(Res.string.layer_op_alpha_lock)
                assertEquals(LayerEdit.AlphaLock(1, true), edits.single())
                edits.clear()
                ui.click(Res.string.layer_op_add_mask)
                assertEquals(LayerEdit.Node(1, NodeAction.AddMask), edits.single())
            }
        }
    }

    @Test fun fillMenuAndThumbnailsSwitchBetweenTheHostAndItsOwnMask() {
        Panel(480, 980) {
            PaintingTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioLayers(state, { fail("Unexpected $it") }, edits::add)
            }
        }.use { ui ->
            fun show(layer: StudioLayer) {
                state.document = state.document.copy(layers = listOf(paint, layer))
                ui.settleDialog()
                edits.clear()
            }
            val painted = fill.copy(node = fill.node.copy(kind = LayerKind.PaintedFill))
            for (layer in listOf(fill, painted)) {
                show(layer)
                ui.click(Res.string.layer_more_types)
                ui.settleDialog()
                ui.click(Res.string.layer_op_add_mask)
                assertEquals(LayerEdit.Node(1, NodeAction.AddMask), edits.single())
                val attached = layer.copy(node = layer.node.copy(maskEnabled = true))
                show(attached)
                ui.click(Res.string.layer_mask_row_label)
                assertEquals(LayerEdit.Node(1, NodeAction.SelectMask), edits.single())
                show(layer.copy(node = attached.node.copy(maskSelected = true)))
                ui.click(Res.string.layer_op_alpha_lock)
                ui.click(Res.string.layer_op_lock_layer)
                assertEquals(LayerEdit.Node(1, NodeAction.LockMask, 1), edits.single())
                edits.clear()
                ui.click(Res.string.layer_more_types)
                ui.settleDialog()
                ui.absent(Res.string.layer_op_add_mask)
                ui.absent(Res.string.layer_set_fill_ink)
                ui.click(Res.string.layer_op_remove_mask)
                assertEquals(LayerEdit.Node(1, NodeAction.RemoveMask), edits.single())
                ui.settleDialog()
                edits.clear()
                ui.click(56f, ui.text(layer.name).boundsInRoot.center.y)
                assertEquals(LayerEdit.Select(1), edits.single())
            }
        }
    }

    @Test fun switchingToTheMaskDiscardsAnInFlightPatternAndHidesHostControls() {
        val host = fill.copy(node = fill.node.copy(kind = LayerKind.PaintedFill, maskEnabled = true))
        val mask = host.copy(node = host.node.copy(maskSelected = true))
        state.document = state.document.copy(layers = listOf(paint, host))
        panel {
            state.document = state.document.copy(layers = listOf(paint, mask))
        }.use { ui ->
            ui.open()
            ui.click(Res.string.pattern_import)
            ui.settleDialog()
            ui.click(Res.string.common_apply)
            ui.settleDialog()
            assertTrue(edits.isEmpty())
            ui.absent(Res.string.pattern_scale_title)
            ui.absent(Res.string.pattern_layer_choose)
            ui.absent(Res.string.layer_fill_color)
            ui.absent(Res.string.layer_op_alpha_lock)
            ui.click(Res.string.layer_op_apply_mask)
            assertEquals(LayerEdit.Node(1, NodeAction.ApplyMask), edits.single())
            edits.clear()
            state.document = state.document.copy(layers = listOf(paint, host))
            ui.settleDialog()
            ui.click(Res.string.layer_op_edit_mask)
            assertEquals(LayerEdit.Node(1, NodeAction.SelectMask), edits.single())
        }
    }

    @Test fun onlyApplyReplacesTheLayerAndTheBucketKeepsItsOwnTile() {
        panel().use { ui ->
            ui.open()
            ui.click(Res.string.pattern_import)
            ui.settleDialog()
            ui.click(Res.string.common_cancel)
            ui.settleDialog()
            ui.click(Res.string.common_close)
            ui.settleDialog()
            assertTrue(edits.isEmpty())
            ui.open()
            val tile = ui.text("Lines").boundsInRoot.center
            ui.click(tile.x, tile.y)
            ui.settleDialog()
            assertTrue(edits.isEmpty())
            ui.click(Res.string.common_apply)
            ui.settleDialog()
            assertEquals(LayerEdit.Pattern(1, fill.id, prepared), edits.single())
            ui.absent(Res.string.pattern_title)
            assertSame(bucket, state.sampling.pattern)
            assertEquals(Color.Blue, state.color)
        }
    }

    @Test fun patternedLayerCanChooseAnotherTileOrSwitchBackToWhite() {
        state.document = state.document.copy(layers = listOf(paint, patterned))
        panel().use { ui ->
            ui.open()
            ui.click(Res.string.pattern_import)
            ui.settleDialog()
            ui.click(Res.string.common_apply)
            ui.settleDialog()
            assertEquals(LayerEdit.Pattern(1, patterned.id, prepared), edits.single())
            ui.click(Res.string.layer_fill_color)
            ui.settleDialog()
            ui.text("#FFFFFF")
            ui.click(Res.string.common_confirm)
            ui.settleDialog()
            assertEquals(LayerEdit.Node(1, NodeAction.SetFill, -1), edits[1])
            assertSame(bucket, state.sampling.pattern)
            assertEquals(Color.Blue, state.color)
        }
    }

    @Test fun paintedFillPickerStartsAtTheActualOriginAndCanFlattenToThatColor() {
        val painted = fill.copy(node = fill.node.copy(kind = LayerKind.PaintedFill), paintedFillColor = 0xff336699.toInt())
        state.document = state.document.copy(layers = listOf(paint, painted))
        panel().use { ui ->
            ui.open()
            ui.click(Res.string.common_close)
            ui.settleDialog()
            ui.click(Res.string.layer_fill_color)
            ui.settleDialog()
            ui.text("#336699")
            ui.click(Res.string.common_confirm)
            ui.settleDialog()
            assertEquals(LayerEdit.Node(1, NodeAction.SetFill, 0xff336699.toInt()), edits.single())
            assertSame(bucket, state.sampling.pattern)
        }
    }

    @Test fun paintedFillCanRestoreItsRememberedColorWithoutChoosingADifferentSwatch() {
        val painted = fill.copy(node = fill.node.copy(kind = LayerKind.PaintedFill))
        state.document = state.document.copy(layers = listOf(paint, painted))
        panel().use { ui ->
            ui.open()
            ui.click(Res.string.common_close)
            ui.settleDialog()
            ui.click(Res.string.layer_fill_color)
            ui.settleDialog()
            ui.text("#001122")
            ui.click(Res.string.common_confirm)
            ui.settleDialog()
            assertEquals(LayerEdit.Node(1, NodeAction.SetFill, fill.node.argument), edits.single())
            assertSame(bucket, state.sampling.pattern)
            assertEquals(Color.Blue, state.color)
        }
    }

    @Test fun replacingTheTargetWhileScalingRejectsTheLateResult() {
        panel {
            state.document = state.document.copy(layers = listOf(paint, fill.copy(id = 10)))
        }.use { ui ->
            ui.open()
            ui.click(Res.string.pattern_import)
            ui.settleDialog()
            ui.click(Res.string.common_apply)
            ui.settleDialog()
            assertEquals(10L, state.document.current?.id)
            ui.absent(Res.string.pattern_scale_title)
            assertTrue(edits.isEmpty())
            assertSame(bucket, state.sampling.pattern)
        }
    }

    @Test fun thePickerClosesOnLockAndIsUnavailableForPaintOrWithoutALibrary() {
        panel().use { ui ->
            ui.open()
            val parent = StudioLayer(10, "Group", true, true, 255, node = LayerNode(LayerKind.Group))
            val child = fill.copy(node = fill.node.copy(depth = 1))
            state.document = state.document.copy(layers = listOf(paint, child, parent))
            ui.settleDialog()
            ui.absent(Res.string.pattern_title)
            ui.click(Res.string.pattern_layer_choose)
            ui.settleDialog()
            ui.absent(Res.string.pattern_title)
            state.document = state.document.copy(
                layers = listOf(paint, child, parent.copy(visible = false, locked = false)),
            )
            ui.settleDialog()
            ui.click(Res.string.pattern_layer_choose)
            ui.settleDialog()
            ui.absent(Res.string.pattern_title)
            state.document = state.document.copy(active = 0)
            ui.settleDialog()
            ui.absent(Res.string.pattern_layer_choose)
            state.sampling.patterns = null
            state.document = state.document.copy(active = 1, layers = listOf(paint, fill))
            ui.settleDialog()
            ui.absent(Res.string.pattern_layer_choose)
            assertTrue(edits.isEmpty())
        }
    }
}
