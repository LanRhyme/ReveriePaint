// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.ink.InkCodec
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Export a static Android v2 copy. [readLayer] fills [pixels] with the requested layer or transparency mask.
 * Readbacks belong to the host's serial document transaction. Only one full-size transfer buffer is needed.
 */
fun ProjectArchiveCodec.writeRevpTiles(
    zip: ZipOutputStream, document: RasterDocument, metadata: RasterMetadata, pixels: IntArray,
    readLayer: (index: Int, mask: Boolean) -> Unit, ink: (Int) -> ByteArray, selection: (String) -> ByteArray,
    patternPng: (Int) -> ByteArray,
) {
    limits.validate(document)
    limits.validateComps(document, metadata.layerComps)
    valid(metadata.view.collapsedGroups.all { document.layers.getOrNull(it)?.node?.group == true })
    valid(pixels.size == document.width * document.height)
    supported(document.layers.all { it.node.canExportInfiniteRevp && !it.isReference })
    // The Android reader ignores desktop host indices in the list of global selections.
    supported(document.selections.none { it.hostIndex != null })
    val first = document.layers.first()
    // The protected bottom device is empty. Promote only a verified, flat paper to its projection color.
    val paper = if (first.isBackground && first.node == LayerNode() && first.opacity == 255 &&
        first.blendMode == "normal"
    ) {
        readLayer(0, false)
        pixels.first().takeIf { color -> pixels.all { it == color } }
    } else null
    val existing = paper != null
    if (!existing && !limits.fitsDocument(
            document.width, document.height, document.planeCount + 1, document.selections.size,
        )
    ) fail(ProjectIssue.LIMIT)

    zip.writeMimeType(RasterFormat.REVP.mime)
    writeRevp(
        zip, document, metadata.withPanelDefaults(document), existing, emptySet(), patternPng,
        timeline = null, infinitePaper = paper ?: 0,
    )
    val writer = RevpTileWriter(zip, document.width, document.height)
    val rows = document.revpLayerIndices(existing)
    val masks = document.revpMaskIndices(existing)
    val paths = RevpPaths.Tiles
    writer.emptyPaper()
    var inkLeft = InkCodec.MAX_BYTES
    for ((index, layer) in document.layers.withIndex()) {
        if (index == 0 && existing) continue
        val row = rows[index]
        if (RasterFormat.REVP.hasLayerPixels(layer.node)) {
            readLayer(index, false)
            writer.layer(paths.layer(row), pixels)
        }
        if (layer.node.vector) {
            val bytes = ink(index)
            if (bytes.size > inkLeft) fail(ProjectIssue.LIMIT)
            valid(bytes.isNotEmpty())
            inkLeft -= bytes.size
            zip.putNextEntry(ZipEntry(revpInkPath(row)))
            zip.write(bytes)
            zip.closeEntry()
        }
        if (layer.node.hasMask) {
            readLayer(index, true)
            writer.mask(paths.layer(masks[index]), pixels, layer.node.maskDefaultBlack)
        }
    }
    for ((index, item) in document.selections.withIndex()) {
        val coverage = selection(item.id)
        valid(coverage.size == pixels.size && coverage.any { it != 0.toByte() })
        writer.selection(paths.selection(index), coverage)
    }
}

/** Port of ReverieCore's RevpSparse.h encoder. Hold the last full part until another non-empty tile appears. */
private class RevpTileWriter(
    private val zip: ZipOutputStream, private val width: Int, private val height: Int,
) {
    private val buffer = ByteBuffer.allocate(10 + REVP_TILES_PER_PART * (8 + REVP_TILE * REVP_TILE * 4))
        .order(ByteOrder.LITTLE_ENDIAN)

    init {
        zip.setLevel(Deflater.DEFAULT_COMPRESSION)
    }

    fun emptyPaper() {
        header(4, 0)
        flush(RevpPaths.Tiles.layer(0), 0, more = false)
    }

    fun layer(path: String, pixels: IntArray) = plane(path, 4, 0) { pixels[it] }

    fun mask(path: String, pixels: IntArray, black: Boolean) = plane(path, 1, if (black) 0 else 255) {
        val pixel = pixels[it]
        val gray = pixel and 255
        // ALPHA8 cannot represent a colored or partially transparent mask device.
        supported(pixel == (0xff000000.toInt() or (gray * 0x010101)))
        gray
    }

    fun selection(path: String, coverage: ByteArray) = plane(path, 1, 0) { coverage[it].toInt() and 255 }

    private fun header(bytes: Int, default: Int) {
        buffer.clear()
        buffer.putInt(RVT1).put(bytes.toByte()).put(0)
        if (bytes == 1) buffer.put(default.toByte()) else buffer.putInt(default)
    }

    private fun flush(path: String, part: Int, more: Boolean) {
        buffer.put(5, if (more) 1 else 0)
        zip.putNextEntry(ZipEntry(if (part == 0) path else "$path.$part"))
        zip.write(buffer.array(), 0, buffer.position())
        zip.closeEntry()
    }

    private inline fun plane(path: String, bytes: Int, default: Int, value: (Int) -> Int) {
        var part = 0
        var count = 0
        header(bytes, default)
        for (y in 0 until height step REVP_TILE) for (x in 0 until width step REVP_TILE) {
            val rows = minOf(height - y, REVP_TILE)
            val cols = minOf(width - x, REVP_TILE)
            var empty = true
            scan@ for (dy in 0 until rows) {
                val offset = (y + dy) * width + x
                for (dx in 0 until cols) if (value(offset + dx) != default) {
                    empty = false
                    break@scan
                }
            }
            if (empty) continue
            if (count == REVP_TILES_PER_PART) {
                if (part + 1 >= REVP_TILE_MAX_PARTS) fail(ProjectIssue.LIMIT)
                flush(path, part++, more = true)
                header(bytes, default)
                count = 0
            }
            buffer.putInt(x).putInt(y)
            for (dy in 0 until REVP_TILE) {
                val offset = (y + dy) * width + x
                for (dx in 0 until REVP_TILE) {
                    val sample = if (dy < rows && dx < cols) value(offset + dx) else default
                    if (bytes == 1) buffer.put(sample.toByte()) else buffer.putInt(sample)
                }
            }
            count++
        }
        flush(path, part, more = false)
    }
}
