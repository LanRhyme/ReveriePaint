// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.kpp

import java.io.ByteArrayOutputStream
import java.util.Random
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PngRowsTest {
    @Test fun shortRowsNeverReuseThePreviousPixels() {
        for (channels in listOf(1, 4)) {
            val type = if (channels == 1) 0 else 6
            val bytes = ByteArray(3 * channels) { 0xff.toByte() }
            val png = PngChunks.encodeImage(2, 3, type, bytes)
            assertEquals(listOf("IHDR", "IDAT", "IEND"), PngChunks.chunks(png).map { it.type }.toList())
            val image = ImageIO.read(png.inputStream())
            for (index in 0..5) {
                val pixel = image.raster.getPixel(index % 2, index / 2, null as IntArray?)
                assertContentEquals(IntArray(channels) { if (index < 3) 255 else 0 }, pixel)
            }
        }
    }

    @Test fun grayPatternsUseBoundedChunksAndPreserveEverySample() {
        val width = 701
        val height = 301
        val samples = ByteArray(width * height).also(Random(74)::nextBytes)
        val target = ByteArrayOutputStream()
        PngChunks.writeImage(target, width, height, 0, samples)
        val png = target.toByteArray()
        val chunks = PngChunks.chunks(png).filter { it.type == "IDAT" }.toList()
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.dataEnd - it.dataStart in 1..65536 })
        val image = ImageIO.read(png.inputStream())
        val decoded = image.raster.getDataElements(0, 0, width, height, null) as ByteArray
        assertContentEquals(samples, decoded)
    }

    @Test fun invalidLayoutIsRejectedBeforeWriting() {
        val target = ByteArrayOutputStream()
        for ((width, type) in listOf(0 to 0, Int.MAX_VALUE to 6, 1 to 3)) {
            assertFailsWith<IllegalArgumentException> {
                PngChunks.writeImage(target, width, 1, type, byteArrayOf())
            }
        }
        assertEquals(0, target.size())
    }
}
