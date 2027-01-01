// SPDX-License-Identifier: GPL-3.0-or-later

package com.reverie.paint.core

import com.reverie.paint.core.brushstore.BrushIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BrushThumbCacheTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `built-in MyPaint icon reopens the packaged preview for both decode passes`() {
        val preset = folder.newFile("a) Pencil.MYB")
        val id = BrushIdentity.builtinId("a) Pencil")
        val reader = requireNotNull(BrushThumbCache.thumbnailReader(id, preset) { it.byteInputStream() })
        repeat(2) {
            assertEquals("paintoppresets/a) Pencil_prev.png", reader().bufferedReader().use { it.readText() })
        }
    }

    @Test
    fun `local MyPaint preview wins for both built-in and imported presets`() {
        val preset = folder.newFile("pen.myb")
        folder.newFile("pen_prev.png").writeText("local")
        for (key in listOf(BrushIdentity.builtinId("pen"), BrushIdentity.newImportedId())) {
            val reader = requireNotNull(BrushThumbCache.thumbnailReader(key, preset) { error("read asset") })
            assertEquals("local", reader().bufferedReader().use { it.readText() })
        }
    }

    @Test
    fun `a missing preview never borrows a matching name from a different brush`() {
        val preset = folder.newFile("pen.myb")
        for (key in listOf(BrushIdentity.newImportedId(), BrushIdentity.builtinId("other"), "pen")) {
            assertNull(BrushThumbCache.thumbnailReader(key, preset) { error("read asset") })
        }
        assertNull(BrushThumbCache.thumbnailReader(BrushIdentity.builtinId("pen"), preset, null))
    }

    @Test
    fun `invalid decode size does not poison a later request`() {
        val key = BrushIdentity.newImportedId()
        val preset = folder.newFile("empty.myb")
        assertNull(BrushThumbCache.getFromFile(key, preset.path, maxPx = 0))
        assertNull(BrushThumbCache.getFromFile(key, preset.path, maxPx = -1))
        assertEquals(false, BrushThumbCache.isMarkedEmpty(key))
    }

    @Test
    fun `KPP always reads the embedded thumbnail`() {
        val preset = folder.newFile("pen.kpp").apply { writeText("embedded") }
        folder.newFile("pen_prev.png").writeText("other")
        val key = BrushIdentity.builtinId("pen")
        val reader = requireNotNull(BrushThumbCache.thumbnailReader(key, preset) { error("read asset") })
        assertEquals("embedded", reader().bufferedReader().use { it.readText() })
    }
}
