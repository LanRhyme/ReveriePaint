// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.DesktopPreferences
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.model.AuthorProfile
import com.reverie.paint.model.AuthorProfilePreset
import com.reverie.paint.studio.StudioState
import java.nio.file.Files
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import kotlin.test.*

class AuthorMetadataTest {
    private val directory = Files.createTempDirectory("paint-author-").toFile()
    private val author = AuthorProfile(
        name = "Artist <R> & 画师🎨", nickname = "R", organization = "Team 🎨", email = "r@example.test",
        website = "https://example.test/artist", copyright = "CC BY 4.0",
    )

    @AfterTest
    fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    @Test
    fun presetsAndActiveSelectionSurviveRestartWithUnicodeAndEscapes() {
        val state = StudioState()
        state.authorProfiles = state.authorProfiles.create("Studio \"A\"").update(
            author.copy(name = "A\n\\B\t{test}🎨", enabled = false),
        )
        val active = state.authorProfiles.active
        assertEquals(active, AuthorProfilePreset.fromJson(active.toJson()))
        DesktopPreferences(directory).save(state)
        val restored = StudioState()
        DesktopPreferences(directory).restore(restored)
        assertEquals(state.authorProfiles, restored.authorProfiles)
        assertNull(restored.authorProfiles.active.profile.forExport())
    }

    @Test
    fun signedArchivesRemainEditableAndProtectPreviousAttribution() {
        assertTrue(Core.newDocument(6, 5, 0))
        val meta = RasterMetadata(dpi = 600, createdTime = 300, author = author)
        for (ext in DocumentFiles.projectExtensions) {
            val file = directory.resolve("a.$ext")
            val version = DocumentFiles.saveProject(file, null, meta)
            val opened = DocumentFiles.load(file)
            assertTrue(opened.writable)
            assertEquals(meta, opened.metadata)
            ZipFile(file).use { zip ->
                val layer = zip.entries().asSequence().first { it.name.endsWith(".png") }
                assertFalse(zip.getInputStream(layer).readBytes().decodeToString().contains(author.email))
            }
            val before = file.readBytes()
            val failure = assertFailsWith<FileFailure> {
                DocumentFiles.saveProject(file, version, meta.copy(author = null))
            }
            assertEquals(FileError.SAVE_COPY, failure.issue)
            assertContentEquals(before, file.readBytes())
            DocumentFiles.saveProject(file, version, meta.copy(dpi = 300))
            assertEquals(author, DocumentFiles.load(file).metadata.author)
        }
    }

    @Test
    fun rasterExportsRespectEmbeddingScopePreserveDpiAndRoundTrip() {
        assertTrue(Core.newDocument(6, 5, 0))
        for (ext in listOf("png", "jpg")) {
            val file = directory.resolve("a.$ext")
            DocumentFiles.export(file, 600, author)
            val data = file.readBytes().decodeToString()
            if (ext == "png") {
                assertContains(data, "iTXtAuthor")
                assertContains(data, author.name)
                assertContains(data, author.organization)
                assertContains(data, "${author.website} | ${author.email}")
            } else {
                assertContains(data, "Artist &lt;R&gt; &amp; 画师🎨")
                assertContains(data, "Exif\u0000\u0000II")
                assertFalse(data.contains(author.email))
                assertFalse(data.contains(author.organization))
            }
            assertContains(data, author.copyright)
            assertEquals(6, ImageIO.read(file).width)
            assertEquals(600, DocumentFiles.load(file).metadata.dpi)
            DocumentFiles.export(file, 600, author.copy(enabled = false))
            val anonymous = file.readBytes().decodeToString()
            assertFalse(anonymous.contains("iTXtAuthor"))
            assertFalse(anonymous.contains("dc:creator"))
            assertFalse(anonymous.contains(author.copyright))
        }
    }

    @Test
    fun oversizedJpegCreditCannotDestroyThePreviousExport() {
        assertTrue(Core.newDocument(3, 3, 0))
        val file = directory.resolve("a.jpg")
        DocumentFiles.export(file)
        val previous = file.readBytes()
        val failure = assertFailsWith<FileFailure> {
            DocumentFiles.export(file, author = author.copy(name = "A".repeat(65536)))
        }
        assertEquals(FileError.LIMIT, failure.issue)
        assertContentEquals(previous, file.readBytes())
    }
}
