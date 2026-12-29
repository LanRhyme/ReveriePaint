// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment.*
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerNode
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
        val spatial = listOf(
            Gaussian, MotionBlur, Sharpen, Mosaic, Edges, Emboss, Glitch, Bloom, DropShadow, OilPaint,
            RadialBlur, Halftone, EdgeGlow, Defocus, ColorToAlpha, Ripple, Twirl, SurfaceBlur,
        )
        for (filter in spatial) {
            assertTrue(Core.newDocument(width, height, 0))
            assertTrue(Core.importLayer("Pixels", source, width, height, 0, 0))
            val original = frame(width, height)
            val info = Core.info()
            val code = filter.encode()
            val preview = Core.renderAdjustmentPreview(width, height, 1, AddAdjustment.code, code, false)
            assertEquals(info, Core.info())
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
            Glitch.encode(listOf(1)) to
                argb(0xff831040, 0x40001f40, 0, 0x80ff2510, 0xff06e010, 0x30063070),
            Bloom.encode(listOf(15, 1, 40)) to
                argb(0xff36314d, 0x40973e3e, 0x33292311, 0x80614622, 0xffffe57b, 0x37315022),
            EdgeGlow.encode(listOf(25, 1, 0)) to
                argb(0xffae86ae, 0xffc7a9a9, 0xff6cbb97, 0xffc79b8d, 0xfffff5bd, 0xff74d093),
            EdgeGlow.encode(listOf(25, 1, 1)) to
                argb(0xff10f6ff, 0xff83f7ff, 0xff00f5ff, 0xff40f7ff, 0xfffffeff, 0xff06f7ff),
            EdgeGlow.encode(listOf(25, 1, 2)) to
                argb(0xffff23af, 0xffff31a8, 0xffff1493, 0xffff379a, 0xffffe3c3, 0xffff419a),
            EdgeGlow.encode(listOf(25, 1, 3)) to
                argb(0xffffda40, 0xffffdc30, 0xffffd700, 0xffffdd10, 0xfffffb70, 0xffffdf10),
            ColorToAlpha.encode(listOf(20, 50, 0)) to
                argb(0xed000033, 0x37720013, 0, 0x77331600, 0x83ffc800, 0x2f002b0a),
            ColorToAlpha.encode(listOf(20, 50, 1)) to
                argb(0x2b4040ff, 0x1dff3c5d, 0, 0x15ff9340, 0xffffe070, 0x0520ff55),
            ColorToAlpha.encode(listOf(20, 50, 2)) to
                argb(0xed110044, 0x37950037, 0, 0x6b4b0013, 0xffffe070, 0x26070014),
            ColorToAlpha.encode(listOf(20, 50, 3)) to
                argb(0xb8151500, 0x33a12600, 0, 0x77442700, 0xffffe070, 0x2d063300),
            DropShadow.encode(listOf(1, 1, 0, 70)) to
                argb(0xff101040, 0x7b441018, 0x67000000, 0x9b341e0d, 0xffffe070, 0x87021105),
            MotionBlur.encode(listOf(0, 1)) to
                argb(0xbf1c113e, 0x6a27133c, 0x15831f30, 0xaa9f823f, 0x8faa9448, 0x75baaf55),
            MotionBlur.encode(listOf(45, 1)) to
                argb(0xff5f5550, 0x7a221636, 0x254d2622, 0xd4796749, 0xba7c7151, 0x3538291c),
            MotionBlur.encode(listOf(90, 1)) to
                argb(0xd4191436, 0x7fd59f5a, 0x10063010, 0xaa281a27, 0xbff1ca68, 0x20063010),
            OilPaint.encode(listOf(1)) to
                argb(0xff101040, 0x40491738, 0, 0x80402510, 0xff744d3c, 0x30063010),
            RadialBlur.encode(listOf(50)) to
                argb(0xc31b113e, 0x40831f30, 0, 0xa79a7d3d, 0xffffe070, 0x30063010),
            Halftone.encode(listOf(4)) to
                argb(0xffffffff, 0x40ffffff, 0, 0x80ffffff, 0xffffffff, 0x30000000),
            Ripple.encode(listOf(1, 1)) to
                argb(0x80402510, 0x40831f30, 0, 0xffffe070, 0, 0x30063010),
            Twirl.encode(listOf(-90, 20)) to
                argb(0x80402510, 0x80402510, 0x40831f30, 0xffffe070, 0xffffe070, 0x30063010),
            SurfaceBlur.encode(listOf(1, 80)) to
                argb(0xff1d1435, 0x406e1f2a, 0, 0x803c201c, 0xffffe070, 0x30062f10),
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
        val w = 293
        val h = 177
        val source = IntArray(w * h) { i -> if (i % 11 == 0) 0 else (i * 1103515245) or 0x80000000.toInt() }
        val filters = listOf(
            MotionBlur, Sharpen, Mosaic, Edges, Emboss, Glitch, Bloom, DropShadow, OilPaint, RadialBlur,
            Halftone, EdgeGlow, ColorToAlpha, Ripple, Twirl, SurfaceBlur,
        )
        for (filter in filters) {
            assertTrue(Core.replaceDocument(w, h, listOf(LayerInfo(0, "Ink", true, 255)), arrayOf(source), 0))
            assertTrue(Core.editNode(0, AddAdjustment, filter.encode()))
            if (filter == EdgeGlow) assertTrue(Core.editNode(0, AddAdjustment, Mosaic.encode(listOf(11))))
            assertTrue(Core.selectLayer(0))
            val original = frame(w, h)
            val damage = IntArray(32)
            Core.beginRenderTiles(damage)
            assertTrue(Core.beginStroke(127.5f, 63.5f, 1f, 0xff297bd5.toInt(), 19f, Core.ROUND))
            assertTrue(Core.beginRenderTiles(damage) > 0)
            if (!Core.hasKritaBrushes()) assertTrue(damage[2] < w && damage[3] < h, filter.name)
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
    fun obliqueMotionMatchesLocalRedrawAtAnOddSizedRowBoundary() {
        // A full pass can split the input across workers, while the local redraw uses one small rectangle.
        val w = 513
        val h = 515
        assertTrue(Core.newDocument(w, h, 0))
        assertTrue(Core.editNode(0, AddAdjustment, MotionBlur.encode(listOf(30, 12))))
        assertTrue(Core.selectLayer(0))
        frame(w, h)
        assertTrue(Core.beginStroke(255.5f, 257.5f, 1f, -1, 11f, Core.ROUND))
        val live = frame(w, h)
        assertTrue(Core.endStroke())
        assertTrue(Core.setLayerVisible(1, false))
        frame(w, h)
        assertTrue(Core.setLayerVisible(1, true))
        assertContentEquals(live, frame(w, h))
    }

    @Test
    fun stackedBlurExpandsLiveDamageAcrossTileEdgesAndPreservesPreviewAndGroupSemantics() {
        val w = 241
        val h = 133
        assertTrue(Core.newDocument(w, h, 0))
        assertTrue(Core.editNode(0, Group, name = "Blurred"))
        assertTrue(Core.editNode(1, AddAdjustment, Gaussian.encode(listOf(6)), "Halo"))
        val second = DropShadow.encode(listOf(4, 7, 320, 100))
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
    fun clippedBlurReplacesTheMaskedBaseAlphaButInheritKeepsIt() {
        val layer = LayerInfo(0, "Dot", true, 255, node = LayerNode(maskEnabled = true))
        val mask = IntArray(5) { if (it == 2) -1 else 0xff000000.toInt() }
        val red = IntArray(5) { 0xffff0000.toInt() }
        assertTrue(Core.replaceDocument(5, 1, listOf(layer), arrayOf(red), 0, masks = arrayOf(mask)))
        val code = Gaussian.encode(listOf(3))
        assertTrue(Core.editNode(0, AddAdjustment, code))
        assertTrue(Core.editNode(1, SetAlpha, LayerAlpha.Clip.code))
        fun alpha() = IntArray(5) { Core.pick(it, 0) ushr 24 }
        // Android's three radius-one box passes truncate at each pass and repeat the edge samples.
        val blurred = intArrayOf(37, 56, 65, 56, 37)
        assertContentEquals(blurred, alpha())
        assertEquals(0x38ff0000, Core.pick(1, 0))
        assertTrue(Core.setLayerOpacity(1, 128))
        assertContentEquals(intArrayOf(19, 28, 160, 28, 19), alpha())
        assertContentEquals(frame(5, 1), Core.renderAdjustmentPreview(5, 1, 1, SetAdjustment.code, code, false))
        assertTrue(Core.undo())
        assertContentEquals(blurred, alpha())
        assertTrue(Core.editNode(1, SetAlpha, LayerAlpha.Inherit.code))
        assertContentEquals(intArrayOf(0, 0, 255, 0, 0), alpha())
        assertTrue(Core.undo())
        assertContentEquals(blurred, alpha())
        assertContentEquals(mask, IntArray(5).also { assertTrue(Core.readLayer(0, it, true)) })
        assertContentEquals(red, IntArray(5).also { assertTrue(Core.readLayer(0, it)) })
    }

    @Test
    fun clippedBlurSamplesOnlyTheChainAndPassesItsHaloToTheNextClippedFilter() {
        val width = 257
        val blue = 0xff0000ff.toInt()
        assertTrue(Core.newDocument(width, 1, 0))
        assertTrue(Core.fill(0, 0, blue))
        assertTrue(Core.importLayer("Dot", intArrayOf(-1), 1, 1, 127, 0))
        assertTrue(Core.editNode(1, Group, name = "Isolated"))
        assertTrue(Core.editNode(2, AddAdjustment, Gaussian.encode(listOf(3)), "Blur"))
        val isolated = frame(width, 1)
        assertTrue(Core.editNode(2, SetAlpha, LayerAlpha.Clip.code))
        assertContentEquals(isolated, frame(width, 1))
        assertTrue(Core.editNode(2, AddAdjustment, Invert.encode()))
        assertTrue(Core.editNode(3, SetAlpha, LayerAlpha.Clip.code))
        // Inversion turns the white halo black. The blue sibling below the group stays blue.
        assertEquals(blue, Core.pick(131, 0))
        val halo = Core.pick(128, 0)
        assertEquals(0xff000000.toInt(), halo and 0xffffff00.toInt())
        assertTrue((halo and 255) in 1..254)
        val shown = frame(width, 1)
        assertTrue(Core.setLayerVisible(1, false))
        assertEquals(blue, Core.pick(128, 0))
        assertTrue(Core.undo())
        assertContentEquals(shown, frame(width, 1))
        assertTrue(Core.editNode(4, FlattenGroup))
        assertContentEquals(shown, frame(width, 1))
    }
}
