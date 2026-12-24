// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import com.reverie.paint.ui.create.CanvasPresetItem
import com.reverie.paint.ui.create.CreateCanvasMode
import com.reverie.paint.ui.create.CustomPresetManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinitePresetTest {
    private val screen = CanvasPresetItem(name = "Screen", width = 1080, height = 2400)
    private val infinite = screen.copy(id = "sys_infinite", name = "Infinite", isInfinite = true)

    @Test fun `same frame selects only the active canvas kind`() {
        assertTrue(screen.matches(1080, 2400, 300, false))
        assertFalse(infinite.matches(1080, 2400, 300, false))
        assertFalse(screen.matches(1080, 2400, 300, true))
        assertTrue(infinite.matches(1080, 2400, 300, true))
        assertTrue(infinite.matches(2400, 1080, 600, true))
        assertFalse(infinite.copy(isCustom = true).matches(2400, 1080, 600, true))
    }

    @Test fun `infinite and animation are exclusive and a regular preset returns to fixed`() {
        assertEquals(CreateCanvasMode.Infinite, CreateCanvasMode.Animation.select(infinite))
        assertEquals(CreateCanvasMode.Fixed, CreateCanvasMode.Infinite.select(screen))
        assertEquals(CreateCanvasMode.Animation, CreateCanvasMode.Animation.select(screen))
        assertEquals(CreateCanvasMode.Infinite, CreateCanvasMode.Fixed.select(infinite))
    }

    @Test fun `custom presets retain the mode while legacy dimensions are fixed`() {
        val legacy = """[{"name":"A","width":1080,"height":2400}]"""
        val old = CustomPresetManager.decode(legacy).single()
        assertFalse(old.isInfinite)
        val saved = listOf(old, infinite.copy(isCustom = true, width = 640, height = 480, defaultPpi = 144))
        val encoded = CustomPresetManager.encode(saved)
        assertEquals(saved, CustomPresetManager.decode(encoded))
    }
}
