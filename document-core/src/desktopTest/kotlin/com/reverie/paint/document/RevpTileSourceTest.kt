// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.parsePanelMetas
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.json.JSONObject

/** Mirrors the Android RVT1 writer, including unaligned origins and physical mask rows. */
class RevpTileSourceTest {
    private val file = Files.createTempFile("无限画布", ".revp").toFile()
    private val limits = RasterLimits(8192, 1_048_576, 8, 3_145_728, 128)
    private val codec = ProjectArchiveCodec(limits, JdkProjectXml)
    private val metadata = """
        {"appName":"ReveriePaint","version":2,"infiniteCanvas":true,"canvasWidth":3,"canvasHeight":2,
         "width":0,"height":0,"backgroundArgb":4279383126,"selectedLayerIndex":2,"layerCount":3,
         "layers":[
          {"index":0,"name":"纸","visible":false,"background":true,"locked":true,"alphaLocked":true},
          {"index":1,"name":"Ink","visible":false},
          {"index":2,"name":"边缘","nodeType":10,"depth":1,"opacity":0.4,"locked":true}],
         "storedSelections":[{"id":"one","name":"保存","file":"selections/selection_000.tiles"}]}
    """.trimIndent()
    private val tree = """
        <layers raster="tiles-v1">
          <paintlayer name="纸" filename="layer_000.tiles" visible="0" background="1" locked="1" alpha_locked="1"/>
          <paintlayer name="Ink" filename="layer_001.tiles" visible="0" x="-14" y="8">
            <transparencymask name="边缘" filename="layer_002.tiles" opacity="102" locked="1"/>
          </paintlayer>
        </layers>
    """.trimIndent()

    @AfterTest fun cleanup() {
        file.delete()
    }

    private data class Tile(val x: Int, val y: Int, val sample: Int, val at: Int = 0)

    private fun part(vararg tiles: Tile, bpp: Int = 4, default: Int = 0, next: Boolean = false): ByteArray {
        val bytes = ByteBuffer.allocate(6 + bpp + tiles.size * (8 + 4096 * bpp)).order(ByteOrder.LITTLE_ENDIAN)
        fun write(value: Int) {
            if (bpp == 1) bytes.put(value.toByte()) else bytes.putInt(value)
        }
        bytes.put("RVT1".toByteArray()).put(bpp.toByte()).put(if (next) 1 else 0)
        write(default)
        for (tile in tiles) {
            bytes.putInt(tile.x).putInt(tile.y)
            repeat(4096) { write(if (it == tile.at) tile.sample else default) }
        }
        return bytes.array()
    }

    private fun archive(
        vararg entries: Pair<String, ByteArray?>, meta: String = metadata, xml: String = tree,
    ) {
        val files = mapOf(
            "meta.json" to meta.toByteArray(), "layers.xml" to xml.toByteArray(),
            "layer_000.tiles" to part(), "layer_001.tiles" to part(), "layer_002.tiles" to part(bpp = 1),
            "selections/selection_000.tiles" to part(Tile(0, 0, 255), bpp = 1),
        ) + entries
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, bytes) in files) {
                if (bytes == null) continue
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    private fun read(reader: ProjectArchiveCodec = codec) = reader.openRevp(file).use { zip ->
        checkNotNull(reader.readRevpImport(zip).tiles).read()
    }

    @Test
    fun `editable panel borders and type follow the origin of the translated ink`() {
        val page = """{"borderWidth":4.5,"vGap":12}"""
        val item = """{"panelId":1,"drawId":-6121695107672345678,"cropEnabled":true,""" +
            """"quad":{"corners":[[-2,0],[3,0],[0,4]]}}"""
        val meta = """
            {"version":2,"appName":"ReveriePaint","width":0,"height":0,"canvasWidth":16,"canvasHeight":8,
             "infiniteCanvas":true,"backgroundArgb":4294967295,"selectedLayerIndex":3,"layerCount":4,
             "activeTextLayers":[{"layerId":123,"layerIndex":3,"items":[{"text":"Hi","posX":-1.5,"posY":3}]}],
             "layers":[
              {"name":"Paper","index":0,"background":true,"locked":true,"alphaLocked":true},
              {"name":"Page","index":1,"isGroup":true,"nodeType":1},
              {"name":"Group","index":2,"isGroup":true,"nodeType":1,"depth":1},
              {"name":"Text","index":3,"depth":2}]}
        """.trimIndent()
        val xml = """
            <layers raster="tiles-v1">
              <paintlayer name="Paper" filename="layer_000.tiles" background="1" alpha_locked="1" locked="1"/>
              <group name="Page" panel='$page'>
                <group name="Group" panel='$item'>
                  <paintlayer name="Text" filename="layer_003.tiles"/>
                </group>
              </group>
            </layers>
        """.trimIndent()
        archive(
            "layer_001.tiles" to null, "layer_002.tiles" to null, "selections/selection_000.tiles" to null,
            "layer_003.tiles" to part(Tile(-5, -3, -1)), meta = meta, xml = xml,
        )
        val result = read()
        assertEquals(21, result.document.width)
        assertEquals(11, result.document.height)
        val layers = result.document.layers
        assertEquals(listOf("Paper", "Text", "Group", "Page"), layers.map { it.name })
        assertEquals(1, result.document.active)
        assertEquals(page, layers[3].node.panelJson)
        val panel = parsePanelMetas(checkNotNull(layers[2].node.panelJson)).single()
        assertEquals(-6121695107672345678L, panel.drawId)
        assertEquals(3f, panel.quad.corners.first().x)
        assertEquals(3f, panel.quad.corners.first().y)
        val text = layers[1].node.textItems.single()
        assertEquals(3.5f, text.posX)
        assertEquals(6f, text.posY)
        assertEquals(-1, result.pixels[1][0])
    }

    @Test
    fun `unbounded coordinates move all planes together without counting transparent tile padding`() {
        val color = 0x804025c1.toInt()
        archive(
            "layer_001.tiles" to part(Tile(-66, -64, color, at = 4095)),
            "layer_002.tiles" to part(Tile(5, 0, 127), bpp = 1, default = 255),
            "selections/selection_000.tiles" to part(Tile(-2, 3, 203), bpp = 1),
        )
        val transfer = read()
        val document = transfer.document
        assertEquals(9, document.width)
        assertEquals(5, document.height)
        assertEquals(1, document.active)
        assertEquals(2, document.layers.size)
        val paper = document.layers.first()
        assertTrue(paper.isBackground && paper.locked && paper.alphaLocked && !paper.visible)
        assertContentEquals(IntArray(45) { 0xff123456.toInt() }, transfer.pixels[0])
        val host = document.layers.last()
        assertFalse(host.visible)
        assertTrue(host.node.maskSelected && host.node.maskLocked && !host.node.maskDefaultBlack)
        assertEquals(102, host.node.maskOpacity)
        assertContentEquals(IntArray(45).apply { this[0] = color }, transfer.pixels[1])
        assertContentEquals(IntArray(45) { -1 }.apply { this[17] = 0xff7f7f7f.toInt() }, transfer.masks!![1])
        assertContentEquals(ByteArray(45).apply { this[37] = 203.toByte() }, transfer.selectionMasks.single())
    }

    @Test
    fun `default fills survive empty streams and finite overwrite readers still refuse version two`() {
        archive(
            "layer_001.tiles" to part(default = 0x40102030),
            "selections/selection_000.tiles" to part(bpp = 1, default = 255),
        )
        codec.openRevp(file).use { zip ->
            assertFailsWith<ProjectFormatException> { codec.readRevpProject(zip) }
            assertFailsWith<ProjectFormatException> { codec.readManifest(zip, RasterFormat.REVP) }
            val result = codec.readRevpImport(zip)
            assertFalse(result.project.editable)
            val transfer = checkNotNull(result.tiles).read()
            assertEquals(3, transfer.document.width)
            assertEquals(2, transfer.document.height)
            assertTrue(transfer.document.layers[1].node.maskDefaultBlack)
            assertContentEquals(IntArray(6) { 0x40102030 }, transfer.pixels[1])
            assertContentEquals(IntArray(6) { 0xff000000.toInt() }, transfer.masks!![1])
            assertContentEquals(ByteArray(6) { -1 }, transfer.selectionMasks.single())
        }
    }

    private val first get() = part(*Array(64) { Tile(it * 64, 0, 0x73122334) }, next = true)

    @Test
    fun `the sixty fifth tile uses the next sequential part and can cancel between parts`() {
        archive("layer_001.tiles" to first, "layer_001.tiles.1" to part(Tile(4096, 0, -1)))
        val transfer = read()
        assertEquals(4097, transfer.document.width)
        assertEquals(-1, transfer.pixels[1][4096])
        assertEquals(0x73122334, transfer.pixels[1][4032])
        codec.openRevp(file).use { zip ->
            val source = checkNotNull(codec.readRevpImport(zip).tiles)
            var count = 0
            assertFailsWith<CancellationException> {
                source.read { if (++count == 3) throw CancellationException() }
            }
        }
    }

    @Test
    fun `directory inspection leaves payloads untouched and import checks every header and record`() {
        val original = part(Tile(0, 0, -1))
        for (broken in listOf(
            original.clone().apply { this[0] = 0 }, original.clone().apply { this[4] = 1 },
            original.clone().apply { this[5] = 2 }, original.clone().apply { this[5] = 1 },
            part(Tile(Int.MAX_VALUE, 0, -1)), part(Tile(1, 1, 1), Tile(2, 2, 2)),
        )) {
            archive("layer_001.tiles" to broken)
            codec.openRevp(file).use { zip ->
                val source = checkNotNull(codec.readRevpImport(zip).tiles)
                assertFailsWith<ProjectFormatException> { source.read() }
            }
        }
    }

    @Test
    fun `broken chains extra planes mismatched defaults and unexpected paper are never dropped`() {
        val chunk = first
        for (extra in listOf(
            arrayOf("layer_001.tiles" to null),
            arrayOf("layer_001.tiles" to chunk),
            arrayOf("layer_001.tiles" to chunk, "layer_001.tiles.1" to part()),
            arrayOf("layer_001.tiles" to chunk, "layer_001.tiles.1" to part(Tile(4096, 0, 1), default = 3)),
            arrayOf("layer_001.tiles" to chunk, "layer_001.tiles.1" to part(Tile(4032, 0, 1))),
            arrayOf("layer_001.tiles" to chunk, "layer_001.tiles.2" to part(Tile(4096, 0, 1))),
            arrayOf("layer_001.tiles" to chunk.clone().apply { this[5] = 0 },
                "layer_001.tiles.1" to part(Tile(4096, 0, 1))),
            arrayOf("layer_001.tiles.1" to part(Tile(0, 0, 1))),
            arrayOf("layer_001.tiles" to part().copyOf(11)),
            arrayOf("layer_002.tiles" to part(bpp = 1, default = 64)),
            arrayOf("layer_000.tiles" to part(Tile(0, 0, -1))),
            arrayOf("layer_001.png" to part()),
            arrayOf("selections/selection_000.tiles" to part(bpp = 1)),
            arrayOf("selections/selection_000.tiles" to null),
        )) {
            archive(*extra)
            assertFailsWith<ProjectFormatException> { read() }
        }
    }

    @Test
    fun `the original frame must fit and newly exposed pixels count against all budgets`() {
        val small = ProjectArchiveCodec(limits.copy(maxSide = 3), JdkProjectXml)
        archive("layer_001.tiles" to part(Tile(-61, -62, -1, at = 4095)))
        assertEquals(-1, read(small).pixels[1][5])
        archive("layer_002.tiles" to part(Tile(3, 0, 1), bpp = 1))
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> { read(small) }.issue)
        val total = ProjectArchiveCodec(limits.copy(maxTotalPixels = 23), JdkProjectXml)
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> { read(total) }.issue)
        archive("selections/selection_000.tiles" to part(Tile(0, -800000, 1), bpp = 1))
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> { read() }.issue)
    }

    @Test
    fun `bad v2 declarations and animations cannot opt a project into the static path`() {
        for (key in listOf("canvasWidth", "canvasHeight", "backgroundArgb", "appName")) {
            archive(meta = JSONObject(metadata).apply { remove(key) }.toString())
            assertFailsWith<ProjectFormatException> { read() }
        }
        for ((key, value) in listOf(
            "backgroundArgb" to -1, "version" to 1, "infiniteCanvas" to false, "width" to 3, "colorDepth" to 16,
        )) {
            archive(meta = JSONObject(metadata).put(key, value).toString())
            assertFailsWith<ProjectFormatException> { read() }
        }
        archive(meta = metadata.replace("\"name\":\"Ink\"", "\"name\":\"Ink\",\"animated\":true,\"keyframes\":[0]"))
        assertFailsWith<ProjectFormatException> { read() }
        for (xml in listOf(tree.replace("tiles-v1", "tiles-v2"), tree.replace("001.tiles", "001.png"))) {
            archive(xml = xml)
            assertFailsWith<ProjectFormatException> { read() }
        }
    }
}
