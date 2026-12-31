// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.stampVariationPacket
import com.reverie.paint.studio.StampColor
import com.reverie.paint.studio.StampVariation
import kotlin.test.*

class DesktopStampColorTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val pressureMix = StampColor(secondaryMix = 1f, pressureMix = true)
    private val mask = byteArrayOf(-1)
    private val width = 116
    private val height = 12

    @AfterTest fun close() = Core.closeDocument()

    private fun packet(color: StampColor, paper: Int = blue) = StampVariation(color = color).stampVariationPacket(paper)

    private fun begin(
        values: FloatArray?, pressure: Float = 1f, ink: Int = red, mirror: Boolean = false, erase: Boolean = false,
    ) = Core.beginStampStroke(
        2.5f, 2.5f, pressure, ink, 1f, 1, 1, mask, 2f, 0f, erase,
        if (mirror) floatArrayOf(1f, 0f, 0f, 0f, -1f, height.toFloat()) else floatArrayOf(),
        sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f, variation = values,
    )

    private fun render() = IntArray(width * height).also { assertTrue(Core.render(it)) }

    @Test fun pressureMixPreservesOpacityAndMatchesPreviewScratchpadAndCommittedPixels() {
        assertTrue(Core.newDocument(width, height, 0))
        val start = floatArrayOf(2.5f, 2.5f, .5f)
        val path = floatArrayOf(4.5f, 2.5f, 1f, 6.5f, 2.5f, .25f)
        val out = ByteArray(width * height * 4)
        assertEquals(2, Core.processScratchpad(
            Core.SCRATCH_BEGIN, width, height, start, 1, Core.SCRATCH_STAMP, red,
            1f, 1f, 0f, 2f, 0, 1f, 1f, out, stampWidth = 1, stampHeight = 1, stampMask = mask,
            sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f, variation = packet(pressureMix),
        ))
        assertEquals(1, Core.processScratchpad(
            Core.SCRATCH_END, width, height, path, 2, 0, 0, 0f, 0f, 0f, 0f, 0, 0f, 0f, out,
        ))
        assertTrue(render().all { it == 0 })
        assertTrue(begin(packet(pressureMix), .5f))
        assertTrue(Core.moveStroke(path, 2))
        val preview = render()
        assertTrue(Core.endStroke())
        assertContentEquals(preview, render())
        assertEquals(0xff7f0080.toInt(), Core.pick(2, 2))
        assertEquals(red, Core.pick(4, 2))
        assertEquals(0xff4000bf.toInt(), Core.pick(6, 2))
        assertContentEquals(out, ByteArray(out.size).also { assertTrue(Core.renderFrame(it)) })
        assertTrue(Core.undo())
        assertTrue(render().all { it == 0 })
        assertTrue(Core.redo())
        assertContentEquals(preview, render())
        assertTrue(Core.undo())
        assertTrue(begin(packet(pressureMix, 0x000000ff), .5f, ink = 0x80ff0000.toInt()))
        assertTrue(Core.endStroke())
        assertEquals(0x807f0080.toInt(), Core.pick(2, 2))
    }

    @Test fun randomMixAndHsvAdjustOnlyTheirOwnChannels() {
        fun colors(options: StampColor): Set<Int> {
            assertTrue(Core.newDocument(width, height, 0))
            assertTrue(begin(packet(options)))
            assertTrue(Core.moveStroke(floatArrayOf(112.5f, 2.5f, 1f), 1))
            assertTrue(Core.endStroke())
            val dabs = render().filter { it != 0 }
            assertEquals(56, dabs.size)
            assertTrue(dabs.all { it ushr 24 == 255 })
            return dabs.toSet().also { assertTrue(it.size > 6) }
        }
        val random = colors(StampColor(secondaryMix = .5f))
        assertTrue(random.all { it and 0xff00 == 0 && (it and 255) <= 128 && (it and 255) + (it ushr 16 and 255) == 255 })
        val hue = colors(StampColor(hueJitter = 1f))
        assertTrue(hue.all {
            val rgb = listOf(it ushr 16 and 255, it ushr 8 and 255, it and 255)
            0 in rgb && 255 in rgb
        })
        val saturation = colors(StampColor(satJitter = .7f))
        assertTrue(saturation.all { it ushr 16 == 0xffff && (it ushr 8 and 255) == (it and 255) })
        val brightness = colors(StampColor(valJitter = .6f))
        assertTrue(brightness.all { it and 0xffff == 0 && (it ushr 16 and 255) >= 102 })
    }

    @Test fun combinedJitterSurvivesSymmetryQuickShapeReplayClippingAndHistoryCleanup() {
        assertTrue(Core.newDocument(width, height, 0))
        assertTrue(Core.setSelection(12, 0, 90, height))
        val values = packet(StampColor(.5f, .2f, .4f, .75f, pressureMix = true))
        val path = floatArrayOf(40.5f, 2.5f, .4f, 78.5f, 2.5f, .6f, 112.5f, 2.5f, .8f)
        fun paint(split: Boolean): IntArray {
            assertTrue(begin(values, mirror = true))
            if (split) {
                for (i in path.indices step 3) assertTrue(Core.moveStroke(path.copyOfRange(i, i + 3), 1))
            } else assertTrue(Core.moveStroke(path, 3))
            return render()
        }
        val first = paint(false)
        assertTrue(first.toSet().size > 20)
        for (x in 0 until width) {
            val ink = first[2 * width + x]
            if (x !in 12..101) assertEquals(0, ink)
            assertEquals(ink, first[(height - 3) * width + x])
        }
        assertTrue(Core.stashFreehand())
        assertContentEquals(first, paint(true))
        assertTrue(Core.endStroke())
        assertTrue(Core.undo())
        assertFalse(first.contentEquals(paint(false)))
        assertTrue(Core.endStroke())
        assertTrue(Core.clearUndoHistory(Core.info().undoCount, 0))
        assertTrue(Core.deselect())
        assertTrue(begin(null))
        assertTrue(Core.endStroke())
        assertEquals(red, Core.pick(2, 2))
        assertTrue(begin(values, erase = true))
        assertTrue(Core.endStroke())
        assertEquals(0, Core.pick(2, 2))
    }

    @Test fun invalidColorInputLeavesTheNextDabAndDocumentIntact() {
        assertTrue(Core.newDocument(width, height, 0))
        val original = Core.info()
        val valid = assertNotNull(packet(pressureMix))
        for (field in 11..14) {
            for (bad in listOf(-.1f, 1.01f, Float.NaN, Float.POSITIVE_INFINITY)) {
                assertFalse(begin(valid.copyOf().also { it[field] = bad }))
            }
        }
        for (size in listOf(16, 18)) assertFalse(begin(valid.copyOf(size)))
        assertFalse(begin(valid.copyOf().also { it[15] = .5f }))
        for (bad in listOf(-1f, .5f, 16777216f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertFalse(begin(valid.copyOf().also { it[16] = bad }))
        }
        assertEquals(original, Core.info())
        assertTrue(begin(valid, .5f))
        assertTrue(Core.endStroke())
        assertEquals(0xff7f0080.toInt(), Core.pick(2, 2))
    }
}
