// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/** Physical rows include paper, groups and attached masks, even when a group has no stream. */
internal enum class RevpPaths {
    Png, Tiles;

    private fun path(png: String) = if (this == Png) png else png.removeSuffix(".png") + ".tiles"
    fun layer(index: Int) = path(RasterFormat.REVP.layerPath(index))
    fun selection(index: Int) = path(selectionPath(index))
}

// Keep in sync with app/src/main/cpp/RevpSparse.h. Native pixels are straight BGRA8 or raw coverage.
internal const val REVP_TILE = 64
internal const val REVP_TILES_PER_PART = 64
internal const val REVP_TILE_MAX_PARTS = 4096
private const val COORD_LIMIT = 1 shl 24
internal const val RVT1 = 0x31545652

/** A directory walk must never inflate raster data. Check the actual chain again while streaming it. */
internal class RevpTileStream(val path: String, val coverage: Boolean) {
    private val bpp = if (coverage) 1 else 4
    private val header = 6 + bpp
    private val stride = 8 + REVP_TILE * REVP_TILE * bpp
    private val capacity = header + REVP_TILES_PER_PART * stride

    private fun name(part: Int) = if (part == 0) path else "$path.$part"

    fun continuations(zip: ZipFile, limit: Long, parts: MutableSet<String>) {
        var count = 0L
        var part = 0
        while (true) {
            val name = name(part)
            val entry = zip.getEntry(name) ?: if (part > 0) return else fail(ProjectIssue.DAMAGED)
            if (part >= REVP_TILE_MAX_PARTS || entry.size > capacity) fail(ProjectIssue.LIMIT)
            val bytes = entry.size - header
            valid(bytes >= 0 && bytes % stride == 0L)
            if (part > 0) valid(bytes != 0L && parts.add(name))
            count += bytes / stride
            if (count > limit) fail(ProjectIssue.LIMIT)
            if (entry.size < capacity) return
            part++
        }
    }

    /** Reuse one tile buffer per plane. Consumers must not retain the sample array between callbacks. */
    fun read(
        zip: ZipFile, checkActive: () -> Unit, onDefault: (Int) -> Unit,
        tile: (x: Int, y: Int, samples: IntArray) -> Unit,
    ) {
        val samples = IntArray(REVP_TILE * REVP_TILE)
        var default = 0
        for (part in 0 until REVP_TILE_MAX_PARTS) {
            checkActive()
            val bytes = zip.readEntry(name(part), capacity)
            valid(bytes.size >= header && (bytes.size - header) % stride == 0)
            val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            valid(input.int == RVT1 && input.get().toInt() == bpp)
            val next = input.get().toInt()
            valid(next == 0 || next == 1 && bytes.size == capacity)
            valid((next == 1) == (zip.getEntry(name(part + 1)) != null))
            val value = if (coverage) input.get().toInt() and 255 else input.int
            if (part == 0) {
                default = value
                onDefault(default)
            } else valid(value == default && input.hasRemaining())
            while (input.hasRemaining()) {
                val x = input.int
                val y = input.int
                valid(x in -COORD_LIMIT until COORD_LIMIT && y in -COORD_LIMIT until COORD_LIMIT)
                if (coverage) {
                    for (i in samples.indices) samples[i] = input.get().toInt() and 255
                } else {
                    input.asIntBuffer().get(samples)
                    input.position(input.position() + stride - 8)
                }
                tile(x, y, samples)
            }
            if (next == 0) return
        }
        fail(ProjectIssue.LIMIT)
    }
}
