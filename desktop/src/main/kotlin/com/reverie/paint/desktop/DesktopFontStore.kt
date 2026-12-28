// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.desktop.files.fileIO
import com.reverie.paint.desktop.files.valid
import com.reverie.paint.document.isSelectionLabel
import java.awt.Font
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest
import java.util.HexFormat

internal data class DesktopFontEntry(val id: String, val displayName: String)

/**
 * The label and the validated font travel in a single atomic record. Content IDs survive reimport
 * and document exchange. Neither project paths nor user-supplied filenames become local paths.
 */
internal class DesktopFontStore(directory: File) {
    private val folder = directory.resolve("custom_fonts").toPath().toAbsolutePath()
    private val lock = directory.resolve("custom_fonts.lock")
    private val cache = LinkedHashMap<String, Cached>(8, 0.75f, true)
    private class Cached(val font: Font, val version: FileVersion)
    private class Record(val entry: DesktopFontEntry, val bytes: ByteArray, val version: FileVersion)
    val extensions = listOf("ttf", "otf", "ttc")

    @Synchronized
    fun list(): List<DesktopFontEntry> = fileIO(FileError.DAMAGED) {
        if (!Files.isDirectory(folder, NOFOLLOW_LINKS)) return@fileIO emptyList()
        val result = mutableListOf<Pair<Long, DesktopFontEntry>>()
        Files.newDirectoryStream(folder, "*.font").use { paths ->
            for (path in paths) {
                val id = path.fileName.toString().removeSuffix(".font")
                val record = read(id) ?: continue
                result.add((record.version.modifiedMillis ?: 0L) to record.entry)
            }
        }
        result.sortedWith(compareBy({ it.first }, { it.second.id })).map { it.second }
    }

    @Synchronized
    fun importFont(source: File): DesktopFontEntry = fileIO(FileError.DAMAGED) {
        if (source.extension.lowercase() !in extensions) fail(FileError.EXTENSION)
        val name = source.nameWithoutExtension.trim()
        valid(isSelectionLabel(name, 255))
        val path = source.toPath()
        valid(Files.isRegularFile(path, NOFOLLOW_LINKS))
        val size = Files.size(path)
        if (size > MAX_BYTES) fail(FileError.LIMIT)
        valid(size > 0)
        val bytes = ByteArray(size.toInt())
        DataInputStream(Files.newInputStream(path, NOFOLLOW_LINKS)).use { input ->
            input.readFully(bytes)
            valid(input.read() == -1)
        }
        val id = identity(bytes)
        val target = folder.resolve("$id.font")
        var entry = DesktopFontEntry(id, name)
        // Decode from a stream: AWT can keep an opened font file locked on Windows.
        val font = Font.createFont(Font.TRUETYPE_FONT, bytes.inputStream())
        fileIO(FileError.WRITE) {
            Files.createDirectories(folder)
            valid(Files.isDirectory(folder, NOFOLLOW_LINKS))
            withLibraryLock(lock) {
                if (Files.exists(target, NOFOLLOW_LINKS)) {
                    // A damaged or foreign record cannot be overwritten simply by importing a matching file.
                    entry = read(id)?.entry ?: fail(FileError.CHANGED)
                } else {
                    atomicWrite(target.toFile(), FileVersion.absent(target)) { output ->
                        val data = DataOutputStream(output)
                        data.writeInt(MAGIC)
                        data.writeByte(VERSION)
                        data.writeUTF(name)
                        data.writeInt(bytes.size)
                        data.write(bytes)
                    }
                }
                remember(id, font, FileVersion.observe(target.toFile()))
            }
        }
        entry
    }

    /** The returned array belongs to the caller. Never expose a path for a preview to reopen later. */
    @Synchronized
    fun bytes(id: String): ByteArray? = read(id)?.bytes

    @Synchronized
    fun resolve(id: String): Font? {
        if (!ID.matches(id) || !Files.isDirectory(folder, NOFOLLOW_LINKS)) return null
        cache[id]?.let { cached ->
            try {
                cached.version.checkCurrent()
                return cached.font
            } catch (_: IOException) {
                cache.remove(id)
            }
        }
        val record = read(id) ?: return null
        return try {
            val font = fileIO(FileError.DAMAGED) { Font.createFont(Font.TRUETYPE_FONT, record.bytes.inputStream()) }
            remember(id, font, record.version)
            font
        } catch (_: IOException) {
            null
        }
    }

    @Synchronized
    fun delete(id: String): Boolean = fileIO(FileError.WRITE) {
        if (!ID.matches(id) || !Files.isDirectory(folder, NOFOLLOW_LINKS)) return@fileIO false
        var deleted = false
        withLibraryLock(lock) {
            val record = read(id) ?: return@withLibraryLock
            record.version.checkCurrent()
            Files.delete(record.version.path)
            cache.remove(id)
            deleted = true
        }
        deleted
    }

    private fun remember(id: String, font: Font, version: FileVersion) {
        cache[id] = Cached(font, version)
        if (cache.size > 8) cache.remove(cache.keys.first())
    }

    private fun read(id: String): Record? {
        if (!ID.matches(id) || !Files.isDirectory(folder, NOFOLLOW_LINKS)) return null
        val path = folder.resolve("$id.font")
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return null
        return try {
            fileIO(FileError.DAMAGED) {
                val version = FileVersion.observe(path.toFile())
                DataInputStream(Files.newInputStream(path, NOFOLLOW_LINKS).buffered()).use { input ->
                    valid(input.readInt() == MAGIC && input.readUnsignedByte() == VERSION)
                    val name = input.readUTF()
                    valid(isSelectionLabel(name, 255))
                    val size = input.readInt()
                    valid(size in 1..MAX_BYTES && size < Files.size(path))
                    val bytes = ByteArray(size)
                    input.readFully(bytes)
                    valid(input.read() == -1 && identity(bytes) == id)
                    version.checkCurrent()
                    Record(DesktopFontEntry(id, name), bytes, version)
                }
            }
        } catch (_: IOException) {
            // Keep a corrupt file untouched, without disabling other fonts.
            null
        }
    }

    private fun identity(bytes: ByteArray): String =
        "custom_" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private companion object {
        const val MAGIC = 0x52504654 // RPFT
        const val VERSION = 1
        const val MAX_BYTES = 64 * 1024 * 1024
        val ID = Regex("custom_[a-f0-9]{64}")
    }
}
