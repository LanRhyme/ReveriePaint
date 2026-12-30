// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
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

class LegacyRevpMaskArchiveTest {
    private val codec = ProjectArchiveCodec(RasterLimits(64, 4096, 32, 131072, 128), JdkProjectXml)
    private val format = RasterFormat.REVP
    private val file = Files.createTempFile("layer-mask", ".revp").toFile()
    private val panel = """{"panelId":1,"cropEnabled":true,"quad":{"corners":[[0,0],[3,0],[0,1]]}}"""
    private val uuid = "263aed97-ffa5-4477-9a9d-a263bcbcb81a"

    // Android before 133cc2053 used physical siblings in layers.xml and display depths in meta.json.
    private fun meta(selected: Int = 7) = JSONObject(
        """
        {"version":1,"appName":"ReveriePaint","width":3,"height":1,"colorMode":"RGB","colorDepth":8,
         "activeLayerIndex":$selected,"selectedLayerIndex":$selected,"layerCount":11,
         "storedSelections":[{"id":"s1","name":"Region","file":"selections/selection_000.png"}],
         "layers":[
          {"index":0,"name":"Paper","nodeType":0,"depth":0,"background":true,"locked":true,"alphaLocked":true},
          {"index":1,"name":"Parent","nodeType":1,"depth":0,"isGroup":true},
          {"index":2,"name":"Panel","nodeType":1,"depth":1,"isGroup":true},
          {"index":3,"name":"Fill","nodeType":0,"depth":2},
          {"index":4,"name":"Ink","nodeType":0,"depth":2,"animated":true,"keyframes":[0,4]},
          {"index":5,"name":"Ink mask","nodeType":10,"depth":3,"visible":false,"locked":true},
          {"index":6,"name":"Border","nodeType":0,"depth":2},
          {"index":7,"name":"Panel mask","nodeType":10,"depth":2,"colorLabel":0,"isStrokeLayer":false},
          {"index":8,"name":"Above","nodeType":0,"depth":1},
          {"index":9,"name":"Parent mask","nodeType":10,"depth":1},
          {"index":10,"name":"Top","nodeType":0,"depth":0}],
         "animation":{"framerate":12,"currentTime":3,"playbackStart":0,"playbackEnd":4,
          "keyframeTags":[{"layer":4,"time":4,"tag":2}],"lastFrameHolds":{"4":1}}}
        """,
    )

    private val ink = """<paintlayer name="Ink" filename="layer_004.png"/>"""
    private val inkMask = """<transparencymask is_transparency_mask="1" filename="layer_005.png" """ +
        """name="Ink mask" visible="0" locked="1"/>"""
    private val panelMask = """<transparencymask is_transparency_mask="1" filename="layer_007.png" """ +
        """name="Panel mask" color_label="0" uuid="$uuid"/>"""
    private val parentMask = """<transparencymask is_transparency_mask="1" filename="layer_009.png" """ +
        """name="Parent mask"/>"""
    private val xml = """
        <layers>
          <paintlayer name="Paper" filename="layer_000.png" background="1" locked="1" alpha_locked="1"/>
          <group name="Parent">
            <group name="Panel" panel='$panel'>
              <paintlayer name="Fill" filename="layer_003.png"/>
              $ink$inkMask
              <paintlayer name="Border" filename="layer_006.png"/>
            </group>$panelMask
            <paintlayer name="Above" filename="layer_008.png"/>
          </group>$parentMask
          <paintlayer name="Top" filename="layer_010.png"/>
        </layers>
    """.trimIndent()

    private fun png(gray: Boolean = false, margin: Int = 0) = ByteArrayOutputStream().also { out ->
        val image = BufferedImage(3, 1, if (gray) BufferedImage.TYPE_BYTE_GRAY else BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, margin)
        image.setRGB(1, 0, -1)
        image.setRGB(2, 0, margin)
        assertTrue(ImageIO.write(image, "png", out))
    }.toByteArray()
    private val plane = png()
    private val paper = png(margin = -1)
    private val coverage = png(margin = 0xff000000.toInt())
    private val selection = png(gray = true)

    @AfterTest fun clean() {
        file.delete()
    }

    private fun load(json: JSONObject = meta(), tree: String = xml, missing: Int = -1): RevpContents {
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.writeMimeType(format.mime)
            zip.metadata("meta.json", json.toString().encodeToByteArray())
            zip.metadata("layers.xml", tree.encodeToByteArray())
            for (row in listOf(0, 3, 4, 5, 6, 7, 8, 9, 10)) {
                if (row != missing) zip.metadata(format.layerPath(row), if (row == 0) paper else plane)
            }
            for (time in listOf(0, 4)) zip.metadata(revpFramePath(4, time), plane)
            zip.metadata(selectionPath(0), selection)
        }
        return codec.openRevp(file).use(codec::readRevpProject)
    }

    @Test fun siblingHostIsLocalToItsDepthAndSurvivesTheOlderExplicitNesting() {
        val nested = xml.replace(ink, ink.removeSuffix("/>") + ">")
            .replace(inkMask, "$inkMask</paintlayer>")
            .replace("</group>$panelMask", "$panelMask</group>")
            .replace("</group>$parentMask", "$parentMask</group>")
        for (tree in listOf(xml, nested)) for ((row, active) in listOf(5 to 2, 7 to 4, 9 to 6, 10 to 7)) {
            val contents = load(meta(row), tree)
            val project = contents.project
            val doc = project.document
            assertFalse(project.editable)
            assertFalse(project.syntheticPaper)
            assertTrue(doc.layers.first().isBackground)
            assertEquals(active, doc.active)
            assertEquals(row != 10, doc.layers[active].node.maskSelected)
            assertEquals(listOf(2, 4, 6), project.sources.indices.filter { project.sources[it].legacyRevpMask })
            for ((index, source) in listOf(2 to 5, 4 to 7, 6 to 9)) {
                assertEquals(format.layerPath(source), project.sources[index].maskPath)
                assertTrue(doc.layers[index].node.maskDefaultBlack)
                assertNull(project.sources[index].revpMaskDefaultBlack)
            }
            val layer = doc.layers[2]
            assertEquals("Ink", layer.name)
            assertEquals(false, layer.node.maskEnabled)
            assertTrue(layer.node.maskLocked)
            assertEquals("Ink mask", layer.node.maskName)
            assertEquals("Border", doc.layers[3].name)
            assertFalse(doc.layers[3].node.hasMask)
            assertEquals(panel, doc.layers[4].node.panelJson)
            assertEquals(uuid, doc.layers[4].node.maskUuid)
            assertEquals("Parent mask", doc.layers[6].node.maskName)
            assertEquals(listOf(RasterSelection("s1", "Region")), doc.selections)
            val track = assertNotNull(contents.timeline).tracks.single()
            assertEquals(2, track.layer)
            assertEquals(RasterKeyframe(4, revpFramePath(4, 4), 2), track.frames.last())
        }
    }

    @Test fun aNestedLocalSelectionIsNotTheSiblingMasksOwnerOrItsEditTarget() {
        val local = """<selectionmask name="Area" filename="layer_005.png" visible="0"/>"""
        val tree = xml.replace(ink, ink.removeSuffix("/>") + ">$local</paintlayer>")
            .replace(inkMask, inkMask.replace("005.png", "006.png"))
            .replace("""<paintlayer name="Border" filename="layer_006.png"/>""", "")
        for (active in 5..6) {
            val json = meta(active)
            val layers = json.getJSONArray("layers")
            layers.put(6, layers.getJSONObject(5).put("index", 6))
            layers.put(5, JSONObject("""{"name":"Area","index":5,"nodeType":13,"depth":3,"visible":false}"""))
            val project = load(json, tree).project
            assertEquals(2, project.document.active)
            assertEquals(active == 6, project.document.layers[2].node.maskSelected)
            assertEquals("layer_006.png", project.sources[2].maskPath)
            assertEquals(RasterSelection("layer_005.png", "Area", 2), project.document.selections.last())
            assertEquals(SelectionSource("layer_005.png", 1, layerMask = true), project.selectionSources.last())
            layers.getJSONObject(5).put("depth", 4)
            val old = load(json, tree).project
            assertEquals(project.document, old.document)
            assertEquals(project.selectionSources, old.selectionSources)
            val flat = inkMask.replace("005.png", "006.png")
            val nested = tree.replace("</paintlayer>$flat", "$flat</paintlayer>")
                .replace("</group>$panelMask", "$panelMask</group>")
                .replace("</group>$parentMask", "$parentMask</group>")
            assertFailsWith<ProjectFormatException> { load(json, nested) }
            layers.getJSONObject(5).put("depth", 5)
            assertFailsWith<ProjectFormatException> { load(json, tree) }
        }
    }

    @Test fun upgradeWritesNativeChildrenAndRebindsActiveMaskAndFramesToNewRows() {
        val (project, animation) = load()
        val doc = project.document
        val timeline = assertNotNull(animation)
        val hosts = doc.revpLayerIndices(true)
        val masks = doc.revpMaskIndices(true)
        assertEquals(listOf(0, 4, 5, 7, 3, 9, 1, 10), hosts.toList())
        assertEquals(listOf(-1, -1, 6, -1, 8, -1, 2, -1), masks.toList())
        // A normal group places its mask first. A live panel places it after its children.
        ZipOutputStream(file.outputStream()).use { zip ->
            codec.writeRevpTimelineManifest(zip, doc, project.metadata, timeline, useExistingPaper = true)
            for ((index, layer) in doc.layers.withIndex()) {
                if (format.hasLayerPixels(layer.node)) {
                    zip.metadata(format.layerPath(hosts[index]), if (index == 0) paper else plane)
                }
                if (layer.node.hasMask) zip.metadata(format.layerPath(masks[index]), coverage)
            }
            zip.metadata(selectionPath(0), selection)
            for (key in timeline.tracks.single().frames) zip.metadata(doc.revpFramePath(true, 2, key.time), plane)
        }
        codec.openRevp(file).use { zip ->
            val tree = zip.readEntry("layers.xml").decodeToString()
            assertFalse("is_transparency_mask" in tree)
            val meta = assertNotNull(RevpManifest.read(zip)).json
            assertEquals(8, meta.getInt("selectedLayerIndex"))
            assertEquals(8, meta.getInt("activeLayerIndex"))
            val (saved, clip) = codec.readRevpProject(zip)
            assertTrue(saved.editable)
            assertEquals(doc.active, saved.document.active)
            assertEquals(doc.selections, saved.document.selections)
            assertTrue(saved.document.layers[4].node.maskSelected)
            assertEquals(uuid, saved.document.layers[4].node.maskUuid)
            assertEquals("layer_008.png", saved.sources[4].maskPath)
            assertTrue(saved.sources.none { it.legacyRevpMask })
            val track = assertNotNull(clip).tracks.single()
            assertEquals(2, track.layer)
            assertEquals(RasterKeyframe(4, revpFramePath(5, 4), 2), track.frames.last())
        }
    }

    @Test fun invalidFlagsOrAmbiguousParentsNeverRebindAnUnrelatedLayer() {
        val flag = """is_transparency_mask="1""""
        for (tree in listOf(
            xml.replace("<layers>", "<layers $flag>"),
            xml.replace(flag, ""), xml.replace(flag, """is_transparency_mask="true""""),
            xml.replace(ink, ink.replaceFirst("name=", "$flag name=")),
            xml.replace(inkMask, inkMask.replace("transparencymask", "paintlayer")),
            xml.replace(parentMask, "").replace("<group name=\"Parent\">", "$parentMask<group name=\"Parent\">"),
            xml.replace(inkMask, "").replace("<paintlayer name=\"Fill\"", "$inkMask<paintlayer name=\"Fill\""),
            xml.replace(panelMask, panelMask.replace("layer_007", "layer_005")),
            xml.replace(inkMask, inkMask.replace("visible=", "x='1' visible=")),
        )) assertFailsWith<ProjectFormatException> { load(tree = tree) }
        for (app in listOf("ReveriePaint Desktop", "Other")) {
            assertFailsWith<ProjectFormatException> { load(meta().put("appName", app)) }
        }
        fun invalid(key: String, value: Any) {
            val json = meta()
            json.getJSONArray("layers").getJSONObject(5).put(key, value)
            assertFailsWith<ProjectFormatException> { load(json) }
        }
        invalid("index", 4)
        invalid("depth", 1)
        invalid("depth", 2)  // Would conflict with the panel's own mask.
        invalid("nodeType", 0)
        invalid("depth", JSONObject.NULL)
        invalid("desktopMaskDefault", 0)
        invalid("keyframes", JSONArray("[0,4]"))
        assertFailsWith<ProjectFormatException> { load(missing = 7) }
    }
}
