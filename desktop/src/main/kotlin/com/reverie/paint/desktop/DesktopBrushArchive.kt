// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.*
import com.reverie.paint.document.openBoundedZip
import com.reverie.paint.document.readEntry
import com.reverie.paint.model.BrushBundleArchive
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import com.reverie.paint.model.MAX_BRUSH_PIPE_BYTES
import com.reverie.paint.model.PortableStampRecord
import com.reverie.paint.model.ReverieBrushManifest
import java.io.File
import java.util.zip.ZipFile

/** Shared limits for the factory and portable readers. Never extract a path from a brush archive. */
internal object DesktopBrushArchive {
    const val MAX_CONTENT = 64 * 1024 * 1024
    const val MAX_FILE = MAX_CONTENT + 16 * 1024 * 1024
    const val MAX_PRESET_BYTES = PortableStampRecord.MAX_PRESET_BYTES
    private const val MAX_FILES = 4096
    private const val MAX_ASSET_BYTES = IMPORT_PATTERN_EDGE * IMPORT_PATTERN_EDGE * 5

    /** Valid only within [open]. Check the whole directory before inflating the requested entries. */
    class Source internal constructor(
        private val zip: ZipFile, val paths: Set<String>,
    ) {
        fun bytes(path: String, available: Int = MAX_FILE): ByteArray {
            valid(path in paths)
            val entry = zip.getEntry(path) ?: fail(FileError.DAMAGED)
            if (entry.size > available) fail(FileError.LIMIT)
            if (entry.size != 0L) return zip.readEntry(path, entry.size.toInt())
            valid(entry.crc == 0L && zip.getInputStream(entry).use { it.read() == -1 })
            return byteArrayOf()
        }
    }

    fun read(file: File) = open(file) { source -> source.paths.associateWith { source.bytes(it) } }

    fun <T> open(file: File, block: (Source) -> T): T {
        checkFileSize(file)
        if (file.length() > MAX_FILE) fail(FileError.LIMIT)
        val paths = linkedSetOf<String>()
        val seen = mutableSetOf<String>()
        var total = 0
        return openBoundedZip(file, MAX_FILES).use { zip ->
            for (entry in zip.entries()) {
                val path = entry.name
                if (path.length > 512 || seen.size >= MAX_FILES) fail(FileError.LIMIT)
                valid(seen.add(path.lowercase()) && path.none { it == '\\' || it.isISOControl() || it == ':' })
                valid(path.removeSuffix("/").split('/').none { it.isBlank() || it == "." || it == ".." })
                if (entry.isDirectory) {
                    valid(entry.size == 0L)
                    continue
                }
                val limit = when {
                    path.endsWith(".kpp", true) || path.endsWith(".myb", true) -> MAX_PRESET_BYTES
                    path.startsWith("${BrushBundleArchive.ICON_FOLDER}/") -> DesktopBrushIcons.MAX_BYTES
                    path.startsWith("brushes/") && path.endsWith(".gih", true) -> MAX_BRUSH_PIPE_BYTES
                    path.startsWith("brushes/") || path.startsWith("patterns/") -> MAX_ASSET_BYTES
                    else -> ReverieBrushManifest.MAX_BYTES
                }
                if (entry.size !in 0L..minOf(MAX_FILE - total, limit).toLong()) fail(FileError.LIMIT)
                total += entry.size.toInt()
                paths += path
            }
            block(Source(zip, paths))
        }
    }
}
