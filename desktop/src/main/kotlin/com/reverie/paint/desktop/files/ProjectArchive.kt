// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.DocumentInfo
import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.JdkProjectXml
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.MAX_MANIFEST_BYTES
import com.reverie.paint.document.ProjectArchiveCodec
import com.reverie.paint.document.ProjectFormatException
import com.reverie.paint.document.ProjectIssue
import com.reverie.paint.document.RasterDocument
import com.reverie.paint.document.RasterFormat
import com.reverie.paint.document.RasterLayer
import com.reverie.paint.document.RasterLimits
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.document.RasterProject
import com.reverie.paint.document.canUseRevpBackground
import com.reverie.paint.document.oraMaskPath
import com.reverie.paint.document.readEntry
import com.reverie.paint.document.readPsd
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.stream.ImageInputStream
import javax.imageio.stream.MemoryCacheImageInputStream

// Only compile-time constants here. Checking image bounds must not initialize the painting engine.
internal val archiveCodec = ProjectArchiveCodec(
    RasterLimits(Core.MAX_SIDE, Core.MAX_PIXELS, Core.MAX_LAYERS, Core.MAX_TOTAL_PIXELS, Core.MAX_NAME_LENGTH),
    JdkProjectXml,
)

internal data class OpenedDocument(val writable: Boolean, val metadata: RasterMetadata)

/** Close the source before replacing the document, so any I/O failure leaves the engine untouched. */
internal fun importProject(file: File, format: RasterFormat): OpenedDocument {
    val (document, pixels, result) = archiveCodec.open(file).use { zip ->
        val project = archiveCodec.readManifest(zip, format)
        supported(project.document.layers.all { it.blendMode in Core.BLEND_MODES })
        val target = Array(project.document.layers.size) { IntArray(0) }
        val masks = arrayOfNulls<IntArray>(target.size)
        val editable = LayerReader(zip, format, project).read(target, masks)
        Triple(project.document, target to masks, OpenedDocument(editable, project.metadata))
    }
    installDocument(document, pixels.first, pixels.second)
    if (result.metadata.pigmentMixing == true) transfer(Core.setPigmentMixing(true))
    return result
}

internal fun importPsd(file: File): Int? {
    val raster = try {
        val limits = archiveCodec.limits.copy(blendModes = Core.BLEND_MODES.toSet())
        readPsd(file, limits) { checkCanvas(it.width, it.height, it.layers.size) }
    } catch (cause: ProjectFormatException) {
        if (cause.issue == ProjectIssue.FEATURES) fail(FileError.PSD_FEATURES, cause)
        throw cause
    }
    installDocument(raster.document, raster.pixels)
    return raster.dpi
}

private fun installDocument(
    document: RasterDocument, pixels: Array<IntArray>, masks: Array<IntArray?>? = null,
) {
    val layers = document.layers.map {
        LayerInfo(0, it.name, it.visible, it.opacity, it.locked, it.blendMode, it.alphaLocked, it.node)
    }
    transfer(Core.replaceDocument(document.width, document.height, layers, pixels, document.active, masks))
}

internal fun checkTarget(file: File, format: RasterFormat): RasterMetadata = archiveCodec.open(file).use { zip ->
    val project = archiveCodec.readManifest(zip, format)
    if (!project.editable || project.document.layers.any { it.blendMode !in Core.BLEND_MODES } ||
        !LayerReader(zip, format, project).read(null)
    ) fail(FileError.SAVE_COPY)
    project.metadata
}

private class LayerReader(private val zip: ZipFile, format: RasterFormat, private val project: RasterProject) {
    private val width = project.document.width
    private val height = project.document.height
    private val revp = format == RasterFormat.REVP

    /** With no transfer target, verify that replacing an existing archive will not destroy unreadable data. */
    fun read(target: Array<IntArray>?, masks: Array<IntArray?>? = null): Boolean {
        checkCanvas(width, height, project.document.planeCount)
        var writable = project.editable
        if (project.syntheticPaper) {
            layerInput(RasterFormat.REVP.layerPath(0)).use {
                writable = it.checkPng(width, height, reservedPaper = true) && writable
                supported(decodeLayer(it, 0, 0).all { pixel -> pixel == -1 })
            }
        }
        val layers = project.document.layers
        val cloneSources = layers.mapNotNullTo(mutableSetOf()) { layer ->
            layer.node.argument.takeIf { layer.node.kind == LayerKind.Clone }
        }
        // A clone can appear before its source. Decode its source first and keep a reference
        // to the transfer pixels, including when validating an existing save destination.
        val originals = mutableMapOf<Int, IntArray>()
        for (index in cloneSources + layers.indices) {
            val layer = layers[index]
            val node = layer.node
            if (node.group) continue
            val source = project.sources[index]
            source.maskPath?.let { path ->
                layerInput(path).use { input ->
                    // A damaged or undersized mask must not hide part of a layer on import.
                    valid(input.checkPng(width, height))
                    val pixels = decodeLayer(input, 0, 0)
                    if (masks != null) masks[index] = pixels
                }
            }
            layerInput(source.path).use { input ->
                // Desktop-authored REVP files can use a real, locked white layer as Android paper.
                // Verify the declared background even when only checking an overwrite destination.
                val existingPaper = revp && index == 0 && project.editable && !project.syntheticPaper
                writable = input.checkPng(width, height, reservedPaper = existingPaper) && writable
                if (target == null && node.paint && !existingPaper && index !in cloneSources) {
                    if (!writable) return false
                    // Chunk CRCs alone cannot tell us whether IDAT contains a decodable zlib stream.
                    // Read every scanline from the same in-memory PNG but retain just one column.
                    withImageReader(input, png = true) { reader, w, _ ->
                        val params = reader.defaultReadParam.apply { setSourceSubsampling(w, 1, 0, 0) }
                        reader.read(0, params)
                    }
                } else {
                    val pixels = decodeLayer(input, source.x, source.y)
                    // A visible REVP background also enables a white projection in ReverieCore.
                    if (existingPaper) {
                        supported(pixels.all { it == -1 })
                    } else if (revp && !project.syntheticPaper && index == 0 && layer.visible) {
                        supported(layer.opacity == 255 && pixels.all { it ushr 24 == 255 })
                    }
                    // Reject conflicting PNGs before installing or overwriting a project. The
                    // engine regenerates non-pixel layers exclusively from their node data.
                    when (node.kind) {
                        LayerKind.Paint -> {
                            if (index in cloneSources) originals[index] = pixels
                            if (target != null) target[index] = pixels
                        }
                        // A filter has no paint pixels. Its source is the live lower stack.
                        LayerKind.Adjustment -> valid(pixels.all { it == 0 })
                        LayerKind.Fill -> valid(pixels.all { it == node.argument })
                        LayerKind.Clone -> valid(pixels.contentEquals(originals[node.argument]))
                        LayerKind.Group -> Unit
                    }
                }
            }
        }
        return writable
    }

    private fun layerInput(name: String): ImageInputStream {
        val png = zip.readEntry(name, width * height * 5 + MAX_MANIFEST_BYTES)
        return MemoryCacheImageInputStream(ByteArrayInputStream(png))
    }

    private fun decodeLayer(input: ImageInputStream, x: Int, y: Int): IntArray {
        val image = readImage(input, true, width - x, height - y)
        // makeSnapshotLayerJob writes a 1x1 transparent PNG for an empty Android layer.
        if (revp && (image.width != width || image.height != height)) {
            valid(image.width == 1 && image.height == 1 && image.getRGB(0, 0) ushr 24 == 0)
        }
        return image.getRGB(0, 0, image.width, image.height, IntArray(width * height), y * width + x, width)
    }
}

internal fun writeProject(
    zip: ZipOutputStream, format: RasterFormat, info: DocumentInfo, metadata: RasterMetadata,
) {
    val layers = info.layers.map {
        RasterLayer(it.name, it.visible, it.opacity, it.locked, it.blendMode, it.alphaLocked, it.node)
    }
    val document = RasterDocument(info.width, info.height, layers, info.active)
    val image = BufferedImage(info.width, info.height, BufferedImage.TYPE_INT_ARGB)
    val argb = (image.raster.dataBuffer as DataBufferInt).data
    val revp = format == RasterFormat.REVP
    val existingPaper = if (revp && document.canUseRevpBackground()) {
        transfer(Core.readLayer(0, argb))
        argb.all { it == -1 }
    } else false
    archiveCodec.writeManifest(zip, format, document, metadata, useExistingPaper = existingPaper)
    // PNGs are already compressed. Reuse one transfer buffer for all layers.
    zip.setLevel(Deflater.NO_COMPRESSION)
    val offset = if (revp && !existingPaper) 1 else 0
    if (offset != 0) {
        argb.fill(-1)
        zip.png(format.layerPath(0), image)
    }
    for (index in info.layers.indices) {
        if (info.layers[index].node.group) continue
        if (index != 0 || !existingPaper) transfer(Core.readLayer(index, argb))
        zip.png(format.layerPath(index + offset), image)
        if (info.layers[index].node.hasMask) {
            transfer(Core.readLayer(index, argb, mask = true))
            zip.png(oraMaskPath(index), image)
        }
    }
    transfer(Core.render(argb))
    zip.png(format.preview, image)
    zip.png(format.thumbnail, image.thumbnail(if (revp) 400 else 256))
}

private fun ZipOutputStream.png(name: String, image: BufferedImage) {
    putNextEntry(ZipEntry(name))
    writePng(this, image)
    closeEntry()
}
