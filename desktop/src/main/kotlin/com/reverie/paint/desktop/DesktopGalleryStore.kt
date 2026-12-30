// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.studio.home.GalleryFolders
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.Properties
import java.util.zip.CRC32

internal const val MAX_GALLERY = 2048
internal const val MAX_RECENT = 8

/** A snapshot contains paths and virtual membership only. No filesystem scan is part of restoration. */
internal data class GalleryIndex(
    val files: List<File> = emptyList(),
    val recent: List<File> = emptyList(),
    val folders: Set<String> = emptySet(),
    val membership: Map<String, String> = emptyMap(),
    val covers: Map<String, String> = emptyMap(),
) {
    constructor(files: List<File>, recent: List<File>, tree: GalleryFolders) :
        this(files, recent, tree.folders, tree.membership, tree.covers)

    fun restore(tree: GalleryFolders) = tree.restore(folders.toList(), membership, covers)
}

/**
 * Keep artwork and covers in one atomic index, separate from the smaller settings budget. Older
 * builds read only inline entries, so they cannot see edits made after migration. Never emit a
 * partial compatibility list: a later import of those paths could resurrect forgotten work.
 */
internal class DesktopGalleryStore(directory: File) {
    private val file = directory.resolve("gallery.properties")
    private var baseline = GalleryIndex()
    private var external = false
    var unavailable = false
        private set

    fun restore(settings: Properties?): GalleryIndex {
        unavailable = false
        external = false
        val restored = try {
            val version = FileVersion.observe(file)
            read(version, settings).also { external = version.exists }
        } catch (_: IOException) {
            unavailable = true
            legacyFallback(settings)
        } catch (_: SecurityException) {
            unavailable = true
            legacyFallback(settings)
        }
        baseline = restored
        return restored
    }

    private fun legacyFallback(settings: Properties?): GalleryIndex =
        if (settings?.containsKey(MARKER) == true) GalleryIndex() else decode(settings, legacy = true)

    /**
     * Called under the preference writer's existing lock. Preflight both payloads before publishing.
     * Commit the index before retiring any inline slots. If the settings write then fails, the
     * complete index already wins on restart. A brush-only update never touches the gallery.
     */
    fun stageLocked(disk: Properties?, next: Properties, local: GalleryIndex): (() -> Unit)? {
        if (unavailable) {
            // Preserve any legacy fallback as well as the unreadable index. Unrelated preferences
            // can still be saved; the caller has already warned about session-only gallery changes.
            disk?.stringPropertyNames()?.filter { it == MARKER || LEGACY_KEY.matches(it) }?.forEach {
                next.setProperty(it, disk.getProperty(it))
            }
            return null
        }
        val version = FileVersion.observe(file)
        val remote = read(version, disk)
        val selected = when {
            local == baseline -> remote
            remote == baseline || local == remote -> local
            else -> throw IOException("Gallery changed in a different window")
        }
        if (!version.exists && selected == GalleryIndex() && remote == selected) return null
        next.setProperty(MARKER, VERSION)
        val payload = if (!version.exists || remote != selected) encode(selected) else null
        return {
            if (payload != null) atomicWrite(file, version) { it.write(payload) } else version.checkCurrent()
            external = true
            baseline = local
        }
    }

    private fun read(version: FileVersion, settings: Properties?): GalleryIndex {
        val marker = settings?.getProperty(MARKER)
        if (marker != null && marker != VERSION) throw IOException("Unknown gallery index version")
        if (!version.exists) {
            if (external || marker != null) throw IOException("Missing gallery index")
            return decode(settings, legacy = true)
        }
        if (!Files.isRegularFile(version.path, NOFOLLOW_LINKS) || version.sizeBytes !in 1L..MAX_BYTES.toLong()) {
            throw IOException("Invalid gallery index size or type")
        }
        val bytes = Files.newInputStream(version.path, NOFOLLOW_LINKS).use { it.readNBytes(MAX_BYTES + 1) }
        version.checkCurrent()
        if (bytes.size > MAX_BYTES) throw IOException("Gallery index too large")
        val values = Properties()
        try {
            bytes.decodeToString(throwOnInvalidSequence = true).reader().use { values.load(it) }
        } catch (error: IllegalArgumentException) {
            throw IOException("Invalid gallery index", error)
        }
        if (values.getProperty("version") != VERSION) throw IOException("Unknown gallery index version")
        val decoded = decode(values, legacy = false)
        // Only the legacy parser may skip bad slots. Reject duplicates, invalid folder references,
        // unknown fields, truncation, or a damaged path before replacing the new index.
        if (!encode(decoded).contentEquals(bytes)) throw IOException("Inconsistent gallery index")
        return decoded
    }

    private fun decode(values: Properties?, legacy: Boolean): GalleryIndex {
        if (values == null) return GalleryIndex()
        fun path(key: String): File? = try {
            values.getProperty(key)?.let(::File)?.toPath()?.takeIf { it.isAbsolute }?.normalize()?.toFile()
        } catch (_: InvalidPathException) {
            null
        }
        val count = if (legacy) MAX_GALLERY else {
            values.getProperty("gallery_count")?.toIntOrNull()?.takeIf { it in 0..MAX_GALLERY }
                ?: throw IOException("Invalid gallery count")
        }
        val recent = (0 until MAX_RECENT).mapNotNull { path("recent_$it") ?: path("recent.$it") }.distinct()
        val slots = List(count) { path("gallery_$it") }
        // Older profiles used recent files to seed their gallery. Never repeat this after migration.
        val indexed = slots.filterNotNull().distinct()
        val files = if (legacy && recent.isNotEmpty()) {
            indexed + (recent - indexed.toHashSet()).take(MAX_GALLERY - indexed.size)
        } else indexed
        val folders = GalleryFolders()
        values.restoreGalleryFolders(folders, files, slots)
        return GalleryIndex(files, recent, folders)
    }

    private fun encode(index: GalleryIndex): ByteArray {
        if (index.files.size > MAX_GALLERY || index.recent.size > MAX_RECENT) {
            throw IOException("Gallery capacity exceeded")
        }
        val values = Properties().apply {
            setProperty("version", VERSION)
            setProperty("gallery_count", index.files.size.toString())
            index.files.forEachIndexed { i, file -> setProperty("gallery_$i", file.path) }
            index.recent.forEachIndexed { i, file -> setProperty("recent_$i", file.path) }
            storeGalleryFolders(GalleryFolders().also(index::restore), index.files)
        }
        val payload = object : ByteArrayOutputStream() {
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                if (length > MAX_BYTES - size()) throw IOException("Gallery index too large")
                super.write(bytes, offset, length)
            }
        }
        payload.writer(Charsets.UTF_8).use { values.writeSettings(it) }
        val body = payload.toByteArray()
        val check = CRC32().apply { update(body) }.value
        val header = "checksum=$check\n".encodeToByteArray()
        if (body.size > MAX_BYTES - header.size) throw IOException("Gallery index too large")
        return header + body
    }

    internal companion object {
        const val MAX_BYTES = 4 * 1024 * 1024
        private const val MARKER = "gallery_index_version"
        private const val VERSION = "1"
        private val LEGACY_KEY = Regex("(gallery_((cover|member|folder|parent)_)?|recent[_.])[0-9]+")
    }
}
