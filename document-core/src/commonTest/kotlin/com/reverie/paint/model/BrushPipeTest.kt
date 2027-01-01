// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class BrushPipeTest {
    private fun gbr(
        width: Int, height: Int, data: ByteArray, channels: Int = 1, version: Int = 2,
    ): ByteArray {
        val header = ByteArray(if (version == 1) 22 else 30)
        fun word(offset: Int, value: Int) {
            repeat(4) { header[offset + it] = (value ushr (24 - it * 8)).toByte() }
        }
        word(0, header.size)
        word(4, version)
        word(8, width)
        word(12, height)
        word(16, channels)
        if (version == 2) {
            word(20, 0x47494d50)
            word(24, 25)
        }
        header[header.size - 2] = 65
        return header + data
    }

    private fun pipe(parameters: String, data: ByteArray) = "Pipe\r\n$parameters\r\n".encodeToByteArray() + data
    private val single = gbr(1, 1, byteArrayOf(60))

    @Test fun explicitPipeStepOverridesTheFirstFrameSpacingAndZeroFallsBackToTheFrame() {
        val frame = single.copyOf().apply { this[27] = 47 }
        fun spacing(step: String) =
            assertNotNull(decodeBrushPipe(pipe("2 sel0:pressure $step", frame + single))).spacingPercent
        assertEquals(72, spacing("step:72"))
        assertEquals(47, spacing("step:0"))
        assertEquals(47, spacing(""))
        val legacy = gbr(1, 1, byteArrayOf(70), version = 1)
        assertEquals(25, assertNotNull(decodeBrushPipe(pipe("1 sel0:random", legacy))).spacingPercent)
    }

    @Test fun staticConversionCanUseOneCompleteFrameButNeverAnIncompleteOne() {
        val options = "4 ncells:4 rank0:4 sel0:random"
        val one = pipe(options, single)
        assertNull(decodeBrushPipe(one))
        val result = assertNotNull(decodeStaticBrushPipe(one))
        assertEquals(1, result.frames)
        assertContentEquals(byteArrayOf(60), result.mask)
        assertNull(decodeStaticBrushPipe(one.copyOf(one.lastIndex)))
        assertNull(decodeStaticBrushPipe(one + single.copyOf(8)))
        assertNull(decodeStaticBrushPipe(one + single))
        val gap = gbr(1, 1, byteArrayOf(0))
        val full = pipe(options, gap + single + gap + gap)
        assertContentEquals(byteArrayOf(60), assertNotNull(decodeStaticBrushPipe(full)).mask)
        assertEquals(4, assertNotNull(decodeBrushPipe(full)).frames)
    }

    @Test fun parsesSupportedSelectorsAndKeepsFramesInFileOrder() {
        val pair = single + gbr(1, 1, byteArrayOf(-1), version = 1)
        for ((name, code) in listOf("random" to 1, "incremental" to 2, "pressure" to 3)) {
            val bytes = pipe("2 ncells:2 step:0 dim:1 placement:constant rank0:5 sel0:$name", pair)
            val result = assertNotNull(decodeBrushPipe(bytes))
            assertEquals(2, result.frames)
            assertEquals(code, result.mode)
            assertContentEquals(byteArrayOf(60, -1), result.mask)
            val first = assertNotNull(decodeBrushTip(bytes, pipe = true, maxEdge = 512))
            assertEquals((195 shl 24) or 0xffffff, first.argb.single())
        }
    }

    @Test fun portablePreviewSkipsLeadingGapsWithoutConsumingThemInTheStroke() {
        val gap = gbr(1, 1, byteArrayOf(0))
        val bytes = pipe("3 sel0:incremental", gap + single + gbr(1, 1, byteArrayOf(-1)))
        val preview = assertNotNull(decodeBrushTip(bytes, pipe = true, maxEdge = 192, grayscaleAsMask = true))
        assertEquals(60 shl 24, preview.argb.single())
        assertEquals(-1, assertNotNull(decodeBrushTip(bytes, pipe = true, maxEdge = 192)).argb.single())
        assertContentEquals(byteArrayOf(0, 60, -1), assertNotNull(decodeBrushPipe(bytes)).mask)
    }

    @Test fun readsAlphaOrInvertedLuminancePerFrameAndPreservesEmptyFrames() {
        val alpha = gbr(2, 1, byteArrayOf(0, 0, 0, 21, -1, -1, -1, -1), channels = 4)
        val opaque = gbr(2, 1, byteArrayOf(-1, 0, 0, -1, 0, 0, 0, -1), channels = 4)
        val gap = gbr(2, 1, ByteArray(8), channels = 4)
        val result = assertNotNull(decodeBrushPipe(pipe("3 sel0:random", alpha + gap + opaque)))
        assertContentEquals(byteArrayOf(21, -1, 0, 0, 179.toByte(), -1), result.mask)
        assertNull(decodeBrushPipe(pipe("1 sel0:random", gap)))
        assertNull(decodeBrushPipe(pipe("1 sel0:random", gbr(1, 1, byteArrayOf(0)))))
    }

    @Test fun centresDifferentSizesAndDownsamplesInOneCoordinateSystem() {
        val wide = gbr(3, 1, byteArrayOf(50, 100, 120))
        val tall = gbr(1, 3, byteArrayOf(30, 60, 90))
        val bytes = pipe("2 cellwidth:10 cellheight:1 sel0:incremental", wide + tall)
        val full = assertNotNull(decodeBrushPipe(bytes))
        assertEquals(3, full.width)
        assertEquals(3, full.height)
        assertContentEquals(byteArrayOf(0, 0, 0, 50, 100, 120, 0, 0, 0, 0, 30, 0, 0, 60, 0, 0, 90, 0), full.mask)
        val small = assertNotNull(decodeBrushPipe(bytes, 1))
        assertEquals(1, small.width)
        assertEquals(1, small.height)
        assertContentEquals(byteArrayOf(30, 20), small.mask)
        val partial = assertNotNull(decodeBrushPipe(bytes, 2))
        assertContentEquals(byteArrayOf(22, 38, 22, 38, 13, 13, 27, 27), partial.mask)
    }

    @Test fun rejectsTruncationTrailingBytesAndMalformedHeadersInLaterFrames() {
        fun decode(last: ByteArray) = decodeBrushPipe(pipe("2 sel0:pressure", single + last))
        for (size in single.indices) assertNull(decode(single.copyOf(size)), "size $size")
        assertNull(decode(single + byteArrayOf(0)))
        for (offset in listOf(0, 7, 8, 12, 16, 20, 24, 28, 29)) {
            assertNull(decode(single.copyOf().also { it[offset] = -1 }), "offset $offset")
        }
        assertNull(decode(single.copyOf().also { it[27] = 0 }))
        assertNull(decode(single.copyOf().also { it[28] = 0 }))
        assertNull(decode(gbr(1, 1, ByteArray(4), channels = 4, version = 1)))
    }

    @Test fun validatesBoundedTextAndOneDimensionalSelection() {
        for (header in listOf(
            "", "x", "0", "65", "1", "1 sel0:angular", "1 sel0:random dim:2", "1 dim:1 sel1:random",
            "1 ncells:2 sel0:random", "1 sel0:pressure rank0:0", "1 sel0:pressure sel0:random",
            "1 sel0:random rank1:1", "1 sel0:random step:999999999999", "1 sel0:random cellheight:-1",
            "1 sel0:random\u0000", "1 sel0:random" + " ".repeat(4096),
        )) {
            assertNull(decodeBrushPipe(pipe(header, single)), header)
        }
        assertNull(decodeBrushPipe(single))
        assertNull(decodeBrushPipe("Pipe\n1 sel0:random".encodeToByteArray()))
        assertNull(decodeBrushPipe(pipe("1 sel0:random", single).also { it[0] = -1 }))
        assertNull(decodeBrushPipe(pipe("1 sel0:random", single), 0))
        assertNull(decodeBrushPipe(pipe("1 sel0:random", single), 513))
    }

    @Test fun validatesFrameAndTotalOutputBudgetsBeforePaddingMixedSizes() {
        val frames = ByteArray(64 * single.size) { single[it % single.size] }
        assertEquals(64, assertNotNull(decodeBrushPipe(pipe("64 sel0:random", frames))).frames)
        assertNull(decodeBrushPipe(pipe("65 sel0:random", frames + single)))
        val wide = gbr(512, 1, ByteArray(512) { -1 })
        val tall = gbr(1, 512, ByteArray(512) { -1 })
        val atLimit = wide + tall + frames.copyOf(14 * single.size)
        assertEquals(4 * 1024 * 1024, assertNotNull(decodeBrushPipe(pipe("16 sel0:random", atLimit))).mask.size)
        assertNull(decodeBrushPipe(pipe("17 sel0:random", atLimit + single)))
        assertNull(decodeBrushPipe(ByteArray(MAX_BRUSH_PIPE_BYTES + 1)))
    }
}
