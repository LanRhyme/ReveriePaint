// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class KraTileWriterTest {
    private val header = "VERSION 2\nTILEWIDTH 64\nTILEHEIGHT 64\n"

    private fun encode(width: Int, height: Int, pixels: IntArray, device: KraDevice = KraDevice.Paint) =
        ByteArrayOutputStream().apply { writeKraTiles(this, width, height, pixels, device) }.toByteArray()

    @Test fun allDefaultDevicesContainOnlyAHeader() {
        assertEquals(header + "PIXELSIZE 4\nDATA 0\n", encode(1, 1, intArrayOf(0)).decodeToString())
        val mask = encode(65, 3, IntArray(65 * 3) { -1 }, KraDevice.TransparencyMask)
        assertEquals(header + "PIXELSIZE 1\nDATA 0\n", mask.decodeToString())
    }

    @Test fun edgeTileUsesPixelCoordinatesRawStraightBgraAndZeroPadding() {
        val pixels = IntArray(66 * 65)
        pixels[pixels.lastIndex - 1] = 0x00123456
        pixels[pixels.lastIndex] = 0x017f83ef
        val expected = (header + "PIXELSIZE 4\nDATA 1\n64,64,LZF,16385\n").encodeToByteArray() +
            byteArrayOf(0, 0x56, 0x34, 0x12, 0, -17, -125, 0x7f, 1) + ByteArray(16384 - 8)
        assertContentEquals(expected, encode(66, 65, pixels))
    }

    @Test fun maskBytesMatchNativeCoverageAndPadWithWhite() {
        val pixels = intArrayOf(0x80ff0000.toInt(), 0xff00ff00.toInt(), 0xff0000ff.toInt(), 0x00ffffff, -1)
        val expected = (header + "PIXELSIZE 1\nDATA 1\n0,0,LZF,4097\n").encodeToByteArray() +
            byteArrayOf(0, 39, -106, 28, 0, -1) + ByteArray(4096 - 5) { -1 }
        assertContentEquals(expected, encode(5, 1, pixels, KraDevice.TransparencyMask))
    }

    @Test fun sparsePaintAndMasksRoundTripAcrossFullAndPartialTiles() {
        val width = 131
        val height = 67
        for (device in KraDevice.entries) {
            val defaultPixel = if (device == KraDevice.Paint) 0 else -1
            val pixels = IntArray(width * height) { index ->
                val x = index % width
                val y = index / width
                when {
                    x in 64..127 -> defaultPixel
                    device == KraDevice.Paint -> index * 0x010203
                    else -> 0xff000000.toInt() or ((index and 255) * 0x010101)
                }
            }
            val bytes = encode(width, height, pixels, device)
            val actual = readKraTiles(bytes.inputStream(), width, height, defaultPixel, 0, 0, device)
            assertContentEquals(pixels, actual)
        }
    }

    @Test fun invalidDimensionsOrBufferSizeAreRejectedBeforeWriting() {
        for ((width, height) in listOf(0 to 1, -1 to -1, 1 to 2, Int.MAX_VALUE to Int.MAX_VALUE)) {
            val out = ByteArrayOutputStream()
            assertFailsWith<ProjectFormatException> {
                writeKraTiles(out, width, height, intArrayOf(0), KraDevice.Paint)
            }
            assertEquals(0, out.size())
        }
    }
}
