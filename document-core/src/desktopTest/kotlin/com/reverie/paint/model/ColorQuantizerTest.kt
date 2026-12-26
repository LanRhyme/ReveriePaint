// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ColorQuantizerTest {
    @Test
    fun `empty and transparent pixels are ignored and alpha 64 is included`() {
        assertTrue(ColorQuantizer.extractPalette(intArrayOf()).isEmpty())
        val pixels = intArrayOf(0x00112233, 0x3f123456, 0x40abcdef)
        assertTrue(ColorQuantizer.extractPalette(pixels.copyOf(2)).isEmpty())
        assertEquals(listOf("#ABCDEF"), ColorQuantizer.extractPalette(pixels))
    }

    @Test
    fun `median cut deduplicates nearby colors and orders the palette by hue`() {
        val pixels = intArrayOf(0xff0000ff.toInt(), 0xffff0000.toInt(), 0xff00ff00.toInt(), 0xff00fb00.toInt())
        val colors = ColorQuantizer.extractPalette(pixels, targetCount = 4)
        assertEquals(3, colors.size)
        assertEquals("#FF0000", colors.first())
        assertTrue(colors[1] in listOf("#00FF00", "#00FB00"))
        assertEquals("#0000FF", colors.last())
        assertEquals(listOf("#3F7E3F"), ColorQuantizer.extractPalette(pixels, targetCount = 1))
    }

    @Test
    fun `the shared default samples without changing the caller pixels`() {
        val pixels = IntArray(240 * 240) { (it * 37237) or 0xff000000.toInt() }
        val original = pixels.copyOf()
        val colors = ColorQuantizer.extractPalette(pixels)
        assertEquals(30, colors.size)
        assertEquals(colors, ColorQuantizer.extractPalette(pixels, targetCount = 30))
        assertContentEquals(original, pixels)
    }
}
