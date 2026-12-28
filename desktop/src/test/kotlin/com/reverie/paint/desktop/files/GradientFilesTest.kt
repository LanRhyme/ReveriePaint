// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientGgrCodec
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GradientFilesTest {
    private val directory = Files.createTempDirectory("渐变🌌").toFile()
    private val file = File(directory, "晨雾☀.GGR")
    private val row = "0 0.5 1 0 0 0 1 1 1 1 1 0 0"
    private val stops = listOf(
        GradientColorStop(0.125f, 0x00010203),
        GradientColorStop(0.5f, 0x80204080.toInt()),
        GradientColorStop(0.875f, 0xffacbbef.toInt()),
    )

    @AfterTest
    fun close() {
        directory.deleteRecursively()
    }

    @Test
    fun `partial Android gradients add matching end colors only when exported for GIMP`() {
        file.writeText(GradientGgrCodec.encode("Android", stops))
        assertEquals(GradientGgrCodec.Decoded("Android", stops), readNamedGradient(file))
        assertEquals(stops, readGradient(file))
        assertTrue(canExportGradient(stops))
        writeGradient(file, stops)
        val expected = listOf(stops.first().copy(position = 0f)) + stops + stops.last().copy(position = 1f)
        assertEquals(GradientGgrCodec.encode("晨雾☀", expected), file.readText())
        assertEquals("晨雾☀", readNamedGradient(file).name)
        assertEquals(expected, readGradient(file))
        writeGradient(file, readGradient(file))
        assertEquals(expected, readGradient(file))
    }

    @Test
    fun `swatch name survives a different export filename and falls back to the trimmed stem only when blank`() {
        val target = File(directory, "  作品.v2  .ggr")
        writeGradient(target, stops, name = "  夏日 雨后🌦  ")
        assertEquals("Name: 夏日 雨后🌦", target.readLines()[1])
        assertEquals(GradientGgrCodec.Decoded("夏日 雨后🌦", readGradient(target)), readNamedGradient(target))
        for (header in listOf("", "Name:    \r\n")) {
            target.writeText("\uFEFFGIMP Gradient\r\n${header}1\r\n$row")
            assertEquals(GradientGgrCodec.Decoded("作品.v2", readGradient(target)), readNamedGradient(target))
        }
    }

    @Test
    fun `invalid or oversized swatch names leave the existing file intact`() {
        writeGradient(file, stops)
        val original = file.readText()
        for (name in listOf("x\ry", "x\ny", "x\r\n1\n$row", "x\u0000y", "x\u0085y")) {
            assertEquals(FileError.WRITE, assertFailsWith<FileFailure> { writeGradient(file, stops, name) }.issue)
        }
        val oversized = "雨".repeat(90_000)
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { writeGradient(file, stops, oversized) }.issue)
        assertEquals(original, file.readText())
        assertEquals(listOf(file), directory.listFiles()?.toList())
    }

    @Test
    fun `export capacity and minimum gap include added endpoints`() {
        val all = List(64) { GradientColorStop(if (it == 63) 1f else it / 100f, it) }
        assertTrue(canExportGradient(all))
        assertTrue(canExportGradient(all.drop(1).dropLast(1)))
        writeGradient(file, all)
        assertEquals(all, readGradient(file))
        val partial = List(63) { GradientColorStop((it + 1) / 100f, it) }
        for (bad in listOf(
            partial, partial + GradientColorStop(1f, 0),
            listOf(GradientColorStop(0.0001f, 1)) + stops, stops + GradientColorStop(0.9999f, 1),
        )) {
            assertFalse(canExportGradient(bad))
            assertFailsWith<FileFailure> { writeGradient(file, bad) }
        }
        assertEquals(all, readGradient(file))
    }

    @Test
    fun `minimum separation survives the six decimal rounding boundary`() {
        val pos = 0.00023f
        val tight = listOf(
            GradientColorStop(0f, 0), GradientColorStop(pos, 1),
            GradientColorStop(pos + 0.0002f, 2), GradientColorStop(1f, 3),
        )
        assertTrue(canExportGradient(tight))
        writeGradient(file, tight)
        assertEquals(tight, readGradient(file))
        assertEquals(tight, GradientGgrCodec.decode(file.readText())?.stops)
    }

    @Test
    fun `legacy and extended segments map to the same endpoints as Android`() {
        val text = "GIMP Gradient\r\n2\r\n" +
            "0\t0.1 5e-1 1 0 0 1 0 1 0 0.5 4 2\r\n" +
            ".5 .9 1 1 1 1 0 0 0 1 1 5 1 3 4\r\n"
        file.writeText("\uFEFF$text")
        val result = readGradient(file)
        assertEquals(GradientGgrCodec.decode(text)?.stops, result)
        assertEquals(3, result.size)
        assertEquals(GradientColorStop(0.5f, 0x8000ff00.toInt()), result[1])
        writeGradient(file, result)
        assertTrue(file.readLines().drop(3).all { it.endsWith(" 0 0 0 0") })
    }

    @Test
    fun `reject malformed fields including those ignored by the endpoint mapping`() {
        val fields = "$row 0 0".split(' ')
        for (i in fields.indices) {
            val bad = fields.toMutableList().apply { set(i, "NaN") }
            invalid("GIMP Gradient\n1\n" + bad.joinToString(" "))
        }
        for (value in listOf("-1", "1.0000000001", "1.0f", "0x1.0p-1", "Infinity", "1e300", "０")) {
            invalid("GIMP Gradient\n1\n" + row.replace("0.5", value))
        }
        for (bad in listOf(
            "$row 0", "$row 0 0 0", "$row 4 5", row.dropLast(1) + "3", row.replace("0.5 1", "0.5 0.4"),
            row.replace("0 0.5 1", "0 0.0001 0.00019"), row.replace("0 0 0 1", "0 0 0 1.1"),
        )) {
            invalid("GIMP Gradient\n1\n$bad")
        }
    }

    @Test
    fun `reject missing extra overlapping and oversized segments or invalid text`() {
        for (count in listOf("0", "2", "-1", "1.0", "64", "2147483647")) {
            invalid("GIMP Gradient\n$count\n$row")
        }
        invalid("GIMP Gradient\n1\n$row\n$row")
        invalid("GIMP Gradient\n2\n$row\n$row")
        invalid("GIMP Gradient\nName: x\u0000y\n1\n$row")
        invalid("GIMP Gradient\nName: x\ty\n1\n$row")
        invalid("GIMP Gradient\nName: x\nName: y\n1\n$row")
        invalid("GIMP Palette\n1\n$row")
        file.writeBytes("GIMP Gradient\nName: ".toByteArray() + 0xc0.toByte() + "\n1\n$row".toByteArray())
        assertFailsWith<FileFailure> { readGradient(file) }
        file.writeText("GIMP Gradient\n1\n$row" + " ".repeat(256 * 1024))
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { readGradient(file) }.issue)
    }

    @Test
    fun `invalid edits and wrong extensions cannot replace the original`() {
        writeGradient(file, stops)
        val original = file.readText()
        for (bad in listOf(
            emptyList(), stops.take(1), stops.reversed(), stops + stops.last(),
            List(65) { GradientColorStop(it / 64f, 0) },
        )) {
            assertFalse(canExportGradient(bad))
            assertFailsWith<FileFailure> { writeGradient(file, bad) }
        }
        for (bad in listOf(Float.NaN, Float.NEGATIVE_INFINITY, -0.1f, 1.1f, 0.1251f)) {
            val changed = stops.toMutableList().apply {
                val i = if (bad < 0f) 0 else if (bad > 1f) lastIndex else 1
                set(i, GradientColorStop(bad, 0))
            }
            assertFalse(canExportGradient(changed))
            assertFailsWith<FileFailure> { writeGradient(file, changed) }
        }
        assertFailsWith<FileFailure> { writeGradient(File(directory, "wrong.gpl"), stops) }
        assertEquals(listOf(file), directory.listFiles()?.toList())
        assertEquals(original, file.readText())
        val wrong = file.copyTo(File(directory, "wrong.gpl"))
        assertEquals(FileError.EXTENSION, assertFailsWith<FileFailure> { readGradient(wrong) }.issue)
    }

    private fun invalid(text: String) {
        file.writeText(text)
        val expected = assertFailsWith<FileFailure> { readGradient(file) }.issue
        assertEquals(expected, assertFailsWith<FileFailure> { readNamedGradient(file) }.issue)
    }
}
