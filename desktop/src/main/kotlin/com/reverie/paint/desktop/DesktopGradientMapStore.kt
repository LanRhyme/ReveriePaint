// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.desktop.files.fileIO
import com.reverie.paint.desktop.files.valid
import com.reverie.paint.model.EditableGradient
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientMapSwatch
import com.reverie.paint.model.GradientMapSwatchCodec
import com.reverie.paint.model.backup.SettingsBackup
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.UUID

/** Both Android libraries use the same stop format but have independent identities and locks. */
internal class DesktopGradientMapStore(directory: File, private val library: Library = Library.MAPPING) {
    enum class Library(val path: String) {
        MAPPING("gradient_map_swatches"),
        FILL("custom_gradient_presets"),
    }

    private val root = directory.toPath()
    private val file = directory.resolve("${library.path}.json")
    private val guard = directory.resolve("${library.path}.lock")

    fun read(): List<GradientMapSwatch> = load(forUpdate = false)

    fun add(name: String, stops: List<GradientColorStop>): List<GradientMapSwatch> {
        if (name.length > SIZE_LIMIT) fail(FileError.LIMIT)
        valid(name.isNotBlank() && EditableGradient.validStops(stops))
        val item = GradientMapSwatch(UUID.randomUUID().toString(), name, stops.toList())
        return update { it + item }
    }

    fun delete(id: String): List<GradientMapSwatch> = update { items -> items.filterNot { it.id == id } }

    private fun load(forUpdate: Boolean): List<GradientMapSwatch> = fileIO(FileError.DAMAGED) {
        val path = file.toPath()
        valid(!Files.isSymbolicLink(root))
        if (Files.notExists(path, NOFOLLOW_LINKS)) return@fileIO emptyList()
        valid(Files.isRegularFile(path, NOFOLLOW_LINKS))
        val bytes = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(SIZE_LIMIT + 1) }
        if (bytes.size > SIZE_LIMIT) fail(FileError.LIMIT)
        val text = bytes.decodeToString(throwOnInvalidSequence = true)
        val entries = SettingsBackup.array(text).length()
        val items = GradientMapSwatchCodec.decode(text)
        // Salvage intact swatches for display, but never silently rewrite a partially decoded library.
        if (library == Library.FILL) {
            valid(items.size == entries && items.all { EditableGradient.validStops(it.stops) })
        } else {
            valid(items.size == entries || (!forUpdate && items.isNotEmpty()))
        }
        items
    }

    private fun update(
        change: (List<GradientMapSwatch>) -> List<GradientMapSwatch>,
    ): List<GradientMapSwatch> = fileIO(FileError.WRITE) {
        Files.createDirectories(root)
        valid(Files.isDirectory(root, NOFOLLOW_LINKS))
        lateinit var next: List<GradientMapSwatch>
        withLibraryLock(guard) {
            val version = FileVersion.observe(file)
            val latest = load(forUpdate = true)
            next = change(latest)
            if (next != latest) {
                val bytes = GradientMapSwatchCodec.encode(next).encodeToByteArray(throwOnInvalidSequence = true)
                if (bytes.size > SIZE_LIMIT) fail(FileError.LIMIT)
                atomicWrite(file, version) { it.write(bytes) }
            }
        }
        next
    }

    private companion object {
        const val SIZE_LIMIT = 1024 * 1024
    }
}
