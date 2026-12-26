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
