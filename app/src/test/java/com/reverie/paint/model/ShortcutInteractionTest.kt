/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.*
import org.junit.Test

class ShortcutInteractionTest {
    private val zoom = ShortcutZoom()
    private fun step(
        scale: Float = 1f, x: Float = 0f, y: Float = 0f,
        increase: Boolean = true, repeat: Boolean = false,
    ) = zoom.step(scale, 37f, x, y, 1000, 600, 2000, increase, repeat)

    @Test fun `zoom preserves the document point even after rotation pan and pointer jitter`() {
        zoom.point(700f, 50f, 1000, 600)
        var s = step(x = 72f, y = 15f)!!
        zoom.point(113f, 286f, 1000, 600)
        repeat(18) {
            assertEquals(37f, s.rotation, 0f)
            assertEquals(128f, (200f - s.panX) / s.zoom, .001f)
            assertEquals(-265f, (-250f - s.panY) / s.zoom, .001f)
            s = step(s.zoom, s.panX, s.panY, increase = it < 10, repeat = true)!!
        }
        assertEquals(77.4f, step()!!.panX, .001f)
    }

    @Test fun `out of bounds expired and stale contacts fall back to the view center`() {
        zoom.point(50f, 20f, 1000, 600, 100)
        assertEquals(24f, step(x = 20f)!!.panX, .001f)
        zoom.point(50f, 20f, 1000, 600, 1900)
        assertEquals(90f, step()!!.panX, .001f)
        zoom.leave()
        assertEquals(0f, step()!!.panX, 0f)
        zoom.point(200f, 500f, 800, 600)
        assertEquals(0f, step()!!.panX, 0f)
        zoom.point(-1f, 20f, 1000, 600)
        assertEquals(0f, step()!!.panX, 0f)
        zoom.reset()
        assertNull(step(repeat = true))
        assertNull(step(scale = Float.NaN))
    }

    @Test fun `zoom limits compensate by the applied ratio and never reverse a pinch`() {
        zoom.point(800f, 200f, 1000, 600)
        assertNull(step(17f))
        assertNull(step(.05f, increase = false))
        val atMax = step(15f)!!
        assertEquals(16f, atMax.zoom, 0f)
        assertEquals(-20f, atMax.panX, .001f)
        assertEquals(.1f, step(.11f, increase = false)!!.zoom, .001f)
    }

    @Test fun `all built-in filters and controls have unique bindings and safe defaults`() {
        val definitions = ALL_SHORTCUT_DEFINITIONS
        val extra = definitions.filter { it.added }
        assertEquals(53, extra.size)
        assertEquals(
            setOf("guide_show", "guide_symmetry", "guide_perspective", "guide_assist", "guide_close_panel"),
            extra.map { it.id }.filter { it.startsWith("guide_") }.toSet(),
        )
        assertTrue(extra.all { it.defaultKeys.isEmpty() })
        val filters = definitions.filter { it.category == ShortcutCategory.FILTERS }
        assertEquals(46, filters.size)
        assertEquals(36, filters.count { !it.id.startsWith("filter_cat_") && it.section != ShortcutSection.FILTER_CONTROLS })
        assertTrue(filters.all { it.repeat == ShortcutRepeat.NONE })
        assertFalse(findShortcutDefinition("filter_compare")!!.stylusBindable)
        ShortcutPreset.entries.forEach { preset ->
            val bindings = shortcutPresetOverrides(preset)
            DragKey.entries.forEach { assertNull(findShortcutDefinitionForKey(bindings, it.key)) }
        }
    }

    @Test fun `legacy shading entries are ignored without losing other shortcuts`() {
        val kept = mapOf("undo" to listOf("F3"), "plugin_sc:action:org.demo.p:shade" to listOf("F4"))
        val legacy = kept + mapOf("guide_shading" to listOf("F5"), "tool_shading_assist" to listOf("F6"))
        assertEquals(kept, decodeShortcutBindings(encodeShortcutBindings(legacy)))
        assertNull(Tool.fromIdOrNull("shading_assist"))
        assertFalse(QuickActionCatalog.isPersistedActionIdAllowed("shading_assist"))
        assertFalse(QuickActionCatalog.isPersistedActionIdAllowed("guide_shading"))
    }

    @Test fun `transferring one shortcut preserves the other keys and can be reversed`() {
        val target = findShortcutDefinition("filter_color_balance")!!
        val moved = replaceShortcutKeys(emptyMap(), target, listOf("Ctrl + Y", "LeftCtrl+Y"))
        assertEquals(listOf("LeftCtrl + LeftShift + Z"), moved["redo"])
        assertEquals(listOf("Ctrl + Y"), moved[target.id])
        assertEquals("redo", findShortcutDefinitionForKey(moved, "shift+ctrl+z")?.id)
        assertEquals(target.id, findShortcutDefinitionForKey(moved, "Y + Ctrl")?.id)
        val redo = findShortcutDefinition("redo")!!
        val restored = replaceShortcutKeys(moved, redo, redo.defaultKeys)
        assertFalse(restored.containsKey(redo.id))
        assertTrue(resolveShortcutKeys(restored, target).isEmpty())
    }

    @Test fun `an explicit off overrides inheritance and an override stays local to one tool`() {
        val map = mapOf("global:ALT" to DragAction.SIZE, "eraser:ALT" to DragAction.OFF)
        assertEquals(DragAction.SIZE, DragKey.ALT.resolve(map, "brush"))
        assertEquals(DragAction.OFF, DragKey.ALT.resolve(map, "eraser"))
        assertEquals(DragAction.PICK, DragKey.ALT.resolve(emptyMap(), "eraser"))
        assertEquals(DragKey.ZOOM, DragKey.forKey("Space + LeftCtrl"))
        assertNull(DragKey.forKey("Shift+R"))
    }
}
