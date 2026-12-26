// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.JdkProjectXml
import com.reverie.paint.document.readEntry
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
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
        assertEquals(Core.BLEND_MODES.toSet(), archiveCodec.limits.blendModes)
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
            val reopened = IntArray(1)
            assertTrue(Core.render(reopened))
            assertContentEquals(composite, reopened)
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
            "\"isGroup\":true", "\"blendMode\":\"hue\"", "\"clipped\":true",
            "\"nodeType\":8", "\"animated\":true", "\"keyframes\":[1]", "\"alphaInherited\":true",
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
    fun `OpenRaster rejects XML entities groups unsupported blends and oversized embedded layers`() {
        assertTrue(Core.newDocument(2, 2))
        val file = File(directory, "unsafe.ora")
        val layer = """<layer src="ink.png" name="test"/>"""
        val stack = """<image w="2" h="2"><stack>$layer</stack></image>"""
        val doctype = """<!DOCTYPE image [<!ENTITY external SYSTEM "file:///unreachable">]>"""
        val mime = "mimetype" to "image/openraster".toByteArray()
        for (xml in listOf(
            doctype + stack.replace("test", "&external;"),
            stack.replace(layer, "<stack>$layer</stack>"),
            stack.replace("test", "x".repeat(Core.MAX_NAME_LENGTH + 1)),
            stack.replace("/>", """ composite-op="svg:hue"/>"""),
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
