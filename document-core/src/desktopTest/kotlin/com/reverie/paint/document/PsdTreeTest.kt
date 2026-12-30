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

    @Test fun nestedPaintAndFolderMasksConsumeSeparatePlanesWithoutReadingGroupPixels() {
        for (enabled in listOf(true, false)) for (black in listOf(true, false)) {
            val masked = folder.node.copy(maskEnabled = enabled, maskDefaultBlack = black, depth = 1)
            val inner = folder.copy(node = masked, blendMode = "multiply")
            val doc = RasterDocument(2, 2, listOf(layers[1], inner, folder, paint), 1)
            file.outputStream().use { out ->
                writePsd(out, limits, doc, readLayer = { index, pixels ->
                    assertTrue(index == 0 || index == 3)
                    pixels.fill(index)
                }, render = { it.fill(-1) }, readMask = { index, pixels ->
                    assertTrue(index == 0 || index == 1)
                    if (index == 0) pixels.fill(-1) else gray.copyInto(pixels)
                })
            }
            val restored = readPsd(file, limits) { assertEquals(doc, it) }
            assertTrue(restored.pixels[1].isEmpty())
            assertContentEquals(IntArray(4) { 3 }, restored.pixels[3])
            val masks = assertNotNull(restored.masks)
            assertContentEquals(IntArray(4) { -1 }, masks[0])
            assertContentEquals(gray, masks[1])
            assertNull(masks[2])
            assertFailsWith<ProjectFormatException> {
                readPsd(file, limits.copy(maxLayers = 5)) { error("mask omitted from budget") }
            }
        }
    }

    @Test fun deepestEmptyFolderMayOwnAMaskWithoutADeeperPaintDevice() {
        val depth = LayerNode.MAX_DEPTH
        val tree = listOf(paint) + (depth downTo 0).map { level ->
            folder.copy(node = folder.node.copy(depth = level, maskEnabled = true.takeIf { level == depth }))
        }
        val doc = RasterDocument(2, 2, tree, 1)
        val bounds = limits.copy(maxLayers = doc.planeCount)
        file.outputStream().use { out ->
            writePsd(out, bounds, doc, { _, pixels -> pixels.fill(-1) }, { it.fill(-1) },
                readMask = { index, pixels -> assertEquals(1, index); gray.copyInto(pixels) })
        }
        val restored = readPsd(file, bounds) {}
        assertEquals(doc, restored.document)
        assertContentEquals(gray, restored.masks!![1])
    }

    @Test fun unsafeFolderMaskPropertiesAreRejectedBeforeStreaming() {
        val mask = folder.node.copy(maskEnabled = true)
        for (node in listOf(mask.copy(passThrough = true), mask.copy(maskEnabled = false, passThrough = true),
            mask.copy(maskName = "Edge"), mask.copy(maskLocked = true), mask.copy(maskOpacity = 254))) {
            val doc = RasterDocument(2, 2, listOf(paint, folder.copy(node = node, opacity = 255)), 1)
            val output = ByteArrayOutputStream()
            assertFailsWith<ProjectFormatException> {
                writePsd(output, limits, doc, { _, _ -> error("read") }, { error("render") },
                    readMask = { _, _ -> error("read mask") })
            }
            assertEquals(0, output.size())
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
