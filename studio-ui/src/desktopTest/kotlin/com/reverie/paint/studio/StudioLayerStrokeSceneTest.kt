// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Move
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Press
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Release
import androidx.compose.ui.semantics.SemanticsActions
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.LayerStroke
import com.reverie.paint.document.NodeAction
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import java.util.Locale
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString

class StudioLayerStrokeSceneTest {
    private val edits = mutableListOf<LayerEdit>()
    private val ink = StudioLayer(12, "Ink", true, false, 255)
    private val style = LayerStroke(size = 6)
    private val state = StudioState().also {
        it.document = StudioDocument(96, 96, listOf(ink), 0, false, false, false)
    }

    private fun details() = Panel(420, 910) {
        StudioTheme(state, painting = true) {
            StudioLayerPanel(state, {}, edits::add, closeQuickDetails = {})
        }
    }

    @Test fun createFromSharedLayerMenuAndResolveTheNumberedNameInEveryLanguage() {
        val original = Locale.getDefault()
        val display = Locale.getDefault(Locale.Category.DISPLAY)
        val format = Locale.getDefault(Locale.Category.FORMAT)
        try {
            val labels = mutableSetOf<String>()
            for (language in listOf("en", "zh-CN", "zh-TW", "ja", "cat")) {
                Locale.setDefault(Locale.forLanguageTag(language))
                state.appLanguage = language
                val label = runBlocking { getString(Res.string.layer_default_stroke) }
                val numbered = runBlocking { getString(Res.string.layer_default_stroke_indexed, 1) }
                labels.add(label)
                assertTrue(label.isNotBlank() && numbered.contains('1'))
                state.document = state.document.copy(layers = listOf(ink.copy(name = label)))
                Panel(420, 720) {
                    StudioTheme(state, painting = true) { StudioLayers(state, {}, edits::add) }
                }.use { panel ->
                    panel.click(Res.string.layer_more_types)
                    panel.settleBrushTab()
                    panel.click(Res.string.layer_type_stroke)
                    assertEquals(LayerEdit.Node(0, NodeAction.AddStroke, name = numbered), edits.single(), language)
                    edits.clear()
                }
            }
            assertTrue(labels.size >= 4)
        } finally {
            Locale.setDefault(original)
            Locale.setDefault(Locale.Category.DISPLAY, display)
            Locale.setDefault(Locale.Category.FORMAT, format)
        }
    }

    @Test fun detailSliderPreviewsWithoutCommittingAndPositionDoesNotChangeOpacity() {
        state.document = state.document.copy(layers = listOf(ink.copy(node = LayerNode(stroke = style))))
        val previews = mutableListOf<LayerEdit.Preview?>()
        state.layerSliders.onPreview = { previews.add(it) }
        details().use { panel ->
            panel.settleDialog()
            val bounds = panel.control { SemanticsActions.SetProgress in it }.boundsInRoot
            val start = bounds.center - Offset(35f, 0f)
            val end = bounds.center + Offset(40f, 0f)
            panel.pointer(Press, start)
            panel.pointer(Move, end)
            assertTrue(edits.isEmpty())
            assertIs<LayerEdit.Stroke>(previews.first())
            panel.pointer(Release, end)
            val changed = assertIs<LayerEdit.Stroke>(edits.single())
            assertEquals(style.copy(size = changed.style.size), changed.style)
            assertTrue(changed.style.size > style.size)
            assertNull(previews.last())
            panel.click(Res.string.layer_stroke_pos_center)
            assertEquals(LayerEdit.Stroke(0, ink.id, style.copy(position = 2)), edits.last())
            assertEquals(2, edits.size)
        }
    }

    @Test fun strokeRasterizationAsksForConfirmationAndLockedLayersCannotChangePosition() {
        val styled = ink.copy(node = LayerNode(stroke = style))
        state.document = state.document.copy(layers = listOf(styled))
        details().use { panel ->
            panel.click(Res.string.layer_stroke_rasterize)
            panel.settleDialog()
            assertTrue(edits.isEmpty())
            panel.click(Res.string.layer_rasterize_confirm)
            assertEquals(LayerEdit.Node(0, NodeAction.Rasterize), edits.single())
        }
        edits.clear()
        state.document = state.document.copy(layers = listOf(styled.copy(locked = true)))
        details().use { panel ->
            panel.click(Res.string.layer_stroke_pos_inside)
            assertTrue(edits.isEmpty())
        }
    }
}
