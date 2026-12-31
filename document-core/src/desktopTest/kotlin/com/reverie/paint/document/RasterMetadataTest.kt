// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AuthorProfile
import com.reverie.paint.model.CanvasOrientation
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*
import org.json.JSONArray
import org.json.JSONObject

class RasterMetadataTest {
    private val codec = ProjectArchiveCodec(RasterLimits(256, 65536, 10, 655360, 80), JdkProjectXml)
    private val base = RasterDocument(200, 80, listOf(RasterLayer("Paint", true, 255)), 0)
    private val data = RasterMetadata(600, 1_788_364_701_123L, 123456, 86400L)
    private val temp = Files.createTempFile("metadata-", ".zip").toFile()

    @AfterTest
    fun close() {
        temp.delete()
    }

    private fun write(format: RasterFormat, metadata: RasterMetadata = data) {
        ZipOutputStream(temp.outputStream()).use { zip ->
            codec.writeManifest(zip, format, base, metadata)
            val count = if (format == RasterFormat.ORA) 1 else 2
            repeat(count) {
                zip.putNextEntry(ZipEntry(format.layerPath(it)))
                zip.write(1)
                zip.closeEntry()
            }
        }
    }

    private fun read(format: RasterFormat) = codec.open(temp).use { codec.readManifest(it, format) }

    private fun replace(format: RasterFormat, path: String, action: (String) -> String): RasterProject {
        write(format)
        val entries = codec.open(temp).use { zip ->
            zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
        }
        ZipOutputStream(temp.outputStream()).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(if (name == path) action(bytes.decodeToString()).encodeToByteArray() else bytes)
                zip.closeEntry()
            }
        }
        return read(format)
    }

    @Test
    fun optionalCanvasViewsRoundTripWithoutChangingDocumentGeometry() {
        for (format in RasterFormat.entries) {
            write(format, RasterMetadata())
            assertEquals(RasterView(), read(format).metadata.view)
            for (orientation in CanvasOrientation.entries) {
                val view = RasterView(orientation)
                write(format, RasterMetadata(view = view))
                val project = read(format)
                assertTrue(project.editable)
                assertEquals(view, project.metadata.view)
                assertEquals(base, project.document)
            }
            for (index in listOf(-1, 0, 1)) {
                assertFailsWith<ProjectFormatException> {
                    write(format, data.copy(view = RasterView(collapsedGroups = setOf(index))))
                }
            }
        }
    }

    @Test
    fun unsupportedViewHintsAreIgnoredWithoutAllowingAnOverwrite() {
        for ((field, hint) in listOf(
            "canvasOrientation" to 90, "canvasOrientation" to "clockwise",
            "collapsedGroups" to false, "collapsedGroups" to JSONArray().put(2),
            "collapsedGroups" to JSONArray().put("Missing"),
            "collapsedGroups" to JSONArray().put("x".repeat(100)),
            "collapsedGroups" to JSONArray(List(11) { "Old" }),
        )) {
            val project = replace(RasterFormat.REVP, "meta.json") {
                JSONObject(it).put(field, hint).toString()
            }
            assertFalse(project.editable)
            assertEquals(RasterView(), project.metadata.view)
            assertEquals(base, project.document)
        }
        val project = replace(RasterFormat.ORA, "stack.xml") {
            it.replace("<image ", "<image reverie:canvas-orientation='clockwise' ")
        }
        assertFalse(project.editable)
        assertEquals(RasterView(), project.metadata.view)
        assertEquals(base, project.document)
    }

    @Test
    fun pigmentMixingSurvivesBothArchivesAndUnknownVersionsStayReadOnly() {
        for (format in RasterFormat.entries) {
            for (value in listOf(true, false)) {
                write(format, data.copy(pigmentMixing = value))
                val project = read(format)
                assertEquals(value, project.metadata.pigmentMixing)
                assertTrue(project.editable)
            }
        }
        val unknown = replace(RasterFormat.REVP, RevpManifest.ENTRY) {
            JSONObject(it).put("pigment_version", 2).put("pigment_mixing", true).toString()
        }
        assertNull(unknown.metadata.pigmentMixing)
        assertFalse(unknown.editable)
    }

    @Test
    fun bothArchivesCarryNumbersButNoIdentity() {
        for (format in RasterFormat.entries) {
            write(format)
            val project = read(format)
            assertTrue(project.editable)
            assertEquals(data, project.metadata)
            assertEquals(base, project.document)
        }
        write(RasterFormat.REVP)
        codec.open(temp).use {
            val manifest = assertNotNull(RevpManifest.read(it))
            assertEquals(data.dpi, manifest.dpi)
            assertEquals(data.strokeCount, manifest.strokeCount)
            assertEquals(data.elapsedSeconds, manifest.elapsedSeconds)
            assertFalse(manifest.json.has("author"))
            assertEquals("", manifest.masterFilePath)
        }
    }

    @Test
    fun androidMetadataSurvivesAnImportAsAnEditableCopy() {
        val android = replace(RasterFormat.REVP, "meta.json") {
            JSONObject(it).put("appName", "ReveriePaint").put("createdTime", "2025-08-15T09:30:45Z")
                .put("author", JSONObject().put("name", "A")).toString()
        }
        assertFalse(android.editable)
        val created = java.time.Instant.parse("2025-08-15T09:30:45Z").toEpochMilli()
        assertEquals(data.copy(createdTime = created), android.metadata)
        assertEquals(base, android.document)
    }

    @Test
    fun nativeAndroidExportsOmitTheAuthorFlagButPreserveTheirSixCreditFields() {
        val profile = AuthorProfile(name = "A", email = "a@example.test", copyright = "CC BY 4.0")
        val credit = JSONObject(profile.toJson()).apply { remove("enabled") }
        val android = replace(RasterFormat.REVP, "meta.json") {
            JSONObject(it).put("appName", "ReveriePaint").put("author", credit).toString()
        }
        assertEquals(profile, android.metadata.author)
        assertFalse(android.editable)

        val extra = replace(RasterFormat.REVP, "meta.json") {
            JSONObject(it).put("author", credit.put("foreign", "keep")).toString()
        }
        assertFalse(extra.editable)
        assertNull(extra.metadata.author)
    }

    @Test
    fun malformedEmbeddedCreditsDoNotPreventViewingOrBecomeSaveTargets() {
        val nested = "[".repeat(4000) + "]".repeat(4000)
        val project = replace(RasterFormat.ORA, "stack.xml") {
            it.replace("<image ", "<image reverie:author='$nested' ")
        }
        assertFalse(project.editable)
        assertNull(project.metadata.author)
        assertEquals(base, project.document)
    }

    @Test
    fun invalidAndUnknownValuesCannotBecomeSaveTargets() {
        for ((field, value) in listOf("dpi" to 0, "strokeCount" to -1, "elapsedSeconds" to "40", "extra" to 1)) {
            val project = replace(RasterFormat.REVP, "meta.json") { JSONObject(it).put(field, value).toString() }
            assertFalse(project.editable)
        }
        val wide = replace(RasterFormat.ORA, "stack.xml") { it.replace("xres=\"600\"", "xres=\"72\"") }
        assertNull(wide.metadata.dpi)
        assertFalse(wide.editable)
        val unknown = replace(RasterFormat.ORA, "stack.xml") { it.replace("reverie:stroke-count", "reverie:future") }
        assertNull(unknown.metadata.strokeCount)
        assertFalse(unknown.editable)
    }

    @Test
    fun invalidPropertiesAreRejectedBeforeWriting() {
        assertFailsWith<IllegalArgumentException> { data.copy(dpi = 1201) }
        assertFailsWith<IllegalArgumentException> { data.copy(createdTime = 0) }
        assertFailsWith<IllegalArgumentException> { data.copy(strokeCount = -1) }
        assertFailsWith<IllegalArgumentException> { data.copy(elapsedSeconds = -1) }
    }
}
