// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.core.DesktopNativeLibrary
import com.reverie.paint.desktop.files.*
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import com.reverie.paint.model.decodeBrushPattern
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.security.MessageDigest
import java.util.HexFormat
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ImportedBrushAsset(val filename: String, val label: String)

/**
 * Store only normalized PNGs. The engine sees an immutable, content-addressed filename,
 * never the source path or user-supplied filename. Keep the label with the persistent copy.
 */
internal class DesktopBrushAssets(directory: File) {
    val icons = DesktopBrushIcons(directory)
    val patterns = DesktopBrushAssetStore(directory, "patterns", true) { DesktopNativeLibrary.patternDirectory }
    val tips = DesktopBrushAssetStore(directory, "brushes", false) { DesktopNativeLibrary.maskTipDirectory }
}

internal class DesktopBrushAssetStore(
    directory: File, kind: String, private val pattern: Boolean, private val runtime: () -> Path?,
) {
    private val folder = directory.resolve(kind)
    private val guard = directory.resolve("$kind.lock")
    val extensions = if (pattern) listOf("png", "jpg", "jpeg", "pat") else listOf("png", "jpg", "jpeg", "gbr")

    fun restore(): Map<String, String> {
        val target = runtime()
        if (!Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) return emptyMap()
        val result = linkedMapOf<String, String>()
        for (file in folder.listFiles().orEmpty().sortedBy { it.name }) {
            val match = stored.matchEntire(file.name) ?: continue
            val (digest, label) = match.destructured
            try {
                val bytes = fileIO(FileError.DAMAGED) {
                    val png = readCopy(file.toPath())
                    valid(hash(png) == digest)
                    MemoryCacheImageInputStream(png.inputStream()).use { input ->
                        input.checkPng()
                        withImageReader(input, true, IMPORT_PATTERN_EDGE, IMPORT_PATTERN_EDGE) { reader, _, _ ->
                            if (!pattern && target == null) readImageTip(reader.read(0), label)
                        }
                    }
                    png
                }
                val name = stage(target, digest, bytes)
                result[name] = label
            } catch (_: IOException) {
                // A missing, truncated or modified asset must not disable the rest of the library.
            }
        }
        return result
    }

    fun install(source: File): ImportedBrushAsset = installPng(source.nameWithoutExtension, normalizedPng(source))

    fun normalizedPng(source: File): ByteArray =
        fileIO(FileError.DAMAGED) {
            checkFileSize(source)
            if (source.extension.lowercase() !in extensions) fail(FileError.EXTENSION)
            val image = when (source.extension.lowercase()) {
                "pat" -> {
                    val data = source.inputStream().use { it.readNBytes(MAX_PAT_BYTES + 1) }
                    if (data.size > MAX_PAT_BYTES) fail(FileError.LIMIT)
                    val pat = decodeBrushPattern(data, IMPORT_PATTERN_EDGE) ?: fail(FileError.DAMAGED)
                    BufferedImage(pat.width, pat.height, BufferedImage.TYPE_INT_ARGB).apply {
                        setRGB(0, 0, width, height, pat.argb, 0, width)
                    }
                }
                "gbr" -> readGbrImage(source)
                "png", "jpg", "jpeg" -> readRaster(source, source.extension.equals("png", true), IMPORT_PATTERN_EDGE)
                else -> fail(FileError.EXTENSION)
            }
            normalize(image)
        }

    /** Never resolve an archive path directly against a local directory. */
    fun archivePng(name: String): ByteArray {
        valid(name.startsWith(prefix) && runtimeName.matches(name))
        val file = runtime()?.resolve(name) ?: run {
            valid(Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS))
            val digest = name.removePrefix(prefix).removeSuffix(".png")
            folder.listFiles()?.firstOrNull {
                it.name.startsWith("${digest}_") && stored.matches(it.name)
            }?.toPath() ?: fail(FileError.DAMAGED)
        }
        val bytes = readCopy(file)
        valid(filename(bytes) == name)
        return bytes
    }

    /** Validate the entire bundle before committing any assets. Refuse unnormalized image payloads. */
    fun preparePng(name: String, bytes: ByteArray): PreparedImage {
        valid(filename(bytes) == name)
        val png = MemoryCacheImageInputStream(bytes.inputStream()).use { input ->
            input.checkPng()
            normalize(readImage(input, true, IMPORT_PATTERN_EDGE, IMPORT_PATTERN_EDGE))
        }
        valid(png.contentEquals(bytes))
        return PreparedImage(png)
    }

    inner class PreparedImage internal constructor(private val png: ByteArray) {
        fun install(label: String) = installPng(label, png)
    }

    private val prefix get() = if (pattern) "rp_p_" else "rp_b_"

    private fun filename(png: ByteArray) = prefix + hash(png) + ".png"

    private fun normalize(image: BufferedImage): ByteArray {
        // Strip source metadata and color models unsupported by headless Krita.
        val argb = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
        val row = IntArray(image.width)
        val gray = image.hasByteGraySamples
        val alpha = if (gray) image.alphaRaster else null
        for (y in 0 until image.height) {
            if (gray) {
                image.raster.getSamples(0, y, image.width, 1, 0, row)
                for (x in row.indices) {
                    val opacity = alpha?.getSample(x, y, 0) ?: 255
                    row[x] = (opacity shl 24) or (row[x] * 0x010101)
                }
            } else {
                image.getRGB(0, y, image.width, 1, row, 0, image.width)
            }
            argb.setRGB(0, y, image.width, 1, row, 0, image.width)
        }
        return ByteArrayOutputStream().also { writePng(it, argb) }.toByteArray()
    }

    private fun installPng(requestedLabel: String, bytes: ByteArray): ImportedBrushAsset {
        val target = runtime()
        // Reject an empty mask before it can become the selected secondary tip.
        if (!pattern && target == null) readImageTip(decode(bytes), requestedLabel)
        val digest = hash(bytes)
        val label = requestedLabel.filterNot { it.isISOControl() || it == '\\' || it == '/' }
            .trim().take(48).removeSuffixIfSurrogate().ifBlank { "image" }
        return fileIO(FileError.WRITE) {
            Files.createDirectories(folder.toPath())
            if (!Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) fail(FileError.WRITE)
            var selected: ImportedBrushAsset? = null
            withLibraryLock(guard) {
                val old = (folder.listFiles() ?: fail(FileError.WRITE)).firstOrNull {
                    it.name.startsWith("${digest}_") && stored.matches(it.name)
                }
                if (old != null && !readCopy(old.toPath()).contentEquals(bytes)) fail(FileError.CHANGED)
                val name = stage(target, digest, bytes)
                if (old == null) atomicWrite(folder.resolve("${digest}_$label.png")) { it.write(bytes) }
                selected = ImportedBrushAsset(name, old?.nameWithoutExtension?.substringAfter('_') ?: label)
            }
            checkNotNull(selected)
        }
    }

    fun image(name: String): BufferedImage {
        if (runtimeName.matches(name)) return decode(archivePng(name))
        val image = if (pattern) bundledPatternImage(name, IMPORT_PATTERN_EDGE)
        else bundledTipImage(name, IMPORT_PATTERN_EDGE)
        return image ?: fail(FileError.DAMAGED)
    }

    private fun decode(bytes: ByteArray, edge: Int = IMPORT_PATTERN_EDGE) = fileIO(FileError.DAMAGED) {
        MemoryCacheImageInputStream(bytes.inputStream()).use { input ->
            input.checkPng()
            withImageReader(input, true, IMPORT_PATTERN_EDGE, IMPORT_PATTERN_EDGE) { reader, width, height ->
                val step = maxOf(1, maxOf(width, height) / edge)
                val params = reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) }
                reader.read(0, params).thumbnail(edge)
            }
        }
    }

    suspend fun thumbnail(filename: String): ImageBitmap? {
        if (!runtimeName.matches(filename)) {
            return if (pattern) desktopPatternThumbnail(filename) else desktopMaskTipThumbnail(filename)
        }
        return withContext(Dispatchers.IO) {
            try {
                decode(archivePng(filename), PREVIEW_EDGE).toComposeImageBitmap()
            } catch (_: IOException) {
                null
            }
        }
    }

    private fun stage(target: Path?, digest: String, png: ByteArray): String {
        val name = prefix + digest + ".png"
        // The ordinary renderer decodes the verified persistent copy directly.
        if (target == null) return name
        val file = target.resolve(name)
        if (Files.exists(file, NOFOLLOW_LINKS)) {
            if (!readCopy(file).contentEquals(png)) fail(FileError.CHANGED)
        } else {
            // The native pool also probes late additions in its private extraction directory.
            Files.newOutputStream(file, CREATE_NEW).use { stream ->
                file.toFile().deleteOnExit()
                stream.write(png)
            }
        }
        return name
    }

    private fun readCopy(path: Path): ByteArray {
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) fail(FileError.DAMAGED)
        return Files.newInputStream(path, NOFOLLOW_LINKS).use {
            val bytes = it.readNBytes(MAX_PNG_BYTES + 1)
            if (bytes.size > MAX_PNG_BYTES) fail(FileError.LIMIT)
            bytes
        }
    }

    private fun hash(png: ByteArray) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png))

    private fun String.removeSuffixIfSurrogate() = if (lastOrNull()?.isHighSurrogate() == true) dropLast(1) else this

    companion object {
        private const val MAX_PAT_BYTES = 4096 * 4096 * 4 + 65536
        private const val MAX_PNG_BYTES = IMPORT_PATTERN_EDGE * IMPORT_PATTERN_EDGE * 5
        private val stored = Regex("""([a-f0-9]{64})_([^/\\\p{Cc}]{1,48})\.png""")
        private val runtimeName = Regex("""rp_[pb]_[a-f0-9]{64}\.png""")
    }
}
