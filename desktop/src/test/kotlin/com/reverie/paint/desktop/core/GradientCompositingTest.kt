// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerBlend
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import kotlin.test.*

class GradientCompositingTest {
    private val layer = LayerInfo(1, "Ink", true, 255)
    private val ends = floatArrayOf(0f, 1f)
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()

    @AfterTest fun close() = Core.closeDocument()

    private fun move() = assertTrue(Core.moveStroke(floatArrayOf(2.5f, .5f, 1f), 1))

    private fun gradient(
        first: Int, last: Int = first, mode: LayerBlend = LayerBlend.Normal,
        opacity: Float = 1f, dither: Boolean = false,
    ) {
        val colors = intArrayOf(first, last)
        assertTrue(Core.beginGradientStroke(.5f, .5f, 0, 0, ends, colors, mode.ordinal, opacity, dither))
        move()
    }

    private fun pixels(mask: Boolean = false): IntArray {
        val doc = Core.info()
        return IntArray(doc.width * doc.height).also { assertTrue(Core.readLayer(0, it, mask)) }
    }

    @Test fun eightPainterModesMatchRgb8ForOpaqueAndTranslucentPairsInPreviewAndHistory() {
        // Same RGB8 samples as DesktopLayerBlendTest. The second pair uses 201/255 painter opacity.
        val expected = mapOf(
            LayerBlend.Normal to (0xffcf5315L to 0xa6a15f49L),
            LayerBlend.Multiply to (0xff34270fL to 0xa6795448L),
            LayerBlend.Screen to (0xffdba4beL to 0xa6a47474L),
            LayerBlend.Overlay to (0xff684e7dL to 0xa6875e64L),
            LayerBlend.SoftLight to (0xff68628dL to 0xa686626aL),
            LayerBlend.HardLight to (0xffb74e1eL to 0xa69b5e4cL),
            LayerBlend.Dodge to (0xffffb2c9L to 0xa6ae7879L),
            LayerBlend.Burn to (0xff140000L to 0xa6704a45L),
        )
        fun sample(mode: LayerBlend, background: Int, ink: Int, opacity: Float, result: Long) {
            assertTrue(Core.replaceDocument(1, 1, listOf(layer), arrayOf(intArrayOf(background)), 0))
            gradient(ink, mode = mode, opacity = opacity)
            assertEquals(result.toInt(), Core.pick(0, 0), mode.id)
            assertTrue(Core.endStroke())
            assertEquals(result.toInt(), pixels().single(), mode.id)
            assertEquals("normal", Core.info().layers.single().blendMode)
            assertEquals(1, Core.info().undoCount)
            assertTrue(Core.undo())
            assertEquals(background, pixels().single())
            assertTrue(Core.redo())
            assertEquals(result.toInt(), pixels().single())
        }
        for ((mode, colors) in expected) {
            sample(mode, 0xff4078b8.toInt(), 0xffcf5315.toInt(), 1f, colors.first)
            sample(mode, 0x604078b8, 0x8fcf5315.toInt(), 201f / 255f, colors.second)
        }
    }

    @Test fun opacityIsAppliedAfterInterpolatingOriginalStopAlpha() {
        assertTrue(Core.newDocument(3, 1, 0))
        // Prematurely rounding the two alphas to 1 would produce equal red and blue at the midpoint.
        gradient(0x01ff0000, 0x020000ff, opacity = .5f)
        assertTrue(Core.endStroke())
        assertContentEquals(intArrayOf(0x01ff0000, 0x015500aa, 0x010000ff), pixels())
        val before = Core.info()
        gradient(red, blue, LayerBlend.Burn, opacity = 0f, dither = true)
        assertTrue(Core.endStroke())
        gradient(0x00ffff00, mode = LayerBlend.Dodge, dither = true)
        assertTrue(Core.endStroke())
        assertEquals(before, Core.info())
        assertContentEquals(intArrayOf(0x01ff0000, 0x015500aa, 0x010000ff), pixels())
    }

    @Test fun bayerPhaseUsesDocumentPixelsAndNegativeOffsetsTruncateTowardZero() {
        assertTrue(Core.newDocument(6, 6, 0))
        assertTrue(Core.setSelection(1, 1, 4, 4))
        val before = Core.info()
        val gray = 0xff808080.toInt()
        val delta = intArrayOf(-1, 1, 0, 1, 0, -1, 0, -1, 0, 1, 0, 1, 0, -1, 0, -2)
        val expected = IntArray(36)
        for (y in 1..4) for (x in 1..4) {
            expected[y * 6 + x] = gray + delta[(y - 1) * 4 + x - 1] * 0x010101
        }
        gradient(gray, dither = true)
        assertContentEquals(expected, IntArray(36).also { assertTrue(Core.render(it)) })
        Core.cancelStroke()
        assertEquals(before, Core.info())
        assertTrue(pixels().all { it == 0 })
        gradient(gray, dither = true)
        assertTrue(Core.endStroke())
        assertContentEquals(expected, pixels())
        assertTrue(Core.undo())
        assertTrue(pixels().all { it == 0 })
        assertEquals(before.selection, Core.info().selection)
    }

    @Test fun ditheringUsesAssociatedChannelsBeforeOpacityAndClampsAtBothEnds() {
        assertTrue(Core.newDocument(4, 2, 0))
        gradient(0x806080a0.toInt(), opacity = .5f, dither = true)
        // 48,64,80 premultiplied at alpha 128. Bayer deltas at these points are -2, 0, -1 and +1.
        assertEquals(0x405c7c9b, Core.pick(0, 0))
        assertEquals(0x4060809f, Core.pick(1, 0))
        assertEquals(0x405e7e9d, Core.pick(2, 0))
        assertEquals(0x406281a1, Core.pick(0, 1))
        Core.cancelStroke()
        gradient(0xff00ff01.toInt(), dither = true)
        assertEquals(0xff00fd00.toInt(), Core.pick(0, 0))
        assertEquals(0xff01ff02.toInt(), Core.pick(0, 1))
    }

    @Test fun alphaLockPreservesHiddenRgbAndSoftSelectionWeightsTheEffectOnce() {
        val source = intArrayOf(0x804080c0.toInt(), 0x804080c0.toInt(), 0x804080c0.toInt(), 0x00112233)
        assertTrue(Core.replaceDocument(
            4, 1, listOf(layer.copy(alphaLocked = true)), arrayOf(source), 0,
            selections = listOf(StoredSelectionInfo("s", "Soft")),
            selectionMasks = arrayOf(byteArrayOf(0, -128, -1, -1)),
        ))
        assertTrue(Core.loadSelection("s", 0))
        gradient(0xff00ff00.toInt(), mode = LayerBlend.Multiply, opacity = .5f)
        val expected = intArrayOf(source[0], 0x80308090.toInt(), 0x80208060.toInt(), source[3])
        assertEquals(expected[1], Core.pick(1, 0))
        assertEquals(0, Core.pick(3, 0))
        assertTrue(Core.endStroke())
        assertContentEquals(expected, pixels())
        assertTrue(Core.undo())
        assertContentEquals(source, pixels())
        assertNotNull(Core.info().selection)
    }

    @Test fun selectedMaskUsesItsOwnAlphaAndLockAndNeverOverwritesThePaint() {
        val paint = intArrayOf(red, blue)
        val mask = intArrayOf(0, 0xff000000.toInt())
        val host = layer.copy(alphaLocked = true, node = LayerNode(maskEnabled = true))
        assertTrue(Core.replaceDocument(2, 1, listOf(host), arrayOf(paint), 0, masks = arrayOf(mask)))
        assertTrue(Core.editNode(0, NodeAction.SelectMask))
        gradient(-1, mode = LayerBlend.Screen, opacity = .5f)
        assertEquals(0x80ff0000.toInt(), Core.pick(0, 0))
        assertEquals(0x800000ff.toInt(), Core.pick(1, 0))
        assertTrue(Core.endStroke())
        assertContentEquals(paint, pixels())
        assertContentEquals(intArrayOf(0x80ffffff.toInt(), 0xff808080.toInt()), pixels(mask = true))
        assertTrue(Core.undo())
        assertContentEquals(mask, pixels(mask = true))
        assertTrue(Core.editNode(0, NodeAction.LockMask, 1))
        val before = Core.info()
        assertFalse(Core.beginGradientStroke(.5f, .5f, 0, 0, ends, paint, LayerBlend.Overlay.ordinal, .5f, true))
        assertEquals(before, Core.info())
    }

    @Test fun invalidModesAndOpacityAreAtomicAndLegacyEntryPointsResetAllOptions() {
        assertTrue(Core.newDocument(4, 2, 0))
        assertTrue(Core.fill(0, 0, blue))
        gradient(red, mode = LayerBlend.Multiply, opacity = .5f, dither = true)
        Core.cancelStroke()
        val before = Core.info()
        val colors = intArrayOf(red, red)
        for (mode in listOf(-1, LayerBlend.Erase.ordinal, LayerBlend.Difference.ordinal, 256, Int.MAX_VALUE)) {
            assertFalse(Core.beginGradientStroke(.5f, .5f, 0, 0, ends, colors, blendMode = mode))
        }
        for (value in listOf(-.01f, 1.01f, Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY)) {
            assertFalse(Core.beginGradientStroke(.5f, .5f, 0, 0, ends, colors, opacity = value))
        }
        assertEquals(before, Core.info())
        assertTrue(Core.beginStroke(.5f, .5f, 1f, red, 1f, Core.LINEAR_GRADIENT, red))
        move()
        assertEquals(red, Core.pick(0, 0))
        Core.cancelStroke()
        assertTrue(Core.beginGradientStroke(.5f, .5f, 0, 0, ends, colors))
        move()
        assertTrue(Core.endStroke())
        assertContentEquals(IntArray(8) { red }, pixels())
    }
}
