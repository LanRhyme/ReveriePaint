// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.files.*
import com.reverie.paint.model.ProjectReferences
import com.reverie.paint.model.ReferenceViewState
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream
import javax.imageio.stream.MemoryCacheImageInputStream

internal data class DesktopReference(val view: ReferenceViewState, val name: String, val image: ImageBitmap?)

/**
 * Private, per-project cache. The project path is only a key, and the image name is only a label.
 * Neither file is opened here. Keep the view and imported preview in one atomic replacement.
 */
internal class DesktopReferenceStore(configDirectory: File) {
    private val directory = configDirectory.toPath().toAbsolutePath().normalize().resolve("project_references")

    @Synchronized
    fun read(project: File): DesktopReference? = fileIO(FileError.DAMAGED) {
        if (!ready()) return@fileIO null
        val path = record(project)
        if (!present(path)) return@fileIO null
        Files.newByteChannel(path, NOFOLLOW_LINKS).use { channel ->
            valid(channel.size() in 1L..ProjectReferences.MAX_BYTES.toLong())
            decode(Channels.newInputStream(channel).buffered())
        }
    }

    @Synchronized
    fun write(project: File, data: DesktopReference) {
        if (data.image == null && data.name.isEmpty() && data.view == ReferenceViewState()) {
            forget(project)
            return
        }
        update(create = true) {
            val path = record(project)
            present(path)
            atomicWrite(path.toFile()) { encode(it, data) }
        }
    }

    @Synchronized
    fun move(from: File, to: File) = update {
        val source = record(from)
        val target = record(to)
        if (source == target) return@update
        val exists = present(target)
        if (present(source)) {
            Files.move(source, target, ATOMIC_MOVE, REPLACE_EXISTING)
        } else if (exists) {
            // Reusing an older project's filename must not resurrect its reference.
            Files.delete(target)
        }
    }

    @Synchronized
    fun forget(project: File) = update {
        val path = record(project)
        if (present(path)) Files.delete(path)
    }

    @Synchronized
    fun cacheBytes(): Long = fileIO(FileError.DAMAGED) {
        if (!ready()) return@fileIO 0L
        records().sumOf { Files.readAttributes(it, BasicFileAttributes::class.java, NOFOLLOW_LINKS).size() }
    }

    @Synchronized
    fun clear() = update {
        records().forEach(Files::delete)
    }

    private fun update(create: Boolean = false, block: () -> Unit) = fileIO(FileError.WRITE) {
        if (ready(create)) withLibraryLock(directory.resolve("store.lock").toFile(), block)
    }

    private fun ready(create: Boolean = false): Boolean {
        for (path in listOf(directory.parent, directory)) {
            if (Files.notExists(path, NOFOLLOW_LINKS)) {
                if (!create) return false
                Files.createDirectories(path)
            }
            valid(Files.isDirectory(path, NOFOLLOW_LINKS))
        }
        return true
    }

    private fun record(project: File): Path {
        val path = project.toPath().toAbsolutePath().normalize().toString()
        val key = if (File.separatorChar == '\\') path.lowercase() else path
        val digest = MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray(throwOnInvalidSequence = true))
        return directory.resolve(HexFormat.of().formatHex(digest) + ".ref")
    }

    private fun present(path: Path): Boolean {
        if (Files.notExists(path, NOFOLLOW_LINKS)) return false
        valid(Files.isRegularFile(path, NOFOLLOW_LINKS))
        return true
    }

    private fun records(): List<Path> = Files.newDirectoryStream(directory).use { paths ->
        paths.filter { RECORD.matches(it.fileName.toString()) && present(it) }
    }

    // The CRC covers the fixed view fields, display name and dimensions. PNG chunks have their own CRCs.
    private fun encode(out: OutputStream, data: DesktopReference) {
        val (view, name, image) = data
        val width = image?.width ?: 0
        val height = image?.height ?: 0
        validate(view, name, width, height)
        val checksum = CRC32()
        with(DataOutputStream(CheckedOutputStream(out, checksum))) {
            writeInt(MAGIC)
            writeBoolean(view.open)
            writeBoolean(view.grayscale)
            writeBoolean(view.flipped)
            writeByte(view.tab)
            writeBoolean(view.collapsed)
            writeFloat(view.zoom)
            writeFloat(view.rotation)
            writeFloat(view.panX)
            writeFloat(view.panY)
            writeFloat(view.canvasZoom)
            writeFloat(view.canvasRotation)
            writeFloat(view.canvasPanX)
            writeFloat(view.canvasPanY)
            writeUTF(name)
            writeInt(width)
            writeInt(height)
            writeInt(checksum.value.toInt())
        }
        if (image != null) {
            val argb = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
            image.readPixels((argb.raster.dataBuffer as DataBufferInt).data)
            writePng(out, argb)
        }
    }

    private fun decode(stream: InputStream): DesktopReference {
        val checksum = CRC32()
        val input = DataInputStream(CheckedInputStream(stream, checksum))
        valid(input.readInt() == MAGIC)
        val view = ReferenceViewState(
            open = input.readBoolean(),
            grayscale = input.readBoolean(),
            flipped = input.readBoolean(),
            tab = input.readUnsignedByte(),
            collapsed = input.readBoolean(),
            zoom = input.readFloat(),
            rotation = input.readFloat(),
            panX = input.readFloat(),
            panY = input.readFloat(),
            canvasZoom = input.readFloat(),
            canvasRotation = input.readFloat(),
            canvasPanX = input.readFloat(),
            canvasPanY = input.readFloat(),
        )
        val name = input.readUTF()
        val width = input.readInt()
        val height = input.readInt()
        val expected = checksum.value.toInt()
        valid(input.readInt() == expected)
        validate(view, name, width, height)
        val image = if (width == 0) {
            valid(stream.read() == -1)
            null
        } else {
            MemoryCacheImageInputStream(stream).use {
                valid(it.checkPng(width, height))
                readImage(it, true, width, height).toComposeImageBitmap()
            }
        }
        return DesktopReference(view, name, image)
    }

    private fun validate(view: ReferenceViewState, name: String, width: Int, height: Int) {
        valid(ProjectReferences.validState(view) == view)
        if (width == 0 && height == 0) {
            valid(name.isEmpty())
        } else {
            valid(width in 1..MAX_EDGE && height in 1..MAX_EDGE)
            valid(name.length in 1..1024 && name != "." && name != "..")
            valid(name.none { it == '/' || it == '\\' || it == '\u0000' })
        }
    }

    private companion object {
        const val MAGIC = 0x52524631 // RRF1
        const val MAX_EDGE = 2048 // readReference scales the import before it reaches the cache.
        val RECORD = Regex("[0-9a-f]{64}\\.ref")
    }
}
