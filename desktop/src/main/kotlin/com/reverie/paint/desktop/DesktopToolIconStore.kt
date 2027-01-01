// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.files.*
import com.reverie.paint.document.readEntry
import com.reverie.paint.model.CustomToolIcon
import com.reverie.paint.model.CustomToolIconCodec
import com.reverie.paint.model.ToolIconPack
import com.reverie.paint.model.read
import com.reverie.paint.studio.StudioToolIconSet
import com.reverie.paint.studio.studioToolbarIconIds
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.stream.MemoryCacheImageInputStream

private const val EDGE = 128
private const val INDEX = "icons.json"
private const val MAX_INDEX_BYTES = 64 * 1024
private const val MAX_PNG_BYTES = EDGE * EDGE * 5

internal fun readToolbarImage(file: File): ImageBitmap {
    checkFileSize(file)
    if (file.extension.lowercase() !in DocumentFiles.imageExtensions) fail(FileError.EXTENSION)
    return readRaster(file).centeredIcon(EDGE).toComposeImageBitmap()
}

internal fun readToolbarPack(file: File, pack: ToolIconPack): ToolIconPack.Preview<ImageBitmap> =
    file.inputStream().use { source ->
        pack.read(source) { bytes ->
            try {
                MemoryCacheImageInputStream(bytes.inputStream()).use {
                    it.checkPng()
                    readImage(it, png = true, 4096, 4096).centeredIcon(EDGE).toComposeImageBitmap()
                }
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

/** Keep the settings and their images in one atomic replacement, separate from brush assets. */
internal class DesktopToolIconStore(private val directory: File) {
    private val archive = directory.resolve("tool-icons.zip")
    private val guard = directory.resolve("tool-icons.lock")

    fun load() = read()

    private fun read(original: MutableMap<String, ByteArray>? = null): StudioToolIconSet {
        val path = archive.toPath()
        if (Files.notExists(path, NOFOLLOW_LINKS)) return StudioToolIconSet()
        valid(Files.isRegularFile(path, NOFOLLOW_LINKS))
        valid(Files.size(path) <= MAX_INDEX_BYTES + studioToolbarIconIds.size * MAX_PNG_BYTES)
        return ZipFile(archive).use { zip ->
            val raw = zip.readEntry(INDEX, MAX_INDEX_BYTES).decodeToString(throwOnInvalidSequence = true)
            val values = CustomToolIconCodec.decodeMap(raw)
            valid(JSONObject(raw).length() == values.size && values.keys.all { it in studioToolbarIconIds })
            val images = mutableMapOf<String, ImageBitmap>()
            for ((id, value) in values) {
                if (value !is CustomToolIcon.Image) continue
                valid(value.fileName == ToolIconPack.filename(id))
                val bytes = zip.readEntry(value.fileName, MAX_PNG_BYTES)
                original?.put(value.fileName, bytes)
                images[value.fileName] = MemoryCacheImageInputStream(bytes.inputStream()).use {
                    valid(it.checkPng(EDGE, EDGE))
                    readImage(it, true, EDGE, EDGE).toComposeImageBitmap()
                }
            }
            valid(zip.size() == images.size + 1)
            StudioToolIconSet(values, images)
        }
    }

    fun set(id: String, icon: CustomToolIcon?) = update { values, images ->
        valid(id in studioToolbarIconIds)
        val name = ToolIconPack.filename(id)
        if (icon is CustomToolIcon.Image) valid(icon.fileName == name && name in images)
        else images.remove(name)
        if (icon == null) values.remove(id) else values[id] = icon
    }

    fun setImages(replacements: Map<String, ImageBitmap>, tint: Boolean) = update { values, images ->
        for ((id, bitmap) in replacements) {
            valid(id in studioToolbarIconIds && bitmap.width == EDGE && bitmap.height == EDGE)
            val name = ToolIconPack.filename(id)
            values[id] = CustomToolIcon.Image(name, tint)
            images[name] = bitmap
        }
    }

    fun reset() = update { values, images ->
        values.clear()
        images.clear()
    }

    private fun update(
        edit: (MutableMap<String, CustomToolIcon>, MutableMap<String, ImageBitmap>) -> Unit,
    ): StudioToolIconSet {
        Files.createDirectories(directory.toPath())
        lateinit var result: StudioToolIconSet
        withLibraryLock(guard) {
            // Read after taking the lock so a second window's unrelated changes survive.
            val version = FileVersion.observe(archive)
            val original = mutableMapOf<String, ByteArray>()
            val current = read(original)
            val values = current.values.toMutableMap()
            val images = current.images.toMutableMap()
            edit(values, images)
            val index = CustomToolIconCodec.encodeMap(values)
            valid(CustomToolIconCodec.decodeMap(index) == values)
            val bytes = index.encodeToByteArray()
            valid(bytes.size <= MAX_INDEX_BYTES)
            atomicWrite(archive, version) { output ->
                ZipOutputStream(output).use { zip ->
                    zip.putNextEntry(ZipEntry(INDEX))
                    zip.write(bytes)
                    zip.closeEntry()
                    zip.setLevel(0)
                    for ((name, bitmap) in images) {
                        zip.putNextEntry(ZipEntry(name))
                        // Never round-trip another tool's translucent pixels through premultiplication.
                        if (current.images[name] === bitmap) zip.write(original.getValue(name))
                        else writePng(zip, bitmap.iconRaster(EDGE))
                        zip.closeEntry()
                    }
                }
            }
            result = StudioToolIconSet(values, images)
        }
        return result
    }
}
