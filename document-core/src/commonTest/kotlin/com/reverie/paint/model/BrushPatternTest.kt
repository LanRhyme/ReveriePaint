// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BrushPatternTest {
    private fun pattern(channels: Int, vararg data: Int, width: Int = 1, height: Int = 1) = byteArrayOf(
        0, 0, 0, 26, 0, 0, 0, 1, 0, 0, 0, width.toByte(), 0, 0, 0, height.toByte(),
        0, 0, 0, channels.toByte(), 0x47, 0x50, 0x41, 0x54, 65, 0,
    ) + ByteArray(data.size) { data[it].toByte() }

    @Test fun allFourFormatsUseStraightAlphaAndHonorTheNameOffset() {
        fun pixel(vararg values: Int) = assertNotNull(decodeBrushPattern(pattern(values.size, *values), 192))
            .argb.single()
        assertEquals(0xff999999.toInt(), pixel(0x99))
        assertEquals(0x66999999, pixel(0x99, 0x66))
        assertEquals(0xff1122ff.toInt(), pixel(0x11, 0x22, 0xff))
        assertEquals(0x661122ff, pixel(0x11, 0x22, 0xff, 0x66))
    }

    @Test fun samplingCapsTheLongestEdgeAndPreservesTheRowStride() {
        val pattern = pattern(1, 1, 2, 3, 4, 5, 6, 7, 8, 9, width = 3, height = 3)
        val preview = assertNotNull(decodeBrushPattern(pattern, 2))
        assertEquals(2, preview.width)
        assertEquals(2, preview.height)
        assertContentEquals(listOf(1, 3, 7, 9), preview.argb.map { it and 255 })
    }

    @Test fun invalidSizesHeadersAndTruncatedDataDoNotAllocateAnImage() {
        val valid = pattern(1, 8)
        assertNull(decodeBrushPattern(valid, 0))
        assertNull(decodeBrushPattern(valid.copyOf(23), 192))
        assertNull(decodeBrushPattern(valid.copyOf(26), 192))
        for (index in listOf(0, 7, 8, 12, 19, 20)) {
            assertNull(decodeBrushPattern(valid.copyOf().also { it[index] = 127 }, 192))
        }
    }
}
