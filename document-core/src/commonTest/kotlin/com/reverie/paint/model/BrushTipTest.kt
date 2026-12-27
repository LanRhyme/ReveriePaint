// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class BrushTipTest {
    private fun gbr(channels: Int, width: Int, vararg data: Int) = byteArrayOf(
        0, 0, 0, 30, 0, 0, 0, 2, 0, 0, 0, width.toByte(), 0, 0, 0, 1, 0, 0, 0, channels.toByte(),
        71, 73, 77, 80, 0, 0, 0, 20, 65, 0,
    ) + ByteArray(data.size) { data[it].toByte() }

    @Test fun staticTipsAndAnimatedFramesUseTheSameSamplingAndAlphaConventions() {
        val gray = gbr(1, 3, 0, 80, 255)
        val image = assertNotNull(decodeBrushTip(gray, false, 2))
        assertEquals(2, image.width)
        assertEquals(1, image.height)
        assertContentEquals(intArrayOf(-1, 0x00ffffff), image.argb)
        val mask = assertNotNull(decodeBrushTip(gray, false, 3, grayscaleAsMask = true))
        assertContentEquals(intArrayOf(0, 80 shl 24, 255 shl 24), mask.argb)
        val color = gbr(4, 1, 0xaa, 0xbb, 0xcc, 0x44)
        val pipe = "Brush tip\n2 rank0:2 sel0:random\n".encodeToByteArray() + color + gray
        val first = assertNotNull(decodeBrushTip(pipe, true, 192))
        assertEquals(0x44aabbcc, first.argb.single())
    }

    @Test fun malformedAndTruncatedFramesAreRejectedBeforeReadingPixels() {
        val frame = gbr(1, 2, 30, 40)
        assertNull(decodeBrushTip(frame, false, 0))
        assertNull(decodeBrushTip(frame, true, 192))
        assertNull(decodeBrushTip(frame.copyOf(31), false, 192))
        assertNull(decodeBrushTip(gbr(2, 1, 0, 255), false, 192))
        for (index in listOf(0, 7, 8, 12, 20)) {
            assertNull(decodeBrushTip(frame.copyOf().also { it[index] = 127 }, false, 192))
        }
    }

    @Test fun onlyKnownBrushBasenamesCanEnterThePicker() {
        assertTrue(isBrushTipAsset("A_Angular_church.gbr"))
        assertTrue(isBrushTipAsset("leaves-scattered.svg"))
        assertEquals("Angular church", brushTipDisplayName("A_Angular_church.gbr"))
        for (name in listOf(".png", "../ink.gbr", "..\\ink.gbr", "ink\u0000.png", "ink.gih\n", "unknown.webp")) {
            assertFalse(isBrushTipAsset(name), name)
        }
    }
}
