// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PsdImportTest {
    private val directory = Files.createTempDirectory("分层🌈").toFile()
    private val input = File(directory, "照片🪷.PSD")

    @AfterTest
    fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    @Test
    fun `PSD imports as a copy and retains both layers in editable projects`() {
        assertTrue("psd" in DocumentFiles.openExtensions)
        assertFalse("psd" in DocumentFiles.projectExtensions)
        assertTrue("psd" in DocumentFiles.exportExtensions)
        assertFalse("psd" in DocumentFiles.imageExtensions)
        input.writeBytes(sample)
        assertFalse(DocumentFiles.open(input))
        assertLayers()
        assertFailsWith<IOException> { DocumentFiles.save(input) }
        assertFailsWith<IOException> { DocumentFiles.export(input) }
        assertContentEquals(sample, input.readBytes())
        val exported = directory.resolve("分层副本 ⛅.psd")
        DocumentFiles.export(exported)
        Core.closeDocument()
        assertFalse(DocumentFiles.open(exported))
        assertLayers()
        for (ext in DocumentFiles.projectExtensions) {
            val copy = File(directory, "副本.$ext")
            DocumentFiles.save(copy)
            Core.closeDocument()
            assertTrue(DocumentFiles.open(copy))
            assertLayers()
        }
    }

    @Test
    fun `unsupported layers and even a truncated preview leave the native document untouched`() {
        input.writeBytes(sample)
        assertFalse(DocumentFiles.open(input))
        val before = Core.info()
        val clipped = sample.copyOf().apply { this[0xa9] = 1 }
        for (invalid in listOf(clipped, sample.copyOf(sample.size - 1))) {
            input.writeBytes(invalid)
            assertFailsWith<IOException> { DocumentFiles.open(input) }
            assertEquals(before, Core.info())
            assertLayers()
        }
    }

    private fun assertLayers() {
        val info = Core.info()
        assertEquals(6, info.width)
        assertEquals(4, info.height)
        assertEquals(1, info.active)
        val layers = listOf("Bottom", "Top").map { LayerInfo(0, it, true, 255, alphaLocked = true) }
        assertEquals(layers, info.layers.map { it.copy(id = 0) })
        val pixels = IntArray(24)
        assertTrue(Core.readLayer(0, pixels))
        assertContentEquals(IntArray(24) { 0xff1090ee.toInt() }, pixels)
        assertTrue(Core.readLayer(1, pixels))
        val top = IntArray(24) { if (it / 6 in 1..2 && it % 6 in 1..3) 0x80ff8000.toInt() else 0 }
        assertContentEquals(top, pixels)
    }

    // ImageMagick 7, -depth 8 -type TrueColorAlpha -endian MSB -compress RLE.
    // Solid 6x4 blue with a translucent 3x2 orange patch at (1,1).
    private val sample = Base64.getMimeDecoder().decode(
        """
        OEJQUwABAAAAAAAAAAQAAAAEAAAABgAIAAMAAAAAAAAAAAAAASIAAAEa//4AAAAAAAAAAAAAAAQAAAAGAAQAAAAAABYA
        AQAAABYAAgAAABb//wAAABY4QklNbm9ybf8AAQAAAAAQAAAAAAAAAAAGQm90dG9tAAAAAAEAAAABAAAAAwAAAAQABAAA
        AAAADAABAAAADAACAAAADP//AAAADDhCSU1ub3Jt/wABAAAAAAwAAAAAAAAAAANUb3AAAQADAAMAAwAD+xCA+xCA+xCA
        +xCAAAEAAwADAAMAA/uQgPuQgPuQgPuQgAABAAMAAwADAAP77oD77oD77oD77oAAAQADAAMAAwAD+/+A+/+A+/+A+/+A
        AAEAAwAD/v+A/v+AAAEAAwAD/oCA/oCAAAEAAwAD/gCA/gCAAAEAAwAD/oCA/oCAAAAAAAABAAMACAAIAAMAAwAIAAgA
        AwADAAgACAADAAMAAwADAAP7EIAAEP6IARAQgAAQ/ogBEBCA+xCA+5CAAJD+iAGQkIAAkP6IAZCQgPuQgPvugADu/ncB
        7u6AAO7+dwHu7oD77oD7/4D7/4D7/4D7/4A=
        """,
    )
}
