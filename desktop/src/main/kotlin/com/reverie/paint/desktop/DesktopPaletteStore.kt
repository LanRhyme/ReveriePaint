// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.studio.StudioPalette
import com.reverie.paint.studio.StudioPalettes
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.util.Properties

/** Changes to user swatches are independent of window settings, even across application instances. */
internal class DesktopPaletteStore(directory: File) {
    private val file = directory.resolve("palettes.properties")
    private val guard = directory.resolve("palettes.lock").toPath()
    private var loaded: List<StudioPalette> = emptyList()

    fun restore(target: StudioPalettes) {
        try {
            loaded = read()
            target.restore(loaded, target.selectedId, target.recent)
        } catch (_: IOException) {
            // A later save first re-reads and validates the whole file under the lock.
        } catch (_: SecurityException) {
            // Still allow painting when the settings directory is inaccessible.
        }
    }

    private fun read(): List<StudioPalette> {
        val bytes = try {
            Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).use { it.readNBytes(SIZE_LIMIT + 1) }
        } catch (_: NoSuchFileException) {
            return emptyList()
        }
        try {
            require(bytes.size <= SIZE_LIMIT)
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            val values = Properties().apply { text.reader().use { load(it) } }
            fun field(key: String): String = requireNotNull(values.getProperty(key))
            require(field("version") == "1")
            val count = field("count").toInt()
            require(count in 0..StudioPalettes.MAX_PALETTES)
            val result = List(count) { index ->
                val row = field("colors_$index")
                require(row.length <= StudioPalettes.MAX_COLORS * 8)
                val colors = if (row.isEmpty()) emptyList() else row.split(',')
                StudioPalette(field("id_$index"), field("name_$index"), colors)
            }
            val checked = StudioPalettes()
            checked.restore(result, null, emptyList())
            require(checked.users == result)
            return result
        } catch (error: IllegalArgumentException) {
            throw IOException("Cannot replace unreadable palettes.properties", error)
        }
    }

    fun save(source: StudioPalettes) {
        if (source.users == loaded) return
        // Lock a sibling because replacing the library atomically changes the file object.
        try {
            FileChannel.open(guard, CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
                val lock = channel.tryLock() ?: throw IOException("Palette library is busy")
                lock.use { mergeAndSave(source, read()) }
            }
        } catch (busy: OverlappingFileLockException) {
            throw IOException("Palette library is busy", busy)
        }
    }

    private fun mergeAndSave(source: StudioPalettes, disk: List<StudioPalette>) {
        val before = loaded.associateBy { it.id }
        val saved = disk.associateBy { it.id }
        val local = source.users.associateBy { it.id }
        val ids = saved.keys + local.keys
        var selected = source.selectedId
        val merged = mutableListOf<StudioPalette>()
        var serial = 0
        for (id in ids) {
            val remote = saved[id]
            val current = local[id]
            when {
                remote == current || current == before[id] -> remote?.let(merged::add)
                remote == before[id] -> current?.let(merged::add)
                // An edit survives a concurrent deletion. Keep both divergent edits, including when
                // two instances independently assigned the same ID to different new palettes.
                current == null -> merged.add(checkNotNull(remote))
                remote == null -> merged.add(current)
                else -> {
                    merged.add(remote)
                    var free: String
                    do { free = "palette_${++serial}" } while (free in ids || free in before)
                    merged.add(current.copy(id = free))
                    if (selected == id) selected = free
                }
            }
        }
        if (merged.size > StudioPalettes.MAX_PALETTES) throw IOException("Palette count exceeds the limit")
        if (merged != disk) write(merged)
        loaded = merged
        if (source.users != merged) source.restore(merged, selected, source.recent)
    }

    private fun write(users: List<StudioPalette>) {
        val values = Properties().apply {
            setProperty("version", "1")
            setProperty("count", users.size.toString())
            users.forEachIndexed { index, palette ->
                setProperty("id_$index", palette.id)
                setProperty("name_$index", palette.name)
                setProperty("colors_$index", palette.colors.joinToString(","))
            }
        }
        val bytes = ByteArrayOutputStream()
        bytes.writer(Charsets.UTF_8).use { values.store(it, null) }
        if (bytes.size() > SIZE_LIMIT) throw IOException("Palette library exceeds the size limit")
        atomicWrite(file) { bytes.writeTo(it) }
    }

    private companion object {
        const val SIZE_LIMIT = 512 * 1024
    }
}
