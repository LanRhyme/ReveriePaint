// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAdjustment.*
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.NodeAction.*
import kotlin.test.*

class DesktopSpatialFiltersTest {
    @AfterTest
    fun close() = Core.closeDocument()

    private fun frame(w: Int, h: Int) = ByteArray(w * h * 4).also { assertTrue(Core.renderFrame(it)) }

    @Test
    fun previewMatchesFinalPixelsAndOpeningAnotherDocumentDoesNotKeepThePreviousEffect() {
        val width = 59
        val height = 41
        val source = IntArray(width * height) { i ->
            if (i % 11 == 0) 0 else ((i * 1103515245) or 0x80000000.toInt())
        }
        val portable = setOf(Gaussian, Defocus, Sharpen, Mosaic, Edges, Emboss)
        val spatial = LayerAdjustment.entries.filter { it.requiresQt || it in portable }
        for (filter in spatial) {
            assertTrue(Core.newDocument(width, height, 0))
            assertTrue(Core.importLayer("Pixels", source, width, height, 0, 0))
            val original = frame(width, height)
            val info = Core.info()
            val code = filter.encode()
            val preview = Core.renderAdjustmentPreview(width, height, 1, AddAdjustment.code, code, false)
            assertEquals(info, Core.info())
            if (filter.requiresQt && !Core.hasKritaBrushes()) {
                assertNull(preview)
                assertFalse(Core.editNode(1, AddAdjustment, code))
                assertEquals(info, Core.info())
                continue
            }
            assertNotNull(preview, filter.name)
            assertFalse(original.contentEquals(preview), filter.name)
            assertTrue(Core.editNode(1, AddAdjustment, code, filter.name))
            assertContentEquals(preview, frame(width, height), filter.name)
            assertContentEquals(source, IntArray(source.size).also { assertTrue(Core.readLayer(1, it)) })
            assertTrue(Core.undo())
            assertContentEquals(original, frame(width, height))
            assertTrue(Core.redo())
            assertContentEquals(preview, frame(width, height))
            for (bounds in listOf(filter.ranges.map { it.first }, filter.ranges.map { it.last })) {
                val next = filter.encode(bounds)
                assertNotNull(Core.renderAdjustmentPreview(13, 7, 2, SetAdjustment.code, next, false), filter.name)
                assertTrue(Core.editNode(2, SetAdjustment, next), filter.name)
            }
        }
    }

    @Test
    fun portableBlursUseTheAndroidAlphaWeightsEdgeReplicationAndPerPassTruncation() {
        // Five straight-ARGB samples, including two transparent pixels with unrelated hidden color.
        val source = intArrayOf(0xfff04020.toInt(), 0x0000ffff, 0x403060cc, 0x0000ff00, 0x80ffffff.toInt())
        val expected = listOf(
            Gaussian.encode(listOf(3)) to
                intArrayOf(0x83e1412c.toInt(), 0x67d54c41, 0x48c8777f, 0x41d0c1d3, 0x46e3e9f7),
            Defocus.encode(listOf(2)) to
                intArrayOf(0x94e64128.toInt(), 0x63d44438, 0x3fb3758a, 0x38cbd7f2, 0x4eecf0fa),
            Gaussian.encode(listOf(100)) to IntArray(5) { 0xb6f47e6a.toInt() },
        )
        for ((w, h) in listOf(5 to 1, 1 to 5)) {
            val layer = LayerInfo(0, "Ink", true, 255)
            for ((code, pixels) in expected) {
                assertTrue(Core.replaceDocument(w, h, listOf(layer), arrayOf(source), 0))
                val preview = assertNotNull(Core.renderAdjustmentPreview(w, h, 0, AddAdjustment.code, code, false))
                assertTrue(Core.editNode(0, AddAdjustment, code))
                assertContentEquals(pixels, IntArray(5) { Core.pick(it % w, it / w) })
                assertContentEquals(preview, frame(w, h))
                assertTrue(Core.undo())
                assertTrue(Core.applyPixelFilter(0, code))
                assertContentEquals(pixels, IntArray(5).also { assertTrue(Core.readLayer(0, it)) })
            }
        }
    }

    @Test
    fun scaledPreviewUsesSampledRadiusAndMalformedBlurSettingsPreserveTheCurrentProjection() {
        val source = IntArray(66) { if (it in 30..35) -1 else 0 }
        val layer = LayerInfo(0, "Line", true, 255)
        assertTrue(Core.replaceDocument(66, 1, listOf(layer), arrayOf(source), 0))
        val original = Core.info()
        val reduced = Gaussian.encode(listOf(8))
        val preview = Core.renderAdjustmentPreview(33, 1, 0, AddAdjustment.code, reduced, false)
        assertContentEquals(assertNotNull(preview), Core.renderPixelFilterPreview(33, 1, 0, reduced))
        for (invalid in listOf(0x02000000, 0x02650000, 0x02040001, 0x1a000000, 0x1a1f0000)) {
            assertFalse(Core.applyPixelFilter(0, invalid))
            assertFalse(Core.editNode(0, AddAdjustment, invalid))
            assertNull(Core.renderAdjustmentPreview(33, 1, 0, AddAdjustment.code, invalid, false))
        }
        assertEquals(original, Core.info())
        assertTrue(Core.replaceDocument(33, 1, listOf(layer), arrayOf(IntArray(33) { source[it * 2 + 1] }), 0))
        assertTrue(Core.editNode(0, AddAdjustment, Gaussian.encode(listOf(4))))
        assertContentEquals(preview, frame(33, 1))
    }

    @Test
    fun detailEffectsMatchAndroidForTranslucentColorsAndPartialMosaicBlocks() {
        fun argb(vararg values: Long) = IntArray(values.size) { values[it].toInt() }
        val input = argb(0xff101040, 0x40831f30, 0, 0x80402510, 0xffffe070, 0x30063010)
        // Reference output of the RGB8 kernels in ReverieCoreFilterKernels.cpp on a 3 by 2 image.
        val cases = listOf(
            Sharpen.encode() to argb(0xff000034, 0x0a0a060a, 0, 0x4f240d00, 0xffffff8a, 0x0b000b03),
            Mosaic.encode(listOf(2)) to
                argb(0xaf744d3c, 0xaf744d3c, 0x18031808, 0xaf744d3c, 0xaf744d3c, 0x18031808),
            Edges.encode(listOf(20, 0)) to
                argb(0xff747474, 0xff000000, 0xff505050, 0xffacacac, 0xff262626, 0xff545454),
            Edges.encode(listOf(20, 1)) to
                argb(0xff544717, 0xff655d46, 0xff5f5534, 0xff63590f, 0xff675c2e, 0xff7a693b),
            Edges.encode(listOf(20, 2)) to
                argb(0x8b000000, 0xff000000, 0xaf000000, 0x53000000, 0xd9000000, 0xab000000),
            Emboss.encode(listOf(20, 45, 0)) to
                argb(0xff323232, 0x40555555, 0, 0x80383838, 0xff525252, 0x309f9f9f),
            Emboss.encode(listOf(20, 45, 1)) to
                argb(0xff07071e, 0x404e121c, 0, 0x801f1207, 0xff968442, 0x3005290d),
        )
        for ((code, expected) in cases) {
            assertTrue(Core.replaceDocument(3, 2, listOf(LayerInfo(0, "Ink", true, 255)), arrayOf(input), 0))
            assertTrue(Core.editNode(0, AddAdjustment, code))
            assertContentEquals(expected, IntArray(6) { Core.pick(it % 3, it / 3) })
            assertTrue(Core.undo())
            assertTrue(Core.applyPixelFilter(0, code))
            assertContentEquals(expected, IntArray(6).also { assertTrue(Core.readLayer(0, it)) })
        }
    }

    @Test
    fun localStrokesMatchFullRedrawAcrossTilesAndKeepMosaicAnchoredAtTheCanvasOrigin() {
        val w = 193
        val h = 67
        for (filter in listOf(Sharpen, Mosaic, Edges, Emboss)) {
            assertTrue(Core.newDocument(w, h, 0))
            assertTrue(Core.editNode(0, AddAdjustment, filter.encode()))
            assertTrue(Core.selectLayer(0))
            val original = frame(w, h)
            assertTrue(Core.beginStroke(127.5f, 31.5f, 1f, 0xff297bd5.toInt(), 19f, Core.ROUND))
            val live = frame(w, h)
            assertFalse(live.contentEquals(original))
            assertTrue(Core.endStroke())
            assertContentEquals(live, frame(w, h))
            assertTrue(Core.setLayerVisible(1, false))
            frame(w, h)
            assertTrue(Core.setLayerVisible(1, true))
            assertContentEquals(live, frame(w, h))
        }
    }

    @Test
    fun stackedBlurExpandsLiveDamageAcrossTileEdgesAndPreservesPreviewAndGroupSemantics() {
        val w = 241
        val h = 133
        assertTrue(Core.newDocument(w, h, 0))
        assertTrue(Core.editNode(0, Group, name = "Blurred"))
        assertTrue(Core.editNode(1, AddAdjustment, Gaussian.encode(listOf(6)), "Halo"))
        val second = if (Core.hasKritaBrushes()) DropShadow.encode(listOf(4, 7, 320, 100)) else Defocus.encode()
        assertTrue(Core.editNode(2, AddAdjustment, second, "Second"))
        assertTrue(Core.selectLayer(0))
        assertTrue(frame(w, h).all { it == 0.toByte() })
        assertTrue(Core.beginStroke(127.5f, 65.5f, 1f, -1, 10f, Core.ROUND))
        val live = frame(w, h)
        assertTrue((Core.pick(133, 65) ushr 24) in 1..254)
        assertTrue(Core.endStroke())
        assertContentEquals(live, frame(w, h))
        assertContentEquals(live, Core.renderTransformPreview(w, h, 0f, 0f, 1f, 1f, 0f, true))
        val identity = IntArray(256) { 0xff000000.toInt() or (it * 0x010101) }
        assertContentEquals(live, Core.renderTonePreview(w, h, identity, false, 255))
        assertTrue(Core.setLayerVisible(1, false))
        frame(w, h)
        assertTrue(Core.setLayerVisible(1, true))
        assertContentEquals(live, frame(w, h))
        assertTrue(Core.editNode(3, FlattenGroup))
        assertContentEquals(live, frame(w, h))
        assertTrue(Core.undo())
        assertContentEquals(live, frame(w, h))
    }

    @Test
    fun clippedEffectCannotSpillIntoOtherGroupsOrRevealTransparentPixels() {
        assertTrue(Core.newDocument(47, 1, 0))
        assertTrue(Core.fill(0, 0, 0xff0000ff.toInt()))
        assertTrue(Core.importLayer("Dot", intArrayOf(-1), 1, 1, 23, 0))
        assertTrue(Core.editNode(1, Group, name = "Isolated"))
        assertTrue(Core.editNode(2, AddAdjustment, Gaussian.encode(), "Blur"))
        assertNotEquals(0xff0000ff.toInt(), Core.pick(22, 0))
        assertTrue(Core.editNode(2, SetAlpha, LayerAlpha.Clip.code))
        assertEquals(0xff0000ff.toInt(), Core.pick(22, 0))
        assertEquals(-1, Core.pick(23, 0))
        assertTrue(Core.undo())
        assertNotEquals(0xff0000ff.toInt(), Core.pick(22, 0))
    }
}
