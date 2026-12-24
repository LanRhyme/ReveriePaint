// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.model.AuthorProfile
import com.reverie.paint.model.CanvasViewportSnapshot
import com.reverie.paint.model.InfiniteExportArea
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinitePngWriterTest {
    @Test
    fun `rotated viewport retains document orientation and signed origin`() {
        val v = CanvasViewportSnapshot(2f, 1f, 90f, 0f, 0f, 800, 600, 500, 500, -25f, -30f, true, false)
        assertEquals(InfiniteExportArea(-175, -230, 300, 400), InfiniteExportArea.fromViewport(v))
        assertNull(InfiniteExportArea.fromViewport(v.copy(zoom = Float.NaN)))
        assertNull(InfiniteExportArea.fromViewport(v.copy(viewportWidth = 0)))
    }

    @Test
    fun `source bounds and downscaled pixel limits are validated independently`() {
        assertFalse(InfiniteExportArea(Int.MAX_VALUE, 0, 1024, 1024).valid)
        assertFalse(InfiniteExportArea(0, 0, 0, 1).valid)
        assertFalse(InfiniteExportArea(0, 0, Int.MAX_VALUE, 1).valid)
        assertFalse(InfiniteExportArea(-131073, 0, 32, 32).valid)
        assertTrue(InfiniteExportArea(-131073, 0, 32, 32, followContent = true).valid)
        assertTrue(InfiniteExportArea(-131072, -131072, 4096, 4096).valid)
        for ((w, h) in listOf(8192 to 8192, 262144 to 1, 1 to 262144, 16384 to 9001, 262144 to 262144)) {
            val area = InfiniteExportArea(-131072, -131072, w, h)
            assertTrue(area.valid && area.scaled)
            assertTrue(area.outputWidth in 1..8192 && area.outputHeight in 1..8192)
            assertTrue(area.outputWidth * area.outputHeight <= InfiniteExportArea.MAX_PIXELS)
        }
        assertEquals(4096, InfiniteExportArea(-1, 0, 8192, 8192).outputWidth)
    }

    @Test
    fun `panoramas are encoded at output resolution without allocating a full source row`() {
        val area = InfiniteExportArea(-131072, -100, 262144, 2080)
        val out = ByteArrayOutputStream()
        val starts = mutableListOf<Int>()
        InfinitePngWriter.write(area, out, null) { top, _, pixels ->
            starts += top
            assertEquals(8192 * 64, pixels.size)
            pixels.fill(0xff102030.toInt() + top)
        }
        val image = ImageIO.read(out.toByteArray().inputStream())
        assertEquals(listOf(0, 64), starts)
        assertEquals(8192, image.width)
        assertEquals(65, image.height)
        assertEquals(0xff102070.toInt(), image.getRGB(8191, 64))
    }

    @Test
    fun `signed region encodes consecutive strips with partial final row and metadata`() {
        val area = InfiniteExportArea(-400, -65, 1025, 129)
        val out = ByteArrayOutputStream()
        val rowsRead = mutableListOf<Int>()
        val author = AuthorProfile(name = "画师")
        val rng = java.util.Random(100)
        val expected = IntArray(area.width * area.height) { rng.nextInt() }
        InfinitePngWriter.write(area, out, author) { top, rows, pixels ->
            rowsRead += rows
            assertTrue(pixels.size <= area.width * 64)
            val start = top * area.width
            expected.copyInto(pixels, 0, start, start + rows * area.width)
        }
        val bytes = out.toByteArray()
        assertEquals(listOf(64, 64, 1), rowsRead)
        assertEquals("画师", PngChunks.readText(bytes, "Author")?.toString(Charsets.UTF_8))
        val image = ImageIO.read(bytes.inputStream())
        val actual = image.getRGB(0, 0, area.width, area.height, null, 0, area.width)
        assertTrue(expected.contentEquals(actual))
    }
}
