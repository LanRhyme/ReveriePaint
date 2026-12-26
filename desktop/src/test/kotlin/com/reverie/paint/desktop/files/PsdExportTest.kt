// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.readPsd
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PsdExportTest {
    private val directory = Files.createTempDirectory("画板🍃").toFile()
    private val file = File(directory, "光影🌈.PSD")

    @AfterTest
    fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    @Test
    fun `export the requested resolution and leave no file on invalid DPI`() {
        assertTrue(Core.newDocument(2, 1))
        val failure = assertFailsWith<FileFailure> { exportPsd(file, 1201) }
        assertEquals(FileError.LIMIT, failure.issue)
        assertTrue(directory.listFiles()!!.isEmpty())
        exportPsd(file, 600)
        assertEquals(600, readPsd(file, archiveCodec.limits) {}.dpi)
    }

    @Test
    fun `a layered export reopens as a copy with the original stack and engine projection`() {
        val layers = listOf(
            LayerInfo(0, "底", true, 255, alphaLocked = true),
            LayerInfo(0, "纸🌈", true, 141, blendMode = "multiply"),
            LayerInfo(0, "隐藏", false, 51, locked = true, blendMode = "hard_light"),
        )
        val pixels = arrayOf(
            intArrayOf(0x00010203, 0xff80aa44.toInt(), 0x60ffaa00),
            intArrayOf(0x80112233.toInt(), 0x70001122, 0x00012345),
            intArrayOf(0x33556677, 0x12345678, -1),
        )
        assertTrue(Core.replaceDocument(3, 1, layers, pixels, 1))
        val before = Core.info()
        val merged = IntArray(3)
        assertTrue(Core.render(merged))
        exportPsd(file)
        assertEquals(before, Core.info())

        val preview = file.readBytes().takeLast(12).map { it.toInt() and 255 }
        for (i in merged.indices) {
            val alpha = merged[i] ushr 24
            assertEquals(alpha, preview[9 + i])
            for (channel in 0..2) {
                val color = (merged[i] ushr (16 - 8 * channel)) and 255
                assertEquals(255 - ((255 - color) * alpha + 127) / 255, preview[channel * 3 + i])
            }
        }

        Core.closeDocument()
        assertFalse(DocumentFiles.open(file))
        val restored = Core.info()
        assertEquals(layers, restored.layers.map { it.copy(id = 0) })
        assertEquals(1, restored.active)
        val result = IntArray(3)
        for (index in layers.indices) {
            assertTrue(Core.readLayer(index, result))
            assertContentEquals(pixels[index], result)
        }
        assertTrue(Core.render(result))
        assertContentEquals(merged, result)
        val saved = file.readBytes()
        assertEquals(FileError.SAVE_COPY, assertFailsWith<FileFailure> { exportPsd(file) }.issue)
        assertContentEquals(saved, file.readBytes())
    }

    @Test
    fun `never replace nonempty files even with unknown content but accept an empty placeholder`() {
        assertTrue(Core.newDocument(2, 1))
        val original = byteArrayOf(1, 2, 3)
        file.writeBytes(original)
        assertEquals(FileError.SAVE_COPY, assertFailsWith<FileFailure> { exportPsd(file) }.issue)
        assertContentEquals(original, file.readBytes())
        assertEquals(FileError.EXTENSION, assertFailsWith<FileFailure> { exportPsd(File(directory, "x.ora")) }.issue)
        file.writeBytes(ByteArray(0))
        exportPsd(file)
        assertEquals("8BPS", file.readBytes().decodeToString(0, 4))
        assertEquals(listOf(file), directory.listFiles()?.toList())
    }

    @Test
    fun `an unsupported layer name leaves no partial files or modified engine state`() {
        assertTrue(Core.newDocument(2, 2))
        assertTrue(Core.renameLayer(Core.info().active, "bad\u0000name"))
        val before = Core.info()
        assertFailsWith<FileFailure> { exportPsd(file) }
        assertEquals(before, Core.info())
        assertTrue(directory.listFiles()!!.isEmpty())
    }
}
