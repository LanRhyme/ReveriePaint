// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.files.*
import com.reverie.paint.model.ProjectReferences
import com.reverie.paint.model.ReferenceViewState
import com.reverie.paint.studio.ReferenceImage
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.lang.ref.SoftReference
import java.lang.ref.WeakReference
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

internal data class DesktopReference(val view: ReferenceViewState, val images: List<ReferenceImage>) {
    constructor(view: ReferenceViewState, name: String, image: ImageBitmap?) : this(
        view, if (image == null) emptyList() else listOf(ReferenceImage(name, image)),
    ) {
        valid(image != null || name.isEmpty())
    }

    val name: String get() = images.firstOrNull()?.name.orEmpty()
    val image: ImageBitmap? get() = images.firstOrNull()?.bitmap
}

/**
 * Private, per-project cache. The project path is only a key, and the image name is only a label.
 * Neither file is opened here. Keep the view and ordered previews in one atomic replacement.
 */
internal class DesktopReferenceStore(configDirectory: File) {
    private val directory = configDirectory.toPath().toAbsolutePath().normalize().resolve("project_references")

    // Imported bitmaps are immutable. Reuse their PNGs for panning, reordering or adding another image.
    // Retain only the last album, without keeping disposed bitmaps alive or pinning bytes under memory pressure.
    private class Preview(image: ImageBitmap, bytes: ByteArray) {
        val bitmap = WeakReference(image)
        val png = SoftReference(bytes)
    }

    private var previous = emptyList<Preview>()

    @Synchronized
    fun read(project: File): DesktopReference? = fileIO(FileError.DAMAGED) {
        previous = emptyList()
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
        if (data.images.isEmpty() && data.view == ReferenceViewState()) {
            forget(project)
            return
        }
        update(create = true) {
            val path = record(project)
            present(path)
            val previews = mutableListOf<Preview>()
            atomicWrite(path.toFile()) { encode(it, data, previews) }
            previous = previews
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
        previous = emptyList()
    }

    @Synchronized
    fun cacheBytes(): Long = fileIO(FileError.DAMAGED) {
        if (!ready()) return@fileIO 0L
        records().sumOf { Files.readAttributes(it, BasicFileAttributes::class.java, NOFOLLOW_LINKS).size() }
    }

    @Synchronized
    fun clear() = update {
        records().forEach(Files::delete)
        previous = emptyList()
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

    // RRF2 covers the full ordered album with a single CRC, including the view and frame boundaries.
    private fun encode(out: OutputStream, data: DesktopReference, previews: MutableList<Preview>) {
        val (view, images) = data
        valid(ProjectReferences.validState(view) == view)
        valid(images.size <= ProjectReferences.MAX_IMAGES)
        var budget = ProjectReferences.MAX_BYTES
        for (image in images) {
            budget = validateImage(image.name, image.bitmap.width, image.bitmap.height, budget)
        }
        val checksum = CRC32()
        with(DataOutputStream(CheckedOutputStream(out, checksum))) {
            writeInt(ALBUM)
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
            writeInt(images.size)
            for (image in images) {
                val bitmap = image.bitmap
                val bytes = previous.firstOrNull { it.bitmap.get() === bitmap }?.png?.get()
                    ?: previews.firstOrNull { it.bitmap.get() === bitmap }?.png?.get()
                    ?: encodePng(bitmap)
                writeUTF(image.name)
                writeInt(bitmap.width)
                writeInt(bitmap.height)
                writeInt(bytes.size)
                valid(size() + bytes.size + Int.SIZE_BYTES <= ProjectReferences.MAX_BYTES)
                write(bytes)
                previews.add(Preview(bitmap, bytes))
            }
            writeInt(checksum.value.toInt())
        }
    }

    private fun encodePng(image: ImageBitmap): ByteArray {
        val argb = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
        image.readPixels((argb.raster.dataBuffer as DataBufferInt).data)
        return ByteArrayOutputStream().also { writePng(it, argb) }.toByteArray()
    }

    private fun decode(stream: InputStream): DesktopReference {
        val checksum = CRC32()
        val input = DataInputStream(CheckedInputStream(stream, checksum))
        val format = input.readInt()
        valid(format == SINGLE || format == ALBUM)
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
        valid(ProjectReferences.validState(view) == view)
        if (format == SINGLE) return readSingle(view, input, checksum)

        val count = input.readInt()
        valid(count in 0..ProjectReferences.MAX_IMAGES)
        val previews = mutableListOf<Preview>()
        var budget = ProjectReferences.MAX_BYTES
        val images = List(count) {
            val name = input.readUTF()
            val width = input.readInt()
            val height = input.readInt()
            budget = validateImage(name, width, height, budget)
            val length = input.readInt()
            // Allow row filters, deflate and chunk overhead, never allocate a file-sized bogus frame.
            val maxPngBytes = (width * 4 + 16) * height + 64 * 1024
            valid(length in 1..maxPngBytes)
            val bytes = ByteArray(length)
            input.readFully(bytes)
            val bitmap = decodePng(bytes.inputStream(), width, height)
            previews.add(Preview(bitmap, bytes))
            ReferenceImage(name, bitmap)
        }
        val expected = checksum.value.toInt()
        valid(input.readInt() == expected && input.read() == -1)
        previous = previews
        return DesktopReference(view, images)
    }

    // RRF1 had a header-only checksum followed by a single raw PNG, or both dimensions zero.
    private fun readSingle(view: ReferenceViewState, input: DataInputStream, checksum: CRC32): DesktopReference {
        val name = input.readUTF()
        val width = input.readInt()
        val height = input.readInt()
        val expected = checksum.value.toInt()
        valid(input.readInt() == expected)
        if (width == 0 && height == 0) {
            valid(name.isEmpty() && input.read() == -1)
            return DesktopReference(view, emptyList())
        }
        validateImage(name, width, height, ProjectReferences.MAX_BYTES)
        return DesktopReference(view, name, decodePng(input, width, height))
    }

    private fun decodePng(stream: InputStream, width: Int, height: Int) = MemoryCacheImageInputStream(stream).use {
        valid(it.checkPng(width, height))
        readImage(it, true, width, height).toComposeImageBitmap()
    }

    private fun validateImage(name: String, width: Int, height: Int, budget: Int): Int {
        valid(width in 1..MAX_EDGE && height in 1..MAX_EDGE)
        valid(name.length in 1..1024 && name != "." && name != "..")
        valid(name.none { it == '/' || it == '\\' || it == '\u0000' })
        val bytes = width * height * 4
        valid(bytes <= budget)
        return budget - bytes
    }

    private companion object {
        const val SINGLE = 0x52524631 // RRF1
        const val ALBUM = 0x52524632 // RRF2
        const val MAX_EDGE = 2048 // readReference scales the import before it reaches the cache.
        val RECORD = Regex("[0-9a-f]{64}\\.ref")
    }
}
