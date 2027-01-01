// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject

class RevpTileWriterTest {
    private val path = Files.createTempFile("tile-copy", ".revp")
    private val limits = RasterLimits(8192, 1_048_576, 8, 3_145_728, 128)
    private val codec = ProjectArchiveCodec(limits, JdkProjectXml)
    private val paper = RasterLayer("Paper", true, 255, locked = true, alphaLocked = true, isBackground = true)
    private val paint = RasterLayer("Paint", true, 255)
    private val doc = RasterDocument(66, 5, listOf(paper, paint), 1)
    private val backdrop = 0xffabc123.toInt()
    private val color = 0x71345678
    private val metadata = RasterMetadata(dpi = 350, createdTime = 123456789)

    @AfterTest fun cleanup() {
        Files.deleteIfExists(path)
    }

    private fun write(
        target: RasterDocument,
        selections: ByteArray? = null,
        read: (Int, Boolean, IntArray) -> Unit = { index, _, buffer ->
            buffer.fill(if (target.layers[index].isBackground) backdrop else color)
        },
    ) {
        val pixels = IntArray(target.width * target.height)
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            codec.writeRevpTiles(
                zip, target, metadata, pixels, { index, mask -> read(index, mask, pixels) },
                { error("Unexpected ink") }, { checkNotNull(selections) }, { error("Unexpected pattern") },
            )
        }
    }

    private fun ZipFile.import(): RasterTransfer {
        val contents = codec.readRevpImport(this)
        assertFalse(contents.project.editable)
        assertEquals(metadata.dpi, contents.project.metadata.dpi)
        assertNull(contents.timeline)
        assertFailsWith<ProjectFormatException> { codec.readRevpProject(this) }
        return assertNotNull(contents.tiles).read()
    }

    @Test fun `v2 metadata and native BGRA fields keep one empty paper device and zero dimension guards`() {
        write(doc)
        codec.openRevp(path.toFile()).use { zip ->
            val meta = JSONObject(zip.readEntry("meta.json").decodeToString())
            assertEquals(2, meta.getInt("version"))
            assertTrue(meta.getBoolean("infiniteCanvas"))
            assertEquals(0, meta.getInt("width"))
            assertEquals(0, meta.getInt("height"))
            assertEquals(66, meta.getInt("canvasWidth"))
            assertEquals(5, meta.getInt("canvasHeight"))
            assertEquals(backdrop.toUInt().toLong(), meta.getLong("backgroundArgb"))
            assertTrue(zip.readEntry("layers.xml").decodeToString().contains("raster=\"tiles-v1\""))
            assertNull(zip.getEntry("layer_001.png"))
            val header = byteArrayOf(82, 86, 84, 49, 4, 0, 0, 0, 0, 0)
            assertContentEquals(header, zip.readEntry("layer_000.tiles"))
            val bytes = zip.readEntry("layer_001.tiles")
            assertContentEquals(header, bytes.copyOf(10))
            assertContentEquals(byteArrayOf(0x78, 0x56, 0x34, 0x71), bytes.copyOfRange(18, 22))
            val offset = 10 + 8 + 64 * 64 * 4
            val raw = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(64, raw.getInt(offset))
            assertEquals(0, raw.getInt(offset + 4))
            assertEquals(color, raw.getInt(offset + 12))
            assertEquals(0, raw.getInt(offset + 16))
            val result = zip.import()
            assertEquals(doc, result.document)
            assertTrue(result.pixels.first().all { it == backdrop })
            assertTrue(result.pixels.last().all { it == color })
        }
    }

    @Test fun `the sixty fifth nonempty tile opens a part but a blank trailing tile does not`() {
        val page = doc.copy(width = 64 * 65, height = 2, layers = listOf(paint), active = 0)
        for (extra in listOf(false, true)) {
            val pixels = IntArray(page.width * page.height)
            for (i in 0 until if (extra) 65 else 64) pixels[page.width + i * 64] = color
            write(page) { _, _, dest -> pixels.copyInto(dest) }
            codec.openRevp(path.toFile()).use { zip ->
                assertEquals(if (extra) 1 else 0, zip.readEntry("layer_001.tiles")[5].toInt())
                assertEquals(extra, zip.getEntry("layer_001.tiles.1") != null)
                val result = zip.import()
                assertEquals(1, result.document.active)
                assertFalse(result.document.layers.first().visible)
                assertTrue(result.pixels.first().all { it == 0 })
                assertContentEquals(pixels, result.pixels[1])
            }
        }
    }

    @Test fun `groups use physical rows and masks retain their true exterior and raw eight bit coverage`() {
        val area = doc.width * doc.height
        val selection = ByteArray(area) { (it * 71).toByte() }
        for (black in listOf(false, true)) {
            val mask = IntArray(area) { if (black) -1 else 0xff000000.toInt() }
            mask[area - 1] = 0xff858585.toInt()
            val copy = doc.copy(
                layers = listOf(
                    paper,
                    paint.copy(node = LayerNode(depth = 1)),
                    RasterLayer("Folder", true, 255, node = LayerNode(
                        LayerKind.Group, maskEnabled = false, maskName = "Fade", maskOpacity = 76,
                        maskSelected = true, maskDefaultBlack = black,
                    )),
                ),
                active = 2, selections = listOf(RasterSelection("saved", "Edge")),
            )
            write(copy, selection) { index, coverage, dest ->
                if (coverage) mask.copyInto(dest) else dest.fill(if (index == 0) backdrop else color)
            }
            codec.openRevp(path.toFile()).use { zip ->
                assertNull(zip.getEntry("layer_001.tiles"))
                val data = zip.readEntry("layer_002.tiles")
                assertEquals(1, data[4].toInt())
                assertEquals(if (black) 0 else 255, data[6].toInt() and 255)
                assertEquals(data[6], data.last())
                assertNotNull(zip.getEntry("layer_003.tiles"))
                assertNotNull(zip.getEntry("selections/selection_000.tiles"))
                val restored = zip.import()
                assertEquals(copy, restored.document)
                assertContentEquals(mask, restored.masks?.get(2))
                assertContentEquals(selection, restored.selectionMasks.single())
            }
        }
    }

    @Test fun `nonuniform legacy paper remains a separate layer and never becomes the global color`() {
        write(doc) { index, _, dest ->
            dest.fill(if (index == 0) backdrop else color)
            if (index == 0) dest[dest.lastIndex] = color
        }
        codec.openRevp(path.toFile()).use { zip ->
            val restored = zip.import()
            assertEquals(3, restored.document.layers.size)
            assertFalse(restored.document.layers[0].visible)
            assertFalse(restored.document.layers[1].isBackground)
            assertEquals(backdrop, restored.pixels[1][0])
            assertEquals(color, restored.pixels[1].last())
            assertEquals(2, restored.document.active)
        }
    }

    @Test fun `reject local selections references clones and masks with unrepresentable color`() {
        val local = doc.copy(selections = listOf(RasterSelection("abc", "Edge", 1)))
        val reference = doc.copy(layers = listOf(paper, paint.copy(isReference = true)))
        val clone = doc.copy(layers = doc.layers + paint.copy(node = LayerNode(LayerKind.Clone, argument = 1)))
        val mask = doc.copy(layers = listOf(paper, paint.copy(node = LayerNode(maskEnabled = true))))
        for (input in listOf(local, reference, clone, mask)) {
            assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> { write(input) }.issue)
        }
    }
}
