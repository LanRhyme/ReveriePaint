// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.RasterFormat.REVP
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RevpPatternArchiveTest {
    private val codec = ProjectArchiveCodec(RasterLimits(64, 4096, 8, 32768, 128), JdkProjectXml)
    private val file = Files.createTempFile("pattern-generator", ".revp").toFile()
    private val paper = RasterLayer("Paper", true, 255, locked = true, alphaLocked = true, isBackground = true)
    private val pattern = RasterLayer("Tile", true, 255, node = LayerNode(LayerKind.Pattern, argument = 0x30002))
    private val tile = png(3, 2) { x, y -> if (x == 1) 0 else 0x80ff0000.toInt() + y * 3 + x }
    private val projection = png(2, 1) { x, _ -> if (x == 0) 0x80ff0000.toInt() else 0 }
    private val white = png(2, 1) { _, _ -> -1 }
    private val encoded = Base64.getEncoder().encodeToString(tile)

    @AfterTest fun close() {
        file.delete()
    }

    private fun png(w: Int, h: Int, pixel: (Int, Int) -> Int) = ByteArrayOutputStream().also {
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until h) for (x in 0 until w) image.setRGB(x, y, pixel(x, y))
        check(ImageIO.write(image, "png", it))
    }.toByteArray()

    private fun ZipOutputStream.entry(name: String, bytes: ByteArray) {
        putNextEntry(ZipEntry(name))
        write(bytes)
        closeEntry()
    }

    // Android's metadata and layer tree are independent of the desktop writer.
    private fun android(
        data: String = encoded, extra: String = "", type: Int = 2, tag: String = "generatorlayer",
        color: String = "4294967295", backup: Boolean = true, orphan: Boolean = false,
    ): RasterProject {
        val json = """{"appName":"ReveriePaint","version":1,"width":2,"height":1,"selectedLayerIndex":1,
            "layers":[{"name":"Paper","nodeType":0,"background":true},{"name":"Tile","nodeType":$type}]}"""
        val xml = """<layers>
            <paintlayer name="Paper" filename="layer_000.png" background="1" locked="1" alpha_locked="1"/>
            <$tag name="Tile" filename="layer_001.png" color_argb="$color" pattern_png="$data" $extra/>
            </layers>"""
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.entry("meta.json", json.encodeToByteArray())
            zip.entry("layers.xml", xml.encodeToByteArray())
            zip.entry("layer_000.png", white)
            if (backup) zip.entry("layer_001.png", projection)
            if (orphan) zip.entry(oraPatternPath(1), tile)
        }
        return codec.open(file).use { codec.readManifest(it, REVP) }
    }

    @Test fun readsAnAndroidGeneratorWithoutDiscardingOffCanvasPixelsOrItsBackup() {
        val result = android()
        assertFalse(result.editable)
        assertEquals(pattern, result.document.layers[1])
        assertNull(result.sources[0].patternPng)
        assertEquals("layer_001.png", result.sources[1].path)
        assertContentEquals(tile, result.sources[1].patternPng)
    }

    @Test fun nestedPatternRequestsTheDesktopTileIndexButUsesTheAndroidPngIndex() {
        val child = pattern.copy(node = pattern.node.copy(depth = 1))
        val group = RasterLayer("Group", true, 255, node = LayerNode(LayerKind.Group))
        val doc = RasterDocument(2, 1, listOf(child, group), 0)
        ZipOutputStream(file.outputStream()).use { zip ->
            codec.writeManifest(zip, REVP, doc, RasterMetadata()) { index ->
                assertEquals(0, index)
                tile
            }
            zip.entry("layer_000.png", white)
            zip.entry("layer_002.png", projection)
        }
        codec.open(file).use { zip ->
            val result = codec.readManifest(zip, REVP)
            assertTrue(result.editable)
            assertEquals(doc, result.document)
            assertContentEquals(tile, result.sources.first().patternPng)
            assertEquals("layer_002.png", result.sources.first().path)
            assertEquals("", result.sources.last().path)
        }
    }

    @Test fun writerRequestsDocumentIndicesWithAndWithoutSyntheticPaper() {
        for (existing in listOf(false, true)) {
            val index = if (existing) 1 else 0
            val document = RasterDocument(2, 1, if (existing) listOf(paper, pattern) else listOf(pattern), index)
            val requested = mutableListOf<Int>()
            ZipOutputStream(file.outputStream()).use { zip ->
                codec.writeManifest(zip, REVP, document, RasterMetadata(), useExistingPaper = existing) {
                    requested.add(it)
                    tile
                }
                zip.entry("layer_000.png", white)
                zip.entry("layer_001.png", projection)
            }
            assertEquals(listOf(index), requested)
            codec.open(file).use { zip ->
                val nodes = JdkProjectXml.read(zip.readEntry("layers.xml"), "layers")
                    .children("paintlayer", 2, "generatorlayer")
                val node = nodes[1]
                assertEquals("generatorlayer", node.tagName)
                assertEquals("4294967295", node.getAttribute("color_argb"))
                assertEquals(encoded, node.getAttribute("pattern_png"))
                assertFalse(node.hasAttribute("is_fill") || node.hasAttribute("fill_color"))
                val layers = RevpManifest.read(zip)!!.json.getJSONArray("layers")
                assertEquals(2, layers.getJSONObject(1).getInt("nodeType"))
                val result = codec.readManifest(zip, REVP)
                assertTrue(result.editable)
                assertEquals(!existing, result.syntheticPaper)
                assertEquals(document, result.document)
                assertContentEquals(tile, result.sources[index].patternPng)
                assertContentEquals(projection, zip.readEntry(result.sources[index].path))
            }
        }
    }

    @Test fun solidGeneratorRoundTripsAsArgbWithoutRequestingATileOrPaintingTheMargins() {
        for (color in listOf(0, 0x00123456, 0x80557799.toInt(), -1)) {
            val solid = pattern.copy(node = LayerNode(
                LayerKind.Pattern, argument = LayerNode.SINGLE_PIXEL_TILE, generatorColor = color,
            ))
            for (existing in listOf(false, true)) {
                val layers = if (existing) listOf(paper, solid) else listOf(solid)
                val doc = RasterDocument(2, 1, layers, layers.lastIndex)
                ZipOutputStream(file.outputStream()).use { zip ->
                    codec.writeManifest(zip, REVP, doc, RasterMetadata(createdTime = 1), useExistingPaper = existing)
                    zip.entry("layer_000.png", white)
                    zip.entry("layer_001.png", png(2, 1) { _, _ -> color })
                }
                codec.open(file).use { zip ->
                    val node = JdkProjectXml.read(zip.readEntry("layers.xml"), "layers")
                        .children("paintlayer", 2, "generatorlayer").last()
                    assertEquals("generatorlayer", node.tagName)
                    assertEquals(color.toUInt().toString(), node.getAttribute("color_argb"))
                    assertFalse(node.hasAttribute("pattern_png") || node.hasAttribute("is_fill"))
                    val imported = codec.readManifest(zip, REVP)
                    assertTrue(imported.editable)
                    assertEquals(solid.node, imported.document.layers.last().node)
                    assertNull(imported.sources.last().patternPng)
                }
            }
        }
    }

    @Test fun onlyAOnePixelGeneratorMayUseAnInlineColor() {
        for (invalid in listOf(
            pattern.node.copy(generatorColor = -1), LayerNode(generatorColor = -1),
            LayerNode(LayerKind.Fill, argument = -1, generatorColor = 0),
        )) {
            assertFailsWith<ProjectFormatException> {
                codec.limits.validate(RasterDocument(2, 1, listOf(pattern.copy(node = invalid)), 0))
            }
        }
    }

    @Test fun rejectsPaintOrFilterMarkersAndMissingOrUnexpectedPayloads() {
        val markers = listOf("is_fill='1'", "is_fill='0'", "fill_color='0'", "filter='reverie-f6'", "p1='0'", "x='2'")
        for (extra in markers) {
            assertFailsWith<ProjectFormatException>(extra) { android(extra = extra) }
        }
        for (type in listOf(0, 3)) assertFailsWith<ProjectFormatException> { android(type = type) }
        assertFailsWith<ProjectFormatException> { android(color = "0") }
        assertFailsWith<ProjectFormatException> { android(tag = "paintlayer") }
        assertFailsWith<ProjectFormatException> { android(backup = false) }
        assertFailsWith<ProjectFormatException> { android(orphan = true) }
    }

    @Test fun rejectsNoncanonicalBase64AndDamagedPngBeforeInstallingLayers() {
        for (value in listOf("", "!!!!", encoded.dropLast(1), "    $encoded", "abcd")) {
            assertFailsWith<ProjectFormatException> { android(data = value) }
        }
        for (offset in listOf(0, 8, 12, 20, 27, 32, tile.lastIndex)) {
            val changed = tile.copyOf().apply { this[offset] = (this[offset].toInt() xor 1).toByte() }
            assertFailsWith<ProjectFormatException> { android(data = Base64.getEncoder().encodeToString(changed)) }
        }
        val wrongSize = RasterDocument(2, 1, listOf(pattern), 0)
        ZipOutputStream(file.outputStream()).use { zip ->
            assertFailsWith<ProjectFormatException> {
                codec.writeManifest(zip, REVP, wrongSize, RasterMetadata()) { projection }
            }
        }
    }

    @Test fun multipleGeneratorsCanExceedTheOrdinaryManifestBudgetWithoutLosingSourcePixels() {
        val random = Random(42)
        val bytes = png(460, 460) { _, _ -> random.nextInt() }
        val node = LayerNode(LayerKind.Pattern, argument = (460 shl 16) or 460)
        val doc = RasterDocument(2, 1, List(2) { pattern.copy(node = node) }, 0)
        ZipOutputStream(file.outputStream()).use { zip ->
            codec.writeManifest(zip, REVP, doc, RasterMetadata()) { bytes }
            zip.entry("layer_000.png", white)
            for (i in 1..2) zip.entry(REVP.layerPath(i), projection)
        }
        codec.open(file).use { zip ->
            assertTrue(zip.getEntry("layers.xml").size > MAX_MANIFEST_BYTES)
            val project = codec.readManifest(zip, REVP)
            assertTrue(project.editable)
            assertEquals(doc, project.document)
            project.sources.forEach { assertContentEquals(bytes, it.patternPng) }
        }
    }

    @Test fun largeAndroidGeneratorUsesOnlyItsOwnEncodedAttributeAllowance() {
        val random = Random(321)
        val source = png(800, 800) { _, _ -> random.nextInt() }
        val payload = Base64.getEncoder().encodeToString(source)
        assertTrue(payload.length > MAX_MANIFEST_BYTES)
        assertContentEquals(source, android(data = payload).sources[1].patternPng)
        val padding = "x".repeat(MAX_MANIFEST_BYTES)
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
            android(data = payload, extra = "notes='$padding'")
        }.issue)
        // Neither comments nor attributes on other nodes may borrow the pattern allowance.
        for (extra in listOf("<!-- pattern_png='$padding' -->", "<paintlayer pattern_png='$padding'/>")) {
            val xml = "<layers>$extra</layers>".encodeToByteArray()
            assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
                xml.checkRevpTreeSize(1)
            }.issue)
        }
    }

    @Test fun rejectsTilesBeyondAndroidDimensionsOrPngByteLimit() {
        val oversize = png(2049, 1) { _, _ -> 0 }
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
            android(data = Base64.getEncoder().encodeToString(oversize))
        }.issue)
        val doc = RasterDocument(2, 1, listOf(pattern), 0)
        ZipOutputStream(file.outputStream()).use { zip ->
            assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
                codec.writeManifest(zip, REVP, doc, RasterMetadata()) { ByteArray(16 * 1024 * 1024 + 1) }
            }.issue)
        }
    }
}
