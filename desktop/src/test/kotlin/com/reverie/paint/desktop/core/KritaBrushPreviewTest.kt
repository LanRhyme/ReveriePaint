// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class KritaBrushPreviewTest {
    @AfterTest fun close() = Core.closeDocument()

    @Test fun previewsRequireAValidDocumentAndParameters() {
        val name = "Basic_circle.kpp"
        Core.closeDocument()
        assertNull(Core.renderPresetPreview(name, floatArrayOf(), ""))
        assertTrue(Core.newDocument(20, 20, 0))
        assertNull(Core.renderPresetPreview("../$name", floatArrayOf(), ""))
        assertNull(Core.renderPresetPreview(name, floatArrayOf(3f), ""))
        assertNull(Core.renderPresetPreview(name, FloatArray(5) { Float.NaN }, ""))
        assertNull(Core.renderPresetPreview(name, floatArrayOf(), "mask=3"))
        if (!Core.hasKritaBrushes()) assertNull(Core.renderPresetPreview(name, floatArrayOf(), ""))
        assertFalse(Core.info().canUndo)
    }

    @Test fun everyBundledPreviewPreservesSelectionAndDocumentHistory() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(64, 32, 0))
        assertTrue(Core.fill(0, 0, 0xffaa22bb.toInt()))
        assertTrue(Core.addLayer("Temporary"))
        assertTrue(Core.undo())
        assertTrue(Core.setSelection(6, 5, 15, 19))
        assertNotNull(Core.loadKritaPreset("b)_Basic-5_Size_Opacity.kpp"))
        val before = Core.info()
        val settings = Core.presetDynamics()
        assertTrue(before.canRedo)
        val original = IntArray(64 * 32).also { assertTrue(Core.render(it)) }
        for (name in Core.presetNames) {
            val pixels = assertNotNull(Core.renderPresetPreview(name, floatArrayOf(), ""), name)
            assertEquals(360 * 56 * 4, pixels.size, name)
            assertTrue(pixels.any { it != 0.toByte() }, "Blank preview for $name")
        }
        assertEquals(settings, Core.presetDynamics())
        assertEquals(before, Core.info())
        assertContentEquals(original, IntArray(original.size).also { assertTrue(Core.render(it)) })
        assertTrue(Core.redo())
    }

    @Test fun appliedEditsAreVisibleAndPreviewsCannotInterruptInput() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(64, 32, 0))
        val name = "Basic_circle.kpp"
        assertNotNull(Core.loadKritaPreset(name))
        fun strip(size: Float) = assertNotNull(Core.renderPresetPreview(
            name, floatArrayOf(size, 1f, 1f, 0f, .1f), "",
        )).count { it != 0.toByte() }
        assertTrue(strip(256f) > strip(2f))
        assertTrue(Core.beginPresetStroke(5f, 6f, 1f, -1, 8f, 1f, 0f, .1f, false, floatArrayOf()))
        assertNull(Core.renderPresetPreview("Basic_mix.kpp", floatArrayOf(), ""))
        assertTrue(Core.endStroke())
        assertTrue(Core.undo())
    }
}
