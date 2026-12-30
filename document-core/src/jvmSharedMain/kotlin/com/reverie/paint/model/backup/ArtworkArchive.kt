// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.backup

import com.reverie.paint.document.MAX_MANIFEST_BYTES
import com.reverie.paint.document.openBoundedZip
import com.reverie.paint.document.parseProjectJson
import com.reverie.paint.document.readEntry
import com.reverie.paint.model.backup.BackupArchiveCodec.MANIFEST_ENTRY
import com.reverie.paint.model.backup.BackupCategory.AUTOSAVE
import com.reverie.paint.model.backup.BackupCategory.PROJECTS
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/** Android v1 .revpbak originals. Filesystem staging and publication belong to the host. */
object ArtworkArchive {
    const val MAX_ARTWORKS = 2048
    const val MAX_FILE_BYTES = 2L shl 30
    const val MAX_TOTAL_BYTES = 8L shl 30
    private const val MAX_ZIP_ENTRIES = 16_384
    private const val MAX_PATH_BYTES = 1024
    private const val BUFFER_SIZE = 32 * 1024
    private val sha256 = Regex("[a-fA-F0-9]{64}")
    private val device = Regex("CON|PRN|AUX|NUL|CONIN[$]|CONOUT[$]|COM[1-9]|LPT[1-9]")

    /** A shared key for choosing unique names before constructing the export manifest. */
    fun pathKey(relativePath: String): String {
        require(relativePath.length in 1..MAX_PATH_BYTES && relativePath.utf8Size() <= MAX_PATH_BYTES)
        val parts = relativePath.split('/')
        require(parts.size <= 32)
        val file = parts.last()
        require(file.endsWith(".revp", ignoreCase = true) && file.dropLast(5).isNotBlank())
        return parts.joinToString("/") { part ->
            require(part.utf8Size() <= 255)
            val folded = Normalizer.normalize(part, Normalizer.Form.NFKC).lowercase(Locale.ROOT).uppercase(Locale.ROOT)
            val key = Normalizer.normalize(folded, Normalizer.Form.NFKC)
            require(key.isNotEmpty() && !key.endsWith('.') && !key.endsWith(' '))
            require(key.none { it.isISOControl() || it in "/\\:*?\"<>|" })
            require(!device.matches(key.substringBefore('.').trimEnd(' ')))
            key
        }
    }

    private fun String.utf8Size(): Int = try {
        encodeToByteArray(throwOnInvalidSequence = true).size
    } catch (e: CharacterCodingException) {
        throw IllegalArgumentException(e)
    }

    fun validate(manifest: BackupManifest) {
        originals(manifest) {}
    }

    /** Check the manifest CRC and directory now. Verify actual file digests while extracting. */
    fun inspect(file: File, checkActive: () -> Unit = {}): BackupManifest =
        read(file, checkActive) { _, manifest, _ -> manifest }

    /**
     * Writes only the selected originals. The host owns [output] and must discard it on failure.
     * [open] receives the corresponding manifest entry, including when the two roots share a name.
     */
    fun write(
        output: OutputStream, manifest: BackupManifest, open: (BackupFileEntry) -> InputStream,
        checkActive: () -> Unit = {},
    ) {
        checkActive()
        val items = originals(manifest, checkActive)
        require(manifest.categories.all { it == PROJECTS.id || it == AUTOSAVE.id })
        require(manifest == BackupManifest(
            createdAt = manifest.createdAt, appVersion = manifest.appVersion, categories = manifest.categories,
            projects = manifest.projects, autosaves = manifest.autosaves,
            totalFilesBytes = items.values.sumOf { it.size },
        ))
        val bytes = BackupArchiveCodec.encodeManifest(manifest).encodeToByteArray(throwOnInvalidSequence = true)
        require(bytes.size <= MAX_MANIFEST_BYTES)
        val target = object : OutputStream() {
            override fun write(b: Int) = output.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = output.write(b, off, len)
            override fun flush() = output.flush()
            override fun close() = flush()
        }
        ZipOutputStream(target).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zip.write(bytes)
            zip.closeEntry()
            for ((name, item) in items) {
                checkActive()
                val entry = ZipEntry(name)
                zip.putNextEntry(entry)
                open(item).use { input ->
                    val checked = CheckedInput(input, item, checkActive)
                    checked.copyTo(zip, BUFFER_SIZE)
                    zip.closeEntry()
                    checked.verify(entry.crc)
                }
            }
        }
        checkActive()
    }

    /**
     * Read into a new, private staging tree only. [consume] receives "projects" or "autosave" and
     * must consume exactly the indicated bytes synchronously. Publish only after this method returns.
     */
    fun extract(
        file: File, expected: BackupManifest, consume: (String, BackupFileEntry, InputStream) -> Unit,
        checkActive: () -> Unit = {},
    ) {
        read(file, checkActive) { zip, manifest, items ->
            require(manifest == expected)
            for ((name, item) in items) {
                checkActive()
                val entry = requireNotNull(zip.getEntry(name))
                zip.getInputStream(entry).use { input ->
                    val checked = CheckedInput(input, item, checkActive)
                    consume(name.removePrefix("data/").substringBefore('/'), item, checked)
                    checked.verify(entry.crc)
                }
            }
        }
        checkActive()
    }

    private fun <T> read(
        file: File, checkActive: () -> Unit,
        action: (ZipFile, BackupManifest, Map<String, BackupFileEntry>) -> T,
    ): T {
        checkActive()
        val length = file.length()
        require(file.isFile && length > 0L)
        return openBoundedZip(file, MAX_ZIP_ENTRIES).use { zip ->
            require(zip.size() in 2..MAX_ZIP_ENTRIES)
            val directory = zip.entries().asSequence().toList()
            require(directory.first().name == MANIFEST_ENTRY)
            val seen = HashSet<String>()
            var remaining = length
            for (entry in directory) {
                checkActive()
                require(seen.add(entry.name))
                require(entry.method == ZipEntry.DEFLATED || entry.method == ZipEntry.STORED)
                require(entry.size >= 0 && entry.crc >= 0 && entry.compressedSize in 0..remaining)
                if (entry.method == ZipEntry.STORED) require(entry.compressedSize == entry.size)
                remaining -= entry.compressedSize
                if (entry.isDirectory) {
                    require(entry.size == 0L)
                    pathParts(entry.name.dropLast(1))
                }
            }
            require(directory.first().compressedSize in 1..2L * MAX_MANIFEST_BYTES)
            val json = zip.readEntry(MANIFEST_ENTRY).decodeToString(throwOnInvalidSequence = true)
            val manifest = parseManifest(parseProjectJson(json))
            val items = originals(manifest, checkActive)
            for (entry in directory) {
                val name = entry.name
                if (entry.isDirectory || name == MANIFEST_ENTRY) continue
                checkActive()
                val item = items[name]
                if (item != null) {
                    require(entry.size == item.size && entry.compressedSize > 0)
                } else {
                    require(otherCategory(name).id in manifest.categories)
                }
            }
            require(seen.containsAll(items.keys))
            checkActive()
            action(zip, manifest, items)
        }
    }

    // The general v1 decoder accepts optional fields and numeric strings. A restored byte count
    // must be an exact integer, and a missing timestamp would change on every decode.
    private fun parseManifest(root: JSONObject): BackupManifest {
        fun integer(value: Any?) = value is Int || value is Long
        require(integer(root.opt("version")) && root.getLong("version") == 1L)
        require(integer(root.opt("createdAt")) && integer(root.opt("totalFilesBytes")))
        if (root.has("appVersion")) require(root.opt("appVersion") is String)
        val categories = root.getJSONArray("categories")
        require(categories.length() in 1..BackupCategory.entries.size)
        for (i in 0 until categories.length()) require(categories.get(i) is String)
        var remaining = MAX_ARTWORKS
        for (key in listOf("projects", "autosaves")) {
            val files = root.getJSONArray(key)
            require(files.length() <= remaining)
            remaining -= files.length()
            for (i in 0 until files.length()) {
                val item = files.getJSONObject(i)
                require(item.opt("path") is String && item.opt("sha256") is String && integer(item.opt("size")))
            }
        }
        return BackupArchiveCodec.decodeManifest(root)
    }

    private fun originals(manifest: BackupManifest, checkActive: () -> Unit): Map<String, BackupFileEntry> {
        val categories = manifest.categories
        require(manifest.version == 1 && manifest.createdAt >= 0 && manifest.appVersion.length <= 256)
        require(categories.size in 1..BackupCategory.entries.size && categories.toSet().size == categories.size)
        require(categories.all { BackupCategory.fromIdOrNull(it) != null })
        require(manifest.projects.size.toLong() + manifest.autosaves.size in 1L..MAX_ARTWORKS.toLong())
        val items = linkedMapOf<String, BackupFileEntry>()
        var total = 0L
        fun add(root: String, entries: List<BackupFileEntry>) {
            require(entries.isEmpty() || root in categories)
            val paths = PathTree()
            for (item in entries) {
                checkActive()
                require(item.size in 1..MAX_FILE_BYTES && sha256.matches(item.sha256))
                total += item.size
                require(total <= MAX_TOTAL_BYTES)
                paths.add(item.relativePath)
                items["data/$root/${item.relativePath}"] = item
            }
        }
        add(PROJECTS.id, manifest.projects)
        add(AUTOSAVE.id, manifest.autosaves)
        // Android includes e.g. autosave history, tips and time-lapse frames in this total.
        require(manifest.totalFilesBytes >= total)
        // Android adds these after the original checksums. Never permit an override.
        for (path in manifest.fileChecksums.keys) require(otherCategory(path).id in categories)
        return items
    }

    /** Reject file/parent collisions in either order and case or Unicode aliases of a directory. */
    private class PathTree(private val spelling: String = "", private val file: Boolean = false) {
        private val children = mutableMapOf<String, PathTree>()

        fun add(path: String) {
            val keys = pathKey(path).split('/')
            val parts = path.split('/')
            var node = this
            for (i in keys.indices) {
                val leaf = i == keys.lastIndex
                val child = node.children[keys[i]]
                if (child != null) {
                    require(!leaf && !child.file && child.spelling == parts[i])
                    node = child
                } else {
                    node = PathTree(parts[i], leaf).also { node.children[keys[i]] = it }
                }
            }
        }
    }

    private fun pathParts(name: String): List<String> {
        require(name.length <= 4096 && name.none { it.isISOControl() || it == '\\' || it == ':' })
        val parts = name.split('/')
        require(parts.none { it.isEmpty() || it == "." || it == ".." })
        return parts
    }

    /** Only recognized Android side data may be ignored. Never extract it or its path. */
    private fun otherCategory(name: String): BackupCategory {
        val parts = pathParts(name)
        require(parts.first() == "data")
        return when (name) {
            BackupArchiveCodec.PREFERENCES_ENTRY -> BackupCategory.SETTINGS_LAYOUT
            BackupArchiveCodec.PALETTES_ENTRY -> BackupCategory.PALETTES
            BackupArchiveCodec.SHORTCUTS_ENTRY -> BackupCategory.SHORTCUTS_STYLUS
            else -> {
                require(parts.size >= 3)
                when (parts[1]) {
                    "settings" -> BackupCategory.SETTINGS_LAYOUT
                    "brushes" -> BackupCategory.BRUSHES
                    "autosave_history" -> AUTOSAVE
                    "timelapse" -> BackupCategory.TIMELAPSE
                    "references", "fonts", "3d_models" -> BackupCategory.REFERENCES_FONTS
                    else -> throw IllegalArgumentException()
                }
            }
        }
    }

    /** Limit each read, including a caller's readBytes/skip, and probe for overrun only at finish. */
    private class CheckedInput(
        private val source: InputStream, private val item: BackupFileEntry, private val checkActive: () -> Unit,
    ) : InputStream() {
        private val digest = MessageDigest.getInstance("SHA-256")
        private val crc = CRC32()
        private val single = ByteArray(1)
        private var remaining = item.size

        override fun read(): Int = if (read(single) < 0) -1 else single[0].toInt() and 255

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (off < 0 || len < 0 || len > b.size - off) throw IndexOutOfBoundsException()
            if (len == 0) return 0
            if (remaining == 0L) return -1
            checkActive()
            val limit = minOf(remaining, BUFFER_SIZE.toLong(), len.toLong()).toInt()
            val count = source.read(b, off, limit)
            require(count in 1..limit)
            remaining -= count
            digest.update(b, off, count)
            crc.update(b, off, count)
            return count
        }

        fun verify(expectedCrc: Long) {
            checkActive()
            require(remaining == 0L && source.read() == -1)
            require(crc.value == expectedCrc && digest.digest().toHexString().equals(item.sha256, ignoreCase = true))
        }
    }
}
