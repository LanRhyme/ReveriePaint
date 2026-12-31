// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.kpp

import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.test.*

class PngTextLimitsTest {
    private val raster = PngChunks.encodeImage(1, 1, 0, byteArrayOf(127))

    private fun png(vararg fields: PngChunks.NewChunk) =
        PngChunks.replaceTexts(raster, emptySet(), fields.toList())

    private fun compressed(payload: ByteArray, dictionary: Boolean = false): ByteArray {
        val deflater = Deflater()
        try {
            if (dictionary) deflater.setDictionary("preset".encodeToByteArray())
            val out = ByteArrayOutputStream()
            DeflaterOutputStream(out, deflater).use { it.write(payload) }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun ztxt(bytes: ByteArray) =
        PngChunks.NewChunk("zTXt", "preset\u0000\u0000".encodeToByteArray() + bytes)

    private fun itxt(bytes: ByteArray, compressed: Boolean) = PngChunks.NewChunk(
        "iTXt", "preset\u0000".encodeToByteArray() + byteArrayOf(if (compressed) 1 else 0, 0) +
            "zh-CN\u0000预设\u0000".encodeToByteArray() + bytes,
    )

    @Test fun allTextFormatsCountDecodedBytesAndAllowTheExactLimit() {
        for (size in listOf(0, 1, 8191, 8192, 8193, 16384)) {
            val raw = ByteArray(size) { (it % 37).toByte() }
            val encoded = compressed(raw)
            for (field in listOf(PngChunks.text("preset", raw), ztxt(encoded), itxt(raw, false), itxt(encoded, true))) {
                val bytes = png(field)
                assertContentEquals(raw, PngChunks.readText(bytes, "preset", size))
                if (size > 0) assertNull(PngChunks.readText(bytes, "preset", size - 1))
            }
        }
    }

    @Test fun capAppliesBeforeDecodingUtf8AndDoesNotCountInternationalTextHeaders() {
        val xml = """<Preset name="毛笔 🖌"/>"""
        val raw = xml.encodeToByteArray()
        val bytes = png(itxt(compressed(raw), true))
        assertTrue(raw.size > xml.length)
        assertNull(PngChunks.readText(bytes, "preset", xml.length))
        assertContentEquals(raw, PngChunks.readText(bytes, "preset", raw.size))
        assertEquals(xml, KppHelper.readPresetXml(bytes))
    }

    @Test fun versionHasItsOwnLimitAndCannotConsumeThePresetAllowance() {
        val exact = "x".repeat(1024)
        val long = exact + "!"
        val bytes = png(
            PngChunks.itxt("version", long),
            PngChunks.itxt("preset", long),
            PngChunks.itxt("Author", long),
        )
        assertNull(PngChunks.readText(bytes, "version"))
        assertEquals(long, KppHelper.readPresetXml(bytes))
        assertEquals(long, PngChunks.readText(bytes, "Author")?.decodeToString())
        val ok = png(PngChunks.text("version", exact.encodeToByteArray()))
        assertEquals(exact, PngChunks.readText(ok, "version")?.decodeToString())
    }

    @Test fun incompleteInvalidAndDictionaryStreamsNeverYieldPartialXml() {
        val raw = "<Preset/>".repeat(1024).encodeToByteArray()
        val full = compressed(raw)
        val missingTrailer = full.copyOf(full.size - 1)
        val badChecksum = full.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        for (bad in listOf(byteArrayOf(), missingTrailer, badChecksum, compressed(raw, true), full + full)) {
            for (field in listOf(ztxt(bad), itxt(bad, true))) {
                val bytes = png(field)
                assertNull(KppHelper.readPresetXml(bytes))
                assertFalse(KppHelper.hasEmbeddedResources(bytes))
                assertSame(bytes, KppHelper.stripKpp(bytes))
            }
        }
        assertFailsWith<DataFormatException> { PngChunks.inflate(missingTrailer, 0, missingTrailer.size) }
        assertContentEquals(raw, PngChunks.inflate(full, 0, full.size))
    }

    @Test fun truncatedHeadersAndInvalidFlagsAreRejectedWithoutReadingTheNextChunk() {
        val malformed = listOf(
            "", "\u0001", "\u0000\u0000zh", "\u0000\u0000zh\u0000key",
            "\u0002\u0000\u0000\u0000", "\u0001\u0001\u0000\u0000",
        )
        for (tail in malformed) {
            val bad = PngChunks.NewChunk("iTXt", "preset\u0000$tail".encodeToByteArray())
            assertNull(PngChunks.readText(png(bad), "preset"))
        }
        val invalid = PngChunks.NewChunk("zTXt", "preset\u0000\u0001".encodeToByteArray())
        assertNull(PngChunks.readText(png(invalid), "preset"))
        val bytes = png(PngChunks.itxt("preset", "<Preset/>"))
        val chunk = PngChunks.chunks(bytes).first(PngChunks::isText)
        assertNull(KppHelper.readPresetXml(bytes.copyOf(chunk.end - 1)))
    }

    @Test fun anOversizedFirstMatchDoesNotFallBackToAnotherCopy() {
        val long = PngChunks.itxt("preset", "x".repeat(8193))
        val short = PngChunks.itxt("preset", "ok")
        assertNull(PngChunks.readText(png(long, short), "preset", 8))
        assertEquals("ok", PngChunks.readText(png(short, long), "preset", 8)?.decodeToString())
    }
}
