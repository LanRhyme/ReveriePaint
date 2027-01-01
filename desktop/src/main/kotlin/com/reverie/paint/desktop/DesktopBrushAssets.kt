// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.core.DesktopNativeLibrary
import com.reverie.paint.desktop.files.*
import com.reverie.paint.document.AbrSampleReader
import com.reverie.paint.model.BrushPipe
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import com.reverie.paint.model.MAX_BRUSH_PIPE_BYTES
import com.reverie.paint.model.PortableStampRecord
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
    val fillPatterns = DesktopFillPatterns(directory, patterns)
    val tips = DesktopBrushAssetStore(directory, "brushes", false) { DesktopNativeLibrary.maskTipDirectory }
}

internal class DesktopBrushAssetStore(
    directory: File, kind: String, private val pattern: Boolean, private val runtime: () -> Path?,
) {
    private val folder = directory.resolve(kind)
    private val guard = directory.resolve("$kind.lock")
    val extensions = if (pattern) brushImageExtensions + "pat" else stampExtensions

    fun restore(): Map<String, String> {
        val target = runtime()
        if (!Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) return emptyMap()
        val result = linkedMapOf<String, String>()
        val labels = StoredLabels(folder.listFiles() ?: return emptyMap())
        for ((file, label) in labels.entries) {
            val digest = file.name.take(DIGEST_LENGTH)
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

    fun install(source: File): ImportedBrushAsset = installBatch(listOf(source)).first()

    /** Decode every source first. ABR samples become separate masks in their original order. */
    fun installBatch(sources: List<File>): List<ImportedBrushAsset> = fileIO(FileError.DAMAGED) {
        valid(sources.isNotEmpty())
        if (sources.size > AbrSampleReader.MAX_TIPS) fail(FileError.LIMIT)
        val images = mutableListOf<PendingImage>()
        var retained = 0L
        fun add(name: String, extension: String, bytes: ByteArray) {
            retained += bytes.size
            if (images.size >= AbrSampleReader.MAX_TIPS || retained > MAX_BATCH_BYTES) fail(FileError.LIMIT)
            images += PendingImage(name, extension, bytes)
        }
        for (source in sources) {
            val name = source.nameWithoutExtension
            val extension = source.extension.lowercase()
            if (extension !in extensions) fail(FileError.EXTENSION)
            when (extension) {
                "abr" -> for (tip in readTips(source)) add(tip.name, "png", normalizedTip(tip))
                "gih" -> {
                    val data = readPipeFile(source)
                    checkedPipe(data)
                    add(name, extension, data)
                }
                else -> add(name, "png", normalizedPng(source))
            }
        }
        publish(images)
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
                in tipImageExtensions -> readBrushRaster(source)
                else -> fail(FileError.EXTENSION)
            }
            normalize(image)
        }

    fun archivePng(name: String): ByteArray {
        valid(name.endsWith(".png"))
        return archive(name)
    }

    /** Preserve entire animated tips. Only known built-in static assets are converted to PNG. */
    fun bundleResource(name: String): ByteArray {
        if (runtimeName.matches(name)) return archive(name)
        if (!name.endsWith(".gih")) return normalize(image(name))
        return bundledPipe(name)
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

    // A bundle can carry Linux labels that Windows cannot use as path components. Keep legacy
    // names literal. A separate delimiter prevents old labels such as "%3A" from being decoded.
    private fun storedName(digest: String, label: String, extension: String): String {
        if (label.none { it in WINDOWS_RESERVED }) return "${digest}_$label.$extension"
        val escaped = buildString {
            for (c in label) {
                if (c == '%' || c in WINDOWS_RESERVED) append('%').append(c.code.toString(16))
                else append(c)
            }
        }
        return "$digest~$escaped.$extension"
    }

    private fun storedLabel(filename: String): String? {
        val match = stored.matchEntire(filename) ?: return null
        val (digest, separator, raw, extension) = match.destructured
        if (separator == "_") return raw.takeIf { it.length <= 48 }
        val label = escapedByte.replace(raw) { it.groupValues[1].toInt(16).toChar().toString() }
        // Only the writer's exact form is valid. Never accept encoded separators or controls.
        if (label.length > 48 || label.any { it.isISOControl() || it == '/' || it == '\\' }) return null
        return label.takeIf { storedName(digest, label, extension) == filename }
    }

    private fun findStored(files: Array<File>, digest: String, extension: String) =
        files.firstOrNull {
            it.name.startsWith(digest) && it.extension == extension && storedLabel(it.name) != null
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
        fun install(label: String) = publish(listOf(PendingImage(label, extension, bytes))).single()
    }

    private val prefix get() = prefix(pattern)

    private fun checkedPipe(bytes: ByteArray): BrushPipe {
        if (bytes.size > MAX_BRUSH_PIPE_BYTES) fail(FileError.LIMIT)
        return decodeBrushPipe(bytes) ?: fail(FileError.DAMAGED)
    }

    /** Load all frames for rendering. The picker can skip a leading gap in its preview. */
    fun pipe(name: String): BrushPipe {
        valid(!pattern && name.endsWith(".gih"))
        if (runtimeName.matches(name)) return checkedPipe(archive(name))
        return checkedPipe(bundledPipe(name))
    }

    /** The original sequence is the interchange format. Local workbench settings use .revquill. */
    fun writePipe(file: File, name: String) = fileIO(FileError.WRITE) {
        if (!file.extension.equals("gih", ignoreCase = true)) fail(FileError.EXTENSION)
        valid(!pattern && name.endsWith(".gih"))
        val target = FileVersion.observe(file)
        val data = bundleResource(name)
        checkedPipe(data)
        atomicWrite(file, target) { it.write(data) }
    }

    private fun bundledPipe(name: String): ByteArray {
        valid(!pattern && name in DesktopNativeLibrary.maskTips)
        val stream = DesktopNativeLibrary::class.java.getResourceAsStream("/krita/brushes/$name")
            ?: fail(FileError.DAMAGED)
        return stream.use { it.readNBytes(MAX_BRUSH_PIPE_BYTES + 1) }.also {
            if (it.size > MAX_BRUSH_PIPE_BYTES) fail(FileError.LIMIT)
        }
    }

    /** Resolve resources inside each source pack. Matching pixels can share the final library entry. */
    class PresetImages {
        private val tips = linkedMapOf<String, PendingImage>()
        private val patterns = linkedMapOf<String, PendingImage>()
        private var retained = 0L

        fun tip(tip: ImportedTip) = add(false, tip.name, normalizedTip(tip))

        fun pipe(label: String, bytes: ByteArray): String {
            if (bytes.size > MAX_BRUSH_PIPE_BYTES) fail(FileError.LIMIT)
            supported(decodeBrushPipe(bytes) != null)
            return add(false, label, bytes, "gih")
        }

        fun primaryPipe(label: String, bytes: ByteArray, key: String? = null): StampSource {
            if (bytes.size > MAX_BRUSH_PIPE_BYTES) fail(FileError.LIMIT)
            val pipe = decodeBrushPipe(bytes) ?: fail(FileError.DAMAGED)
            val asset = if (pipe.frames > 1) add(false, cleanLabel(label), bytes, "gih") else null
            valid(key == null || key == asset)
            return StampSource(pipe.visibleTip(label), pipe = asset)
        }

        fun pattern(label: String, image: BufferedImage) = add(true, label, normalize(image))

        /** Validate the source digest before PNG normalization, then bind the local digest. */
        fun resource(store: DesktopBrushAssetStore, name: String, bytes: ByteArray, label: String): String {
            if (name.endsWith(".gih")) {
                valid(!store.pattern && name == resourceKey(false, bytes, "gih"))
                store.checkedPipe(bytes)
                return add(false, label, bytes, "gih")
            }
            valid(name == resourceKey(store.pattern, bytes))
            return add(store.pattern, label, normalize(store.decode(bytes)))
        }

        private fun add(pattern: Boolean, label: String, bytes: ByteArray, extension: String = "png"): String {
            val images = if (pattern) patterns else tips
            val digest = hash(bytes)
            if (digest !in images) {
                retained += bytes.size
                if (images.size >= AbrSampleReader.MAX_TIPS || retained > MAX_BATCH_BYTES) fail(FileError.LIMIT)
                images[digest] = PendingImage(label, extension, bytes)
            }
            return prefix(pattern) + digest + "." + extension
        }

        /** Commit in the order tips, textures, library. A late conflict rolls back just this batch. */
        fun install(
            assets: DesktopBrushAssets,
            commit: (tips: Map<String, String>, patterns: Map<String, String>) -> Unit,
        ) {
            assets.tips.publish(tips.values.toList()) { installedTips ->
                assets.patterns.publish(patterns.values.toList()) { installedPatterns ->
                    commit(
                        installedTips.associate { it.filename to it.label },
                        installedPatterns.associate { it.filename to it.label },
                    )
                }
            }
        }
    }

    private data class PendingImage(val label: String, val extension: String, val bytes: ByteArray)

    private fun publish(
        images: List<PendingImage>,
        commit: (List<ImportedBrushAsset>) -> Unit = {},
    ): List<ImportedBrushAsset> {
        if (images.isEmpty()) return emptyList<ImportedBrushAsset>().also(commit)
        val target = runtime()
        val unique = linkedMapOf<String, PendingImage>()
        for (image in images) {
            if (!pattern && image.extension == "png" && target == null) readImageTip(decode(image.bytes), image.label)
            val digest = hash(image.bytes)
            unique.putIfAbsent(digest, image)
        }
        return fileIO(FileError.WRITE) {
            Files.createDirectories(folder.toPath())
            if (!Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) fail(FileError.WRITE)
            val selected = mutableListOf<ImportedBrushAsset>()
            withLibraryLock(guard) {
                val files = folder.listFiles() ?: fail(FileError.WRITE)
                val labels = StoredLabels(files)
                val created = mutableListOf<FileVersion>()
                try {
                    for ((digest, image) in unique) {
                        val (requested, extension, bytes) = image
                        val old = findStored(files, digest, extension)
                        if (old != null && !readCopy(old.toPath()).contentEquals(bytes)) fail(FileError.CHANGED)
                        val label = cleanLabel(requested)
                        val chosen = if (old == null) labels.claim(label, digest, extension) else labels.entries.getValue(old)
                        val name = stage(target, digest, extension, bytes, created)
                        if (old == null) {
                            val path = folder.resolve(storedName(digest, chosen, extension)).toPath()
                            created += writeNewCopy(FileVersion.absent(path)) { it.write(bytes) }
                        }
                        selected += ImportedBrushAsset(name, chosen)
                    }
                    commit(selected)
                } catch (failure: Exception) {
                    // Only undo our own new files. Never delete an existing asset or a later replacement.
                    for (version in created.asReversed()) {
                        try {
                            version.checkCurrent()
                            Files.deleteIfExists(version.path)
                        } catch (cleanup: Exception) {
                            failure.addSuppressed(cleanup)
                        }
                    }
                    throw failure
                }
            }
            selected
        }
    }

    /** Older libraries can contain duplicate labels. Resolve them in stable order without renaming files. */
    private inner class StoredLabels(files: Array<File>) {
        private val taken = mutableSetOf<String>()
        val entries = linkedMapOf<File, String>()

        init {
            for (file in files.sortedBy { it.name }) {
                val label = storedLabel(file.name) ?: continue
                val digest = file.name.take(DIGEST_LENGTH)
                val extension = file.extension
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

    private fun stage(
        target: Path?, digest: String, extension: String, bytes: ByteArray,
        created: MutableList<FileVersion>? = null,
    ): String {
        val name = prefix + digest + "." + extension
        // The ordinary renderer decodes the verified persistent copy directly.
        if (target == null) return name
        val file = target.resolve(name)
        if (Files.exists(file, NOFOLLOW_LINKS)) {
            if (!readCopy(file).contentEquals(bytes)) fail(FileError.CHANGED)
        } else {
            // The native pool also probes late additions in its private extraction directory.
            val version = writeNewCopy(FileVersion.absent(file)) { it.write(bytes) }
            created?.add(version)
            file.toFile().deleteOnExit()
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

    companion object {
        private fun String.removeSuffixIfSurrogate() =
            if (lastOrNull()?.isHighSurrogate() == true) dropLast(1) else this

        fun cleanLabel(requested: String) =
            requested.filterNot { it.isISOControl() || it == '\\' || it == '/' }
                .trim().take(48).removeSuffixIfSurrogate().ifBlank { "image" }

        private fun prefix(pattern: Boolean) = if (pattern) "rp_p_" else "rp_b_"

        internal fun hash(bytes: ByteArray) = PortableStampRecord.hash(bytes)

        fun resourceKey(pattern: Boolean, bytes: ByteArray, extension: String = "png") =
            PortableStampRecord.resourceKey(pattern, hash(bytes), extension)

        internal fun normalizedTip(tip: ImportedTip): ByteArray {
            // Black with straight alpha keeps fully opaque samples at full coverage.
            val image = BufferedImage(tip.width, tip.height, BufferedImage.TYPE_INT_ARGB)
            val row = IntArray(tip.width)
            for (y in 0 until tip.height) {
                for (x in row.indices) row[x] = tip.mask[y * tip.width + x].toInt() shl 24
                image.setRGB(0, y, tip.width, 1, row, 0, tip.width)
            }
            return normalize(image)
        }

        internal fun normalize(image: BufferedImage): ByteArray {
            val argb = image.brushArgb()
            return ByteArrayOutputStream().also { writePng(it, argb) }.toByteArray()
        }

        private const val MAX_BATCH_BYTES = 64L * 1024 * 1024
        private const val MAX_PAT_BYTES = 4096 * 4096 * 4 + 65536
        private const val MAX_PNG_BYTES = IMPORT_PATTERN_EDGE * IMPORT_PATTERN_EDGE * 5
        private const val DIGEST_LENGTH = 64
        private const val WINDOWS_RESERVED = ":*?\"<>|"
        private val escapedByte = Regex("%([0-9a-f]{2})")
        private val stored = Regex("""([a-f0-9]{$DIGEST_LENGTH})([_~])([^/\\\p{Cc}]{1,144})\.(png|gih)""")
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
