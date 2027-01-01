/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Only tools offered by the toolbar editor have a pack filename. Never fall back to Tool.BRUSH. */
internal object ToolIconPack {
    fun filename(tool: Tool) = "${tool.id}.png"
    private val byFilename = Tool.toolbarEntries.associateBy(::filename)
    private const val MAX_FILES = 256
    private const val MAX_ARCHIVE_BYTES = 32 * 1024 * 1024
    private const val MAX_ICON_BYTES = 4 * 1024 * 1024

    class TooLarge : IOException()
    enum class Reason { UNKNOWN, DUPLICATE, INVALID, TOO_LARGE }
    data class Skipped(val path: String, val reason: Reason)
    data class Match<T>(val tool: Tool, val path: String, val image: T)
    data class Preview<T>(val matches: List<Match<T>>, val skipped: List<Skipped>)

    private fun target(name: String): Tool? {
        val path = name.replace('\\', '/')
        if (path.startsWith('/') || ':' in path || path.split('/').any { it == ".." || it == "__MACOSX" }) {
            return null
        }
        return byFilename[path.substringAfterLast('/').lowercase()]
    }

    /** Read the central directory first so a later duplicate cannot silently override an earlier icon. */
    fun <T : Any> read(input: InputStream, cacheDir: File, decodePng: (ByteArray) -> T?): Preview<T> {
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
                for ((tool, entries) in files) {
                    if (tool == null || entries.size != 1) {
                        val reason = if (tool == null) Reason.UNKNOWN else Reason.DUPLICATE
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
                    val image = readIcon(zip, entry)?.let(decodePng)
                    if (image == null) {
                        skipped.add(Skipped(entry.name, Reason.INVALID))
                    } else {
                        matches.add(Match(tool, entry.name, image))
                    }
                }
                Preview(matches, skipped)
            }
        } finally {
            archive.delete()
        }
    }

    // ZIP paths are only used as labels. Only matched entries are inflated, into bounded memory.
    private fun readIcon(zip: ZipFile, entry: ZipEntry): ByteArray? {
        if (entry.size <= 0) return null
        return try {
            val bytes = ByteArray(entry.size.toInt())
            DataInputStream(zip.getInputStream(entry)).use { input ->
                input.readFully(bytes)
                if (input.read() != -1) return null
            }
            bytes.takeIf { CRC32().apply { update(it) }.value == entry.crc }
        } catch (_: IOException) {
            null
        }
    }
}
