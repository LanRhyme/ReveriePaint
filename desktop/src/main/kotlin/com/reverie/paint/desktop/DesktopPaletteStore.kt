// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.studio.StudioPalette
import com.reverie.paint.studio.StudioPalettes
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Properties

/** Keep user palettes separate from window settings and reject partial or unknown versions. */
internal class DesktopPaletteStore(directory: File) {
    private val file = directory.resolve("palettes.properties")
    private var loaded: List<StudioPalette> = emptyList()
    private var unreadable = false

    fun restore(target: StudioPalettes) {
        try {
            if (!file.exists()) return
            val bytes = file.inputStream().use { it.readNBytes(SIZE_LIMIT + 1) }
            require(bytes.size <= SIZE_LIMIT)
            val values = Properties().apply { bytes.inputStream().reader(Charsets.UTF_8).use { load(it) } }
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
            loaded = result
            target.restore(result, target.selectedId, target.recent)
        } catch (_: IOException) {
            unreadable = true
        } catch (_: IllegalArgumentException) {
            unreadable = true
        } catch (_: SecurityException) {
            unreadable = true
        }
    }

    fun save(source: StudioPalettes) {
        val users = source.users
        if (users == loaded) return
        if (unreadable) throw IOException("Cannot replace unreadable palettes.properties")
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
        loaded = users
    }

    private companion object {
        const val SIZE_LIMIT = 512 * 1024
    }
}
