// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.ProjectFormatException
import com.reverie.paint.document.ProjectIssue
import com.reverie.paint.document.RasterFormat
import com.reverie.paint.document.RasterLimits
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.document.openKra
import com.reverie.paint.document.revpCompatible
import com.reverie.paint.document.writeTiff
import com.reverie.paint.model.AuthorProfile
import java.io.File
import java.io.IOException
import java.io.InputStream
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
import java.util.zip.ZipFile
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
        checkDocumentSize(file)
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

    internal class SavedProject(val version: FileVersion, val maskDefaults: Boolean, val animated: Boolean)

    internal fun saveProjectWithReport(
        file: File, previous: FileVersion?, metadata: RasterMetadata? = null, destination: FileVersion? = null,
        previousAnimated: Boolean = false,
    ): SavedProject = fileIO(FileError.WRITE) {
        val format = format(file.extension.lowercase())
        val info = Core.info()
        val timeline = Core.timeline()
        if (timeline != null && format != RasterFormat.REVP) fail(FileError.ANIMATION_REVP)
        supported(format == RasterFormat.ORA || info.layers.all { it.node.revpCompatible })
        val expected = FileVersion.observe(file, destination)
        // A deleted destination may be recreated. A replacement that appears during encoding still wins.
        val sameTarget = previous != null && previous.path.normalize() == expected.path.normalize()
        if (expected.exists && sameTarget) previous.checkCurrent()
        // Save As can point back at an imported project. Never strip its extra data by accident.
        val existing = if (expected.hasData) {
            reading {
                checkProjectSize(file)
                // A session can undo or delete its last animation key. A file version alone
                // does not authorize a static document to replace an unrelated animation.
                val allowTimeline = sameTarget && (timeline != null || previousAnimated && previous.sameEntry(expected))
                checkTarget(file, format, allowTimeline)
            }
        } else null
        checkCanvas(info.width, info.height, info.planeCount)
        val properties = metadata ?: existing ?: RasterMetadata()
        // Save As must never silently remove or replace an existing file's attribution.
        if (existing?.author != null && existing.author != properties.author) fail(FileError.SAVE_COPY)
        var maskDefaults = false
        val version = publishProjectArchive(expected, format) { zip ->
            maskDefaults = writeProject(zip, format, info, properties, timeline)
        }
        SavedProject(version, maskDefaults, animated = timeline != null)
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
                "webp" -> {
                    val bytes = Core.encodeWebp() ?: fail(FileError.WRITE)
                    checkWebpSize(bytes.size.toLong())
                    stream.write(bytes)
                }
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

/**
 * Per-plane PNG allowance for the document and its animation keys. REVP can duplicate the
 * current key of each track in the static snapshot. Byte selections have their own pixel
 * allowance. Include a merged preview and room for manifests, thumbnails, tiles and audio.
 * Keep ordinary imports at their old limit and never require a ZIP64 central offset.
 */
internal fun RasterLimits.projectArchiveBytes(): Long {
    val pixelBytes = maxTotalPixels * (2 * 5L + 1) + maxPixels * 5L
    return (pixelBytes + (128L shl 20)).coerceIn(MAX_FILE_SIZE, 0xffff_ffffL)
}

private fun checkedSize(file: File, limit: Long): Long {
    val size = file.length()
    if (!file.isFile || size <= 0L) fail(FileError.DAMAGED)
    if (size > limit) fail(FileError.LIMIT)
    return size
}

internal fun checkFileSize(file: File) {
    checkedSize(file, MAX_FILE_SIZE)
}

/** Apply the project allowance only at document entry points. Assets retain the generic cap. */
internal fun checkDocumentSize(file: File): Long =
    if (file.extension.lowercase() in DocumentFiles.projectExtensions) checkProjectSize(file)
    else checkedSize(file, MAX_FILE_SIZE)

internal fun checkProjectSize(file: File): Long = checkedSize(file, archiveCodec.limits.projectArchiveBytes())

internal fun checkCanvas(width: Int, height: Int, count: Int = 1, selectionCount: Int = 0) {
    if (!archiveCodec.limits.fitsDocument(width, height, count, selectionCount)) fail(FileError.LIMIT)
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
    ANIMATION_MASK, ANIMATION_PATTERN, PSD_FEATURES, KRA_FEATURES,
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

/** Copy only the approved byte count, including when a source grows while being read. */
internal fun InputStream.copyDocumentTo(output: OutputStream, size: Long) {
    val buffer = ByteArray(64 * 1024)
    var remaining = size
    while (remaining > 0L) {
        val count = read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
        if (count <= 0) fail(FileError.CHANGED)
        output.write(buffer, 0, count)
        remaining -= count
    }
    if (read() != -1) fail(FileError.CHANGED)
}

internal fun publishProjectArchive(
    target: FileVersion, format: RasterFormat, maxBytes: Long = Long.MAX_VALUE, write: (ZipOutputStream) -> Unit,
): FileVersion = publishCheckedZip(
    target, minOf(maxBytes, archiveCodec.limits.projectArchiveBytes()),
    if (format == RasterFormat.REVP) archiveCodec::openRevp else archiveCodec::open, write,
)

internal fun publishKra(
    target: FileVersion, maxBytes: Long = MAX_FILE_SIZE, write: (ZipOutputStream) -> Unit,
): FileVersion = publishCheckedZip(target, minOf(maxBytes, MAX_FILE_SIZE), archiveCodec::openKra, write)

/** Never replace an existing REVP, even if two different save dialogs chose the same new filename. */
internal fun publishInfiniteCopy(target: FileVersion, write: (ZipOutputStream) -> Unit): FileVersion {
    if (target.exists) fail(FileError.SAVE_COPY)
    target.checkCurrent()
    return publishCheckedZip(
        target, archiveCodec.limits.projectArchiveBytes(), archiveCodec::openRevp, write, replaceExisting = false,
    )
}

/** Check the complete file, including the final directory, before replacing any prior checkpoint. */
private fun publishCheckedZip(
    target: FileVersion, limit: Long, open: (File) -> ZipFile, write: (ZipOutputStream) -> Unit,
    replaceExisting: Boolean = true,
): FileVersion = publishTemporary(target, replaceExisting) { temp ->
    Files.newOutputStream(temp).buffered().use { stream -> ZipOutputStream(stream).use(write) }
    val file = temp.toFile()
    checkedSize(file, limit)
    // Reuse the reader's bounded directory and entry-count preflight. No pixels are decoded.
    open(file).close()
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
