// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.files.*
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.studio.BRUSH_ICON_EDGE as EDGE
import java.awt.AlphaComposite
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest
import java.util.HexFormat
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Icons are UI assets, independent of the brush dab and never staged for the paint engine. */
internal class DesktopBrushIcons(directory: File) {
    private val folder = directory.resolve("icons")
    private val guard = directory.resolve("icons.lock")
    val extensions = listOf("png", "jpg", "jpeg")

    fun install(source: File): String = fileIO(FileError.DAMAGED) {
        checkFileSize(source)
        val format = source.extension.lowercase()
        if (format !in extensions) fail(FileError.EXTENSION)
        val image = readRaster(source, png = format == "png")
        val side = minOf(image.width, image.height)
        val x = (image.width - side) / 2
        val y = (image.height - side) / 2
        val icon = BufferedImage(EDGE, EDGE, BufferedImage.TYPE_INT_ARGB)
        val graphics = icon.createGraphics()
        try {
            graphics.composite = AlphaComposite.Src
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            graphics.drawImage(image, 0, 0, EDGE, EDGE, x, y, x + side, y + side, null)
        } finally {
            graphics.dispose()
        }
        save(icon)
    }

    fun install(source: ImageBitmap): String = fileIO(FileError.WRITE) {
        valid(source.width == EDGE && source.height == EDGE)
        val pixels = IntArray(EDGE * EDGE)
        source.readPixels(pixels)
        val icon = BufferedImage(EDGE, EDGE, BufferedImage.TYPE_INT_ARGB)
        icon.setRGB(0, 0, EDGE, EDGE, pixels, 0, EDGE)
        save(icon)
    }

    private fun save(icon: BufferedImage): String {
        val bytes = ByteArrayOutputStream().also { writePng(it, icon) }.toByteArray()
        val id = digest(bytes)
        store(id, bytes)
        return id
    }

    suspend fun thumbnail(id: String): ImageBitmap? = withContext(Dispatchers.IO) {
        try {
            fileIO(FileError.DAMAGED) { decode(archivePng(id)).toComposeImageBitmap() }
        } catch (_: IOException) {
            // An unreadable custom icon should not prevent loading the factory thumbnail.
            null
        }
    }

    fun archivePng(id: String): ByteArray {
        valid(BrushCatalog.validIcon(id))
        val path = folder.resolve("$id.png").toPath()
        valid(Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS) && Files.isRegularFile(path, NOFOLLOW_LINKS))
        val bytes = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(MAX_BYTES + 1) }
        valid(bytes.size <= MAX_BYTES && id == digest(bytes))
        return bytes
    }

    /** Stage only validated, bounded RGBA icons. The archive cannot supply an output filename. */
    fun preparePng(id: String, bytes: ByteArray): () -> Unit {
        valid(BrushCatalog.validIcon(id) && bytes.size <= MAX_BYTES && digest(bytes) == id)
        decode(bytes)
        return { store(id, bytes) }
    }

    private fun decode(bytes: ByteArray): BufferedImage = MemoryCacheImageInputStream(bytes.inputStream()).use {
        valid(it.checkPng(EDGE, EDGE))
        readImage(it, true, EDGE, EDGE)
    }

    private fun store(id: String, bytes: ByteArray) = fileIO(FileError.WRITE) {
        Files.createDirectories(folder.toPath())
        if (!Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) fail(FileError.WRITE)
        withLibraryLock(guard) {
            val file = folder.resolve("$id.png")
            if (!Files.exists(file.toPath(), NOFOLLOW_LINKS)) {
                atomicWrite(file) { it.write(bytes) }
            } else if (!archivePng(id).contentEquals(bytes)) {
                fail(FileError.CHANGED)
            }
        }
    }

    private fun digest(data: ByteArray) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data))

    companion object {
        const val MAX_BYTES = EDGE * EDGE * 5
    }
}
