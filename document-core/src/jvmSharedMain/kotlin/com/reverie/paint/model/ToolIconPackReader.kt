/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import com.reverie.paint.document.ProjectFormatException
import com.reverie.paint.document.readEntry
import com.reverie.paint.model.ToolIconPack.Match
import com.reverie.paint.model.ToolIconPack.Preview
import com.reverie.paint.model.ToolIconPack.Reason
import com.reverie.paint.model.ToolIconPack.Skipped
import com.reverie.paint.model.ToolIconPack.TooLarge
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile

private const val MAX_FILES = 256
private const val MAX_ARCHIVE_BYTES = 32 * 1024 * 1024
private const val MAX_ICON_BYTES = 4 * 1024 * 1024

/** Read the central directory first so a later duplicate cannot silently override an earlier icon. */
fun <T : Any> ToolIconPack.read(
    input: InputStream,
    cacheDir: File? = null,
    decodePng: (ByteArray) -> T?,
): Preview<T> {
    val archive = File.createTempFile("tool-icons-", ".zip", cacheDir)
    try {
        archive.outputStream().use { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > MAX_ARCHIVE_BYTES) throw TooLarge()
                output.write(buffer, 0, n)
            }
        }
        return ZipFile(archive).use { zip ->
            if (zip.size() > MAX_FILES) throw TooLarge()
            val files = zip.entries().asSequence().filterNot { it.isDirectory }.groupBy { target(it.name) }
            val matches = mutableListOf<Match<T>>()
            val skipped = mutableListOf<Skipped>()
            var remaining = MAX_ARCHIVE_BYTES.toLong()
            for ((id, entries) in files) {
                if (id == null || entries.size != 1) {
                    val reason = if (id == null) Reason.UNKNOWN else Reason.DUPLICATE
                    entries.forEach { skipped.add(Skipped(it.name, reason)) }
                    continue
                }
                val entry = entries.single()
                if (entry.size > MAX_ICON_BYTES) {
                    skipped.add(Skipped(entry.name, Reason.TOO_LARGE))
                    continue
                }
                if (entry.size > remaining) throw TooLarge()
                remaining -= entry.size.coerceAtLeast(0)
                val image = readIcon(zip, entry.name)?.let(decodePng)
                if (image == null) {
                    skipped.add(Skipped(entry.name, Reason.INVALID))
                } else {
                    matches.add(Match(id, entry.name, image))
                }
            }
            Preview(matches, skipped)
        }
    } finally {
        archive.delete()
    }
}

// ZIP paths are only used as labels. Only matched entries are inflated, into bounded memory.
private fun readIcon(zip: ZipFile, name: String): ByteArray? = try {
    zip.readEntry(name, MAX_ICON_BYTES)
} catch (_: IOException) {
    null
} catch (_: ProjectFormatException) {
    null
}
