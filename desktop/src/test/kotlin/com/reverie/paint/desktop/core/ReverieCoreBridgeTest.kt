// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.UndoLimits
import kotlin.test.*

/** Exercises the packaged JNI binary through the same entry points used by the editor. */
class ReverieCoreBridgeTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()

    @AfterTest
    fun closeDocument() {
        Core.setUndoLimit(UndoLimits.DEFAULT)
        Core.closeDocument()
    }

    private fun pixels(): IntArray {
        val info = Core.info()
        return IntArray(info.width * info.height).also { assertTrue(Core.render(it)) }
    }

    private fun layer(index: Int): IntArray {
        val info = Core.info()
        return IntArray(info.width * info.height).also { assertTrue(Core.readLayer(index, it)) }
    }

    private fun line(brush: Int, x: Float = 1.5f, y: Float = 1.5f, endX: Float = 8.5f, endY: Float = 8.5f) {
        assertTrue(Core.beginStroke(x, y, 1f, red, 1f, brush))
        assertTrue(Core.moveStroke(floatArrayOf(endX, endY, 1f), 1))
        assertTrue(Core.endStroke())
    }

    @Test
    fun historyDepthTracksEvictionRedoBranchesAndStrokeGuards() {
        Core.setUndoLimit(128)
        assertTrue(Core.newDocument(8, 8, 0))
        fun depths(undo: Int, redo: Int) = with(Core.info()) {
            assertEquals(undo, undoCount)
            assertEquals(redo, redoCount)
            assertEquals(undo > 0, canUndo)
            assertEquals(redo > 0, canRedo)
        }
        depths(0, 0)
        repeat(140) { assertTrue(Core.renameLayer(0, "Layer $it")) }
        depths(128, 0)
        repeat(3) { assertTrue(Core.undo()) }
        depths(125, 3)
        assertTrue(Core.beginStroke(1f, 1f, 1f, red, 2f, Core.ROUND))
        depths(0, 0)
        Core.cancelStroke()
        depths(125, 3)
        assertTrue(Core.redo())
        depths(126, 2)
        assertTrue(Core.renameLayer(0, "New branch"))
        depths(127, 0)
        assertTrue(Core.newDocument(2, 2, 0))
        depths(0, 0)
    }

    @Test
    fun importPreservesTransparentRgbUtf16AndLayerAttributes() {
        val info = listOf(
            LayerInfo(88, "", visible = true, opacity = 255),
            LayerInfo(89, "笔刷 🎨\u0000🌈", visible = false, opacity = 110, locked = true),
        )
        val base = intArrayOf(0x00123456, red, -1)
        val top = intArrayOf(blue, 0, 0x40010203)
        assertTrue(Core.replaceDocument(3, 1, info, arrayOf(base, top), 0))
        val imported = Core.info()
        assertEquals(0, imported.active)
        assertEquals(info, imported.layers.mapIndexed { i, layer -> layer.copy(id = 88L + i) })
        assertContentEquals(base, layer(0))
        assertContentEquals(top, layer(1))
        assertContentEquals(intArrayOf(0, red, -1), pixels())
        base.fill(0)
        assertEquals(red, Core.pick(1, 0))
        assertFalse(Core.undo())
    }

    @Test
    fun failedImportDoesNotReplaceDocumentOrEraseUndoHistory() {
        assertTrue(Core.newDocument(3, 2))
        assertTrue(Core.fill(1, 1, red))
        val old = Core.info()
        val valid = IntArray(6)
        val badName = old.layers[1].copy(name = "a".repeat(Core.MAX_NAME_LENGTH + 1))
        val badAlpha = old.layers[1].copy(opacity = 256)
        assertFalse(Core.newDocument(0, 1))
        assertFalse(Core.newDocument(Int.MAX_VALUE, 1))
        assertFalse(Core.newDocument(Core.MAX_SIDE + 1, Core.MAX_SIDE))
        assertFalse(Core.replaceDocument(3, 2, old.layers, arrayOf(valid), 0))
        assertFalse(Core.replaceDocument(3, 2, old.layers, arrayOf(valid, IntArray(5)), 0))
        assertFalse(Core.replaceDocument(3, 2, old.layers, arrayOf(valid, valid), 2))
        for (bad in listOf(badAlpha, badName)) {
            assertFalse(Core.replaceDocument(3, 2, listOf(old.layers[0], bad), arrayOf(valid, valid), 1))
        }
        assertEquals(old, Core.info())
        assertTrue(pixels().all { it == red })
        assertTrue(Core.undo())
        assertTrue(pixels().all { it == -1 })
    }

    @Test
    fun rejectsInvalidLayerAndBufferRequests() {
        assertTrue(Core.newDocument(3, 2, 0))
        val old = Core.info()
        assertFalse(Core.removeLayer(0))
        assertFalse(Core.selectLayer(-1))
        assertFalse(Core.moveLayer(0, 1))
        assertFalse(Core.setLayerOpacity(0, -1))
        assertFalse(Core.setLayerVisible(Int.MAX_VALUE, false))
        assertFalse(Core.renameLayer(0, "x".repeat(Core.MAX_NAME_LENGTH + 1)))
        assertFalse(Core.fill(-1, 0, red))
        assertFalse(Core.renderFrame(ByteArray(23)))
        assertFalse(Core.render(IntArray(5)))
        assertFalse(Core.readLayer(1, IntArray(6)))
        assertFalse(Core.readLayer(0, IntArray(5)))
        assertEquals(0, Core.pick(3, 0))
        assertEquals(old, Core.info())
    }

    @Test
    fun selectionDoesNotDirtyAndLockedOrHiddenLayersRejectPainting() {
        assertTrue(Core.newDocument(5, 4))
        assertTrue(Core.info().layers.first().locked)
        assertFalse(Core.info().canUndo)
        assertFalse(Core.info().layers.last().locked)
        val revision = Core.info().revision
        assertTrue(Core.selectLayer(0))
        assertEquals(revision, Core.info().revision)
        val paper = Core.info()
        assertTrue(Core.setLayerLocked(0, true))
        assertFalse(Core.setLayerLocked(0, false))
        assertEquals(paper, Core.info())
        val locked = Core.info()
        assertFalse(Core.beginStroke(.5f, .5f, 1f, red, 5f, Core.ROUND))
        assertFalse(Core.clearLayer())
        assertFalse(Core.removeLayer(0))
        assertFalse(Core.fill(0, 0, blue))
        assertEquals(locked, Core.info())
        assertTrue(Core.selectLayer(1))
        assertTrue(Core.setLayerVisible(1, false))
        assertFalse(Core.fill(0, 0, blue))
        assertFalse(Core.beginStroke(.5f, .5f, 1f, red, 5f, Core.ROUND))
        assertTrue(Core.setLayerVisible(1, true))
        assertTrue(Core.fill(0, 0, blue))
    }

    @Test
    fun layerIdentityOrderAndOpacityAreUndoable() {
        assertTrue(Core.newDocument(70, 68, red))
        assertTrue(Core.fill(0, 0, blue))
        val initial = Core.info()
        val selected = initial.layers[1]
        assertTrue(Core.setLayerOpacity(1, 128))
        assertEquals(0xff7f0080.toInt(), Core.pick(69, 67))
        assertTrue(Core.moveLayer(1, 0))
        assertEquals(0, Core.info().active)
        assertEquals(selected.id, Core.info().layers.first().id)
        assertEquals(red, Core.pick(69, 67))
        assertTrue(Core.renameLayer(0, "🌊"))
        assertTrue(Core.addLayer("Middle"))
        assertEquals(1, Core.info().active)
        assertTrue(Core.removeLayer(0))
        assertEquals("Middle", Core.info().layers[Core.info().active].name)
        repeat(5) { assertTrue(Core.undo()) }
        assertEquals(initial.revision, Core.info().revision)
        assertEquals(initial.layers, Core.info().layers)
        assertEquals(blue, Core.pick(69, 67))
        assertTrue(Core.redo())
        assertEquals(0xff7f0080.toInt(), Core.pick(69, 67))
        assertTrue(Core.clearLayer())
        assertFalse(Core.redo())
        assertEquals(red, Core.pick(69, 67))
    }

    @Test
    fun premultipliedFrameAndStraightArgbAreSeparateTransfers() {
        assertTrue(Core.newDocument(2, 2, 0))
        assertTrue(Core.fill(0, 0, 0x4080ff40))
        val frame = ByteArray(16)
        assertTrue(Core.renderFrame(frame))
        assertContentEquals(byteArrayOf(16, 64, 32, 64), frame.copyOf(4))
        assertEquals(0x4080ff40, Core.pick(0, 0))
        assertTrue(Core.fill(0, 0, red))
        assertContentEquals(byteArrayOf(16, 64, 32, 64), frame.copyOf(4))
        assertContentEquals(IntArray(4) { red }, pixels())
    }

    @Test
    fun partialStrokePreviewIsCancellableWithoutChangingSavedRevision() {
        assertTrue(Core.newDocument(256, 256, 0))
        val original = Core.info()
        assertTrue(Core.beginStroke(10.5f, 1.5f, 1f, blue, 8f, Core.ROUND))
        assertTrue(Core.moveStroke(floatArrayOf(245.5f, 236.5f, 1f), 1))
        assertEquals(blue, Core.pick(210, 201))
        assertFalse(Core.readLayer(0, IntArray(256 * 256)))
        assertFalse(Core.addLayer("test"))
        assertFalse(Core.undo())
        assertEquals(original.revision, Core.info().revision)
        Core.cancelStroke()
        assertEquals(original, Core.info())
        assertTrue(pixels().all { it == 0 })
        assertFalse(Core.endStroke())
    }

    @Test
    fun aLongStrokeSpansPartialEdgeTilesAndOnlyOneUndoStep() {
        assertTrue(Core.newDocument(131, 65, 0))
        val old = Core.info()
        assertTrue(Core.beginStroke(.5f, 64.5f, 1f, red, 1f, Core.ROUND))
        assertTrue(Core.moveStroke(floatArrayOf(65.5f, 64.5f, 1f, 160.5f, 64.5f, 1f), 2))
        val preview = pixels()
        assertTrue(Core.endStroke())
        val edited = Core.info()
        assertNotEquals(old.revision, edited.revision)
        assertContentEquals(preview, layer(0))
        assertTrue((0..130).all { Core.pick(it, 64) == red && Core.pick(it, 63) == 0 })
        assertTrue(Core.undo())
        assertEquals(old.revision, Core.info().revision)
        assertTrue(pixels().all { it == 0 })
        assertFalse(Core.undo())
        assertTrue(Core.redo())
        assertEquals(edited.revision, Core.info().revision)
        assertContentEquals(preview, pixels())
    }

    @Test
    fun overlapDoesNotIncreaseOpacityAndEraserOnlyAffectsSelectedLayer() {
        assertTrue(Core.newDocument(20, 20, red))
        val halfBlue = 0x800000ff.toInt()
        assertTrue(Core.beginStroke(5.5f, 5.5f, 1f, halfBlue, 4f, Core.ROUND))
        assertTrue(Core.moveStroke(floatArrayOf(17f, 5.5f, 1f, 5.5f, 5.5f, 1f), 2))
        assertTrue(Core.endStroke())
        assertEquals(halfBlue, layer(1)[5 * 20 + 9])
        assertTrue(Core.beginStroke(9.5f, 5.5f, 1f, -1, 3f, Core.ERASER))
        assertEquals(red, Core.pick(9, 5))
        assertTrue(Core.endStroke())
        assertEquals(0, layer(1)[5 * 20 + 9])
        assertEquals(red, layer(0)[5 * 20 + 9])
        assertTrue(Core.undo())
        assertEquals(halfBlue, layer(1)[5 * 20 + 9])
    }

    @Test
    fun pressureCoverageAndBrushProfilesDiffer() {
        fun dab(kind: Int, pressure: Float = 1f): IntArray {
            assertTrue(Core.newDocument(32, 32, 0))
            assertTrue(Core.beginStroke(10.5f, 10.5f, pressure, red, 15.5f, kind))
            assertTrue(Core.endStroke())
            return pixels()
        }
        val round = dab(Core.ROUND)
        assertTrue(round.any { it ushr 24 in 1..254 })
        assertTrue(round.count { it != 0 } > dab(Core.ROUND, .2f).count { it != 0 })
        assertTrue(dab(Core.ROUND, 0f).all { it == 0 })
        assertEquals(red, dab(Core.SOFT)[10 * 32 + 10])
        assertFalse(round.contentEquals(dab(Core.SOFT)))
        assertFalse(round.contentEquals(dab(Core.PENCIL)))
    }

    @Test
    fun shapePreviewsUseTheOriginalAnchorAndLatestPositionOnly() {
        assertTrue(Core.newDocument(20, 20, 0))
        assertTrue(Core.beginStroke(1.5f, 1.5f, 1f, red, 1f, Core.LINE))
        assertTrue(Core.moveStroke(floatArrayOf(18.5f, 1.5f, 1f), 1))
        assertEquals(red, Core.pick(18, 1))
        assertTrue(Core.moveStroke(floatArrayOf(18.5f, 18.5f, 1f, 1.5f, 18.5f, 1f), 2))
        assertEquals(0, Core.pick(18, 1))
        assertEquals(red, Core.pick(1, 15))
        assertTrue(Core.endStroke())
        assertTrue(Core.undo())
        line(Core.RECT, 16.5f, 16.5f, 2.5f, 2.5f)
        assertEquals(red, Core.pick(2, 2))
        assertEquals(red, Core.pick(9, 16))
        assertEquals(0, Core.pick(9, 9))
        assertTrue(Core.undo())
        line(Core.ELLIPSE, 16.5f, 16.5f, 2.5f, 2.5f)
        assertEquals(0, Core.pick(2, 2))
        assertEquals(red, Core.pick(9, 16))
        assertEquals(0, Core.pick(9, 9))
    }

    @Test
    fun floodFillVisitsOnlyFourConnectedMatchingPixels() {
        val bytes = intArrayOf(0x00001122, 0x00003344, red, red, red, 0)
        assertTrue(Core.replaceDocument(3, 2, listOf(LayerInfo(1, "A", true, 255)), arrayOf(bytes), 0))
        assertTrue(Core.fill(0, 0, blue))
        assertContentEquals(intArrayOf(blue, blue, red, red, red, 0), layer(0))
        val revision = Core.info().revision
        assertTrue(Core.fill(0, 0, blue))
        assertEquals(revision, Core.info().revision)
        assertTrue(Core.undo())
        assertContentEquals(bytes, layer(0))
    }

    @Test
    fun invalidSampleBatchesCannotPartiallyPaintOrWriteOutOfBounds() {
        assertTrue(Core.newDocument(12, 12, 0))
        assertFalse(Core.beginStroke(Float.NaN, 0f, 1f, blue, 2f, Core.ROUND))
        assertFalse(Core.beginStroke(1f, 0f, 1f, blue, Float.POSITIVE_INFINITY, Core.ROUND))
        assertFalse(Core.beginStroke(1f, 0f, 1f, blue, 2f, 1000))
        assertTrue(Core.beginStroke(1f, 0f, 1f, blue, 2f, Core.ROUND))
        val before = pixels()
        assertFalse(Core.moveStroke(floatArrayOf(4f, 5f, 1f, Float.NaN, 0f, 1f), 2))
        assertFalse(Core.moveStroke(floatArrayOf(2f, 1f), 1))
        assertFalse(Core.moveStroke(FloatArray(3), Int.MAX_VALUE))
        assertFalse(Core.moveStroke(FloatArray(Core.MAX_BATCH * 3 + 3), Core.MAX_BATCH + 1))
        assertContentEquals(before, pixels())
        assertTrue(Core.moveStroke(floatArrayOf(-5000f, -5000f, 1f, -5000f, 100f, 1f), 2))
        assertTrue(Core.endStroke())
    }

    @Test
    fun importHonorsLayerLimitAndDoesNotLeakPreviousState() {
        assertTrue(Core.newDocument(10, 10))
        line(Core.ROUND)
        val saved = Core.info().revision
        assertTrue(Core.beginStroke(.5f, .5f, 1f, blue, 2f, Core.ROUND))
        val layers = List(Core.MAX_LAYERS) { LayerInfo(it.toLong(), "L$it", true, 255) }
        assertTrue(Core.replaceDocument(1, 1, layers, Array(layers.size) { intArrayOf(-1) }, layers.lastIndex))
        assertFalse(Core.endStroke())
        assertFalse(Core.undo())
        assertFalse(Core.addLayer("Overflow"))
        assertEquals(Core.MAX_LAYERS, Core.info().layers.size)
        assertNotEquals(saved, Core.info().revision)
        Core.closeDocument()
        assertEquals(-1, Core.info().active)
        assertFalse(Core.render(IntArray(10)))
        assertFalse(Core.undo())
        assertFalse(Core.redo())
    }

    @Test
    fun historyIsBoundedAndAnEditAfterUndoDiscardsTheRedoBranch() {
        Core.setUndoLimit(128)
        assertTrue(Core.newDocument(1, 1, 0))
        repeat(140) { assertTrue(Core.renameLayer(0, "name-$it")) }
        var count = 0
        while (Core.undo()) count++
        assertEquals(128, count)
        assertTrue(Core.redo())
        val rev = Core.info().revision
        assertTrue(Core.renameLayer(0, "new branch"))
        assertFalse(Core.redo())
        assertNotEquals(rev, Core.info().revision)
        assertTrue(Core.undo())
        assertEquals(rev, Core.info().revision)
    }

    @Test
    fun tileUpdatesSurviveColorPickerAndReportCancelledPreview() {
        val rects = IntArray(32)
        assertEquals(-1, Core.beginRenderTiles(rects))
        assertTrue(Core.newDocument(130, 67, 0))
        assertEquals(-1, Core.beginRenderTiles(IntArray(31)))
        assertEquals(1, Core.beginRenderTiles(rects))
        assertContentEquals(intArrayOf(0, 0, 130, 67), rects.copyOf(4))
        assertEquals(0, Core.beginRenderTiles(rects))

        val translucent = 0x80604020.toInt()
        assertTrue(Core.beginStroke(129.5f, 66.5f, 1f, translucent, 1f, Core.ROUND))
        assertEquals(translucent, Core.pick(129, 66))
        assertEquals(1, Core.beginRenderTiles(rects))
        assertTrue(rects[0] in 127..129 && rects[1] in 64..66)
        assertEquals(130, rects[0] + rects[2])
        assertEquals(67, rects[1] + rects[3])
        val tile = ByteArray(2 * 3 * 4)
        assertFalse(Core.renderTile(tile, 128, 64, 2, 4))
        assertFalse(Core.renderTile(tile, Int.MAX_VALUE, 0, 2, 3))
        assertFalse(Core.renderTile(tile, 0, 0, Int.MAX_VALUE, 3))
        assertFalse(Core.renderTile(ByteArray(tile.size - 1), 128, 64, 2, 3))
        assertTrue(Core.renderTile(tile, 128, 64, 2, 3))
        assertContentEquals(ByteArray(20) + byteArrayOf(16, 32, 48, -128), tile)
        assertEquals(0, Core.beginRenderTiles(rects))
        Core.cancelStroke()
        assertEquals(1, Core.beginRenderTiles(rects))
        assertTrue(Core.renderTile(tile, 128, 64, 2, 3))
        assertContentEquals(ByteArray(tile.size), tile)
        assertEquals(1, Core.beginRenderTiles(rects, forceFull = true))
        assertContentEquals(intArrayOf(0, 0, 130, 67), rects.copyOf(4))
    }

    @Test
    fun editingACopyLeavesOriginalUnchangedAndMergeFlattensOpacity() {
        assertTrue(Core.newDocument(4, 5, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.setLayerOpacity(0, 170))
        val original = Core.info().layers[0]
        assertTrue(Core.duplicateLayer(0, "Copy"))
        val copy = Core.info().layers[1]
        assertEquals(1, Core.info().active)
        assertNotEquals(original.id, copy.id)
        assertEquals(original.copy(id = copy.id, name = "Copy"), copy)
        assertContentEquals(layer(0), layer(1))
        assertTrue(Core.fill(0, 0, blue))
        assertEquals(red, layer(0)[0])
        assertEquals(blue, layer(1)[0])
        assertFalse(Core.mergeDown(0))
        assertTrue(Core.setLayerLocked(0, true))
        assertFalse(Core.mergeDown(1))
        assertTrue(Core.setLayerLocked(0, false))
        assertTrue(Core.setLayerVisible(1, false))
        assertFalse(Core.mergeDown(1))
        assertTrue(Core.setLayerVisible(1, true))
        val visible = pixels()
        assertTrue(Core.mergeDown(1))
        assertEquals(listOf(original.copy(opacity = 255)), Core.info().layers)
        assertContentEquals(visible, layer(0))
        assertContentEquals(visible, pixels())
        assertTrue(Core.undo())
        assertEquals(listOf(original, copy), Core.info().layers)
        assertEquals(red, layer(0)[0])
        assertEquals(blue, layer(1)[0])
        assertTrue(Core.redo())
        assertContentEquals(visible, pixels())
    }

    @Test
    fun rotationAndCropTransformHiddenLayersAndRestoreDimensionsOnUndo() {
        val layerInfo = listOf(LayerInfo(3, "first", true, 255), LayerInfo(5, "second", false, 255, true))
        val a = intArrayOf(red, 0, blue, 1, 2, 3)
        val b = intArrayOf(4, 5, 6, 7, 8, 9)
        assertTrue(Core.replaceDocument(3, 2, layerInfo, arrayOf(a, b), 0))
        val initial = Core.info()
        assertFalse(Core.cropCanvas(-1, 0, 1, 1))
        assertFalse(Core.cropCanvas(0, 0, 1, 0))
        assertFalse(Core.cropCanvas(2, 0, 2, 2))
        assertFalse(Core.cropCanvas(0, Int.MAX_VALUE, 1, 1))
        assertFalse(Core.cropCanvas(0, 0, Int.MAX_VALUE, 1))
        assertTrue(Core.cropCanvas(0, 0, 3, 2))
        assertEquals(initial, Core.info())
        assertTrue(Core.rotateCanvas(clockwise = true))
        val rotated = Core.info()
        assertEquals(2, rotated.width)
        assertEquals(3, rotated.height)
        assertContentEquals(intArrayOf(1, red, 2, 0, 3, blue), layer(0))
        assertContentEquals(intArrayOf(7, 4, 8, 5, 9, 6), layer(1))
        assertTrue(Core.cropCanvas(1, 1, 1, 2))
        assertContentEquals(intArrayOf(0, blue), pixels())
        assertContentEquals(intArrayOf(5, 6), layer(1))
        assertTrue(Core.undo())
        assertEquals(rotated.revision, Core.info().revision)
        assertTrue(Core.rotateCanvas(clockwise = false))
        assertContentEquals(a, layer(0))
        assertContentEquals(b, layer(1))
        assertEquals(initial.layers, Core.info().layers)
        assertEquals(3, Core.info().width)
        assertEquals(2, Core.info().height)
    }

    @Test
    fun flipsAndFiltersRespectSelectionLocksAndStraightAlpha() {
        val hidden = 0x000000ff
        val data = intArrayOf(hidden, red, hidden, hidden, hidden, hidden)
        val base = IntArray(6) { blue }
        assertTrue(Core.newDocument(3, 2))
        assertTrue(Core.replaceDocument(3, 2, Core.info().layers, arrayOf(base, data), 1))
        assertFalse(Core.filterLayer(Int.MAX_VALUE))
        assertTrue(Core.setLayerLocked(1, true))
        assertFalse(Core.flipLayer(true))
        assertFalse(Core.filterLayer(Core.INVERT))
        assertTrue(Core.setLayerLocked(1, false))
        assertTrue(Core.flipLayer(false))
        assertEquals(red, layer(1)[4])
        assertTrue(Core.undo())
        assertTrue(Core.filterLayer(Core.INVERT))
        assertEquals(0xff00ffff.toInt(), layer(1)[1])
        assertEquals(hidden, layer(1)[0])
        assertTrue(Core.undo())
        assertTrue(Core.filterLayer(Core.GRAYSCALE))
        val gray = layer(1)[1]
        assertEquals(gray and 255, (gray ushr 8) and 255)
        assertEquals(gray and 255, (gray ushr 16) and 255)
        assertEquals(255, gray ushr 24)
        assertTrue(Core.undo())
        assertTrue(Core.filterLayer(Core.BLUR))
        assertTrue(layer(1).all { it ushr 24 in 1..254 && it and 0x00ffffff == 0x00ff0000 })
        assertContentEquals(base, layer(0))
        assertTrue(Core.undo())
        assertContentEquals(data, layer(1))
    }

    @Test
    fun documentPigmentMixesAtBrushCoverageWithoutLeakingAcrossDocuments() {
        val yellow = 0xffffff00.toInt()
        val halfBlue = 0x800000ff.toInt()
        fun dab(): Int {
            assertTrue(Core.beginStroke(4.5f, 4.5f, 1f, halfBlue, 5f, Core.ROUND))
            assertFalse(Core.setPigmentMixing(true))
            assertTrue(Core.endStroke())
            return Core.pick(4, 4)
        }
        fun create() {
            assertTrue(Core.newDocument(9, 9, 0))
            assertTrue(Core.fill(0, 0, yellow))
        }
        create()
        val linear = dab()
        assertTrue(Core.undo())
        assertTrue(Core.setPigmentMixing(true))
        val mixed = dab()
        assertNotEquals(linear, mixed)
        assertTrue((mixed ushr 8 and 255) > (mixed ushr 16 and 255))
        assertTrue(Core.undo())
        assertEquals(yellow, Core.pick(4, 4))
        assertTrue(Core.redo())
        assertEquals(mixed, Core.pick(4, 4))
        create()
        assertEquals(linear, dab())
        Core.closeDocument()
        assertFalse(Core.setPigmentMixing(true))
    }

    @Test
    fun calligraphySprayAndPigmentHaveDistinctProfiles() {
        assertTrue(Core.newDocument(65, 65, 0))
        assertTrue(Core.beginStroke(32.5f, 32.5f, 1f, red, 32f, Core.CALLIGRAPHY))
        assertTrue(Core.endStroke())
        assertEquals(red, Core.pick(25, 39))
        assertEquals(0, Core.pick(25, 25))
        assertTrue(Core.undo())
        assertTrue(Core.beginStroke(32.5f, 32.5f, 1f, red, 32f, Core.SPRAY))
        val spray = pixels()
        assertTrue(spray.count { it != 0 } in 40..350)
        assertTrue(Core.moveStroke(floatArrayOf(32.5f, 32.5f, 1f), 1))
        assertTrue(Core.endStroke())
        assertContentEquals(spray, pixels())
        assertTrue(Core.undo())
        assertTrue(Core.beginStroke(32.5f, 32.5f, 1f, blue, 9f, Core.PIGMENT))
        assertEquals(blue, Core.pick(32, 32))
        Core.cancelStroke()
        val yellow = 0xffffff00.toInt()
        assertTrue(Core.fill(0, 0, yellow))
        assertTrue(Core.beginStroke(32.5f, 32.5f, 1f, blue, 9f, Core.PIGMENT))
        val mixed = Core.pick(32, 32)
        assertEquals(0xff106964.toInt(), mixed)
        assertTrue(Core.endStroke())
        assertEquals(mixed, layer(0)[32 * 65 + 32])
        assertTrue(Core.undo())
        assertEquals(yellow, Core.pick(32, 32))
    }

    @Test
    fun selectionClipsStrokesAndFillAndFollowsLayerSwitches() {
        assertTrue(Core.newDocument(10, 4, -1))
        val initial = Core.info()
        val rect = SelectionRect(2, 1, 3, 2)
        assertTrue(Core.setSelection(2, 1, 3, 2))
        assertEquals(initial.copy(undoCount = 1, selection = rect), Core.info())
        assertTrue(Core.selectLayer(0))
        assertEquals(rect, Core.info().selection)
        assertTrue(Core.selectLayer(1))
        assertFalse(Core.fill(0, 1, red))
        assertTrue(Core.fill(2, 1, blue))
        assertEquals(6, layer(1).count { it == blue })
        assertTrue(Core.beginStroke(.5f, 1.5f, 1f, red, 1f, Core.ROUND))
        assertFalse(Core.deselect())
        assertFalse(Core.setSelection(0, 0, 1, 1))
        assertTrue(Core.moveStroke(floatArrayOf(9.5f, 1.5f, 1f), 1))
        assertFalse(Core.copySelection(IntArray(6)))
        assertTrue(Core.endStroke())
        assertEquals(3, layer(1).count { it == red })
        assertEquals(3, layer(1).count { it == blue })
        assertEquals(-1, Core.pick(5, 1))
        val copy = IntArray(6)
        assertFalse(Core.copySelection(IntArray(5)))
        assertTrue(Core.copySelection(copy))
        assertContentEquals(intArrayOf(red, red, red, blue, blue, blue), copy)
        val painted = layer(1)
        assertTrue(Core.deselect())
        val all = IntArray(40)
        assertTrue(Core.copySelection(all))
        assertContentEquals(painted, all)
        assertTrue(Core.undo())
        assertEquals(rect, Core.info().selection)
        assertContentEquals(painted, layer(1))
        assertTrue(Core.undo())
        assertEquals(6, layer(1).count { it == blue })
        assertTrue(Core.redo())
        assertEquals(rect, Core.info().selection)
        assertContentEquals(painted, layer(1))
        assertTrue(Core.redo())
        assertNull(Core.info().selection)
    }

    @Test
    fun localEditsCannotTouchPixelsOrSampleBlurBeyondSelection() {
        assertTrue(Core.newDocument(6, 1, 0))
        val initial = intArrayOf(blue, red, red, blue, red, blue)
        assertTrue(Core.replaceDocument(6, 1, Core.info().layers, arrayOf(initial), 0))
        assertTrue(Core.setSelection(1, 0, 2, 1))
        assertTrue(Core.filterLayer(Core.BLUR))
        assertContentEquals(initial, layer(0))
        assertTrue(Core.setSelection(2, 0, 2, 1))
        assertTrue(Core.flipLayer(horizontal = true))
        assertContentEquals(intArrayOf(blue, red, blue, red, red, blue), layer(0))
        assertTrue(Core.clearLayer())
        assertContentEquals(intArrayOf(blue, red, 0, 0, red, blue), layer(0))
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertContentEquals(initial, layer(0))
    }

    @Test
    fun moveUsesTheOriginalSelectionEvenOnOverlapAndDoesNotEraseTransparentDestinations() {
        val data = intArrayOf(red, blue, 0, -1, -1, red)
        assertTrue(Core.newDocument(6, 1, 0))
        assertTrue(Core.replaceDocument(6, 1, Core.info().layers, arrayOf(data), 0))
        assertFalse(Core.moveSelection(1, 0))
        assertTrue(Core.setSelection(0, 0, 3, 1))
        val original = Core.info()
        assertFalse(Core.moveSelection(-1, 0))
        assertFalse(Core.moveSelection(Int.MAX_VALUE, 0))
        assertFalse(Core.moveSelection(0, Int.MIN_VALUE))
        assertTrue(Core.moveSelection(0, 0))
        assertEquals(original, Core.info())
        assertTrue(Core.moveSelection(1, 0))
        val moved = intArrayOf(0, red, blue, -1, -1, red)
        assertContentEquals(moved, layer(0))
        assertEquals(SelectionRect(1, 0, 3, 1), Core.info().selection)
        assertTrue(Core.undo())
        assertContentEquals(data, layer(0))
        assertEquals(original.selection, Core.info().selection)
        assertEquals(original.revision, Core.info().revision)
        assertTrue(Core.redo())
        assertContentEquals(moved, layer(0))
        assertEquals(SelectionRect(1, 0, 3, 1), Core.info().selection)
    }

    @Test
    fun pasteClipsToCanvasBlendsStraightAlphaAndRestoresPreviousSelectionOnUndo() {
        assertTrue(Core.newDocument(4, 3, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.setSelection(3, 2, 1, 1))
        val previous = Core.info()
        val data = intArrayOf(-1, 0x00123456, blue, 0x800000ff.toInt(), blue, blue)
        assertTrue(Core.pasteSelection(-1, 0, 2, 3, data))
        assertEquals(SelectionRect(0, 0, 1, 3), Core.info().selection)
        assertEquals(red, Core.pick(0, 0))
        assertEquals(0xff7f0080.toInt(), Core.pick(0, 1))
        assertEquals(blue, Core.pick(0, 2))
        assertEquals(red, Core.pick(1, 1))
        assertTrue(Core.undo())
        assertEquals(previous.revision, Core.info().revision)
        assertEquals(previous.selection, Core.info().selection)
        assertTrue(layer(0).all { it == red })
        assertTrue(Core.redo())
        assertEquals(SelectionRect(0, 0, 1, 3), Core.info().selection)
        val rev = Core.info().revision
        assertTrue(Core.pasteSelection(3, 2, 2, 2, IntArray(4)))
        assertEquals(rev, Core.info().revision)
        assertEquals(SelectionRect(3, 2, 1, 1), Core.info().selection)
    }

    @Test
    fun selectionRejectsInvalidAndLockedEditsAndTracksGeometryChanges() {
        assertTrue(Core.newDocument(6, 5, 0))
        val data = intArrayOf(red)
        assertTrue(Core.setSelection(1, 2, 2, 3))
        val before = Core.info()
        for (bad in listOf(Int.MIN_VALUE, -1, 0, 100, Int.MAX_VALUE)) {
            assertFalse(Core.setSelection(0, 0, bad, 1))
            assertFalse(Core.setSelection(0, 0, 1, bad))
            assertFalse(Core.pasteSelection(0, 0, bad, 1, data))
            if (bad != 0) {
                assertFalse(Core.setSelection(bad, 0, 1, 1))
                assertFalse(Core.pasteSelection(0, bad, 1, 1, data))
            }
        }
        assertFalse(Core.pasteSelection(0, 0, 2, 2, data))
        assertEquals(before, Core.info())
        assertTrue(Core.setLayerLocked(0, true))
        assertFalse(Core.moveSelection(1, 0))
        assertFalse(Core.pasteSelection(0, 0, 1, 1, data))
        assertTrue(Core.copySelection(IntArray(6)))
        assertTrue(Core.rotateCanvas(true))
        assertEquals(SelectionRect(0, 1, 3, 2), Core.info().selection)
        assertTrue(Core.undo())
        assertEquals(before.selection, Core.info().selection)
        assertTrue(Core.cropCanvas(0, 0, 1, 1))
        assertNull(Core.info().selection)
        assertTrue(Core.undo())
        assertEquals(before.selection, Core.info().selection)
        assertTrue(Core.newDocument(3, 2, 0))
        assertNull(Core.info().selection)
    }

    @Test
    fun separableBlendModesApplyOnlyToOverlappingAlphaCoverage() {
        // Reference straight sRGB results for an opaque pair, then a translucent pair
        // with 201/255 layer opacity. Values are rounded once after compositing.
        val references = mapOf(
            "normal" to (0xffcf5315 to 0xa6a15f49),
            "darken" to (0xff405315 to 0xa67d5f49),
            "multiply" to (0xff34270f to 0xa6795448),
            "lighten" to (0xffcf78b8 to 0xa6a16873),
            "screen" to (0xffdba4be to 0xa6a47474),
            "overlay" to (0xff684e7d to 0xa6875e64),
            "hard_light" to (0xffb74e1e to 0xa69b5e4c),
            "diff" to (0xff8f25a3 to 0xa691536e),
            "exclusion" to (0xffa77daf to 0xa6976a71),
        )
        // Krita RGB8 quantizes intermediate channels. Verify its exact values separately.
        val kritaAlpha = listOf(
            0xa6a15f4a, 0xa67c5f4b, 0xa679544a, 0xa6a16875, 0xa6a47376,
            0xa6865e65, 0xa69b5e4d, 0xa690536f, 0xa6976a72,
        )
        assertEquals(references.keys.toList(), Core.BLEND_MODES.take(references.size))
        val lower = intArrayOf(0xff4078b8.toInt(), 0x604078b8, 0x00ffffff, blue)
        val upper = intArrayOf(0xffcf5315.toInt(), 0x8fcf5315.toInt(), red, 0x00ffffff)
        assertTrue(Core.newDocument(4, 1))
        assertTrue(Core.replaceDocument(4, 1, Core.info().layers, arrayOf(lower, upper), 1))
        for ((name, expected) in references) {
            assertTrue(Core.setLayerBlendMode(1, name))
            assertTrue(Core.setLayerOpacity(1, 255))
            assertEquals(expected.first.toInt(), Core.pick(0, 0), name)
            assertEquals(red, Core.pick(2, 0), name)
            assertEquals(blue, Core.pick(3, 0), name)
            assertTrue(Core.setLayerOpacity(1, 201))
            val alpha = if (Core.hasKritaBrushes()) kritaAlpha[Core.BLEND_MODES.indexOf(name)]
                else expected.second
            assertEquals(alpha.toInt(), Core.pick(1, 0), name)
        }
        assertContentEquals(lower, layer(0))
        assertContentEquals(upper, layer(1))
    }

    @Test
    fun blendAndAlphaLockSurviveImportUndoAndDuplication() {
        val layer = LayerInfo(10, "Test", visible = true, opacity = 203, blendMode = "multiply", alphaLocked = true)
        assertTrue(Core.replaceDocument(1, 1, listOf(layer), arrayOf(intArrayOf(red)), 0))
        val restored = Core.info()
        assertEquals(layer, restored.layers[0].copy(id = 10))
        assertFalse(Core.setLayerBlendMode(0, "unsupported"))
        val unsupported = listOf(layer.copy(blendMode = "unsupported"))
        assertFalse(Core.replaceDocument(1, 1, unsupported, arrayOf(intArrayOf(0)), 0))
        assertEquals(restored, Core.info())
        assertTrue(Core.setLayerBlendMode(0, "difference"))
        assertEquals("diff", Core.info().layers[0].blendMode)
        assertTrue(Core.undo())
        assertEquals(restored.revision, Core.info().revision)
        assertTrue(Core.duplicateLayer(0, "Second"))
        assertEquals(layer.copy(name = "Second"), Core.info().layers[1].copy(id = 10))
        assertFalse(Core.mergeDown(1))
        assertTrue(Core.setLayerAlphaLocked(0, false))
        assertTrue(Core.setLayerAlphaLocked(1, false))
        assertFalse(Core.mergeDown(1))
        assertTrue(Core.undo())
        assertTrue(Core.info().layers[1].alphaLocked)
    }

    @Test
    fun alphaLockProtectsEmptyPixelsAndPreservesPartialAlphaOnEveryEdit() {
        val data = intArrayOf(0x00123456, 0x40ff0000, red)
        val layer = LayerInfo(1, "Pixels", visible = true, opacity = 255, alphaLocked = true)
        assertTrue(Core.replaceDocument(3, 1, listOf(layer), arrayOf(data), 0))
        assertFalse(Core.clearLayer())
        assertFalse(Core.flipLayer(horizontal = true))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertFalse(Core.moveSelection(1, 0))
        assertTrue(Core.deselect())
        assertFalse(Core.beginStroke(1.5f, .5f, 1f, -1, 10f, Core.ERASER))
        val before = Core.info().revision
        assertTrue(Core.fill(0, 0, blue))
        assertEquals(before, Core.info().revision)
        assertTrue(Core.fill(1, 0, blue))
        assertContentEquals(intArrayOf(data[0], 0x400000ff, red), layer(0))
        assertTrue(Core.undo())
        assertTrue(Core.beginStroke(1.5f, .5f, 1f, 0x800000ff.toInt(), 10f, Core.ROUND))
        assertFalse(Core.setLayerAlphaLocked(0, false))
        val preview = pixels()
        assertTrue(Core.endStroke())
        assertContentEquals(intArrayOf(data[0], 0x407f0080, 0xff7f0080.toInt()), layer(0))
        assertContentEquals(preview, pixels())
        assertTrue(Core.pasteSelection(0, 0, 3, 1, IntArray(3) { blue }))
        assertContentEquals(intArrayOf(data[0], 0x400000ff, blue), layer(0))
        assertTrue(Core.filterLayer(Core.BLUR))
        assertContentEquals(intArrayOf(data[0], 0x400000ff, blue), layer(0))
        assertTrue(Core.beginStroke(1.5f, .5f, 1f, red, 10f, Core.PIGMENT))
        assertTrue(Core.endStroke())
        assertContentEquals(data.map { it ushr 24 }, layer(0).map { it ushr 24 })
    }

    @Test
    fun layerThumbnailUsesAssociatedColorsWithCenteredPadding() {
        val data = intArrayOf(red, 0x000000ff, 0x800000ff.toInt(), 0x800000ff.toInt())
        val layer = LayerInfo(1, "Layer", visible = false, opacity = 0, blendMode = "darken")
        assertTrue(Core.replaceDocument(4, 1, listOf(layer), arrayOf(data), 0))
        val thumb = ByteArray(2 * 3 * 4) { -1 }
        assertFalse(Core.renderLayerThumbnail(0, thumb, 0, 1))
        assertFalse(Core.renderLayerThumbnail(0, thumb, 2, Int.MAX_VALUE))
        assertFalse(Core.renderLayerThumbnail(0, thumb, 3, 3))
        assertFalse(Core.renderLayerThumbnail(1, thumb, 2, 3))
        assertTrue(Core.renderLayerThumbnail(0, thumb, 2, 3))
        val expected = ByteArray(8) + byteArrayOf(0, 0, -128, -128, -128, 0, 0, -128) + ByteArray(8)
        assertContentEquals(expected, thumb)
        assertTrue(Core.rotateCanvas(clockwise = true))
        assertTrue(Core.renderLayerThumbnail(0, thumb, 3, 2))
        assertContentEquals(ByteArray(4) + expected.copyOfRange(8, 12) + ByteArray(8) +
            expected.copyOfRange(12, 16) + ByteArray(4), thumb)
    }

    @Test
    fun thumbnailIncludesEachPartialTileAndExcludesUncommittedStrokes() {
        val edge = 129
        val raw = IntArray(edge * edge) { red }
        raw[raw.lastIndex] = blue
        val layer = LayerInfo(1, "Layer", visible = true, opacity = 255)
        assertTrue(Core.replaceDocument(edge, edge, listOf(layer), arrayOf(raw), 0))
        assertTrue(Core.beginStroke(128.5f, 128.5f, 1f, -1, 3f, Core.ROUND))
        val thumb = ByteArray(edge * edge * 4)
        assertTrue(Core.renderLayerThumbnail(0, thumb, edge, edge))
        assertContentEquals(byteArrayOf(0, 0, -1, -1, -1, 0, 0, -1), thumb.copyOfRange(thumb.size - 8, thumb.size))
        assertTrue(Core.endStroke())
        assertTrue(Core.renderLayerThumbnail(0, thumb, edge, edge))
        assertContentEquals(ByteArray(4) { -1 }, thumb.copyOfRange(thumb.size - 4, thumb.size))
    }

    @Test
    fun linearGradientUsesTheFinalPointAndCommitsAsOneEdit() {
        assertTrue(Core.newDocument(7, 3, 0))
        val initial = Core.info().revision
        assertTrue(Core.beginStroke(1.5f, 1.5f, 1f, red, 1f, Core.LINEAR_GRADIENT, endColor = blue))
        assertTrue(pixels().all { it == 0 })
        assertTrue(Core.moveStroke(floatArrayOf(2.5f, .5f, .1f, 5.5f, 1.5f, 0f), 2))
        val row = intArrayOf(red, red, 0xffbf0040.toInt(), 0xff800080.toInt(), 0xff4000bf.toInt(), blue, blue)
        val preview = pixels()
        assertContentEquals(row + row + row, preview)
        assertEquals(initial, Core.info().revision)
        assertTrue(Core.endStroke())
        assertContentEquals(preview, layer(0))
        assertTrue(Core.undo())
        assertEquals(initial, Core.info().revision)
        assertFalse(Core.undo())
        assertTrue(Core.redo())
        assertContentEquals(preview, pixels())
    }

    @Test
    fun transparentGradientEndpointsHaveNoHiddenColorFringe() {
        assertTrue(Core.newDocument(3, 1, 0))
        val drag = floatArrayOf(2.5f, .5f, 1f)
        assertTrue(Core.beginStroke(.5f, .5f, 1f, red, 16f, Core.LINEAR_GRADIENT, 0x000000ff))
        assertTrue(Core.moveStroke(drag, 1))
        assertTrue(Core.endStroke())
        val expected = intArrayOf(red, 0x80ff0000.toInt(), 0)
        assertContentEquals(expected, layer(0))
        assertTrue(Core.undo())
        assertTrue(Core.beginStroke(.5f, .5f, 1f, red, 16f, Core.LINEAR_GRADIENT))
        assertTrue(Core.moveStroke(drag, 1))
        assertContentEquals(expected, pixels())
        Core.cancelStroke()
        assertTrue(Core.fill(0, 0, blue))
        assertTrue(Core.beginStroke(.5f, .5f, 1f, red, 16f, Core.LINEAR_GRADIENT, 0x000000ff))
        assertTrue(Core.moveStroke(drag, 1))
        assertTrue(Core.endStroke())
        assertContentEquals(intArrayOf(red, 0xff80007f.toInt(), blue), pixels())
    }

    @Test
    fun radialGradientLimitsDamageAndCancelDiscardsThePreview() {
        assertTrue(Core.newDocument(130, 128, 0))
        val damage = IntArray(32)
        assertEquals(1, Core.beginRenderTiles(damage))
        assertTrue(Core.beginStroke(64.5f, 64.5f, 1f, red, 1f, Core.RADIAL_GRADIENT, blue))
        assertTrue(Core.moveStroke(floatArrayOf(72.5f, 64.5f, 1f), 1))
        assertEquals(1, Core.beginRenderTiles(damage))
        assertEquals(red, Core.pick(64, 64))
        assertEquals(0xff800080.toInt(), Core.pick(64, 60))
        assertEquals(blue, Core.pick(129, 0))
        assertTrue(Core.moveStroke(floatArrayOf(64.5f, 56.5f, 1f), 1))
        assertEquals(0, Core.beginRenderTiles(damage))
        assertTrue(Core.moveStroke(floatArrayOf(76.5f, 64.5f, 1f), 1))
        assertEquals(1, Core.beginRenderTiles(damage))
        assertTrue(damage[2] in 24..26 && damage[3] in 24..26)
        assertEquals(0xff800080.toInt(), Core.pick(70, 64))
        Core.cancelStroke()
        assertTrue(pixels().all { it == 0 })
        assertFalse(Core.undo())
    }

    @Test
    fun gradientHonorsAlphaLockAndSelectionEvenDuringFullRefresh() {
        val data = IntArray(15) { 0x40010203 }
        data[7] = 0x001a2b3c
        val info = LayerInfo(10, "A", true, 255, alphaLocked = true)
        assertTrue(Core.replaceDocument(5, 3, listOf(info), arrayOf(data), 0))
        assertTrue(Core.setSelection(1, 1, 3, 1))
        assertTrue(Core.beginStroke(.5f, 1.5f, 1f, red, 1f, Core.LINEAR_GRADIENT, blue))
        assertTrue(Core.moveStroke(floatArrayOf(4.5f, 1.5f, 1f), 1))
        val preview = pixels()
        assertEquals(0, preview[7])
        assertEquals(data[5], preview[5])
        assertTrue(Core.endStroke())
        assertContentEquals(data.copyOf().apply {
            this[6] = 0x40bf0040
            this[8] = 0x404000bf
        }, layer(0))
        assertContentEquals(preview, pixels())
        assertTrue(Core.undo())
        assertContentEquals(data, layer(0))
    }

    @Test
    fun changingALinearRampSkipsClampedRegionsAndRejectsInvalidBatches() {
        assertTrue(Core.newDocument(192, 32, 0))
        val damage = IntArray(32)
        assertTrue(Core.beginStroke(48.5f, .5f, 1f, red, 1f, Core.LINEAR_GRADIENT, blue))
        assertTrue(Core.moveStroke(floatArrayOf(96.5f, .5f, 1f), 1))
        assertEquals(1, Core.beginRenderTiles(damage))
        assertTrue(Core.moveStroke(floatArrayOf(108.5f, .5f, 1f), 1))
        val count = Core.beginRenderTiles(damage)
        assertTrue(count in 1..8)
        repeat(count) {
            val x = damage[it * 4]
            val width = damage[it * 4 + 2]
            assertTrue(x >= 36 && x + width <= 132)
        }
        val before = pixels()
        assertFalse(Core.moveStroke(floatArrayOf(1f, 3f, .5f, Float.NaN, .5f, 1f), 2))
        assertContentEquals(before, pixels())
        assertTrue(Core.moveStroke(floatArrayOf(-80f, .5f, .1f), 1))
        val after = pixels()
        assertEquals(red, Core.pick(190, 10))
        assertTrue(Core.endStroke())
        assertTrue(Core.undo())
        assertTrue(Core.redo())
        assertContentEquals(after, pixels())
    }

    @Test
    fun zeroLengthGradientsAndInvisibleRampsLeaveTheRevisionAlone() {
        assertTrue(Core.newDocument(12, 12, 0))
        val initial = Core.info()
        for (brush in listOf(Core.LINEAR_GRADIENT, Core.RADIAL_GRADIENT)) {
            assertTrue(Core.beginStroke(1f, 1f, 1f, red, 1f, brush, blue))
            assertTrue(Core.endStroke())
            assertEquals(initial, Core.info())
            assertTrue(Core.beginStroke(1f, 1f, 1f, red, 1f, brush, blue))
            assertTrue(Core.moveStroke(floatArrayOf(2f, 5f, 1f), 1))
            assertTrue(pixels().any { it != 0 })
            assertTrue(Core.moveStroke(floatArrayOf(1f, 1f, 1f), 1))
            assertTrue(Core.endStroke())
            assertTrue(pixels().all { it == 0 })
            assertEquals(initial, Core.info())
            assertTrue(Core.beginStroke(1f, 1f, 1f, 0, 1f, brush, 0x0000ffff))
            assertTrue(Core.moveStroke(floatArrayOf(10f, 8f, 1f), 1))
            assertTrue(Core.endStroke())
            assertEquals(initial, Core.info())
        }
    }

    private fun coordinateLayer(): IntArray {
        val source = IntArray(143 * 137) { i -> 0xff000000.toInt() or ((i % 143) shl 16) or ((i / 143) shl 8) }
        val layers = listOf(LayerInfo(0, "Coordinates", true, 255))
        assertTrue(Core.replaceDocument(143, 137, layers, arrayOf(source), 0))
        return source
    }

    @Test
    fun allSevenLiquifyModesUseAndroidDirectionsAndCommitThePreview() {
        val original = coordinateLayer()
        val revision = Core.info().revision
        for (mode in 0..6) {
            assertTrue(Core.beginLiquify(64.5f, 64.5f, 1f, 64f, mode))
            if (mode !in 1..4) assertTrue(Core.moveStroke(floatArrayOf(76.5f, 64.5f, 1f), 1))
            val preview = pixels()
            val sample = preview[64 * 143 + 72]
            val x = (sample ushr 16) and 255
            val y = (sample ushr 8) and 255
            when (mode) {
                0, 1 -> assertTrue(x < 72)
                2 -> assertTrue(x > 72)
                3, 6 -> assertTrue(y < 64)
                4, 5 -> assertTrue(y > 64)
            }
            assertFalse(Core.readLayer(0, IntArray(original.size)))
            assertFalse(Core.undo())
            assertTrue(Core.endStroke())
            assertContentEquals(preview, layer(0))
            assertTrue(Core.undo())
            assertEquals(revision, Core.info().revision)
            assertContentEquals(original, pixels())
            assertTrue(Core.redo())
            assertContentEquals(preview, pixels())
            assertTrue(Core.undo())
        }
    }

    @Test
    fun liquifyNeverResamplesThePreviewAndCancellationRestoresTheOriginal() {
        val original = coordinateLayer()
        val before = Core.info()
        val points = floatArrayOf(54f, 39f, .6f, 75f, 73f, .7f, 136f, 133f, 1f)
        assertTrue(Core.beginLiquify(24f, 28f, 1f, 33f))
        for (i in points.indices step 3) {
            assertTrue(Core.moveStroke(points.copyOfRange(i, i + 3), 1))
            assertFalse(original.contentEquals(pixels()))
        }
        val incremental = pixels()
        Core.cancelStroke()
        assertContentEquals(original, pixels())
        assertEquals(before, Core.info())
        assertTrue(Core.beginLiquify(24f, 28f, 1f, 33f))
        assertTrue(Core.moveStroke(points, 3))
        assertTrue(Core.endStroke())
        assertContentEquals(incremental, layer(0))
        assertContentEquals(incremental, pixels())
    }

    @Test
    fun liquifyClipsSourceAndDestinationAtTheSelectionAndPreservesAlphaLock() {
        val source = IntArray(130 * 80) { i ->
            val x = i % 130
            if (x !in 45..81 || i / 130 !in 34..68) red else (if (x == 64) 0 else 128 + x) shl 24 or x
        }
        val layers = listOf(LayerInfo(0, "Alpha", true, 255, alphaLocked = true))
        assertTrue(Core.replaceDocument(130, 80, layers, arrayOf(source), 0))
        assertTrue(Core.setSelection(45, 34, 37, 35))
        assertTrue(Core.beginLiquify(40f, 48f, 1f, 96f))
        assertFalse(Core.deselect())
        assertTrue(Core.moveStroke(floatArrayOf(70f, 48f, 1f), 1))
        assertTrue(Core.endStroke())
        val moved = layer(0)
        assertFalse(source.contentEquals(moved))
        source.indices.forEach { i ->
            assertEquals(source[i] ushr 24, moved[i] ushr 24)
            if (source[i] == red || source[i] ushr 24 == 0) assertEquals(source[i], moved[i])
            else assertEquals(0, moved[i] and 0xff0000)
        }
        assertTrue(Core.undo())
        assertEquals(SelectionRect(45, 34, 37, 35), Core.info().selection)
        assertContentEquals(source, layer(0))
    }

    @Test
    fun invalidAndOversizedLiquifyBatchesAreAtomicAndLocksAreRespected() {
        val source = coordinateLayer()
        val before = Core.info()
        assertFalse(Core.beginLiquify(Float.NaN, 2f, 1f, 8f))
        assertFalse(Core.beginLiquify(2f, 2f, 1f, 7f))
        assertFalse(Core.beginLiquify(2f, 2f, 1f, 1025f))
        assertFalse(Core.beginLiquify(2f, 2f, 1f, 16f, mode = 7))
        assertFalse(Core.beginLiquify(2f, 2f, 1f, 16f, hardness = Float.NaN))
        assertFalse(Core.beginLiquify(2f, 2f, 1f, 16f, strength = -1f))
        assertTrue(Core.beginLiquify(2f, 2f, 1f, 8f))
        assertFalse(Core.moveStroke(floatArrayOf(12f, 12f, 1f, Float.NaN, 0f, 1f), 2))
        val excessive = FloatArray(Core.MAX_BATCH * 3) { i ->
            when (i % 3) {
                0 -> if (i % 6 == 0) 142f else 0f
                1 -> 2f
                else -> 1f
            }
        }
        assertFalse(Core.moveStroke(excessive, Core.MAX_BATCH))
        assertTrue(Core.endStroke())
        assertContentEquals(source, pixels())
        assertEquals(before, Core.info())
        assertTrue(Core.beginLiquify(2f, 2f, 1f, 16f))
        assertTrue(Core.moveStroke(floatArrayOf(1048576f, -1048576f, 1f), 1))
        Core.cancelStroke()
        assertTrue(Core.setLayerLocked(0, true))
        assertFalse(Core.beginLiquify(2f, 2f, 1f, 16f))
        assertTrue(Core.setLayerLocked(0, false))
        assertTrue(Core.setLayerVisible(0, false))
        assertFalse(Core.beginLiquify(2f, 2f, 1f, 16f))
    }

    @Test
    fun liquifyOnOneRowAvoidsHiddenRgbAndLeavesZeroPressureStrokesClean() {
        val transparentBlue = blue and 0xffffff
        val source = IntArray(129) { if (it < 64) red else transparentBlue }
        val layers = listOf(LayerInfo(0, "One row", true, 255))
        assertTrue(Core.replaceDocument(129, 1, layers, arrayOf(source), 0))
        val before = Core.info()
        val damage = IntArray(32)
        assertEquals(1, Core.beginRenderTiles(damage))
        assertTrue(Core.beginLiquify(63f, 0f, 0f, 20f, mode = 1))
        assertTrue(Core.moveStroke(floatArrayOf(69f, 0f, 0f), 1))
        assertTrue(Core.endStroke())
        assertEquals(before, Core.info())
        assertEquals(0, Core.beginRenderTiles(damage))
        assertTrue(Core.beginLiquify(63.5f, .5f, 1f, 20f))
        assertTrue(Core.moveStroke(floatArrayOf(66.5f, .5f, 1f), 1))
        assertEquals(1, Core.beginRenderTiles(damage))
        assertTrue(damage[0] > 0 && damage[2] < 40)
        assertTrue(Core.endStroke())
        val warped = layer(0)
        assertTrue(warped[64] ushr 24 > 0)
        assertTrue(warped.any { it ushr 24 in 1..254 })
        assertTrue(warped.all { it ushr 24 == 0 || it and 0xffffff == 0xff0000 })
        assertEquals(transparentBlue, warped.last())
        assertTrue(Core.undo())
        assertContentEquals(source, layer(0))
    }

    @Test
    fun nearestResizeMapsCentersAndPreservesLayerPropertiesAndHiddenRgb() {
        val layers = listOf(
            LayerInfo(10, "Base", true, 188, blendMode = "multiply"),
            LayerInfo(20, "Hidden", false, 17, locked = true, blendMode = "screen", alphaLocked = true),
        )
        val base = intArrayOf(red, blue, -1, 0x00001234, 0x67003333, 0)
        val hidden = IntArray(6) { it + 1 }
        assertTrue(Core.replaceDocument(3, 2, layers, arrayOf(base, hidden), 1))
        assertTrue(Core.setSelection(1, 0, 1, 1))
        val initial = Core.info()
        assertTrue(Core.resizeImage(5, 3, nearest = true))
        val resized = Core.info()
        assertEquals(initial.layers, resized.layers)
        assertEquals(initial.active, resized.active)
        assertEquals(SelectionRect(1, 0, 3, 2), resized.selection)
        val mapping = intArrayOf(0, 0, 1, 2, 2, 3, 3, 4, 5, 5, 3, 3, 4, 5, 5)
        assertContentEquals(IntArray(mapping.size) { base[mapping[it]] }, layer(0))
        assertContentEquals(IntArray(mapping.size) { hidden[mapping[it]] }, layer(1))
        assertTrue(Core.undo())
        assertEquals(initial.copy(redoCount = 1), Core.info())
        assertContentEquals(base, layer(0))
        assertContentEquals(hidden, layer(1))
        assertTrue(Core.redo())
        assertEquals(resized, Core.info())
        assertTrue(Core.resizeImage(1, 1, nearest = true))
        assertContentEquals(intArrayOf(hidden[4]), layer(1))
        assertEquals(SelectionRect(0, 0, 1, 1), Core.info().selection)
    }

    @Test
    fun smoothResizeUsesAreaForReductionAndInterpolatesAssociatedColorWhenEnlarging() {
        val hiddenBlue = blue and 0xffffff
        val layers = listOf(LayerInfo(1, "Edges", true, 255))
        assertTrue(Core.replaceDocument(3, 1, layers, arrayOf(intArrayOf(red, hiddenBlue, blue)), 0))
        assertTrue(Core.resizeImage(2, 3, nearest = false))
        val twoThirds = intArrayOf(0xaaff0000.toInt(), 0xaa0000ff.toInt())
        assertContentEquals(twoThirds + twoThirds + twoThirds, layer(0))
        assertTrue(Core.undo())
        assertTrue(Core.resizeImage(1, 1, nearest = false))
        assertContentEquals(intArrayOf(0xaa800080.toInt()), layer(0))
        assertTrue(Core.replaceDocument(2, 1, layers, arrayOf(intArrayOf(red, hiddenBlue)), 0))
        assertTrue(Core.resizeImage(3, 3, nearest = false))
        val edge = intArrayOf(red, 0x80ff0000.toInt(), 0)
        assertContentEquals(edge + edge + edge, layer(0))
        assertTrue(Core.replaceDocument(1, 2, layers, arrayOf(intArrayOf(0x80ff0000.toInt(), blue)), 0))
        assertTrue(Core.resizeImage(3, 1, nearest = false))
        assertContentEquals(IntArray(3) { 0xc05500aa.toInt() }, layer(0))
    }

    @Test
    fun resizeCanvasTranslatesAndClipsAllLayersAndTheSelectionWithoutResampling() {
        val layers = listOf(
            LayerInfo(1, "Paint", true, 255),
            LayerInfo(2, "Details", false, 128, locked = true, blendMode = "overlay", alphaLocked = true),
        )
        val base = intArrayOf(1, 2, 3, 4, red, blue, -1, 5, 6)
        val hidden = IntArray(9) { 0x11aabb00 + it }
        assertTrue(Core.replaceDocument(3, 3, layers, arrayOf(base, hidden), 0))
        assertTrue(Core.setSelection(1, 0, 2, 3))
        val initial = Core.info()
        assertTrue(Core.resizeCanvas(4, 3, offsetX = 2, offsetY = -1))
        val resized = Core.info()
        assertEquals(initial.layers, resized.layers)
        assertEquals(SelectionRect(3, 0, 1, 2), resized.selection)
        for ((index, original) in arrayOf(base, hidden).withIndex()) {
            assertContentEquals(
                intArrayOf(0, 0, original[3], original[4], 0, 0, original[6], original[7], 0, 0, 0, 0),
                layer(index),
            )
        }
        assertTrue(Core.resizeCanvas(4, 3, offsetX = 1, offsetY = 0))
        assertNull(Core.info().selection)
        assertEquals(4, layer(0)[3])
        assertTrue(Core.undo())
        assertEquals(resized.copy(redoCount = 1), Core.info())
        assertTrue(Core.undo())
        assertEquals(initial.copy(redoCount = 2), Core.info())
        assertContentEquals(base, layer(0))
        assertContentEquals(hidden, layer(1))
        assertTrue(Core.redo())
        assertTrue(Core.redo())
        assertNull(Core.info().selection)
    }

    @Test
    fun enlargedDisplayAndCoverageBuffersSurviveShrinkUndoRedoAndSubsequentPainting() {
        assertTrue(Core.newDocument(1, 1, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.resizeCanvas(130, 67, offsetX = 129, offsetY = 66))
        val damage = IntArray(32)
        assertEquals(1, Core.beginRenderTiles(damage))
        assertContentEquals(intArrayOf(0, 0, 130, 67), damage.copyOf(4))
        assertEquals(red, Core.pick(129, 66))
        assertTrue(Core.resizeImage(1, 1, nearest = false))
        assertEquals(0, Core.pick(0, 0))
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertContentEquals(intArrayOf(red), pixels())
        assertTrue(Core.redo())
        assertTrue(Core.renderFrame(ByteArray(130 * 67 * 4)))
        assertEquals(red, Core.pick(129, 66))
        assertTrue(Core.beginStroke(129.5f, 66.5f, 1f, blue, 2f, Core.ROUND))
        assertTrue(Core.endStroke())
        assertEquals(blue, Core.pick(129, 66))
        assertFalse(Core.redo())
        assertTrue(Core.undo())
        assertEquals(red, Core.pick(129, 66))
    }

    @Test
    fun resizeRejectsInvalidDimensionsOffsetsAndOpenStrokesWithoutConsumingHistory() {
        assertTrue(Core.newDocument(2, 2, 0))
        repeat(4) { assertTrue(Core.addLayer("Layer $it")) }
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.undo())
        val initial = Core.info()
        assertTrue(Core.resizeCanvas(2, 2, 0, 0))
        assertTrue(Core.resizeImage(2, 2, nearest = false))
        val invalid = Core.MAX_SIDE + 1
        assertFalse(Core.resizeImage(invalid, 4096, nearest = false))
        assertFalse(Core.resizeCanvas(4096, invalid, 0, 0))
        assertFalse(Core.resizeCanvas(0, 1, 0, 0))
        assertFalse(Core.resizeImage(Int.MAX_VALUE, 2, nearest = true))
        assertFalse(Core.resizeImage(1, Core.MAX_SIDE + 1, nearest = true))
        for (offset in listOf(Int.MIN_VALUE, -2, 2, Int.MAX_VALUE)) {
            assertFalse(Core.resizeCanvas(2, 2, offset, 0))
            assertFalse(Core.resizeCanvas(2, 2, 0, offset))
        }
        assertTrue(Core.beginStroke(1f, 1f, 1f, blue, 2f, Core.ROUND))
        assertFalse(Core.resizeCanvas(4, 4, 0, 0))
        assertFalse(Core.resizeImage(4, 4, nearest = true))
        Core.cancelStroke()
        assertEquals(initial, Core.info())
        assertTrue(Core.redo())
        assertTrue(pixels().all { it == red })
    }

    @Test
    fun expansionAndReductionChargeTheLargeDocumentOnceAgainstTheUndoBudget() {
        // The sparse layers are cheap to allocate, yet count as 127 MiB of logical document data.
        val layers = List(127) { LayerInfo(it.toLong(), "Layer $it", true, 255) }
        val source = Array(layers.size) { intArrayOf(0) }
        assertTrue(Core.replaceDocument(1, 1, layers, source, 0))
        val original = Core.info()
        assertTrue(Core.resizeCanvas(512, 512, 0, 0))
        assertTrue(Core.resizeCanvas(1, 1, 0, 0))
        assertTrue(Core.undo())
        assertEquals(512, Core.info().width)
        assertTrue(Core.undo())
        assertEquals(original.copy(redoCount = 2), Core.info())
    }

    @Test
    fun animationFramesMatchAllCanvasBlendModesBeforeAreaReduction() {
        val base = IntArray(131 * 65) { it * 0x1234567 }
        val frame = IntArray(base.size) { if (it % 5 == 0) 0xff00 else it * 0x3456789 }
        for (mode in Core.BLEND_MODES) {
            val layers = listOf(
                LayerInfo(0, "Base", true, 179, blendMode = "screen"),
                LayerInfo(1, "Frame", true, 202, locked = true, blendMode = mode),
            )
            assertTrue(Core.replaceDocument(131, 65, layers, arrayOf(base, frame), 0))
            val expected = pixels()
            val actual = IntArray(expected.size)
            assertTrue(Core.renderAnimationFrame(1, 0, actual, 131, 65))
            assertContentEquals(expected, actual, mode)
            val preview = IntArray(37 * 22)
            assertTrue(Core.renderAnimationFrame(1, 0, preview, 37, 22))
            val flat = listOf(LayerInfo(0, "Flattened", true, 255))
            assertTrue(Core.replaceDocument(131, 65, flat, arrayOf(expected), 0))
            assertTrue(Core.resizeImage(37, 22, nearest = false))
            assertContentEquals(layer(0), preview, mode)
        }
    }

    @Test
    fun animationUsesOnlyRequestedLayersAndLeavesDamageHistoryAndSelectionUntouched() {
        val layers = listOf(
            LayerInfo(1, "Background", true, 128),
            LayerInfo(2, "Unrelated", true, 255),
            LayerInfo(3, "Frame", true, 128),
        )
        val data = arrayOf(intArrayOf(red, 0), intArrayOf(-1, -1), intArrayOf(0x00123456, 0x800000ff.toInt()))
        assertTrue(Core.replaceDocument(2, 1, layers, data, 1))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(Core.renameLayer(0, "Renamed"))
        assertTrue(Core.undo())
        val original = Core.info()
        val damage = IntArray(32)
        val frame = IntArray(2)
        assertTrue(Core.renderAnimationFrame(2, 0, frame, 2, 1))
        assertContentEquals(intArrayOf(0x80ff0000.toInt(), 0x400000ff), frame)
        assertEquals(1, Core.beginRenderTiles(damage))
        assertTrue(Core.renderAnimationFrame(2, -1, frame, 2, 1))
        assertContentEquals(intArrayOf(0, 0x400000ff), frame)
        assertTrue(Core.renderAnimationFrame(2, -1, frame, 1, 1))
        assertEquals(0x200000ff, frame[0])
        assertEquals(0, Core.beginRenderTiles(damage))
        assertEquals(original, Core.info())
        assertEquals(-1, Core.pick(0, 0))
        assertTrue(Core.redo())
        assertEquals("Renamed", Core.info().layers[0].name)
    }

    @Test
    fun animationRejectsHiddenLayersInvalidSizesAndActiveStrokesWithoutWriting() {
        val buffer = IntArray(6) { 99 }
        Core.closeDocument()
        assertFalse(Core.renderAnimationFrame(0, -1, buffer, 1, 1))
        assertTrue(Core.newDocument(2, 2))
        assertFalse(Core.renderAnimationFrame(-1, -1, buffer, 2, 2))
        assertFalse(Core.renderAnimationFrame(0, 1, buffer, 2, 2))
        assertFalse(Core.renderAnimationFrame(1, 1, buffer, 2, 2))
        assertFalse(Core.renderAnimationFrame(1, -2, buffer, 2, 2))
        assertFalse(Core.renderAnimationFrame(1, 0, buffer, 3, 1))
        assertFalse(Core.renderAnimationFrame(1, 0, buffer, 1, 3))
        assertFalse(Core.renderAnimationFrame(1, 0, buffer, Int.MAX_VALUE, 1))
        assertFalse(Core.renderAnimationFrame(1, 0, IntArray(3), 2, 2))
        assertTrue(Core.setLayerVisible(0, false))
        assertFalse(Core.renderAnimationFrame(1, 0, buffer, 2, 2))
        assertFalse(Core.renderAnimationFrame(0, -1, buffer, 2, 2))
        assertTrue(Core.beginStroke(1f, 1f, 1f, red, 3f, Core.ROUND))
        assertFalse(Core.renderAnimationFrame(1, -1, buffer, 2, 2))
        Core.cancelStroke()
        assertTrue(buffer.all { it == 99 })
    }

    @Test
    fun importedLayerClipsPixelsAndRestoresTheOriginalSelectionOnUndo() {
        val layers = listOf(
            LayerInfo(1, "Locked", false, 128, locked = true, blendMode = "multiply", alphaLocked = true),
            LayerInfo(2, "Top", true, 255),
        )
        val original = IntArray(12) { it + 10 }
        assertTrue(Core.replaceDocument(4, 3, layers, arrayOf(original, IntArray(12)), 0))
        assertTrue(Core.setSelection(3, 2, 1, 1))
        val before = Core.info()
        val source = intArrayOf(1, 2, 3, 4, 0x00123456, 0x80ff0000.toInt(), 5, red, blue)
        val name = "导入 🎨"
        assertTrue(Core.importLayer(name, source, 3, 3, -1, -1))
        source.fill(0)
        val after = Core.info()
        assertNull(after.selection)
        assertEquals(1, after.active)
        val imported = after.layers[1]
        assertEquals(LayerInfo(imported.id, name, true, 255), imported)
        assertTrue(before.layers.none { it.id == imported.id })
        assertEquals(listOf(before.layers[0], imported, before.layers[1]), after.layers)
        val clipped = intArrayOf(0x00123456, 0x80ff0000.toInt(), 0, 0, red, blue, 0, 0, 0, 0, 0, 0)
        assertContentEquals(clipped, layer(1))
        assertContentEquals(original, layer(0))
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertTrue(Core.redo())
        assertEquals(after, Core.info())
        assertContentEquals(clipped, layer(1))
        assertTrue(Core.importLayer("Corner", intArrayOf(blue, red, -1, 1), 2, 2, 3, 2))
        assertContentEquals(IntArray(12) { if (it == 11) blue else 0 }, layer(2))
        assertEquals(blue, Core.pick(3, 2))
    }

    @Test
    fun importRejectsNonoverlapMalformedInputAndExcessLayersAtomically() {
        val data = intArrayOf(blue)
        Core.closeDocument()
        assertFalse(Core.importLayer("Closed", data, 1, 1, 0, 0))
        assertTrue(Core.newDocument(2, 2, 0))
        assertTrue(Core.setSelection(0, 1, 1, 1))
        val original = Core.info()
        for (offset in listOf(Int.MIN_VALUE, -1, 2, Int.MAX_VALUE)) {
            assertFalse(Core.importLayer("Outside", data, 1, 1, offset, 0))
            assertFalse(Core.importLayer("Outside", data, 1, 1, 0, offset))
        }
        assertFalse(Core.importLayer("Short", data, 1, 2, 0, 0))
        assertFalse(Core.importLayer("Oversize", data, Int.MAX_VALUE, 2, 0, 0))
        assertFalse(Core.importLayer("x".repeat(Core.MAX_NAME_LENGTH + 1), data, 1, 1, 0, 0))
        assertTrue(Core.beginStroke(1f, 1f, 1f, red, 2f, Core.ROUND))
        assertFalse(Core.importLayer("Busy", data, 1, 1, 0, 0))
        Core.cancelStroke()
        assertEquals(original, Core.info())
        val layers = List(Core.MAX_LAYERS) { LayerInfo(it.toLong(), "Layer $it", true, 255) }
        assertTrue(Core.replaceDocument(1, 1, layers, Array(layers.size) { data }, 0))
        val full = Core.info()
        assertFalse(Core.importLayer("Overflow", data, 1, 1, 0, 0))
        assertEquals(full, Core.info())
    }

    @Test
    fun reflectedBrushesSharePressureTextureNibOrientationAndOneHistoryStep() {
        val brushes = listOf(
            Core.ROUND, Core.SOFT, Core.PENCIL, Core.ERASER, Core.CALLIGRAPHY, Core.SPRAY, Core.PIGMENT,
        )
        val mirror = floatArrayOf(-1f, 0f, 128f, 0f, 1f, 0f)
        for (brush in brushes) {
            assertTrue(Core.newDocument(128, 64, 0))
            assertTrue(Core.fill(0, 0, blue))
            val original = Core.info().revision
            val copies = mirror.copyOf()
            assertTrue(Core.beginSymmetricStroke(17.5f, 12.5f, .35f, red, 11f, brush, copies))
            copies.fill(Float.NaN)
            assertTrue(Core.moveStroke(floatArrayOf(28.5f, 23.5f, .6f, 39.5f, 38.5f, 1f), 2))
            val preview = pixels()
            assertTrue(preview.any { it != blue }, "No preview for brush $brush")
            for (y in 0 until 64) for (x in 0 until 64) {
                assertEquals(preview[y * 128 + x], preview[y * 128 + 127 - x], "brush $brush at $x, $y")
            }
            assertTrue(Core.endStroke())
            assertContentEquals(preview, layer(0))
            assertTrue(Core.undo())
            assertEquals(original, Core.info().revision)
            assertTrue(pixels().all { it == blue })
            assertTrue(Core.redo())
            assertContentEquals(preview, pixels())
        }
    }

    @Test
    fun symmetricShapeCopiesTransformCornersAndEllipseAxesAndReplaceTheOldPreview() {
        // Rotate a 20 x 10 shape centered at (20.5, 20.5) to (80.5, 40.5).
        val rotated = floatArrayOf(.6f, -.8f, 84.6f, .8f, .6f, 11.8f)
        for (brush in listOf(Core.LINE, Core.RECT, Core.ELLIPSE)) {
            assertTrue(Core.newDocument(112, 80, 0))
            assertTrue(Core.beginSymmetricStroke(10.5f, 15.5f, 1f, red, 2f, brush, rotated))
            assertTrue(Core.moveStroke(floatArrayOf(45.5f, 15.5f, 1f), 1))
            // A flat drag now creates a two-pixel-high ellipse. Its rightmost point is at y = 16.5.
            val tipY = if (brush == Core.ELLIPSE) 16 else 15
            assertEquals(red, Core.pick(45, tipY))
            if (brush == Core.ELLIPSE) {
                assertEquals(0xe9ff0000.toInt(), Core.pick(45, 15))
                assertEquals(0xe9ff0000.toInt(), Core.pick(45, 17))
            }
            assertTrue(Core.moveStroke(floatArrayOf(30.5f, 25.5f, 1f), 1))
            assertEquals(0, Core.pick(45, tipY))
            assertEquals(0, Core.pick(45, 15))
            assertEquals(if (brush == Core.LINE) red else 0, Core.pick(80, 40))
            if (brush == Core.ELLIPSE) {
                assertEquals(red, Core.pick(86, 48))
                assertEquals(red, Core.pick(74, 32))
                assertEquals(red, Core.pick(76, 43))
                assertEquals(red, Core.pick(84, 37))
            } else {
                assertEquals(red, Core.pick(78, 29))
                assertEquals(red, Core.pick(82, 51))
                if (brush == Core.RECT) {
                    assertEquals(red, Core.pick(90, 45))
                    assertEquals(red, Core.pick(70, 35))
                }
            }
            val preview = pixels()
            assertTrue(Core.endStroke())
            assertContentEquals(preview, layer(0))
            assertTrue(Core.undo())
            assertTrue(pixels().all { it == 0 })
        }
    }

    @Test
    fun symmetryClipsEachBranchAndNeverDoubleCoatsOverlapsOrLeaksIntoTheNextStroke() {
        val mirror = floatArrayOf(-1f, 0f, 65f, 0f, 1f, 0f)
        val ink = 0x80ff0000.toInt()
        assertTrue(Core.newDocument(65, 32, 0))
        assertTrue(Core.beginSymmetricStroke(32.5f, 4.5f, 1f, ink, 3f, Core.ROUND, mirror + mirror))
        assertTrue(Core.moveStroke(floatArrayOf(32.5f, 14.5f, 1f), 1))
        assertEquals(ink, Core.pick(32, 10))
        assertTrue(Core.endStroke())
        assertTrue(Core.setSelection(57, 0, 8, 32))
        val before = Core.info()
        val original = pixels()
        assertTrue(Core.beginSymmetricStroke(4.5f, 4.5f, 1f, blue, 3f, Core.ROUND, mirror))
        assertTrue(Core.moveStroke(floatArrayOf(15.5f, 4.5f, 1f), 1))
        assertEquals(blue, Core.pick(60, 4))
        assertEquals(0, Core.pick(4, 4))
        assertEquals(0, Core.pick(56, 4))
        assertFalse(Core.beginSymmetricStroke(1f, 1f, 1f, red, 3f, Core.ROUND, mirror))
        Core.cancelStroke()
        assertEquals(before, Core.info())
        assertContentEquals(original, pixels())
        assertTrue(Core.deselect())
        line(Core.ROUND, 4.5f, 4.5f, 4.5f, 8.5f)
        assertEquals(0, Core.pick(60, 4))
    }

    @Test
    fun symmetryValidatesAllTransformsBeforeDrawingAndSupportsSeventyOneCopies() {
        assertTrue(Core.newDocument(72, 1, 0))
        val original = Core.info()
        fun shift(x: Float) = floatArrayOf(1f, 0f, x, 0f, 1f, 0f)
        fun begin(copies: FloatArray, brush: Int = Core.ROUND) =
            Core.beginSymmetricStroke(.5f, .5f, 1f, red, 1f, brush, copies)
        val copies = FloatArray(71 * 6)
        repeat(71) { shift(it + 1f).copyInto(copies, it * 6) }
        for (bad in listOf(
            FloatArray(0), FloatArray(5), FloatArray(7), copies + shift(1f), shift(Float.NaN),
            shift(32769f), shift(-32769f), floatArrayOf(2f, 0f, 1f, 0f, 1f, 0f),
            floatArrayOf(1f, 1f, 1f, 0f, 0f, 0f), shift(2f) + FloatArray(6),
            floatArrayOf(1f, 0f, 2f, 0f, Float.POSITIVE_INFINITY, 0f),
        )) assertFalse(begin(bad))
        for (brush in listOf(-1, Core.LINEAR_GRADIENT, Core.RADIAL_GRADIENT, 12, Int.MAX_VALUE)) {
            assertFalse(begin(shift(1f), brush))
        }
        assertFalse(Core.beginSymmetricStroke(0f, 0f, Float.NaN, red, 2f, Core.ROUND, copies))
        assertEquals(original, Core.info())
        assertTrue(pixels().all { it == 0 })
        assertTrue(begin(shift(-32768f) + shift(32768f)))
        Core.cancelStroke()
        assertTrue(begin(copies))
        assertTrue(Core.endStroke())
        assertTrue(pixels().all { it == red })
        assertTrue(Core.undo())
        assertTrue(pixels().all { it == 0 })
        assertTrue(Core.setLayerAlphaLocked(0, true))
        assertFalse(begin(shift(1f), Core.ERASER))
        assertTrue(Core.setLayerLocked(0, true))
        assertFalse(begin(shift(1f)))
    }
}
