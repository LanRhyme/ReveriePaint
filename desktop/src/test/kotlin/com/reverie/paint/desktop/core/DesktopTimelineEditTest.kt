// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.studio.TimelineAction.*
import java.util.concurrent.CancellationException
import kotlin.test.*

class DesktopTimelineEditTest {
    // The native flag is stored in the project even when the toolbar has no per-track onion switch.
    private val onionCode = 7
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val green = 0xff00ff00.toInt()
    private val black = 0xff000000.toInt()
    private val ink = LayerInfo(0, "Ink", true, 255)
    private val pair = intArrayOf(red, blue)
    private val reverse = intArrayOf(blue, red)
    private val track = RasterTrack(0, listOf(RasterKeyframe(2, "", 1), RasterKeyframe(7, "", 3)), 3, onion = true)
    private val source = RasterTimeline(24, 2, 9, 2, listOf(track))
    private val local = StoredSelectionInfo("local", "Local", hostIndex = 0)

    @AfterTest fun close() = Core.closeDocument()

    private fun install(
        timeline: RasterTimeline = source,
        read: (RasterKeyframe) -> IntArray = { if (it.time == 2) pair else reverse },
        beforeInstall: () -> Unit = {},
    ) = Core.replaceTimeline(
        2, 1, listOf(ink), arrayOf(IntArray(2)), 0, arrayOfNulls(1), emptyList(), emptyArray(),
        timeline, read, beforeInstall,
    )

    private fun timeline() = assertNotNull(Core.timeline())

    private fun edit(action: Int, time: Int = 0, value: Int = 0, index: Int = Core.info().active): Boolean {
        val doc = Core.info()
        return Core.editTimeline(doc.revision, doc.layers[index].id, action, time, value)
    }

    private fun size() = Core.info().let { it.width * it.height }
    private fun key(time: Int, layer: Int = 0) = IntArray(size()).also {
        assertTrue(Core.readTimelineKey(layer, time, it))
    }
    private fun plane(layer: Int, mask: Boolean = false) = IntArray(size()).also {
        assertTrue(Core.readLayer(layer, it, mask))
    }
    private fun project(time: Int, width: Int = Core.info().width, height: Int = Core.info().height) =
        IntArray(width * height).also { assertTrue(Core.renderTimelineAt(time, it, width, height)) }

    @Test fun failedUploadsCancellationAndNestedOpensPreserveTheEditorAndItsRedoBranch() {
        assertTrue(install())
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(Core.saveSelection(local.id, local.name, Core.info().layers.single().id))
        assertTrue(edit(Blank.code, 4))
        assertTrue(Core.undo())
        val before = Core.info()
        assertEquals(1, before.redoCount)
        assertFalse(install(read = { if (it.time == 7) IntArray(1) else pair }) { fail("Incomplete key") })
        val bad = track.copy(frames = track.frames + RasterKeyframe(10, "", 4))
        assertFalse(install(source.copy(tracks = listOf(bad))))
        assertFalse(install(source.copy(tracks = listOf(track.copy(layer = 1)))))
        assertFalse(install(source.copy(last = 10_002, customRange = true)))
        assertFailsWith<CancellationException> {
            install {
                assertFalse(install())
                assertFalse(Core.seekTimeline(7))
                assertEquals(before, Core.info())
                throw CancellationException("Archive changed before publication")
            }
        }
        assertEquals(before, Core.info())
        assertEquals(source, timeline())
        assertContentEquals(byteArrayOf(-1, 0), Core.storedSelectionMask(local.id))
        assertContentEquals(reverse, key(7))
        assertTrue(Core.redo())
        assertContentEquals(IntArray(2), key(4))
        assertTrue(install())
        assertEquals(0, Core.info().undoCount)
        assertTrue(Core.storedSelections().isEmpty())
        assertNotEquals(before.layers.single().id, Core.info().layers.single().id)
    }

    @Test fun heldExposureWritesOnlyItsOwnKeyEvenWhenTwoKeysInitiallySharePixels() {
        val pixels = IntArray(9 * 7) { red }
        assertTrue(Core.replaceDocument(9, 7, listOf(ink), arrayOf(pixels), 0))
        assertTrue(edit(Enable.code))
        assertContentEquals(pixels, key(0))
        assertTrue(edit(Copy.code, 0, 3))
        assertTrue(Core.seekTimeline(0))
        assertTrue(Core.seekTimeline(5))
        val before = Core.info()
        assertFalse(Core.readTimelineKey(0, 5, IntArray(pixels.size)))
        assertTrue(Core.beginStroke(4.5f, 3.5f, 1f, blue, 4f, Core.ROUND))
        assertFalse(Core.seekTimeline(0))
        assertFalse(edit(Remove.code, 0))
        assertFalse(Core.renderTimelineAt(0, IntArray(pixels.size), 9, 7))
        Core.cancelStroke()
        assertEquals(before, Core.info())
        assertContentEquals(pixels, key(3))
        assertTrue(Core.beginStroke(4.5f, 3.5f, 1f, blue, 4f, Core.ROUND))
        assertTrue(Core.endStroke())
        val changed = key(3)
        assertEquals(blue, changed[3 * 9 + 4])
        assertEquals(red, changed.first())
        assertContentEquals(pixels, key(0))
        assertContentEquals(changed, project(5))
        assertEquals(listOf(0, 3), timeline().tracks.single().frames.map { it.time })
        assertEquals(before.undoCount + 1, Core.info().undoCount)
        assertTrue(Core.undo())
        assertContentEquals(pixels, key(3))
        assertTrue(Core.seekTimeline(0))
        assertTrue(Core.redo())
        assertContentEquals(changed, key(3))
        assertContentEquals(pixels, key(0))
    }

    @Test fun editingKeysAndPlaybackSettingsRestoresTheExactRevisionInBothDirections() {
        assertTrue(Core.replaceDocument(2, 1, listOf(ink), arrayOf(pair), 0))
        val original = Core.info()
        val id = original.layers.single().id
        val states = mutableListOf(original.revision to Core.timeline())
        fun record(operation: () -> Boolean) {
            assertTrue(operation())
            assertEquals(states.size, Core.info().undoCount)
            states.add(Core.info().revision to timeline())
        }
        record { edit(Enable.code) }
        record { edit(Duplicate.code, 2) }
        assertContentEquals(pair, key(2))
        record { edit(Blank.code, 5) }
        assertContentEquals(IntArray(2), key(5))
        record { edit(Tag.code, 2, 3) }
        record { edit(Hold.code, 5, 4) }
        assertEquals(8, timeline().last)
        record { edit(onionCode, value = 1) }
        record { Core.setTimelineSettings(Core.info().revision, 30, 3, 3, true) }
        record { edit(Move.code, 2, 7) }
        assertEquals(7, timeline().current)
        assertEquals(3, timeline().tracks.single().frames.last().tag)
        assertEquals(3, timeline().last)
        assertContentEquals(pair, key(7))
        record { edit(Remove.code, 0) }
        record { Core.setTimelineSettings(Core.info().revision, 15, 0, 0, false) }
        assertEquals(5..10, timeline().let { it.first..it.last })
        assertTrue(timeline().tracks.single().onion)
        val saved = Core.info()
        assertFalse(Core.editTimeline(original.revision, id, Blank.code, 1, 0))
        assertFalse(Core.editTimeline(saved.revision, -1, Tag.code, 7, 1))
        assertFalse(edit(Move.code, 7, 5))
        assertFalse(edit(Copy.code, 5, 7))
        assertFalse(edit(Blank.code, 7))
        assertFalse(edit(Tag.code, 6, 1))
        assertFalse(edit(Hold.code, 7, 0))
        assertFalse(edit(onionCode, value = 2))
        assertFalse(edit(99))
        assertFalse(Core.setTimelineSettings(saved.revision, 241, 0, 0, false))
        assertTrue(edit(Tag.code, 7, 3))
        assertEquals(saved, Core.info())
        fun checkStep(index: Int) {
            val doc = Core.info()
            assertEquals(id, doc.layers.single().id)
            assertEquals(states[index], doc.revision to Core.timeline())
            assertEquals(index, doc.undoCount)
            assertEquals(states.lastIndex - index, doc.redoCount)
        }
        for (i in states.lastIndex - 1 downTo 0) {
            assertTrue(Core.undo())
            checkStep(i)
        }
        assertNull(Core.timeline())
        assertContentEquals(pair, plane(0))
        for (i in 1..states.lastIndex) {
            assertTrue(Core.redo())
            checkStep(i)
        }
        assertContentEquals(pair, key(7))
        assertContentEquals(IntArray(2), key(5))
    }

    @Test fun canvasEditsAlsoTransformKeysOutsidePlaybackMaskCloneAndStoredSelectionInOneStep() {
        val layers = listOf(
            ink.copy(visible = false, locked = true, node = LayerNode(maskEnabled = true, maskDefaultBlack = true)),
            ink.copy(node = LayerNode(LayerKind.Clone, argument = 0)),
        )
        val first = intArrayOf(red, blue, red, blue, red, blue)
        val second = intArrayOf(-1, -1, black, black, -1, black)
        val mask = intArrayOf(black, -1, black, -1, black, -1)
        val saved = byteArrayOf(0, -1, 0, 0, -1, 0)
        val outside = source.copy(first = 3, last = 4, current = 0, customRange = true)
        assertTrue(Core.replaceTimeline(
            3, 2, layers, arrayOf(IntArray(6) { green }, intArrayOf()), 1, arrayOf(mask, null),
            listOf(local), arrayOf(saved), outside, read = { if (it.time == 2) first else second },
        ))
        val original = Core.info()
        fun verify(w: Int, h: Int, a: IntArray, b: IntArray, m: IntArray, s: ByteArray) {
            val doc = Core.info()
            assertEquals(w to h, doc.width to doc.height)
            assertEquals(1, doc.active)
            assertEquals(original.layers.map { it.id }, doc.layers.map { it.id })
            assertEquals(outside, timeline())
            assertContentEquals(a, key(2))
            assertContentEquals(b, key(7))
            assertContentEquals(m, plane(0, mask = true))
            assertEquals(listOf(local), Core.storedSelections())
            assertContentEquals(s, Core.storedSelectionMask(local.id))
            // Before the first key both the hidden source and its visible clone must be blank.
            assertContentEquals(IntArray(w * h), plane(0))
            assertContentEquals(IntArray(w * h), plane(1))
            assertContentEquals(a, project(2))
            assertContentEquals(b, project(7))
        }
        fun checkEdit(
            w: Int, h: Int, a: IntArray, b: IntArray, m: IntArray, s: ByteArray, operation: () -> Boolean,
        ) {
            assertTrue(operation())
            val after = Core.info()
            assertEquals(1, after.undoCount)
            assertEquals(0, after.redoCount)
            verify(w, h, a, b, m, s)
            assertTrue(Core.undo())
            assertEquals(original.revision, Core.info().revision)
            verify(3, 2, first, second, mask, saved)
            assertTrue(Core.redo())
            assertEquals(after.revision, Core.info().revision)
            verify(w, h, a, b, m, s)
            assertTrue(Core.undo())
        }
        fun checkMap(w: Int, h: Int, map: IntArray, operation: () -> Boolean) {
            fun IntArray.remap(default: Int = 0) = IntArray(map.size) { getOrElse(map[it]) { default } }
            val selection = ByteArray(map.size) { saved.getOrElse(map[it]) { 0 } }
            checkEdit(w, h, first.remap(), second.remap(), mask.remap(black), selection, operation)
        }
        verify(3, 2, first, second, mask, saved)
        checkMap(3, 2, intArrayOf(2, 1, 0, 5, 4, 3)) { Core.flipCanvas(true) }
        checkMap(2, 3, intArrayOf(3, 0, 4, 1, 5, 2)) { Core.rotateCanvas(true) }
        checkMap(2, 2, intArrayOf(1, 2, 4, 5)) { Core.cropCanvas(1, 0, 2, 2) }
        checkMap(4, 3, intArrayOf(-1, -1, -1, -1, -1, 0, 1, 2, -1, 3, 4, 5)) {
            Core.resizeCanvas(4, 3, 1, 1)
        }
        checkMap(6, 4, IntArray(24) { it / 12 * 3 + it % 6 / 2 }) { Core.resizeImage(6, 4, true) }
        val gray = intArrayOf(0xff808080.toInt())
        checkEdit(1, 1, intArrayOf(0xff800080.toInt()), gray, gray, byteArrayOf(-1)) {
            Core.resizeImage(1, 1, false)
        }
    }

    @Test fun copyingMovingAndDeletingAnAnimatedGroupPreservesEachTrackAndItsLocalHosts() {
        val layers = listOf(
            ink.copy(node = LayerNode(depth = 1), uuid = "host"),
            ink.copy(node = LayerNode(LayerKind.Clone, depth = 1, argument = 0)),
            ink.copy(node = LayerNode(LayerKind.Group)),
        )
        assertTrue(Core.replaceTimeline(
            2, 1, layers, arrayOf(pair, intArrayOf(), intArrayOf()), 0, arrayOfNulls(3),
            listOf(local), arrayOf(byteArrayOf(-1, 0)), source, read = { if (it.time == 2) pair else reverse },
        ))
        val originalId = Core.info().layers.first().id
        assertTrue(Core.duplicateLayer(2, "Copy"))
        val copy = Core.info().layers[3]
        assertNotEquals(originalId, copy.id)
        assertNull(copy.uuid)
        fun verify(original: Int, duplicate: Int, changed: IntArray) {
            val doc = Core.info()
            assertEquals(originalId, doc.layers[original].id)
            assertEquals(copy.id, doc.layers[duplicate].id)
            assertEquals(original, doc.layers[original + 1].node.argument)
            assertEquals(duplicate, doc.layers[duplicate + 1].node.argument)
            assertEquals(listOf(track, track.copy(layer = 3)), timeline().tracks)
            assertContentEquals(pair, key(2, original))
            assertContentEquals(changed, key(2, duplicate))
            assertContentEquals(reverse, key(7, duplicate))
            assertContentEquals(changed, plane(duplicate + 1))
            val selections = Core.storedSelections()
            assertEquals(original, selections.single { it.id == local.id }.hostIndex)
            assertEquals(duplicate, selections.single { it.id != local.id }.hostIndex)
        }
        verify(0, 3, pair)
        assertTrue(Core.selectLayer(3))
        assertTrue(Core.fill(0, 0, green))
        val changed = intArrayOf(green, blue)
        verify(0, 3, changed)
        assertTrue(Core.moveLayer(5, 2))
        verify(3, 0, changed)
        assertTrue(Core.removeLayer(2))
        assertEquals(source, timeline())
        assertEquals(listOf(local), Core.storedSelections())
        assertContentEquals(pair, key(2))
        assertTrue(Core.undo())
        verify(3, 0, changed)
        assertTrue(Core.undo())
        verify(0, 3, changed)
        assertTrue(Core.undo())
        verify(0, 3, pair)
        assertTrue(Core.redo())
        verify(0, 3, changed)
    }

    @Test fun batchFiltersAndTransformsChangeOnlyTheExposedKeysAcrossIndependentTracks() {
        val second = RasterTrack(1, listOf(RasterKeyframe(4), RasterKeyframe(8)))
        val animation = source.copy(tracks = listOf(track, second))
        val dark = intArrayOf(green, black)
        val later = intArrayOf(blue, 0)
        val inputs = mapOf(2 to pair, 4 to dark, 7 to reverse, 8 to later)
        assertTrue(Core.replaceTimeline(
            2, 1, listOf(ink, ink), arrayOf(IntArray(2), IntArray(2)), 1, arrayOfNulls(2),
            emptyList(), emptyArray(), animation, read = { inputs.getValue(it.time) },
        ))
        val invert = LayerAdjustment.Invert.encode()
        val both = intArrayOf(0, 1)
        val initial = Core.info()
        assertFalse(Core.applyPixelFilter(both, invert))
        assertEquals(initial, Core.info())
        assertContentEquals(pair, key(2))
        assertTrue(Core.seekTimeline(6))
        assertTrue(Core.applyPixelFilter(both, invert))
        assertEquals(1, Core.info().undoCount)
        val cyan = 0xff00ffff.toInt()
        val yellow = 0xffffff00.toInt()
        val magenta = 0xffff00ff.toInt()
        assertContentEquals(intArrayOf(cyan, yellow), key(2))
        assertContentEquals(intArrayOf(magenta, -1), key(4, 1))
        assertTrue(Core.applyTransform(1f, 0f, 1f, 1f, 0f, true))
        assertContentEquals(intArrayOf(0, magenta), key(4, 1))
        assertContentEquals(intArrayOf(cyan, magenta), project(6))
        assertContentEquals(reverse, key(7))
        assertContentEquals(later, key(8, 1))
        assertTrue(Core.undo())
        assertContentEquals(intArrayOf(magenta, -1), project(6))
        assertTrue(Core.undo())
        assertContentEquals(pair, key(2))
        assertContentEquals(dark, key(4, 1))
        assertTrue(Core.redo())
        assertTrue(Core.redo())
        assertContentEquals(intArrayOf(cyan, magenta), project(6))
        assertEquals(animation.copy(current = 6), timeline())
    }

    @Test fun projectingOtherExposuresPreservesTheActiveSoloTilesAndSelectionRedo() {
        val layers = listOf(
            ink.copy(visible = false),
            ink.copy(node = LayerNode(LayerKind.Clone, argument = 0)),
            ink.copy(node = LayerNode(maskEnabled = true)),
        )
        assertTrue(Core.replaceTimeline(
            2, 1, layers, arrayOf(IntArray(2), intArrayOf(), IntArray(2) { green }), 1,
            arrayOf(null, null, intArrayOf(black, -1)), emptyList(), emptyArray(), source,
            read = { key -> IntArray(2) { if (key.time == 2) red else blue } },
        ))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(Core.undo())
        val rects = IntArray(32)
        fun solo() = Core.beginFrameTiles(rects, false, 1, -2, 0, intArrayOf())
        fun tile() = ByteArray(8).also { assertTrue(Core.renderTile(it, 0, 0, 2, 1)) }
        assertEquals(1, solo())
        val before = tile()
        val doc = Core.info()
        assertEquals(1, doc.redoCount)
        assertContentEquals(intArrayOf(red, green), project(2))
        assertContentEquals(intArrayOf(blue, green), project(7))
        assertContentEquals(intArrayOf(0, green), project(0))
        assertContentEquals(intArrayOf(0xff008080.toInt()), project(8, 1, 1))
        assertFalse(Core.renderTimelineAt(2, IntArray(1), 2, 1))
        assertFalse(Core.renderTimelineAt(2, IntArray(3), 3, 1))
        for (time in listOf(-1, 1_000_001)) {
            assertFalse(Core.renderTimelineAt(time, IntArray(2), 2, 1))
            assertFalse(Core.seekTimeline(time))
        }
        assertContentEquals(before, tile())
        assertEquals(0, solo())
        assertEquals(source, timeline())
        assertEquals(doc, Core.info())
        assertTrue(Core.seekTimeline(8))
        assertEquals(1, solo())
        assertEquals(blue, Core.pickSolo(0, 0, 1, -2))
        assertEquals(doc, Core.info())
        assertTrue(Core.redo())
        assertEquals(8, timeline().current)
        assertEquals(SelectionRect(0, 0, 1, 1), Core.info().selection)
    }

    @Test fun editsBeforeTheFirstKeyAndLossyLayerConversionsFailWithoutErasingOtherFrames() {
        assertTrue(install(source.copy(current = 0)))
        val initial = Core.info()
        assertContentEquals(IntArray(2), plane(0))
        assertFalse(Core.beginStroke(.5f, .5f, 1f, blue, 2f, Core.ROUND))
        assertFalse(Core.fill(0, 0, red))
        assertFalse(Core.clearLayer())
        assertFalse(Core.applyPixelFilter(0, LayerAdjustment.Invert.encode()))
        assertFalse(Core.flipLayer(true))
        assertFalse(Core.applyTransform(1f, 0f, 1f, 1f, 0f, true))
        assertEquals(initial, Core.info())
        assertTrue(edit(Blank.code, 0))
        assertTrue(Core.fill(0, 0, green))
        assertContentEquals(intArrayOf(green, green), key(0))
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        assertFalse(edit(Blank.code, 1))
        assertFalse(Core.editNode(0, NodeAction.ApplyMask))
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.addLayer("Top"))
        assertFalse(Core.mergeDown(1))
        assertTrue(Core.editNode(0, NodeAction.Group, name = "Nested"))
        assertFalse(Core.editNode(1, NodeAction.FlattenGroup))
        assertContentEquals(pair, key(2))
        assertContentEquals(reverse, key(7))
    }

    @Test fun onlyOrdinaryEditablePaintLayersCanStartATrackAndAStaleInstallCannotOverwriteANewerEdit() {
        val layers = listOf(
            ink.copy(isBackground = true), ink, ink.copy(locked = true), ink.copy(visible = false),
            ink.copy(node = LayerNode(LayerKind.Clone, argument = 1)),
            ink.copy(node = LayerNode(LayerKind.Group)),
            ink.copy(node = LayerNode(textItems = listOf(TypographyConfig(text = "A")))),
        )
        val planes = arrayOf(intArrayOf(-1, -1), pair, pair, pair, intArrayOf(), intArrayOf(), pair)
        assertTrue(Core.replaceDocument(2, 1, layers, planes, 1))
        val initial = Core.info()
        for (i in layers.indices) if (i != 1) assertFalse(edit(Enable.code, index = i))
        assertEquals(initial, Core.info())
        assertFalse(install { assertTrue(Core.fill(0, 0, green)) })
        assertNull(Core.timeline())
        assertContentEquals(intArrayOf(green, blue), plane(1))
        assertTrue(Core.undo())
        assertContentEquals(pair, plane(1))
        assertTrue(edit(Enable.code, index = 1))
        assertFalse(edit(Remove.code, 0, index = 1))
        assertContentEquals(pair, key(0, 1))
    }

    @Test fun keyAndPixelLimitsCountAllDormantFramesIndependentlyOfTheLayerLimit() {
        val many = RasterTrack(0, List(129) { RasterKeyframe(it) })
        val animation = RasterTimeline(24, 0, 128, 0, listOf(many))
        assertTrue(Core.replaceTimeline(
            1, 1, listOf(ink), arrayOf(intArrayOf(0)), 0, arrayOfNulls(1), emptyList(), emptyArray(),
            animation, read = { intArrayOf(red) },
        ))
        val initial = Core.info()
        // One exposed layer fits but its 128 other keys do not. Reject before expanding any key.
        val width = 1024
        val height = desktopRasterLimits.maxTotalPixels / (width * many.frames.size) + 1
        assertTrue(desktopRasterLimits.fits(width, height, 1))
        assertFalse(Core.resizeImage(width, height, true))
        assertFalse(Core.resizeCanvas(width, height, 0, 0))
        assertEquals(initial, Core.info())
        repeat(30) { assertTrue(Core.duplicateLayer(0, "Copy $it")) }
        val full = Core.info()
        assertEquals(31, full.layers.size)
        assertFalse(Core.duplicateLayer(0, "Over 4096 keys"))
        assertEquals(full, Core.info())
        assertEquals(31, timeline().tracks.size)
        assertContentEquals(intArrayOf(red), key(128, 30))
    }
}
