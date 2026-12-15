/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MyPaintOrderConfTest {

    @Test
    fun `parses groups and maps brush paths case insensitively`() {
        val conf = MyPaintOrderConf.parse(
            """
            # this file saves brush groups and order
            Group: Tone
            tone/Sketch_Pencil_1
            tone/Black_Pencil
            Group: Inks
            inks/Ink_1
            """.trimIndent().toByteArray(),
        )
        assertEquals(listOf("tone/sketch_pencil_1", "tone/black_pencil"), conf.groups["Tone"])
        assertEquals(listOf("inks/ink_1"), conf.groups["Inks"])
        assertEquals("Tone", conf.groupFor("tone/Sketch_Pencil_1"))
        assertEquals("Tone", conf.groupFor("tone\\Sketch_Pencil_1.MYB"))
        assertEquals("Inks", conf.groupFor("./inks/Ink_1"))
        assertNull(conf.groupFor("missing/Brush"))
    }

    @Test
    fun `ignores comments blanks BOM and entries before the first group`() {
        val conf = MyPaintOrderConf.parse(
            ("\uFEFF# comment\r\n" +
                "orphan/Brush\r\n" +
                "\r\n" +
                "Group: Tone\r\n" +
                "tone/A\r\n" +
                "tone/A\r\n" +
                "tone/B\r\n").toByteArray(),
        )
        assertEquals(listOf("tone/a", "tone/b"), conf.groups["Tone"])
        assertNull(conf.groupFor("orphan/Brush"))
        assertEquals("Tone", conf.groupFor("tone/A"))
    }

    @Test
    fun `first group wins when a brush is listed in multiple groups`() {
        val conf = MyPaintOrderConf.parse(
            """
            Group: First
            shared/Brush
            Group: Second
            shared/Brush
            """.trimIndent().toByteArray(),
        )
        assertEquals("First", conf.groupFor("shared/Brush"))
        assertEquals(listOf("shared/brush"), conf.groups["Second"])
    }

    @Test
    fun `falls back to latin1 for old windows order conf files`() {
        val bytes = "Group: Café\nbrushes/Pinceau".toByteArray(Charsets.ISO_8859_1)
        val conf = MyPaintOrderConf.parse(bytes)
        assertEquals(listOf("brushes/pinceau"), conf.groups["Café"])
        assertEquals("Café", conf.groupFor("brushes/Pinceau"))
    }

    @Test
    fun `normalizes brush keys`() {
        assertEquals("classic/pencil", MyPaintOrderConf.normalizeBrushKey(" ./classic\\Pencil.MYB "))
        assertNull(MyPaintOrderConf.normalizeBrushKey("  "))
        assertNull(MyPaintOrderConf.normalizeBrushKey("/"))
    }

    @Test
    fun `recognizes png header only`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0)
        assertTrue(MyPaintOrderConf.isPng(png))
        assertFalse(MyPaintOrderConf.isPng(png.copyOf(7)))
        assertFalse(MyPaintOrderConf.isPng("RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.US_ASCII)))
    }
}
