// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.document.MAX_REVP_TREE_BYTES
import com.reverie.paint.document.RasterFormat
import com.reverie.paint.document.RevpManifest
import com.reverie.paint.document.openKra
import com.reverie.paint.document.readEntry
import com.reverie.paint.document.readKraManifest
import com.reverie.paint.studio.home.ArtworkAnimation
import com.reverie.paint.studio.home.artworkAnimation
import java.io.DataInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.concurrent.CancellationException
import java.util.zip.ZipFile
import javax.imageio.stream.FileImageInputStream
import javax.imageio.stream.ImageInputStream
import javax.imageio.stream.MemoryCacheImageInputStream

internal data class RecentPreview(
    val image: ImageBitmap?, val width: Int, val height: Int, val layers: Int?,
    val seconds: Long = 0, val strokes: Int = 0, val dpi: Int? = null, val created: Long = 0,
    val animation: ArtworkAnimation? = null,
)

private const val PREVIEW_EDGE = 384
private const val EMBEDDED_EDGE = 2048
private const val EMBEDDED_BYTES = 4 * 1024 * 1024
internal const val RASTER_BYTES = 80L * 1024 * 1024

/** A rotated checkpoint must not supply the image for an older history row. */
internal fun readRecoveryPreview(version: FileVersion): RecentPreview? = previewOrNull {
    fun verify() {
        valid(Files.isDirectory(version.path.parent, NOFOLLOW_LINKS) && Files.isRegularFile(version.path, NOFOLLOW_LINKS))
        version.checkCurrent()
    }
    verify()
    val preview = readRecentPreview(version.path.toFile())
    verify()
    preview
}

/** Read on an I/O worker. Dimensions are those of the oriented document, never those of the thumbnail. */
internal fun readRecentPreview(file: File, metadataOnly: Boolean = false): RecentPreview? = previewOrNull {
    checkDocumentSize(file)
    val ext = file.extension.lowercase()
    when (ext) {
        "psd" -> psdDimensions(file)
        "kra" -> archiveCodec.openKra(file).use { zip ->
            val project = archiveCodec.readKraManifest(zip)
            val doc = project.document
            val image = if (metadataOnly) null else zip.preview("preview.png") ?: zip.preview("mergedimage.png")
            RecentPreview(image, doc.width, doc.height, doc.layers.size, dpi = project.metadata.dpi)
        }
        in DocumentFiles.imageExtensions -> {
            if (file.length() > RASTER_BYTES) return@previewOrNull null
            if (ext in DocumentFiles.imageIoExtensions) {
                FileImageInputStream(file).use { it.samplePreview(png = ext == "png", metadataOnly = metadataOnly) }
            } else {
                val flat = readFlatImage(file, if (metadataOnly) null else PREVIEW_EDGE)
                RecentPreview(flat.image?.toComposeImageBitmap(), flat.width, flat.height, 1, dpi = flat.dpi)
            }
        }
        else -> {
            val format = RasterFormat.entries.firstOrNull { it.extension == ext } ?: return@previewOrNull null
            val revp = format == RasterFormat.REVP
            (if (revp) archiveCodec.openRevp(file) else archiveCodec.open(file)).use { zip ->
                // Only visit the manifests and standard preview paths, never decode layer pixels.
                for (name in listOf("mimetype", "stack.xml", RevpManifest.ENTRY, "layers.xml")) {
                    val entry = zip.getEntry(name) ?: continue
                    val limit = if (name == "layers.xml") MAX_REVP_TREE_BYTES else EMBEDDED_BYTES
                    valid(entry.compressedSize in 1L..limit.toLong())
                }
                val contents = if (revp) archiveCodec.readRevpProject(zip) else null
                val project = contents?.project ?: archiveCodec.readManifest(zip, format)
                val document = project.document
                val image = if (metadataOnly) null else zip.preview(format.thumbnail) ?: zip.preview(format.preview)
                RecentPreview(
                    image, document.width, document.height, document.layers.size,
                    project.metadata.elapsedSeconds ?: 0, project.metadata.strokeCount ?: 0, project.metadata.dpi,
                    project.metadata.createdTime ?: 0L, contents?.timeline?.artworkAnimation(),
                )
            }
        }
    }
}

private fun ZipFile.preview(name: String): ImageBitmap? = previewOrNull {
    val entry = getEntry(name) ?: return@previewOrNull null
    if (entry.compressedSize !in 1L..EMBEDDED_BYTES.toLong()) return@previewOrNull null
    val png = readEntry(name, EMBEDDED_BYTES)
    MemoryCacheImageInputStream(png.inputStream()).use { it.samplePreview(png = true, embedded = true).image }
}

private fun ImageInputStream.samplePreview(
    png: Boolean, embedded: Boolean = false, metadataOnly: Boolean = false,
): RecentPreview {
    val orientation = checkRaster(png)
    val bound = if (embedded) EMBEDDED_EDGE else archiveCodec.limits.maxSide
    return withImageReader(this, png, bound, bound) { reader, w, h ->
        val swap = orientation >= 5
        val result = RecentPreview(null, if (swap) h else w, if (swap) w else h, 1)
        if (metadataOnly) return@withImageReader result
        // Subsample while decoding, then use bicubic filtering to reach the final size.
        val edge = PREVIEW_EDGE * 2
        val step = (maxOf(w, h) + edge - 1) / edge
        val params = reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) }
        val image = orientImage(reader.read(0, params).thumbnail(PREVIEW_EDGE), orientation)
        result.copy(image = image.toComposeImageBitmap())
    }
}

/** Inspect only the fixed RGB8 v1 header. Full layer and composite validation belongs to the importer. */
private fun psdDimensions(file: File): RecentPreview = DataInputStream(file.inputStream().buffered(32)).use { input ->
    valid(input.readInt() == 0x38425053 && input.readUnsignedShort() == 1) // 8BPS
    valid(input.readInt() == 0 && input.readUnsignedShort() == 0)
    valid(input.readUnsignedShort() in 3..4)
    val height = input.readInt()
    val width = input.readInt()
    valid(input.readUnsignedShort() == 8 && input.readUnsignedShort() == 3)
    valid(archiveCodec.limits.fits(width, height, 1))
    RecentPreview(null, width, height, null)
}

private inline fun <T> previewOrNull(read: () -> T): T? = try {
    if (Thread.currentThread().isInterrupted) null else read()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    // Missing, corrupt or unsupported files should not stop the rest of the recent list.
    null
}
