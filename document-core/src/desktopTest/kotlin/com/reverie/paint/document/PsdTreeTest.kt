// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import kotlin.test.*

class PsdTreeTest {
    private val file = Files.createTempFile("folders", ".psd").toFile()
    private val limits = RasterLimits(1024, 1024, 8, 4096, 256)
    private val paint = RasterLayer("Ink", true, 255)
    private val folder = RasterLayer("Group", true, 211, node = LayerNode(LayerKind.Group), colorLabel = 8)
    private val gray = intArrayOf(-1, 0xff000000.toInt(), 0xff373737.toInt(), 0xff888888.toInt())
    private val layers = listOf(
        paint,
        paint.copy(name = "光", node = LayerNode(depth = 2, maskEnabled = false, maskDefaultBlack = true), colorLabel = 3),
        folder.copy(name = "Inner", node = folder.node.copy(depth = 1), blendMode = "multiply"),
        paint.copy(node = LayerNode(depth = 1, maskEnabled = true), alphaLocked = true),
        folder.copy(locked = true),
        folder.copy(name = "Empty", visible = false),
    )

    @AfterTest fun clean() { file.delete() }

    private fun encode(active: Int): ByteArray = ByteArrayOutputStream().apply {
        val doc = RasterDocument(2, 2, layers, active)
        val calls = mutableListOf<Int>()
        writePsd(
            this, limits, doc, readLayer = { i, pixels -> calls += i; pixels.fill(i) },
            render = { it.fill(-1) }, dpi = 240,
            readMask = { i, pixels -> assertTrue(i == 1 || i == 3); gray.copyInto(pixels) },
        )
        assertEquals(listOf(0, 1, 3), calls)
    }.toByteArray()

    @Test fun nestedAndEmptyGroupsPreserveActiveRowMasksLabelsAndIndependentBlending() {
        for (active in layers.indices) {
            file.writeBytes(encode(active))
            val result = readPsd(file, limits) {}
            assertEquals(RasterDocument(2, 2, layers, active), result.document)
            assertEquals(240, result.dpi)
            for ((i, layer) in layers.withIndex()) {
                assertContentEquals(if (layer.node.group) intArrayOf() else IntArray(4) { i }, result.pixels[i])
                if (layer.node.hasMask) assertContentEquals(gray, result.masks!![i])
                else assertNull(result.masks!![i])
            }
        }
    }

    @Test fun passThroughUsesTheFolderDividerAndKeepsPaintRecordsNormal() {
        val pass = folder.copy(opacity = 255, node = folder.node.copy(passThrough = true))
        val doc = RasterDocument(2, 2, listOf(paint, paint.copy(node = LayerNode(depth = 1)), pass), 2)
        val bytes = ByteArrayOutputStream().apply {
            writePsd(this, limits, doc, { i, pixels -> pixels.fill(i) }, { it.fill(-1) })
        }.toByteArray()
        val keys = bytes.toString(Charsets.ISO_8859_1)
        val tag = keys.lastIndexOf("8BIMlsct")
        assertEquals("8BIMpass", keys.substring(tag + 16, tag + 24))
        file.writeBytes(bytes)
        assertEquals(doc, readPsd(file, limits) {}.document)
        val primary = keys.lastIndexOf("8BIMnorm", tag) + 4
        fun mutate(offset: Int, mode: String) {
            file.writeBytes(bytes.copyOf().also { mode.encodeToByteArray().copyInto(it, offset) })
        }
        mutate(primary, "pass")
        assertEquals(doc, readPsd(file, limits) {}.document)
        for (offset in listOf(primary, keys.indexOf("8BIMnorm") + 4)) {
            mutate(offset, if (offset == primary) "mul " else "pass")
            assertFailsWith<ProjectFormatException> { readPsd(file, limits) {} }
        }
        for (unsafe in listOf(pass.copy(opacity = 127), pass.copy(blendMode = "multiply"))) {
            val out = ByteArrayOutputStream()
            assertFailsWith<ProjectFormatException> {
                writePsd(out, limits, doc.copy(layers = doc.layers.dropLast(1) + unsafe), { _, _ -> error("read") }, {})
            }
            assertEquals(0, out.size())
        }
    }

    @Test fun unmatchedDividersInvalidActiveRecordAndPartiallyOpaquePassThroughAreRejected() {
        val data = encode(2)
        val keys = data.toString(Charsets.ISO_8859_1)
        val divider = keys.indexOf("8BIMlsct") + 12
        val folder = keys.indexOf("8BIMlsct", divider + 4).let { keys.indexOf("8BIMlsct", it + 8) } + 12
        val label = keys.indexOf("8BIMlclr") + 12
        assertEquals(3, ByteBuffer.wrap(data).getInt(divider))
        assertEquals(1, ByteBuffer.wrap(data).getInt(folder))
        assertEquals(3, ByteBuffer.wrap(data).getShort(label).toInt())
        fun reject(edit: ByteBuffer.() -> Unit) {
            file.writeBytes(data.copyOf().also { ByteBuffer.wrap(it).edit() })
            assertFailsWith<ProjectFormatException> { readPsd(file, limits) { error("unexpected installation") } }
        }
        reject { putInt(divider, 0) }
        reject { putInt(divider, 1) }
        reject { putInt(folder + 8, 0x70617373) } // pass
        reject { putShort(label, 8) }
        reject { putShort(74, 1) } // Active record points to the first bounding marker.
    }

    @Test fun unsupportedMetadataAndMissingMaskSourceFailBeforeStreaming() {
        val masked = LayerNode(maskEnabled = true)
        for (layer in listOf(
            paint.copy(colorLabel = 7), paint.copy(node = masked.copy(maskLocked = true)),
            paint.copy(node = masked.copy(maskName = "Edge")), paint.copy(node = masked.copy(maskOpacity = 0)),
            paint.copy(node = masked),
        )) {
            val output = ByteArrayOutputStream()
            val doc = RasterDocument(2, 2, listOf(layer), 0)
            assertFailsWith<ProjectFormatException> {
                writePsd(output, limits, doc, { _, _ -> error("read") }, { error("render") })
            }
            assertEquals(0, output.size())
        }
    }
}
