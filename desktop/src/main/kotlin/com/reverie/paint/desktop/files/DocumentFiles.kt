// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.ProjectFormatException
import com.reverie.paint.document.ProjectIssue
import com.reverie.paint.document.RasterFormat
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.document.revpCompatible
import com.reverie.paint.document.writeTiff
import com.reverie.paint.model.AuthorProfile
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipOutputStream

/** Call on the engine thread. Files are decoded into temporary transfers before the sole document is swapped. */
object DocumentFiles {
    val projectExtensions = RasterFormat.entries.map { it.extension }
    internal val imageIoExtensions = listOf("png", "jpg", "jpeg")
    val flatExportExtensions = imageIoExtensions + listOf("webp", "tiff", "tif")
    val imageExtensions = flatExportExtensions + listOf("bmp", "gif")
    val exportExtensions = flatExportExtensions + listOf("psd", "kra")
    val openExtensions = projectExtensions + imageExtensions + listOf("psd", "kra")

    /** True only for a project that can safely become the target of Save. Imports need Save As. */
    @Throws(IOException::class)
    fun open(file: File): Boolean = load(file).writable

    internal fun load(file: File): OpenedDocument = reading {
        checkFileSize(file)
        val ext = file.extension.lowercase()
        when (ext) {
            in projectExtensions -> importProject(file, format(ext))
            in imageExtensions -> OpenedDocument(false, RasterMetadata(dpi = importImage(file)))
            "psd", "kra" -> OpenedDocument(false, RasterMetadata(dpi = importLayeredImage(file)))
            else -> fail(FileError.EXTENSION)
        }
    }

    @Throws(IOException::class)
    fun save(file: File) {
        saveProject(file, null)
    }

    internal fun saveProject(
        file: File, previous: FileVersion?, metadata: RasterMetadata? = null, destination: FileVersion? = null,
    ): FileVersion = saveProjectWithReport(file, previous, metadata, destination).version

    internal class SavedProject(val version: FileVersion, val maskDefaults: Boolean)

    internal fun saveProjectWithReport(
        file: File, previous: FileVersion?, metadata: RasterMetadata? = null, destination: FileVersion? = null,
    ): SavedProject = fileIO(FileError.WRITE) {
        val format = format(file.extension.lowercase())
        val info = Core.info()
        val timeline = Core.timeline()
        if (timeline != null && format != RasterFormat.REVP) fail(FileError.ANIMATION_REVP)
        supported(format == RasterFormat.ORA || info.layers.all { it.node.revpCompatible })
        val expected = FileVersion.observe(file, destination)
        // A deleted destination may be recreated. A replacement that appears during encoding still wins.
        if (expected.exists && previous != null && previous.path.normalize() == expected.path.normalize()) {
            previous.checkCurrent()
        }
        // Save As can point back at an imported project. Never strip its extra data by accident.
        val existing = if (expected.hasData) {
            reading {
                checkFileSize(file)
                val sameTarget = previous != null && previous.path.normalize() == expected.path.normalize()
                checkTarget(file, format, allowTimeline = timeline != null && sameTarget)
            }
        } else null
        checkCanvas(info.width, info.height, info.planeCount)
        val properties = metadata ?: existing ?: RasterMetadata()
        // Save As must never silently remove or replace an existing file's attribution.
        if (existing?.author != null && existing.author != properties.author) fail(FileError.SAVE_COPY)
        var maskDefaults = false
        val version = replace(expected) { stream ->
            maskDefaults = ZipOutputStream(stream).use { zip -> writeProject(zip, format, info, properties, timeline) }
        }
        SavedProject(version, maskDefaults)
    }

    @Throws(IOException::class)
    fun export(file: File, dpi: Int? = null, author: AuthorProfile? = null) = export(file, dpi, author, null)

    internal fun export(file: File, dpi: Int?, author: AuthorProfile?, destination: FileVersion?) {
        val ext = file.extension.lowercase()
        if (ext in setOf("psd", "kra") && Core.timeline() != null) fail(FileError.ANIMATION_REVP)
        if (ext == "psd") return exportPsd(file, dpi, destination)
        if (ext == "kra") return exportKra(file, dpi, author, destination)
        if (ext !in flatExportExtensions) fail(FileError.EXTENSION)
        val info = Core.info()
        checkCanvas(info.width, info.height, info.planeCount)
        atomicWrite(file, destination) { stream ->
            when (ext) {
                "webp" -> stream.write(Core.encodeWebp() ?: fail(FileError.WRITE))
                "png" -> writePng(stream, renderTransfer(info), dpi, author)
                "jpg", "jpeg" -> writeJpeg(stream, renderTransfer(info), dpi, author)
                "tiff", "tif" -> {
                    val image = renderTransfer(info)
                    writeTiff(stream, info.width, info.height, dpi ?: 300) { top, rows, pixels ->
                        image.getRGB(0, top, info.width, rows, pixels, 0, info.width)
                    }
                }
                else -> fail(FileError.EXTENSION)
            }
        }
    }
}

private fun format(extension: String): RasterFormat =
    RasterFormat.entries.firstOrNull { it.extension == extension } ?: fail(FileError.EXTENSION)

private const val MAX_FILE_SIZE = 384L * 1024 * 1024

/** An existing layered file may contain data that cannot be carried over to an exported copy. */
internal fun checkLayeredTarget(file: File) {
    val attributes = try {
        Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    } catch (_: NoSuchFileException) {
        return
    }
    if (!attributes.isRegularFile || attributes.size() != 0L) fail(FileError.SAVE_COPY)
}

internal fun checkFileSize(file: File) {
    if (!file.isFile || file.length() == 0L) fail(FileError.DAMAGED)
    if (file.length() > MAX_FILE_SIZE) fail(FileError.LIMIT)
}

internal fun checkCanvas(width: Int, height: Int, count: Int = 1, selectionCount: Int = 0) {
    val pixels = width.toLong() * height
    if (!archiveCodec.limits.fits(width, height, count)) fail(FileError.LIMIT)
    // Reserve space for decoded layers and byte masks, PNG bytes, the decoder and a transient ARGB frame.
    if (pixels * (count * 4L + selectionCount + 20) > Runtime.getRuntime().maxMemory() * 3 / 4) fail(FileError.LIMIT)
}

internal fun transfer(ok: Boolean) {
    if (!ok) fail(FileError.TRANSFER)
}

internal fun valid(condition: Boolean) {
    if (!condition) fail(FileError.DAMAGED)
}

internal fun supported(condition: Boolean) {
    if (!condition) fail(FileError.FEATURES)
}

internal enum class FileError {
    EXTENSION, DAMAGED, LIMIT, REVP_LIMIT, REVP_MASK, ANIMATION_REVP, FEATURES, BRUSH_LIBRARY,
    PSD_FEATURES, KRA_FEATURES,
    SAVE_COPY, TRANSFER, WRITE, CHANGED, RECOVERY,
}

internal class FileFailure(val issue: FileError, cause: Throwable?) : IOException(issue.name, cause)

internal fun fail(error: FileError, cause: Throwable? = null): Nothing = throw FileFailure(error, cause)

internal fun <T> fileIO(error: FileError, block: () -> T): T = try {
    block()
} catch (known: FileFailure) {
    throw known
} catch (cause: ProjectFormatException) {
    val issue = when (cause.issue) {
        ProjectIssue.DAMAGED -> FileError.DAMAGED
        ProjectIssue.FEATURES -> FileError.FEATURES
        ProjectIssue.LIMIT -> FileError.LIMIT
    }
    fail(issue, cause)
} catch (cause: Exception) {
    // JSON, XML and some ImageIO readers report invalid content with unchecked exceptions.
    fail(error, cause)
}

private fun <T> reading(block: () -> T): T = fileIO(FileError.DAMAGED, block)

internal fun atomicWrite(file: File, write: (OutputStream) -> Unit) = atomicWrite(file, null, write)

internal fun atomicWrite(
    file: File, destination: FileVersion?, write: (OutputStream) -> Unit,
): Unit = fileIO(FileError.WRITE) {
    replace(FileVersion.observe(file, destination), write)
}

/** Publish a new copy without granting permission to replace a late-arriving destination. */
internal fun writeNewCopy(target: FileVersion, write: (OutputStream) -> Unit): FileVersion = fileIO(FileError.WRITE) {
    if (target.exists) fail(FileError.CHANGED)
    target.checkCurrent()
    publishFile(target, write, replaceExisting = false)
}

private fun replace(target: FileVersion, write: (OutputStream) -> Unit) =
    publishFile(target, write, replaceExisting = true)

/** A muxer may seek to patch headers. It receives only the unpublished file, never the original. */
internal fun atomicWriteChannel(
    target: FileVersion, beforePublish: () -> Unit, write: (FileChannel) -> Unit,
): Unit = fileIO(FileError.WRITE) {
    target.checkCurrent()
    publishTemporary(target, replaceExisting = true, beforePublish) { temp ->
        FileChannel.open(temp, WRITE).use(write)
    }
}

private fun publishFile(target: FileVersion, write: (OutputStream) -> Unit, replaceExisting: Boolean): FileVersion =
    publishTemporary(target, replaceExisting) { temp -> Files.newOutputStream(temp).buffered().use(write) }

private fun publishTemporary(
    target: FileVersion, replaceExisting: Boolean, beforePublish: () -> Unit = {}, write: (Path) -> Unit,
): FileVersion {
    val path = target.path
    if (Files.isSymbolicLink(path) || Files.isDirectory(path)) fail(FileError.WRITE)
    val temp = Files.createTempFile(path.parent, ".reverie-", ".tmp")
    try {
        write(temp)
        FileChannel.open(temp, WRITE).use { it.force(true) }
        val replacement = target.replacement(temp)
        beforePublish()
        target.checkCurrent()
        if (replaceExisting) {
            // If the filesystem lacks atomic replacement, leave the original alone.
            Files.move(temp, path, ATOMIC_MOVE, REPLACE_EXISTING)
        } else {
            // ATOMIC_MOVE is allowed to overwrite even without REPLACE_EXISTING.
            Files.move(temp, path)
        }
        return replacement
    } finally {
        Files.deleteIfExists(temp)
    }
}
