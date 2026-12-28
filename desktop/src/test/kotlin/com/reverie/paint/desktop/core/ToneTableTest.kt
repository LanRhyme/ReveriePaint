// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class ToneTableTest {
    private val identity = IntArray(256) { it * 0x010101 }
    private val invert = IntArray(256) { (255 - it) * 0x010101 }
    private val constant = IntArray(256) { 0x80ff8008.toInt() }
    private val sample = intArrayOf(
        0x804080cc.toInt(), 0x01112233, 0xfe334455.toInt(), 0xff0000ff.toInt(), 0x09112233, 0x00abcdef,
    )

    @AfterTest
    fun close() = Core.closeDocument()

    private fun open(source: IntArray, alphaLocked: Boolean = false) {
        val layer = LayerInfo(1, "Ink", true, 255, alphaLocked = alphaLocked)
        assertTrue(Core.replaceDocument(source.size, 1, listOf(layer), arrayOf(source), 0))
    }

    private fun pixels(index: Int = 0): IntArray {
        val info = Core.info()
        return IntArray(info.width * info.height).also { assertTrue(Core.readLayer(index, it)) }
    }

    private fun frame(): ByteArray {
        val info = Core.info()
        return ByteArray(info.width * info.height * 4).also { assertTrue(Core.renderFrame(it)) }
    }

    @Test
    fun curvesIndexEachChannelIndependentlyAndIgnoreTableAlpha() {
        open(intArrayOf(0x80123456.toInt(), 0xff0000ff.toInt(), 0x00abcdef))
        val curves = IntArray(256) { ((255 - it) shl 16) or (it shl 8) or (it / 2) }
        assertTrue(Core.applyTone(curves, false, 255))
        val expected = intArrayOf(0x80ed342b.toInt(), 0xffff007f.toInt(), 0x00abcdef)
        assertContentEquals(expected, pixels())
        assertTrue(Core.undo())
        for (i in curves.indices) curves[i] = curves[i] or (i shl 24)
        assertTrue(Core.applyTone(curves, false, 255))
        assertContentEquals(expected, pixels())
    }

    @Test
    fun gradientMapTruncatesLuminanceAndMultipliesAlphaBeforeMixing() {
        open(intArrayOf(0xffff0000.toInt(), 0xff00ff00.toInt(), 0xff0000ff.toInt(), -1, 0x01112233, 0x00abcdef))
        val gradient = IntArray(256) { 0x80aabb00.toInt() or it }
        assertTrue(Core.applyTone(gradient, true, 255))
        assertContentEquals(
            intArrayOf(
                0x80aabb4c.toInt(), 0x80aabb95.toInt(), 0x80aabb1d.toInt(), 0x80aabbff.toInt(),
                0x00aabb1e, 0x00abcdef,
            ),
            pixels(),
        )
    }

    @Test
    fun partialOpacityMatchesAndroidAssociatedChannelAndAlphaRounding() {
        open(sample)
        assertTrue(Core.applyTone(constant, true, 128))
        assertContentEquals(
            intArrayOf(0x6080808a, 0, 0xbe78583b.toInt(), 0xbf562bac.toInt(), 0x06624429, 0x00abcdef),
            pixels(),
        )
        assertTrue(Core.undo())
        assertTrue(Core.applyTone(IntArray(256) { 0x00112233 }, false, 128))
        assertContentEquals(
            intArrayOf(0x8028517f.toInt(), 0x01112233, 0xfe223344.toInt(), 0xff091199.toInt(), 0x09112233, 0x00abcdef),
            pixels(),
        )
    }

    @Test
    fun alphaLockPreservesCoverageAndHiddenRgbForThePreviewAndTheEdit() {
        open(sample, alphaLocked = true)
        assertTrue(Core.setSelection(1, 0, 5, 1))
        val before = Core.info()
        val preview = assertNotNull(Core.renderTonePreview(6, 1, constant, true, 128))
        assertTrue(Core.applyTone(constant, true, 128))
        assertContentEquals(
            intArrayOf(sample[0], sample[1], 0xfe78583b.toInt(), 0xff562bac.toInt(), 0x09624429, 0x00abcdef),
            pixels(),
        )
        assertContentEquals(preview, frame())
        assertEquals(before.layers, Core.info().layers)
        assertEquals(before.selection, Core.info().selection)
        assertTrue(Core.undo())
        assertContentEquals(sample, pixels())
        assertEquals(before.revision, Core.info().revision)
    }

    @Test
    fun previewCompositesEveryVisibleLayerAndOnlyEditsSelectedPixelsOnTheActiveLayer() {
        val w = 131
        val h = 65
        val source = Array(4) { n ->
            IntArray(w * h) { if (it % 11 == 0) 0 else (it + n * 2431) * 0x34179521 }
        }
        val rects = IntArray(32)
        val map = IntArray(256) { it * 0x01010101 }
        for ((index, mode) in Core.BLEND_MODES.withIndex()) {
            val layers = listOf(
                LayerInfo(1, "Backdrop", true, 177),
                LayerInfo(2, "Paint", true, 213, blendMode = mode),
                LayerInfo(3, "Hidden", false, 255),
                LayerInfo(4, "Highlight", true, 138, blendMode = "screen"),
            )
            assertTrue(Core.replaceDocument(w, h, layers, source, 1))
            assertTrue(Core.setSelection(63, 5, 67, 54))
            val before = Core.info()
            val luminance = index % 2 == 0
            val table = if (luminance) map else invert
            val expected = assertNotNull(Core.renderTonePreview(w, h, table, luminance, 153))
            assertEquals(1, Core.beginRenderTiles(rects))
            val small = assertNotNull(Core.renderTonePreview(17, 21, table, luminance, 153))
            assertEquals(0, Core.beginRenderTiles(rects))
            assertEquals(before, Core.info())
            assertContentEquals(source[1], pixels(1))
            assertTrue(Core.applyTone(table, luminance, 153))
            val after = Core.info()
            assertNotEquals(before.revision, after.revision)
            assertContentEquals(expected, frame(), mode)
            val reduced = ByteArray(small.size) { byte ->
                val x = (2 * (byte / 4 % 17) + 1) * w / 34
                val y = (2 * (byte / 4 / 17) + 1) * h / 42
                expected[(y * w + x) * 4 + byte % 4]
            }
            assertContentEquals(reduced, small)
            for (i in listOf(0, 2, 3)) assertContentEquals(source[i], pixels(i))
            val changed = pixels(1)
            assertTrue(changed.indices.all { i ->
                (i % w in 63..129 && i / w in 5..58) || source[1][i] == changed[i]
            })
            assertTrue(Core.undo())
            assertEquals(before.copy(redoCount = 1), Core.info())
            assertContentEquals(source[1], pixels(1))
            assertTrue(Core.redo())
            assertEquals(after, Core.info())
            assertContentEquals(changed, pixels(1))
        }
    }

    @Test
    fun tinyImagesCanBeEnlargedAndReturnPremultipliedBgra() {
        open(intArrayOf(0x80ff4000.toInt(), 0x00556677))
        val preview = assertNotNull(Core.renderTonePreview(512, 512, identity, false, 255))
        assertEquals(512 * 512 * 4, preview.size)
        assertContentEquals(byteArrayOf(0, 32, -128, -128), preview.copyOfRange(0, 4))
        assertContentEquals(byteArrayOf(0, 32, -128, -128), preview.copyOfRange(255 * 4, 256 * 4))
        assertTrue(preview.copyOfRange(256 * 4, 512 * 4).all { it == 0.toByte() })
        assertContentEquals(ByteArray(4), Core.renderTonePreview(1, 1, invert, false, 255))
        assertFalse(Core.info().canUndo)
    }

    @Test
    fun noOpAndUnchangedSelectionsKeepUndoRedoRevisionAndDamage() {
        open(sample)
        assertTrue(Core.applyTone(invert, false, 255))
        assertTrue(Core.undo())
        val before = Core.info()
        val rects = IntArray(32)
        assertEquals(1, Core.beginRenderTiles(rects))
        assertTrue(Core.applyTone(identity, false, 128))
        assertTrue(Core.applyTone(constant, true, 0))
        val unused = identity.copyOf().also { it[19] = -1 }
        assertTrue(Core.applyTone(unused, false, 255))
        assertEquals(before, Core.info())
        assertEquals(0, Core.beginRenderTiles(rects))
        assertTrue(Core.redo())
        assertTrue(Core.undo())
        assertTrue(Core.setSelection(5, 0, 1, 1))
        assertTrue(Core.renameLayer(0, "Future"))
        assertTrue(Core.undo())
        val selected = Core.info()
        assertEquals(1, selected.redoCount)
        assertEquals(1, Core.beginRenderTiles(rects))
        assertTrue(Core.applyTone(constant, true, 160))
        assertEquals(0, Core.beginRenderTiles(rects))
        assertEquals(selected, Core.info())
        assertEquals(before.revision, Core.info().revision)
        assertContentEquals(sample, pixels())
        assertTrue(Core.redo())
    }

    @Test
    fun emptyTilesOutsideAnIsolatedPixelRemainTransparent() {
        assertTrue(Core.newDocument(193, 130, 0))
        assertTrue(Core.pasteSelection(65, 63, 1, 1, intArrayOf(-1)))
        assertTrue(Core.deselect())
        val preview = assertNotNull(Core.renderTonePreview(193, 130, invert, false, 255))
        assertTrue(Core.applyTone(invert, false, 255))
        assertContentEquals(preview, frame())
        val data = pixels()
        assertEquals(0xff000000.toInt(), data[63 * 193 + 65])
        assertEquals(1, data.count { it != 0 })
    }

    @Test
    fun rejectsInvalidRequestsAndLeavesTheCurrentStrokeIntact() {
        fun reject(table: IntArray = constant, opacity: Int = 255) {
            assertNull(Core.renderTonePreview(3, 2, table, true, opacity))
            assertFalse(Core.applyTone(table, false, opacity))
        }
        Core.closeDocument()
        reject()
        assertTrue(Core.newDocument(3, 2, 0))
        val before = Core.info()
        for (size in listOf(0, 255, 257)) reject(IntArray(size))
        for (value in listOf(Int.MIN_VALUE, -1, 256, Int.MAX_VALUE)) reject(opacity = value)
        for (side in listOf(Int.MIN_VALUE, 0, 513, Int.MAX_VALUE)) {
            assertNull(Core.renderTonePreview(side, 1, identity, true, 255))
            assertNull(Core.renderTonePreview(1, side, identity, false, 255))
        }
        assertEquals(before, Core.info())
        assertTrue(Core.beginStroke(1.5f, .5f, 1f, -1, 2f, Core.ROUND))
        val preview = frame()
        reject()
        assertContentEquals(preview, frame())
        assertTrue(Core.endStroke())
        assertTrue(Core.setLayerLocked(0, true))
        reject()
        assertTrue(Core.setLayerLocked(0, false))
        assertTrue(Core.setLayerVisible(0, false))
        reject()
    }
}
