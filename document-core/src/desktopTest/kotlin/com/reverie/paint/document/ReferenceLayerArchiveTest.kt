// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.json.JSONObject

class ReferenceLayerArchiveTest {
    private val limits = RasterLimits(64, 4096, 8, 32768, 1024)
    private val codec = ProjectArchiveCodec(limits, JdkProjectXml)
    private val id = "A4526108-A9CF-4189-872B-2AF1257354F5"
    private val other = "91757792-79d1-4abd-a27f-8c4eaa701619"
    private val reference = RasterLayer(
        "Same", true, 255, locked = true, alphaLocked = true, isReference = true, uuid = id,
    )
    private val paint = RasterLayer("Same", true, 255, uuid = other)
    private val document = RasterDocument(4, 3, listOf(reference, paint), 1)

    @Test
    fun referenceCannotBePromotedToPaperAndDoesNotDependOnLayerNameOrActiveIndex() {
        assertFalse(document.canUseRevpBackground())
        val file = Files.createTempFile("reference-layer", ".zip").toFile()
        try {
            for (format in RasterFormat.entries) {
                ZipOutputStream(file.outputStream()).use { zip ->
                    codec.writeManifest(zip, format, document)
                    val count = if (format == RasterFormat.REVP) 3 else 2
                    repeat(count) { i ->
                        zip.putNextEntry(ZipEntry(format.layerPath(i)))
                        zip.write(0)
                        zip.closeEntry()
                    }
                }
                codec.open(file).use { zip ->
                    val result = codec.readManifest(zip, format)
                    assertTrue(result.editable)
                    assertEquals(document, result.document)
                    if (format == RasterFormat.REVP) {
                        assertTrue(result.syntheticPaper)
                        val json = JSONObject(zip.readEntry("meta.json").decodeToString())
                        assertEquals(id, json.getString("reference_layer_uuid"))
                        val tree = JdkProjectXml.read(zip.readEntry("layers.xml"), "layers")
                        val layers = tree.getElementsByTagName("paintlayer")
                        assertEquals(id, layers.item(1).attributes.getNamedItem("uuid").nodeValue)
                    }
                }
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun ambiguousIdentitiesAndNonPaintReferencesAreNotSerializable() {
        fun reject(first: RasterLayer, second: RasterLayer) {
            val invalid = document.copy(layers = listOf(first, second))
            assertFailsWith<ProjectFormatException> { limits.validate(invalid) }
        }
        for (layer in listOf(
            paint.copy(isReference = true), paint.copy(uuid = id.lowercase()), paint.copy(uuid = "{$id}"),
            paint.copy(uuid = "broken"), paint.copy(uuid = PAPER_UUID),
            paint.copy(uuid = "00000000-0000-0000-0000-000000000000"),
        )) {
            reject(reference, layer)
        }
        for (unsupported in listOf(
            reference.copy(isBackground = true), reference.copy(node = LayerNode(LayerKind.Fill, argument = -1)),
        )) {
            reject(unsupported, paint)
        }
        val bytes = ByteArrayOutputStream()
        val issue = assertFailsWith<ProjectFormatException> { writePsd(bytes, limits, document, { _, _ -> }, {}) }
        assertEquals(ProjectIssue.FEATURES, issue.issue)
        assertEquals(0, bytes.size())
    }
}
