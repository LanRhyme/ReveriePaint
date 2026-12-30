// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

/** Exact pixel permutations. Canvas dimensions refer to the input, and no operation clips off-canvas ink. */
object InkTransforms {
    fun flip(source: InkDrawing, width: Int, height: Int, horizontal: Boolean): InkDrawing =
        flipInBounds(source, 0, 0, width, height, horizontal)

    /** Android flips a single layer around the occupied bounds of its projection. */
    fun flipInBounds(
        source: InkDrawing, left: Int, top: Int, width: Int, height: Int, horizontal: Boolean,
    ): InkDrawing {
        require(width > 0 && height > 0)
        val mapping = if (horizontal) Mapping(2L * left + width, 0L, reverseX = true)
        else Mapping(0L, 2L * top + height, reverseY = true)
        return mapping.apply(source)
    }

    fun rotate(source: InkDrawing, width: Int, height: Int, clockwise: Boolean): InkDrawing {
        require(width > 0 && height > 0)
        val mapping = if (clockwise) Mapping(height.toLong(), 0L, swap = true, reverseX = true)
        else Mapping(0L, width.toLong(), swap = true, reverseY = true)
        return mapping.apply(source)
    }

    fun translate(source: InkDrawing, dx: Int, dy: Int): InkDrawing =
        Mapping(dx.toLong(), dy.toLong()).apply(source)

    /** Exchange axes first, then reflect and translate the output coordinates. */
    private class Mapping(
        private val dx: Long, private val dy: Long,
        private val swap: Boolean = false,
        private val reverseX: Boolean = false,
        private val reverseY: Boolean = false,
    ) {
        private val translation = !swap && !reverseX && !reverseY

        fun apply(source: InkDrawing): InkDrawing {
            // Only compressed tile lengths can change. Leave room for every fixed record and for the palette.
            var remaining = InkCodec.MAX_BYTES - InkCodec.encodedSize(source)
            if (source.strokes.isEmpty() || translation && dx == 0L && dy == 0L) return source
            if (!translation) {
                for (line in source.strokes) for (tile in line.patches) remaining += tile.compressedSize
            }
            return source.withStrokes(source.strokes.map { line ->
                val points = line.points.map { point ->
                    mapPoint(point).also { InkCodec.checkPoint(it, source.brushCount) }
                }
                val tiles = if (line.patches.isEmpty()) emptyList() else line.patches.map { tile ->
                    val result = mapPatch(tile)
                    if (!translation) {
                        remaining -= result.compressedSize
                        require(remaining >= 0) { "Transformed ink exceeds the compressed byte limit" }
                    }
                    result
                }
                line.copy(points = points, patches = tiles)
            })
        }

        private fun mapPoint(point: InkPoint): InkPoint {
            val x = coordinate(if (swap) point.y else point.x, dx, reverseX)
            val y = coordinate(if (swap) point.x else point.y, dy, reverseY)
            // Stroke::mirror also reflects pen orientation. VectorInkRegion rotations retain sensor samples.
            if (swap || translation) return point.copy(x = x, y = y)
            val angle = (if (reverseX) 0f else 180f) - point.rotation
            return point.copy(
                x = x, y = y,
                tiltX = if (reverseX) -point.tiltX else point.tiltX,
                tiltY = if (reverseY) -point.tiltY else point.tiltY,
                rotation = Math.IEEEremainder(angle.toDouble(), 360.0).toFloat(),
            )
        }

        private fun coordinate(value: Float, offset: Long, reverse: Boolean): Float = when {
            reverse -> (offset - value.toDouble()).toFloat()
            offset == 0L -> value
            else -> (offset + value.toDouble()).toFloat()
        }

        private fun origin(value: Int, extent: Int, offset: Long, reverse: Boolean): Int {
            val start = if (reverse) offset - value - extent else offset + value
            require(start in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
            return start.toInt()
        }

        private fun mapPatch(tile: InkPatch): InkPatch {
            val width = if (swap) tile.height else tile.width
            val height = if (swap) tile.width else tile.height
            val x = origin(if (swap) tile.y else tile.x, width, dx, reverseX)
            val y = origin(if (swap) tile.x else tile.y, height, dy, reverseY)
            // A translation, or reflection across a one-pixel strip, leaves the byte order unchanged.
            val unchanged = when {
                translation -> true
                swap -> width == 1 && height == 1
                reverseX -> width == 1
                else -> height == 1
            }
            if (unchanged) return tile.withOrigin(x, y)
            InkCodec.checkRect(x, y, width, height)
            val input = tile.argb()
            val output = IntArray(input.size)
            // Moving one input pixel right or down changes one output coordinate by exactly one.
            val across = if (reverseX) -1 else 1
            val down = if (reverseY) -width else width
            val step = if (swap) down else across
            val stride = if (swap) across else down
            var row = (if (reverseX) width - 1 else 0) + (if (reverseY) (height - 1) * width else 0)
            var i = 0
            repeat(tile.height) {
                var dest = row
                repeat(tile.width) {
                    output[dest] = input[i++]
                    dest += step
                }
                row += stride
            }
            if (width == tile.width && output.contentEquals(input)) return tile.withOrigin(x, y)
            return InkPatch.fromArgb(x, y, width, height, output)
        }
    }
}
