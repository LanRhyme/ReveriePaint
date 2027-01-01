// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.DesktopBrushAssetStore
import com.reverie.paint.desktop.StampImport
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AbrTipFilesTest {
    @Test
    fun sampledMasksRetainOrderAndCoverageAcrossBothLibraries() {
        val samples = record() + record(depth = 16, pixels = byteArrayOf(0, 0, -128, -128, -1, -1)) +
            record(pixels = byteArrayOf(-1, -1, -1))
        file.writeBytes(modern(blocks = section("samp", samples)))
        val named = directory.resolve("Named.ABR").apply { writeBytes(legacy(2)) }
        val sources = listOf(file, named)
        val decoded = sources.flatMap(::readTips)
        assertEquals(4, decoded.size)
        assertEquals(null, StampImport.read(sources, 3))
        val stamps = checkNotNull(StampImport.read(sources, 4)).batch
        assertEquals(decoded.map { it.name }, stamps.entries.map { it.name })
        assertEquals(.42f, stamps.entries.last().spacing)
        fun tips() = DesktopBrushAssetStore(directory, "brushes", false) { null }
        val installed = tips().installBatch(sources + file)
        assertEquals(decoded.map { it.name }, installed.map { it.label })
        assertEquals(installed, tips().installBatch(sources))
        val patterns = DesktopBrushAssetStore(directory, "patterns", true) { null }
        assertEquals(FileError.EXTENSION, assertFailsWith<FileFailure> { patterns.installBatch(sources) }.issue)
        for (source in sources) assertTrue(source.delete())
        val reopened = tips()
        assertEquals(installed.associate { it.filename to it.label }, reopened.restore())
        for ((asset, sample) in installed.zip(decoded)) {
            val image = reopened.image(asset.filename)
            assertContentEquals(sample.mask, readImageTip(image, asset.label).mask)
        }
    }

    private val directory = Files.createTempDirectory("采样🪶").toFile()
    private val file = File(directory, "炭笔.abr")

    @AfterTest
    fun close() {
        directory.deleteRecursively()
    }

    @Test
    fun `v1 and v2 sampled brushes retain density spacing and UTF16 names`() {
        for (version in 1..2) {
            file.writeBytes(legacy(version))
            val tip = readTips(file).single()
            assertEquals(if (version == 1) "炭笔 1" else "石墨🎨", tip.name)
            assertEquals(.42f, tip.spacing)
            assertEquals(3 to 1, tip.width to tip.height)
            assertContentEquals(byteArrayOf(0, 127, -1), tip.mask)
        }
        val short = legacy(2).dropLast(1).toByteArray()
        file.writeBytes(short)
        assertFailsWith<FileFailure> { readTips(file) }
    }

    @Test
    fun `modern samples honor both headers padding and raw or PackBits densities`() {
        val packed16 = byteArrayOf(0, 7, 5, 0, 0, 0x40, 0, -128, 0)
        for (version in listOf(6, 7, 8, 9, 10)) for (subversion in 1..2) {
            val first = record(subversion, depth = 16, compression = 1, pixels = packed16)
            val second = record(subversion, compression = 1, pixels = byteArrayOf(0, 2, -2, 91), pad = false)
            val samples = first + second
            val blocks = section("desc", byteArrayOf(1, 2, 3)) + section("patt", byteArrayOf(4, 5))
            file.writeBytes(modern(version, subversion, blocks + section("samp", samples)))
            val tips = readTips(file)
            assertEquals(listOf("炭笔 1", "炭笔 2"), tips.map { it.name })
            assertContentEquals(byteArrayOf(0, -128, -1), tips[0].mask)
            assertContentEquals(byteArrayOf(91, 91, 91), tips[1].mask)
            assertTrue(tips.all { it.spacing == .25f && it.angle == 0f })
        }
    }

    @Test
    fun `a raw 16 bit tip uses Photoshop full scale and a large mask reduces proportionally`() {
        val first = record(depth = 16, pixels = byteArrayOf(0x20, 0, 0x40, 0, -1, -1))
        val second = record(width = 2048, height = 2, pixels = ByteArray(4096) { 42 })
        file.writeBytes(modern(blocks = section("samp", first + second)))
        val tips = readTips(file)
        assertContentEquals(byteArrayOf(64, -128, -1), tips.first().mask)
        assertEquals(512 to 1, tips.last().width to tips.last().height)
        assertContentEquals(ByteArray(512) { 42 }, tips.last().mask)
        assertTrue(file.delete())
    }

    @Test
    fun `count limit spans sections and overflows fail the whole import`() {
        val single = record()
        val many = bytes { repeat(64) { write(single) } }
        file.writeBytes(modern(blocks = section("samp", many)))
        assertEquals(64, readTips(file).size)
        file.appendBytes(section("samp", single))
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { readTips(file) }.issue)
        file.writeBytes(modern(blocks = section("samp", record(width = 8192, height = 8192))))
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { readTips(file) }.issue)
    }

    @Test
    fun `reject bad lengths unsupported samples and PackBits rows that would need repair`() {
        val first = record()
        for (bad in listOf(
            record(depth = 1), record(depth = 32), record(compression = 7), record(width = 0),
            record(pixels = byteArrayOf(1, 2)), record(pixels = ByteArray(3)),
            record(compression = 1, pixels = byteArrayOf(0, 2, -1, 2)),
            record(compression = 1, pixels = byteArrayOf(0, 2, -3, 2)),
            record(compression = 1, pixels = byteArrayOf(0, 2, 5, 2)),
            record(compression = 1, depth = 16, pixels = byteArrayOf(0, 2, -2, -1)),
            bytes { writeInt(-1) } + first,
        )) {
            file.writeBytes(modern(blocks = section("samp", first + bad)))
            assertFailsWith<FileFailure> { readTips(file) }
        }
        val samples = section("samp", first)
        for (bad in listOf(
            modern(11, 2, samples), modern(6, 3, samples), modern(blocks = section("desc", first)),
            modern(blocks = samples.copyOf(samples.size - 1)), byteArrayOf(0x50, 0x4b, 3, 4),
        )) {
            file.writeBytes(bad)
            assertFailsWith<FileFailure> { readTips(file) }
        }
    }

    private fun bytes(write: DataOutputStream.() -> Unit): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { it.write() }
        return buffer.toByteArray()
    }

    private fun legacy(version: Int) = bytes {
        val payload = bytes {
            writeInt(0)
            writeShort(42)
            if (version == 2) {
                val title = "石墨🎨\u0000"
                writeInt(title.length)
                write(title.toByteArray(Charsets.UTF_16BE))
            }
            write(ByteArray(9))
            write(bounds(3, 1, 8, 0))
            write(byteArrayOf(0, 127, -1))
        }
        writeShort(version)
        writeShort(1)
        writeShort(2)
        writeInt(payload.size)
        write(payload)
    }

    private fun modern(version: Int = 10, subversion: Int = 2, blocks: ByteArray) = bytes {
        writeShort(version)
        writeShort(subversion)
        write(blocks)
    }

    private fun section(name: String, data: ByteArray) = bytes {
        writeBytes("8BIM$name")
        writeInt(data.size)
        write(data)
        if (data.size % 2 == 1) writeByte(0)
    }

    private fun record(
        subversion: Int = 2,
        width: Int = 3,
        height: Int = 1,
        depth: Int = 8,
        compression: Int = 0,
        pixels: ByteArray = byteArrayOf(0, 1, -1),
        pad: Boolean = true,
    ) = bytes {
        val uuid = "651a909c-f537-44e2-ad1e-6d6aa0c2f01c"
        val payload = bytes {
            writeByte(uuid.length)
            writeBytes(uuid)
            write(ByteArray(if (subversion == 1) 10 else 264))
            write(bounds(width, height, depth, compression))
            write(pixels)
        }
        writeInt(payload.size)
        write(payload)
        if (pad) repeat((4 - payload.size % 4) % 4) { writeByte(0) }
    }

    private fun bounds(width: Int, height: Int, depth: Int, compression: Int) = bytes {
        writeInt(0)
        writeInt(0)
        writeInt(height)
        writeInt(width)
        writeShort(depth)
        writeByte(compression)
    }
}
