// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.core.importPatternGenerator
import com.reverie.paint.document.JdkProjectXml
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerBlend
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.document.LayerNode
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.Point2D
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.readEntry
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject
import org.w3c.dom.Element

class DocumentFilesTest {
    private val directory = Files.createTempDirectory("reverie-工作稿🪷").toFile()

    @AfterTest
    fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    @Test
    fun `a mapped drive can read a known project without enumerating parent directories`() {
        val file = directory.resolve("drawing.revp").apply { writeText("first") }
        val version = FileVersion.observe(file)
        val failure = FileSystemException(file.path, null, "No more files")
        assertEquals(file.toPath(), version.projectReadPath { throw failure })
        file.writeText("modified")
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            version.projectReadPath { throw failure }
        }.issue)
        for (target in listOf(directory, directory.resolve("missing.revp"))) {
            val candidate = FileVersion.observe(target)
            assertEquals(failure, assertFailsWith<FileSystemException> {
                candidate.projectReadPath { throw failure }
            })
        }
    }

    @Test
    fun `a replacement with the same timestamp and size cannot use the mapped drive fallback`() {
        val file = directory.resolve("drawing.revp").apply { writeText("first") }
        val version = FileVersion.observe(file)
        val replacement = directory.resolve("incoming.revp").apply { writeText("other") }
        Files.setLastModifiedTime(replacement.toPath(), checkNotNull(version.modifiedTime))
        Files.move(replacement.toPath(), file.toPath(), REPLACE_EXISTING)
        val current = FileVersion.observe(file)
        assertEquals(version.modifiedTime, current.modifiedTime)
        assertEquals(version.sizeBytes, current.sizeBytes)
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            version.projectReadPath { throw FileSystemException(it.toString()) }
        }.issue)
    }

    @Test
    fun `a project link must always resolve its target before decoding`() {
        val file = directory.resolve("source.revp").apply { writeText("first") }
        val link = directory.resolve("link.revp")
        createTestSymbolicLink(link, file)
        val version = FileVersion.observe(link)
        assertEquals(file.toPath().toRealPath(), version.projectReadPath())
        assertFailsWith<FileSystemException> {
            version.projectReadPath { throw FileSystemException(it.toString()) }
        }
    }

    @Test
    fun `ORA stores the full pattern beyond canvas bounds and rejects conflicting projections`() {
        val tile = intArrayOf(-1, 0, 0x80ff0000.toInt(), -2, -3, -4)
        importPatternGenerator(2, 1)
        assertTrue(Core.setFillLayerPattern(1, 3, 2, tile))
        val file = directory.resolve("repeat.ora")
        DocumentFiles.save(file)
        val entries = ZipFile(file).use { zip ->
            zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
        }
        val path = "data/pattern1.png"
        val projection = "data/layer1.png"
        assertTrue(Core.newDocument(4, 4))
        assertTrue(DocumentFiles.open(file))
        assertContentEquals(tile, Core.fillLayerPattern(1))
        assertContentEquals(tile.copyOf(2), readPixels(1))
        assertTrue(Core.resizeCanvas(7, 3, 0, 0))
        assertContentEquals(IntArray(21) { tile[it / 7 % 2 * 3 + it % 7 % 3] }, readPixels(1))
        val damaged = directory.resolve("conflict.ora")
        for (archive in listOf(
            entries - path, entries + (path to png(2, 1, -1)), entries + (path to png(3, 2, -1)),
            entries + (projection to png(2, 1, 0)), entries + (path to byteArrayOf(0)),
        )) {
            damaged.archive(*archive.toList().toTypedArray())
            assertReject(damaged)
            assertContentEquals(tile, Core.fillLayerPattern(1))
        }
        val copy = directory.resolve("expanded.revp")
        DocumentFiles.save(copy)
        assertTrue(DocumentFiles.open(copy))
        assertContentEquals(tile, Core.fillLayerPattern(1))
        assertContentEquals(IntArray(21) { tile[it / 7 % 2 * 3 + it % 7 % 3] }, readPixels(1))
        assertTrue(Core.editNode(1, NodeAction.SetFill, -1))
        DocumentFiles.save(file)
        assertTrue(DocumentFiles.open(file))
        assertEquals(LayerKind.Fill, Core.info().layers[1].node.kind)
        assertTrue(readPixels(1).all { it == -1 })
        ZipFile(file).use { assertEquals(null, it.getEntry(path)) }
    }

    @Test
    fun `REVP generator retains the complete tile and validates its raster backup before overwrite`() {
        val tile = intArrayOf(-1, 0, 0x80ff0000.toInt(), -2, -3, -4)
        importPatternGenerator(2, 1)
        assertTrue(Core.setFillLayerPattern(1, 3, 2, tile))
        val file = directory.resolve("small.revp")
        DocumentFiles.save(file)
        val entries = ZipFile(file).use { zip ->
            zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
        }
        assertFalse(entries.keys.any { it.startsWith("data/") })
        val generator = JdkProjectXml.read(entries.getValue("layers.xml"), "layers").nodes("generatorlayer").single()
        assertEquals("layer_002.png", generator.getAttribute("filename"))
        val encoded = generator.getAttribute("pattern_png")
        val decoded = ImageIO.read(Base64.getDecoder().decode(encoded).inputStream())
        assertContentEquals(tile, decoded.getRGB(0, 0, 3, 2, null, 0, 3))
        assertTrue(Core.newDocument(5, 5))
        assertTrue(DocumentFiles.open(file))
        assertContentEquals(tile, Core.fillLayerPattern(1))
        assertContentEquals(tile.copyOf(2), readPixels(1))
        val damaged = directory.resolve("inconsistent.revp")
        val xml = entries.getValue("layers.xml").decodeToString()
        val different = Base64.getEncoder().encodeToString(png(3, 2, -1))
        for (archive in listOf(
            entries - "layer_002.png",
            entries + ("layer_002.png" to png(2, 1, 0)),
            entries + ("layers.xml" to xml.replace(encoded, different).encodeToByteArray()),
            entries + ("data/pattern1.png" to png(3, 2, -1)),
        )) {
            damaged.archive(*archive.toList().toTypedArray())
            assertReject(damaged)
            assertContentEquals(tile, Core.fillLayerPattern(1))
        }
        assertTrue(Core.resizeCanvas(7, 3, 0, 0))
        DocumentFiles.save(file)
        assertTrue(DocumentFiles.open(file))
        assertContentEquals(IntArray(21) { tile[it / 7 % 2 * 3 + it % 7 % 3] }, readPixels(1))
    }

    @Test
    fun `Android RGB generator imports as a copy and keeps the real paper index`() {
        val file = directory.resolve("Android.revp")
        val image = BufferedImage(3, 1, BufferedImage.TYPE_INT_RGB)
        val tile = intArrayOf(-1, -2, -3)
        image.setRGB(0, 0, 3, 1, tile, 0, 3)
        val bytes = ByteArrayOutputStream().apply { ImageIO.write(image, "png", this) }.toByteArray()
        val tree = """
            <layers>
              <paintlayer filename="layer_000.png" background="1" locked="1" alpha_locked="1" name="纸"/>
              <generatorlayer filename="layer_001.png" name="墨" opacity="128" compositeop="normal"
                  color_argb="4294967295" pattern_png="${Base64.getEncoder().encodeToString(bytes)}"/>
            </layers>
        """.trimIndent()
        val meta = JSONObject(androidMeta)
        meta.getJSONArray("layers").getJSONObject(1).put("nodeType", 2)
        val full = BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB).apply {
            for (y in 0..1) setRGB(0, y, 2, 1, tile, 0, 2)
        }
        file.archive(
            "meta.json" to meta.toString().toByteArray(), "layers.xml" to tree.toByteArray(),
            "layer_000.png" to png(2, 2, -1),
            "layer_001.png" to ByteArrayOutputStream().apply { ImageIO.write(full, "png", this) }.toByteArray(),
        )
        assertFalse(DocumentFiles.open(file))
        assertContentEquals(tile, Core.fillLayerPattern(1))
        assertSaveProtected(file)
        val copy = directory.resolve("desktop.revp")
        DocumentFiles.save(copy)
        assertTrue(DocumentFiles.open(copy))
        assertContentEquals(tile, Core.fillLayerPattern(1))
        assertEquals(2, Core.info().layers.size)
        assertEquals(128, Core.info().layers[1].opacity)
    }

    @Test fun androidSolidGeneratorsKeepUniformCoverageAcrossExpansionAndFormatChanges() {
        val source = directory.resolve("generator.revp")
        fun create(color: Int, projection: ByteArray) {
            val tree = """
                <layers>
                  <paintlayer filename="layer_000.png" name="纸" background="1" locked="1" alpha_locked="1"/>
                  <generatorlayer filename="layer_001.png" name="墨" opacity="128" color_argb="${color.toUInt()}"/>
                </layers>
            """.trimIndent()
            val meta = JSONObject(androidMeta)
            meta.getJSONArray("layers").getJSONObject(1).put("nodeType", 2)
            source.archive(
                "meta.json" to meta.toString().encodeToByteArray(), "layers.xml" to tree.encodeToByteArray(),
                "layer_000.png" to png(2, 2, -1), "layer_001.png" to projection,
            )
        }
        for (color in listOf(0x80ff0066.toInt(), 0xff00ff00.toInt(), 0x00abcdef)) {
            create(color, if (color ushr 24 == 0) png(1, 1, 0) else png(2, 2, color))
            assertFalse(DocumentFiles.open(source))
            assertSaveProtected(source)
            assertEquals(color, Core.info().layers[1].node.generatorColor)
            assertEquals(128, Core.info().layers[1].opacity)
            assertTrue(Core.resizeCanvas(7, 5, 2, 1))
            assertContentEquals(IntArray(35) { color }, readPixels(1))
            for (extension in listOf("revp", "ora", "revp")) {
                val copy = directory.resolve("solid-${color.toUInt()}.$extension")
                DocumentFiles.save(copy)
                assertTrue(Core.newDocument(1, 1))
                assertTrue(DocumentFiles.open(copy))
                assertEquals(color, Core.info().layers[1].node.generatorColor)
                assertContentEquals(intArrayOf(color), Core.fillLayerPattern(1))
                assertContentEquals(IntArray(35) { color }, readPixels(1))
                if (extension == "revp") {
                    val xml = copy.revpManifest().second
                    assertTrue("generatorlayer" in xml && "color_argb=\"${color.toUInt()}\"" in xml)
                    assertFalse("pattern_png" in xml)
                }
            }
        }
        create(-1, png(2, 2, 0xffeeeeee.toInt()))
        assertReject(source)
        create(-1, png(1, 1, 0))
        assertReject(source)
    }

    @Test
    fun `large inline patterns survive gallery lookup reopening and another save without clipping the tile`() {
        importPatternGenerator(2, 1)
        val file = directory.resolve("prior.revp")
        DocumentFiles.save(file)
        val random = kotlin.random.Random(42)
        val edge = 1280
        val tile = IntArray(edge * edge) { random.nextInt() or 0xff000000.toInt() }
        assertTrue(Core.setFillLayerPattern(1, edge, edge, tile))
        repeat(2) {
            DocumentFiles.save(file)
            ZipFile(file).use { zip -> assertTrue(zip.getEntry("layers.xml").compressedSize > 4 * 1024 * 1024) }
            assertTrue(readRecentPreview(file)?.image != null)
            assertEquals(2, readRecentPreview(file, metadataOnly = true)?.width)
            assertTrue(Core.newDocument(1, 1))
            assertTrue(DocumentFiles.open(file))
            assertContentEquals(tile, Core.fillLayerPattern(1))
            assertContentEquals(tile.copyOf(2), readPixels(1))
        }

        // A painted fill has no inline source. Only its two visible pixels need to fit in REVP.
        assertTrue(Core.editNode(1, NodeAction.SetFill, -1))
        assertTrue(Core.setFillLayerPattern(1, edge, edge, tile))
        val cropped = directory.resolve("cropped.revp")
        DocumentFiles.save(cropped)
        assertTrue(DocumentFiles.open(cropped))
        assertNull(Core.fillLayerPattern(1))
        assertContentEquals(tile.copyOf(2), readPixels(1))
    }

    @Test
    fun `solid fill canvas margins agree before and after reopening either format`() {
        val blue = 0xff0000ff.toInt()
        for (extension in listOf(null, "ora", "revp")) {
            assertTrue(Core.newDocument(3, 2, 0))
            assertTrue(Core.editNode(0, NodeAction.AddFill, blue, "Solid"))
            if (extension != null) {
                val file = directory.resolve("solid.$extension")
                DocumentFiles.save(file)
                assertTrue(DocumentFiles.open(file))
            }
            val original = Core.info()
            assertTrue(Core.resizeCanvas(5, 4, 1, 1))
            assertContentEquals(IntArray(20) { if (it / 5 in 1..2 && it % 5 in 1..3) blue else 0 }, readPixels(1))
            assertEquals(LayerKind.PaintedFill, Core.info().layers[1].node.kind)
            assertTrue(Core.undo())
            assertEquals(original.copy(redoCount = 1), Core.info())
            assertTrue(Core.resizeCanvas(3, 2, -1, 0))
            assertContentEquals(intArrayOf(blue, blue, 0, blue, blue, 0), readPixels(1))
        }
    }

    @Test
    fun `tiled fills save only painted pixels and stay editable after reopening ORA and REVP`() {
        val blue = 0xff0000ff.toInt()
        val tile = intArrayOf(-1, 0, 0x80ff0000.toInt(), 0, -1, 0xff00ff00.toInt())
        val tiled = IntArray(21) { tile[it / 7 % 2 * 3 + it % 7 % 3] }
        for (extension in listOf("ora", "revp")) {
            assertTrue(Core.newDocument(7, 3, 0))
            assertTrue(Core.editNode(0, NodeAction.AddFill, blue, "Tiles"))
            assertTrue(Core.setFillLayerPattern(1, 3, 2, tile))
            val file = directory.resolve("tiled.$extension")
            fun roundTrip(expected: IntArray) {
                DocumentFiles.save(file)
                ZipFile(file).use { zip ->
                    assertNull(zip.getEntry("data/pattern1.png"))
                    if (extension == "revp") {
                        val tree = JdkProjectXml.read(zip.readEntry("layers.xml"), "layers")
                        assertTrue(tree.nodes("generatorlayer").isEmpty())
                        val layer = tree.nodes("paintlayer").single { it.getAttribute("name") == "Tiles" }
                        assertEquals("1", layer.getAttribute("is_fill"))
                        assertEquals(blue.toUInt().toString(), layer.getAttribute("fill_color"))
                    }
                }
                assertTrue(Core.newDocument(1, 1))
                assertTrue(DocumentFiles.open(file))
                assertEquals(LayerNode(LayerKind.PaintedFill, argument = blue), Core.info().layers[1].node)
                assertNull(Core.fillLayerPattern(1))
                assertContentEquals(expected, readPixels(1))
            }
            roundTrip(tiled)
            assertTrue(Core.beginStroke(3.5f, 1.5f, 1f, blue, 3f, Core.ROUND))
            assertTrue(Core.endStroke())
            val painted = readPixels(1)
            assertEquals(blue, painted[10])
            assertEquals(tiled[7], painted[7])
            roundTrip(painted)
            assertTrue(Core.resizeCanvas(10, 5, 0, 0))
            val expanded = IntArray(50) { if (it / 10 < 3 && it % 10 < 7) painted[it / 10 * 7 + it % 10] else 0 }
            assertContentEquals(expanded, readPixels(1))
        }
    }

    @Test
    fun `paint fills retain filtered pixels separately from the remembered color in ORA and REVP`() {
        val red = 0xffff0000.toInt()
        for (extension in listOf("ora", "revp")) {
            assertTrue(Core.newDocument(4, 2, 0))
            assertTrue(Core.editNode(0, NodeAction.AddFill, red, "Wash"))
            assertTrue(Core.editNode(1, NodeAction.AddAdjustment, LayerAdjustment.Invert.encode(), "Invert"))
            assertTrue(Core.editNode(2, NodeAction.Rasterize))
            assertTrue(Core.setLayerAlphaLocked(1, true))
            val path = directory.resolve("filtered.$extension")
            repeat(2) {
                DocumentFiles.save(path)
                assertTrue(Core.newDocument(5, 5))
                assertTrue(DocumentFiles.open(path))
                val layer = Core.info().layers[1]
                assertTrue(layer.alphaLocked)
                assertFalse(layer.locked)
                assertFalse(Core.clearLayerAt(1))
                val node = layer.node
                assertEquals(LayerKind.PaintedFill, node.kind)
                assertEquals(red, node.argument)
                assertTrue(readPixels(1).all { it == 0xff00ffff.toInt() })
            }
            assertTrue(Core.setLayerAlphaLocked(1, false))
            assertTrue(Core.editNode(1, NodeAction.SetFill, red))
            assertTrue(readPixels(1).all { it == red })
            assertTrue(Core.undo())
            assertTrue(readPixels(1).all { it == 0xff00ffff.toInt() })
        }
    }

    @Test
    fun `masked fills retain separate paint and coverage across ORA and REVP until the mask is applied`() {
        val red = 0xffff0000.toInt()
        val blue = 0xff0000ff.toInt()
        val mask = intArrayOf(0xff000000.toInt(), 0xff808080.toInt())
        val revp = directory.resolve("existing.revp")
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.fill(0, 0, blue))
        DocumentFiles.save(revp)
        for (kind in listOf(LayerKind.Fill, LayerKind.PaintedFill)) {
            val node = LayerNode(
                kind, argument = red, maskEnabled = kind == LayerKind.Fill, maskName = "遮罩 & glow",
                maskLocked = true, maskDefaultBlack = true, maskOpacity = 137,
            )
            val layer = LayerInfo(0, "Wash", true, 255, node = node, colorLabel = 4)
            val raw = if (kind == LayerKind.Fill) intArrayOf(red, red) else intArrayOf(blue, blue)
            val payload = if (kind == LayerKind.Fill) intArrayOf() else raw
            assertTrue(Core.replaceDocument(2, 1, listOf(layer), arrayOf(payload), 0, arrayOf(mask)))
            val projection = IntArray(2).also { assertTrue(Core.render(it)) }
            val file = directory.resolve("$kind.ora")
            for (selectMask in listOf(false, true)) {
                if (selectMask) assertTrue(Core.editNode(0, NodeAction.SelectMask))
                DocumentFiles.save(file)
                assertTrue(Core.newDocument(1, 1))
                assertTrue(DocumentFiles.open(file))
                val reopened = Core.info().layers.single()
                assertEquals(node.copy(maskSelected = selectMask), reopened.node)
                assertEquals(layer.colorLabel, reopened.colorLabel)
                assertContentEquals(raw, readPixels(0))
                assertContentEquals(mask, IntArray(2).also { assertTrue(Core.readLayer(0, it, mask = true)) })
                assertContentEquals(projection, IntArray(2).also { assertTrue(Core.render(it)) })
            }
            DocumentFiles.save(revp)
            assertTrue(Core.newDocument(1, 1))
            assertTrue(DocumentFiles.open(revp))
            val saved = Core.info().layers.single()
            // Android persists a tagged paint layer even when a solid fill has no brush marks yet.
            assertEquals(node.copy(kind = LayerKind.PaintedFill, maskSelected = true), saved.node)
            assertEquals(layer.colorLabel, saved.colorLabel)
            assertContentEquals(raw, readPixels(0))
            assertContentEquals(mask, IntArray(2).also { assertTrue(Core.readLayer(0, it, mask = true)) })
            assertContentEquals(projection, IntArray(2).also { assertTrue(Core.render(it)) })
            val native = ZipFile(revp).use { zip ->
                zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
            }
            val unsafe = directory.resolve("foreign-mask.revp")
            val path = "layer_002.png"
            unsafe.archive(*(native - path).toList().toTypedArray())
            assertReject(unsafe)
            // Even full-size RGBA with desktop metadata needs a copy if normalization loses samples.
            unsafe.archive(*(native + (path to png(2, 1, red))).toList().toTypedArray())
            assertSaveProtected(unsafe)
            assertFalse(DocumentFiles.open(unsafe))
            val normalized = IntArray(2).also { assertTrue(Core.readLayer(0, it, mask = true)) }
            assertContentEquals(IntArray(2) { 0xff4d4d4d.toInt() }, normalized)
            assertSaveProtected(unsafe)
            // An Android sentinel in an otherwise desktop-shaped archive can be imported only as a copy.
            unsafe.archive(*(native + (path to png(1, 1, 0))).toList().toTypedArray())
            assertSaveProtected(unsafe)
            assertFalse(DocumentFiles.open(unsafe))
            assertContentEquals(intArrayOf(-1, -1), IntArray(2).also { assertTrue(Core.readLayer(0, it, mask = true)) })
            assertTrue(DocumentFiles.open(revp))
            val entries = ZipFile(file).use { zip ->
                zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
            }
            val damaged = directory.resolve("missing-mask.ora")
            damaged.archive(*(entries - "data/mask0.png").toList().toTypedArray())
            assertReject(damaged)

            assertTrue(Core.editNode(0, NodeAction.LockMask, 0))
            assertTrue(Core.editNode(0, NodeAction.EnableMask, 1))
            assertTrue(Core.editNode(0, NodeAction.SetMaskOpacity, 255))
            assertTrue(Core.editNode(0, NodeAction.ApplyMask))
            val applied = intArrayOf(0, (raw[1] and 0xffffff) or 0x80000000.toInt())
            assertContentEquals(applied, readPixels(0))
            for (target in listOf(file, revp)) {
                DocumentFiles.save(target)
                assertTrue(Core.newDocument(1, 1))
                assertTrue(DocumentFiles.open(target))
                assertEquals(LayerNode(LayerKind.PaintedFill, argument = red), Core.info().layers.single().node)
                assertContentEquals(applied, readPixels(0))
            }
        }
    }

    @Test
    fun `ORA keeps hidden paint intact and refuses missing conflicting or truncated masks`() {
        val paper = intArrayOf(-1, 0xff224466.toInt())
        val mask = intArrayOf(0xff000000.toInt(), 0xff808080.toInt())
        val layer = LayerInfo(0, "Masked", true, 255, node = LayerNode(maskEnabled = true))
        assertTrue(Core.replaceDocument(2, 1, listOf(layer), arrayOf(paper), 0, arrayOf(mask)))
        assertEquals(0, Core.pick(0, 0))
        assertEquals(0x80224466.toInt(), Core.pick(1, 0))
        val file = File(directory, "paired.ora")
        assertTrue(Core.editNode(0, NodeAction.SelectMask))
        for (enabled in listOf(true, false)) {
            assertTrue(Core.editNode(0, NodeAction.EnableMask, if (enabled) 1 else 0))
            DocumentFiles.save(file)
            assertTrue(Core.newDocument(1, 1))
            assertTrue(DocumentFiles.open(file))
            val node = Core.info().layers.single().node
            assertEquals(enabled, node.maskEnabled)
            assertTrue(node.maskSelected)
            assertContentEquals(paper, readPixels(0))
            assertContentEquals(mask, IntArray(2).also { assertTrue(Core.readLayer(0, it, mask = true)) })
            assertEquals(if (enabled) 0 else -1, Core.pick(0, 0))
        }
        val revp = File(directory, "paired.revp")
        val psd = File(directory, "paired.psd")
        // The white default is independent from the non-white PNG samples in the original ORA.
        assertTrue(DocumentFiles.saveProjectWithReport(revp, null).maskDefaults)
        assertTrue(Core.newDocument(1, 1))
        assertTrue(DocumentFiles.open(revp))
        assertFalse(Core.info().layers.single().node.maskDefaultBlack)
        assertContentEquals(mask, IntArray(2).also { assertTrue(Core.readLayer(0, it, mask = true)) })
        DocumentFiles.export(psd)
        assertFalse(DocumentFiles.open(psd))
        val restored = Core.info().layers.single().node
        assertFalse(restored.maskDefaultBlack)
        assertEquals(false, restored.maskEnabled)
        assertContentEquals(mask, IntArray(2).also { assertTrue(Core.readLayer(0, it, mask = true)) })
        assertTrue(Core.editNode(0, NodeAction.SelectMask))
        val entries = ZipFile(file).use { zip ->
            zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
        }
        val path = "data/mask0.png"
        val xml = entries.getValue("stack.xml").decodeToString()
        assertTrue(path in xml)
        val damaged = File(directory, "broken.ora")
        for (archive in listOf(
            entries - path, entries + (path to png(1, 1, -1)), entries + (path to byteArrayOf(0)),
            entries + ("stack.xml" to xml.replace(path, "data/layer0.png").encodeToByteArray()) - path,
        )) {
            damaged.archive(*archive.toList().toTypedArray())
            assertReject(damaged)
        }
        assertTrue(Core.editNode(0, NodeAction.RemoveMask))
        assertContentEquals(paper, readPixels(0))
    }

    @Test
    fun `alpha relationships keep original pixels through ORA and REVP and reject lossy PSD export`() {
        val layers = LayerAlpha.entries.map {
            LayerInfo(0, it.name, true, 255, node = LayerNode(alpha = it))
        }
        val pixels = arrayOf(intArrayOf(-1, 0), intArrayOf(-2, -2), intArrayOf(-3, -3))
        assertTrue(Core.replaceDocument(2, 1, layers, pixels, 1))
        for (ext in DocumentFiles.projectExtensions) {
            val file = File(directory, "alpha.$ext")
            DocumentFiles.save(file)
            assertTrue(Core.newDocument(1, 1))
            assertTrue(DocumentFiles.open(file))
            assertEquals(layers, Core.info().layers.map { it.copy(id = 0) })
            assertContentEquals(pixels[1], readPixels(1))
            assertEquals(-3, Core.pick(0, 0))
            assertEquals(0, Core.pick(1, 0))
            DocumentFiles.save(file)
        }
        val psd = File(directory, "alpha.psd")
        assertFailsWith<IOException> { DocumentFiles.export(psd) }
        assertFalse(psd.exists())
        val source = File(directory, "alpha.revp")
        val (meta, xml) = source.revpManifest()
        val changed = File(directory, "changed.revp")
        changed.rewriteRevp(source, meta, xml.replace("clipped=\"1\"", "clipped=\"0\""))
        assertReject(changed)
    }

    @Test
    fun `legacy Android clipped flag represented alpha inheritance until a separate field was added`() {
        val input = File(directory, "alpha.revp")
        for (legacy in listOf(true, false)) {
            val flags = if (legacy) "\"clipped\":true" else "\"clipped\":true,\"alphaInherited\":false"
            val normal = "\"opacity\":0.5"
            val meta = androidMeta.replace(normal, "$normal,$flags")
            input.archive(
                "meta.json" to meta.toByteArray(),
                "layer_000.png" to png(2, 2, -1), "layer_001.png" to png(2, 2, -2),
            )
            assertFalse(DocumentFiles.open(input))
            val expected = if (legacy) LayerAlpha.Inherit else LayerAlpha.Clip
            assertEquals(expected, Core.info().layers.last().node.alpha)
            assertSaveProtected(input)
        }
    }

    @Test
    fun `colored paper stays protected and editable after ORA and REVP saves`() {
        val color = 0xff375691.toInt()
        for (extension in listOf("ora", "revp")) {
            val file = File(directory, "paper.$extension")
            assertTrue(Core.newDocument(5, 3))
            assertTrue(Core.selectLayer(0))
            assertTrue(Core.editNode(0, NodeAction.SetBackground, color))
            for (visible in listOf(true, false)) {
                assertTrue(Core.setLayerVisible(0, visible))
                DocumentFiles.save(file)
                assertTrue(Core.newDocument(1, 1, 0))
                assertTrue(DocumentFiles.open(file))
                val info = Core.info()
                assertEquals(2, info.layers.size)
                assertEquals(0, info.active)
                val paper = info.layers.first()
                assertTrue(paper.isBackground && paper.locked)
                assertEquals(LayerNode(), paper.node)
                assertEquals(visible, paper.visible)
                assertEquals(color, info.backgroundColor)
                assertContentEquals(IntArray(15) { color }, readPixels(0))
                assertEquals(if (visible) color else 0, Core.pick(0, 0))
            }
            assertTrue(Core.editNode(0, NodeAction.SetBackground, -1))
            assertTrue(Core.undo())
            assertEquals(color, Core.info().backgroundColor)
        }
    }

    @Test
    fun `REVP accepts the older difference label and protects an altered reserved background`() {
        val input = File(directory, "安卓.revp")
        val normal = "\"opacity\":0.5"
        val meta = androidMeta.replace(normal, "$normal,\"blendMode\":\"difference\",\"alphaLocked\":true")
        input.archive(
            "meta.json" to meta.toByteArray(),
            "layer_000.png" to png(2, 2, -1),
            "layer_001.png" to png(2, 2, -2),
        )
        assertFalse(DocumentFiles.open(input))
        val layer = Core.info().layers.last()
        assertEquals("diff", layer.blendMode)
        assertTrue(layer.alphaLocked)
        val copy = File(directory, "desktop.revp")
        DocumentFiles.save(copy)
        val changed = ZipFile(copy).use { zip ->
            zip.entries().asSequence().map { entry ->
                val data = if (entry.name == "layer_000.png") png(2, 2, -2) else zip.readEntry(entry.name)
                entry.name to data
            }.toList()
        }
        copy.archive(*changed.toTypedArray())
        assertReject(copy)
    }

    @Test
    fun `Android layer labels survive both project formats and recovery while flat exports leave the labels intact`() {
        val layers = (0..8).map { LayerInfo(0, "Layer $it", true, 255, colorLabel = it) }
        val pixels = Array(layers.size) { index -> intArrayOf(0xff123400.toInt() + index) }
        assertTrue(Core.replaceDocument(1, 1, layers, pixels, 7))
        fun verify(file: File) {
            assertTrue(Core.newDocument(1, 1))
            assertTrue(DocumentFiles.open(file))
            assertEquals(layers, Core.info().layers.map { it.copy(id = 0) })
        }
        val revp = File(directory, "labels.revp")
        val ora = File(directory, "labels.ora")
        for (file in listOf(revp, ora)) {
            DocumentFiles.save(file)
            verify(file)
            DocumentFiles.save(file)
        }
        val (meta, xml) = revp.revpManifest()
        val tree = JdkProjectXml.read(xml.encodeToByteArray(), "layers").nodes("paintlayer")
        for (label in 1..8) {
            assertEquals(label, meta.getJSONArray("layers").getJSONObject(label + 1).getInt("colorLabel"))
            assertEquals(label.toString(), tree[label + 1].getAttribute("color_label"))
        }
        RecoveryStore(directory).use { it.checkpoint() }
        RecoveryStore(directory).use { verify(it.abandoned().single()) }
        val before = Core.info()
        val png = File(directory, "flat.png")
        assertEquals(FileError.EXTENSION, assertFailsWith<FileFailure> { DocumentFiles.save(png) }.issue)
        DocumentFiles.export(png)
        assertEquals(pixels.last()[0], ImageIO.read(png).getRGB(0, 0))
        val psd = File(directory, "labels.psd")
        assertEquals(FileError.PSD_FEATURES, assertFailsWith<FileFailure> { DocumentFiles.export(psd) }.issue)
        assertFalse(psd.exists())
        assertEquals(before, Core.info())
    }

    @Test
    fun `legacy labels import as copies while conflicts prevent both opening and overwriting`() {
        assertTrue(Core.newDocument(2, 2))
        assertTrue(Core.setLayerColorLabel(1, 8))
        val original = File(directory, "new.revp")
        val copy = File(directory, "legacy.revp")
        DocumentFiles.save(original)
        val (meta, xml) = original.revpManifest()
        val item = meta.getJSONArray("layers").getJSONObject(meta.getInt("selectedLayerIndex"))
        assertEquals(8, item.getInt("colorLabel"))
        val xmlOnly = xml.replace("color_label=\"8\"", "colorlabel=\"8\"")
        val jsonOnly = xml.replace("color_label=\"8\"", "")
        for (variant in listOf(jsonOnly, xmlOnly)) {
            if (variant == xmlOnly) item.remove("colorLabel")
            copy.rewriteRevp(original, meta, variant)
            assertFalse(DocumentFiles.open(copy))
            assertEquals(8, Core.info().layers.last().colorLabel)
            assertSaveProtected(copy)
        }
        for (invalid in listOf(0, 9, -1, 1.25, "8")) {
            item.put("colorLabel", invalid)
            copy.rewriteRevp(original, meta, xml)
            assertReject(copy)
        }
        item.remove("colorLabel")
        for (invalid in listOf("9", "-1", "invalid", "1\" colorlabel=\"2")) {
            copy.rewriteRevp(original, meta, xml.replace("color_label=\"8\"", "color_label=\"$invalid\""))
            assertReject(copy)
        }
    }

    @Test
    fun `REVP reuses only a locked opaque white bottom layer and keeps its real index across Android saves`() {
        val white = IntArray(4) { -1 }
        val painted = intArrayOf(-1, -1, -1, -2)
        val ink = intArrayOf(0, -2, -3, 0)
        val background = LayerInfo(0, "背景", true, 255, locked = true, alphaLocked = true)
        val top = LayerInfo(0, "二次创作 🐾", true, 255)
        val android = File(directory, "手机.revp")
        val cases = listOf(
            Triple(background, white, 1),
            Triple(background, painted, 1),
            Triple(background, white, 0),
            Triple(background.copy(visible = false), white, 1),
            Triple(background.copy(locked = false), white, 1),
            Triple(background.copy(alphaLocked = false), white, 1),
            Triple(background.copy(opacity = 199), white, 1),
        )
        for ((i, input) in cases.withIndex()) {
            val (bottom, pixels, active) = input
            val layers = listOf(bottom, top)
            assertTrue(Core.replaceDocument(2, 2, layers, arrayOf(pixels, ink), active))
            val desktop = File(directory, "桌面$i.revp")
            DocumentFiles.save(desktop)
            val (meta, xml) = desktop.revpManifest()
            val offset = if (i == 0) 0 else 1
            assertEquals(2 + offset, meta.getInt("layerCount"))
            assertEquals(active + offset, meta.getInt("selectedLayerIndex"))
            assertEquals(active + offset, meta.getInt("activeLayerIndex"))
            assertEquals(offset != 0, "uuid=" in xml)
            assertTrue(DocumentFiles.open(desktop))
            assertContentEquals(pixels, readPixels(0))
            assertContentEquals(ink, readPixels(1))
            assertEquals(layers, Core.info().layers.map { it.copy(id = 0) })
            if (offset == 0) {
                meta.put("appName", "ReveriePaint").remove("desktopWhiteBackground")
                android.rewriteRevp(desktop, meta, xml)
                assertFalse(DocumentFiles.open(android))
                assertEquals(active, Core.info().active)
                val restored = Core.info().layers.map { it.copy(id = 0) }
                assertEquals(listOf(bottom.copy(isBackground = true), top), restored)
                assertContentEquals(ink, readPixels(1))
                assertSaveProtected(android)
            }
        }
    }

    @Test
    fun `Android resaves keep the marked paper out of the stack even at the layer and width limits`() {
        val layers = List(Core.MAX_LAYERS) { LayerInfo(0, "纸 $it", true, it) }
        val pixels = Array(layers.size) { i -> IntArray(Core.MAX_SIDE) { 0xff000000.toInt() + i } }
        assertTrue(Core.replaceDocument(Core.MAX_SIDE, 1, layers, pixels, layers.lastIndex))
        val copy = File(directory, "桌面.revp")
        val android = File(directory, "安卓.revp")
        repeat(2) {
            DocumentFiles.save(copy)
            val (meta, xml) = copy.revpManifest()
            val tree = JdkProjectXml.read(xml.toByteArray(), "layers").nodes("paintlayer")
            assertEquals(layers.size + 1, tree.size)
            val marker = tree.first().getAttribute("uuid")
            assertTrue(marker.isNotEmpty())
            assertTrue(tree.drop(1).none { node -> node.hasAttribute("uuid") })
            meta.put("appName", "ReveriePaint")
            val paper = meta.getJSONArray("layers").getJSONObject(0)
            paper.put("colorLabel", 0).put("strokeSize", 6)
            val updated = xml.replace("filename=", "color_label=\"0\" filename=")
                .replace("filename=\"layer_001.png\"", "uuid=\"ink-id\" filename=\"layer_001.png\"")
            android.rewriteRevp(copy, meta, updated)
            assertFalse(DocumentFiles.open(android))
            val result = Core.info()
            assertEquals(layers.lastIndex, result.active)
            assertEquals(layers, result.layers.map { layer -> layer.copy(id = 0) })
            assertContentEquals(pixels.last(), readPixels(result.active))
            assertSaveProtected(android)
            // Removing the marker makes the first layer real. Refuse 129 layers instead of silently dropping one.
            android.rewriteRevp(copy, meta, updated.replace("uuid=\"$marker\"", ""))
            assertReject(android)
        }
    }

    @Test
    fun `keep ambiguous Android backgrounds and never discard a changed pixel in the marked layer`() {
        assertTrue(Core.replaceDocument(2, 2, listOf(LayerInfo(0, "绘画", true, 255)), arrayOf(IntArray(4)), 0))
        val copy = File(directory, "桌面.revp")
        val android = File(directory, "安卓.revp")
        DocumentFiles.save(copy)
        val (meta, xml) = copy.revpManifest()
        val marker = JdkProjectXml.read(xml.toByteArray(), "layers").nodes("paintlayer").first().getAttribute("uuid")
        val legacy = xml.replace("uuid=\"$marker\"", "")
        android.rewriteRevp(copy, meta, legacy) // Earlier desktop versions did not yet write UUIDs.
        assertTrue(DocumentFiles.open(android))
        assertEquals(1, Core.info().layers.size)

        meta.put("appName", "ReveriePaint")
        val duplicate = xml.replace("filename=\"layer_001.png\"", "uuid=\"$marker\" filename=\"layer_001.png\"")
        for (tree in listOf(
            legacy, duplicate, xml.replace(marker, "other"), xml.replaceFirst("x=\"0\"", "x=\"3\""),
            xml.replaceFirst("filename=", "color_label=\"1\" filename="),
        )) {
            android.rewriteRevp(copy, meta, tree)
            assertFalse(DocumentFiles.open(android))
            assertEquals(listOf("Background", "绘画"), Core.info().layers.map { it.name })
            assertEquals(1, Core.info().active)
            assertContentEquals(IntArray(4) { -1 }, readPixels(0))
            assertSaveProtected(android)
        }
        val altered = BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB)
        altered.setRGB(0, 0, 2, 2, intArrayOf(-1, -1, -1, -2), 0, 2)
        val encoded = ByteArrayOutputStream().apply { ImageIO.write(altered, "png", this) }.toByteArray()
        android.rewriteRevp(copy, meta, xml, encoded)
        assertReject(android)
        val gray = BufferedImage(2, 2, BufferedImage.TYPE_BYTE_GRAY)
        gray.raster.setSamples(0, 0, 2, 2, 0, intArrayOf(255, 255, 255, 254))
        val grayPng = ByteArrayOutputStream().apply { ImageIO.write(gray, "png", this) }.toByteArray()
        android.rewriteRevp(copy, meta, xml, grayPng)
        assertReject(android)
        meta.put("selectedLayerIndex", 0).put("activeLayerIndex", 0)
        android.rewriteRevp(copy, meta, xml, encoded)
        assertFalse(DocumentFiles.open(android))
        assertEquals(0, Core.info().active)
        assertEquals(2, Core.info().layers.size)
        assertContentEquals(intArrayOf(-1, -1, -1, -2), readPixels(0))
        assertSaveProtected(android)
    }

    @Test
    fun `layer count limits are symmetric even with the Android paper layer`() {
        val layers = List(Core.MAX_LAYERS) { LayerInfo(0, "Layer $it", true, it) }
        val pixels = Array(layers.size) { intArrayOf(it) }
        assertTrue(Core.replaceDocument(1, 1, layers, pixels, layers.lastIndex))
        for (ext in DocumentFiles.projectExtensions) {
            val file = File(directory, "many.$ext")
            DocumentFiles.save(file)
            assertTrue(DocumentFiles.open(file))
            assertEquals(layers, Core.info().layers.map { it.copy(id = 0) })
            assertEquals(layers.lastIndex, Core.info().active)
        }
    }

    @Test
    fun `REVP preserves pixels selections and references across a filter slot`() {
        assertTrue(Core.newDocument(2, 2, 0))
        assertTrue(Core.fill(0, 0, 0xff456789.toInt()))
        val temperature = LayerAdjustment.Temperature.encode(listOf(10, -20))
        assertTrue(Core.editNode(0, NodeAction.AddAdjustment, temperature, "色温"))
        assertTrue(Core.addLayer("Ink"))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(Core.fill(0, 0, -1))
        assertTrue(Core.saveSelection("corner", "角"))
        val mask = Core.storedSelectionMask("corner")
        assertTrue(Core.setReferenceLayer(Core.info().layers[2].id, true))
        val paint = readPixels(0)
        val ink = readPixels(2)
        val before = IntArray(4).also { assertTrue(Core.render(it)) }
        val file = File(directory, "滤镜.revp")
        DocumentFiles.save(file)
        val entries = ZipFile(file).use { zip ->
            zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
        }
        assertEquals(setOf("layer_000.png", "layer_001.png", "layer_003.png"),
            entries.keys.filterTo(mutableSetOf()) { it.startsWith("layer_") })
        val (meta, xml) = file.revpManifest()
        assertEquals(3, meta.getInt("selectedLayerIndex"))
        assertEquals(3, meta.getJSONArray("layers").getJSONObject(2).getInt("nodeType"))
        assertTrue("<adjustmentlayer" in xml)
        assertTrue(Core.newDocument(1, 1))
        assertTrue(DocumentFiles.open(file))
        assertEquals(2, Core.info().active)
        assertTrue(Core.info().layers[2].isReference)
        assertEquals(temperature, Core.info().layers[1].node.argument)
        assertContentEquals(mask, Core.storedSelectionMask("corner"))
        assertContentEquals(paint, readPixels(0))
        assertContentEquals(ink, readPixels(2))
        assertContentEquals(before, IntArray(4).also { assertTrue(Core.render(it)) })
        val corrupt = File(directory, "conflict.revp")
        corrupt.archive(*(entries + ("layer_002.png" to entries.getValue("layer_001.png"))).toList().toTypedArray())
        assertReject(corrupt)
        val invert = LayerAdjustment.Invert.encode()
        assertTrue(Core.editNode(1, NodeAction.SetAdjustment, invert))
        DocumentFiles.save(file)
        assertTrue(DocumentFiles.open(file))
        assertEquals(invert, Core.info().layers[1].node.argument)
        assertEquals(0xffba9876.toInt(), Core.pick(1, 1))
        val ora = File(directory, "copy.ora")
        DocumentFiles.save(ora)
        assertTrue(DocumentFiles.open(ora))
        assertEquals(invert, Core.info().layers[1].node.argument)
        assertContentEquals(ink, readPixels(2))
    }

    @Test
    fun `ORA and REVP round trip editable curves and gradient stop alpha and reject corrupt controls`() {
        val source = 0xff000000.toInt()
        assertTrue(Core.newDocument(3, 1, 0))
        assertTrue(Core.fill(0, 0, source))
        val identity = LayerMapping.Curves()
        val inverse = listOf(Point2D(0f, 255f), Point2D(127f, 44.5f), Point2D(255f, 0f))
        val curves = LayerMapping.Curves(identity.channels.toMutableList().apply { this[0] = inverse })
        val code = curves.filter.encode()
        val initial = Core.info()
        assertFalse(Core.editNode(0, NodeAction.AddAdjustment, code, "Missing"))
        val preview = Core.renderAdjustmentPreview(3, 1, 0, NodeAction.AddAdjustment.code, code, false, curves)
        assertContentEquals(ByteArray(12) { -1 }, preview)
        assertEquals(initial, Core.info())
        assertTrue(Core.editNode(0, NodeAction.AddAdjustment, code, "Map", curves))
        assertEquals(-1, Core.pick(0, 0))
        assertTrue(Core.editNode(1, NodeAction.SetAdjustment, code, mapping = identity))
        assertEquals(source, Core.pick(0, 0))
        assertTrue(Core.undo())
        assertEquals(curves, Core.info().layers[1].node.mapping)
        val transparentRed = 0x80ff0000.toInt()
        val map = LayerMapping.Gradient(
            listOf(GradientColorStop(0f, transparentRed), GradientColorStop(1f, -1)), reverse = true,
        )
        assertFalse(Core.editNode(1, NodeAction.SetAdjustment, code, mapping = map))
        assertTrue(Core.editNode(1, NodeAction.AddAdjustment, map.filter.encode(), "Ramp", map))
        assertEquals(transparentRed, Core.pick(0, 0))
        val revp = File(directory, "maps.revp")
        DocumentFiles.save(revp)
        assertTrue(Core.newDocument(1, 1))
        assertTrue(DocumentFiles.open(revp))
        assertEquals(listOf(null, curves, map), Core.info().layers.map { it.node.mapping })
        assertEquals(transparentRed, Core.pick(1, 0))
        assertTrue(Core.editNode(1, NodeAction.SetAdjustment, code, mapping = identity))
        assertEquals(-1, Core.pick(1, 0))
        assertTrue(Core.undo())
        assertEquals(curves, Core.info().layers[1].node.mapping)
        DocumentFiles.save(revp)
        val file = File(directory, "maps.ora")
        DocumentFiles.save(file)
        assertTrue(Core.newDocument(1, 1))
        assertTrue(DocumentFiles.open(file))
        val layers = Core.info().layers
        assertEquals(listOf(null, curves, map), layers.map { it.node.mapping })
        assertEquals(transparentRed, Core.pick(1, 0))
        assertTrue(Core.editNode(2, NodeAction.SetAdjustment, map.filter.encode(), mapping = map.copy(reverse = false)))
        assertEquals(-1, Core.pick(1, 0))
        assertTrue(Core.undo())
        assertEquals(transparentRed, Core.pick(1, 0))
        val entries = ZipFile(file).use { zip ->
            zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
        }
        val xml = entries.getValue("stack.xml").decodeToString()
        val controls = Regex("reverie:mapping=\"[^\"]*\"")
        assertEquals(2, controls.findAll(xml).count())
        for (replacement in listOf("", "reverie:mapping=\"00000002\"", "reverie:mapping=\"xxxx\"")) {
            val invalid = xml.replaceFirst(controls, replacement)
            file.archive(*(entries + ("stack.xml" to invalid.encodeToByteArray())).toList().toTypedArray())
            assertReject(file)
        }
    }

    @Test
    fun `ORA retains hue, channel, spatial and grain filters with the same projection`() {
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.fill(0, 0, 0xffff4040.toInt()))
        val codes = listOf(
            LayerAdjustment.Hsv.encode(listOf(-100, 18, 32, 50)),
            LayerAdjustment.Hsl.encode(listOf(40, 76, 82, 53)),
            LayerAdjustment.Noise.encode(listOf(21)),
            LayerAdjustment.Luminosity.encode(),
            LayerAdjustment.Lineart.encode(listOf(255, 1)),
            LayerAdjustment.Gaussian.encode(listOf(9)),
            LayerAdjustment.Defocus.encode(listOf(28)),
            LayerAdjustment.Sharpen.encode(listOf(16)),
            LayerAdjustment.Mosaic.encode(listOf(18)),
            LayerAdjustment.Edges.encode(listOf(15, 1)),
            LayerAdjustment.Emboss.encode(listOf(22, 359, 1)),
            LayerAdjustment.Glitch.encode(listOf(13)),
            LayerAdjustment.Bloom.encode(listOf(16, 21, 110)),
            LayerAdjustment.DropShadow.encode(listOf(18, 11, 291, 60)),
            LayerAdjustment.EdgeGlow.encode(listOf(41, 9, 2)),
            LayerAdjustment.ColorToAlpha.encode(listOf(21, 26, 3)),
            LayerAdjustment.MotionBlur.encode(listOf(311, 13)),
            LayerAdjustment.OilPaint.encode(listOf(4)),
            LayerAdjustment.RadialBlur.encode(listOf(40)),
            LayerAdjustment.Halftone.encode(listOf(5)),
            LayerAdjustment.Ripple.encode(listOf(7, 32)),
            LayerAdjustment.Twirl.encode(listOf(-298, 311)),
            LayerAdjustment.SurfaceBlur.encode(listOf(4, 57)),
            LayerAdjustment.Mosaic.encode(listOf(80)),
            LayerAdjustment.Glitch.encode(listOf(50)),
            LayerAdjustment.OilPaint.encode(listOf(8)),
            LayerAdjustment.Defocus.encode(listOf(50)),
            LayerAdjustment.SurfaceBlur.encode(listOf(15, 25)),
            LayerAdjustment.Invert.encode(listOf(0)),
            LayerAdjustment.Desaturate.encode(listOf(0)),
        )
        for ((i, code) in codes.withIndex()) {
            assertTrue(Core.editNode(i, NodeAction.AddAdjustment, code, "Filter #$i"))
        }
        val pixels = (0..1).map { Core.pick(it, 0) }
        val ora = File(directory, "hud.ora")
        DocumentFiles.save(ora)
        checkGalleryDocument(ora)
        assertTrue(Core.newDocument(1, 1))
        assertTrue(DocumentFiles.open(ora))
        assertEquals(codes, Core.info().layers.drop(1).map { it.node.argument })
        assertEquals(pixels, (0..1).map { Core.pick(it, 0) })
    }

    @Test
    fun `partial blur keeps its color over transparency in previews history ORA and rasterization`() {
        val source = intArrayOf(0xfff04020.toInt(), 0, 0x403060cc, 0, 0x80ffffff.toInt())
        val ink = LayerInfo(0, "Ink", true, 255)
        assertTrue(Core.replaceDocument(5, 1, listOf(ink), arrayOf(source), 0))
        assertTrue(Core.editNode(0, NodeAction.AddAdjustment, LayerAdjustment.Invert.encode(), "Filter"))
        assertTrue(Core.setLayerOpacity(1, 128))
        val before = Core.info()
        val blur = LayerAdjustment.Gaussian.encode(listOf(3))
        val preview = Core.renderAdjustmentPreview(5, 1, 1, NodeAction.SetAdjustment.code, blur, false)
        assertEquals(before, Core.info())
        assertTrue(Core.editNode(1, NodeAction.SetAdjustment, blur))
        // Android RGB8 Gaussian followed by reverieApplyFilterWithOpacity. Both gaps gain color,
        // and the partly covered center pixel mixes the two colors by their associated alpha.
        val expected = intArrayOf(0xc1eb4024.toInt(), 0x34d44c41, 0x44816ca3, 0x21cebfd1, 0x63f5f7fc)
        fun pixels() = IntArray(5).also { assertTrue(Core.render(it)) }
        assertContentEquals(expected, pixels())
        assertContentEquals(preview, ByteArray(20).also { assertTrue(Core.renderFrame(it)) })
        assertTrue(Core.undo())
        assertEquals(before.layers, Core.info().layers)
        assertEquals(0, Core.pick(1, 0))
        assertTrue(Core.redo())
        assertContentEquals(expected, pixels())

        val file = File(directory, "soft-edge.ora")
        DocumentFiles.save(file)
        ZipFile(file).use { zip ->
            val merged = ImageIO.read(zip.readEntry("mergedimage.png").inputStream())
            assertContentEquals(expected, merged.getRGB(0, 0, 5, 1, null, 0, 5))
        }
        assertTrue(Core.newDocument(1, 1))
        assertTrue(DocumentFiles.open(file))
        assertEquals(128, Core.info().layers[1].opacity)
        assertEquals(blur, Core.info().layers[1].node.argument)
        assertContentEquals(source, readPixels(0))
        assertContentEquals(expected, pixels())
        assertTrue(Core.editNode(1, NodeAction.Rasterize))
        assertContentEquals(expected, readPixels(0))
        assertTrue(Core.undo())
        assertContentEquals(source, readPixels(0))
        assertContentEquals(expected, pixels())
    }

    @Test
    fun `ORA writes both gamma formats as eight unsigned digits and refuses aliases`() {
        assertTrue(Core.newDocument(1, 1, 0))
        assertTrue(Core.fill(0, 0, 0xffe4e4e4.toInt()))
        val words = listOf("0e00ff32", "181e3200", "844c00ff", "b039ff1e")
        val codes = words.map { it.toUInt(16).toInt() }
        for ((index, code) in codes.withIndex()) {
            assertTrue(Core.editNode(index, NodeAction.AddAdjustment, code, "Gamma $index"))
        }
        val pixel = Core.pick(0, 0)
        val file = File(directory, "gamma.ora")
        DocumentFiles.save(file)
        val entries = ZipFile(file).use { zip ->
            zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
        }
        val xml = entries.getValue("stack.xml").decodeToString()
        for (word in words) assertTrue("reverie:adjustment=\"$word\"" in xml)
        assertTrue(Core.newDocument(1, 1))
        assertTrue(DocumentFiles.open(file))
        assertEquals(codes, Core.info().layers.drop(1).map { it.node.argument })
        assertEquals(pixel, Core.pick(0, 0))
        for (invalid in listOf("a71000ff", "f53100ff", "844c00f", "-7bb3ff01")) {
            val damaged = xml.replace("844c00ff", invalid).toByteArray()
            file.archive(*(entries + ("stack.xml" to damaged)).toList().toTypedArray())
            assertReject(file)
        }
    }

    @Test
    fun `ORA restores editable adjustment parameters and refuses conflicting data or lossy exports`() {
        val filter = LayerAdjustment.Temperature.encode(listOf(10, -20))
        assertTrue(Core.newDocument(2, 2, 0))
        assertTrue(Core.fill(0, 0, 0xff808080.toInt()))
        assertTrue(Core.editNode(0, NodeAction.Group, name = "Layers"))
        assertTrue(Core.editNode(1, NodeAction.AddAdjustment, filter, "Temperature"))
        val original = Core.info().layers.map { it.copy(id = 0) }
        val file = File(directory, "filter.ora")
        DocumentFiles.save(file)
        assertTrue(Core.newDocument(1, 1))
        assertTrue(DocumentFiles.open(file))
        assertEquals(original, Core.info().layers.map { it.copy(id = 0) })
        assertEquals(0xff80946c.toInt(), Core.pick(0, 0))
        assertTrue(Core.editNode(1, NodeAction.SetAdjustment, LayerAdjustment.Invert.encode()))
        assertEquals(0xff7f7f7f.toInt(), Core.pick(0, 0))
        assertContentEquals(IntArray(4) { 0xff808080.toInt() }, readPixels(0))
        DocumentFiles.save(file)
        val revp = File(directory, "filter.revp")
        val psd = File(directory, "filter.psd")
        val adjusted = Core.info().layers.map { it.copy(id = 0) }
        DocumentFiles.save(revp)
        assertTrue(DocumentFiles.open(revp))
        assertEquals(adjusted, Core.info().layers.map { it.copy(id = 0) })
        assertEquals(0xff7f7f7f.toInt(), Core.pick(0, 0))
        assertFailsWith<IOException> { DocumentFiles.export(psd) }
        assertFalse(psd.exists())
        val entries = ZipFile(file).use { zip ->
            zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
        }
        val xml = entries.getValue("stack.xml").decodeToString()
        val attribute = "reverie:adjustment=\"06640000\""
        assertTrue(attribute in xml)
        for (invalid in listOf(
            xml.replace("06640000", "06640001"),
            xml.replace(attribute, "$attribute reverie:fill-argb=\"ff112233\""),
        )) {
            file.archive(*(entries + ("stack.xml" to invalid.toByteArray())).toList().toTypedArray())
            assertReject(file)
        }
        file.archive(*(entries + ("data/layer1.png" to png(2, 2, -1))).toList().toTypedArray())
        assertReject(file)
    }

    @Test
    fun `REVP preserves a nested group projection mask edit target filter and original physical PNGs`() {
        val layer = LayerInfo(0, "Paint", true, 255)
        val masked = LayerNode(
            depth = 2, maskEnabled = true, maskSelected = true, maskName = "Edge", maskDefaultBlack = true,
        )
        val layers = listOf(
            layer.copy(node = LayerNode(depth = 1)),
            layer.copy(node = masked, isReference = true, uuid = "d902288f-e317-4dca-98ac-56cd2948a574"),
            layer.copy(name = "Inside", node = LayerNode(LayerKind.Group, 1), opacity = 160),
            layer.copy(node = LayerNode(LayerKind.Adjustment, 1, LayerAdjustment.Invert.encode())),
            layer.copy(name = "Outside", node = LayerNode(LayerKind.Group), colorLabel = 4),
            layer.copy(visible = false),
        )
        val blue = intArrayOf(-16776961, -16776961)
        val red = intArrayOf(-65536, -65536)
        val mask = intArrayOf(-1, -16777216)
        val hidden = intArrayOf(0x33112233, 0x11556677)
        val pixels = arrayOf(blue, red, intArrayOf(), intArrayOf(), intArrayOf(), hidden)
        val masks = Array<IntArray?>(layers.size) { if (it == 1) mask else null }
        assertTrue(Core.replaceDocument(2, 1, layers, pixels, 1, masks))
        val expected = IntArray(2).also { assertTrue(Core.render(it)) }
        assertTrue(expected[0] != expected[1])
        val file = directory.resolve("Grouped.revp")
        repeat(2) {
            DocumentFiles.save(file)
            ZipFile(file).use { zip ->
                val planes = zip.entries().asSequence().map { it.name }.filter { it.startsWith("layer_") }.sorted()
                assertEquals(listOf(0, 2, 4, 5, 7).map { "layer_00$it.png" }, planes.toList())
            }
            assertTrue(Core.newDocument(3, 3))
            assertTrue(DocumentFiles.open(file))
            assertEquals(layers, Core.info().layers.map { it.copy(id = 0) })
            assertEquals(1, Core.info().active)
            assertContentEquals(expected, IntArray(2).also { assertTrue(Core.render(it)) })
            assertContentEquals(blue, readPixels(0))
            assertContentEquals(red, readPixels(1))
            assertContentEquals(mask, IntArray(2).also { assertTrue(Core.readLayer(1, it, mask = true)) })
            assertContentEquals(hidden, readPixels(5))
        }
        val entries = ZipFile(file).use { zip ->
            zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
        }
        val xml = entries.getValue("layers.xml").decodeToString()
        val changed = xml.replace("pass_through=\"0\"", "pass_through=\"1\"")
        assertTrue(xml != changed)
        file.archive(*(entries + ("layers.xml" to changed.toByteArray())).toList().toTypedArray())
        assertReject(file)
    }

    @Test
    fun `isolated ORA groups fills and forward clone references keep their pixels and editability`() {
        val fill = 0x882255cc.toInt()
        val layers = listOf(
            LayerInfo(0, "色", true, 255, node = LayerNode(LayerKind.Fill, 1, fill), colorLabel = 3),
            LayerInfo(0, "副本", true, 220, node = LayerNode(LayerKind.Clone, 2, 4)),
            LayerInfo(0, "内层", true, 164, node = LayerNode(LayerKind.Group, 1), colorLabel = 7),
            LayerInfo(0, "图层组", true, 149, node = LayerNode(LayerKind.Group)),
            LayerInfo(0, "源", false, 255),
        )
        val pixels = intArrayOf(0x00112233, -1, 0x77223344, 0xff003344.toInt())
        val transfers = Array(layers.size) { if (it == 4) pixels else IntArray(0) }
        assertTrue(Core.replaceDocument(2, 2, layers, transfers, 2))
        val composite = IntArray(4).also { assertTrue(Core.render(it)) }
        val file = File(directory, "图层组.ora")
        DocumentFiles.save(file)
        val entries = ZipFile(file).use { zip ->
            zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
        }
        assertFalse("data/layer2.png" in entries || "data/layer3.png" in entries)
        val xml = entries.getValue("stack.xml").decodeToString()
        assertTrue("isolation=\"isolate\"" in xml)
        assertTrue("reverie:clone-of=\"data/layer4.png\"" in xml)
        assertTrue("reverie:fill-argb=\"882255cc\"" in xml)
        assertTrue("reverie:color-label=\"7\"" in xml)
        assertTrue("reverie:color-label=\"3\"" in xml)
        assertTrue(Core.newDocument(1, 1))
        assertTrue(DocumentFiles.open(file))
        assertEquals(layers, Core.info().layers.map { it.copy(id = 0) })
        assertEquals(2, Core.info().active)
        assertContentEquals(pixels, readPixels(1))
        assertContentEquals(IntArray(4) { fill }, readPixels(0))
        assertContentEquals(composite, IntArray(4).also { assertTrue(Core.render(it)) })
        DocumentFiles.save(file)

        // A non-aware editor may have changed a fallback PNG without updating the node metadata.
        for (path in listOf("data/layer0.png", "data/layer1.png", "data/layer4.png")) {
            file.archive(*(entries + (path to png(2, 2, -1))).toList().toTypedArray())
            assertReject(file)
        }
        for (invalid in listOf(
            xml.replace("reverie:clone-of=\"data/layer4.png\"", "reverie:clone-of=\"data/layer0.png\""),
            xml.replace("color-label=\"7\"", "color-label=\"9\""),
            xml.replace("color-label=\"3\"", "color-label=\"-1\""),
            xml.replace("color-label=\"3\"", "color-label=\"3\" colorlabel=\"2\""),
            xml.replace("882255cc", "ffffffff"),
            xml.replace("isolation=\"isolate\"", "isolation=\"auto\""),
        )) {
            file.archive(*(entries + ("stack.xml" to invalid.toByteArray())).toList().toTypedArray())
            assertReject(file)
        }
        assertTrue(Core.selectLayer(4))
        assertTrue(Core.setLayerVisible(4, true))
        assertTrue(Core.fill(1, 1, -1))
        assertContentEquals(readPixels(4), readPixels(1))
        assertTrue(Core.editNode(0, NodeAction.SetFill, -1))
        assertContentEquals(IntArray(4) { -1 }, readPixels(0))
    }

    @Test
    fun `ORA REVP and PSD preserve maximum nesting without flattening`() {
        assertTrue(Core.newDocument(2, 2, 0))
        repeat(LayerNode.MAX_DEPTH) { assertTrue(Core.editNode(it, NodeAction.Group, name = "组 $it")) }
        val file = File(directory, "嵌套.ora")
        DocumentFiles.save(file)
        assertTrue(DocumentFiles.open(file))
        assertEquals(LayerNode.MAX_DEPTH, Core.info().layers.first().node.depth)
        val revp = File(directory, "稿.revp")
        val psd = File(directory, "稿.psd")
        val expected = Core.info().layers.map { it.copy(id = 0) }
        DocumentFiles.save(revp)
        assertTrue(Core.newDocument(1, 1))
        assertTrue(DocumentFiles.open(revp))
        assertEquals(expected, Core.info().layers.map { it.copy(id = 0) })
        DocumentFiles.export(psd)
        assertTrue(Core.newDocument(1, 1))
        assertFalse(DocumentFiles.open(psd))
        assertEquals(expected, Core.info().layers.map { it.copy(id = 0) })
    }

    @Test
    fun `ORA and REVP preserve straight ARGB layer order attributes and selection`() {
        val layers = listOf(
            LayerInfo(0, "透明<&>\"🐇\r\n\t", true, 87, blendMode = "diff", alphaLocked = true),
            LayerInfo(0, "", false, 255, locked = true),
            LayerInfo(0, "細線", true, 0),
        )
        val pixels = arrayOf(
            intArrayOf(0x00123456, 0x7f442211, -1, -1),
            intArrayOf(-1, 0, 0x00010203, 1),
            intArrayOf(0x7fffffff, 0x01020304, 0, 2),
        )
        assertTrue(Core.replaceDocument(2, 2, layers, pixels, 0))
        val composite = IntArray(4)
        assertTrue(Core.render(composite))
        for (ext in DocumentFiles.projectExtensions) {
            val file = File(directory, "一二🌈.$ext")
            DocumentFiles.save(file)
            ZipFile(file).use { zip ->
                val revp = ext == "revp"
                val mime = zip.entries().nextElement()
                assertEquals("mimetype", mime.name)
                assertEquals(ZipEntry.STORED, mime.method)
                val expected = if (revp) "application/x-reveriepaint" else "image/openraster"
                assertEquals(expected, zip.readEntry(mime.name).decodeToString())
                val preview = if (revp) "preview.png" else "mergedimage.png"
                val merged = ImageIO.read(zip.readEntry(preview).inputStream())
                assertContentEquals(composite, merged.getRGB(0, 0, 2, 2, null, 0, 2))
                val thumbnail = if (revp) "thumbnail.png" else "Thumbnails/thumbnail.png"
                assertEquals(2, ImageIO.read(zip.readEntry(thumbnail).inputStream()).width)
                if (revp) {
                    val meta = JSONObject(zip.readEntry("meta.json").decodeToString())
                    val nodes = JdkProjectXml.read(zip.readEntry("layers.xml"), "layers").nodes("paintlayer")
                    assertEquals(4, nodes.size)
                    assertEquals(4, meta.getJSONArray("layers").length())
                    assertEquals(1, meta.getInt("selectedLayerIndex"))
                    assertEquals("1", nodes.first().getAttribute("background"))
                    assertEquals("0", nodes.first().getAttribute("visible"))
                    assertEquals("layer_001.png", nodes[1].getAttribute("filename"))
                    assertEquals(layers.first().name, nodes[1].getAttribute("name"))
                } else {
                    val stack = JdkProjectXml.read(zip.readEntry("stack.xml"), "image").nodes("stack").single()
                    val nodes = stack.nodes("layer")
                    assertEquals(layers.last().name, nodes.first().getAttribute("name"))
                    assertEquals("true", nodes.last().getAttribute("selected"))
                }
            }
            repeat(2) {
                assertTrue(Core.newDocument(1, 1))
                assertTrue(DocumentFiles.open(file))
                val info = Core.info()
                assertEquals(0, info.active)
                assertEquals(layers, info.layers.map { it.copy(id = 0) })
                pixels.forEachIndexed { i, data -> assertContentEquals(data, readPixels(i)) }
                DocumentFiles.save(file)
            }
        }
    }

    @Test
    fun `every native blend mode and independent alpha lock survive ORA and REVP`() {
        assertEquals(LayerBlend.entries.map { it.id }, Core.BLEND_MODES)
        assertEquals(LayerBlend.entries.map { it.id }.toSet(), archiveCodec.limits.blendModes)
        val layers = Core.BLEND_MODES.mapIndexed { i, mode ->
            LayerInfo(0, mode, true, 128, locked = i % 2 == 0, blendMode = mode, alphaLocked = i % 3 == 0)
        }
        val pixels = Array(layers.size) { intArrayOf(0x80552301.toInt() + it * 65) }
        assertTrue(Core.replaceDocument(1, 1, layers, pixels, 1))
        val composite = IntArray(1)
        assertTrue(Core.render(composite))
        for (ext in DocumentFiles.projectExtensions) {
            val file = File(directory, "blends.$ext")
            DocumentFiles.save(file)
            assertTrue(Core.newDocument(1, 1))
            assertTrue(DocumentFiles.open(file))
            assertEquals(layers, Core.info().layers.map { it.copy(id = 0) })
            pixels.forEachIndexed { i, raw -> assertContentEquals(raw, readPixels(i)) }
            val reopened = IntArray(1)
            assertTrue(Core.render(reopened))
            assertContentEquals(composite, reopened)
        }
    }

    @Test
    fun `Krita ORA mode spellings remain distinct and unsupported blends never replace a project`() {
        val file = File(directory, "blend.ora")
        val mime = "mimetype" to "image/openraster".toByteArray()
        val pixels = "data/layer0.png" to png(2, 1, -1)
        val operations = mapOf(
            "svg:exclusion" to "exclusion", "krita:exclusion" to "exclusion", "svg:dst-out" to "erase",
            "svg:color-burn" to "burn", "svg:color-dodge" to "dodge", "krita:soft_light" to "soft_light",
            "krita:linear light" to "linear light", "krita:value" to "value", "svg:hue" to "hue",
            "svg:plus" to "add", "krita:linear_dodge" to "linear_dodge",
        )
        assertTrue(Core.newDocument(2, 1, 0))
        for ((op, mode) in operations) {
            val layer = """<layer src="data/layer0.png" composite-op="$op"/>"""
            val xml = """<image version="0.0.3" w="2" h="1"><stack>$layer</stack></image>"""
            file.archive(mime, "stack.xml" to xml.toByteArray(), pixels)
            if (mode !in Core.BLEND_MODES) {
                assertReject(file)
                continue
            }
            assertTrue(DocumentFiles.open(file))
            assertEquals(mode, Core.info().layers.single().blendMode)
            DocumentFiles.save(file)
            val saved = ZipFile(file).use { it.readEntry("stack.xml").decodeToString() }
            val expected = if (mode == "exclusion") "krita:exclusion" else op
            assertTrue("""composite-op="$expected"""" in saved, saved)
        }
        // These SVG operations are not interchangeable with Photoshop soft light or HSV value.
        for (op in listOf("svg:soft-light", "svg:luminosity")) {
            val layer = """<layer src="data/layer0.png" composite-op="$op"/>"""
            val xml = """<image version="0.0.3" w="2" h="1"><stack>$layer</stack></image>"""
            file.archive(mime, "stack.xml" to xml.toByteArray(), pixels)
            assertReject(file)
        }
    }

    @Test
    fun `PSD round trips exact blend IDs and refuses operations without a PSD equivalent`() {
        val modes = Core.BLEND_MODES.map { checkNotNull(LayerBlend.fromId(it)) }
        val layers = modes.filter { it.psd != null }.map { LayerInfo(0, it.id, true, 185, blendMode = it.id) }
        val pixels = Array(layers.size) { intArrayOf(0x80104067.toInt() + it, 0xff0099a0.toInt() + it) }
        assertTrue(Core.replaceDocument(2, 1, layers, pixels, 0))
        val file = File(directory, "supported.psd")
        DocumentFiles.export(file)
        assertTrue(Core.newDocument(1, 1))
        assertFalse(DocumentFiles.open(file))
        assertEquals(layers, Core.info().layers.map { it.copy(id = 0) })
        pixels.forEachIndexed { index, data -> assertContentEquals(data, readPixels(index)) }
        for (mode in modes.filter { it.psd == null }) {
            val unsafe = File(directory, "unsafe.psd")
            assertTrue(Core.setLayerBlendMode(0, mode.id))
            val before = Core.info()
            assertFailsWith<IOException> { DocumentFiles.export(unsafe) }
            assertFalse(unsafe.exists())
            assertEquals(before, Core.info())
        }
    }

    @Test
    fun `PNG exports straight alpha and JPEG flattens transparency over white`() {
        for (ext in listOf("PNG", "jpg", "JpEg")) {
            val layer = LayerInfo(0, "Export", true, 255)
            val data = IntArray(32 * 8) { if (it % 32 < 16) 0x80ff0000.toInt() else 0 }
            assertTrue(Core.replaceDocument(32, 8, listOf(layer), arrayOf(data), 0))
            val file = File(directory, "图像🎨.$ext")
            DocumentFiles.export(file)
            val before = Core.info()
            assertEquals(32, readReference(file).width)
            assertEquals(before, Core.info())
            assertFalse(DocumentFiles.open(file))
            assertEquals("图像🎨", Core.info().layers.single().name)
            val pixels = readPixels(0)
            if (ext == "PNG") {
                assertContentEquals(data, pixels)
            } else {
                assertEquals(255, pixels.first() ushr 24)
                assertEquals(-1, pixels.last())
                assertTrue(abs((pixels.first() shr 8 and 255) - 127) <= 2)
                assertTrue((pixels.first() shr 16 and 255) >= 253)
            }
        }
    }

    @Test
    fun `JPEG import honors the eight Exif orientations in either byte order`() {
        val file = File(directory, "手机.jpg")
        val source = BufferedImage(16, 8, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until source.height) {
            for (x in 0 until source.width) source.setRGB(x, y, (x shl 19) or (y shl 12))
        }
        ImageIO.write(source, "jpg", file)
        val jpeg = file.readBytes()
        val image = ImageIO.read(file)
        val a = image.getRGB(0, 0)
        val b = image.getRGB(15, 0)
        val c = image.getRGB(0, 7)
        val d = image.getRGB(15, 7)
        val expected = listOf(a to d, b to c, d to a, c to b, a to d, c to b, d to a, b to c)
        for (orientation in 1..8) {
            file.writeBytes(jpeg.withOrientation(orientation))
            assertFalse(DocumentFiles.open(file))
            assertEquals(if (orientation < 5) 16 else 8, Core.info().width)
            val pixels = readPixels(0)
            assertEquals(expected[orientation - 1], pixels.first() to pixels.last())
        }
    }

    @Test
    fun `invalid PNG checksums truncation animation and high bit depth do not replace a drawing`() {
        assertTrue(Core.newDocument(2, 2))
        val info = Core.info()
        val file = File(directory, "bad.png")
        val png = png(2, 2, -1)
        val animation = ByteBuffer.allocate(20).putInt(8).put("acTL".toByteArray()).putInt(2).putInt(0)
        val crc = CRC32().apply { update(animation.array(), 4, 12) }
        animation.putInt(crc.value.toInt())
        val highDepth = BufferedImage(2, 2, BufferedImage.TYPE_USHORT_GRAY)
        for (data in listOf(
            png.copyOf(png.size - 12),
            png.copyOf().also { it[it.lastIndex] = 0 },
            png.copyOfRange(0, 33) + animation.array() + png.copyOfRange(33, png.size),
            ByteArrayOutputStream().apply { ImageIO.write(highDepth, "png", this) }.toByteArray(),
        )) {
            file.writeBytes(data)
            assertFailsWith<IOException> { DocumentFiles.open(file) }
            assertEquals(info, Core.info())
        }
    }

    @Test
    fun `OpenRaster accepts a cropped layer inside the canvas and requires Save As`() {
        val file = File(directory, "offset.ora")
        val stack = """
            <image w="2" h="3" name="Sketch"><stack>
              <layer src="data/ink.png" x="1" y="1" opacity="0.5" selected="true" edit-locked="true"/>
              <layer src="data/paper.png" visibility="hidden"/>
            </stack></image>
        """.trimIndent()
        file.archive(
            "mimetype" to "image/openraster".toByteArray(),
            "stack.xml" to stack.toByteArray(),
            "data/ink.png" to png(1, 1, 0x7fbdffee),
            "data/paper.png" to png(2, 3, -1),
        )
        assertFalse(DocumentFiles.open(file))
        val info = Core.info()
        assertEquals(1, info.active)
        assertFalse(info.layers.first().visible)
        assertTrue(info.layers.last().locked)
        assertEquals(128, info.layers.last().opacity)
        assertContentEquals(intArrayOf(0, 0, 0, 0x7fbdffee, 0, 0), readPixels(1))
        assertSaveProtected(file)
    }

    @Test
    fun `Android flat and tree projects import full layers and compact empty PNGs as copies`() {
        val file = File(directory, "安卓.revp")
        val paper = png(2, 2, -1)
        val ink = png(1, 1, 0)
        val tree = """
            <layers>
              <paintlayer filename="layer_000.png" background="1" locked="1" alpha_locked="1" name="纸"/>
              <paintlayer filename="layer_001.png" name="墨" opacity="128" compositeop="normal" uuid="id"/>
            </layers>
        """.trimIndent()
        val layers = listOf(
            "meta.json" to androidMeta.toByteArray(),
            "layer_000.png" to paper,
            "layer_001.png" to ink,
        )
        for (entries in listOf(layers, layers + ("layers.xml" to tree.toByteArray()))) {
            file.archive(*entries.toTypedArray())
            assertFalse(DocumentFiles.open(file))
            val info = Core.info()
            assertEquals(1, info.active)
            assertEquals(128, info.layers[1].opacity)
            assertEquals("纸", info.layers.first().name)
            assertTrue(info.layers.first().locked)
            assertContentEquals(IntArray(4) { -1 }, readPixels(0))
            assertContentEquals(IntArray(4), readPixels(1))
            assertSaveProtected(file)
            val copy = File(directory, "副本.revp")
            DocumentFiles.save(copy)
            assertTrue(DocumentFiles.open(copy))
            assertEquals(info.layers.map { it.name }, Core.info().layers.map { it.name })
        }
    }

    @Test
    fun `REVP restores a grouped clone before its hidden source and validates both PNGs before replacement`() {
        val layers = listOf(
            LayerInfo(0, "Ink", true, 255, node = LayerNode(LayerKind.Clone, 1, 2)),
            LayerInfo(0, "Group", true, 255, node = LayerNode(LayerKind.Group)),
            LayerInfo(0, "Ink", false, 255),
        )
        val ink = intArrayOf(0xffab3278.toInt(), 0x72112233)
        assertTrue(Core.replaceDocument(2, 1, layers, arrayOf(IntArray(0), IntArray(0), ink), 0))
        val file = File(directory, "跨组克隆.revp")
        DocumentFiles.save(file)
        assertTrue(Core.newDocument(1, 1))
        assertTrue(DocumentFiles.open(file))
        assertEquals(layers, Core.info().layers.map { it.copy(id = 0) })
        assertEquals(0, Core.info().active)
        assertContentEquals(ink, readPixels(0))
        assertContentEquals(ink, IntArray(2).also { assertTrue(Core.render(it)) })

        assertTrue(Core.selectLayer(2))
        assertTrue(Core.setLayerVisible(2, true))
        assertTrue(Core.renameLayer(2, "Source"))
        assertTrue(Core.clearLayerAt(2))
        assertContentEquals(IntArray(2), readPixels(0))
        assertTrue(Core.undo())
        assertContentEquals(ink, readPixels(0))
        assertTrue(Core.redo())
        assertContentEquals(IntArray(2), readPixels(0))
        DocumentFiles.save(file)
        assertTrue(DocumentFiles.open(file))
        assertEquals("Source", Core.info().layers[2].name)
        assertEquals(layers[0].node, Core.info().layers[0].node)
        assertTrue(Core.fill(0, 0, -1))
        assertContentEquals(intArrayOf(-1, -1), readPixels(0))
        val entries = ZipFile(file).use { zip ->
            zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
        }
        for (path in listOf("layer_002.png", "layer_003.png")) {
            file.archive(*(entries + (path to png(2, 1, -1))).toList().toTypedArray())
            assertReject(file)
            assertContentEquals(intArrayOf(-1, -1), readPixels(0))
        }
    }

    @Test
    fun `Android v1 clone snapshots import independently without inferring a source from name or pixels`() {
        val file = File(directory, "安卓克隆.revp")
        val metadata = """
            {"appName":"ReveriePaint","version":1,"width":2,"height":1,"layerCount":3,
             "selectedLayerIndex":2,"layers":[
               {"index":0,"name":"Paper","locked":true,"alphaLocked":true,"background":true},
               {"index":1,"name":"Ink","visible":true},
               {"index":2,"name":"Ink","nodeType":5,"depth":0}
             ]}
        """.trimIndent()
        val tree = """
            <layers>
              <paintlayer name="Paper" filename="layer_000.png" background="1" locked="1" alpha_locked="1"/>
              <paintlayer name="Ink" filename="layer_001.png"/>
              <clonelayer name="Ink" filename="layer_002.png"/>
            </layers>
        """.trimIndent()
        val entries = arrayOf(
            "meta.json" to metadata.toByteArray(), "layers.xml" to tree.toByteArray(),
            "layer_000.png" to png(2, 1, -1), "layer_001.png" to png(2, 1, -2),
        )
        file.archive(*entries, "layer_002.png" to png(2, 1, -2))
        val opened = DocumentFiles.load(file)
        assertFalse(opened.writable)
        assertTrue(opened.importedClonePixels)
        assertEquals(2, Core.info().active)
        assertEquals(LayerNode(), Core.info().layers[2].node)
        assertTrue(Core.selectLayer(1))
        assertTrue(Core.clearLayerAt(1))
        assertContentEquals(intArrayOf(-2, -2), readPixels(2))
        assertSaveProtected(file)
        file.archive(*entries)
        assertReject(file)
    }

    @Test
    fun `Android snapshots already use canvas coordinates for moved paint layers`() {
        val file = File(directory, "移动过图层的安卓工程.revp")
        val metadata = """
            {
              "appName":"ReveriePaint", "version":1, "width":2, "height":2, "colorDepth":8,
              "colorMode":"RGB 8-bit (sRGB)", "createdTime":"2025-08-15T09:30:45Z",
              "animation":{"keyframeTags":[],"lastFrameHolds":{},"framerate":24,"currentTime":0},
              "activeTextLayers":[], "active3DLayers":[], "layer_comps":{"items":[],"include_new":false},
              "collapsedGroups":[], "panelDefaults":{}, "pigment_version":1, "pigment_mixing":false,
              "layers":[
                {"index":0,"name":"背景","background":true,"alphaLocked":true,"locked":true,"nodeType":0},
                {"index":1,"name":"墨","opacity":0.5019607843137255,"blendMode":"multiply","alphaLocked":true},
                {"index":2,"name":"线","visible":false,"strokeSize":3,"isStrokeLayer":false}
              ]
            }
        """.trimIndent()
        val tree = """
            <?xml version="1.0"?>
            <layers>
              <paintlayer filename="layer_000.png" name="背景" background="1" alpha_locked="1" locked="1"/>
              <paintlayer filename="layer_001.png" name="墨" x="-8" y="35" opacity="128"
                compositeop="multiply" alpha_locked="1" color_label="0" uuid="layer-id"/>
              <paintlayer filename="layer_002.png" name="线" visible="0"/>
            </layers>
        """.trimIndent()
        val ink = BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB).apply { setRGB(1, 0, 0x7f113355) }
        val entries = arrayOf(
            "mimetype" to "application/x-reveriepaint".toByteArray(),
            "meta.json" to metadata.toByteArray(),
            "layer_000.png" to png(2, 2, -1),
            "layer_001.png" to ByteArrayOutputStream().apply { ImageIO.write(ink, "png", this) }.toByteArray(),
            "layer_002.png" to png(1, 1, 0),
        )
        file.archive(*entries, "layers.xml" to tree.toByteArray())
        assertFalse(DocumentFiles.open(file))
        assertEquals(1, Core.info().active)
        val layer = Core.info().layers[1]
        assertEquals("multiply", layer.blendMode)
        assertTrue(layer.alphaLocked)
        assertContentEquals(intArrayOf(0, 0x7f113355, 0, 0), readPixels(1))
        assertSaveProtected(file)
        for (extra in listOf("ink_id=\"1\"", "is_fill=\"1\"", "clipped=\"1\"", "panel=\"{}\"")) {
            val changed = tree.replace("color_label=\"0\"", extra)
            file.archive(*entries, "layers.xml" to changed.toByteArray())
            assertReject(file)
        }
    }

    @Test
    fun `unsupported REVP features and invalid archives never replace the current document`() {
        assertTrue(Core.newDocument(2, 2))
        val file = File(directory, "complex.revp")
        val normal = androidMeta.toByteArray()
        val layers = arrayOf("layer_000.png" to png(2, 2, -1), "layer_001.png" to png(2, 2, 1))
        for (field in listOf(
            "\"isGroup\":true", "\"blendMode\":\"unknown\"", "\"clipped\":true,\"alphaInherited\":true",
            "\"nodeType\":8", "\"animated\":true", "\"keyframes\":[1]", "\"alphaInherited\":123",
        )) {
            val meta = androidMeta.replace("\"opacity\":0.5", "\"opacity\":0.5,$field")
            file.archive("meta.json" to meta.toByteArray(), *layers)
            assertReject(file)
        }
        for (path in listOf("ink/1.bin", "frame_001.png", "selection_000.png", "../test", "/tmp/test")) {
            file.archive("meta.json" to normal, *layers, path to byteArrayOf(1))
            assertReject(file)
        }
        for (text in listOf(
            androidMeta.replace("\"version\":1", "\"version\":2,\"infiniteCanvas\":true"),
            androidMeta.replace("\"width\":2", "\"width\":999999999"),
            androidMeta.replace("\"width\":2", "\"width\":8192").replace("\"height\":2", "\"height\":8192"),
            androidMeta.replace("\"width\":2", "\"width\":2,\"activeTextLayers\":[{}]"),
            "{\"bad\":" + "[".repeat(10000) + "]".repeat(10000) + "}",
        )) {
            file.archive("meta.json" to text.toByteArray(), *layers)
            assertReject(file)
        }
        file.archive("meta.json" to normal, "layers.xml" to "<layers/>".toByteArray(), *layers)
        assertReject(file)
        file.archive("meta.json" to normal, layers[0], "layer_001.png" to png(1, 1, -1))
        assertReject(file)
        file.archive("meta.json" to ByteArray(2 * 1024 * 1024 + 1))
        assertReject(file)
    }

    @Test
    fun `OpenRaster groups without an isolation marker open as isolated copies`() {
        val file = File(directory, "legacy.ora")
        val xml = """<image w="2" h="2"><stack>
            <stack name="Mix"><layer src="ink.png" composite-op="svg:multiply"/></stack>
            <layer src="paper.png"/>
            </stack></image>"""
        val red = 0xffff0000.toInt()
        file.archive(
            "mimetype" to "image/openraster".toByteArray(), "stack.xml" to xml.toByteArray(),
            "ink.png" to png(2, 2, red), "paper.png" to png(2, 2, 0xff0000ff.toInt()),
        )
        assertFalse(DocumentFiles.open(file))
        val group = Core.info().layers.last().node
        assertTrue(group.group)
        assertFalse(group.passThrough)
        assertEquals(red, Core.pick(0, 0))
        assertSaveProtected(file)
    }

    @Test
    fun `OpenRaster rejects XML entities unknown isolation unsupported blends and oversized embedded layers`() {
        assertTrue(Core.newDocument(2, 2))
        val file = File(directory, "unsafe.ora")
        val layer = """<layer src="ink.png" name="test"/>"""
        val stack = """<image w="2" h="2"><stack>$layer</stack></image>"""
        val doctype = """<!DOCTYPE image [<!ENTITY external SYSTEM "file:///unreachable">]>"""
        val mime = "mimetype" to "image/openraster".toByteArray()
        for (xml in listOf(
            doctype + stack.replace("test", "&external;"),
            stack.replace(layer, """<stack isolation="unknown">$layer</stack>"""),
            stack.replace("<stack>", """<stack edit-locked="true">"""),
            stack.replace("test", "x".repeat(Core.MAX_NAME_LENGTH + 1)),
            stack.replace("/>", """ composite-op="svg:luminosity"/>"""),
            stack.replace("/>", """ composite-op="svg:soft-light"/>"""),
            stack.replace("/>", """ x="-1"/>"""),
            stack.replace("/>", """ y="1"/>"""),
            stack.replace("/>", """ opacity="NaN"/>"""),
        )) {
            file.archive(mime, "stack.xml" to xml.toByteArray(), "ink.png" to png(2, 2, -1))
            assertReject(file)
        }
        for (data in listOf(png(2, 3, -1), byteArrayOf(0, 1, 2))) {
            file.archive(mime, "stack.xml" to stack.toByteArray(), "ink.png" to data)
            assertReject(file)
        }
    }

    @Test
    fun `archive and entry comments must survive opening an imported project`() {
        assertTrue(Core.newDocument(2, 2))
        for (ext in DocumentFiles.projectExtensions) {
            val original = File(directory, "original.$ext")
            val imported = File(directory, "signed.$ext")
            DocumentFiles.save(original)
            for (archiveComment in listOf(true, false)) {
                ZipOutputStream(imported.outputStream()).use { out ->
                    if (archiveComment) out.setComment("保留署名")
                    ZipFile(original).use { zip ->
                        for (entry in zip.entries()) {
                            val copy = ZipEntry(entry.name)
                            if (!archiveComment && entry.name.endsWith(".png")) copy.comment = "原图层作者"
                            out.putNextEntry(copy)
                            out.write(zip.readEntry(entry.name))
                            out.closeEntry()
                        }
                    }
                }
                assertFalse(DocumentFiles.open(imported))
                assertSaveProtected(imported)
            }
        }
    }

    @Test
    fun `a PNG with valid checksums but no decodable scanlines cannot be overwritten`() {
        assertTrue(Core.newDocument(2, 2))
        val image = png(2, 2, -1)
        // Drop IDAT or damage its zlib header while retaining structurally valid chunks and matching CRCs.
        val empty = image.copyOfRange(0, 33) + image.copyOfRange(image.size - 12, image.size)
        val invalid = image.copyOf().apply {
            val buffer = ByteBuffer.wrap(this)
            val length = buffer.getInt(33)
            assertEquals("IDAT", decodeToString(37, 41))
            this[41] = 0
            val crc = CRC32().apply { update(buffer.array(), 37, length + 4) }
            buffer.putInt(41 + length, crc.value.toInt())
        }
        for (ext in DocumentFiles.projectExtensions) {
            val file = File(directory, "损坏.$ext")
            DocumentFiles.save(file)
            val entries = ZipFile(file).use { zip ->
                zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
            }
            val path = if (ext == "revp") "layer_001.png" else "data/layer0.png"
            for (data in listOf(empty, invalid)) {
                file.archive(*(entries + (path to data)).toList().toTypedArray())
                assertReject(file)
            }
        }
        assertTrue(directory.listFiles()!!.none { it.extension == "tmp" })
    }

    @Test
    fun `a different program updating or creating the destination during encoding wins`() {
        for (exists in listOf(true, false)) {
            val target = File(directory, "更新 $exists.png")
            if (exists) target.writeText("old")
            val error = assertFailsWith<FileFailure> {
                atomicWrite(target) {
                    it.write(ByteArray(20))
                    target.writeText("external edit")
                }
            }
            assertEquals(FileError.CHANGED, error.issue)
            assertEquals("external edit", target.readText())
        }
        assertTrue(directory.listFiles()!!.none { it.extension == "tmp" })
    }

    @Test
    fun `a failed write does not change the target or leave temporary files`() {
        val file = File(directory, "稿.ora")
        file.writeText("unchanged")
        assertFailsWith<IOException> {
            atomicWrite(file) {
                it.write(ByteArray(100))
                throw IOException("simulated encoder failure")
            }
        }
        assertEquals("unchanged", file.readText())
        assertEquals(listOf(file), directory.listFiles()!!.toList())
    }

    private val androidMeta = """
        {
          "appName":"ReveriePaint", "version":1, "width":2, "height":2, "colorDepth":8, "colorMode":"RGB",
          "animation":{"keyframeTags":[],"lastFrameHolds":{},"framerate":24},
          "selectedLayerIndex":1, "layers":[
            {"name":"纸","locked":true,"alphaLocked":true,"background":true,"colorLabel":0},
            {"name":"墨","opacity":0.5,"index":1,"colorLabel":0}
          ]
        }
    """.trimIndent()

    private fun Element.nodes(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return List(nodes.length) { nodes.item(it) as Element }
    }

    private fun readPixels(index: Int): IntArray {
        val info = Core.info()
        return IntArray(info.width * info.height).also { assertTrue(Core.readLayer(index, it)) }
    }

    private fun assertReject(file: File) {
        val before = Core.info()
        assertFailsWith<IOException> { DocumentFiles.open(file) }
        assertEquals(before, Core.info())
        assertSaveProtected(file)
    }

    private fun assertSaveProtected(file: File) {
        val original = file.readBytes()
        assertFailsWith<IOException> { DocumentFiles.save(file) }
        assertContentEquals(original, file.readBytes())
    }

    private fun File.revpManifest() = ZipFile(this).use { zip ->
        JSONObject(zip.readEntry("meta.json").decodeToString()) to zip.readEntry("layers.xml").decodeToString()
    }

    private fun File.rewriteRevp(source: File, meta: JSONObject, xml: String, paper: ByteArray? = null) {
        ZipFile(source).use { zip ->
            val entries = zip.entries().asSequence().map { entry ->
                val data = when (entry.name) {
                    "meta.json" -> meta.toString().toByteArray()
                    "layers.xml" -> xml.toByteArray()
                    "layer_000.png" -> paper ?: zip.readEntry(entry.name)
                    else -> zip.readEntry(entry.name)
                }
                entry.name to data
            }.toList()
            archive(*entries.toTypedArray())
        }
    }

    private fun File.archive(vararg entries: Pair<String, ByteArray>) {
        ZipOutputStream(outputStream()).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
    }

    private fun png(w: Int, h: Int, pixel: Int): ByteArray {
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, w, h, IntArray(w * h) { pixel }, 0, w)
        return ByteArrayOutputStream().apply { ImageIO.write(image, "png", this) }.toByteArray()
    }
}

/** Insert a TIFF directory in the first APP1 after the JPEG writer's JFIF marker. */
internal fun ByteArray.withOrientation(orientation: Int): ByteArray {
    val afterJfif = 4 + ByteBuffer.wrap(this).getShort(4)
    val little = orientation % 2 == 0
    val app1 = ByteBuffer.allocate(36)
    app1.putShort(0xffe1.toShort()).putShort(34).put("Exif\u0000\u0000".toByteArray())
    app1.order(if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
    app1.putShort(if (little) 0x4949 else 0x4d4d).putShort(42).putInt(8)
    app1.putShort(1).putShort(0x112).putShort(3).putInt(1).putShort(orientation.toShort())
    return copyOfRange(0, afterJfif) + app1.array() + copyOfRange(afterJfif, size)
}
