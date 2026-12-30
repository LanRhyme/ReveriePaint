// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.*
import com.reverie.paint.model.LayerPose
import kotlin.test.*

class StudioLayerStrokeTest {
    private val style = LayerStroke(23, 0x80efba78.toInt(), 1, 61)
    private val ink = StudioLayer(51, "Ink", true, false, 193, node = LayerNode(stroke = style))
    private val folder = ink.copy(id = 52, name = "Group", node = LayerNode(LayerKind.Group))
    private val previews = mutableListOf<LayerEdit.Preview?>()
    private val state = StudioState().also { state ->
        state.document = StudioDocument(30, 40, listOf(ink), 0, false, false, false)
        state.layerSliders.onPreview = { previews.add(it) }
    }
    private val sliders = state.layerSliders
    private val timeline = RasterTimeline(12, 0, 0, 0, listOf(RasterTrack(0, listOf(RasterKeyframe(0)))))

    @Test fun sizeThrottlesOnlyPreviewAndFlushesTheFinalValueBeforeSaving() {
        val size = assertNotNull(sliders.beginStroke(0, ink.id, StrokeParameter.Size))
        size.change(0, 0)
        size.change(13, 49)
        size.change(104, 50)
        size.change(75, 53)
        fun change(size: Int) = LayerEdit.Stroke(0, ink.id, style.copy(size = size))
        assertEquals(listOf<LayerEdit.Preview?>(change(1), change(100)), previews)
        assertEquals(75, size.value)
        val committed = mutableListOf<LayerEdit.Preview>()
        sliders.finish {
            assertNotNull(previews.last())
            committed.add(it)
        }
        size.finish { fail("A saved gesture cannot commit again.") }
        assertEquals(change(75), committed.single())
        assertNull(previews.last())
        assertFalse(sliders.dragging)
        assertEquals(style, state.document.current?.node?.stroke)
    }

    @Test fun opacityAndStrokeShareOneCanvasPreviewAndLateReleasesStayInert() {
        val layer = state.layerOpacity.begin(0, ink.id)
        layer.change(120)
        val stroke = assertNotNull(sliders.beginStroke(0, ink.id, StrokeParameter.Opacity))
        stroke.change(-1)
        layer.finish { fail("Superseded opacity.") }
        assertEquals(
            listOf(LayerEdit.Opacity(0, 120), null, LayerEdit.Stroke(0, ink.id, style.copy(opacity = 0))), previews,
        )
        stroke.change(80)
        val commits = mutableListOf<LayerEdit.Stroke>()
        stroke.finish(commits::add)
        assertEquals(style.copy(opacity = 80), commits.single().style)
        assertNull(previews.last())
        val abandoned = assertNotNull(sliders.beginStroke(0, ink.id, StrokeParameter.Size))
        abandoned.change(90)
        state.document = state.document.copy(layers = listOf(ink.copy(locked = true)))
        abandoned.finish { fail("The document changed under the pointer.") }
        assertFalse(sliders.cancel())
        assertNull(previews.last())
    }

    @Test fun protectedDevicesCannotStartAStyleDragAndOrdinaryPaintHasNoControls() {
        val doc = state.document
        assertTrue(doc.canEditStroke(0, ink.id))
        assertTrue(doc.copy(layers = listOf(ink.copy(visible = false, alphaLocked = true))).canEditStroke(0, ink.id))
        assertNull(sliders.beginStroke(0, ink.id + 1, StrokeParameter.Size))
        for (layer in listOf(
            ink.copy(node = LayerNode()), ink.copy(locked = true),
            ink.copy(node = ink.node.copy(maskEnabled = true, maskSelected = true)),
        )) {
            state.document = doc.copy(layers = listOf(layer))
            assertNull(sliders.beginStroke(0, ink.id, StrokeParameter.Size))
        }
        val nested = ink.copy(node = ink.node.copy(depth = 1))
        state.document = doc.copy(layers = listOf(nested, folder.copy(locked = true)))
        assertNull(sliders.beginStroke(0, ink.id, StrokeParameter.Opacity))
        state.document = doc
        state.busy = true
        assertNull(sliders.beginStroke(0, ink.id, StrokeParameter.Size))
        assertFalse(sliders.dragging)
    }

    @Test fun destructiveActionsCheckTracksMotionAndTargetsWithinTheBakeScope() {
        val doc = state.document
        val motion = timeline.copy(
            tracks = emptyList(), motion = mapOf(0 to listOf(LayerPose(0, px = .5f, py = .5f))),
        )
        val masked = doc.copy(layers = listOf(ink.copy(node = ink.node.copy(maskEnabled = true, maskSelected = true))))
        assertTrue(masked.canApplyMask(0))
        assertFalse(masked.canApplyMask(0, timeline))
        val pair = doc.copy(layers = listOf(ink, ink.copy(id = 72)), active = 1)
        val nested = doc.copy(layers = listOf(ink.copy(node = ink.node.copy(depth = 1)), folder))
        assertTrue(doc.canRasterize(0))
        assertTrue(pair.canMergeDown())
        assertTrue(nested.canFlatten(1))
        for (animated in listOf(timeline, motion)) {
            assertFalse(doc.canRasterize(0, animated))
            assertFalse(pair.canMergeDown(animated))
            assertFalse(nested.canFlatten(1, animated))
        }
        val invert = ink.copy(
            id = 72, node = LayerNode(LayerKind.Adjustment, argument = LayerAdjustment.Invert.encode()),
        )
        assertFalse(doc.copy(layers = listOf(ink, invert)).canRasterize(1))
        assertTrue(doc.copy(layers = listOf(ink.copy(visible = false), invert)).canRasterize(1))
    }
}
