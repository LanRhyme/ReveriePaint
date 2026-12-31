// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.RasterFormat.ORA
import com.reverie.paint.document.RasterFormat.REVP
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PaintedFillArchiveTest {
    private val codec = ProjectArchiveCodec(RasterLimits(64, 4096, 8, 32768, 128), JdkProjectXml)
    private val file = Files.createTempFile("paint-fill", ".zip").toFile()
    private val color = 0x80ff0000.toInt()
    private val solid = RasterLayer("Solid", true, 255, node = LayerNode(LayerKind.Fill, argument = -1))
    private val painted = RasterLayer("Ink", true, 255, node = LayerNode(LayerKind.PaintedFill, argument = color))
    private val document = RasterDocument(2, 1, listOf(solid, painted), 1)

    @AfterTest fun close() {
        file.delete()
    }

    private fun ZipOutputStream.entry(path: String, bytes: ByteArray) {
        putNextEntry(ZipEntry(path))
        write(bytes)
        closeEntry()
    }

    private fun png(left: Int, right: Int) = ByteArrayOutputStream().also {
        val image = BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, left)
        image.setRGB(1, 0, right)
        check(ImageIO.write(image, "png", it))
    }.toByteArray()

    private fun save(format: RasterFormat, document: RasterDocument = this.document) {
        ZipOutputStream(file.outputStream()).use { zip ->
            codec.writeManifest(zip, format, document)
            val indices = if (format == REVP) document.revpLayerIndices(useExistingPaper = false) else null
            if (indices != null) zip.entry(format.layerPath(0), png(-1, -1))
            document.layers.forEachIndexed { index, layer ->
                val row = indices?.get(index) ?: index
                zip.entry(format.layerPath(row), if (index == 0) png(-1, -1) else png(color, 0))
                if (layer.node.hasMask) {
                    val path = if (indices == null) oraMaskPath(index) else REVP.layerPath(row + 1)
                    zip.entry(path, png(0xff000000.toInt(), -1))
                }
            }
        }
    }

    @Test fun alphaLockRoundTripsForBothPaintFillKindsButNeverForGenerators() {
        val locked = document.copy(layers = document.layers.map { it.copy(alphaLocked = true) })
        for (format in listOf(ORA, REVP)) {
            save(format, locked)
            codec.open(file).use { zip ->
                val layers = codec.readManifest(zip, format).document.layers
                assertEquals(listOf(true, true), layers.map { it.alphaLocked })
                assertTrue(layers.none { it.locked })
            }
        }
        val generator = painted.copy(alphaLocked = true, node = LayerNode(LayerKind.Pattern, argument = (1 shl 16) or 1))
        assertFailsWith<ProjectFormatException> {
            codec.limits.validate(document.copy(layers = listOf(solid, generator)))
        }
    }

    @Test fun oraKeepsSolidAndPaintedFillsDistinct() {
        save(ORA)
        codec.open(file).use { zip ->
            val result = codec.readManifest(zip, ORA)
            assertTrue(result.editable)
            assertEquals(document, result.document)
            assertEquals(listOf("data/layer0.png", "data/layer1.png"), result.sources.map { it.path })
            val xml = zip.readEntry("stack.xml").decodeToString()
            assertTrue("reverie:fill-argb=\"ffffffff\"" in xml)
            assertTrue("reverie:paint-fill-argb=\"80ff0000\"" in xml)
        }
    }

    @Test fun oraAndRevpKeepMasksOnSolidAndPaintedFillsAndAllowMaskedGenerators() {
        val masked = document.copy(layers = listOf(
            solid.copy(node = solid.node.copy(maskEnabled = true, maskOpacity = 128)),
            painted.copy(node = painted.node.copy(maskEnabled = false, maskLocked = true, maskName = "Detail")),
        ))
        save(ORA, masked)
        codec.open(file).use { zip ->
            val opened = codec.readManifest(zip, ORA)
            assertTrue(opened.editable)
            assertEquals(masked, opened.document)
            assertEquals(listOf("data/mask0.png", "data/mask1.png"), opened.sources.map { it.maskPath })
        }
        save(REVP, masked)
        codec.open(file).use { zip ->
            val opened = codec.readManifest(zip, REVP)
            assertTrue(opened.editable)
            val first = masked.layers.first()
            val marked = first.copy(node = first.node.copy(kind = LayerKind.PaintedFill))
            assertEquals(masked.copy(layers = listOf(marked, masked.layers.last())), opened.document)
            assertEquals(listOf("layer_002.png", "layer_004.png"), opened.sources.map { it.maskPath })
        }
        for (layer in masked.layers) {
            assertTrue(layer.node.revpCompatible)
            val generator = layer.node.copy(kind = LayerKind.Pattern, argument = (1 shl 16) or 1)
            assertTrue(generator.revpCompatible)
            codec.limits.validate(document.copy(layers = listOf(solid, layer.copy(node = generator))))
            val clone = generator.copy(kind = LayerKind.Clone, argument = 0)
            assertFalse(clone.revpCompatible)
            assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> {
                codec.limits.validate(document.copy(layers = listOf(solid, layer.copy(node = clone))))
            }.issue)
        }
    }

    @Test fun revpExportsBothAsPaintLayersWithUnsignedColorAndFullPixels() {
        save(REVP)
        codec.open(file).use { zip ->
            val tree = JdkProjectXml.read(zip.readEntry("layers.xml"), "layers").children("paintlayer", 3)
            val layers = RevpManifest.read(zip)!!.json.getJSONArray("layers")
            assertFalse(tree[0].hasAttribute("is_fill"))
            for (i in 1..2) {
                assertEquals(2, layers.getJSONObject(i).getInt("nodeType"))
                assertEquals("1", tree[i].getAttribute("is_fill"))
                assertEquals(REVP.layerPath(i), tree[i].getAttribute("filename"))
            }
            assertEquals("4294967295", tree[1].getAttribute("fill_color"))
            assertEquals("2164195328", tree[2].getAttribute("fill_color"))
            val result = codec.readManifest(zip, REVP)
            assertTrue(result.syntheticPaper && result.editable)
            val first = solid.copy(node = LayerNode(LayerKind.PaintedFill, argument = -1))
            assertEquals(document.copy(layers = listOf(first, painted)), result.document)
            assertEquals(listOf("layer_001.png", "layer_002.png"), result.sources.map { it.path })
        }
    }

    // Construct the two independent representations emitted by ReverieCoreIO and ReverieCoreLayerIO.
    private val marker = "is_fill='1' fill_color='2164195328'"
    private fun android(attributes: String? = marker, type: Int = 2, tag: String = "paintlayer"): RasterProject {
        val meta = """{"version":1,"appName":"ReveriePaint","width":2,"height":1,"selectedLayerIndex":1,
            "layers":[{"name":"Paper","nodeType":0,"background":true},
                      {"name":"Ink","nodeType":$type,"background":false}]}"""
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.entry("meta.json", meta.encodeToByteArray())
            if (attributes != null) {
                val xml = """<layers>
                    <paintlayer name="Paper" filename="layer_000.png" background="1" locked="1" alpha_locked="1"/>
                    <$tag name="Ink" filename="layer_001.png" $attributes/>
                    </layers>"""
                zip.entry("layers.xml", xml.encodeToByteArray())
            }
            zip.entry("layer_000.png", png(-1, -1))
            zip.entry("layer_001.png", png(color, 0))
        }
        return codec.open(file).use { codec.readManifest(it, REVP) }
    }

    @Test fun androidMarkedPaintKeepsItsLastFillColorIndependentOfItsPixels() {
        val result = android()
        assertFalse(result.editable)
        assertEquals(painted, result.document.layers[1])
        assertEquals("layer_001.png", result.sources[1].path)
        val node = painted.node
        assertEquals(6, node.kind.code)
        assertTrue(node.fill && node.rasterizable && node.revpCompatible)
        assertFalse(node.paint)
        assertEquals(0, android("is_fill='1' fill_color='0'").document.layers[1].node.argument)
    }

    @Test fun revpRejectsConflictingTypesAndInvalidOrMissingFillMetadata() {
        for (attributes in listOf(
            null, "", "is_fill='1'", "fill_color='0'", "is_fill='0' fill_color='0'", "is_fill='01' fill_color='0'",
            "is_fill='1' fill_color='-1'", "is_fill='1' fill_color='4294967296'", "is_fill='1' fill_color='ff000000'",
            "$marker color_argb='1'", "$marker pattern_png='abc'", "$marker filter='reverie-f6'",
        )) {
            assertFailsWith<ProjectFormatException>(attributes) { android(attributes) }
        }
        assertFailsWith<ProjectFormatException> { android(type = 0) }
        assertFailsWith<ProjectFormatException> { android("fill_color='0'", type = 0) }
        for (color in listOf("-1", "4294967296", "0.5", "ff000000", "")) {
            assertFailsWith<ProjectFormatException> { android("color_argb='$color'", tag = "generatorlayer") }
        }
        val solid = android("color_argb='0'", tag = "generatorlayer")
        assertEquals(0, solid.document.layers[1].node.generatorColor)
        assertFalse(solid.editable)
        assertFailsWith<ProjectFormatException> { android(tag = "generatorlayer") }
    }

    @Test fun oraRejectsContradictoryOrMalformedFillColors() {
        for (color in listOf("'ffffffff' reverie:fill-argb='ffffffff'", "'fffffffff'", "'-0000001'", "'zzzzzzzz'")) {
            val xml = """<image xmlns:reverie="$EXTENSION" w="2" h="1"><stack>
                <layer src="data/layer0.png" reverie:paint-fill-argb=$color/></stack></image>"""
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.entry("mimetype", ORA.mime.encodeToByteArray())
                zip.entry("stack.xml", xml.encodeToByteArray())
                zip.entry(ORA.layerPath(0), png(-1, 0))
            }
            assertFailsWith<ProjectFormatException>(color) {
                codec.open(file).use { codec.readManifest(it, ORA) }
            }
        }
    }
}
