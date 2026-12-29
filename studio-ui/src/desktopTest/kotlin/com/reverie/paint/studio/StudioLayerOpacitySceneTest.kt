// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Move
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Press
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Release
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.*
import com.reverie.paint.document.LayerNode
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import kotlin.test.*

class StudioLayerOpacitySceneTest {
    private val previews = mutableListOf<LayerEdit.Opacity?>()
    private val edits = mutableListOf<LayerEdit>()
    private val state = StudioState().apply {
        val ink = StudioLayer(1, "Ink", true, false, 255)
        document = StudioDocument(128, 128, listOf(ink), 0, false, false, false)
        layerOpacity.onPreview = { previews.add(it) }
    }

    private fun Panel.chip() = control {
        it.getOrNull(SemanticsProperties.ContentDescription)?.any { label -> label.endsWith("100%") } == true
    }.boundsInRoot.center

    @Test fun cancelledChipIgnoresRemainingMovesAndTheNextDragCommitsOnce() {
        Panel(320, 400) { StudioLayers(state, {}, edits::add) }.use { panel ->
            val start = panel.chip()
            val end = start - Offset(80f, 0f)
            panel.pointer(Press, start)
            panel.pointer(Move, start - Offset(40f, 0f))
            assertEquals(LayerEdit.Opacity(0, 204), previews.single())
            assertTrue(state.layerOpacity.cancel())
            panel.pointer(Move, end)
            panel.pointer(Release, end)
            assertEquals(listOf(LayerEdit.Opacity(0, 204), null), previews)
            assertTrue(edits.isEmpty())
            panel.pointer(Press, panel.chip())
            panel.pointer(Move, end)
            panel.pointer(Release, end)
            assertEquals(LayerEdit.Opacity(0, 153), edits.single())
            assertNull(previews.last())
        }
    }

    @Test fun maskChipScrubsItsOwnValueWithoutPreviewingHostOpacity() {
        val mask = LayerNode(maskEnabled = true, maskSelected = true)
        val ink = state.document.layers.single().copy(opacity = 127, node = mask)
        state.document = state.document.copy(layers = listOf(ink))
        Panel(400, 480) { StudioLayers(state, {}, edits::add) }.use { panel ->
            val start = panel.chip()
            val end = start - Offset(80f, 0f)
            panel.pointer(Press, start)
            panel.pointer(Move, end)
            panel.pointer(Release, end)
            assertEquals(LayerEdit.Opacity(0, 153, mask = true), edits.single())
            assertTrue(previews.isEmpty())
        }
    }

    @Test fun lossOfFocusAndRemovingTheChipBothCancelWithoutCommitting() {
        var focused by mutableStateOf(true)
        var mounted by mutableStateOf(true)
        val window = object : WindowInfo { override val isWindowFocused get() = focused }
        Panel(320, 400) {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                if (mounted) StudioLayers(state, {}, edits::add)
            }
        }.use { panel ->
            val start = panel.chip()
            val end = start - Offset(60f, 0f)
            panel.pointer(Press, start)
            panel.pointer(Move, end)
            focused = false
            panel.settleDialog()
            assertNull(previews.last())
            focused = true
            panel.settleDialog()
            panel.pointer(Move, start - Offset(90f, 0f))
            panel.pointer(Release, end)
            assertEquals(2, previews.size)
            panel.pointer(Press, panel.chip())
            panel.pointer(Move, end)
            assertNotNull(previews.last())
            mounted = false
            panel.settleDialog()
            assertNull(previews.last())
            panel.pointer(Release, end)
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun detailsSliderPreviewsAndRespectsCancellation() {
        Panel(320, 524) {
            StudioLayerPanel(state, {}, edits::add, closeQuickDetails = {})
        }.use { panel ->
            val bounds = panel.control { SemanticsActions.SetProgress in it }.boundsInRoot
            val start = bounds.center + Offset(70f, 0f)
            val end = bounds.center - Offset(70f, 0f)
            panel.pointer(Press, start)
            panel.pointer(Move, end)
            val preview = assertNotNull(previews.single())
            assertTrue(preview.value in 1..126)
            assertTrue(edits.isEmpty())
            state.layerOpacity.cancel()
            panel.pointer(Move, bounds.center)
            panel.pointer(Release, bounds.center)
            assertTrue(edits.isEmpty())
            assertNull(previews.last())
            panel.pointer(Press, start)
            panel.pointer(Move, end)
            panel.pointer(Release, end)
            assertEquals(preview, edits.single())
            assertNull(previews.last())
        }
    }

    @Test fun popupSliderPreviewsBeforeItsSingleCommit() {
        Panel(420, 520) { StudioLayers(state, {}, edits::add) }.use { panel ->
            val point = panel.chip()
            panel.click(point.x, point.y)
            panel.settleDialog()
            val bounds = panel.control { SemanticsActions.SetProgress in it }.boundsInRoot
            val start = bounds.center + Offset(40f, 0f)
            val end = bounds.center - Offset(40f, 0f)
            panel.pointer(Press, start)
            panel.pointer(Move, end)
            val preview = assertNotNull(previews.single())
            assertTrue(edits.isEmpty())
            panel.pointer(Release, end)
            assertEquals(preview, edits.single())
            assertNull(previews.last())
        }
    }
}
