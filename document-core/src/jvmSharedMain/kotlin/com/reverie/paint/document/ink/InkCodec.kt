// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

data class InkCounts(val strokes: Int, val points: Int, val patches: Int, val patchPixels: Int)

/** VectorInkCodec.cpp uses big-endian QDataStream with SinglePrecision floats. */
object InkCodec {
    const val MAX_BYTES = 128 * 1024 * 1024
    const val MAX_STROKES = 65_536
    const val MAX_POINTS = 1_000_000
    const val MAX_PATCHES = 262_144
    const val TILE_SIDE = 128
    // VectorInkRegion.cpp caps tile work at MaxBytes / (TileSide * TileSide).
    const val MAX_PATCH_PIXELS = 128 * 1024 * 1024
    internal const val BRUSH_BYTES = 12
    private const val MAX_PRESET = 16 * 1024 * 1024
    private const val MAX_COORD = 1_000_000
    private const val TILE_BYTES = TILE_SIDE * TILE_SIDE * 4
    private const val PATCH_HEADER = 16
    private const val POINT_BYTES = 36
    private const val EMPTY_HEADER = 16

    fun validate(bytes: ByteArray) {
        inspect(bytes)
    }

    /** Returns this layer's expanded pixel count for a caller enforcing a whole-document budget. */
    fun validate(bytes: ByteArray, remainingPatchPixels: Int): Int =
        inspect(bytes, remainingPatchPixels).patchPixels

    fun inspect(bytes: ByteArray, remainingPatchPixels: Int = MAX_PATCH_PIXELS): InkCounts {
        val budget = Budget(remainingPatchPixels)
        read(bytes, budget, Mode.VERIFY)
        return budget.counts()
    }

    fun decode(bytes: ByteArray): InkDrawing = checkNotNull(read(bytes, Budget(), Mode.DECODE))

    private class Budget(limit: Int = MAX_PATCH_PIXELS) {
        private val maxPixels = minOf(MAX_PATCH_PIXELS, limit)
        var strokes = 0
            private set
        var points = 0
            private set
        var patches = 0
            private set
        private var pixels = 0

        init {
            require(limit >= 0)
        }

        fun counts() = InkCounts(strokes, points, patches, pixels)

        fun strokeCount(count: Int) {
            require(count in 0..(MAX_STROKES - strokes))
            strokes += count
        }

        fun pointCount(count: Int) {
            require(count in 1..(MAX_POINTS - points))
            points += count
        }

        fun patchCount(count: Int) {
            require(count in 0..(MAX_PATCHES - patches))
            patches += count
        }

        fun tile(width: Int, height: Int) {
            require(width * height <= maxPixels - pixels)
            pixels += width * height
        }
    }

    internal fun checkRect(x: Int, y: Int, width: Int, height: Int) {
        require(x in -MAX_COORD..MAX_COORD && y in -MAX_COORD..MAX_COORD)
        require(width in 1..TILE_SIDE && height in 1..TILE_SIDE)
    }

    internal fun checkPoint(p: InkPoint, brushCount: Int) = checkPoint(
        p.x, p.y, p.width, p.pressure, p.tiltX, p.tiltY, p.rotation, p.elapsedMs, p.brushId, brushCount,
    )

    private fun checkPoint(
        x: Float, y: Float, width: Float, pressure: Float, tiltX: Float, tiltY: Float,
        rotation: Float, elapsedMs: Float, brushId: Int, brushCount: Int,
    ) {
        require(abs(x) <= MAX_COORD && abs(y) <= MAX_COORD && width in .1f..2048f)
        require(pressure in 0f..1f && abs(tiltX) <= 90f && abs(tiltY) <= 90f && abs(rotation) <= 360f)
        require(elapsedMs >= 0f && elapsedMs.isFinite() && brushId in 0..brushCount)
    }

    private fun ByteBuffer.blobLength(limit: Int): Int {
        val length = int
        require(length in 0..minOf(limit, remaining()))
        return length
    }

    /** Preset indices are zero-based. Point-to-brush indices start at one. */
    private fun ByteBuffer.palette(): Int {
        val presets = int
        require(presets in 0..MAX_POINTS && presets <= remaining() / 4)
        repeat(presets) {
            val length = blobLength(MAX_PRESET)
            position(position() + length)
        }
        val brushes = int
        require(brushes in 0..MAX_POINTS && brushes <= remaining() / BRUSH_BYTES)
        repeat(brushes) {
            require(int in 0 until presets)
            int // Opaque unsigned seed, retained bit-for-bit in the palette.
            require(float in .1f..2048f)
        }
        return brushes
    }

    private enum class Mode { VERIFY, DECODE, COPY_BASE, COPY_APPEND }

    private fun read(bytes: ByteArray, budget: Budget, mode: Mode): InkDrawing? = try {
        require(bytes.size in 8..MAX_BYTES)
        val keep = mode == Mode.DECODE
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val version = input.int
        require(version == 1 || version == 2)
        val modern = version == 2
        val count = input.int
        budget.strokeCount(count)
        val brushes = if (modern) input.palette() else 0
        val tableEnd = input.position()
        if (mode == Mode.COPY_APPEND) require(modern && count > 0 && tableEnd == EMPTY_HEADER)
        val stride = if (modern) POINT_BYTES else 12
        require(count <= input.remaining() / (if (modern) 12 + stride else 8 + stride))
        val strokes = if (keep) ArrayList<InkStroke>(count) else null
        // One offset per compressed tile, at most 1 MiB. Check the entire expansion budget before inflating.
        val offsets = if (modern && (keep || mode == Mode.VERIFY)) {
            IntArray(minOf(MAX_PATCHES, input.remaining() / PATCH_HEADER))
        } else null
        repeat(count) {
            val color = input.int
            val n = input.int
            budget.pointCount(n)
            require(n <= input.remaining() / stride)
            val points = if (keep) ArrayList<InkPoint>(n) else null
            repeat(n) {
                val x = input.float
                val y = input.float
                val width = input.float
                val pressure = if (modern) input.float else 1f
                val tiltX = if (modern) input.float else 0f
                val tiltY = if (modern) input.float else 0f
                val rotation = if (modern) input.float else 0f
                val elapsed = if (modern) input.float else 0f
                val brushId = if (modern) input.int else 0
                checkPoint(x, y, width, pressure, tiltX, tiltY, rotation, elapsed, brushId, brushes)
                points?.add(InkPoint(x, y, width, pressure, tiltX, tiltY, rotation, elapsed, brushId))
            }
            val patchCount = if (modern) input.int else 0
            val base = budget.patches
            budget.patchCount(patchCount)
            require(patchCount <= input.remaining() / PATCH_HEADER)
            val patches = if (keep && patchCount != 0) ArrayList<InkPatch>(patchCount) else null
            repeat(patchCount) { index ->
                val x = input.int
                val y = input.int
                offsets?.set(base + index, input.position())
                val width = input.short.toInt()
                val height = input.short.toInt()
                checkRect(x, y, width, height)
                budget.tile(width, height)
                val size = input.blobLength(TILE_BYTES + 128)
                require(size > 0)
                val start = input.position()
                patches?.add(InkPatch(x, y, width, height, bytes.copyOfRange(start, start + size)))
                input.position(start + size)
            }
            strokes?.add(InkStroke(color, checkNotNull(points), patches.orEmpty()))
        }
        require(!input.hasRemaining())
        if (offsets != null && budget.patches > 0) {
            InkInflater(TILE_BYTES).use { inflater ->
                repeat(budget.patches) { i ->
                    input.position(offsets[i])
                    val expected = input.short.toInt() * input.short.toInt() * 4
                    val size = input.int
                    inflater.unpack(bytes, input.position(), size, expected)
                }
            }
        }
        when {
            strokes == null -> null
            modern -> InkDrawing(strokes, bytes.copyOfRange(8, tableEnd), brushes)
            else -> InkDrawing(strokes)
        }
    } catch (e: BufferUnderflowException) {
        throw IllegalArgumentException("Truncated vector ink", e)
    }

    /**
     * Join immutable blocks produced by [encode] or already verified by [inspect]. Only the base may define
     * brushes. Each append is one gesture, possibly split into several strokes by a selection.
     * Recheck the structure and combined limits, but never re-inflate unchanged tiles during a save.
     * A single block is returned by reference and must remain immutable.
     */
    fun concatenateValidated(parts: Array<ByteArray>): ByteArray {
        if (parts.isEmpty()) return encode(InkDrawing())
        require(parts.size <= MAX_STROKES + 1)
        val budget = Budget()
        val base = parts.first()
        read(base, budget, Mode.COPY_BASE)
        if (parts.size == 1) return base
        val legacy = ByteBuffer.wrap(base).int == 1
        var size = if (legacy) {
            EMPTY_HEADER + 12L * budget.strokes + POINT_BYTES * budget.points
        } else base.size.toLong()
        for (i in 1 until parts.size) {
            size += parts[i].size - EMPTY_HEADER
            require(size <= MAX_BYTES)
            read(parts[i], budget, Mode.COPY_APPEND)
        }
        val out = ByteBuffer.allocate(size.toInt()).order(ByteOrder.BIG_ENDIAN)
        if (legacy) out.upgradeLegacy(base) else out.put(base)
        out.putInt(4, budget.strokes)
        for (i in 1 until parts.size) out.put(parts[i], EMPTY_HEADER, parts[i].size - EMPTY_HEADER)
        return out.array()
    }

    /** Stream v1 directly into the final buffer. Its points have full pressure and no brush or tilt. */
    private fun ByteBuffer.upgradeLegacy(bytes: ByteArray) {
        val input = ByteBuffer.wrap(bytes, 4, bytes.size - 4).order(ByteOrder.BIG_ENDIAN)
        val count = input.int
        putInt(2).putInt(count).putLong(0L)
        repeat(count) {
            putInt(input.int)
            val points = input.int
            putInt(points)
            repeat(points) {
                putFloat(input.float).putFloat(input.float).putFloat(input.float).putFloat(1f)
                putFloat(0f).putFloat(0f).putFloat(0f).putFloat(0f).putInt(0)
            }
            putInt(0)
        }
    }

    /** Budget the complete v2 output without allocating the encoded buffer. */
    internal fun encodedSize(drawing: InkDrawing): Int {
        val budget = Budget()
        budget.strokeCount(drawing.strokes.size)
        var size = 8L + drawing.paletteSize
        for (stroke in drawing.strokes) {
            budget.pointCount(stroke.points.size)
            budget.patchCount(stroke.patches.size)
            size += 12L + POINT_BYTES * stroke.points.size
            for (p in stroke.points) checkPoint(p, drawing.brushCount)
            for (tile in stroke.patches) {
                budget.tile(tile.width, tile.height)
                size += PATCH_HEADER + tile.compressedSize
            }
            require(size <= MAX_BYTES)
        }
        return size.toInt()
    }

    /** Copy the existing tables and zlib streams verbatim. */
    fun encode(drawing: InkDrawing): ByteArray {
        val out = ByteBuffer.allocate(encodedSize(drawing)).order(ByteOrder.BIG_ENDIAN)
        out.putInt(2).putInt(drawing.strokes.size)
        drawing.writePalette(out)
        for (stroke in drawing.strokes) {
            out.putInt(stroke.color).putInt(stroke.points.size)
            for (p in stroke.points) {
                out.putFloat(p.x).putFloat(p.y).putFloat(p.width).putFloat(p.pressure)
                out.putFloat(p.tiltX).putFloat(p.tiltY).putFloat(p.rotation).putFloat(p.elapsedMs).putInt(p.brushId)
            }
            out.putInt(stroke.patches.size)
            for (tile in stroke.patches) tile.write(out)
        }
        return out.array()
    }
}
