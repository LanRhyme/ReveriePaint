// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.nio.file.Files
import java.util.zip.ZipOutputStream
import kotlin.test.*
import org.json.JSONObject

class RevpMaskDefaultArchiveTest {
    private val file = Files.createTempFile("mask-defaults", ".revp").toFile()
    private val codec = ProjectArchiveCodec(RasterLimits(64, 4096, 8, 32768, 128), JdkProjectXml)
    private val format = RasterFormat.REVP
    private val paper = RasterLayer("Paper", true, 255, locked = true, alphaLocked = true, isBackground = true)
    private val ink = RasterLayer("Ink", true, 255)
    private val child = ink.copy(node = LayerNode(depth = 2, maskEnabled = false, maskDefaultBlack = true))
    private val inner = ink.copy(node = LayerNode(LayerKind.Group, depth = 1, maskEnabled = true))
    private val outer = ink.copy(node = LayerNode(LayerKind.Group, maskEnabled = true, maskSelected = true))
    private val doc = RasterDocument(3, 2, listOf(child, inner, outer, ink), 2)

    @AfterTest fun cleanup() {
        file.delete()
    }

    // Android physical order: paper, outer group + mask, inner group + mask, ink + mask, top.
    private fun ZipOutputStream.planes() {
        for (index in listOf(0, 2, 4, 5, 6, 7)) metadata(format.layerPath(index), byteArrayOf(1))
    }

    private fun write(
        document: RasterDocument = doc, existing: Boolean = false, explicit: Set<Int> = setOf(0, 2),
    ): Pair<String, String> {
        ZipOutputStream(file.outputStream()).use { zip ->
            codec.writeManifest(zip, format, document, RasterMetadata(), existing, explicit)
            zip.planes()
        }
        return codec.open(file).use {
            it.readEntry("meta.json").decodeToString() to it.readEntry("layers.xml").decodeToString()
        }
    }

    private fun open() = codec.open(file).use { codec.readManifest(it, format) }

    private fun read(meta: String, xml: String): RasterProject {
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.metadata("meta.json", meta.encodeToByteArray())
            zip.metadata("layers.xml", xml.encodeToByteArray())
            zip.planes()
        }
        return open()
    }

    @Test fun onlyRequestedMasksHaveExplicitDefaultsAcrossRealAndSyntheticPaper() {
        for (existing in listOf(false, true)) {
            val start = if (existing) 1 else 0
            val layers = listOfNotNull(paper.takeIf { existing }) + doc.layers
            val original = doc.copy(layers = layers, active = start + 2)
            val (meta, xml) = write(original, existing, setOf(start, start + 2))
            val rows = JSONObject(meta).getJSONArray("layers")
            val defaults = (0 until rows.length()).map { rows.getJSONObject(it).opt("desktopMaskDefault") }
            assertEquals(listOf(null, null, 255, null, null, null, 0, null), defaults)
            val nodes = RevpTree(JdkProjectXml.read(xml.encodeToByteArray(), "layers"), 8).nodes
            val attributes = nodes.map { it.getAttributeNode("desktop_mask_default")?.value }
            assertEquals(defaults.map { it?.toString() }, attributes)
            val restored = open()
            assertTrue(restored.editable)
            assertEquals(original, restored.document)
            assertEquals(listOf(true, null, false, null), restored.sources.drop(start).map { it.revpMaskDefaultBlack })
        }
        val (meta, xml) = write(explicit = emptySet())
        assertFalse("desktopMaskDefault" in meta || "desktop_mask_default" in xml)
        assertTrue(open().sources.all { it.revpMaskDefaultBlack == null })
    }

    @Test fun explicitPaddingFollowsTheMaskWhenItsRowComesAfterTheChildLayers() {
        val (meta, xml) = write()
        val json = JSONObject(meta)
        val rows = json.getJSONArray("layers")
        val tree = RevpTree(JdkProjectXml.read(xml.encodeToByteArray(), "layers"), 8)
        val order = listOf(0, 1, 3, 4, 5, 6, 2, 7)
        tree.nodes[1].appendChild(tree.nodes[2])
        val reordered = order.mapIndexed { index, old ->
            if (old !in listOf(0, 1, 3)) tree.nodes[old].setAttribute("filename", format.layerPath(index))
            rows.getJSONObject(old).put("index", index)
        }
        json.put("layers", org.json.JSONArray(reordered)).put("selectedLayerIndex", 6).put("activeLayerIndex", 6)
        val updated = JdkProjectXml.write("layers") {
            for (i in listOf(0, 1, 7)) appendChild(ownerDocument.importNode(tree.nodes[i], true))
        }
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.metadata("meta.json", json.toString().encodeToByteArray())
            zip.metadata("layers.xml", updated)
            for (i in listOf(0, 3, 4, 5, 6, 7)) zip.metadata(format.layerPath(i), byteArrayOf(1))
        }
        val restored = open()
        assertTrue(restored.editable)
        assertEquals(doc, restored.document)
        assertEquals(listOf(true, null, false, null), restored.sources.map { it.revpMaskDefaultBlack })
        assertEquals(format.layerPath(6), restored.sources[2].maskPath)
    }

    @Test fun rejectConflictingPartialNonDesktopAndMisplacedDeclarations() {
        val (meta, xml) = write()
        val attr = "desktop_mask_default=\"255\""
        val field = "\"desktopMaskDefault\":255"
        assertTrue(attr in xml && field in meta)
        fun reject(json: String, tree: String) {
            assertFailsWith<ProjectFormatException> { read(json, tree) }
        }
        for (invalid in listOf("0", "1", "255.0", "true", "null", "\"255\"", "4294967295")) {
            reject(meta.replace(field, "\"desktopMaskDefault\":$invalid"), xml)
        }
        for (invalid in listOf("", "0", "0255", "+255", "255.0", " 255")) {
            reject(meta, xml.replace(attr, "desktop_mask_default=\"$invalid\""))
        }
        reject(meta, xml.replace(attr, ""))
        val stripped = JSONObject(meta)
        stripped.getJSONArray("layers").getJSONObject(2).remove("desktopMaskDefault")
        reject(stripped.toString(), xml)
        reject(JSONObject(meta).put("appName", "ReveriePaint").toString(), xml)
        val extra = JSONObject(meta)
        extra.getJSONArray("layers").getJSONObject(1).put("desktopMaskDefault", 255)
        reject(extra.toString(), xml.replaceFirst("<group ", "<group $attr "))
        reject(meta, xml.replaceFirst(attr, "$attr extra=\"ignored\""))
    }

    @Test fun invalidHostOrFormatFailsBeforeWritingMaskMetadata() {
        for (index in listOf(-1, 3, 4, Int.MAX_VALUE)) {
            assertFailsWith<ProjectFormatException> { write(explicit = setOf(index)) }
        }
        assertFailsWith<ProjectFormatException> {
            ZipOutputStream(file.outputStream()).use {
                codec.writeManifest(it, RasterFormat.ORA, doc, RasterMetadata(), revpMaskDefaults = setOf(0))
            }
        }
    }
}
