/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import com.reverie.paint.model.plugin.PluginPermission.*
import org.junit.Assert.*
import org.junit.Test

class PluginShortcutPolicyTest {
    private val policy = PluginShortcutPolicy

    @Test fun `every built-in requires an explicit policy and dynamic plugin commands never qualify`() {
        val ids = ALL_SHORTCUT_DEFINITIONS.map { it.id }
        assertEquals(ids, policy.definitions.keys.toList())
        assertEquals(ids.toSet(), policy.permissions.keys)
        assertTrue(policy.permissions.values.all { DOCUMENT_META in it })
        for (id in listOf("plugin_sc:action:my.plugin:undo", "open_filter:color", "UNDO", "")) {
            assertFalse(id in policy.definitions)
            assertFalse(id in policy.permissions)
        }
    }

    @Test fun `basic view and panel actions do not require destructive permissions`() {
        for (id in listOf("zoom_100", "tool_brush", "panel_layers", "rotate_reset", "guide_close_panel")) {
            assertNull(policy.missing(id, setOf(DOCUMENT_META)))
            assertEquals(DOCUMENT_META, policy.missing(id, setOf(LAYER_WRITE)))
        }
    }

    @Test fun `shortcut routing does not bypass existing domain permissions`() {
        val routes = mapOf(
            "save_document" to "document.save",
            "canvas_resize" to "canvas.resize",
            "canvas_adjust" to "canvas.crop",
            "tool_crop" to "canvas.crop",
            "layer_pick" to "layers.setActive",
            "selection_expand" to "selection.grow",
            "layer_to_selection" to "selection.fromLayer",
            "layer_delete" to "layers.remove",
            "brush_size_inc" to "brush.setSize",
            "brush_opacity_inc" to "brush.setOpacity",
            "filter_recent_apply" to "filter.apply",
            "undo" to "undo",
            "anim_new" to "animation.keyframe.add",
            "guide_symmetry" to "guide.set",
            "guide_assist" to "guide.set",
            "brush_fav" to "brush.presets.update",
        )
        for ((id, method) in routes) {
            val permission = requireNotNull(PLUGIN_METHOD_PERMISSIONS[method])
            assertEquals(id, permission, policy.missing(id, setOf(DOCUMENT_META)))
            assertNull(id, policy.missing(id, setOf(DOCUMENT_META, permission)))
        }
        for (id in listOf("cut", "selection_erase", "selection_sample", "selection_add")) {
            assertEquals(LAYER_WRITE, policy.missing(id, setOf(DOCUMENT_META, SELECTION_WRITE)))
            assertEquals(SELECTION_WRITE, policy.missing(id, setOf(DOCUMENT_META, LAYER_WRITE)))
        }
    }

    @Test fun `held input follows native speeds and cannot repeat destructive single presses`() {
        val repeats = PluginShortcutRepeats()
        fun run(id: String, now: Long, held: Boolean = true, enabled: Boolean = true, plugin: String = "a") =
            repeats.reject(plugin, policy.definitions.getValue(id), held, enabled, now)
        assertNull(run("undo", 0, held = false))
        assertEquals("repeat throttled", run("undo", 199))
        assertNull(run("undo", 199, plugin = "b"))
        assertNull(run("undo", 200))
        assertNull(run("brush_size_inc", 201, held = false))
        assertEquals("repeat throttled", run("brush_size_inc", 250))
        assertNull(run("brush_size_inc", 251))
        assertEquals("repeat disabled", run("brush_size_inc", 400, enabled = false))
        assertEquals("repeat disabled", run("layer_delete", 402))
        assertNull(run("layer_delete", 403, held = false))
        repeats.clear()
        assertNull(run("undo", 205))
    }
}
