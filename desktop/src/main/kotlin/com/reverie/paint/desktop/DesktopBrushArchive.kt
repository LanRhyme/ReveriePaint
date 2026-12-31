// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.*
import com.reverie.paint.document.openBoundedZip
import com.reverie.paint.document.readEntry
import com.reverie.paint.model.BrushBundleArchive
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import com.reverie.paint.model.MAX_BRUSH_PIPE_BYTES
import com.reverie.paint.model.ReverieBrushManifest
import java.io.File

/** Shared limits for the factory and portable readers. Never extract a path from a brush archive. */
internal object DesktopBrushArchive {
    const val MAX_CONTENT = 64 * 1024 * 1024
    const val MAX_FILE = MAX_CONTENT + 16 * 1024 * 1024
    const val MAX_PRESET_BYTES = 4 * 1024 * 1024
    private const val MAX_FILES = 4096
    private const val MAX_ASSET_BYTES = IMPORT_PATTERN_EDGE * IMPORT_PATTERN_EDGE * 5

    fun read(file: File): Map<String, ByteArray> {
        checkFileSize(file)
        if (file.length() > MAX_FILE) fail(FileError.LIMIT)
        val content = linkedMapOf<String, ByteArray>()
        val seen = mutableSetOf<String>()
        var total = 0
        openBoundedZip(file, MAX_FILES).use { zip ->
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
                // The central directory and each entry (including CRC) must be intact.
                val data = if (entry.size == 0L) {
                    valid(entry.crc == 0L && zip.getInputStream(entry).use { it.read() == -1 })
                    byteArrayOf()
                } else zip.readEntry(path, minOf(MAX_FILE - total, limit))
                total += data.size
                content[path] = data
            }
        }
        return content
    }
}
