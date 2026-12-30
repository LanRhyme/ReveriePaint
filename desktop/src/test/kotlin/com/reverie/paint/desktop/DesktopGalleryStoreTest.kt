// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.createTestSymbolicLink
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.gallery_index_unavailable
import com.reverie.paint.studio.resources.gallery_recent_only
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.Properties
import kotlin.test.*

class DesktopGalleryStoreTest {
    private val root = Files.createTempDirectory("gallery-index").toFile()
    private val settings = root.resolve("settings.properties")
    private val index = root.resolve("gallery.properties")
    private val state = StudioState()

    @AfterTest fun finish() {
        root.deleteRecursively()
    }

    private fun read() = DesktopPreferences(root).also { it.restore(state) }
    private fun files(count: Int) = List(count) { root.resolve("art-$it.revp") }

    private fun legacy(): List<File> {
        val paths = files(192)
        val data = Properties().apply {
            setProperty("version", "1")
            setProperty("recent.0", paths[3].path)
            paths.forEachIndexed { i, file -> setProperty("gallery_$i", file.path) }
            setProperty("gallery_folder_0", "Books")
            setProperty("gallery_folder_1", "草稿")
            setProperty("gallery_parent_1", "0")
            setProperty("gallery_member_191", "1")
            setProperty("gallery_cover_0", "191")
            setProperty("gallery_cover_1", "191")
        }
        settings.writer().use { data.writeSettings(it) }
        return paths
    }

    private fun checkCovers(prefs: DesktopPreferences, target: File) {
        assertEquals("Books/草稿", prefs.galleryFolders.membership[target.path])
        assertEquals(mapOf("Books" to target.path, "Books/草稿" to target.path), prefs.galleryFolders.covers)
    }

    @Test fun legacyLastEntryKeepsBothCoversAcrossCopySaveAsReopenAndRestart() {
        val old = legacy()
        val prefs = read()
        assertEquals(old, prefs.gallery)
        prefs.saveBrush(prefs.captureBrush(state))
        assertFalse(index.exists())
        assertTrue(settings.readText().contains("gallery_member_191"))
        val copy = root.resolve("copy.revp")
        val saved = root.resolve("new 🌿 - file.ora")
        assertEquals(listOf(copy), prefs.rememberCopies(listOf(copy), "Books/草稿"))
        assertEquals(193, prefs.gallery.size)
        assertEquals(old.last(), prefs.gallery.last())
        prefs.rememberProject(saved)
        prefs.rememberProject(old.last(), "Books")
        checkCovers(prefs, old.last())
        prefs.save(state)
        val migrated = settings.readText()
        assertTrue("gallery_index_version=1" in migrated)
        assertFalse("gallery_member_" in migrated || "gallery_0=" in migrated || "recent_0=" in migrated)
        val restored = read()
        assertEquals(194, restored.gallery.size)
        assertEquals(prefs.gallery, restored.gallery)
        assertEquals(listOf(old.last(), saved, copy, old[3]), restored.recent)
        checkCovers(restored, old.last())
        assertEquals("Books/草稿", restored.galleryFolders.membership[copy.path])
        val renamed = root.resolve("renamed.revp")
        restored.renamedGalleryFile(old.last(), renamed)
        restored.save(state)
        val next = read()
        checkCovers(next, renamed)
        next.forgetProjects(setOf(renamed.path))
        next.save(state)
        val final = read()
        assertTrue(final.galleryFolders.covers.isEmpty())
        assertFalse(renamed in final.gallery || renamed in final.recent)
        assertEquals("Books/草稿", final.galleryFolders.membership[copy.path])
    }

    @Test fun fullCatalogAllowsExistingWorkAndKeepsRecentOnlyItemsSeparateAfterSpaceOpens() {
        val prefs = read()
        val files = List(MAX_GALLERY) { root.resolve("Study-" + "long-path-".repeat(10) + "$it.ora") }
        val cover = files.last()
        prefs.addGalleryFiles(files, "")
        prefs.galleryFolders.restore(
            listOf("Books", "Books/草稿"), mapOf(cover.path to "Books/草稿"),
            mapOf("Books" to cover.path, "Books/草稿" to cover.path),
        )
        val extra = root.resolve("Save As.ora")
        prefs.rememberProject(extra)
        assertEquals(Res.string.gallery_recent_only, prefs.galleryNotice)
        prefs.dismissGalleryNotice()
        prefs.rememberProject(extra)
        assertNull(prefs.galleryNotice)
        assertEquals(files, prefs.gallery)
        assertEquals(0, prefs.gallerySpace)
        prefs.save(state)
        assertTrue(index.length() > 128 * 1024)
        assertTrue(settings.length() < 128 * 1024)
        val full = read()
        assertEquals(files, full.gallery)
        assertEquals(listOf(extra), full.recent)
        checkCovers(full, cover)
        full.rememberProject(cover)
        assertNull(full.galleryNotice)
        assertEquals(cover, full.gallery.first())
        assertEquals(listOf(cover, extra), full.recent)
        full.forgetProjects(setOf(files.first().path))
        full.save(state)
        val restarted = read()
        assertEquals(1, restarted.gallerySpace)
        assertFalse(extra in restarted.gallery)
        assertTrue(extra in restarted.recent)
        checkCovers(restarted, cover)
        restarted.rememberProject(extra, "Books")
        assertEquals(0, restarted.gallerySpace)
        assertEquals("Books", restarted.galleryFolders.membership[extra.path])
        assertNull(restarted.galleryNotice)
        restarted.save(state)
        checkCovers(read(), cover)
    }

    @Test fun oldRecentSeedsOnlyTheMigrationAndAnIndexSurvivesMissingSettings() {
        val old = legacy()
        val extra = root.resolve("last.ora")
        val original = settings.readBytes()
        val data = Properties().also { values -> settings.reader().use(values::load) }
        data.setProperty("recent.0", extra.path)
        settings.writer().use { data.writeSettings(it) }
        val prefs = read()
        assertEquals(old + extra, prefs.gallery)
        prefs.forgetProjects(setOf(old.first().path))
        prefs.save(state)
        val published = index.readBytes()
        // The process can stop after committing the index but before replacing inline preferences.
        settings.writeBytes(original)
        val current = read()
        assertEquals(prefs.gallery, current.gallery)
        current.save(state)
        assertContentEquals(published, index.readBytes())
        Files.move(settings.toPath(), root.resolve("without-settings").toPath())
        val standalone = read()
        assertEquals(prefs.gallery, standalone.gallery)
        assertEquals(listOf(extra), standalone.recent)
        checkCovers(standalone, old.last())
    }

    @Test fun concurrentSavesKeepRemoteChangesAndRejectDivergentSnapshotsWithoutReplacingEitherFile() {
        val old = legacy()
        val first = read()
        val stale = read()
        first.forgetProjects(setOf(old.first().path))
        first.save(state)
        val latest = index.readBytes()
        stale.save(state)
        assertContentEquals(latest, index.readBytes())
        val previous = settings.readBytes()
        stale.rememberProject(root.resolve("another.revp"))
        assertFailsWith<IOException> { stale.save(state) }
        assertContentEquals(latest, index.readBytes())
        assertContentEquals(previous, settings.readBytes())
        checkCovers(read(), old.last())
    }

    @Test fun blockedMigrationAndMissingOrChangedDestinationNeverDestroyTheLastIndex() {
        val old = legacy()
        val prefs = read()
        val original = settings.readBytes()
        assertTrue(index.mkdir())
        assertFailsWith<IOException> { prefs.save(state) }
        assertContentEquals(original, settings.readBytes())
        assertTrue(index.delete())
        checkCovers(read(), old.last())
        prefs.save(state)
        val bytes = index.readBytes()
        val version = settings.readBytes()
        index.writeText("version=99\n")
        assertFailsWith<IOException> { prefs.save(state) }
        assertEquals("version=99\n", index.readText())
        assertContentEquals(version, settings.readBytes())
        Files.move(index.toPath(), root.resolve("newer").toPath())
        assertFailsWith<IOException> { prefs.save(state) }
        val missing = read()
        assertEquals(Res.string.gallery_index_unavailable, missing.galleryNotice)
        missing.save(state)
        assertFalse(index.exists())
        index.writeBytes(bytes)
        checkCovers(read(), old.last())
    }

    @Test fun corruptIndexBeforeMigrationKeepsAllLegacySlotsUntilAValidRetry() {
        val old = legacy()
        val broken = "incomplete\n".encodeToByteArray()
        index.writeBytes(broken)
        val fallback = read()
        assertEquals(Res.string.gallery_index_unavailable, fallback.galleryNotice)
        checkCovers(fallback, old.last())
        fallback.forgetProjects(setOf(old.last().path))
        fallback.save(state)
        assertContentEquals(broken, index.readBytes())
        assertTrue("gallery_member_191=1" in settings.readText())
        Files.move(index.toPath(), root.resolve("damaged").toPath())
        val retry = read()
        assertNull(retry.galleryNotice)
        checkCovers(retry, old.last())
        retry.save(state)
        checkCovers(read(), old.last())
    }

    private fun assertProtected(project: File) {
        val restored = read()
        assertEquals(Res.string.gallery_index_unavailable, restored.galleryNotice)
        assertTrue(restored.gallery.isEmpty())
        restored.rememberProject(project)
        restored.windowWidth = 1388
        restored.save(state)
        assertTrue("width=1388" in settings.readText())
    }

    @Test fun corruptOrOversizedIndexesAreNotSilentlyReplacedOnClose() {
        val old = legacy()
        read().save(state)
        val original = index.readBytes()
        for (damaged in listOf(
            original.copyOf(original.size - 1),
            original.decodeToString().replace("art-5.", "alt-5.").encodeToByteArray(),
            "version=999\n".encodeToByteArray(), "version=1\ninvalid=\\uQ123".encodeToByteArray(),
            byteArrayOf(-1, -4),
        )) {
            index.writeBytes(damaged)
            assertProtected(old.first())
            assertContentEquals(damaged, index.readBytes())
        }
        val limit = DesktopGalleryStore.MAX_BYTES + 1L
        RandomAccessFile(index, "rw").use { it.setLength(limit) }
        assertProtected(old.first())
        assertEquals(limit, index.length())
    }

    @Test fun redirectedIndexesAreNotReadOrReplacedOnClose() {
        val old = legacy()
        read().save(state)
        val foreign = root.resolve("foreign")
        Files.move(index.toPath(), foreign.toPath())
        val original = foreign.readBytes()
        createTestSymbolicLink(index, foreign)
        assertProtected(old.first())
        assertTrue(Files.isSymbolicLink(index.toPath()))
        assertContentEquals(original, foreign.readBytes())
    }
}
