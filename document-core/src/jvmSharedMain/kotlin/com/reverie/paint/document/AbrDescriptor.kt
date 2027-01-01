// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.EOFException
import java.nio.ByteBuffer

/** Typed ActionDescriptor tree shared with Android's brush diagnostics and snapshot converter. */
sealed class AbrDescriptorValue {
    data class Descriptor(
        val name: String, val classId: String, val items: Map<String, AbrDescriptorValue>,
    ) : AbrDescriptorValue()
    data class ValueList(val list: List<AbrDescriptorValue>) : AbrDescriptorValue()
    data class DoubleVal(val value: Double) : AbrDescriptorValue()
    data class UnitFloatVal(val unit: String, val value: Double) : AbrDescriptorValue()
    data class StringVal(val value: String) : AbrDescriptorValue()
    data class EnumVal(val typeId: String, val enumValue: String) : AbrDescriptorValue()
    data class IntVal(val value: Int) : AbrDescriptorValue()
    data class LongVal(val value: Long) : AbrDescriptorValue()
    data class BoolVal(val value: Boolean) : AbrDescriptorValue()
    data class RawBytes(val data: ByteArray) : AbrDescriptorValue()
}

data class AbrDescriptorNode(
    val name: String, val classId: String, val items: Map<String, AbrDescriptorValue>,
)

/**
 * Android accepts a partial tree when a descriptor ends between two entries. A full preset
 * import must finish each declared record and reject ambiguity. Both modes bound allocation
 * and recursion, including the declared children of nested lists and references.
 */
class AbrDescriptorCursor(
    val source: AbrSampleInput,
    var pos: Long,
    val limit: Long = source.size,
    private val strict: Boolean = false,
) {
    private val start = pos
    private var remainingNodes = MAX_NODES

    private fun checkLength(length: Long) {
        if (length < 0 || pos < 0 || length > limit - pos) {
            throw EOFException("ABR descriptor past limit: pos=$pos length=$length limit=$limit")
        }
        if (pos - start > MAX_RAW_BYTES - length) fail(ProjectIssue.LIMIT)
    }

    fun readInt32(): Int {
        checkLength(4)
        val value = source.i32(pos)
        pos += 4
        return value
    }

    private fun readUInt32() = readInt32().toLong() and 0xFFFFFFFFL

    private fun readInt64(): Long {
        checkLength(8)
        val value = source.i64(pos)
        pos += 8
        return value
    }

    private fun readDouble(): Double {
        val value = Double.fromBits(readInt64())
        if (strict) valid(value.isFinite())
        return value
    }

    private fun readBytes(): ByteArray {
        val length = readUInt32()
        if (length > MAX_RAW_BYTES) {
            if (strict) fail(ProjectIssue.LIMIT)
            throw EOFException("ABR descriptor byte count exceeds limit: $length")
        }
        checkLength(length)
        val bytes = source.sliceBytes(pos, length.toInt())
        pos += length
        return bytes
    }

    fun readUnicodeString(): String {
        val chars = readUInt32()
        if (chars == 0L) return ""
        if (chars > 65_536L) {
            if (strict) fail(ProjectIssue.LIMIT)
            throw EOFException("UnicodeString charCount exceeds limit: $chars")
        }
        val bytes = chars.toInt() * 2
        checkLength(bytes.toLong())
        val text = if (strict) {
            val input = ByteBuffer.wrap(source.sliceBytes(pos, bytes))
            Charsets.UTF_16BE.newDecoder().decode(input).toString()
        } else source.readString(pos, bytes, Charsets.UTF_16BE)
        pos += bytes
        return text.trimEnd('\u0000')
    }

    fun readIdString(): String {
        val length = readUInt32()
        if (length == 0L) return readTypeTag()
        if (length > 4096L) {
            if (strict) fail(ProjectIssue.LIMIT)
            throw EOFException("IdString len out of bounds (1..4096): $length")
        }
        checkLength(length)
        val id = source.readString(pos, length.toInt(), Charsets.US_ASCII)
        if (strict) valid(id.all { it.code in 32..126 })
        pos += length
        return id
    }

    private fun readTypeTag(): String {
        checkLength(4)
        val type = source.readString(pos, 4, Charsets.ISO_8859_1)
        pos += 4
        return type
    }

    private fun readCount(max: Int = MAX_NODES): Int {
        val count = readUInt32()
        if (count > max || count > remainingNodes) fail(ProjectIssue.LIMIT)
        remainingNodes -= count.toInt()
        return count.toInt()
    }

    private fun readReference() {
        for (i in 0 until readCount(4096)) {
            if (!strict && pos >= limit) break
            when (readTypeTag()) {
                "prop" -> {
                    readUnicodeString()
                    readIdString()
                    readIdString()
                }
                "Clss" -> {
                    readUnicodeString()
                    readIdString()
                }
                "Enmr" -> {
                    readUnicodeString()
                    readIdString()
                    readIdString()
                    readIdString()
                }
                "rele" -> {
                    readUnicodeString()
                    readIdString()
                    readInt32()
                }
                "Idnt", "indx" -> readInt32()
                "name" -> {
                    readUnicodeString()
                    readIdString()
                    readUnicodeString()
                }
                else -> if (strict) fail(ProjectIssue.FEATURES)
            }
        }
    }

    fun readDescriptor(): AbrDescriptorNode = readDescriptor(0)

    private fun readDescriptor(depth: Int): AbrDescriptorNode {
        val name = readUnicodeString()
        val classId = readIdString()
        val items = mutableMapOf<String, AbrDescriptorValue>()
        for (i in 0 until readCount()) {
            if (!strict && pos >= limit) break
            val key = readIdString()
            if (strict) valid(key !in items)
            items[key] = readValue(depth + 1)
        }
        return AbrDescriptorNode(name, classId, items)
    }

    private fun readValue(depth: Int): AbrDescriptorValue {
        if (depth > MAX_DEPTH) fail(ProjectIssue.LIMIT)
        return when (readTypeTag()) {
            "Objc", "GlbO" -> {
                val sub = readDescriptor(depth)
                AbrDescriptorValue.Descriptor(sub.name, sub.classId, sub.items)
            }
            "VlLs" -> {
                val list = mutableListOf<AbrDescriptorValue>()
                for (i in 0 until readCount()) {
                    if (!strict && pos >= limit) break
                    list.add(readValue(depth + 1))
                }
                AbrDescriptorValue.ValueList(list)
            }
            "doub" -> AbrDescriptorValue.DoubleVal(readDouble())
            "UntF" -> AbrDescriptorValue.UnitFloatVal(readTypeTag(), readDouble())
            "TEXT" -> AbrDescriptorValue.StringVal(readUnicodeString())
            "enum" -> AbrDescriptorValue.EnumVal(readIdString(), readIdString())
            "long" -> AbrDescriptorValue.IntVal(readInt32())
            "comp" -> AbrDescriptorValue.LongVal(readInt64())
            "bool" -> {
                checkLength(1)
                val value = source.u8(pos++)
                if (strict) valid(value in 0..1)
                AbrDescriptorValue.BoolVal(value != 0)
            }
            "type", "GlbC" -> {
                readUnicodeString()
                readIdString()
                AbrDescriptorValue.StringVal("")
            }
            "alis", "tdta" -> AbrDescriptorValue.RawBytes(readBytes())
            "obj " -> {
                readReference()
                AbrDescriptorValue.StringVal("")
            }
            else -> if (strict) fail(ProjectIssue.FEATURES) else AbrDescriptorValue.StringVal("")
        }
    }

    internal companion object {
        private const val MAX_DEPTH = 32
        private const val MAX_NODES = 65_536
        const val MAX_RAW_BYTES = 16 * 1024 * 1024
    }
}
