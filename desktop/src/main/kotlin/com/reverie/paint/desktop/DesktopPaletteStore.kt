// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.model.PaintingColorDefaults
import com.reverie.paint.studio.StudioPalette
import com.reverie.paint.studio.StudioPalettes
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.util.Properties

/** Changes to user swatches are independent of window settings, even across application instances. */
internal class DesktopPaletteStore(directory: File) {
    private val file = directory.resolve("palettes.properties")
    private val guard = directory.resolve("palettes.lock")
    private var loaded: List<StudioPalette> = emptyList()

    private var initial = emptyList<StudioPalette>()

    /** Missing and explicitly empty libraries are different. A deletion must survive restart. */
    fun seedIfAbsent(target: StudioPalettes, basic: String, morandi: String) {
        if (target.users.isNotEmpty() || !Files.notExists(file.toPath(), NOFOLLOW_LINKS)) return
        initial = listOf(
            StudioPalette("builtin_basic", basic, PaintingColorDefaults.basic),
            StudioPalette("builtin_morandi", morandi, PaintingColorDefaults.morandi),
        )
        loaded = initial
        target.restore(initial, initial.first().id, target.recent)
    }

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
            return initial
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
        withLibraryLock(guard) {
            val disk = read()
            val result = mergeLibrary(
                loaded, disk, source.users, source.selectedId, StudioPalettes.MAX_PALETTES,
                StudioPalette::id, { entry, id -> entry.copy(id = id) },
            )
            if (result.items != disk) write(result.items)
            loaded = result.items
            if (source.users != loaded) source.restore(loaded, result.selectedId, source.recent)
        }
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
        bytes.writer(Charsets.UTF_8).use { values.writeSettings(it) }
        if (bytes.size() > SIZE_LIMIT) throw IOException("Palette library exceeds the size limit")
        atomicWrite(file) { bytes.writeTo(it) }
    }

    private companion object {
        const val SIZE_LIMIT = 512 * 1024
    }
}
