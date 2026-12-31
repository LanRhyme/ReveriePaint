// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.CanvasOrientation
import com.reverie.paint.model.TypographyConfig
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*
import org.json.JSONArray
import org.json.JSONObject

class RevpGroupArchiveTest {
    private val codec = ProjectArchiveCodec(RasterLimits(64, 4096, 64, 262144, 128), JdkProjectXml)
    private val file = Files.createTempFile("groups", ".revp").toFile()
    private val format = RasterFormat.REVP
    private val ink = RasterLayer("Ink", true, 255)
    private val group = RasterLayer("Folder", true, 255, node = LayerNode(LayerKind.Group))

    @AfterTest fun cleanup() {
        file.delete()
    }

    private fun ZipOutputStream.plane(index: Int) {
        putNextEntry(ZipEntry(format.layerPath(index)))
        write(1) // This fixture tests the manifest. Desktop integration decodes the PNGs.
        closeEntry()
    }

    private fun write(doc: RasterDocument, existing: Boolean, planes: List<Int>, view: RasterView = RasterView()) {
        ZipOutputStream(file.outputStream()).use { zip ->
            codec.writeManifest(zip, format, doc, RasterMetadata(view = view), existing)
            planes.forEach { zip.plane(it) }
            doc.selections.indices.forEach { zip.metadata(selectionPath(it), byteArrayOf(1)) }
        }
    }

    @Test fun collapsedGroupsUseAndroidPreorderAcrossNestedNamesMasksAndSyntheticPaper() {
        val child = ink.copy(node = LayerNode(depth = 2))
        val nested = group.copy(node = group.node.copy(depth = 1))
        val outer = group.copy(node = group.node.copy(maskEnabled = true, maskName = "Soft"))
        val doc = RasterDocument(9, 5, listOf(child, nested, outer, group), 0)
        // Physical rows are paper, outer, mask, nested, child, sibling.
        for ((indices, keys) in listOf(
            setOf(2) to listOf("Folder@0"),
            setOf(1) to listOf("Folder@1"),
            setOf(1, 2, 3) to listOf("Folder@0", "Folder@1", "Folder@2"),
        )) {
            val view = RasterView(CanvasOrientation.PORTRAIT, indices)
            write(doc, false, listOf(0, 2, 4), view)
            codec.open(file).use { zip ->
                val json = assertNotNull(RevpManifest.read(zip)).json
                assertEquals("portrait", json.getString("canvasOrientation"))
                val saved = json.getJSONArray("collapsedGroups")
                assertEquals(keys, List(saved.length()) { saved.getString(it) })
                val restored = codec.readManifest(zip, format)
                assertTrue(restored.editable)
                assertEquals(doc, restored.document)
                assertEquals(view, restored.metadata.view)
            }
        }
    }

    @Test fun literalNumberSuffixesNeverFoldAnUnrelatedGroup() {
        val groups = RevpGroupNames(listOf(group, group, group.copy(name = "Folder@1")), intArrayOf(2, 1, 3))
        assertEquals(setOf(2, 1), groups.decode(setOf("Folder")))
        assertEquals(setOf(2), groups.decode(setOf("Folder@0")))
        // Android checks literal and numbered forms, so this key matches both groups.
        assertEquals(setOf(1, 3), groups.decode(setOf("Folder@1")))
        assertEquals(listOf("Folder@1@0"), groups.encode(setOf(3)))
        assertEquals(setOf(3), groups.decode(groups.encode(setOf(3)).toSet()))
        assertEquals(setOf(2, 1), groups.decode(groups.encode(setOf(1, 2)).toSet()))
        // "Folder" would fold the first group and "Folder@1" would fold the literal one.
        assertTrue(groups.encode(setOf(1)).isEmpty())
    }

    @Test fun siblingsAndNestedHostsHaveUnambiguousPhysicalIndices() {
        val paper = RasterLayer("Paper", true, 255, locked = true, alphaLocked = true, isBackground = true)
        val nested = ink.copy(
            node = LayerNode(
                depth = 2, maskEnabled = true, maskSelected = true, maskName = "Soft", maskOpacity = 81,
                textItems = listOf(TypographyConfig(id = "title", text = "Heading")),
            ),
            isReference = true, uuid = "141ed92a-99bd-45b7-9267-84929ddd37cd",
        )
        val inner = group.copy(node = group.node.copy(depth = 1), opacity = 147, colorLabel = 5)
        val filter = RasterLayer("Invert", true, 255, node = LayerNode(
            LayerKind.Adjustment, depth = 1, argument = LayerAdjustment.Invert.encode(),
        ))
        for (existing in listOf(false, true)) {
            val layers = listOfNotNull(paper.takeIf { existing }, ink, nested, inner, filter, group, group, ink)
            val doc = RasterDocument(2, 1, layers, layers.indexOf(nested))
            val expected = listOfNotNull(0.takeIf { existing }, 1, 4, 3, 6, 2, 7, 8)
            assertEquals(expected, doc.revpLayerIndices(existing).toList())
            write(doc, existing, listOf(0, 1, 4, 5, 8))
            codec.open(file).use { zip ->
                val meta = assertNotNull(RevpManifest.read(zip)).json
                assertEquals(5, meta.getInt("selectedLayerIndex"))
                val rows = meta.getJSONArray("layers")
                assertEquals(listOf(0, 0, 1, 1, 0, 10, 3, 1, 0), List(9) { rows.getJSONObject(it).getInt("nodeType") })
                assertEquals(listOf(0, 0, 0, 1, 2, 3, 1, 0, 0), List(9) { rows.getJSONObject(it).getInt("depth") })
                assertFalse(rows.getJSONObject(2).getBoolean("passThrough"))
                val xml = JdkProjectXml.read(zip.readEntry("layers.xml"), "layers")
                val outer = xml.children("paintlayer", 5, "group")[2]
                val inside = outer.children("group", 2, "adjustmentlayer")
                assertEquals(listOf("group", "adjustmentlayer"), inside.map { it.tagName })
                val host = inside.first().children("paintlayer").single()
                assertEquals("layer_004.png", host.getAttribute("filename"))
                assertEquals("layer_005.png", host.children("transparencymask").single().getAttribute("filename"))
                val project = codec.readManifest(zip, format)
                assertTrue(project.editable)
                assertEquals(doc, project.document)
                assertEquals("layer_005.png", project.sources[doc.active].maskPath)
                assertEquals("layer_008.png", project.sources.last().path)
            }
        }
    }

    @Test fun groupAndChildMasksHaveDistinctPhysicalRowsAndOnlyTheSelectedHostIsActive() {
        val paper = RasterLayer("Paper", true, 255, locked = true, alphaLocked = true, isBackground = true)
        val folder = group.copy(node = group.node.copy(
            passThrough = true, maskEnabled = true, maskSelected = true, maskLocked = true,
            maskName = "Edge", maskOpacity = 124, maskUuid = "c1b09675-6b91-4a57-b63f-c4ef68764fcb",
        ))
        val child = ink.copy(node = LayerNode(depth = 1, maskEnabled = false))
        for (existing in listOf(false, true)) {
            val layers = listOfNotNull(paper.takeIf { existing }, child, folder, ink)
            val doc = RasterDocument(2, 1, layers, layers.indexOf(folder))
            assertEquals(listOfNotNull(0.takeIf { existing }, 3, 1, 5), doc.revpLayerIndices(existing).toList())
            write(doc, existing, listOf(0, 2, 3, 4, 5))
            codec.open(file).use { zip ->
                val meta = assertNotNull(RevpManifest.read(zip)).json
                assertEquals(2, meta.getInt("selectedLayerIndex"))
                val rows = meta.getJSONArray("layers")
                assertEquals(listOf(0, 0, 1, 1, 2, 0), List(6) { rows.getJSONObject(it).getInt("depth") })
                val restored = codec.readManifest(zip, format)
                assertTrue(restored.editable)
                assertEquals(doc, restored.document)
                assertEquals(LayerSource("", maskPath = "layer_002.png"), restored.sources[doc.active])
                assertEquals(LayerSource("layer_003.png", maskPath = "layer_004.png"), restored.sources[doc.active - 1])
            }
        }
    }

    @Test fun desktopSelectionsBindToPhysicalGroupRowsAcrossMasksAndSyntheticPaper() {
        val paper = RasterLayer("Paper", true, 255, locked = true, alphaLocked = true, isBackground = true)
        val outer = group.copy(node = group.node.copy(passThrough = true, maskEnabled = true, maskSelected = true))
        val inner = group.copy(node = group.node.copy(depth = 1, maskEnabled = false))
        val child = ink.copy(node = LayerNode(depth = 2))
        for (existing in listOf(false, true)) {
            val stack = listOfNotNull(paper.takeIf { existing }, child, inner, outer)
            val selections = listOf(
                RasterSelection("outer", "Local", stack.indexOf(outer)),
                RasterSelection("global", "Global"),
                RasterSelection("child", "Local", stack.indexOf(child)),
                RasterSelection("inner", "Local", stack.indexOf(inner)),
            )
            val doc = RasterDocument(2, 1, stack, stack.indexOf(outer), selections)
            write(doc, existing, listOf(0, 2, 4, 5))
            codec.open(file).use { zip ->
                val meta = assertNotNull(RevpManifest.read(zip)).json
                val items = meta.getJSONArray(STORED_SELECTIONS)
                val hosts = List(items.length()) { items.getJSONObject(it).optInt("desktopHost", -1) }
                assertEquals(listOf(1, -1, 5, 3), hosts)
                assertEquals(2, meta.getInt("selectedLayerIndex"))
                val restored = codec.readManifest(zip, format)
                assertEquals(!existing, restored.syntheticPaper)
                assertTrue(restored.editable)
                assertEquals(doc, restored.document)
            }
        }
    }

    @Test fun deepestEmptyGroupCanOwnAMaskButNoDeeperLayer() {
        val depth = LayerNode.MAX_DEPTH
        val layers = (depth downTo 0).map { level ->
            group.copy(node = group.node.copy(depth = level, maskEnabled = true.takeIf { level == depth }))
        }
        val doc = RasterDocument(1, 1, layers, 0)
        write(doc, false, listOf(0, depth + 2))
        codec.open(file).use { assertEquals(doc, codec.readManifest(it, format).document) }
        assertFailsWith<ProjectFormatException> {
            codec.limits.validate(doc.copy(layers = listOf(ink.copy(node = LayerNode(depth = depth + 1))) + layers))
        }
    }

    @Test fun deepestSupportedGroupCanStillOwnAMaskedPaintLayer() {
        val depth = LayerNode.MAX_DEPTH
        val layers = listOf(ink.copy(node = LayerNode(depth = depth, maskEnabled = false))) +
            (depth - 1 downTo 0).map { group.copy(node = group.node.copy(depth = it)) }
        val doc = RasterDocument(1, 1, layers, layers.lastIndex)
        write(doc, false, listOf(0, depth + 1, depth + 2))
        codec.open(file).use { assertEquals(doc, codec.readManifest(it, format).document) }
        assertFailsWith<ProjectFormatException> { doc.copy(layers = layers.dropLast(1)).revpLayerIndices(false) }
    }

    // Android v1 fixture, independent of the desktop writer and its row mapping.
    private val meta = """
        {"version":1,"appName":"ReveriePaint","width":2,"height":1,"selectedLayerIndex":1,"layerCount":4,
         "layers":[{"name":"Paper","index":0,"background":true,"locked":true,"alphaLocked":true},
           {"name":"Folder","index":1,"isGroup":true,"nodeType":1,"depth":0,"passThrough":false},
           {"name":"Ink","index":2,"depth":1},{"name":"Ink","index":3,"depth":0}]}
    """.trimIndent()
    private val xml = """
        <layers>
          <paintlayer name="Paper" filename="layer_000.png" background="1" alpha_locked="1" locked="1"/>
          <group name="Folder" pass_through="0"><paintlayer name="Ink" filename="layer_002.png"/></group>
          <paintlayer name="Ink" filename="layer_003.png"/>
        </layers>
    """.trimIndent()

    private fun android(json: String = meta, tree: String = xml): RasterProject {
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.metadata("meta.json", json.encodeToByteArray())
            zip.metadata("layers.xml", tree.encodeToByteArray())
            for (index in listOf(0, 2, 3)) zip.plane(index)
        }
        return codec.open(file).use { codec.readManifest(it, format) }
    }

    @Test fun androidFolderSelectionAndSiblingOrderFollowTheTree() {
        val project = android()
        assertFalse(project.editable)
        assertEquals(2, project.document.active)
        assertEquals(listOf(0, 1, 0, 0), project.document.layers.map { it.node.depth })
        assertEquals(group, project.document.layers[2])
        assertEquals(listOf("layer_000.png", "layer_002.png", "", "layer_003.png"), project.sources.map { it.path })
    }

    @Test fun androidViewHintsUseTheGroupHostAndOldFilesRemainExpanded() {
        assertEquals(RasterView(), android().metadata.view)
        for (alias in listOf("Folder", "Folder@0")) {
            val json = JSONObject(meta).put("canvasOrientation", "portrait")
                .put("collapsedGroups", JSONArray().put(alias).put("Removed"))
            val project = android(json.toString())
            assertFalse(project.editable)
            assertEquals(RasterView(CanvasOrientation.PORTRAIT, setOf(2)), project.metadata.view)
            assertEquals(group, project.document.layers[2])
        }
        val damaged = JSONObject(meta).put("canvasOrientation", "rotated")
            .put("collapsedGroups", JSONArray().put("Folder").put(false))
        assertEquals(RasterView(), android(damaged.toString()).metadata.view)
    }

    @Test fun androidMaskAfterPaintSiblingsBelongsToTheGroupAndRequiresItsOwnPng() {
        val json = JSONObject(meta).put("selectedLayerIndex", 3)
        json.getJSONArray("layers").getJSONObject(3).put("nodeType", 10).put("depth", 1)
        val mask = """<transparencymask name="Ink" filename="layer_003.png"/>"""
        val tree = xml.replace("""<paintlayer name="Ink" filename="layer_003.png"/>""", "")
            .replace("</group>", "$mask</group>")
        val result = android(json.toString(), tree)
        assertFalse(result.editable)
        assertEquals(2, result.document.active)
        assertEquals(group.node.copy(maskName = "Ink", maskEnabled = true, maskSelected = true),
            result.document.layers.last().node)
        assertEquals(LayerSource("", maskPath = "layer_003.png"), result.sources.last())
        assertNull(result.sources[1].maskPath)
        for (invalid in listOf(tree.replace(mask, mask + mask), tree.replace(mask, ""),
            tree.replace("transparencymask", "selectionmask"), tree.replace("$mask</group>", "</group>$mask"))) {
            assertFailsWith<ProjectFormatException> { android(json.toString(), invalid) }
        }
        write(result.document, true, listOf(0, 3))
        assertFailsWith<ProjectFormatException> { codec.open(file).use { codec.readManifest(it, format) } }
    }

    @Test fun androidThroughGroupsUseMatchingJsonAndXmlFlagsAndRemainEditableInCopies() {
        val json = JSONObject(meta)
        json.getJSONArray("layers").getJSONObject(1).put("passThrough", true)
        val marked = xml.replace("pass_through=\"0\"", "pass_through=\"1\"")
        val doc = android(json.toString(), marked).document
        assertEquals(group.copy(node = group.node.copy(passThrough = true)), doc.layers[2])
        val saved = doc.layers.toMutableList()
        saved[2] = saved[2].copy(opacity = 84, blendMode = "multiply", node = saved[2].node.copy(alpha = LayerAlpha.Inherit))
        val modified = doc.copy(layers = saved)
        write(modified, true, listOf(0, 2, 3))
        codec.open(file).use { zip ->
            assertTrue(RevpManifest.read(zip)!!.json.getJSONArray("layers").getJSONObject(1).getBoolean("passThrough"))
            assertTrue("pass_through=\"1\"" in zip.readEntry("layers.xml").decodeToString())
            val result = codec.readManifest(zip, format)
            assertTrue(result.editable)
            assertEquals(modified, result.document)
        }
        val plain = JSONObject(meta)
        plain.getJSONArray("layers").getJSONObject(2).put("passThrough", true)
        assertFailsWith<ProjectFormatException> { android(plain.toString()) }
        assertFailsWith<ProjectFormatException> { android(tree = xml.replace("<paintlayer ", "<paintlayer pass_through='1' ")) }
    }

    @Test fun androidAutoSaveUsesTheGroupXmlWhenTheJsonFlagIsAbsent() {
        val json = JSONObject(meta).put("isAutoSave", true)
        val folder = json.getJSONArray("layers").getJSONObject(1)
        folder.remove("passThrough")
        val marked = xml.replace("pass_through=\"0\"", "pass_through=\"1\"")
        val restored = android(json.toString(), marked)
        assertFalse(restored.editable)
        assertEquals(group.copy(node = group.node.copy(passThrough = true)), restored.document.layers[2])
        assertEquals(group, android(json.toString()).document.layers[2])
        assertFailsWith<ProjectFormatException> {
            android(json.toString(), xml.replace("pass_through=\"0\"", "pass_through=\"2\""))
        }
        folder.put("passThrough", false)
        assertFailsWith<ProjectFormatException> { android(json.toString(), marked) }
        folder.remove("passThrough")
        for (author in listOf("ReveriePaint Desktop", "Unknown")) {
            assertFailsWith<ProjectFormatException>(author) { android(json.put("appName", author).toString(), marked) }
        }
    }

    @Test fun conflictingDepthTypeAndPassThroughNeverFallBackToAFlatImage() {
        val changes = listOf("nodeType" to 0, "depth" to 1, "isGroup" to false, "passThrough" to true, "index" to 2)
        for ((key, value) in changes) {
            val json = JSONObject(meta)
            json.getJSONArray("layers").getJSONObject(1).put(key, value)
            assertFailsWith<ProjectFormatException>(key) { android(json.toString()) }
        }
        for (attr in listOf("pass_through=\"1\"", "x=\"6\"", "filename=\"layer_001.png\"", "panel=\"{}\"")) {
            assertFailsWith<ProjectFormatException>(attr) { android(tree = xml.replace("pass_through=\"0\"", attr)) }
        }
        val wrongParent = xml.replace("</group>", "").replace("</layers>", "</group></layers>")
        assertFailsWith<ProjectFormatException> { android(tree = wrongParent) }
    }
}
