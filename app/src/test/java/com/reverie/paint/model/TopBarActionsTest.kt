/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import com.reverie.paint.model.workspace.StudioTopAction
import com.reverie.paint.model.workspace.moveTopBarAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TopBarActionsTest {
    private fun choices(selected: List<String> = emptyList(), category: ShortcutCategory? = null) =
        QuickActionCatalog.availableActionIds(category, selected + TopBarActions.fixedIds, TopBarActions.commonIds())

    @Test
    fun `shared default bar keeps the existing painting commands in order`() {
        val ids = StudioTopAction.entries.map { it.id }
        assertEquals(
            listOf(
                "reset_view", "zoom_out", "zoom_in", "rotate_ccw", "rotate_cw", "flip_h", "flip_v",
                "lock_view", "pick_color", "swap_color", "new_layer",
            ),
            ids,
        )
        assertTrue(ids.all { QuickAction.fromId(it) != null })
    }

    @Test
    fun `new and cleared layouts have no custom actions`() {
        assertTrue(FloatingUiConfig().topBarActionIds.isEmpty())
        assertTrue(TopBarActions.restore(null).isEmpty())
        assertTrue(TopBarActions.restore("").isEmpty())
        assertTrue(TopBarActions.restore("  , ,invalid,undo,redo").isEmpty())
    }

    @Test
    fun `legacy enum ids retain their order and skip duplicate or invalid entries`() {
        assertEquals(
            listOf("lock_view", "flip_h", "clear_layer", "plugin_window"),
            TopBarActions.restore("lock_view,flip_h, clear_layer ,unknown,flip_h,plugin_window,"),
        )
    }

    @Test
    fun `top bar covers every quick action and shortcut except its two fixed history buttons`() {
        val ids = choices()
        val expected = QuickAction.entries.map { it.id } + ALL_SHORTCUT_DEFINITIONS.map { it.id }
        assertEquals(expected.toSet() - setOf("undo", "redo"), ids.toSet())
        assertEquals(ids.distinct(), ids)
        assertEquals(ids, TopBarActions.restore(ids.joinToString(",")))
        assertTrue("toggle_quick_layer" in ids)
    }

    @Test
    fun `clipboard actions come first and have distinct icons and shortcut targets`() {
        val clipboard = listOf("cut", "copy", "paste")
        assertEquals(clipboard, choices().take(3))
        assertEquals(3, clipboard.mapNotNull(QuickActionCatalog::resolveDefaultIconRes).distinct().size)
        clipboard.forEach {
            assertEquals(ShortcutSection.EDIT_CLIPBOARD, QuickActionCatalog.resolveShortcut(it)?.section)
            assertTrue(QuickActionCatalog.resolveTitleRes(it) != null)
        }
        assertTrue(choices().containsAll(listOf("anim_copy", "anim_cut", "anim_paste")))
    }

    @Test
    fun `selected actions never reappear under all or their original category`() {
        val selected = listOf("copy", "filter_hsv", "lock_view")
        assertTrue(choices(selected).none { it in selected })
        val edit = choices(selected, ShortcutCategory.EDIT)
        assertTrue("paste" in edit)
        assertFalse(edit.any { it in setOf("copy", "undo", "redo", "flip_h") })
        val filters = choices(selected, ShortcutCategory.FILTERS)
        assertFalse("filter_hsv" in filters)
        assertTrue(filters.all { QuickActionCatalog.resolveShortcut(it)?.category == ShortcutCategory.FILTERS })
    }

    @Test
    fun `retained rows append to the latest draft and never replace earlier picks`() {
        val draft = mutableListOf("cut", "copy")
        val taps = listOf("paste", "save_document", "filter_hsv", "anim_cut", "paste", "undo", "invalid")
            .map { id -> { TopBarActions.add(draft, id) } }
        taps.forEach { it() }
        assertEquals(listOf("cut", "copy", "paste", "save_document", "filter_hsv", "anim_cut"), draft)
    }

    @Test
    fun `reorder uses action identity after earlier moves or removal`() {
        val draft = mutableListOf("cut", "copy", "paste")
        moveTopBarAction(draft, "copy", -1)
        moveTopBarAction(draft, "copy", -1)
        moveTopBarAction(draft, "cut", 1)
        draft.remove("cut")
        moveTopBarAction(draft, "cut", 1)
        moveTopBarAction(draft, "paste", 1)
        assertEquals(listOf("copy", "paste"), draft)
    }

    @Test
    fun `long horizontal strip leaves room for the brush rail at the opposite corner`() {
        val default = FloatingUiConfig()
        assertEquals(932f, TopBarActions.maxLengthDp(default, 1000f, 200f, 300f), 0f)
        val centered = default.copy(topBarPosition = PanelPosition(PanelEdge.TOP, PanelAlignment.CENTER))
        assertEquals(888f, TopBarActions.maxLengthDp(centered, 1000f, 200f, 300f), 0f)
        val stacked = default.copy(sliderRailPosition = default.toolRailPosition)
        assertEquals(884f, TopBarActions.maxLengthDp(stacked, 1000f, 200f, 300f), 0f)
    }

    @Test
    fun `vertical strip uses measured lengths and ignores rails stacked in its own slot`() {
        val left = FloatingUiConfig(topBarPosition = PanelPosition(PanelEdge.LEFT, PanelAlignment.START))
        assertEquals(668f, TopBarActions.maxLengthDp(left, 1000f, 200f, 300f), 0f)
        val centered = left.copy(sliderRailPosition = PanelPosition(PanelEdge.LEFT, PanelAlignment.CENTER))
        assertEquals(330f, TopBarActions.maxLengthDp(centered, 1000f, 200f, 300f), 0f)
        assertEquals(0f, TopBarActions.maxLengthDp(centered, 200f, 200f, 300f), 0f)
    }

    @Test
    fun `cold start preserves plugin actions before registration and filters malformed ids`() {
        val ids = listOf("copy", "plugin:paint.effects", "plugin:paint.effects:panel:tools",
            "plugin_sc:tool:paint.effects:paint", "filter_hsv")
        assertEquals(ids, TopBarActions.restore(ids.joinToString(",") + ",plugin:,plugin::bad,plugin_sc:,plugin:a:"))
        assertTrue(TopBarActions.normalize(listOf("cut,copy")).isEmpty())
    }

    @Test
    fun `registered plugin actions are offered only while available and remain saved`() {
        val previous = QuickActionCatalog.dynamicActions().mapTo(mutableSetOf()) { it.id }
        val id = "plugin:test.topbar:draw"
        try {
            QuickActionCatalog.registerDynamic(id, "Draw", 123)
            assertTrue(id in choices())
            assertFalse(id in choices(listOf(id)))
            assertEquals(123, QuickActionCatalog.resolveDefaultIconRes(id))
        } finally {
            QuickActionCatalog.retainDynamic(previous)
        }
        assertFalse(id in choices())
        assertEquals(listOf(id), TopBarActions.restore(id))
    }
}
