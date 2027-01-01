// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * Common sample decoding. Android can recover short or mislabeled PackBits rows. Both desktop
 * paths require complete records. Mask-only imports never evaluate descriptors or patterns.
 */
class AbrSampleReader private constructor(
    private val source: AbrSampleInput,
    private val strict: Boolean,
    private val maxTips: Int = MAX_TIPS,
) {
    constructor(source: AbrSampleInput) : this(source, false)

    class Sample(
        val uuid: String,
        val index: Int,
        val width: Int,
        val height: Int,
        val depth: Int,
        val data: ByteArray,
        val name: String,
        val spacing: Double,
    )

    private var tipCount = 0
    private var totalPixels = 0L

    fun readLegacy(version: Int, basePackName: String, emit: (Sample) -> Unit) =
        scanLegacy(version, basePackName) { it.decode(emit) }

    private fun scanLegacy(version: Int, basePackName: String, accept: (Record) -> Boolean) {
        val count = source.u16(2L)
        var cursor = 4L
        for (index in 1..count) {
            if (strict) valid(cursor + 6 <= source.size)
            if (cursor + 6 > source.size) break
            val type = source.i16(cursor).toInt()
            val size = source.i32(cursor + 2)
            val next = cursor + 6 + size
            if (strict) {
                supported(type == 1 || type == 2)
                valid(size > 0 && next <= source.size)
            }
            if (size < 0) break
            val end = minOf(next, source.size)
            cursor += 6
            if (type == 2) {
                if (strict) valid(cursor + 6 <= next)
                if (cursor + 6 > end) {
                    cursor = next
                    continue
                }
                val percent = source.i16(cursor + 4).toInt()
                val spacing = if (percent > 0) (percent / 100.0).coerceIn(0.01, 5.0) else 0.25
                cursor += 6
                val fallback = "$basePackName $index"
                var name = fallback
                if (version == 2) {
                    if (strict) valid(cursor + 4 <= next)
                    if (cursor + 4 <= end) {
                        val length = source.i32(cursor)
                        cursor += 4
                        if (strict) valid(length in 0..4096 && cursor + length * 2L <= next)
                        if (length in 1..4096 && cursor + length * 2L <= end) {
                            val decoded = if (strict) {
                                val bytes = ByteBuffer.wrap(source.sliceBytes(cursor, length * 2))
                                try {
                                    Charsets.UTF_16BE.newDecoder().decode(bytes).toString()
                                } catch (_: CharacterCodingException) {
                                    fail(ProjectIssue.DAMAGED)
                                }
                            } else source.readString(cursor, length * 2, Charsets.UTF_16BE)
                            name = decoded.trimEnd('\u0000')
                            cursor += length * 2L
                        }
                    }
                }
                // Antialias flag and short bounds precede the 32-bit bounds.
                val start = cursor + 9
                val uuid = "v${version}_tip_$index"
                if (strict) valid(start + 19 <= next)
                if (start + 19 <= end) {
                    sample(start, end, uuid, index, name.ifBlank { fallback }, spacing, accept)
                }
            }
            cursor = next
        }
        if (strict) valid(cursor == source.size)
    }

    fun readSection(start: Long, end: Long, subversion: Int, emit: (Sample) -> Unit) =
        scanSection(start, end, subversion, null) { it.decode(emit) }

    private fun scanSection(
        start: Long, end: Long, subversion: Int, packName: String?, accept: (Record) -> Boolean,
    ) {
        val presets = packName != null
        val skip = if (subversion == 1) 47 else 301
        var cursor = start
        // Whole-preset importers bind streamed samples by ID and index across all samp sections.
        // Keep section-local numbering for the independent mask-only reader.
        var index = if (strict && !presets) 1 else tipCount + 1
        while (cursor + 4 < end) {
            val length = source.u32(cursor)
            val data = cursor + 4
            val next = data + ((length + 3L) and -4L)
            val bounds = data + skip
            val entryEnd = data + length
            if (strict) valid(entryEnd <= end && bounds + 19 <= entryEnd)
            val uuidLength = source.u8(data)
            if (strict) valid(uuidLength < skip)
            val limit = minOf(entryEnd, end)
            val uuid = if (uuidLength > 0 && data + 1 + uuidLength <= limit) {
                source.readString(data + 1, uuidLength, Charsets.US_ASCII)
            } else if (presets) "" else "tip_$index"
            if (presets && uuidLength > 0) valid(uuid.isNotBlank() && uuid.all { it.code in 32..126 })
            // The decoder may recover damaged rows, but padding and following records are never pixels.
            if (bounds + 19 <= limit) {
                val name = if (presets && uuid.isEmpty()) "$packName $index" else ""
                if (sample(bounds, limit, uuid, index, name, 0.25, accept)) index++
            }
            // The last record of a section need not include its alignment padding.
            cursor = minOf(next, end)
        }
        if (strict) valid(cursor == end)
    }

    private fun sample(
        bounds: Long,
        limit: Long,
        uuid: String,
        index: Int,
        name: String,
        spacing: Double,
        accept: (Record) -> Boolean,
    ): Boolean {
        val top = source.i32(bounds)
        val left = source.i32(bounds + 4)
        val bottom = source.i32(bounds + 8)
        val right = source.i32(bounds + 12)
        val depth = source.i16(bounds + 16).toInt()
        val compression = source.u8(bounds + 18)
        val w = right - left
        val h = bottom - top
        if (strict) {
            valid(right > left && bottom > top)
            supported(depth == 8 || depth == 16)
            supported(compression == 0 || compression == 1)
            if (tipCount >= maxTips || !plausibleTipDimensions(w, h) || w.toLong() * h > MAX_SAMPLE_PIXELS) {
                fail(ProjectIssue.LIMIT)
            }
            // Bound the raw plane or the PackBits row table inside this record. Individual
            // runs are checked by the decoder only when this particular sample is requested.
            val bytes = if (compression == 1) h * 2L else w.toLong() * h * (depth / 8)
            valid(bytes <= limit - bounds - 19)
        }
        if (right <= left || bottom <= top || !plausibleTipDimensions(w, h)) return false
        if (depth != 8 && depth != 16 || compression !in 0..1) return false
        if (!accept(Record(uuid, index, w, h, depth, name, spacing, compression, bounds + 19, limit))) return false
        tipCount++
        return true
    }

    /** An offset into this open source. Only decoded records consume the batch's pixel budget. */
    internal inner class Record(
        val uuid: String, val index: Int, val width: Int, val height: Int, val depth: Int,
        val name: String, val spacing: Double, private val compression: Int,
        private val offset: Long, private val limit: Long,
    ) {
        val id = uuid.ifEmpty { "tip_$index" }
        val pixels = width.toLong() * height

        /** Android can skip a damaged sample without consuming its section index. */
        fun decode(emit: (Sample) -> Unit): Boolean {
            if (strict) {
                totalPixels += pixels
                if (totalPixels > MAX_TOTAL_PIXELS) fail(ProjectIssue.LIMIT)
            }
            val data = readDensity(source, offset, limit, width, height, depth, compression, strict)
                // Older packs can mark an 8-bit PackBits tip as 16-bit. Never apply this to patterns.
                ?: if (!strict && depth == 16 && compression == 1) {
                    decodePackBitsRaw(source, offset, limit, height, width)
                } else null
            if (strict) valid(data != null)
            if (data == null) return false
            emit(Sample(id, index, width, height, depth, data, name, spacing))
            return true
        }
    }

    private fun scanFile(
        basePackName: String, accept: (Record) -> Boolean, descriptor: ((Long, Long) -> Unit)? = null,
        patternSections: MutableList<LongRange>? = null,
    ) {
        valid(source.size >= 4)
        val version = source.u16(0)
        if (version == 1 || version == 2) {
            scanLegacy(version, basePackName, accept)
        } else {
            val subversion = source.u16(2)
            supported(version in 6..MAX_SUPPORTED_VERSION && subversion in 1..2)
            val packName = basePackName.takeIf { descriptor != null }
            var cursor = 4L
            var sections = 0
            while (cursor < source.size) {
                if (++sections > 4096) fail(ProjectIssue.LIMIT)
                valid(cursor + 12 <= source.size && source.readString(cursor, 4, Charsets.US_ASCII) == "8BIM")
                val key = source.readString(cursor + 4, 4, Charsets.US_ASCII)
                val length = source.u32(cursor + 8)
                val start = cursor + 12
                val end = start + length
                valid(end <= source.size)
                if (key == "samp") scanSection(start, end, subversion, packName, accept)
                if (key == "desc") descriptor?.invoke(start, end)
                if (patternSections != null && AbrPatternReader.isSection(key)) patternSections.add(start until end)
                cursor = if ((length and 1L) == 1L && end < source.size) end + 1 else end
            }
        }
        // A descriptor can contain a purely computed collection without a single sampled mask.
        if (descriptor == null) supported(tipCount > 0)
    }

    companion object {
        const val MAX_SUPPORTED_VERSION = 10
        const val MAX_TIPS = 64
        private const val MAX_SAMPLE_PIXELS = 16L * 1024 * 1024
        internal const val MAX_TOTAL_PIXELS = 128L * 1024 * 1024

        internal fun scanPresets(
            source: AbrSampleInput, basePackName: String, maxTips: Int, visit: (Record) -> Unit,
            descriptor: (Long, Long) -> Unit,
            patternSections: MutableList<LongRange>? = null,
        ) = AbrSampleReader(source, strict = true, maxTips = maxTips).scanFile(
            basePackName, {
                visit(it)
                true
            }, descriptor, patternSections,
        )

        /** Buffers one tip at a time and leaves no mapped file behind on Windows. */
        fun readFile(file: File, basePackName: String, emit: (Sample) -> Unit) {
            file.inputStream().channel.use { channel ->
                val source = AbrSampleInput.paged(channel, channel.size())
                AbrSampleReader(source, strict = true).scanFile(basePackName, { it.decode(emit) })
            }
        }

        /**
         * Sanity check for tip bitmap dimensions.
         *
         * **A per-side limit alone is not enough**: `width * height * (depth / 8)` decides how big
         * a ByteArray gets allocated, and a corrupt or maliciously crafted ABR can declare
         * 16384x16384 — each side within bounds, yet a single 268MB allocation. On a device with a
         * 256MB per-app heap that is an instant crash, and because it is an `OutOfMemoryError`
         * (an `Error`, not an `Exception`) no caller-side try/catch can recover from it.
         *
         * The thresholds are deliberately loose so real tips are never rejected: the largest tip in
         * the biggest pack we measured (375 sampled tips) is 3480x3426 ≈ 11.9M pixels, and
         * Photoshop itself caps brushes at roughly 5000px. Per-side 8192 plus 64M total pixels
         * leaves more than a 5x margin over real-world data.
         */
        fun plausibleTipDimensions(w: Int, h: Int): Boolean =
            w in 1..MAX_TIP_SIDE && h in 1..MAX_TIP_SIDE &&
                w.toLong() * h.toLong() <= MAX_TIP_PIXELS

        private const val MAX_TIP_SIDE = 8192
        private const val MAX_TIP_PIXELS = 64L * 1024 * 1024

        /** Tips and patterns retain only the eight-bit plane and, at most, one sixteen-bit row. */
        internal fun readDensity(
            source: AbrSampleInput, offset: Long, limit: Long, width: Int, height: Int,
            depth: Int, compression: Int, strict: Boolean,
        ): ByteArray? {
            if (!plausibleTipDimensions(width, height) || depth != 8 && depth != 16) return null
            val rowBytes = width * (depth / 8)
            if (compression == 1) {
                return unpackRows(
                    source, offset, limit, height, rowBytes, requireFullLines = strict || depth == 16,
                    strict = strict, convert16 = depth == 16,
                )
            }
            val size = rowBytes * height
            if (compression != 0 || offset < 0 || offset > minOf(limit, source.size) - size) return null
            if (depth == 8) return source.sliceBytes(offset, size)

            val result = ByteArray(width * height)
            val row = ByteArray(rowBytes)
            for (y in 0 until height) {
                source.copyTo(offset + y * rowBytes, row)
                convertRow(row, result, y * width)
            }
            return result
        }

        fun be16DensityTo8(raw: ByteArray): ByteArray =
            ByteArray(raw.size / 2).also { convertRow(raw, it, 0) }

        // Photoshop 16-bit gray uses big-endian samples, with full density at 32768.
        private fun convertRow(raw: ByteArray, out: ByteArray, start: Int) {
            for (i in 0 until raw.size / 2) {
                val v = ((raw[2 * i].toInt() and 0xFF) shl 8) or (raw[2 * i + 1].toInt() and 0xFF)
                out[start + i] = ((v * 255 + 16384) / 32768).coerceAtMost(255).toByte()
            }
        }

        /**
         * PackBits 按行解压，每行解压目标 [bytesPerLine] 字节，输出 `height*bytesPerLine` 字节。
         * [requireFullLines]=false（8-bit 老路径）保持既有鲁棒行为：行声明越界即止、短行以 0 补齐；
         * =true（16-bit 校验）时任一行解压不满即判失败返回 null。
         */
        fun decodePackBitsRaw(
            source: AbrSampleInput,
            offset: Long,
            limit: Long,
            height: Int,
            bytesPerLine: Int,
            requireFullLines: Boolean = false,
            strict: Boolean = false,
        ): ByteArray? = unpackRows(source, offset, limit, height, bytesPerLine, requireFullLines, strict, false)

        private fun unpackRows(
            source: AbrSampleInput, offset: Long, limit: Long, height: Int, bytesPerLine: Int,
            requireFullLines: Boolean, strict: Boolean, convert16: Boolean,
        ): ByteArray? {
            if (height !in 1..MAX_TIP_SIDE || bytesPerLine !in 1..MAX_TIP_SIDE * 2) return null
            val safeLimit = minOf(limit, source.size)
            var cursor = offset
            if (cursor < 0L || cursor > safeLimit - height * 2L) return null

            val scanlineLengths = IntArray(height)
            for (i in 0 until height) {
                scanlineLengths[i] = source.u16(cursor)
                cursor += 2L
            }

            if (strict) {
                // Even a run of identical pixels needs two encoded bytes per 128 output bytes.
                val minLine = ((bytesPerLine + 127) / 128) * 2
                if (scanlineLengths.any { it < minLine } || scanlineLengths.sum() > safeLimit - cursor) return null
            }
            val width = if (convert16) bytesPerLine / 2 else bytesPerLine
            val result = ByteArray(height * width)
            val output = if (convert16) ByteArray(bytesPerLine) else result
            var linesComplete = 0
            for (h in 0 until height) {
                val lineLen = scanlineLengths[h].toLong()
                val lineEnd = cursor + lineLen
                if (lineEnd > safeLimit) break

                val lineStartOut = if (convert16) 0 else h * bytesPerLine
                val lineEndOut = lineStartOut + bytesPerLine
                var lineOutPos = lineStartOut

                while (cursor < lineEnd && lineOutPos < lineEndOut) {
                    val n = source.get(cursor++).toInt()
                    if (n in 0..127) {
                        val count = n + 1
                        val take = minOf(count.toLong(), lineEnd - cursor, (lineEndOut - lineOutPos).toLong()).toInt()
                        if (strict && take != count) return null
                        if (take > 0) {
                            source.copyTo(cursor, output, lineOutPos, take)
                            cursor += take.toLong()
                            lineOutPos += take
                        }
                    } else if (n in -127..-1) {
                        val count = -n + 1
                        if (strict && (cursor >= lineEnd || count > lineEndOut - lineOutPos)) return null
                        if (cursor < lineEnd) {
                            val byteVal = source.get(cursor++)
                            val take = minOf(count, lineEndOut - lineOutPos)
                            if (take > 0) {
                                java.util.Arrays.fill(output, lineOutPos, lineOutPos + take, byteVal)
                                lineOutPos += take
                            }
                        }
                    }
                    // n == -128 is nop
                }
                if (strict) {
                    while (cursor < lineEnd) if (source.get(cursor++).toInt() != -128) return null
                }
                cursor = lineEnd
                if (lineOutPos < lineEndOut && requireFullLines) return null
                if (convert16) convertRow(output, result, h * width)
                linesComplete++
            }
            if (requireFullLines && linesComplete < height) return null

            return result
        }
    }
}
