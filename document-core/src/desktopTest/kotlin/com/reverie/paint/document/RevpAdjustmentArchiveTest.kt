// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.test.*
import org.json.JSONObject

/** Independent Android v1 fixture. Neither the REVP writer nor the desktop adjustment encoder builds it. */
class RevpAdjustmentArchiveTest {
    private val codec = ProjectArchiveCodec(RasterLimits(64, 4096, 8, 32768, 128), JdkProjectXml)
    private val format = RasterFormat.REVP
    private val original = Files.createTempFile("android-adjustment", ".revp").toFile()

    @AfterTest fun cleanup() {
        original.delete()
    }

    // ReverieCoreIO.cpp writes the full array, including the non-raster layer at index 2.
    // The extra fields come from PaintViewModelProjects and must never grant overwrite permission.
    private val meta = """
        {
          "version":1, "appName":"ReveriePaint", "width":2, "height":1, "colorMode":"RGB",
          "colorDepth":8, "xRes":1, "yRes":1, "createdTime":1700000000000,
          "modifiedTime":"2026-06-06T12:34:56", "dpi":300, "strokeCount":5, "elapsedSeconds":19,
          "pigment_mixing":false, "pigment_version":1, "layer_comps":{"items":[]},
          "active3DLayers":[], "activeTextLayers":[], "collapsedGroups":[], "collapsedPanels":[],
          "selectedLayerIndex":2, "activeLayerIndex":2, "layerCount":4,
          "layers":[
            {"index":0,"name":"背景","visible":true,"opacity":1,"blendMode":"normal",
             "locked":true,"alphaLocked":true,"clipped":false,"alphaInherited":false,
             "isGroup":false,"depth":0,"colorLabel":0,"background":true,"isStrokeLayer":false,
             "strokeSize":6,"strokeColor":4278190080,"strokePosition":0,"strokeOpacity":100,"nodeType":0},
            {"index":1,"name":"墨","visible":true,"opacity":1,"blendMode":"normal",
             "locked":false,"alphaLocked":false,"clipped":false,"alphaInherited":false,
             "isGroup":false,"depth":0,"colorLabel":0,"background":false,"isStrokeLayer":false,
             "strokeSize":6,"strokeColor":4278190080,"strokePosition":0,"strokeOpacity":100,"nodeType":0},
            {"index":2,"name":"调整 & 色彩","visible":true,"opacity":0.5019607843137255,"blendMode":"normal",
             "locked":false,"alphaLocked":false,"clipped":false,"alphaInherited":false,
             "isGroup":false,"depth":0,"colorLabel":4,"background":false,"isStrokeLayer":false,
             "strokeSize":6,"strokeColor":4278190080,"strokePosition":0,"strokeOpacity":100,"nodeType":3},
            {"index":3,"name":"高光","visible":false,"opacity":1,"blendMode":"normal",
             "locked":false,"alphaLocked":false,"clipped":false,"alphaInherited":false,
             "isGroup":false,"depth":0,"colorLabel":0,"background":false,"isStrokeLayer":false,
             "strokeSize":6,"strokeColor":4278190080,"strokePosition":0,"strokeOpacity":100,"nodeType":0}
          ]
        }
    """.trimIndent()

    private val adjustmentId = "191db38a-0575-40d1-957f-ce983d201aa2"
    private fun params(id: Int, a: String, b: String = "0", c: String = "0", d: String = "0") =
        "filter=\"reverie-f$id\" p1=\"$a\" p2=\"$b\" p3=\"$c\" p4=\"$d\""

    private val invert = params(6, "75")

    // ReverieCoreLayerIO.cpp writes filter attributes instead of a filename. The next index stays 003.
    private fun tree(filter: String = invert) = """
        <?xml version="1.0"?>
        <layers>
         <paintlayer name="背景" visible="1" opacity="255" compositeop="normal" locked="1" alpha_locked="1"
          clipped="0" inherit_alpha="0" color_label="0" x="0" y="0" background="1"
          uuid="d4054681-4b72-46b2-b289-fec99710ae61" filename="layer_000.png"/>
         <paintlayer name="墨" visible="1" opacity="255" compositeop="normal" locked="0" alpha_locked="0"
          clipped="0" inherit_alpha="0" color_label="0" x="0" y="0" background="0"
          uuid="f364def7-32da-491b-bd50-256a803536fe" filename="layer_001.png"/>
         <adjustmentlayer name="调整 &amp; 色彩" visible="1" opacity="128" compositeop="normal" locked="0" alpha_locked="0"
          clipped="0" inherit_alpha="0" color_label="4" x="0" y="0" background="0"
          uuid="$adjustmentId" $filter/>
         <paintlayer name="高光" visible="0" opacity="255" compositeop="normal" locked="0" alpha_locked="0"
          clipped="0" inherit_alpha="0" color_label="0" x="0" y="0" background="0"
          uuid="2196431d-a4ed-43cd-85b4-2b1c28a67134" filename="layer_003.png"/>
        </layers>
    """.trimIndent()

    private fun png(left: Int, right: Int) = ByteArrayOutputStream().also {
        val image = BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, left)
        image.setRGB(1, 0, right)
        check(ImageIO.write(image, "png", it))
    }.toByteArray()

    private val layers = mapOf(
        "layer_000.png" to png(-1, -1),
        "layer_001.png" to png(0xff173e68.toInt(), 0),
        "layer_003.png" to png(0, -1),
    )

    private fun ZipOutputStream.entry(name: String, bytes: ByteArray) {
        putNextEntry(ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            crc = CRC32().apply { update(bytes) }.value
        })
        write(bytes)
        closeEntry()
    }

    private fun read(file: File) = codec.open(file).use { codec.readManifest(it, format) }

    private fun android(
        xml: String? = tree(), json: String = meta, images: Map<String, ByteArray> = layers,
    ): RasterProject {
        ZipOutputStream(original.outputStream()).use { zip ->
            zip.entry("mimetype", "application/x-reveriepaint".encodeToByteArray())
            zip.entry("meta.json", json.encodeToByteArray())
            if (xml != null) zip.entry("layers.xml", xml.encodeToByteArray())
            for ((name, pixels) in images) zip.entry(name, pixels)
        }
        return read(original)
    }

    @Test fun androidAdjustmentHasNoPngAndDoesNotShiftActiveLayerOrFollowingLayer() {
        val project = android()
        assertFalse(project.editable)
        assertFalse(project.syntheticPaper)
        val doc = project.document
        assertEquals(2, doc.active)
        assertEquals(listOf("背景", "墨", "调整 & 色彩", "高光"), doc.layers.map { it.name })
        assertTrue(doc.layers.first().isBackground)
        assertEquals(listOf("layer_000.png", "layer_001.png", "", "layer_003.png"), project.sources.map { it.path })
        val layer = doc.layers[doc.active]
        assertEquals(LayerNode(LayerKind.Adjustment, argument = LayerAdjustment.Invert.encode(listOf(75))), layer.node)
        assertEquals(128, layer.opacity)
        assertEquals(4, layer.colorLabel)
        assertEquals(adjustmentId, layer.uuid)
        assertFalse(doc.layers.last().visible)
        assertEquals(5, project.metadata.strokeCount)
        assertEquals(19L, project.metadata.elapsedSeconds)
    }

    @Test fun androidKernelParametersRetainSliderOrderUnitsAndFloatPrecision() {
        // LayerFilterPreview.adjustParamsOf sends kernel order. Qt writes ten significant digits.
        fun check(attributes: String, filter: LayerAdjustment, values: List<Int> = filter.defaults) {
            val doc = android(xml = tree(attributes)).document
            val node = doc.layers[doc.active].node
            assertEquals(filter.encode(values), node.argument, attributes)
        }
        check(params(0, "-15", "1.200000048", "0.8000000119", "1.100000024"), LayerAdjustment.Hsv, listOf(-15, 60, 40, 55))
        check(params(14, "3", "223", "1.234500051"), LayerAdjustment.Levels, listOf(3, 223, 12345))
        check(params(18, "40", "16", "1.5"), LayerAdjustment.Bloom)
        check(params(19, "45", "12", "10", "0.6000000238"), LayerAdjustment.DropShadow)
        check(params(22, "15", "0.5", "0.5"), LayerAdjustment.RadialBlur)
        check(params(29, "16777215", "20", "15"), LayerAdjustment.ColorToAlpha)
    }

    @Test fun androidLookupPrefixesAndBigEndianEditorTrailersMustAgree() {
        fun load(id: Int, bytes: ByteArray): LayerMapping? {
            val filter = params(id, "0") + " lut_b64=\"" + Base64.getEncoder().encodeToString(bytes) + "\""
            return android(xml = tree(filter)).document.layers[2].node.mapping
        }
        // AdjustmentLutEditor.encodeCurves writes planar RGB and four channels of (x, y) Float points.
        val curves = ByteBuffer.allocate(768 + 4 + 4 * 20).apply {
            put(ByteArray(768) { it.toByte() })
            putInt(0x52564c31)
            repeat(4) { putInt(2).putFloat(0f).putFloat(0f).putFloat(255f).putFloat(255f) }
        }.array()
        assertEquals(LayerMapping.Curves(), load(13, curves))
        assertEquals(LayerMapping.Curves(), load(13, curves.copyOf(768)))
        assertFailsWith<ProjectFormatException> { load(13, curves.copyOf(curves.size - 4)) }

        // A reversed red-to-blue ramp. Only the rendered prefix uses little-endian ARGB.
        val red = 0xffff0000.toInt()
        val blue = 0xff0000ff.toInt()
        val gradient = ByteBuffer.allocate(1024 + 12 + 16).apply {
            repeat(256) { put((255 - it).toByte()).put(0).put(it.toByte()).put((-1).toByte()) }
            putInt(0x52564c31).putInt(1).putInt(2)
            putFloat(0f).putInt(red).putFloat(1f).putInt(blue)
        }.array()
        val saved = assertIs<LayerMapping.Gradient>(load(30, gradient))
        assertTrue(saved.reverse)
        assertEquals(listOf(red, blue), saved.stops.map { it.colorArgb })
        assertEquals(blue, saved.table().first())
        assertEquals(red, saved.table().last())
        assertFailsWith<ProjectFormatException> { load(30, gradient.copyOf().apply { this[0] = 0 }) }
        assertFailsWith<ProjectFormatException> { load(30, gradient + byteArrayOf(0, 0, 0, 0)) }
        assertFailsWith<ProjectFormatException> {
            load(30, gradient.copyOf().also { ByteBuffer.wrap(it).putInt(1032, Int.MAX_VALUE) })
        }
    }

    @Test fun onlyTheDesktopCopyCanBecomeASaveTargetAndItRetainsTheNativeIndexGap() {
        val imported = android()
        val before = original.readBytes()
        val copy = Files.createTempFile("copy-adjustment", ".revp").toFile()
        try {
            ZipOutputStream(copy.outputStream()).use { zip ->
                codec.writeManifest(zip, format, imported.document, imported.metadata, useExistingPaper = true)
                for ((name, pixels) in layers) zip.entry(name, pixels)
            }
            codec.open(copy).use { zip ->
                val metadata = JSONObject(zip.readEntry("meta.json").decodeToString())
                assertEquals(3, metadata.getJSONArray("layers").getJSONObject(2).getInt("nodeType"))
                val xml = JdkProjectXml.read(zip.readEntry("layers.xml"), "layers")
                val adjustment = xml.getElementsByTagName("adjustmentlayer").item(0).attributes
                assertNull(adjustment.getNamedItem("filename"))
                assertEquals("reverie-f6", adjustment.getNamedItem("filter").nodeValue)
                assertEquals(75.0, adjustment.getNamedItem("p1").nodeValue.toDouble())
                assertNull(zip.getEntry("layer_002.png"))
                val saved = codec.readManifest(zip, format)
                assertTrue(saved.editable)
                assertEquals(imported.document, saved.document)
            }
            assertFalse(read(original).editable)
            assertContentEquals(before, original.readBytes())
        } finally {
            copy.delete()
        }
    }

    @Test fun refusesConflictingLayerTypesIndicesAndUnexpectedRasterPayloads() {
        assertFailsWith<ProjectFormatException> { android(xml = null) }
        assertFailsWith<ProjectFormatException> { android(json = meta.replace("\"nodeType\":3", "\"nodeType\":0")) }
        assertFailsWith<ProjectFormatException> { android(xml = tree().replace("adjustmentlayer", "paintlayer")) }
        assertFailsWith<ProjectFormatException> { android(xml = tree().replace("layer_003.png", "layer_001.png")) }
        assertFailsWith<ProjectFormatException> { android(xml = tree().replace("opacity=\"128\"", "opacity=\"255\"")) }
        assertFailsWith<ProjectFormatException> { android(xml = tree().replace("color_label=\"4\"", "color_label=\"1\"")) }
        assertFailsWith<ProjectFormatException> {
            android(xml = tree().replace("filename=\"layer_001.png\"", "$invert filename=\"layer_001.png\""))
        }
        assertFailsWith<ProjectFormatException> { android(xml = tree("$invert filename=\"layer_002.png\"")) }
        assertFailsWith<ProjectFormatException> { android(images = layers + ("layer_002.png" to png(0, 0))) }
        assertFailsWith<ProjectFormatException> { android(images = layers - "layer_003.png") }
        assertFailsWith<ProjectFormatException> {
            android(xml = tree().replace("$invert/>", "$invert><paintlayer filename=\"layer_001.png\"/></adjustmentlayer>"))
        }
    }

    @Test fun rejectsUnrecognizedFiltersNonFiniteValuesAndTruncatedLookupsBeforeInstallingLayers() {
        for (attributes in listOf(
            invert.replace("reverie-f6", "reverie-f99999"),
            invert.replace("reverie-f6", "foreign-f6"),
            invert.replace("75", "NaN"),
            invert.replace("75", "1e900"),
            invert.replace("75", "-1"),
            invert.replace("75", "101"),
            params(13, "0") + " lut_b64=\"AA==\"",
            params(30, "0") + " lut_b64=\"!!!\"",
            params(14, "100", "100", "1"),
            params(14, "0", "255", "1.23456"),
            params(19, "45", "12", "10", "1.5"),
            params(6, "75", "22"),
            invert + " lut_b64=\"AA==\"",
        )) {
            assertFailsWith<ProjectFormatException>(attributes) { android(xml = tree(attributes)) }
        }
    }
}
