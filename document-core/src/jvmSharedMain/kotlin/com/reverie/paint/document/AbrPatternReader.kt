// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.AbrSampleReader.Companion.be16DensityTo8
import com.reverie.paint.document.AbrSampleReader.Companion.decodePackBitsRaw
import com.reverie.paint.document.AbrSampleReader.Companion.plausibleTipDimensions

/** Photoshop pattern sections share the same random-access source and PackBits decoder as the tips. */
class AbrPatternReader(private val source: AbrSampleInput) {
    /** One channel of 8-bit gray, in row order. The host chooses its own image encoding. */
    class Pattern(
        val uuid: String, val name: String, val width: Int, val height: Int, val data: ByteArray,
    )

    private class Record(
        val start: Long, val end: Long, val nameBytes: Int, val uuid: String, val channels: Long,
    )

    private var records = 0
    private var remainingPixels = MAX_TOTAL_PIXELS

    /** Android streams every usable pattern, including packs with no brush descriptors. */
    fun readSection(start: Long, end: Long, emit: (Pattern) -> Unit) {
        scan(start, end) { record -> decode(record, strict = false)?.let(emit) }
    }

    /**
     * Resolve the complete file before emitting. Two records with the same ID are ambiguous,
     * even across different sections. Never infer an ID from the display name or record order.
     */
    internal fun readReferenced(sections: List<LongRange>, needed: Set<String>, emit: (Pattern) -> Unit) {
        if (needed.isEmpty()) return
        val candidates = mutableMapOf<String, Record?>()
        for (section in sections) {
            val complete = scan(section.first, section.last + 1) { record ->
                val id = record.uuid
                if (id in needed && id.isNotBlank() && id.all { it.code in 32..126 }) {
                    candidates[id] = if (id in candidates) null else record
                }
            }
            // An incomplete index cannot rule out duplicates in the rest of the file.
            if (!complete) return
        }
        for (record in candidates.values) {
            if (record != null) decode(record, strict = true)?.let(emit)
        }
    }

    /** [end] is exclusive. A bad optional record must never lend its bytes to a neighbour. */
    private fun scan(start: Long, end: Long, visit: (Record) -> Unit): Boolean {
        if (start < 0 || start > end || end > source.size) return false
        var pos = start
        while (end - pos >= 4) {
            if (++records > MAX_RECORDS) return false
            val length = source.u32(pos)
            if (length == 0L || length > end - pos - 4) return false
            val limit = pos + 4 + length
            record(pos, limit)?.let(visit)
            // Pattern records are padded to four bytes. Some older files pad relative
            // to the file offset, which can differ when an earlier section ended on a word.
            val aligned = pos + 4 + ((length + 3) and -4L)
            val absolute = (limit + 3) and -4L
            pos = if (absolute != aligned && !isRecord(aligned, end) && isRecord(absolute, end)) absolute else aligned
        }
        return true
    }

    private fun isRecord(pos: Long, end: Long): Boolean =
        end - pos >= 21 && source.u32(pos) in 17L..(end - pos - 4) && source.i32(pos + 4) == 1

    private fun record(start: Long, end: Long): Record? {
        if (end - start < 21 || source.i32(start + 4) != 1) return null
        val nameChars = source.i32(start + 16)
        if (nameChars !in 0..4096) return null
        val nameBytes = nameChars * 2
        val id = start + 20 + nameBytes
        if (id >= end) return null
        val length = source.u8(id)
        if (length > end - id - 1) return null
        val uuid = source.readString(id + 1, length, Charsets.US_ASCII)
        return Record(start, end, nameBytes, uuid, id + 1 + length)
    }

    private fun decode(record: Record, strict: Boolean): Pattern? {
        val start = record.start
        // imageMode occupies four bytes. Mode 2 uses Photoshop's big-endian 16-bit density.
        val depth = if (source.i32(start + 8) == 2) 16 else 8
        val height = source.u16(start + 12)
        val width = source.u16(start + 14)
        if (!plausibleTipDimensions(width, height)) return null
        val list = record.channels
        if (record.end - list < 28 || source.i32(list) != 3) return null
        val declared = source.u32(list + 4)
        if (strict && declared > record.end - list - 8) return null
        // Keep Android's recovery for incorrect list lengths and omitted channel bounds.
        val limit = if (strict && declared != 0L) list + 8 + declared else record.end
        if (limit - list < 28) return null
        val count = source.i32(list + 24)
        if (count !in 1..24) return null
        var pos = list + 28
        repeat(count) {
            if (limit - pos < 4) return null
            val written = source.i32(pos)
            pos += 4
            if (written == 0) return@repeat
            if (limit - pos < 4) return null
            val length = source.u32(pos)
            pos += 4
            if (length > limit - pos) return null
            val end = pos + length
            if (length >= CHANNEL_HEADER) {
                val result = channel(record, pos, end, width, height, depth, strict)
                if (result != null) return result
            }
            pos = end
        }
        return null
    }

    private fun channel(
        record: Record, pos: Long, end: Long, width: Int, height: Int, depth: Int, strict: Boolean,
    ): Pattern? {
        val pixelDepth = source.i32(pos)
        val channelDepth = source.u16(pos + 20)
        if (pixelDepth < 0 || strict && (pixelDepth != depth || channelDepth != depth)) return null
        val top = source.i32(pos + 4)
        val left = source.i32(pos + 8)
        val bottom = source.i32(pos + 12)
        val right = source.i32(pos + 16)
        val bounded = bottom > top && right > left && plausibleTipDimensions(right - left, bottom - top)
        if (strict && !bounded) return null
        val w = if (bounded) right - left else width
        val h = if (bounded) bottom - top else height
        val pixels = w.toLong() * h
        if (pixels > remainingPixels || strict && pixels > MAX_PATTERN_PIXELS) return null
        val start = pos + CHANNEL_HEADER
        val compression = source.u8(pos + 22)
        val rowBytes = if (depth == 16) w * 2 else w
        val size = rowBytes * h
        if (compression !in 0..1 || compression == 0 && size > end - start) return null
        // Charge decoded area even for a PackBits stream rejected on its last row.
        remainingPixels -= pixels
        val raw = if (compression == 0) {
            source.sliceBytes(start, size)
        } else {
            decodePackBitsRaw(
                source, start, end, h, rowBytes, requireFullLines = strict || depth == 16, strict = strict,
            ) ?: return null
        }
        val name = source.readString(record.start + 20, record.nameBytes, Charsets.UTF_16BE).trimEnd('\u0000')
        return Pattern(record.uuid, name, w, h, if (depth == 16) be16DensityTo8(raw) else raw)
    }

    companion object {
        private const val MAX_RECORDS = 4096
        private const val MAX_PATTERN_PIXELS = 16L * 1024 * 1024
        private const val MAX_TOTAL_PIXELS = 64L * 1024 * 1024
        private const val CHANNEL_HEADER = 23

        fun isSection(key: String): Boolean =
            key.equals("patt", ignoreCase = true) || key == "Pat " || key == "Pat2" || key == "Pat3"
    }
}
