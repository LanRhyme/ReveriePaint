// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.core.DesktopNativeLibrary
import com.reverie.paint.desktop.files.*
import com.reverie.paint.model.BrushPipe
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import com.reverie.paint.model.MAX_BRUSH_PIPE_BYTES
import com.reverie.paint.model.decodeBrushPattern
import com.reverie.paint.model.decodeBrushPipe
import com.reverie.paint.model.decodeBrushTip
import java.awt.image.AreaAveragingScaleFilter
import java.awt.image.BufferedImage
import java.awt.image.FilteredImageSource
import java.awt.image.PixelGrabber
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
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Each decoded PNG can occupy 16 MiB. Share the limit between the pattern and mask pickers.
private val brushPreviewIo = Dispatchers.IO.limitedParallelism(2)

internal data class ImportedBrushAsset(val filename: String, val label: String)

/**
 * Keep validated GIH pipes intact and normalize static images as PNG. The engine sees a content-addressed name,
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
    val extensions = brushImageExtensions +
        if (pattern) listOf("pat") else listOf("gbr", "gih")

    fun restore(): Map<String, String> {
        val target = runtime()
        if (!Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) return emptyMap()
        val result = linkedMapOf<String, String>()
        val labels = StoredLabels(folder.listFiles() ?: return emptyMap())
        for ((file, label) in labels.entries) {
            val digest = file.name.substringBefore('_')
            val extension = file.extension
            try {
                val bytes = fileIO(FileError.DAMAGED) {
                    val data = readCopy(file.toPath())
                    valid(hash(data) == digest)
                    if (extension == "gih") {
                        checkedPipe(data)
                    } else {
                        MemoryCacheImageInputStream(data.inputStream()).use { input ->
                            input.checkPng()
                            withImageReader(input, true, IMPORT_PATTERN_EDGE, IMPORT_PATTERN_EDGE) { reader, _, _ ->
                                if (!pattern && target == null) readImageTip(reader.read(0), label)
                            }
                        }
                    }
                    data
                }
                val name = stage(target, digest, extension, bytes)
                result[name] = label
            } catch (_: IOException) {
                // A missing, truncated or modified asset must not disable the rest of the library.
            }
        }
        return result
    }

    fun install(source: File): ImportedBrushAsset {
        if (pattern || !source.extension.equals("gih", true)) {
            return installAsset(source.nameWithoutExtension, "png", normalizedPng(source))
        }
        val bytes = fileIO(FileError.DAMAGED) {
            checkFileSize(source)
            if (source.length() > MAX_BRUSH_PIPE_BYTES) fail(FileError.LIMIT)
            source.inputStream().use { it.readNBytes(MAX_BRUSH_PIPE_BYTES + 1) }.also { checkedPipe(it) }
        }
        return installAsset(source.nameWithoutExtension, "gih", bytes)
    }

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
                in brushImageExtensions -> readBrushRaster(source)
                else -> fail(FileError.EXTENSION)
            }
            normalize(image)
        }

    fun archivePng(name: String): ByteArray {
        valid(name.endsWith(".png"))
        return archive(name)
    }

    /** Never resolve an archive path directly against a local directory. */
    fun archive(name: String): ByteArray {
        valid(name.startsWith(prefix) && runtimeName.matches(name))
        val extension = name.substringAfterLast('.')
        val file = runtime()?.resolve(name) ?: run {
            valid(Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS))
            val files = folder.listFiles() ?: fail(FileError.DAMAGED)
            findStored(files, name.removePrefix(prefix).substringBefore('.'), extension)
                ?.toPath() ?: fail(FileError.DAMAGED)
        }
        val bytes = readCopy(file)
        valid(prefix + hash(bytes) + "." + extension == name)
        return bytes
    }

    private fun findStored(files: Array<File>, digest: String, extension: String) =
        files.firstOrNull {
            it.name.startsWith("${digest}_") && it.extension == extension && stored.matches(it.name)
        }

    /** Validate the entire bundle before committing any assets. */
    fun prepare(name: String, bytes: ByteArray): PreparedImage {
        if (!name.endsWith(".gih")) return preparePng(name, bytes)
        valid(!pattern && name == prefix + hash(bytes) + ".gih")
        checkedPipe(bytes)
        return PreparedImage("gih", bytes.copyOf())
    }

    fun preparePng(name: String, bytes: ByteArray): PreparedImage {
        valid(prefix + hash(bytes) + ".png" == name)
        val png = MemoryCacheImageInputStream(bytes.inputStream()).use { input ->
            input.checkPng()
            normalize(readImage(input, true, IMPORT_PATTERN_EDGE, IMPORT_PATTERN_EDGE))
        }
        valid(png.contentEquals(bytes))
        return PreparedImage("png", png)
    }

    inner class PreparedImage internal constructor(private val extension: String, private val bytes: ByteArray) {
        fun install(label: String) = installAsset(label, extension, bytes)
    }

    private val prefix get() = if (pattern) "rp_p_" else "rp_b_"

    private fun checkedPipe(bytes: ByteArray): BrushPipe {
        if (bytes.size > MAX_BRUSH_PIPE_BYTES) fail(FileError.LIMIT)
        return decodeBrushPipe(bytes) ?: fail(FileError.DAMAGED)
    }

    /** Load all frames for rendering. The picker can skip a leading gap in its preview. */
    fun pipe(name: String): BrushPipe {
        valid(!pattern && name.endsWith(".gih"))
        if (runtimeName.matches(name)) return checkedPipe(archive(name))
        valid(name in DesktopNativeLibrary.maskTips)
        val stream = DesktopNativeLibrary::class.java.getResourceAsStream("/krita/brushes/$name")
            ?: fail(FileError.DAMAGED)
        return checkedPipe(stream.use { it.readNBytes(MAX_BRUSH_PIPE_BYTES + 1) })
    }

    private fun normalize(image: BufferedImage): ByteArray {
        val argb = image.brushArgb()
        return ByteArrayOutputStream().also { writePng(it, argb) }.toByteArray()
    }

    private fun installAsset(requestedLabel: String, extension: String, bytes: ByteArray): ImportedBrushAsset {
        val target = runtime()
        // Reject an empty mask before it can become the selected secondary tip.
        if (!pattern && extension == "png" && target == null) readImageTip(decode(bytes), requestedLabel)
        val digest = hash(bytes)
        val label = requestedLabel.filterNot { it.isISOControl() || it == '\\' || it == '/' }
            .trim().take(48).removeSuffixIfSurrogate().ifBlank { "image" }
        return fileIO(FileError.WRITE) {
            Files.createDirectories(folder.toPath())
            if (!Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) fail(FileError.WRITE)
            var selected: ImportedBrushAsset? = null
            withLibraryLock(guard) {
                val files = folder.listFiles() ?: fail(FileError.WRITE)
                val old = findStored(files, digest, extension)
                if (old != null && !readCopy(old.toPath()).contentEquals(bytes)) fail(FileError.CHANGED)
                val labels = StoredLabels(files)
                val chosen = if (old == null) labels.claim(label, digest, extension) else labels.entries.getValue(old)
                val name = stage(target, digest, extension, bytes)
                if (old == null) atomicWrite(folder.resolve("${digest}_$chosen.$extension")) { it.write(bytes) }
                selected = ImportedBrushAsset(name, chosen)
            }
            checkNotNull(selected)
        }
    }

    /** Older libraries can contain duplicate labels. Resolve them in stable order without renaming files. */
    private inner class StoredLabels(files: Array<File>) {
        private val taken = mutableSetOf<String>()
        val entries = linkedMapOf<File, String>()

        init {
            for (file in files.sortedBy { it.name }) {
                val match = stored.matchEntire(file.name) ?: continue
                val (digest, label, extension) = match.destructured
                if (pattern && extension != "png") continue
                entries[file] = claim(label, digest, extension)
            }
        }

        // Match Android ResourceStore's name_<digest>[_n] convention using the desktop content ID.
        fun claim(label: String, digest: String, extension: String): String {
            if (taken.add("$label.$extension")) return label
            val suffix = "_${digest.take(8)}"
            var n = 1
            while (true) {
                val tail = if (n == 1) suffix else "${suffix}_$n"
                val candidate = label.take(48 - tail.length).removeSuffixIfSurrogate() + tail
                if (taken.add("$candidate.$extension")) return candidate
                n++
            }
        }
    }

    fun image(name: String): BufferedImage {
        if (runtimeName.matches(name)) return preview(name, IMPORT_PATTERN_EDGE)
        val image = if (pattern) bundledPatternImage(name, IMPORT_PATTERN_EDGE)
        else bundledTipImage(name, IMPORT_PATTERN_EDGE)
        return image ?: fail(FileError.DAMAGED)
    }

    private fun preview(name: String, edge: Int): BufferedImage {
        if (!name.endsWith(".gih")) return decode(archivePng(name), edge)
        val tip = decodeBrushTip(archive(name), pipe = true, maxEdge = edge, grayscaleAsMask = runtime() == null)
            ?: fail(FileError.DAMAGED)
        return BufferedImage(tip.width, tip.height, BufferedImage.TYPE_INT_ARGB).apply {
            setRGB(0, 0, width, height, tip.argb, 0, width)
        }
    }

    private fun decode(bytes: ByteArray, edge: Int = IMPORT_PATTERN_EDGE) = fileIO(FileError.DAMAGED) {
        MemoryCacheImageInputStream(bytes.inputStream()).use { input ->
            input.checkPng()
            readImage(input, true, IMPORT_PATTERN_EDGE, IMPORT_PATTERN_EDGE).brushPreview(edge)
        }
    }

    suspend fun thumbnail(filename: String): ImageBitmap? {
        if (!runtimeName.matches(filename)) {
            return if (pattern) desktopPatternThumbnail(filename) else desktopMaskTipThumbnail(filename)
        }
        return withContext(brushPreviewIo) {
            try {
                preview(filename, PREVIEW_EDGE).toComposeImageBitmap()
            } catch (_: IOException) {
                null
            }
        }
    }

    private fun stage(target: Path?, digest: String, extension: String, bytes: ByteArray): String {
        val name = prefix + digest + "." + extension
        // The ordinary renderer decodes the verified persistent copy directly.
        if (target == null) return name
        val file = target.resolve(name)
        if (Files.exists(file, NOFOLLOW_LINKS)) {
            if (!readCopy(file).contentEquals(bytes)) fail(FileError.CHANGED)
        } else {
            // The native pool also probes late additions in its private extraction directory.
            Files.newOutputStream(file, CREATE_NEW).use { stream ->
                file.toFile().deleteOnExit()
                stream.write(bytes)
            }
        }
        return name
    }

    private fun readCopy(path: Path): ByteArray {
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) fail(FileError.DAMAGED)
        val limit = if (path.toFile().extension == "gih") MAX_BRUSH_PIPE_BYTES else MAX_PNG_BYTES
        return Files.newInputStream(path, NOFOLLOW_LINKS).use {
            val bytes = it.readNBytes(limit + 1)
            if (bytes.size > limit) fail(FileError.LIMIT)
            bytes
        }
    }

    private fun hash(bytes: ByteArray) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun String.removeSuffixIfSurrogate() = if (lastOrNull()?.isHighSurrogate() == true) dropLast(1) else this

    companion object {
        private const val MAX_PAT_BYTES = 4096 * 4096 * 4 + 65536
        private const val MAX_PNG_BYTES = IMPORT_PATTERN_EDGE * IMPORT_PATTERN_EDGE * 5
        private val stored = Regex("""([a-f0-9]{64})_([^/\\\p{Cc}]{1,48})\.(png|gih)""")
        private val runtimeName = Regex("""rp_(?:[pb]_[a-f0-9]{64}\.png|b_[a-f0-9]{64}\.gih)""")
    }
}

/** Average premultiplied coverage. Point sampling can miss every stripe of a repeating texture. */
private fun BufferedImage.brushPreview(edge: Int): BufferedImage {
    val scale = edge.toDouble() / maxOf(width, height)
    if (scale >= 1) return this
    val w = (width * scale).roundToInt().coerceAtLeast(1)
    val h = (height * scale).roundToInt().coerceAtLeast(1)
    val filtered = FilteredImageSource(source, AreaAveragingScaleFilter(w, h))
    val pixels = IntArray(w * h)
    if (!PixelGrabber(filtered, 0, 0, w, h, pixels, 0, w).grabPixels()) fail(FileError.DAMAGED)
    return BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).apply { setRGB(0, 0, w, h, pixels, 0, w) }
}
