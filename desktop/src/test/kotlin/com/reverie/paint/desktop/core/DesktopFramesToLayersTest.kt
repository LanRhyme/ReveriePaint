// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.FramesToLayersOps
import com.reverie.paint.studio.TimelineAction
import kotlin.test.*

class DesktopFramesToLayersTest {
    private val ink = LayerInfo(0, "Ink", true, 255)
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val green = 0xff00ff00.toInt()
    private val black = 0xff000000.toInt()
    private val source = RasterTrack(
        0, listOf(RasterKeyframe(0), RasterKeyframe(2, tag = 2), RasterKeyframe(100, tag = 1)),
        lastHold = 3, onion = true,
    )
    private val timeline = RasterTimeline(
        24, 2, 3, 3, listOf(source), customRange = true, cycles = listOf(AnimationCycle(1, 3, 2)),
    )
    private val mask = intArrayOf(black, -1)
    private fun pixels(time: Int) = when (time) {
        0 -> intArrayOf(red, blue)
        2 -> intArrayOf(blue, red)
        else -> intArrayOf(green, 0)
    }

    @AfterTest fun close() = Core.closeDocument()

    private fun install(
        layers: List<LayerInfo> = listOf(ink), clip: RasterTimeline = timeline, active: Int = 0,
        local: List<StoredSelectionInfo> = emptyList(),
    ) {
        assertTrue(Core.replaceTimeline(
            2, 1, layers, Array(layers.size) { if (layers[it].node.paint) IntArray(2) else IntArray(0) },
            active, Array(layers.size) { if (layers[it].node.hasMask) mask else null },
            local, Array(local.size) { byteArrayOf(-1, 0) }, clip, read = { pixels(it.time) },
        ))
    }

    private fun convert(times: List<Int> = emptyList(), layer: Int = 0): Boolean {
        val doc = Core.info()
        return Core.framesToLayers(doc.revision, doc.layers[layer].id, times, "Frames to layers 1") { "Frame $it" }
    }

    private fun plane(index: Int, mask: Boolean = false) =
        IntArray(2).also { assertTrue(Core.readLayer(index, it, mask)) }

    private fun key(time: Int) = IntArray(2).also { assertTrue(Core.readTimelineKey(0, time, it)) }

    @Test fun wholeTrackCreatesStaticChildrenInTimeOrderAndOneUndoRestoresTheOriginal() {
        install()
        val before = Core.info()
        assertTrue(convert())
        val after = Core.info()
        assertEquals(1, after.undoCount)
        assertEquals(3, after.active)
        assertEquals(before.layers.single(), after.layers.first())
        assertEquals(5, after.layers.map { it.id }.distinct().size)
        assertEquals(listOf("Ink", "Frame 00", "Frame 02", "Frame 100", "Frames to layers 1"),
            after.layers.map { it.name })
        assertEquals(LayerNode(LayerKind.Group), after.layers.last().node)
        for ((index, frame) in source.frames.withIndex()) {
            assertEquals(LayerNode(depth = 1), after.layers[index + 1].node)
            assertContentEquals(pixels(frame.time), plane(index + 1))
        }
        assertEquals(timeline, Core.timeline())
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertEquals(timeline, Core.timeline())
        assertTrue(Core.redo())
        assertEquals(after, Core.info())
        assertEquals(timeline, Core.timeline())
    }

    @Test fun exactKeysOnlyAndSubsequentEditsAreIndependentInBothDirections() {
        install()
        assertTrue(convert(listOf(100, -1, 2, 2, 3, 200)))
        assertEquals(listOf("Ink", "Frame 02", "Frame 100", "Frames to layers 1"), Core.info().layers.map { it.name })
        assertTrue(Core.clearLayer())
        assertContentEquals(IntArray(2), plane(2))
        assertContentEquals(pixels(100), key(100))
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.clearLayer())
        assertContentEquals(IntArray(2), key(2))
        assertContentEquals(pixels(2), plane(1))
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertContentEquals(pixels(2), key(2))
        assertContentEquals(pixels(100), plane(2))
        assertTrue(Core.seekTimeline(0))
        assertContentEquals(pixels(2), plane(1))
        assertContentEquals(pixels(100), plane(2))
    }

    @Test fun nestedGroupPreservesClipBaseMaskCloneOtherTracksAndLocalSelectionHosts() {
        val layers = listOf(
            ink.copy(node = LayerNode(depth = 1, maskEnabled = true, maskUuid = "mask"), opacity = 97, uuid = "src"),
            ink.copy(name = "Clip", node = LayerNode(depth = 1, alpha = LayerAlpha.Clip)),
            ink.copy(name = "Copy", node = LayerNode(LayerKind.Clone, 1, argument = 0)),
            ink.copy(name = "Parent", node = LayerNode(LayerKind.Group, passThrough = true)),
            ink.copy(name = "Other"),
        )
        val local = listOf(StoredSelectionInfo("src", "Source", 0), StoredSelectionInfo("folder", "Group", 3))
        val clip = timeline.copy(tracks = listOf(source, source.copy(layer = 4)))
        install(layers, clip, active = 4, local = local)
        assertTrue(Core.setSelection(1, 0, 1, 1))
        val before = Core.info()
        assertTrue(Core.framesToLayers(before.revision, before.layers.first().id, listOf(2), "帧转图层 1") { "帧 $it" })
        val after = Core.info()
        assertEquals(before.selection, after.selection)
        assertEquals(before.layers, after.layers.take(2) + after.layers.drop(4))
        assertEquals(2, after.active)
        assertEquals("帧 02", after.layers[2].name)
        assertEquals(255, after.layers[2].opacity)
        assertEquals(LayerNode(depth = 2), after.layers[2].node)
        assertEquals(LayerNode(LayerKind.Group, depth = 1), after.layers[3].node)
        assertContentEquals(mask, plane(0, mask = true))
        // Extract the complete unmasked key, including pixels outside the live canvas selection.
        assertContentEquals(pixels(2), plane(2))
        assertContentEquals(pixels(2), plane(4))
        assertEquals(clip.copy(tracks = listOf(source, source.copy(layer = 6))), Core.timeline())
        assertEquals(listOf(local[0], local[1].copy(hostIndex = 5)), Core.storedSelections())
        assertContentEquals(byteArrayOf(-1, 0), Core.storedSelectionMask("folder"))
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertEquals(local, Core.storedSelections())
        assertEquals(clip, Core.timeline())
    }

    @Test fun refusalsNeverPublishAPartialGroupOrDropRedo() {
        assertTrue(Core.newDocument(2, 1, 0))
        assertFalse(convert())
        install()
        assertTrue(Core.renameLayer(0, "Other"))
        assertTrue(Core.undo())
        val old = Core.info()
        val id = old.layers.first().id
        assertFalse(convert(listOf(-1, 1, 3, 101)))
        assertFalse(Core.framesToLayers(old.revision, id + 1, emptyList(), "Group") { it })
        assertFalse(Core.framesToLayers(old.revision, id, emptyList(), "Group") {
            if (it == "100") "x".repeat(Core.MAX_NAME_LENGTH + 1) else it
        })
        assertEquals(old, Core.info())
        assertTrue(Core.redo())
        assertFalse(Core.framesToLayers(old.revision, id, emptyList(), "Group") { it })
        // Names are resolved on the host. Native publication must still recheck the revision.
        val current = Core.info()
        assertFalse(Core.framesToLayers(current.revision, id, listOf(0), "Group") {
            assertTrue(Core.renameLayer(0, "Changed"))
            it
        })
        assertEquals("Changed", Core.info().layers.single().name)
        assertEquals(timeline, Core.timeline())
    }

    @Test fun lockedHiddenMaskAndDepthRestrictedTargetsStayIntact() {
        val folder = ink.copy(node = LayerNode(LayerKind.Group))
        val child = ink.copy(node = LayerNode(depth = 1))
        val deep = listOf(ink.copy(node = LayerNode(depth = LayerNode.MAX_DEPTH))) +
            List(LayerNode.MAX_DEPTH) { folder.copy(node = LayerNode(LayerKind.Group, LayerNode.MAX_DEPTH - 1 - it)) }
        for (layers in listOf(
            listOf(ink.copy(locked = true)), listOf(ink.copy(visible = false)),
            listOf(child, folder.copy(locked = true)), listOf(child, folder.copy(visible = false)),
            listOf(ink.copy(node = LayerNode(maskEnabled = true, maskSelected = true))), deep,
        )) {
            install(layers)
            val before = Core.info()
            assertFalse(convert())
            assertEquals(before, Core.info())
            assertEquals(timeline, Core.timeline())
        }
    }

    @Test fun outputLimitChecksDistinctRealKeysAndCanvasBudgetIncludesMasksAndDormantKeys() {
        val limit = FramesToLayersOps.MAX_OUTPUT_LAYERS
        val keys = source.copy(frames = List(limit + 1) { RasterKeyframe(it) })
        install(clip = timeline.copy(tracks = listOf(keys)))
        assertFalse(convert())
        assertTrue(convert((0 until limit).toList() + 0 + 9999))
        assertEquals(2 + limit, Core.info().layers.size)
        assertTrue(Core.undo())
        assertEquals(1, Core.info().layers.size)

        install(listOf(ink.copy(node = LayerNode(maskEnabled = true))) + List(Core.MAX_LAYERS - 3) { ink })
        val full = Core.info()
        assertEquals(Core.MAX_LAYERS - 1, full.planeCount)
        assertFalse(convert(listOf(0)))
        assertEquals(full, Core.info())

        // 32 shared devices and 32 output planes fit. One extra group exceeds this host's budget.
        val width = 2048
        val height = desktopRasterLimits.maxTotalPixels / (64 * width)
        assertEquals(64, desktopRasterLimits.maxTotalPixels / (width * height))
        assertTrue(desktopRasterLimits.fits(width, height, 34))
        assertTrue(Core.newDocument(width, height, 0))
        val id = Core.info().layers.single().id
        assertTrue(Core.editTimeline(Core.info().revision, id, TimelineAction.Enable.code, 0, 0))
        for (time in 1..31) {
            assertTrue(Core.editTimeline(Core.info().revision, id, TimelineAction.Duplicate.code, time, 0))
        }
        val before = Core.info()
        assertFalse(convert())
        assertEquals(before, Core.info())
        assertTrue(convert((0 until 31).toList()))
        assertEquals(33, Core.info().layers.size)
    }
}
