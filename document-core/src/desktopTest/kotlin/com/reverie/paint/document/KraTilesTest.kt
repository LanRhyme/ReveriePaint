// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class KraTilesTest {
    private val header = "VERSION 2\nTILEWIDTH 64\nTILEHEIGHT 64\nPIXELSIZE 4\n"

    private fun device(vararg blocks: ByteArray) = ByteArrayOutputStream().apply {
        write((header + "DATA ${blocks.size}\n").encodeToByteArray())
        for (block in blocks) write(block)
    }.toByteArray()

    private fun block(payload: ByteArray, left: Int = 0, top: Int = 0) =
        "$left,$top,LZF,${payload.size}\n".encodeToByteArray() + payload

    private fun raw(index: Int, color: Int) = ByteArray(1 + 64 * 64 * 4).apply {
        for (channel in 0..3) this[1 + index * 4 + channel] = (color ushr (channel * 8)).toByte()
    }

    private fun read(bytes: ByteArray, w: Int = 64, h: Int = 64, default: Int = 0, x: Int = 0, y: Int = 0) =
        readKraTiles(bytes.inputStream(), w, h, default, x, y)

    private fun rejects(bytes: ByteArray, issue: ProjectIssue = ProjectIssue.DAMAGED) {
        assertEquals(issue, assertFailsWith<ProjectFormatException> { read(bytes) }.issue)
    }

    @Test fun missingTilesUseTheDefaultAndRawTilesKeepStraightBgra() {
        val paper = 0xffdadbdc.toInt()
        assertContentEquals(IntArray(6) { paper }, read(device(), 2, 3, paper))
        val ink = 0x0180f020
        val pixels = read(device(block(raw(67, ink), 64)), w = 128, default = paper)
        assertEquals(paper, pixels[63])
        assertEquals(0, pixels[64])
        assertEquals(ink, pixels[128 + 64 + 3])
    }

    @Test fun layerOffsetMovesNegativeAndPositiveDeviceTilesAcrossTheCanvasEdge() {
        val left = block(raw(4095, 0x7f122334), -64, -64)
        val right = block(raw(0, 0xff556677.toInt()))
        val expected = intArrayOf(0x7f122334, 0, 0, 0xff556677.toInt())
        assertContentEquals(expected, read(device(right, left), w = 2, h = 2, x = 1, y = 1))
        rejects(device(left), ProjectIssue.FEATURES)
        assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> {
            read(device(block(raw(1, -1), Int.MIN_VALUE)), x = Int.MIN_VALUE)
        }.issue)
    }

    @Test fun compressedPlanesDecodeOverlappingMatchesWithoutPremultiplying() {
        val compressed = ByteArrayOutputStream().apply {
            write(1)
            for (value in listOf(0xe4, 0x02, 0xc1, 0x01)) {
                // One literal, then fifteen matches of 264 and one of 135 at distance one.
                write(0)
                write(value)
                repeat(15) { write(byteArrayOf(0xe0.toByte(), -1, 0)) }
                write(byteArrayOf(0xe0.toByte(), 126, 0))
            }
        }.toByteArray()
        assertContentEquals(IntArray(4096) { 0x01c102e4 }, read(device(block(compressed))))
        rejects(device(block(compressed + 0.toByte())))
        rejects(device(block(compressed.copyOf(compressed.size - 1))))
        rejects(device(block(compressed.copyOf().apply { this[lastIndex - 1] = 127 })))
    }

    @Test fun alpha8MaskUsesOpaqueGraysAndRevealsMissingTiles() {
        fun mask(payload: ByteArray): IntArray {
            val stream = device(block(payload))
            stream[header.indexOf("SIZE 4") + 5] = '1'.code.toByte()
            return readKraTiles(stream.inputStream(), 65, 64, -1, 1, 0, KraDevice.TransparencyMask)
        }
        val expected = IntArray(65 * 64) { if (it % 65 == 0) -1 else 0xff818181.toInt() }
        val raw = ByteArray(4097) { 0x81.toByte() }.apply { this[0] = 0 }
        assertContentEquals(expected, mask(raw))
        val lzf = ByteArrayOutputStream().apply {
            write(byteArrayOf(1, 0, 0x81.toByte()))
            repeat(15) { write(byteArrayOf(0xe0.toByte(), -1, 0)) }
            write(byteArrayOf(0xe0.toByte(), 126, 0))
        }.toByteArray()
        assertContentEquals(expected, mask(lzf))
        assertFailsWith<ProjectFormatException> { mask(lzf.copyOf(lzf.size - 1)) }
        assertFailsWith<ProjectFormatException> { mask(raw + 0.toByte()) }
        assertFailsWith<ProjectFormatException> { mask(raw.copyOf(4096)) }
    }

    @Test fun rejectsInvalidReferencesIncompleteOrExtraBytesAndUnknownEncodings() {
        rejects(device(block(byteArrayOf(1, 32, 0)))) // before any output
        rejects(device(block(byteArrayOf(1, 1, 8)))) // missing second literal
        rejects(device(block(byteArrayOf(1, 0, 8)))) // insufficient expanded data
        rejects(device(block(byteArrayOf(0, 0))))
        rejects(device(block(byteArrayOf(2, 0))))
        val valid = device(block(raw(0, 0)))
        rejects(valid.copyOf(valid.size - 1))
        rejects(valid + 0.toByte())
        rejects(device("0,0,ZST,1\n".encodeToByteArray()), ProjectIssue.FEATURES)
        rejects(device("0,0,LZF,2147483647\n".encodeToByteArray()))
    }

    @Test fun rejectsInvalidHeadersExcessWorkAndDuplicateTiles() {
        rejects("1\n".encodeToByteArray(), ProjectIssue.FEATURES)
        rejects(header.replace("SIZE 4", "SIZE 8").encodeToByteArray(), ProjectIssue.FEATURES)
        rejects((header + "DATA -1\n").encodeToByteArray())
        rejects((header + "DATA 100000\n").encodeToByteArray(), ProjectIssue.LIMIT)
        rejects((header + "DATA 1\n" + "1".repeat(45)).encodeToByteArray())
        rejects(device(block(raw(0, 0), 1)))
        val tile = block(raw(0, 0))
        rejects(device(tile, tile))
    }
}
