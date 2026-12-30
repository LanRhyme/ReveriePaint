// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Manifest interoperability independent of Compose, AWT and the native raster engine. */
class ProjectArchiveCodecTest {
    private val limits = RasterLimits(1024, 1_048_576, 5, 5_242_880, 128, setOf("normal", "multiply"))
    private val codec = ProjectArchiveCodec(limits, JdkProjectXml)
    private val file = Files.createTempFile("清单", ".zip").toFile()

    @AfterTest
    fun close() {
        file.delete()
    }

    @Test
    fun `both formats preserve the bottom-first image while Android sees a protected lowest layer`() {
        val document = RasterDocument(
            16, 8,
            listOf(
                RasterLayer("纸", false, 122, locked = true),
                RasterLayer("墨 🐈", true, 255, blendMode = "multiply", alphaLocked = true),
            ),
            1,
        )
        for (format in RasterFormat.entries) {
            val revp = format == RasterFormat.REVP
            val base = if (revp) 1 else 0
            ZipOutputStream(file.outputStream()).use { zip ->
                codec.writeManifest(zip, format, document, 12345)
                for (index in 0 until document.layers.size + base) {
                    zip.putNextEntry(ZipEntry(format.layerPath(index)))
                    zip.write(0) // Only the host decodes the actual PNG bytes.
                    zip.closeEntry()
                }
            }
            codec.open(file).use { zip ->
                val result = codec.readManifest(zip, format)
                assertEquals(document, result.document)
                assertEquals(format.layerPath(base), result.sources.first().path)
                assertEquals(revp, result.syntheticPaper)
                assertTrue(result.editable)
                if (revp) {
                    val manifest = RevpManifest.read(zip)!!
                    assertEquals(12345L, manifest.createdTime)
                    assertEquals(3, manifest.layerCount)
                    assertEquals(2, manifest.selectedLayerIndex())
                    assertTrue(manifest.json.getJSONArray("layers").getJSONObject(0).getBoolean("background"))
                }
            }
        }
    }

    @Test
    fun `ORA remembers an active mask without selecting other masks or changing legacy defaults`() {
        val format = RasterFormat.ORA
        val legacy = RasterLayer("Shared", true, 255, locked = true, node = LayerNode(maskEnabled = true))
        val mask = LayerNode(
            maskDefaultBlack = true, maskOpacity = 127,
            maskEnabled = false, maskSelected = true, maskLocked = true, maskName = " 遮罩 🌿 & <\"'> ",
        )
        val named = RasterLayer("Shared", true, 203, node = mask, colorLabel = 8)
        val document = RasterDocument(3, 2, listOf(legacy, named), 1)
        ZipOutputStream(file.outputStream()).use { zip ->
            codec.writeManifest(zip, format, document)
            for (index in document.layers.indices) {
                for (path in listOf(format.layerPath(index), oraMaskPath(index))) {
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(0)
                    zip.closeEntry()
                }
            }
        }
        codec.open(file).use { zip ->
            val xml = zip.readEntry("stack.xml").decodeToString()
            val attributes = listOf("mask-name", "mask-locked", "mask-default-black", "mask-opacity", "mask-selected")
            for (attribute in attributes) {
                assertEquals(1, Regex("reverie:$attribute=").findAll(xml).count())
            }
            val result = codec.readManifest(zip, format)
            assertTrue(result.editable)
            assertEquals(document, result.document)
        }
        assertEquals(ProjectIssue.DAMAGED, assertFailsWith<ProjectFormatException> {
            ZipOutputStream(file.outputStream()).use { codec.writeManifest(it, format, document.copy(active = 0)) }
        }.issue)
    }

    @Test
    fun `ORA rejects orphaned or malformed mask attributes before image decoding`() {
        fun read(attributes: String, namespace: String = EXTENSION): LayerNode {
            val xml = """<image version="0.0.3" w="1" h="1" xmlns:reverie="$namespace">
                <stack><layer src="data/layer0.png" $attributes/></stack></image>"""
            ZipOutputStream(file.outputStream()).use { zip ->
                for ((name, content) in mapOf(
                    "mimetype" to RasterFormat.ORA.mime, "stack.xml" to xml,
                    "data/layer0.png" to "", "data/mask0.png" to "",
                )) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(content.encodeToByteArray())
                    zip.closeEntry()
                }
            }
            return codec.open(file).use { codec.readManifest(it, RasterFormat.ORA).document.layers.single().node }
        }
        val mask = "reverie:mask-src='data/mask0.png' reverie:mask-enabled='true'"
        val uuid = "a12c7b3f-2221-43b1-aaa1-009940995510"
        val identity = "reverie:mask-uuid='$uuid'"
        assertEquals(uuid, read("$mask $identity").maskUuid)
        for (invalid in listOf(identity, "$mask reverie:mask-uuid='bad'", "$mask $identity reverie:uuid='$uuid'")) {
            assertFailsWith<ProjectFormatException> { read(invalid) }
        }
        assertFalse(read(mask).maskSelected)
        assertFalse(read("$mask selected='true'").maskSelected)
        assertTrue(read("$mask selected='true' reverie:mask-selected='true'").maskSelected)
        assertFalse(read(mask).maskDefaultBlack)
        assertEquals(255, read(mask).maskOpacity)
        for (value in listOf(0, 1, 128, 254, 255)) {
            assertEquals(value, read("$mask reverie:mask-opacity='$value'").maskOpacity)
        }
        for (value in listOf("", "-1", "256", "0.5", "1e2", " 64", "+1", "2147483648")) {
            assertEquals(ProjectIssue.DAMAGED, assertFailsWith<ProjectFormatException> {
                read("$mask reverie:mask-opacity='$value'")
            }.issue, value)
        }
        read("$mask reverie:mask-locked='false'")
        assertFalse(read("$mask reverie:mask-default-black='false'").maskDefaultBlack)
        assertTrue(read("$mask reverie:mask-default-black='true'").maskDefaultBlack)
        for (attrs in listOf(
            "reverie:mask-selected='false'", "selected='true' reverie:mask-selected='true'",
            "$mask reverie:mask-selected='true'", "$mask selected='false' reverie:mask-selected='true'",
            "$mask selected='true' reverie:mask-selected='1'",
            "reverie:mask-opacity='255'", "reverie:mask-opacity='0'",
            "reverie:mask-name='Orphan'", "reverie:mask-locked='false'",
            "reverie:mask-default-black='true'", "reverie:mask-default-black='false'",
            "$mask reverie:mask-default-black='1'", "$mask reverie:mask-default-black=''",
            "$mask reverie:mask-locked='1'", "$mask reverie:mask-name=''",
            "$mask reverie:mask-name='  '", "$mask reverie:mask-name='${"A".repeat(129)}'",
        )) {
            assertEquals(ProjectIssue.DAMAGED, assertFailsWith<ProjectFormatException> { read(attrs) }.issue, attrs)
        }
        assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> {
            read("$mask reverie:mask-locked='true'", "urn:unexpected")
        }.issue)
        assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> {
            read("reverie:mask-selected='true'", "urn:unexpected")
        }.issue)
        assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> {
            read("reverie:mask-opacity='128'", "urn:unexpected")
        }.issue)
        assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> {
            read("xmlns:rp='$EXTENSION' rp:mask-opacity='15' reverie:mask-opacity='128'", "urn:unexpected")
        }.issue)
    }

    @Test
    fun `manifest pixel budget counts every real layer but excludes the reserved paper`() {
        val format = RasterFormat.REVP
        val document = RasterDocument(1024, 1024, List(5) { RasterLayer("层 $it", false, 255) }, 4)
        ZipOutputStream(file.outputStream()).use { zip ->
            codec.writeManifest(zip, format, document)
            for (index in 0..document.layers.size) {
                zip.putNextEntry(ZipEntry(format.layerPath(index)))
                zip.write(0)
                zip.closeEntry()
            }
        }
        codec.open(file).use { zip ->
            val result = codec.readManifest(zip, format)
            assertTrue(result.syntheticPaper)
            assertEquals(document, result.document)
            // Keep layer count and dimensions valid but lower the total pixel budget by one.
            val smaller = ProjectArchiveCodec(limits.copy(maxTotalPixels = limits.maxTotalPixels - 1), JdkProjectXml)
            val error = assertFailsWith<ProjectFormatException> { smaller.readManifest(zip, format) }
            assertEquals(ProjectIssue.LIMIT, error.issue)
        }
    }

    @Test
    fun `conflicting XML and JSON never replace a raster stack but library inspection stays available`() {
        val text = """
            {"version":1,"width":10,"height":20,"layers":[{"name":"paper","locked":true,"background":true}]}
        """.trimIndent()
        writeRevp(text, """<layers><paintlayer name="other" filename="layer_000.png" background="1"/></layers>""")
        ZipFile(file).use { zip ->
            val manifest = RevpManifest.read(zip)!!
            assertEquals(10, manifest.width)
            assertEquals(1, manifest.layerCount)
            val error = assertFailsWith<ProjectFormatException> { codec.readManifest(zip, RasterFormat.REVP) }
            assertEquals(ProjectIssue.DAMAGED, error.issue)
        }
    }

    @Test
    fun `library metadata can describe an animated infinite document outside static import limits`() {
        val text = """
            {
                "version":2,"width":5,"height":6,"infiniteCanvas":true,"canvasWidth":9876,"canvasHeight":3456,
                "layers":[{"name":"frame","animated":true}],"activeTextLayers":[{"text":"笔触"}]
            }
        """.trimIndent()
        writeRevp(text, """<layers raster="tiles-v1"/>""")
        ZipFile(file).use { zip ->
            val manifest = RevpManifest.read(zip)!!
            assertEquals(9876, manifest.width)
            assertEquals(3456, manifest.height)
            assertTrue(manifest.isAnimation)
            assertFalse(manifest.isCollab)
            assertEquals(1, manifest.json.getJSONArray("activeTextLayers").length())
            val error = assertFailsWith<ProjectFormatException> { codec.readManifest(zip, RasterFormat.REVP) }
            assertEquals(ProjectIssue.FEATURES, error.issue)
        }
    }

    private fun writeRevp(metadata: String, xml: String) {
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, data) in listOf("meta.json" to metadata, "layers.xml" to xml, "layer_000.png" to "x")) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data.encodeToByteArray())
                zip.closeEntry()
            }
        }
    }
}
