// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.TypographyConfig
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.test.*
import org.json.JSONArray
import org.json.JSONObject

/** Android stores mask rows in meta.json but nests their XML elements inside the paint layer. */
class RevpMaskArchiveTest {
    private val codec = ProjectArchiveCodec(RasterLimits(64, 4096, 8, 32768, 128), JdkProjectXml)
    private val file = Files.createTempFile("android-mask", ".revp").toFile()
    private val topId = "ba3cf341-b97b-43fb-af31-efe0e06c90a1"
    private val maskId = "df2e5157-621b-4068-8658-d8c5241ae988"

    @AfterTest fun cleanup() {
        file.delete()
    }

    // Physical indices and filenames include the attached mask, even for layers above its host.
    private fun metadata(selected: Int = 2) = JSONObject(
        """
        {
          "version":1,"appName":"ReveriePaint","width":2,"height":1,"colorDepth":8,"colorMode":"RGB",
          "selectedLayerIndex":$selected,"activeLayerIndex":$selected,"layerCount":4,
          "layers":[
            {"index":0,"name":"纸","nodeType":0,"depth":0,"visible":true,"opacity":1,
             "background":true,"locked":true,"alphaLocked":true,"blendMode":"normal"},
            {"index":1,"name":"墨","nodeType":0,"depth":0,"visible":true,"opacity":0.8,
             "background":false,"locked":false,"alphaLocked":true,"colorLabel":3,"blendMode":"normal"},
            {"index":2,"name":"边缘 & 光","nodeType":10,"depth":1,"visible":false,"opacity":0.4,
             "background":false,"locked":true,"alphaLocked":false,"colorLabel":0,"blendMode":"normal",
             "isGroup":false,"isStrokeLayer":false,"clipped":false,"alphaInherited":false},
            {"index":3,"name":"高光","nodeType":0,"depth":0,"visible":true,"opacity":1,
             "background":false,"locked":false,"alphaLocked":false,"blendMode":"normal"}
          ]
        }
        """,
    )

    private val JSONObject.rows get() = getJSONArray("layers")
    private val JSONObject.mask get() = rows.getJSONObject(2)
    private val paper = """<paintlayer name="纸" filename="layer_000.png" locked="1" alpha_locked="1" background="1"/>"""
    private val host = """<paintlayer name="墨" filename="layer_001.png" opacity="204" alpha_locked="1" color_label="3">"""
    private val maskXml = """
        <transparencymask name="边缘 &amp; 光" filename="layer_002.png" visible="0" opacity="102"
          locked="1" alpha_locked="0" clipped="0" inherit_alpha="0" background="0" x="0" y="0"
          color_label="0" uuid="$maskId"/>
    """.trimIndent()
    private val top = """<paintlayer name="高光" filename="layer_003.png" uuid="$topId"/>"""
    private val tree = "<layers>$paper$host$maskXml</paintlayer>$top</layers>"
    private val png = ByteArrayOutputStream().also {
        val image = BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, -1)
        image.setRGB(1, 0, 0xff000000.toInt())
        check(ImageIO.write(image, "png", it))
    }.toByteArray()

    private fun android(
        meta: JSONObject = metadata(), xml: String? = tree, files: List<Int> = listOf(0, 1, 2, 3),
    ): RasterProject {
        ZipOutputStream(file.outputStream()).use { zip ->
            fun entry(path: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
            entry("mimetype", "application/x-reveriepaint".encodeToByteArray())
            entry("meta.json", meta.toString().encodeToByteArray())
            if (xml != null) entry("layers.xml", xml.encodeToByteArray())
            for (i in files) entry("layer_00$i.png", png)
        }
        return codec.open(file).use { codec.readManifest(it, RasterFormat.REVP) }
    }

    @Test fun androidLayerCompsBindByUuidAndNeverDiscardIndependentMaskStates() {
        val comp = JSONObject("""{"items":[{"name":"View","layers":{"$topId":false}}],"include_new":true}""")
        val meta = metadata().put(REVP_COMPS, comp)
        val loaded = android(meta)
        assertFalse(loaded.editable)
        val book = loaded.metadata.layerComps
        assertTrue(book.includeNew)
        assertFalse(book.items.single().layers.getValue(topId).visible)
        assertFailsWith<ProjectFormatException> { android(meta, tree.replace(maskId, topId)) }
        val states = comp.getJSONArray("items").getJSONObject(0).getJSONObject("layers")
        states.put(maskId, true)
        val independent = android(meta)
        assertEquals(maskId, independent.document.layers[1].node.maskUuid)
        assertTrue(independent.metadata.layerComps.items.single().layers.getValue(maskId).visible)
        states.put(topId, JSONArray("""[true,50,"multiply"]"""))
        states.put(maskId, JSONArray("""[false,64,"normal"]"""))
        val style = android(meta).metadata.layerComps.items.single().layers.getValue(maskId).style
        assertEquals(64, style?.opacity)
        states.put(maskId, JSONArray("""[true,64,"screen"]"""))
        assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> { android(meta) }.issue)
    }

    private fun desktop(
        document: RasterDocument, existingPaper: Boolean = false, tile: ((Int) -> ByteArray)? = null,
    ) {
        val format = RasterFormat.REVP
        val hosts = document.revpLayerIndices(existingPaper)
        ZipOutputStream(file.outputStream()).use { zip ->
            codec.writeManifest(zip, format, document, RasterMetadata(), existingPaper, patternPng = tile)
            fun plane(row: Int) {
                zip.putNextEntry(ZipEntry(format.layerPath(row)))
                zip.write(png)
                zip.closeEntry()
            }
            if (!existingPaper) plane(0)
            document.layers.forEachIndexed { index, layer ->
                if (format.hasLayerPixels(layer.node)) plane(hosts[index])
                if (layer.node.hasMask) plane(hosts[index] + 1)
            }
        }
    }

    @Test fun desktopRetainsMaskFocusAndPhysicalIndicesForFiltersTextReferencesAndTiles() {
        val white = RasterLayer("Paper", true, 255, locked = true, alphaLocked = true, isBackground = true)
        val lower = RasterLayer("Ink", true, 188, alphaLocked = true, node = LayerNode(maskEnabled = false))
        val filter = RasterLayer("Invert", true, 255, node = LayerNode(
            LayerKind.Adjustment, argument = LayerAdjustment.Invert.encode(listOf(75)),
        ))
        val text = RasterLayer("Title", true, 255, isReference = true, uuid = topId, node = LayerNode(
            maskEnabled = true, maskLocked = true, maskSelected = true, maskOpacity = 73,
            maskName = "遮罩 & 光", textItems = listOf(TypographyConfig(id = "title", text = "Header")),
        ))
        val tile = RasterLayer("Tile", true, 255, node = LayerNode(LayerKind.Pattern, argument = 0x20001))
        for (existing in listOf(false, true)) {
            val stack = listOfNotNull(white.takeIf { existing }, lower, filter, text, tile)
            val doc = RasterDocument(2, 1, stack, stack.indexOf(text))
            val indices = if (existing) intArrayOf(0, 1, 3, 4, 6) else intArrayOf(1, 3, 4, 6)
            assertContentEquals(indices, doc.revpLayerIndices(existing))
            desktop(doc, existing) { index ->
                assertEquals(stack.lastIndex, index)
                png
            }
            codec.open(file).use { zip ->
                val meta = assertNotNull(RevpManifest.read(zip)).json
                assertEquals(7, meta.getInt("layerCount"))
                assertEquals(5, meta.getInt("selectedLayerIndex"))
                assertEquals(5, meta.getInt("activeLayerIndex"))
                assertEquals(4, meta.getJSONArray("activeTextLayers").getJSONObject(0).getInt("layerIndex"))
                for (i in listOf(2, 5)) {
                    val row = meta.rows.getJSONObject(i)
                    assertEquals(i, row.getInt("index"))
                    assertEquals(10, row.getInt("nodeType"))
                    assertEquals(1, row.getInt("depth"))
                }
                assertEquals("", meta.mask.getString("name"))
                val project = codec.readManifest(zip, RasterFormat.REVP)
                assertTrue(project.editable)
                assertEquals(!existing, project.syntheticPaper)
                assertEquals(doc, project.document)
                assertEquals("layer_002.png", project.sources[stack.indexOf(lower)].maskPath)
                assertEquals("", project.sources[stack.indexOf(filter)].path)
                assertEquals("layer_005.png", project.sources[doc.active].maskPath)
                assertEquals("layer_006.png", project.sources.last().path)
                assertContentEquals(png, project.sources.last().patternPng)
            }
        }
    }

    @Test fun desktopNeverUpgradesAmbiguousMaskRowsToWritableProjects() {
        val layer = RasterLayer("Ink", true, 255, node = LayerNode(maskEnabled = true, maskOpacity = 128))
        val doc = RasterDocument(2, 1, listOf(layer), 0)
        desktop(doc)
        val (json, xml) = codec.open(file).use { zip ->
            assertEquals(doc, codec.readManifest(zip, RasterFormat.REVP).document)
            zip.readEntry("meta.json").decodeToString() to zip.readEntry("layers.xml").decodeToString()
        }
        for (metadata in listOf(
            JSONObject(json).put(BACKGROUND_INDEX, 2),
            JSONObject(json).put("modifiedTime", JSONObject()),
            JSONObject(json).apply { mask.remove("locked") },
            JSONObject(json).apply { mask.put("opacity", 0.5) },
            JSONObject(json).apply { mask.put("custom", true) },
        )) assertFailsWith<ProjectFormatException> { android(metadata, xml, listOf(0, 1, 2)) }
        for (modified in listOf(
            xml.replace("name=\"\"", ""),
            xml.replace("<transparencymask ", "<transparencymask uuid=\"$PAPER_UUID\" "),
            xml.replace("uuid=\"$PAPER_UUID\"", ""),
        )) assertFailsWith<ProjectFormatException> { android(JSONObject(json), modified, listOf(0, 1, 2)) }
        val focus = layer.copy(node = layer.node.copy(maskSelected = true))
        assertFailsWith<ProjectFormatException> { desktop(doc.copy(layers = listOf(layer, focus))) }
        val missing = layer.copy(node = LayerNode(maskSelected = true))
        assertFailsWith<ProjectFormatException> { desktop(doc.copy(layers = listOf(missing))) }
    }

    @Test fun selectedMaskMapsToHostWithoutShiftingFollowingPngOrHostAttributes() {
        val project = android()
        assertFalse(project.editable)
        assertFalse(project.syntheticPaper)
        val doc = project.document
        assertEquals(1, doc.active)
        assertEquals(4, doc.planeCount)
        assertEquals(listOf("纸", "墨", "高光"), doc.layers.map { it.name })
        assertTrue(doc.layers.first().isBackground)
        val mask = LayerNode(
            maskSelected = true, maskEnabled = false, maskLocked = true, maskOpacity = 102, maskName = "边缘 & 光",
            maskUuid = maskId,
        )
        assertEquals(RasterLayer("墨", true, 204, alphaLocked = true, node = mask, colorLabel = 3), doc.layers[1])
        assertEquals(RasterLayer("高光", true, 255, uuid = topId), doc.layers.last())
        assertEquals(
            listOf(
                LayerSource("layer_000.png"), LayerSource("layer_001.png", maskPath = "layer_002.png"),
                LayerSource("layer_003.png"),
            ),
            project.sources,
        )
        assertTrue(mask.revpCompatible)
    }

    @Test fun selectingTheHostOrAFollowingLayerKeepsTheMaskAttachedButInactive() {
        for ((physical, active) in listOf(1 to 1, 3 to 2)) {
            val meta = metadata(physical).apply {
                mask.put("locked", false).put("visible", true)
                put("reference_layer_uuid", topId)
            }
            val visible = maskXml.replace("locked=\"1\"", "locked=\"0\"").replace("visible=\"0\"", "visible=\"1\"")
            val project = android(meta, tree.replace(maskXml, visible))
            assertFalse(project.editable)
            assertEquals(active, project.document.active)
            val node = project.document.layers[1].node
            assertEquals(true, node.maskEnabled)
            assertFalse(node.maskLocked || node.maskSelected)
            assertTrue(project.document.layers.last().isReference)
            assertEquals("layer_003.png", project.sources.last().path)
        }
    }

    @Test fun twoHostsKeepIndependentMaskPathsAndTextBindsBeforeIndexRemapping() {
        val meta = metadata(4)
        meta.rows.put(JSONObject(meta.mask.toString()).put("index", 4).put("name", "Second"))
        meta.put("layerCount", 5)
        val record = JSONObject().put("layerId", 42).put("layerIndex", 3).put("text", "Above")
        meta.put("activeTextLayers", JSONArray().put(record))
        val next = maskXml.replace("002.png", "004.png").replace("边缘 &amp; 光", "Second")
            .replace(" uuid=\"$maskId\"", "")
        val xml = tree.replace(top, top.removeSuffix("/>") + ">$next</paintlayer>")
        val project = android(meta, xml, (0..4).toList())
        val layers = project.document.layers
        assertEquals(3, layers.size)
        assertEquals(2, project.document.active)
        assertFalse(layers[1].node.maskSelected)
        assertTrue(layers[2].node.maskSelected)
        assertEquals("Second", layers[2].node.maskName)
        assertEquals("Above", layers[2].node.textItems.single().text)
        assertEquals(listOf(null, "layer_002.png", "layer_004.png"), project.sources.map { it.maskPath })

        record.put("layerIndex", 2)
        assertFailsWith<ProjectFormatException> { android(meta, xml, (0..4).toList()) }
    }

    @Test fun markedPaintFillKeepsItsRememberedColorAndSelectedMask() {
        val meta = metadata().apply { rows.getJSONObject(1).put("nodeType", 2) }
        val fill = host.dropLast(1) + """ is_fill="1" fill_color="4281558681">"""
        val project = android(meta, tree.replace(host, fill))
        val node = project.document.layers[1].node
        assertEquals(LayerKind.PaintedFill, node.kind)
        assertEquals(0xff336699.toInt(), node.argument)
        assertTrue(node.maskSelected)
        assertFalse(project.editable)
        assertTrue(node.revpCompatible)
        assertEquals("layer_002.png", project.sources[1].maskPath)
    }

    @Test fun localSelectionBeforeTransparencyKeepsThePaintHostAndPhysicalRowNumbers() {
        val selection = """<selectionmask filename="layer_002.png" name="Local" visible="0"/>"""
        val transparency = maskXml.replace("002.png", "003.png")
        val xml = tree.replace(maskXml, selection + transparency).replace(top, top.replace("003.png", "004.png"))
        for (selected in 1..4) {
            val meta = metadata(selected).put("layerCount", 5)
            val following = meta.rows.getJSONObject(3).put("index", 4)
            val mask = meta.mask.put("index", 3)
            val local = JSONObject().put("name", "Local").put("index", 2).put("depth", 1)
                .put("nodeType", 13).put("visible", false)
            meta.rows.put(2, local).put(3, mask).put(following)
            val project = android(meta, xml, (0..4).toList())
            assertFalse(project.editable)
            assertEquals(listOf(RasterSelection("layer_002.png", "Local", 1)), project.document.selections)
            assertEquals(listOf(SelectionSource("layer_002.png", 0, layerMask = true)), project.selectionSources)
            assertEquals(if (selected == 4) 2 else 1, project.document.active)
            val ink = project.document.layers[1].node
            assertEquals(selected == 3, ink.maskSelected)
            assertEquals("边缘 & 光", ink.maskName)
            assertEquals("layer_003.png", project.sources[1].maskPath)
            assertEquals("layer_004.png", project.sources[2].path)
            assertEquals(topId, project.document.layers[2].uuid)
        }
    }

    @Test fun androidGroupSelectionsInterleaveWithClonesGeneratorsAndTransparencyWithoutTakingLayerSlots() {
        // Ten physical rows but only six planes after folding four local selections.
        fun metadataFor(selected: Int) = metadata(selected).put("layerCount", 10).apply {
            val following = rows.getJSONObject(3).put("index", 9)
            fun row(index: Int, kind: Int, depth: Int, name: String) = JSONObject()
                .put("index", index).put("nodeType", kind).put("depth", depth).put("name", name)
            rows.put(1, row(1, 1, 0, "Group").put("isGroup", true).put("passThrough", true))
            rows.put(2, row(2, 13, 1, "First"))
            rows.put(3, row(3, 5, 1, "Copy"))
            rows.put(4, row(4, 13, 2, "Local"))
            rows.put(5, row(5, 10, 1, "Edge"))
            rows.put(6, row(6, 2, 1, "Fill"))
            rows.put(7, row(7, 13, 2, "Local"))
            rows.put(8, row(8, 13, 1, "Last"))
            rows.put(following)
        }
        val xml = """
            <layers>$paper
              <group name="Group" pass_through="1">
                <selectionmask name="First" filename="layer_002.png" uuid="$maskId"/>
                <clonelayer name="Copy" filename="layer_003.png">
                  <selectionmask name="Local" filename="layer_004.png"/>
                </clonelayer>
                <transparencymask name="Edge" filename="layer_005.png"/>
                <generatorlayer name="Fill" filename="layer_006.png" color_argb="4294967295">
                  <selectionmask name="Local" filename="layer_007.png"/>
                </generatorlayer>
                <selectionmask name="Last" filename="layer_008.png"/>
              </group>
              ${top.replace("003.png", "009.png")}
            </layers>
        """.trimIndent()
        val files = listOf(0) + (2..9)
        for ((selected, host) in listOf(2 to 3, 4 to 1, 5 to 3, 7 to 2, 8 to 3, 9 to 4)) {
            val project = android(metadataFor(selected), xml, files)
            assertFalse(project.editable)
            assertTrue(project.importedClonePixels)
            val doc = project.document
            assertEquals(host, doc.active)
            assertEquals(6, doc.planeCount)
            assertEquals(listOf("纸", "Copy", "Fill", "Group", "高光"), doc.layers.map { it.name })
            assertTrue(doc.layers[1].node.paint)
            assertEquals(LayerKind.Pattern, doc.layers[2].node.kind)
            val folder = LayerNode(
                LayerKind.Group, passThrough = true, maskName = "Edge", maskEnabled = true,
                maskSelected = selected == 5,
            )
            assertEquals(folder, doc.layers[3].node)
            assertEquals(LayerSource("", maskPath = "layer_005.png"), project.sources[3])
            assertEquals(listOf(
                RasterSelection(maskId, "First", 3), RasterSelection("layer_004.png", "Local", 1),
                RasterSelection("layer_007.png", "Local", 2), RasterSelection("layer_008.png", "Last", 3),
            ), doc.selections)
            assertEquals(listOf(2, 4, 7, 8).mapIndexed { slot, index ->
                SelectionSource(RasterFormat.REVP.layerPath(index), slot, layerMask = true)
            }, project.selectionSources)
        }
        for (invalid in listOf(
            xml.replace("008.png", "007.png"), xml.replace("<group ", "<group uuid='$maskId' "),
            xml.replace(topId, maskId), xml.replace(maskId, PAPER_UUID),
            xml.replaceFirst("selectionmask", "transparencymask"),
        )) assertFailsWith<ProjectFormatException> { android(metadataFor(2), invalid, files) }
        val wrongDepth = metadataFor(2).apply { rows.getJSONObject(7).put("depth", 1) }
        assertFailsWith<ProjectFormatException> { android(wrongDepth, xml, files) }
        assertFailsWith<ProjectFormatException> { android(metadataFor(2), xml, files - 8) }
    }

    @Test fun localSelectionRequiresAnAndroidNodeAndAnUnambiguousPayload() {
        val local = """<selectionmask name="Local" filename="layer_002.png" uuid="$maskId"/>"""
        val xml = tree.replace(maskXml, local)
        fun source() = metadata().apply {
            rows.put(2, JSONObject().put("name", "Local").put("index", 2).put("depth", 1).put("nodeType", 13))
        }
        assertEquals(RasterSelection(maskId, "Local", 1), android(source(), xml).document.selections.single())
        val comp = JSONObject("""{"items":[{"name":"View","layers":{"$maskId":true}}]}""")
        assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> {
            android(source().put(REVP_COMPS, comp), xml)
        }.issue)
        for (invalid in listOf(
            xml.replace("002.png", "001.png"), xml.replace("selectionmask", "transparencymask"),
            xml.replace("selectionmask", "selectionmask x='1'"), xml.replace("selectionmask", "selectionmask active='1'"),
            xml.replace("$local</paintlayer>", "</paintlayer>$local"),
        )) assertFailsWith<ProjectFormatException> { android(source(), invalid) }
        assertFailsWith<ProjectFormatException> { android(source(), xml, listOf(0, 1, 3)) }
        assertFailsWith<ProjectFormatException> { android(source().put("appName", "ReveriePaint Desktop"), xml) }
        assertFailsWith<ProjectFormatException> { android(source().put("reference_layer_uuid", maskId), xml) }
        assertFailsWith<ProjectFormatException> { android(source().apply { mask.put("locked", true) },
            xml.replace("selectionmask", "selectionmask locked='1'")) }
        assertFailsWith<ProjectFormatException> { android(source().apply { mask.put("opacity", .4) },
            xml.replace("selectionmask", "selectionmask opacity='102'")) }
    }

    @Test fun androidMaskIdsMustBeUnambiguousWithOrWithoutSnapshots() {
        val alias = "{${maskId.uppercase()}}"
        for (invalid in listOf(
            tree.replace(topId, alias), tree.replace(maskId, topId),
            tree.replace(maskId, PAPER_UUID), tree.replace(maskId, "mask"),
            tree.replace(host, host.replaceFirst("name=", "uuid='$alias' name=")),
        )) assertFailsWith<ProjectFormatException> { android(xml = invalid) }
        assertFailsWith<ProjectFormatException> { android(metadata().apply { mask.put("uuid", alias) }) }
        val anonymous = tree.replace(" uuid=\"$maskId\"", "")
        assertNull(android(xml = anonymous).document.layers[1].node.maskUuid)
        assertEquals(alias, android(xml = tree.replace(maskId, alias)).document.layers[1].node.maskUuid)
    }

    @Test fun rejectsFlatMissingDuplicatedOrMisidentifiedMaskElements() {
        val flat = tree.replace("$maskXml</paintlayer>", "</paintlayer>$maskXml")
        assertFailsWith<ProjectFormatException> { android(metadata().put("appName", "ReveriePaint Desktop")) }
        assertFailsWith<ProjectFormatException> { android(xml = flat) }
        assertFailsWith<ProjectFormatException> { android(xml = null) }
        assertFailsWith<ProjectFormatException> { android(xml = tree.replace(maskXml, "")) }
        assertFailsWith<ProjectFormatException> { android(xml = tree.replace("transparencymask", "selectionmask")) }

        val meta = metadata()
        val second = JSONObject(meta.mask.toString()).put("index", 3)
        val next = meta.rows.getJSONObject(3).put("index", 4)
        meta.rows.put(3, second).put(next)
        meta.put("layerCount", 5)
        val extra = maskXml.replace("002.png", "003.png").replace(" uuid=\"$maskId\"", "")
        val two = tree.replace(top, top.replace("003.png", "004.png")).replace(maskXml, maskXml + extra)
        assertFailsWith<ProjectFormatException> { android(meta, two, (0..4).toList()) }
    }

    @Test fun refusesMasksOnPaperOrAdjustmentLayers() {
        val meta = metadata(1)
        meta.rows.remove(1)
        meta.rows.getJSONObject(1).put("index", 1)
        meta.rows.getJSONObject(2).put("index", 2)
        meta.put("layerCount", 3)
        val onPaper = paper.removeSuffix("/>") + ">" + maskXml.replace("002.png", "001.png") + "</paintlayer>"
        val xml = "<layers>$onPaper${top.replace("003.png", "002.png")}</layers>"
        assertFailsWith<ProjectFormatException> { android(meta, xml, listOf(0, 1, 2)) }

        val adjusted = metadata().apply { rows.getJSONObject(1).put("nodeType", 3).put("alphaLocked", false) }
        val filter = """<adjustmentlayer name="墨" opacity="204" color_label="3"
            filter="reverie-f6" p1="75" p2="0" p3="0" p4="0">"""
        val onFilter = "<layers>$paper$filter$maskXml</adjustmentlayer>$top</layers>"
        assertFailsWith<ProjectFormatException> { android(adjusted, onFilter, listOf(0, 2, 3)) }
    }

    @Test fun rejectsConflictingIndicesFilePathsAndSelection() {
        for (invalid in listOf(
            metadata().apply { mask.put("index", 1) },
            metadata().apply { rows.getJSONObject(3).put("index", 2) },
            metadata().put("layerCount", 3),
            metadata().put("activeLayerIndex", 1),
            metadata().put("currentLayerIndex", 3),
            metadata(4),
        )) assertFailsWith<ProjectFormatException>(invalid.toString()) { android(invalid) }
        for (path in listOf("layer_001.png", "layer_003.png", "mask.png")) {
            assertFailsWith<ProjectFormatException>(path) { android(xml = tree.replace("layer_002.png", path)) }
        }
        assertFailsWith<ProjectFormatException> { android(xml = tree.replace("003.png", "002.png")) }
        assertFailsWith<ProjectFormatException> { android(files = listOf(0, 1, 3)) }
        assertFailsWith<ProjectFormatException> { android(files = (0..4).toList()) }
    }

    @Test fun rejectsConflictingOrUnsupportedMaskMetadataAndAnimation() {
        for ((key, value) in listOf(
            "depth" to 0, "depth" to 2, "nodeType" to 0, "nodeType" to 11,
            "locked" to false, "visible" to true, "name" to "Other", "opacity" to 1.0,
            "animated" to true, "keyframes" to JSONArray().put(0),
        )) {
            val meta = metadata().apply { mask.put(key, value) }
            assertFailsWith<ProjectFormatException>("$key=$value") { android(meta) }
        }
        val labeled = metadata().apply { mask.put("colorLabel", 4) }
        val tagged = maskXml.replace("color_label=\"0\"", "color_label=\"4\"")
        assertFailsWith<ProjectFormatException> { android(labeled, tree.replace(maskXml, tagged)) }
        val animated = metadata().put("animation", JSONObject().put("keyframeTags", JSONArray().put("Intro")))
        assertFailsWith<ProjectFormatException> { android(animated) }
    }
}
