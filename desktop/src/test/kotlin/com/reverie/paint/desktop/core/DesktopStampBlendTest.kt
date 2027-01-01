// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.stampPacket
import com.reverie.paint.document.LayerBlend
import com.reverie.paint.studio.StampPreset
import kotlin.test.*

class DesktopStampBlendTest {
    private val preset = StampPreset(1f, 1f, 1f, 1f, 1f, 1f)
    private val mask = byteArrayOf(-1)
    private val ink = 0xffcf5315.toInt()
    private val base = 0xff4078b8.toInt()
    private val eraser = preset.copy(eraser = true)
    private val paint = LayerInfo(0, "Paint", true, 255)

    @AfterTest fun close() = Core.closeDocument()

    private fun begin(packet: FloatArray?, color: Int = ink, x: Float = .5f, size: Float = 1f) =
        Core.beginStampStroke(
            x, .5f, 1f, color, size, 1, 1, mask, 1f, 0f, false, floatArrayOf(),
            sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f, variation = packet,
        )

    @Test fun allCompositesMatchTheCorrespondingRgb8LayerOnBothOpaqueAndTranslucentPixels() {
        val lower = intArrayOf(base, 0x754078b8, 0)
        val upper = intArrayOf(ink, 0x70cf5315, 0x70cf5315)
        for (mode in LayerBlend.entries) {
            if (mode.id !in Core.BLEND_MODES) continue
            val layers = listOf(paint, LayerInfo(1, "Tip", true, 255, blendMode = mode.id))
            assertTrue(Core.replaceDocument(3, 1, layers, arrayOf(lower, upper), 1))
            val expected = IntArray(3).also { assertTrue(Core.render(it)) }
            val settings = if (mode == LayerBlend.Erase) eraser else preset.copy(composite = mode)
            assertTrue(Core.replaceDocument(3, 1, listOf(paint), arrayOf(lower), 0))
            for (i in upper.indices) {
                assertTrue(begin(settings.stampPacket(), upper[i], i + .5f), mode.id)
                val preview = IntArray(3).also { assertTrue(Core.render(it)) }
                assertEquals(expected[i], preview[i], "${mode.id} preview at $i")
                assertTrue(Core.endStroke())
            }
            assertContentEquals(expected, IntArray(3).also { assertTrue(Core.render(it)) }, mode.id)
        }
    }

    @Test fun aTemporaryEraserOverrideKeepsTheBrushCompositeAndRespectsSelectionAndLockedAlpha() {
        val brush = eraser.copy(composite = LayerBlend.Multiply)
        val paper = intArrayOf(0x80804020.toInt(), 0, base)
        assertTrue(Core.replaceDocument(3, 1, listOf(paint.copy(alphaLocked = true)), arrayOf(paper), 0))
        assertFalse(begin(brush.stampPacket()))
        assertTrue(begin(brush.stampPacket(erase = false), 0xff804020.toInt(), size = 5f))
        assertTrue(Core.endStroke())
        assertEquals(0x80401004.toInt(), Core.pick(0, 0))
        assertEquals(0, Core.pick(1, 0))
        assertTrue(Core.undo())
        assertTrue(Core.setLayerAlphaLocked(0, false))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(begin(brush.stampPacket(), size = 5f))
        assertTrue(Core.endStroke())
        assertEquals(0, Core.pick(0, 0))
        assertEquals(base, Core.pick(2, 0))
        assertTrue(Core.undo())
        assertEquals(paper[0], Core.pick(0, 0))
        assertTrue(Core.redo())
        assertEquals(0, Core.pick(0, 0))
    }

    @Test fun invalidCompositeCannotStartAnEraserOrClaimAStroke() {
        assertTrue(Core.newDocument(6, 4, 0))
        val packet = assertNotNull(eraser.stampPacket())
        for (id in listOf(-1f, 0f, 1.5f, Float.NaN, Float.POSITIVE_INFINITY, LayerBlend.entries.size.toFloat())) {
            assertFalse(begin(packet.copyOf().also { it[17] = id }))
        }
        assertFalse(begin(packet.copyOf(19)))
        assertFalse(Core.info().canUndo)
        assertTrue(begin(null))
        assertTrue(Core.endStroke())
        assertEquals(ink, Core.pick(0, 0))
    }

    @Test fun theFirstEraserStrokeHasItsOwnTestSurfaceAndUndoNeverTouchesThePainting() {
        assertTrue(Core.newDocument(3, 2, 0))
        assertTrue(Core.fill(0, 0, ink))
        val pixels = ByteArray(24)
        val pos = floatArrayOf(.5f, .5f, 1f)
        fun pad(op: Int) = Core.processScratchpad(
            op, 3, 2, pos, if (op == Core.SCRATCH_BEGIN) 1 else 0, Core.SCRATCH_STAMP, ink,
            1f, 1f, 0f, 2f, 0, 1f, 1f, pixels, stampWidth = 1, stampHeight = 1, stampMask = mask,
            sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f, variation = eraser.stampPacket(),
        )
        assertEquals(2, pad(Core.SCRATCH_BEGIN))
        assertEquals(1, pad(Core.SCRATCH_END))
        assertEquals(0, pixels[3].toInt())
        assertEquals(0x99, pixels[7].toInt() and 255)
        assertEquals(4, pad(Core.SCRATCH_UNDO))
        assertEquals(pixels[7], pixels[3])
        assertEquals(ink, Core.pick(0, 0))
        assertTrue(Core.undo())
        assertEquals(0, Core.pick(0, 0))
    }
}
