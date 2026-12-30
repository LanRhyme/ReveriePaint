// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.parsePanelMetas
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONArray
import org.json.JSONObject

class PanelArchiveTest {
    private val codec = ProjectArchiveCodec(RasterLimits(64, 4096, 64, 262144, 128), JdkProjectXml)
    private val file = Files.createTempFile("panels", ".zip").toFile()
    private val revp = RasterFormat.REVP
    private val ora = RasterFormat.ORA
    private val page = """{ "borderWidth" : 4.5, "vGap" : 14, "cornerRadius" : 3 }"""
    private val single = """{"panelId":1,"cropEnabled":true,"quad":{"corners":[[0,0],[8,0],[8,8],[0,8]]}}"""
    private val right = """{"panelId":2,"cropEnabled":true,"quad":{"corners":[[9,0],[16,0],[16,8]]}}"""
    private val shared = ""","drawId":-6121695107673248768,"style":{"cornerRadius":0,"fillEnabled":false}}"""
    private val drawings = listOf(single, right).joinToString(", ", """{"panels":[ """, " ]}") {
        it.dropLast(1) + shared
    }
    private val cross = PanelMetadata.CROSS_CONTENT

    // Android v1 groups are serialized before their children. The page attribute supersedes stale page settings.
    private val meta = """
        {"version":1,"appName":"ReveriePaint","width":16,"height":8,"selectedLayerIndex":6,"layerCount":10,
         "panelDefaults":{"vGap":8},"collapsedPanels":[2,2,1],"layers":[
          {"name":"Paper","index":0,"background":true,"locked":true,"alphaLocked":true},
          {"name":"分格","index":1,"isGroup":true,"nodeType":1,"depth":0},
          {"name":"格 1","index":2,"isGroup":true,"nodeType":1,"depth":1},
          {"name":"格内填充","index":3,"depth":2},
          {"name":"内容","index":4,"depth":2},
          {"name":"格边框","index":5,"depth":2},
          {"name":"裁剪","index":6,"nodeType":10,"depth":2},
          {"name":"跨格内容","index":7,"isGroup":true,"nodeType":1,"depth":1},
          {"name":"跨格内容","index":8,"depth":2},
          {"name":"跨格蒙版","index":9,"nodeType":10,"depth":2}]}
    """.trimIndent()
    private val tree = """
        <layers>
          <paintlayer name="Paper" filename="layer_000.png" background="1" alpha_locked="1" locked="1"/>
          <group name="分格" panel='$page'>
            <group name="格 1" panel='$drawings'>
              <paintlayer name="格内填充" filename="layer_003.png"/>
              <paintlayer name="内容" filename="layer_004.png"/>
              <paintlayer name="格边框" filename="layer_005.png"/>
              <transparencymask name="裁剪" filename="layer_006.png"/>
            </group>
            <group name="跨格内容" panel='$cross'>
              <paintlayer name="跨格内容" filename="layer_008.png"/>
              <transparencymask name="跨格蒙版" filename="layer_009.png"/>
            </group>
          </group>
        </layers>
    """.trimIndent()

    @AfterTest fun cleanup() {
        file.delete()
    }

    private fun android(xml: String = tree, json: String = meta): RasterProject {
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.metadata("meta.json", json.encodeToByteArray())
            zip.metadata("layers.xml", xml.encodeToByteArray())
            // The host handles PNG decoding. Only row binding and the layer manifest are under test.
            for (row in listOf(0, 3, 4, 5, 6, 8, 9)) zip.metadata(revp.layerPath(row), byteArrayOf(row.toByte()))
        }
        return codec.open(file).use { codec.readManifest(it, revp) }
    }

    private fun save(
        doc: RasterDocument, format: RasterFormat, properties: RasterMetadata,
        existing: Boolean = false, timeline: RasterTimeline? = null,
    ) {
        val rows = if (format == revp) doc.revpLayerIndices(existing) else IntArray(doc.layers.size) { it }
        val masks = doc.revpMaskIndices(existing)
        val defaults = if (format == revp) masks.indices.filter { masks[it] >= 0 }.toSet() else emptySet()
        ZipOutputStream(file.outputStream()).use { zip ->
            if (timeline == null) codec.writeManifest(zip, format, doc, properties, existing, defaults)
            else codec.writeRevpTimelineManifest(zip, doc, properties, timeline, existing, defaults)
            if (format == revp && !existing) zip.metadata(revp.layerPath(0), byteArrayOf(0))
            for ((index, layer) in doc.layers.withIndex()) {
                val data = byteArrayOf(index.toByte())
                if (format.hasLayerPixels(layer.node)) zip.metadata(format.layerPath(rows[index]), data)
                if (layer.node.hasMask) {
                    val path = if (format == revp) revp.layerPath(masks[index]) else oraMaskPath(index)
                    zip.metadata(path, data)
                }
            }
            for (track in timeline?.tracks.orEmpty()) for (key in track.frames) {
                zip.metadata(doc.revpFramePath(existing, track.layer, key.time), byteArrayOf(1))
            }
        }
    }

    @Test fun androidLinkedPanelsAndCrossContentSurviveOraRevpAndAnimation() {
        val project = android()
        val doc = project.document
        assertFalse(project.editable)
        assertEquals(4, doc.active)
        assertTrue(doc.layers[4].node.maskSelected)
        assertEquals("layer_006.png", project.sources[4].maskPath)
        assertEquals("layer_009.png", project.sources[6].maskPath)
        assertEquals(listOf(drawings, cross, page), doc.layers.mapNotNull { it.node.panelJson })
        val panels = parsePanelMetas(assertNotNull(doc.layers[4].node.panelJson))
        assertEquals(listOf(1L, 2L), panels.map { it.panelId })
        assertEquals(listOf(-6121695107673248768L), panels.map { it.drawId }.distinct())
        assertEquals(0f, panels.first().style.cornerRadius)
        val expected = PanelMetadata.defaults.copy(borderWidth = 4.5f, vGap = 14f, cornerRadius = 3f)
        assertEquals(expected, project.metadata.panelDefaults)
        assertEquals(listOf(2L, 1L), project.metadata.collapsedPanels)
        val stale = project.metadata.copy(panelDefaults = PanelMetadata.defaults)
        save(doc, ora, stale)
        val copy = codec.open(file).use { codec.readManifest(it, ora) }
        assertTrue(copy.editable)
        assertEquals(doc, copy.document)
        assertEquals(expected, copy.metadata.panelDefaults)
        assertEquals(listOf(2L, 1L), copy.metadata.collapsedPanels)

        val clip = RasterTimeline(12, 0, 1, 0, listOf(RasterTrack(2, listOf(RasterKeyframe(0), RasterKeyframe(1)))))
        for (existing in listOf(false, true)) {
            val shift = if (existing) 0 else 1
            assertEquals(listOf(0, 3, 4, 5, 2, 8, 7, 1).map { it + shift }, doc.revpLayerIndices(existing).toList())
            val maskRows = listOf(-1, -1, -1, -1, 6 + shift, -1, 9 + shift, -1)
            assertEquals(maskRows, doc.revpMaskIndices(existing).toList())
            save(copy.document, revp, stale, existing, clip)
            codec.openRevp(file).use { zip ->
                val json = assertNotNull(RevpManifest.read(zip)).json
                assertEquals(14, json.getJSONObject("panelDefaults").getInt("vGap"))
                assertEquals(6 + shift, json.getInt("activeLayerIndex"))
                assertEquals(6 + shift, json.getInt("selectedLayerIndex"))
                val layers = json.getJSONArray("layers")
                for (row in listOf(6 + shift, 9 + shift)) {
                    assertEquals(10, layers.getJSONObject(row).getInt("nodeType"))
                    assertEquals(255, layers.getJSONObject(row).getInt("desktopMaskDefault"))
                }
                assertNotNull(zip.getEntry(revpFramePath(4 + shift, 1)))
                val root = JdkProjectXml.read(zip.readEntry("layers.xml"), "layers")
                val masks = root.getElementsByTagName("transparencymask")
                assertEquals(2, masks.length)
                for (index in 0..1) {
                    val mask = masks.item(index)
                    assertEquals(mask, mask.parentNode.lastChild)
                }
                val restored = codec.readRevpProject(zip)
                assertTrue(restored.project.editable)
                assertEquals(doc, restored.project.document)
                val keys = List(2) { time -> RasterKeyframe(time, revpFramePath(4 + shift, time)) }
                assertEquals(clip.copy(tracks = listOf(RasterTrack(2, keys))), restored.timeline)
                assertEquals(expected, restored.project.metadata.panelDefaults)
                assertEquals(listOf(2L, 1L), restored.project.metadata.collapsedPanels)
            }
        }
    }

    @Test fun oldSingleAndFirstChildMaskAreReadAndExportedWithAnAndroidTrailingMask() {
        val json = JSONObject(meta)
        val layers = json.getJSONArray("layers")
        val mask = layers.getJSONObject(6)
        for (i in 6 downTo 4) layers.put(i, layers.getJSONObject(i - 1).put("index", i))
        layers.put(3, mask.put("index", 3))
        json.put("selectedLayerIndex", 3)
        json.remove("collapsedPanels")
        val oldMask = """<transparencymask name="裁剪" filename="layer_006.png"/>"""
        val xml = tree.replace(oldMask, "").replace(" panel='$page'", "").replace(drawings, single)
            .replace("005.png", "006.png").replace("004.png", "005.png").replace("003.png", "004.png")
            .replace("panel='$single'>", "panel='$single'>" + oldMask.replace("006.png", "003.png"))
        val old = android(xml, json.toString())
        assertNull(old.metadata.collapsedPanels)
        assertEquals(8f, old.metadata.panelDefaults?.vGap)
        assertTrue(old.document.layers[4].node.maskSelected)
        assertEquals("layer_003.png", old.sources[4].maskPath)
        assertEquals(single, old.document.layers[4].node.panelJson)
        save(old.document, revp, old.metadata, existing = true)
        val copy = codec.open(file).use { codec.readManifest(it, revp) }
        assertEquals(old.document, copy.document)
        assertEquals("layer_006.png", copy.sources[4].maskPath)
        assertNull(copy.metadata.collapsedPanels)
        assertEquals(8f, copy.metadata.panelDefaults?.vGap)
    }

    @Test fun pageOnlySettingsKeepExplicitlyExpandedPanelsAndDoNotBlockOrdinaryExports() {
        val doc = RasterDocument(2, 1, listOf(RasterLayer("Ink", true, 255)), 0)
        val properties = RasterMetadata(panelDefaults = PanelMetadata.defaults, collapsedPanels = emptyList())
        for (format in RasterFormat.entries) {
            save(doc, format, properties)
            val copy = codec.open(file).use { codec.readManifest(it, format) }
            assertTrue(copy.editable)
            assertEquals(emptyList(), copy.metadata.collapsedPanels)
            assertEquals(properties.panelDefaults, copy.metadata.panelDefaults)
            assertTrue(copy.document.canExportKra())
            assertTrue(LayerBlend.Normal.canWritePsd(copy.document.layers[0].node))
        }
    }

    @Test fun rawJsonWhitespaceAndExpandedGroupsSurviveRepeatedSavesWithoutPageMetadata() {
        val raw = "\n\t" + single.replace(",", ",\r\n ") + " "
        val ink = RasterLayer("Ink", true, 255, node = LayerNode(depth = 1))
        val folder = RasterLayer("Panel", true, 255, node = LayerNode(LayerKind.Group, panelJson = raw))
        val doc = RasterDocument(1, 1, listOf(ink, folder), 0)
        var copy = doc
        for (format in listOf(ora, revp, ora, revp)) {
            save(copy, format, RasterMetadata())
            val loaded = codec.open(file).use { codec.readManifest(it, format) }
            assertTrue(loaded.editable)
            assertNull(loaded.metadata.panelDefaults)
            assertNull(loaded.metadata.collapsedPanels)
            assertEquals(doc, loaded.document)
            copy = loaded.document
        }
    }

    @Test fun unrepresentablePsdAndKraGroupsFailBeforeWritingPixels() {
        val ink = RasterLayer("Ink", true, 255, node = LayerNode(depth = 1))
        for (raw in listOf(page, single, drawings, cross)) {
            val group = RasterLayer("Group", true, 255, node = LayerNode(LayerKind.Group, panelJson = raw))
            val doc = RasterDocument(1, 1, listOf(ink, group), 0)
            assertFalse(doc.canExportKra())
            val psd = assertFailsWith<ProjectFormatException> {
                writePsd(ByteArrayOutputStream(), codec.limits, doc, { _, _ -> error("pixels") }, { error("render") })
            }
            assertEquals(ProjectIssue.FEATURES, psd.issue)
            ZipOutputStream(ByteArrayOutputStream()).use { zip ->
                val kra = assertFailsWith<ProjectFormatException> {
                    codec.writeKra(zip, doc, RasterMetadata(), IntArray(1)) { _, _, _ -> error("pixels") }
                }
                assertEquals(ProjectIssue.FEATURES, kra.issue)
            }
        }
    }

    @Test fun damagedAndroidAttributesAndPageFieldsAreNeverStripped() {
        for (xml in listOf(
            tree.replace(drawings, """{"panels":[$single,{}]}"""),
            tree.replace(drawings, """{"panels":[$single,$single]}"""),
            tree.replace(cross, single), tree.replace(cross, """{"crossContent":true,"unknown":true}"""),
            tree.replace(page, "{}"), tree.replace(page, ""), tree.replace(page, """{"hGap":-1}"""),
            tree.replace("<paintlayer ", "<paintlayer panel='$single' "),
            tree.replace("<layers>", "<layers panel='$page'>"),
        )) assertFailsWith<ProjectFormatException> { android(xml) }
        for (ids in listOf(JSONArray("[0]"), JSONArray("""["2"]"""), true, JSONObject.NULL)) {
            assertFailsWith<ProjectFormatException> {
                android(json = JSONObject(meta).put("collapsedPanels", ids).toString())
            }
        }
        for (defaults in listOf(JSONObject("""{"newStyle":true}"""), JSONArray(), "{}", JSONObject.NULL)) {
            assertFailsWith<ProjectFormatException> {
                android(json = JSONObject(meta).put("panelDefaults", defaults).toString())
            }
        }
    }

    @Test fun oraRejectsMisplacedAttributesUnknownNamespacesAndMalformedPageData() {
        val group = """<stack name="Panel" isolation="isolate" reverie:panel='$single'/>"""
        val layer = """<layer name="Ink" src="data/layer0.png"/>"""
        val image = """<image xmlns:reverie="$EXTENSION" w="1" h="1"><stack>$group$layer</stack></image>"""
        fun read(xml: String): RasterProject {
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.writeMimeType(ora.mime)
                zip.metadata("stack.xml", xml.encodeToByteArray())
                zip.metadata(ora.layerPath(0), byteArrayOf(1))
            }
            return codec.open(file).use { codec.readManifest(it, ora) }
        }
        assertEquals(single, read(image).document.layers.last().node.panelJson)
        for (xml in listOf(
            image.replace(EXTENSION, "urn:wrong"),
            image.replace("<layer ", "<layer reverie:panel='$single' "),
            image.replace("<image ", "<image reverie:panel='$single' "),
            image.replace("<stack>", "<stack reverie:panel='$single'>"),
            image.replace("<layer ", "<layer reverie:collapsed-panels='[]' "),
            image.replace("<image ", "<image reverie:panel-defaults='{}' "),
            image.replace("<image ", "<image reverie:collapsed-panels='[1,false]' "),
            image.replace(single, """{"unknown":true}"""),
        )) assertFailsWith<ProjectFormatException> { read(xml) }
    }
}
