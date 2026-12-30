// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.RasterFormat.ORA
import com.reverie.paint.document.RasterFormat.REVP
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.TypographyConfig
import java.nio.file.Files
import java.util.zip.ZipOutputStream
import kotlin.test.*
import org.json.JSONObject

class LayerStrokeArchiveTest {
    private val codec = ProjectArchiveCodec(RasterLimits(64, 4096, 8, 32768, 128), JdkProjectXml)
    private val file = Files.createTempFile("layer-stroke", ".zip").toFile()
    private val style = LayerStroke(13, 0x80ff0000.toInt(), 2, 41)
    private val ink = RasterLayer("Ink", true, 211, node = LayerNode(stroke = style))
    private val child = ink.copy(
        node = ink.node.copy(depth = 1, maskEnabled = true, maskName = "Outline", maskOpacity = 76),
        uuid = "23423ad9-aa68-42fb-a424-c01841eb9301", colorLabel = 4, alphaLocked = true,
    )
    private val group = RasterLayer("Group", true, 159, node = LayerNode(LayerKind.Group, passThrough = true))
    private val document = RasterDocument(4, 2, listOf(child, group), 0)

    @AfterTest fun close() {
        file.delete()
    }

    private fun write(format: RasterFormat, doc: RasterDocument = document, timeline: RasterTimeline? = null) {
        val rows = doc.revpLayerIndices(false)
        ZipOutputStream(file.outputStream()).use { zip ->
            if (timeline == null) codec.writeManifest(zip, format, doc)
            else codec.writeRevpTimelineManifest(zip, doc, RasterMetadata(), timeline)
            if (format == REVP) zip.metadata(REVP.layerPath(0), byteArrayOf(0))
            for ((index, layer) in doc.layers.withIndex()) {
                val row = if (format == REVP) rows[index] else index
                if (format.hasLayerPixels(layer.node)) zip.metadata(format.layerPath(row), byteArrayOf(3))
                if (layer.node.hasMask) {
                    val path = if (format == REVP) REVP.layerPath(row + 1) else oraMaskPath(index)
                    zip.metadata(path, byteArrayOf(4))
                }
            }
            for (track in timeline?.tracks.orEmpty()) for (key in track.frames) {
                zip.metadata(doc.revpFramePath(false, track.layer, key.time), byteArrayOf(key.time.toByte()))
            }
        }
    }

    @Test fun retainEditableInkMaskAndStyleThroughRepeatedNestedSaves() {
        for (format in listOf(REVP, ORA)) {
            var doc = document
            repeat(2) {
                write(format, doc)
                codec.open(file).use { zip ->
                    val restored = codec.readManifest(zip, format)
                    assertTrue(restored.editable)
                    assertEquals(document, restored.document)
                    assertContentEquals(byteArrayOf(3), zip.readEntry(restored.sources.first().path))
                    if (format == REVP) {
                        val rows = assertNotNull(RevpManifest.read(zip)).json.getJSONArray("layers")
                        val paint = rows.getJSONObject(2)
                        assertTrue(paint.getBoolean("isStrokeLayer"))
                        assertEquals(6, paint.getInt("nodeType"))
                        assertEquals(2164195328L, paint.getLong("strokeColor"))
                        assertEquals(13, paint.getInt("strokeSize"))
                        assertEquals(2, paint.getInt("strokePosition"))
                        assertEquals(41, paint.getInt("strokeOpacity"))
                        assertFalse(rows.getJSONObject(3).getBoolean("isStrokeLayer"))
                        assertEquals("layer_003.png", restored.sources.first().maskPath)
                        val tree = zip.readEntry("layers.xml").decodeToString()
                        assertTrue("is_stroke=\"1\"" in tree && "stroke_color=\"2164195328\"" in tree)
                    } else {
                        val tree = zip.readEntry("stack.xml").decodeToString()
                        assertTrue("reverie:stroke=\"13,80ff0000,2,41\"" in tree)
                        assertEquals("data/mask0.png", restored.sources.first().maskPath)
                    }
                    doc = restored.document
                }
            }
        }
    }

    @Test fun aStyledPaintRowCanBindMotionAndRawCelSnapshotsAtItsPhysicalRevpIndex() {
        val keys = listOf(RasterKeyframe(0), RasterKeyframe(7, tag = 2))
        val track = RasterTrack(0, keys)
        val start = LayerPose(0, px = .5f, py = .5f)
        val motion = mapOf(0 to listOf(start, start.copy(frame = 5, tx = 10f)))
        val timeline = RasterTimeline(12, 0, 7, 0, listOf(track), motion = motion)
        write(REVP, timeline = timeline)
        codec.openRevp(file).use { zip ->
            val (project, restored) = codec.readRevpProject(zip)
            assertTrue(project.editable)
            assertEquals(document, project.document)
            assertEquals(motion, assertNotNull(restored).motion)
            val frames = track.frames.map { it.copy(path = document.revpFramePath(false, 0, it.time)) }
            assertEquals(timeline.copy(tracks = listOf(track.copy(frames = frames))), restored)
            assertContentEquals(byteArrayOf(7), zip.readEntry("frame_002_00007.png"))
        }
    }

    private val xmlStyle = "is_stroke='1' stroke_size='13' stroke_color='2164195328' stroke_pos='2' stroke_opacity='41'"

    private fun android(
        xml: String? = xmlStyle, configure: JSONObject.() -> Unit = {},
    ): RasterProject {
        val meta = JSONObject(
            """{"version":1,"appName":"ReveriePaint","width":4,"height":2,"selectedLayerIndex":1,
                "layers":[{"name":"Paper","nodeType":0,"background":true,"isStrokeLayer":false,
                    "strokeColor":4278190080,"strokePosition":0,"strokeOpacity":100,"strokeSize":6},
                    {"name":"Ink","nodeType":6,"isStrokeLayer":true,"strokeSize":13,"strokeColor":2164195328,
                    "strokePosition":2,"strokeOpacity":41}]}""",
        )
        meta.getJSONArray("layers").getJSONObject(1).configure()
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.metadata("meta.json", meta.toString().encodeToByteArray())
            if (xml != null) {
                val tree = """<layers>
                    <paintlayer name="Paper" filename="layer_000.png" background="1" locked="1" alpha_locked="1"/>
                    <paintlayer name="Ink" filename="layer_001.png" $xml/>
                    </layers>"""
                zip.metadata("layers.xml", tree.encodeToByteArray())
            }
            for (index in 0..1) zip.metadata(REVP.layerPath(index), byteArrayOf(index.toByte()))
        }
        return codec.open(file).use { codec.readManifest(it, REVP) }
    }

    @Test fun androidDefaultsOnOrdinaryLayersAndLegacyFlatMetadataDontCreateExtraOutlines() {
        for (project in listOf(android(), android(null) { remove("nodeType") })) {
            assertFalse(project.editable)
            assertNull(project.document.layers.first().node.stroke)
            assertEquals(style, project.document.layers.last().node.stroke)
        }
        val defaults = android(null) {
            remove("nodeType")
            remove("strokeSize")
            remove("strokeColor")
            remove("strokePosition")
            remove("strokeOpacity")
        }
        assertEquals(LayerStroke(), defaults.document.layers.last().node.stroke)
    }

    @Test fun rejectContradictoryArchiveRowsAndOutOfRangeValues() {
        for (xml in listOf(
            "", xmlStyle.replace("'1'", "'01'"), xmlStyle.replace("'41'", "'42'"), xmlStyle.replace("'2'", "'1'"),
            xmlStyle.replace("2164195328", "4294967296"), xmlStyle.replace("'13'", "'99'"),
            "$xmlStyle is_fill='1' fill_color='0'",
        )) assertFailsWith<ProjectFormatException>(xml) { android(xml) }
        assertFailsWith<ProjectFormatException> { android { put("isStrokeLayer", false) } }
        assertFailsWith<ProjectFormatException> { android { put("nodeType", 2) } }
        for ((name, bad) in listOf(
            "strokeSize" to 0, "strokeSize" to 101, "strokeSize" to 1.2, "strokeColor" to 4294967296L,
            "strokePosition" to -1, "strokePosition" to 3, "strokeOpacity" to -1, "strokeOpacity" to 101,
        )) assertFailsWith<ProjectFormatException>(name) { android(null) { put(name, bad) } }
    }

    @Test fun oraRejectsInvalidStylePayloadsAndCompetingLayerKinds() {
        write(ORA, RasterDocument(4, 2, listOf(ink), 0))
        val tree = codec.open(file).use { it.readEntry("stack.xml").decodeToString() }
        val marker = "reverie:stroke=\"13,80ff0000,2,41\""
        assertTrue(marker in tree)
        for (bad in listOf(
            "0,80ff0000,2,41", "1,80ff000,2,41", "1,80ff0000,0,1,1", "1,80ff0000,2,123", "1,ffgg0000,1,41",
        ).map { "reverie:stroke=\"$it\"" } + "$marker reverie:fill-argb=\"ffffffff\"") {
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.writeMimeType(ORA.mime)
                zip.metadata("stack.xml", tree.replace(marker, bad).encodeToByteArray())
                zip.metadata(ORA.layerPath(0), byteArrayOf(1))
            }
            codec.open(file).use { zip ->
                assertFailsWith<ProjectFormatException>(bad) { codec.readManifest(zip, ORA) }
            }
        }
    }

    @Test fun styleIsIndependentOfTypographyAndCannotBeDiscardedByLayeredWriters() {
        val text = TypographyConfig(id = "title", text = "Text")
        for (invalid in listOf(
            ink.copy(node = ink.node.copy(textItems = listOf(text))), ink.copy(isBackground = true),
            ink.copy(node = ink.node.copy(kind = LayerKind.Group)),
            ink.copy(node = ink.node.copy(kind = LayerKind.Fill)),
        )) assertFailsWith<ProjectFormatException> { codec.limits.validate(RasterDocument(1, 1, listOf(invalid), 0)) }
        assertTrue(ink.node.rasterizable && ink.node.supportsPixelEdits && ink.node.revpCompatible)
        assertFalse(ink.node.independent)
        assertFalse(LayerBlend.Normal.canWritePsd(ink.node))
        assertFalse(LayerBlend.Normal.canWriteKra(ink.node))
        val title = ink.copy(node = LayerNode(textItems = listOf(text)))
        val doc = RasterDocument(4, 2, listOf(title, ink), 1)
        for (format in listOf(ORA, REVP)) {
            write(format, doc)
            codec.open(file).use { assertEquals(doc, codec.readManifest(it, format).document) }
        }
    }
}
