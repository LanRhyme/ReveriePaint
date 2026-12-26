// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PsdWriterTest {
    private val file = Files.createTempFile("分层🌅", ".psd").toFile()
    private val limits = RasterLimits(8192, 16_777_216, 128, 67_108_864, 1024)

    @AfterTest
    fun close() {
        file.delete()
    }

    @Test
    fun `bottom first records keep Unicode names every blend and both protection flags`() {
        val layers = listOf(
            "normal", "darken", "multiply", "lighten", "screen", "overlay", "hard_light", "diff", "exclusion",
        ).mapIndexed { i, mode ->
            val name = when (i) {
                0 -> "x".repeat(254) + "🎨" + "墨".repeat(768)
                1 -> ""
                else -> "圖層$i\t🪷"
            }
            RasterLayer(name, i % 3 != 1, i * 31, i % 2 == 1, mode, i % 4 >= 2)
        }
        val doc = RasterDocument(5, 3, layers, 2)
        val calls = mutableListOf<Int>()
        var shared: IntArray? = null
        val colors = IntArray(15) { if (it == 0) 0x00112233 else (it * 0x11010203) }
        file.outputStream().buffered().use { out ->
            writePsd(
                out, limits, doc,
                readLayer = { index, pixels ->
                    if (shared == null) shared = pixels
                    assertSame(shared, pixels)
                    calls += index
                    for (i in pixels.indices) pixels[i] = colors[i] xor index
                },
                render = { pixels ->
                    assertSame(shared, pixels)
                    assertEquals(layers.indices.toList(), calls)
                    pixels.fill(0)
                },
            )
        }
        val decoded = readPsd(file, limits) { assertEquals(doc, it) }
        assertEquals(doc, decoded.document)
        for (index in layers.indices) {
            assertContentEquals(IntArray(15) { colors[it] xor index }, decoded.pixels[index])
        }
    }

    @Test
    fun `only the merged preview uses white matted RGB followed by alpha`() {
        val doc = RasterDocument(5, 1, listOf(RasterLayer("Layer", true, 255)), 0)
        val rgba = intArrayOf(0x80ff0000.toInt(), 0x4000ff00, 0x000000ff, 0xff113355.toInt(), 0x80abcdef.toInt())
        file.outputStream().use { out ->
            writePsd(out, limits, doc, { _, pixels -> rgba.copyInto(pixels) }, { rgba.copyInto(it) })
        }
        assertContentEquals(rgba, readPsd(file, limits) {}.pixels.single())
        val preview = listOf(
            0, 0,
            255, 191, 255, 17, 213,
            127, 255, 255, 51, 230,
            127, 191, 255, 85, 247,
            128, 64, 0, 255, 128,
        )
        val bytes = file.readBytes()
        assertEquals(preview, bytes.takeLast(preview.size).map { it.toInt() and 255 })
    }

    @Test
    fun `raw channels cross the output buffer boundary and callback failures abort rendering`() {
        val layer = RasterLayer("墨", true, 255)
        val doc = RasterDocument(257, 257, listOf(layer), 0)
        val colors = IntArray(257 * 257) { it * 65537 }
        file.outputStream().buffered().use { out ->
            writePsd(out, limits, doc, { _, pixels -> colors.copyInto(pixels) }, { it.fill(0) })
        }
        assertContentEquals(colors, readPsd(file, limits) {}.pixels.single())

        var rendered = false
        assertFailsWith<IllegalStateException> {
            writePsd(ByteArrayOutputStream(), limits, doc, { _, _ -> error("lost transfer") }, { rendered = true })
        }
        assertFalse(rendered)
    }

    @Test
    fun `invalid metadata and unrepresentable sizes fail before writing or requesting pixels`() {
        val layer = RasterLayer("Layer", true, 255)
        val doc = RasterDocument(1, 1, listOf(layer), 0)
        val wideLimits = limits.copy(maxPixels = 100_000_000, maxTotalPixels = 100_000_000)
        for (invalid in listOf(
            doc.copy(width = 0), doc.copy(width = 8192, height = 8192),
            doc.copy(active = 1), doc.copy(layers = emptyList()),
            doc.copy(layers = listOf(layer.copy(opacity = -1))),
            doc.copy(layers = listOf(layer.copy(blendMode = "unsupported"))),
            doc.copy(layers = listOf(layer.copy(name = "a\u0000b"))),
            doc.copy(layers = listOf(layer.copy(name = "\ud800"))),
            doc.copy(layers = listOf(layer.copy(name = "x".repeat(1025)))),
        )) {
            val out = ByteArrayOutputStream()
            assertFailsWith<ProjectFormatException> {
                writePsd(out, wideLimits, invalid, { _, _ -> error("read") }, { error("render") })
            }
            assertTrue(out.size() == 0)
        }
    }
}
