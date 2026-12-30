// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*
import org.json.JSONObject

class RevpCloneArchiveTest {
    private val codec = ProjectArchiveCodec(RasterLimits(64, 4096, 16, 65536, 128), JdkProjectXml)
    private val file = Files.createTempFile("linked-clone", ".revp").toFile()
    private val format = RasterFormat.REVP
    private val paint = RasterLayer("Ink", true, 255)
    private val group = RasterLayer("Group", true, 178, node = LayerNode(LayerKind.Group))

    @AfterTest fun cleanup() {
        file.delete()
    }

    private fun ZipOutputStream.planes() {
        for (row in listOf(0, 2, 3, 4, 5, 6)) {
            putNextEntry(ZipEntry(format.layerPath(row)))
            write(1)
            closeEntry()
        }
    }

    private fun desktop(existing: Boolean): RasterDocument {
        val paper = RasterLayer("Paper", true, 255, locked = true, alphaLocked = true, isBackground = true)
        val source = paint.copy(node = LayerNode(maskEnabled = true), isReference = true,
            uuid = "677d6ad3-d927-4d11-83c9-b68c29f1f884")
        val sourceIndex = if (existing) 4 else 3
        fun copy(depth: Int) = paint.copy(node = LayerNode(LayerKind.Clone, depth, sourceIndex))
        val layers = listOfNotNull(
            paper.takeIf { existing }, copy(1), paint.copy(node = LayerNode(depth = 1)), group, source, copy(0),
        )
        val doc = RasterDocument(2, 1, layers, if (existing) 1 else 0)
        ZipOutputStream(file.outputStream()).use { zip ->
            codec.writeManifest(zip, format, doc, RasterMetadata(), existing)
            zip.planes()
        }
        return doc
    }

    @Test fun cloneLinksSurviveForwardAndBackwardReferencesAndSameNameAcrossGroups() {
        for (existing in listOf(false, true)) {
            val doc = desktop(existing)
            codec.open(file).use { zip ->
                val json = assertNotNull(RevpManifest.read(zip)).json
                val nodes = JdkProjectXml.read(zip.readEntry("layers.xml"), "layers")
                val clones = nodes.getElementsByTagName("clonelayer")
                assertEquals(2, clones.length)
                assertEquals(2, json.getInt("selectedLayerIndex"))
                for ((ordinal, row) in listOf(2, 6).withIndex()) {
                    val item = json.getJSONArray("layers").getJSONObject(row)
                    assertEquals(5, item.getInt("nodeType"))
                    assertEquals(4, item.getInt("desktopCloneSource"))
                    val attrs = clones.item(ordinal).attributes
                    assertEquals(format.layerPath(row), attrs.getNamedItem("filename").nodeValue)
                    assertEquals("layer_004.png", attrs.getNamedItem("desktop_clone_of").nodeValue)
                }
                val project = codec.readManifest(zip, format)
                assertTrue(project.editable)
                assertFalse(project.importedClonePixels)
                assertEquals(doc, project.document)
            }
        }
    }

    @Test fun misidentifiedOrMissingSourceNeverFallsBackToAnUnlinkedDesktopLayer() {
        desktop(false)
        val (json, tree) = codec.open(file).use { zip ->
            zip.readEntry("meta.json").decodeToString() to zip.readEntry("layers.xml").decodeToString()
        }
        fun reject(meta: String, xml: String) {
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.metadata("meta.json", meta.encodeToByteArray())
                zip.metadata("layers.xml", xml.encodeToByteArray())
                zip.planes()
            }
            assertFailsWith<ProjectFormatException> { codec.open(file).use { codec.readManifest(it, format) } }
        }
        fun source(row: Int?) = JSONObject(json).apply {
            getJSONArray("layers").getJSONObject(2).put("desktopCloneSource", row)
        }.toString()
        for (row in listOf(0, 1, 2, 5, 6, 7, Int.MAX_VALUE)) {
            val target = tree.replaceFirst("desktop_clone_of=\"layer_004.png\"", "desktop_clone_of=\"${format.layerPath(row)}\"")
            reject(source(row), target)
        }
        reject(source(3), tree)
        reject(json, tree.replaceFirst(" desktop_clone_of=\"layer_004.png\"", ""))
        reject(source(null), tree.replaceFirst(" desktop_clone_of=\"layer_004.png\"", ""))
        reject(json, tree.replace("clonelayer", "paintlayer"))
        reject(json.replace("ReveriePaint Desktop", "ReveriePaint"), tree)
    }
}
