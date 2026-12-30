// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class AbrSampleBindingTest {
    @Test fun legacySamplesStayWithinTheirRecordAndKeepTheirPhysicalIndex() {
        for (version in 1..2) {
            val bytes = binary {
                writeShort(version)
                writeShort(2)
                for (short in listOf(true, false)) {
                    val record = binary {
                        writeInt(0)
                        writeShort(30)
                        if (version == 2) writeInt(0)
                        write(ByteArray(9))
                        mask(8, short)
                    }
                    writeShort(2)
                    writeInt(record.size)
                    write(record)
                }
            }
            val parsed = AbrParser.parse(bytes.inputStream())
            val id = "v${version}_tip_2"
            assertEquals(listOf(id), parsed.tips.map { it.uuid })
            assertEquals(2, parsed.presets.single().tipIndex)
            assertEquals(listOf<Byte>(41, 82), parsed.match(parsed.presets.single())?.data?.toList())
        }
    }

    @Test fun anonymousSamplesInSeparateSectionsKeepDistinctIdsInStreamingAndRetainedResults() {
        for (version in 6..10) for (subversion in 1..2) {
            val bytes = modern(version, subversion) {
                section("samp", sample("", subversion))
                section("samp", sample("", subversion, depth = 16))
            }
            val emitted = mutableListOf<AbrParser.AbrDecodedTip>()
            val parsed = AbrParser.parse(bytes.inputStream()) { emitted.add(it) }
            assertEquals(listOf(1, 2), emitted.map { it.index })
            assertEquals(listOf("tip_1", "tip_2"), emitted.map { it.uuid })
            assertEquals(emitted.map { it.uuid }, parsed.presets.map { it.tipUuid })
            val matched = parsed.presets.map { parsed.match(it)?.thumbnail?.first()?.toInt() }
            assertEquals(listOf(41, 64), matched)
        }
    }

    @Test fun modernRawSampleCannotUseAlignmentBytesOrTheFollowingRecordAsPixels() {
        for (depth in listOf(8, 16)) {
            val bytes = modern {
                section("samp", sample("truncated", depth = depth, short = true) + sample("valid"))
            }
            val emitted = mutableListOf<String>()
            val parsed = AbrParser.parse(bytes.inputStream()) { emitted.add(it.uuid) }
            assertEquals(listOf("valid"), emitted)
            assertEquals(listOf("valid"), parsed.presets.map { it.tipUuid })
        }
    }

    @Test fun postfixedDescriptorNeverBindsAMissingUuidByPositionOrToTheFirstSurvivor() {
        val bytes = modern {
            section("samp", sample("a") + sample("b"))
            section("desc", descriptors("lost", "a", null, "b", "missing"))
        }
        val parsed = AbrParser.parse(bytes.inputStream())
        val mapped = parsed.presets.map { parsed.match(it)?.uuid }
        assertEquals(listOf(null, "a", null, "b", null), mapped)
    }

    private fun AbrParser.AbrParseResult.match(preset: AbrParser.AbrPresetInfo) =
        AbrParser.matchTipForPreset(preset, tips.associateBy { it.uuid }, tips.associateBy { it.index }, tips)

    private fun binary(body: DataOutputStream.() -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use(body)
        return out.toByteArray()
    }

    private fun modern(version: Int = 10, subversion: Int = 2, body: DataOutputStream.() -> Unit) = binary {
        writeShort(version)
        writeShort(subversion)
        body()
    }

    private fun DataOutputStream.section(tag: String, data: ByteArray) {
        writeBytes("8BIM$tag")
        writeInt(data.size)
        write(data)
        if (data.size % 2 == 1) writeByte(0)
    }

    private fun DataOutputStream.mask(depth: Int, short: Boolean) {
        writeInt(0)
        writeInt(0)
        writeInt(1)
        writeInt(if (short) 6 else 2)
        writeShort(depth)
        writeByte(0)
        if (depth == 16) writeShort(8192) else writeByte(41)
        if (!short) {
            if (depth == 16) writeShort(32768) else writeByte(82)
        }
    }

    private fun sample(id: String, subversion: Int = 2, depth: Int = 8, short: Boolean = false) = binary {
        val entry = binary {
            writeByte(id.length)
            writeBytes(id)
            write(ByteArray((if (subversion == 1) 46 else 300) - id.length))
            mask(depth, short)
        }
        writeInt(entry.size)
        write(entry)
        repeat((4 - entry.size % 4) % 4) { writeByte(0) }
    }

    private fun descriptors(vararg ids: String?) = binary {
        fun id(value: String) {
            writeInt(if (value.length == 4) 0 else value.length)
            writeBytes(value)
        }
        fun descriptor(name: String, entries: Int) {
            writeInt(0)
            id(name)
            writeInt(entries)
        }
        writeInt(16)
        descriptor("root", 1)
        id("Brsh")
        writeBytes("VlLs")
        writeInt(ids.size)
        for (ref in ids) {
            writeBytes("Objc")
            descriptor("brushPreset", 1)
            id("Brsh")
            writeBytes("Objc")
            if (ref == null) descriptor("computedBrush", 0)
            else {
                descriptor("sampledBrush", 1)
                id("sampledData")
                writeBytes("TEXT")
                writeInt(ref.length)
                writeChars(ref)
            }
        }
    }
}
