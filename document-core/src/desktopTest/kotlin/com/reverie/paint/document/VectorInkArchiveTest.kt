// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.RasterFormat.ORA
import com.reverie.paint.document.RasterFormat.REVP
import com.reverie.paint.document.ink.InkCodec
import com.reverie.paint.document.ink.InkDrawing
import com.reverie.paint.document.ink.InkPoint
import com.reverie.paint.document.ink.InkStroke
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.zip.ZipOutputStream
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VectorInkArchiveTest {
    private val codec = ProjectArchiveCodec(RasterLimits(64, 4096, 32, 131072, 128), JdkProjectXml)
    private val file = Files.createTempFile("vector-ink", ".zip").toFile()
    private val paint = RasterLayer("Paint", true, 255)
    private val ink = RasterLayer("Ink", true, 221, node = LayerNode(LayerKind.Vector))
    private val child = ink.copy(node = ink.node.copy(
        depth = 1, maskEnabled = false, maskSelected = true, maskName = "Ink mask", maskOpacity = 91,
    ))
    private val panel = RasterLayer("Panel", true, 255, node = LayerNode(
        LayerKind.Group, maskEnabled = true, maskName = "Crop",
        panelJson = """{"panelId":2,"cropEnabled":true,"quad":{"corners":[[0,0],[8,0],[8,8],[0,8]]}}""",
    ))
    private val document = RasterDocument(8, 8, listOf(child, panel, paint, ink), 0)

    @AfterTest fun close() {
        file.delete()
    }

    private fun binary(index: Int): ByteArray {
        val stroke = InkStroke(0xff001100.toInt() + index, listOf(InkPoint(1f, 2f, 3f, .8f)))
        return InkCodec.encode(InkDrawing(listOf(stroke)))
    }

    /** PNG contents are opaque to this codec. Each byte below identifies one distinct projection or mask. */
    private fun save(
        format: RasterFormat, doc: RasterDocument = document, timeline: RasterTimeline? = null,
        existingPaper: Boolean = false, inkBytes: (Int) -> ByteArray = ::binary,
    ) {
        val rows = doc.revpLayerIndices(existingPaper)
        val masks = doc.revpMaskIndices(existingPaper)
        ZipOutputStream(file.outputStream()).use { zip ->
            if (timeline == null) codec.writeManifest(zip, format, doc, RasterMetadata(), existingPaper)
            else codec.writeRevpTimelineManifest(zip, doc, RasterMetadata(), timeline, existingPaper)
            if (format == REVP && !existingPaper) zip.metadata(REVP.layerPath(0), byteArrayOf(-1))
            for ((index, layer) in doc.layers.withIndex()) {
                val row = if (format == REVP) rows[index] else index
                if (format.hasLayerPixels(layer.node)) zip.metadata(format.layerPath(row), byteArrayOf(index.toByte()))
                if (layer.node.vector) {
                    zip.metadata(if (format == REVP) revpInkPath(row) else oraInkPath(index), inkBytes(index))
                }
                if (layer.node.hasMask) {
                    val path = if (format == REVP) REVP.layerPath(masks[index]) else oraMaskPath(index)
                    zip.metadata(path, byteArrayOf((index + 40).toByte()))
                }
            }
            for (track in timeline?.tracks.orEmpty()) for (key in track.frames) {
                zip.metadata(doc.revpFramePath(existingPaper, track.layer, key.time), byteArrayOf(key.time.toByte()))
            }
        }
    }

    @Test fun panelAndInkMasksKeepDistinctPathsAcrossRepeatedRevpAndOraSaves() {
        var doc = document
        for (format in listOf(REVP, ORA, REVP)) {
            save(format, doc)
            codec.open(file).use { zip ->
                val restored = codec.readManifest(zip, format)
                assertTrue(restored.editable)
                assertEquals(document, restored.document)
                val first = restored.sources[0]
                val last = restored.sources[3]
                assertEquals(if (format == REVP) "ink/2.bin" else "data/ink0.bin", first.inkPath)
                assertEquals(if (format == REVP) "ink/6.bin" else "data/ink3.bin", last.inkPath)
                assertContentEquals(binary(0), zip.readEntry(assertNotNull(first.inkPath)))
                assertContentEquals(binary(3), zip.readEntry(assertNotNull(last.inkPath)))
                assertNull(first.inlineInk)
                assertNull(restored.sources[2].inkPath)
                assertContentEquals(byteArrayOf(0), zip.readEntry(first.path))
                assertContentEquals(byteArrayOf(40), zip.readEntry(assertNotNull(first.maskPath)))
                assertContentEquals(byteArrayOf(41), zip.readEntry(assertNotNull(restored.sources[1].maskPath)))
                if (format == REVP) {
                    val rows = assertNotNull(RevpManifest.read(zip)).json.getJSONArray("layers")
                    assertEquals(4, rows.getJSONObject(2).getInt("nodeType"))
                    assertEquals(4, rows.getJSONObject(6).getInt("nodeType"))
                    val tree = zip.readEntry("layers.xml").decodeToString()
                    assertTrue("ink_id=\"2\"" in tree && "ink_id=\"6\"" in tree)
                    assertFalse("vector_ink" in tree)
                } else {
                    val tree = zip.readEntry("stack.xml").decodeToString()
                    assertTrue("reverie:ink-src=\"data/ink0.bin\"" in tree)
                }
                doc = restored.document
            }
        }
    }

    @Test fun fullStackOfInkLayersCanEachHaveOneSidecar() {
        val layers = List(codec.limits.maxLayers) { ink.copy(name = "Ink $it") }
        val doc = RasterDocument(8, 8, layers, 0)
        for (format in listOf(REVP, ORA)) {
            save(format, doc)
            codec.open(file).use { zip ->
                val restored = codec.readManifest(zip, format)
                assertTrue(restored.editable)
                assertEquals(doc, restored.document)
                assertEquals(layers.size, restored.sources.mapNotNull { it.inkPath }.distinct().size)
            }
        }
    }

    @Test fun staticInkCanCoexistWithAnimationButCannotOwnARasterTrack() {
        val keys = listOf(RasterKeyframe(0), RasterKeyframe(3))
        val timeline = RasterTimeline(12, 0, 3, 0, listOf(RasterTrack(2, keys)), foregroundLayer = 3)
        save(REVP, timeline = timeline)
        codec.openRevp(file).use { zip ->
            val (project, restored) = codec.readRevpProject(zip)
            assertTrue(project.editable)
            assertEquals(document, project.document)
            assertEquals("ink/6.bin", project.sources[3].inkPath)
            assertEquals(3, assertNotNull(restored).foregroundLayer)
            assertEquals(2, restored.tracks.single().layer)
            assertEquals("frame_005_00003.png", restored.tracks.single().frames.last().path)
        }
        val vectorTrack = timeline.copy(tracks = listOf(RasterTrack(0, keys)))
        assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> {
            save(REVP, timeline = vectorTrack)
        }.issue)
    }

    @Test fun layeredWritersRejectInkBeforeRequestingAnyPixels() {
        val doc = RasterDocument(8, 8, listOf(paint, ink), 0)
        val out = ByteArrayOutputStream()
        assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> {
            writePsd(out, codec.limits, doc, { _, _ -> error("pixels") }, { error("projection") })
        }.issue)
        assertEquals(0, out.size())
        ZipOutputStream(out).use { zip ->
            assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> {
                codec.writeKra(zip, doc, RasterMetadata(), IntArray(64)) { _, _, _ -> error("pixels") }
            }.issue)
            assertEquals(0, out.size())
        }
    }

    private val meta = """
        {"version":1,"appName":"ReveriePaint","width":8,"height":8,"selectedLayerIndex":1,
         "layers":[{"name":"Paper","index":0,"nodeType":0,"background":true,"locked":true,"alphaLocked":true},
           {"name":"Ink","index":1,"nodeType":4,"isStrokeLayer":false,"strokeSize":6,"strokeColor":4278190080,
            "strokePosition":0,"strokeOpacity":100}]}
    """.trimIndent()
    private val tree = """
        <layers>
          <paintlayer name="Paper" filename="layer_000.png" background="1" locked="1" alpha_locked="1"/>
          <paintlayer name="Ink" filename="layer_001.png" x="-7" y="13" ink_id="1"/>
        </layers>
    """.trimIndent()

    private fun android(
        xml: String? = tree, json: String = meta, sidecar: ByteArray? = binary(1), projection: Boolean = true,
    ): RasterProject {
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.metadata("meta.json", json.encodeToByteArray())
            if (xml != null) zip.metadata("layers.xml", xml.encodeToByteArray(), MAX_REVP_TREE_BYTES)
            zip.metadata("layer_000.png", byteArrayOf(0))
            if (projection) zip.metadata("layer_001.png", byteArrayOf(1))
            if (sidecar != null) zip.metadata("ink/1.bin", sidecar)
        }
        return codec.open(file).use { codec.readRevpProject(it).project }
    }

    @Test fun androidUsesCanvasCoordinatesAndAllowsOnlySaveAs() {
        val project = android()
        assertFalse(project.editable)
        assertTrue(project.document.canUseRevpBackground())
        assertTrue(project.document.layers[1].node.vector)
        assertEquals(LayerSource("layer_001.png", inkPath = "ink/1.bin"), project.sources[1])
        assertEquals(1, project.document.active)
    }

    @Test fun legacyInlineStrokeSurvivesMigrationToASeparateEntryWithExistingPaper() {
        // Big-endian QDataStream version 1. The Base64 attribute alone exceeds the ordinary XML limit.
        val count = MAX_MANIFEST_BYTES / 16
        val bytes = ByteBuffer.allocate(16 + 12 * count).apply {
            putInt(1).putInt(1).putInt(0xff112233.toInt()).putInt(count)
            repeat(count) { putFloat(1f).putFloat(2f).putFloat(3f) }
        }.array()
        InkCodec.validate(bytes)
        val old = tree.replace("ink_id=\"1\"", "vector_ink='${Base64.encode(bytes)}'")
        val project = android(xml = old, sidecar = null)
        assertTrue(project.document.layers[1].node.vector)
        assertNull(project.sources[1].inkPath)
        assertContentEquals(bytes, project.sources[1].inlineInk)
        save(REVP, project.document, existingPaper = true) { bytes }
        codec.open(file).use { zip ->
            val copy = codec.readManifest(zip, REVP)
            assertTrue(copy.editable)
            assertEquals(project.document, copy.document)
            assertNull(copy.sources[1].inlineInk)
            assertContentEquals(bytes, zip.readEntry(assertNotNull(copy.sources[1].inkPath)))
        }
        val wrongHost = "<layers><group vector_ink='${Base64.encode(bytes)}'/></layers>".encodeToByteArray()
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
            wrongHost.checkRevpTreeSize(1)
        }.issue)
    }

    @Test fun damagedOrAmbiguousRevpNeverFallsBackToPlainPaint() {
        fun reject(body: () -> Unit) = assertFailsWith<ProjectFormatException> { body() }
        reject { android(xml = null) }
        reject { android(projection = false) }
        reject { android(sidecar = null) }
        reject { android(sidecar = byteArrayOf()) }
        reject { android(json = meta.replace("\"nodeType\":4", "\"nodeType\":0")) }
        reject { android(json = meta.replace("\"nodeType\":4", "\"nodeType\":4,\"ink_id\":1")) }
        reject { android(xml = tree.replace("<layers>", "<layers ink_id='1'>")) }
        reject { android(xml = tree.replace("background=\"1\"", "background='1' ink_id='0'")) }
        val inline = "vector_ink='AAAAAQAAAAA='"
        val marker = "ink_id=\"1\""
        for (bad in listOf("", "ink_id='0'", "ink_id='01'", "ink_id='../1'", "$marker $inline", inline)) {
            reject { android(xml = tree.replace(marker, bad)) }
        }
        for (bad in listOf("", "AA=", "xxxx***=", "AAB=", "////!")) {
            reject { android(xml = tree.replace(marker, "vector_ink='$bad'"), sidecar = null) }
        }
    }

    @Test fun oraExtensionRejectsWrongNamespaceMixedKindsAndReboundPaths() {
        fun open(attr: String, namespace: String = EXTENSION) {
            val xml = """<image w="8" h="8" xmlns:reverie="$namespace">
                <stack><layer name="Ink" src="data/layer0.png" $attr/></stack></image>"""
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.writeMimeType(ORA.mime)
                zip.metadata("stack.xml", xml.encodeToByteArray())
                zip.metadata("data/layer0.png", byteArrayOf(0))
                zip.metadata("data/ink0.bin", binary(0))
            }
            codec.open(file).use { codec.readManifest(it, ORA) }
        }
        val marker = "reverie:ink-src='data/ink0.bin'"
        open(marker)
        assertFailsWith<ProjectFormatException> { open(marker, "urn:unrelated") }
        for (bad in listOf(
            "", "reverie:ink-src='data/ink1.bin'", "reverie:ink-src='data/layer0.png'",
            "$marker reverie:fill-argb='ffffffff'", "$marker reverie:stroke='3,ff101010,1,50'",
            "$marker reverie:mask-src='data/ink0.bin' reverie:mask-enabled='true'", "$marker x='1'",
        )) assertFailsWith<ProjectFormatException>(bad) { open(bad) }
    }
}
