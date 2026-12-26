// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.ProjectFormatException
import com.reverie.paint.document.ProjectIssue
import com.reverie.paint.document.RasterFormat
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.util.Locale
import java.util.zip.ZipOutputStream

/** Call on the engine thread. Files are decoded into temporary transfers before the sole document is swapped. */
object DocumentFiles {
    val projectExtensions = RasterFormat.entries.map { it.extension }
    val exportExtensions = listOf("png", "jpg", "jpeg")
    val openExtensions = projectExtensions + exportExtensions + "psd"

    /** True only for a project that can safely become the target of Save. Imports need Save As. */
    @Throws(IOException::class)
    fun open(file: File): Boolean = reading {
        checkFileSize(file)
        val ext = file.extension.lowercase()
        when (ext) {
            in projectExtensions -> importProject(file, format(ext))
            in exportExtensions -> {
                importImage(file, png = ext == "png")
                false
            }
            "psd" -> {
                importPsd(file)
                false
            }
            else -> fail(FileError.EXTENSION)
        }
    }

    @Throws(IOException::class)
    fun save(file: File) {
        val format = format(file.extension.lowercase())
        // Save As can point back at an imported project. Never strip its extra data by accident.
        val createdTime = if (file.exists() && file.length() != 0L) {
            reading {
                checkFileSize(file)
                checkTarget(file, format)
            }
        } else null
        val info = Core.info()
        checkCanvas(info.width, info.height, info.layers.size)
        atomicWrite(file) { stream ->
            ZipOutputStream(stream).use { zip -> writeProject(zip, format, info, createdTime) }
        }
    }

    @Throws(IOException::class)
    fun export(file: File) {
        val ext = file.extension.lowercase()
        if (ext !in exportExtensions) fail(FileError.EXTENSION)
        val info = Core.info()
        checkCanvas(info.width, info.height, info.layers.size)
        atomicWrite(file) { stream ->
            val image = renderTransfer(info)
            if (ext == "png") writePng(stream, image) else writeJpeg(stream, image)
        }
    }
}

private fun format(extension: String): RasterFormat =
    RasterFormat.entries.firstOrNull { it.extension == extension } ?: fail(FileError.EXTENSION)

private const val MAX_FILE_SIZE = 384L * 1024 * 1024

internal fun checkFileSize(file: File) {
    if (!file.isFile || file.length() == 0L) fail(FileError.DAMAGED)
    if (file.length() > MAX_FILE_SIZE) fail(FileError.LIMIT)
}

internal fun checkCanvas(width: Int, height: Int, count: Int = 1) {
    val pixels = width.toLong() * height
    if (!archiveCodec.limits.fits(width, height, count)) fail(FileError.LIMIT)
    // Reserve space for decoded layers, PNG bytes, the decoder and a transient ARGB frame.
    if (pixels * (count * 4L + 20) > Runtime.getRuntime().maxMemory() * 3 / 4) fail(FileError.LIMIT)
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

internal enum class FileError(val english: String, val chinese: String) {
    EXTENSION("Choose a supported file extension.", "请选择支持的文件扩展名"),
    DAMAGED("Incomplete or invalid image or project.", "图像或工程文件不完整或已损坏"),
    LIMIT("File, canvas or layer count exceeds desktop limits.", "文件、画布或图层数量超出桌面端上限"),
    FEATURES(
        "Unsupported project or image feature. Use static RGB8 paint layers with supported blend modes.",
        "文件含有桌面端不支持的功能，请使用支持的混合模式和 RGB8 静态像素图层",
    ),
    PSD_FEATURES(
        "Unsupported PSD feature. Use PSD v1 with plain RGB8 layers, no profile, and Raw or PackBits compression.",
        "PSD 含有不支持的功能，请使用无色彩配置文件的 PSD v1 普通 RGB8 像素图层和 Raw 或 PackBits 压缩",
    ),
    SAVE_COPY("This project contains extra data. Save a new copy.", "工程含有额外数据，请另存为新副本"),
    TRANSFER("Could not transfer the document to or from the engine.", "无法与绘画引擎交换文档数据"),
    WRITE("Could not encode the image or replace the file safely.", "无法编码图像或安全替换原文件"),
    RECOVERY("Cannot safely access the recovery copy.", "无法安全访问恢复副本"),
}

internal fun fail(error: FileError, cause: Throwable? = null): Nothing {
    throw FileFailure(if (Locale.getDefault().language == "zh") error.chinese else error.english, cause)
}

private class FileFailure(message: String, cause: Throwable?) : IOException(message, cause)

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

internal fun atomicWrite(file: File, write: (OutputStream) -> Unit): Unit = fileIO(FileError.WRITE) {
    val path = file.toPath().toAbsolutePath()
    if (Files.isSymbolicLink(path) || Files.isDirectory(path)) fail(FileError.WRITE)
    val temp = Files.createTempFile(path.parent, ".reverie-", ".tmp")
    try {
        Files.newOutputStream(temp).buffered().use(write)
        FileChannel.open(temp, WRITE).use { it.force(true) }
        // If the filesystem lacks atomic replacement, leave the original alone.
        Files.move(temp, path, ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temp)
    }
}
