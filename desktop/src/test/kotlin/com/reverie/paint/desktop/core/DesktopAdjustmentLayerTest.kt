// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment.*
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction.*
import kotlin.test.*

class DesktopAdjustmentLayerTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val cyan = 0xff00ffff.toInt()

    @AfterTest
    fun close() = Core.closeDocument()

    @Test
    fun previewAndUndoDoNotChangeSourcePixelsOrConsumeHistory() {
        assertTrue(Core.newDocument(1, 1, 0))
        assertTrue(Core.fill(0, 0, red))
        val original = Core.info()
        fun preview(from: Int, compare: Boolean) = Core.renderAdjustmentPreview(
            1, 1, 0, AddAdjustment.code, from, compare,
        )
        assertContentEquals(byteArrayOf(-1, -1, 0, -1), preview(Invert.encode(), false))
        assertContentEquals(byteArrayOf(0, 0, -1, -1), preview(Invert.encode(), true))
        assertEquals(original, Core.info())
        assertTrue(Core.editNode(0, AddAdjustment, Invert.encode(), "Invert"))
        assertEquals(cyan, Core.pick(0, 0))
        assertFalse(Core.fill(0, 0, blue))
        assertFalse(Core.mergeDown(1))
        assertTrue(Core.editNode(1, SetAdjustment, Desaturate.encode()))
        assertEquals(0xff4c4c4c.toInt(), Core.pick(0, 0))
        assertTrue(Core.undo())
        assertEquals(cyan, Core.pick(0, 0))
        val before = Core.info()
        val adjusted = Core.renderAdjustmentPreview(1, 1, 1, SetAdjustment.code, Threshold.encode(), false)
        assertContentEquals(byteArrayOf(0, 0, 0, -1), adjusted)
        val comparison = Core.renderAdjustmentPreview(1, 1, 1, SetAdjustment.code, Threshold.encode(), true)
        assertContentEquals(byteArrayOf(0, 0, -1, -1), comparison)
        assertEquals(cyan, Core.pick(0, 0))
        assertEquals(before, Core.info())
        assertTrue(Core.redo())
        assertTrue(Core.removeLayer(1))
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.undo())
        assertEquals(0xff4c4c4c.toInt(), Core.pick(0, 0))
        assertTrue(Core.editNode(1, Rasterize))
        assertEquals(1, Core.info().layers.size)
        assertEquals(0xff4c4c4c.toInt(), Core.pick(0, 0))
        assertTrue(Core.undo())
        assertEquals(Desaturate.encode(), Core.info().layers.last().node.argument)
        assertContentEquals(intArrayOf(red), IntArray(1).also { assertTrue(Core.readLayer(0, it)) })
    }

    @Test
    fun allModesPreserveAlphaAndKeepUpWithUnderlyingEditsAcrossTiles() {
        val width = 129
        val source = IntArray(width) { if (it == 64) 0 else 0x80804020.toInt() }
        assertTrue(Core.newDocument(width, 1, 0))
        assertTrue(Core.importLayer("Shape", source, width, 1, 0, 0))
        assertTrue(Core.editNode(1, AddAdjustment, Invert.encode(), "Filter"))
        val cases = mapOf(
            Invert.encode() to 0x807fbfdf.toInt(),
            Balance.encode(listOf(100, -100, 0)) to 0x80ff0020.toInt(),
            Temperature.encode(listOf(20, -10)) to 0x808f4a07.toInt(),
            Threshold.encode(listOf(1)) to 0x80ffffff.toInt(),
            Posterize.encode(listOf(2)) to 0x80ff0000.toInt(),
            Desaturate.encode() to 0x804f4f4f.toInt(),
            Levels.encode(listOf(32, 160, 20_000)) to 0x80dc7f00.toInt(),
            Exposure.encode(listOf(10, 10_000)) to 0x80ff8040.toInt(),
            Shadows.encode() to 0x80904824.toInt(),
            Vibrance.encode() to 0x80843e1b.toInt(),
            Scanlines.encode() to 0x80613018.toInt(),
        )
        for ((code, expected) in cases) {
            assertTrue(Core.editNode(2, SetAdjustment, code))
            assertEquals(expected, Core.pick(0, 0), "filter $code")
            assertEquals(0, Core.pick(64, 0))
            assertEquals(expected, Core.pick(width - 1, 0))
        }
        assertContentEquals(source, IntArray(width).also { assertTrue(Core.readLayer(1, it)) })
        assertTrue(Core.editNode(2, SetAdjustment, Invert.encode()))
        assertTrue(Core.selectLayer(1))
        assertTrue(Core.beginStroke(.5f, .5f, 1f, red, 8f, Core.ROUND))
        assertEquals(cyan, Core.pick(0, 0))
        assertTrue(Core.endStroke())
        assertEquals(cyan, Core.pick(0, 0))
        assertTrue(Core.setLayerVisible(2, false))
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.setLayerVisible(2, true))
        assertTrue(Core.setLayerOpacity(2, 128))
        assertEquals(0xff7f8080.toInt(), Core.pick(0, 0))
    }

    @Test
    fun editingAnEffectByIndexPreservesTheSelectedMaskOnAnotherLayer() {
        assertTrue(Core.newDocument(1, 1, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.editNode(0, AddAdjustment, Invert.encode(), "Invert"))
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.editNode(0, AddMask))
        val before = Core.info()
        assertTrue(before.layers[0].node.maskSelected)
        val value = Desaturate.encode()
        val preview = Core.renderAdjustmentPreview(1, 1, 1, SetAdjustment.code, value, false)
        assertContentEquals(byteArrayOf(76, 76, 76, -1), preview)
        assertEquals(before, Core.info())
        assertTrue(Core.editNode(1, SetAdjustment, value))
        fun checkFocus(expected: Int) {
            val current = Core.info()
            assertEquals(0, current.active)
            assertEquals(before.layers[0], current.layers[0])
            assertEquals(expected, current.layers[1].node.argument)
        }
        checkFocus(value)
        assertTrue(Core.undo())
        checkFocus(Invert.encode())
        assertTrue(Core.redo())
        checkFocus(value)
    }

    @Test
    fun adjustmentUsesOnlyItsGroupOrClippingChain() {
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.fill(0, 0, blue))
        assertTrue(Core.importLayer("Shape", intArrayOf(red, 0), 2, 1, 0, 0))
        assertTrue(Core.editNode(1, Group, name = "Stack"))
        assertTrue(Core.editNode(2, AddAdjustment, Invert.encode(), "Inner"))
        assertEquals(cyan, Core.pick(0, 0))
        assertEquals(blue, Core.pick(1, 0))
        assertTrue(Core.editNode(3, AddAdjustmentAbove, Invert.encode(), "Outer"))
        assertEquals(red, Core.pick(0, 0))
        assertEquals(0xffffff00.toInt(), Core.pick(1, 0))
        assertTrue(Core.editNode(4, SetAlpha, LayerAlpha.Clip.code))
        assertEquals(red, Core.pick(0, 0))
        assertEquals(blue, Core.pick(1, 0))
        assertTrue(Core.setLayerLocked(3, true))
        assertFalse(Core.editNode(2, SetAdjustment, Posterize.encode()))
    }

    @Test
    fun filterAsClipBaseStartsOnTransparencyEvenWithHiddenClippedPaint() {
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.editNode(0, AddAdjustment, Invert.encode()))
        assertTrue(Core.importLayer("Clip", intArrayOf(-1, 0), 2, 1, 0, 0))
        fun pixels() = IntArray(2) { Core.pick(it, 0) }
        val separate = intArrayOf(-1, cyan)
        val isolated = intArrayOf(red, red)
        assertContentEquals(separate, pixels())
        assertTrue(Core.editNode(2, SetAlpha, LayerAlpha.Clip.code))
        assertContentEquals(isolated, pixels())
        assertTrue(Core.undo())
        assertContentEquals(separate, pixels())
        assertTrue(Core.redo())
        assertContentEquals(isolated, pixels())
        assertTrue(Core.setLayerVisible(2, false))
        assertContentEquals(isolated, pixels())
        assertTrue(Core.editNode(2, SetAlpha, LayerAlpha.Normal.code))
        assertContentEquals(intArrayOf(cyan, cyan), pixels())
    }

    @Test
    fun edgeFilterCanCreateItsOwnClipBaseWithoutReadingTheBackdrop() {
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.importLayer("Backdrop", intArrayOf(red, 0), 2, 1, 0, 0))
        assertTrue(Core.editNode(1, AddAdjustment, Invert.encode()))
        assertTrue(Core.addLayer("Clip"))
        assertTrue(Core.editNode(3, SetAlpha, LayerAlpha.Clip.code))
        fun pixels() = IntArray(2) { Core.pick(it, 0) }
        fun edges(mode: Int) = Edges.encode(listOf(20, mode))
        val before = Core.info()
        val preview = Core.renderAdjustmentPreview(2, 1, 2, SetAdjustment.code, edges(0), false)
        assertContentEquals(ByteArray(8) { -1 }, preview)
        assertEquals(before, Core.info())
        assertContentEquals(intArrayOf(red, 0), pixels())
        assertTrue(Core.editNode(2, SetAdjustment, edges(0)))
        assertContentEquals(intArrayOf(-1, -1), pixels())
        assertTrue(Core.setLayerBlendMode(2, "multiply"))
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.undo())
        // Android applies the filter at 128, then merges the whole chain at 128.
        assertTrue(Core.setLayerOpacity(2, 128))
        assertEquals(64, Core.pick(1, 0) ushr 24)
        assertTrue(Core.setLayerOpacity(2, 255))
        assertTrue(Core.editNode(2, SetAdjustment, edges(1)))
        assertContentEquals(IntArray(2) { 0xff000000.toInt() }, pixels())
        assertTrue(Core.setLayerVisible(2, false))
        assertContentEquals(intArrayOf(red, 0), pixels())
        assertTrue(Core.setLayerVisible(2, true))
        assertTrue(Core.editNode(2, SetAdjustment, edges(2)))
        assertContentEquals(intArrayOf(red, 0), pixels())
    }

    @Test
    fun insertingAdjustmentInsideClipChainPreservesBaseInPreviewAndHistory() {
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.fill(0, 0, blue))
        assertTrue(Core.importLayer("Shape", intArrayOf(red, 0), 2, 1, 0, 0))
        for (index in 2..3) {
            // This white paint becomes visible if the new filter steals the clipping chain.
            assertTrue(Core.importLayer("Clip $index", intArrayOf(0, -1), 2, 1, 0, 0))
            assertTrue(Core.editNode(index, SetAlpha, LayerAlpha.Clip.code))
        }
        val code = Invert.encode()
        fun preview(index: Int, compare: Boolean) =
            Core.renderAdjustmentPreview(2, 1, index, AddAdjustment.code, code, compare)
        assertTrue(Core.selectLayer(1))
        val before = Core.info()
        // Insert directly over the base, between clipped siblings, or above the whole chain.
        val clipped = byteArrayOf(-1, -1, 0, -1, -1, 0, 0, -1)
        assertContentEquals(clipped, preview(1, false))
        assertContentEquals(clipped, preview(2, false))
        assertContentEquals(byteArrayOf(-1, -1, 0, -1, 0, -1, -1, -1), preview(3, false))
        assertContentEquals(byteArrayOf(0, 0, -1, -1, -1, 0, 0, -1), preview(1, true))
        assertEquals(before, Core.info())
        assertTrue(Core.editNode(1, AddAdjustment, code, "Invert"))
        val after = Core.info()
        assertEquals(before.undoCount + 1, after.undoCount)
        assertEquals(LayerAlpha.Clip, after.layers[2].node.alpha)
        assertEquals(cyan, Core.pick(0, 0))
        assertEquals(blue, Core.pick(1, 0))
        assertTrue(Core.undo())
        assertEquals(before.layers, Core.info().layers)
        assertEquals(red, Core.pick(0, 0))
        assertEquals(blue, Core.pick(1, 0))
        assertTrue(Core.redo())
        assertEquals(after.layers, Core.info().layers)
        assertEquals(cyan, Core.pick(0, 0))
        assertEquals(blue, Core.pick(1, 0))
    }

    @Test
    fun scanlinesUseDocumentRowsWhenPreviewIsDownsampled() {
        assertTrue(Core.newDocument(1, 8, 0))
        assertTrue(Core.fill(0, 0, -1))
        val filter = Scanlines.encode(listOf(3, 100))
        val preview = Core.renderAdjustmentPreview(1, 4, 0, AddAdjustment.code, filter, false)
        // The sampled rows are 1, 3, 5 and 7. Only row 3 is darkened.
        assertContentEquals(
            byteArrayOf(-1, -1, -1, -1, 102, 102, 102, -1, -1, -1, -1, -1, -1, -1, -1, -1),
            preview,
        )
        assertTrue(Core.editNode(0, AddAdjustment, filter))
        for (y in 0..7) assertEquals(if (y % 3 == 0) 0xff666666.toInt() else -1, Core.pick(0, y))
    }

    @Test
    fun gammaTablesStayIndependentThroughPreviewDuplicationAndUndo() {
        assertTrue(Core.newDocument(1, 1, 0))
        assertTrue(Core.fill(0, 0, 0xff402010.toInt()))
        val exposure = Exposure.encode(listOf(10, 10_000))
        assertTrue(Core.editNode(0, AddAdjustment, exposure))
        assertEquals(0xff804020.toInt(), Core.pick(0, 0))
        assertTrue(Core.duplicateLayer(1, "Copy"))
        assertEquals(0xffff8040.toInt(), Core.pick(0, 0))
        val levels = Levels.encode(listOf(32, 160, 20_000))
        val preview = Core.renderAdjustmentPreview(1, 1, 2, SetAdjustment.code, levels, false)
        assertContentEquals(byteArrayOf(0, 127, -36, -1), preview)
        assertEquals(0xffff8040.toInt(), Core.pick(0, 0))
        assertTrue(Core.editNode(2, SetAdjustment, levels))
        assertEquals(0xffdc7f00.toInt(), Core.pick(0, 0))
        assertTrue(Core.undo())
        assertEquals(0xffff8040.toInt(), Core.pick(0, 0))
        assertTrue(Core.redo())
        assertEquals(0xffdc7f00.toInt(), Core.pick(0, 0))
    }

    @Test
    fun exactGammaReplacesTheCachedTableAndSurvivesUndoAndRasterization() {
        assertTrue(Core.newDocument(1, 1, 0))
        assertTrue(Core.fill(0, 0, 0xffe4e4e4.toInt()))
        // At RGB 228 a gamma of 0.12 yields 100, whereas 0.11 yields 92.
        assertTrue(Core.editNode(0, AddAdjustment, 0x0e00ff06))
        assertEquals(0xff646464.toInt(), Core.pick(0, 0))
        val levels = Levels.encode(listOf(0, 255, 1_100))
        val preview = Core.renderAdjustmentPreview(1, 1, 1, SetAdjustment.code, levels, false)
        assertContentEquals(byteArrayOf(92, 92, 92, -1), preview)
        assertEquals(0xff646464.toInt(), Core.pick(0, 0))
        assertTrue(Core.editNode(1, SetAdjustment, levels))
        assertEquals(0xff5c5c5c.toInt(), Core.pick(0, 0))
        val exposure = Exposure.encode(listOf(0, 12_345))
        assertTrue(Core.editNode(1, SetAdjustment, exposure))
        assertEquals(0xffe8e8e8.toInt(), Core.pick(0, 0))
        assertTrue(Core.undo())
        assertEquals(levels, Core.info().layers[1].node.argument)
        assertEquals(0xff5c5c5c.toInt(), Core.pick(0, 0))
        assertTrue(Core.redo())
        assertEquals(exposure, Core.info().layers[1].node.argument)
        assertTrue(Core.editNode(1, Rasterize))
        assertEquals(0xffe8e8e8.toInt(), Core.pick(0, 0))
    }

    @Test
    fun hueModesUseDifferentLightnessMathAndTheSameHueRotation() {
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.importLayer("Colors", intArrayOf(red, 0xff000000.toInt()), 2, 1, 0, 0))
        assertTrue(Core.editNode(1, AddAdjustment, Hsv.encode(listOf(120, 50, 50, 50))))
        assertEquals(0xff00ff00.toInt(), Core.pick(0, 0))
        assertTrue(Core.editNode(2, SetAdjustment, Hsv.encode(listOf(-120, 50, 100, 50))))
        assertEquals(blue, Core.pick(0, 0))
        assertEquals(0xff000000.toInt(), Core.pick(1, 0))
        val hsl = Hsl.encode(listOf(0, 50, 75, 50))
        val preview = Core.renderAdjustmentPreview(2, 1, 2, SetAdjustment.code, hsl, false)
        assertContentEquals(byteArrayOf(-1, -1, -1, -1, -128, -128, -128, -1), preview)
        assertTrue(Core.editNode(2, SetAdjustment, hsl))
        assertEquals(0xff808080.toInt(), Core.pick(1, 0))
        assertTrue(Core.undo())
        assertEquals(blue, Core.pick(0, 0))
    }

    @Test
    fun channelMappingsPreserveTransparencyAndFadeBackToTheOriginal() {
        assertTrue(Core.newDocument(3, 1, 0))
        val src = intArrayOf(-1, 0xff000000.toInt(), 0x80808080.toInt())
        assertTrue(Core.importLayer("Colors", src, 3, 1, 0, 0))
        assertTrue(Core.editNode(1, AddAdjustment, Luminosity.encode()))
        assertEquals(-1, Core.pick(0, 0))
        assertEquals(0, Core.pick(1, 0))
        assertEquals(0x40808080, Core.pick(2, 0))
        assertTrue(Core.editNode(2, SetAdjustment, Luminosity.encode(listOf(1))))
        assertEquals(0, Core.pick(0, 0))
        assertEquals(src[1], Core.pick(1, 0))
        assertTrue(Core.editNode(2, SetAdjustment, Lineart.encode(listOf(255, 1))))
        assertEquals(0, Core.pick(0, 0))
        assertEquals(-1, Core.pick(1, 0))
        assertEquals(0x3fffffff, Core.pick(2, 0))
        assertTrue(Core.setLayerOpacity(2, 128))
        assertEquals(0x7fffffff, Core.pick(0, 0))
        assertEquals(0xff808080.toInt(), Core.pick(1, 0))
        assertTrue(Core.undo())
        assertEquals(0, Core.pick(0, 0))
    }

    @Test
    fun noiseUsesDocumentCoordinatesInBothClippedTilesAndScaledPreviews() {
        assertTrue(Core.newDocument(256, 2, 0))
        assertTrue(Core.fill(0, 0, 0xff808080.toInt()))
        val preview = assertNotNull(Core.renderAdjustmentPreview(2, 1, 0, AddAdjustment.code, Noise.encode(), false))
        assertTrue(Core.editNode(0, AddAdjustment, Noise.encode()))
        val samples = (0..255).map { Core.pick(it, 1) }
        assertTrue(samples.toSet().size > 20)
        assertEquals(samples[64].toByte(), preview[0])
        assertEquals(samples[192].toByte(), preview[4])
        assertTrue(Core.undo())
        assertTrue(Core.redo())
        assertEquals(samples, (0..255).map { Core.pick(it, 1) })
    }

    @Test
    fun invalidCodesAndPlacementAreRejectedAtomically() {
        assertTrue(Core.newDocument(2, 2, 0))
        val original = Core.info()
        for (invalid in listOf(
            -1, 0, 0x0100ffff, 0x06010001, 0x10000000, 0x11210000,
            0x07000200, 0x0a650000, 0x14020000, 0x23000000, 0x5fffffff, 0x7fffffff,
            0x0e101032, 0x18000000, 0x1b64fa00, 0x1cfe0000, 0x22000000,
            0x0e00ff04, 0x181e3201, 0x83e700ff.toInt(), 0x8750ff00.toInt(), 0xf53100ff.toInt(),
            0x844c1010.toInt(), 0xb039ff3d.toInt(), 0xa71000ff.toInt(), 0xa710ff1e.toInt(),
        )) {
            assertFalse(Core.editNode(0, AddAdjustment, invalid))
            assertNull(Core.renderAdjustmentPreview(1, 1, 0, AddAdjustment.code, invalid, false))
            val node = LayerNode(LayerKind.Adjustment, argument = invalid)
            val layer = LayerInfo(0, "X", true, 255, node = node)
            assertFalse(Core.replaceDocument(1, 1, listOf(layer), arrayOf(intArrayOf()), 0))
        }
        assertFalse(Core.editNode(0, SetAdjustment, Invert.encode()))
        assertFalse(Core.editNode(0, AddAdjustmentAbove, Invert.encode()))
        assertEquals(original, Core.info())
    }
}
