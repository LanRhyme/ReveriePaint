// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core.brushstore

import org.junit.Assert.assertEquals
import org.junit.Test

class BrushFileNamesTest {
    @Test
    fun `UTF-8 prefixes leave even multibyte characters whole at the boundary`() {
        val label = "aé字🖌"
        val bytes = listOf("", "a", "a", "aé", "aé", "aé", "aé字", "aé字", "aé字", "aé字", label)
        bytes.forEachIndexed { limit, expected -> assertEquals(expected, label.takeBrushBytes(limit)) }
    }

    @Test
    fun `reserve checks the name that will actually be written ignoring case`() {
        val stem = "X".repeat(247)
        val names = BrushIdentity.DisplayNames(setOf(stem.lowercase()))
        val first = names.reserve(stem + "π", "Pack.bundle")
        assertEquals("X".repeat(240) + " (Pack)", first)
        val second = names.reserve(stem + "ø", "Pack.bundle")
        assertEquals("X".repeat(238) + " (Pack) 2", second)
    }
}
