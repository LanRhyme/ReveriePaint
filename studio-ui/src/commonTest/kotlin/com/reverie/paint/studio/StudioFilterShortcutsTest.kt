// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.document.LayerNode
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioFilterShortcutsTest {
    @Test fun everyAndroidCategoryAndFilterHasOneImportableActionWithItsOwnLabel() {
        val filters = Command.entries.filter { it.filter != null }
        val categories = Command.entries.filter { it.category != null }
        assertEquals(36, filters.size)
        assertEquals(LayerAdjustment.entries.toSet(), filters.map { it.filter }.toSet())
        assertEquals(filterCategories.map { it.id }, categories.map { it.category })
        assertEquals(42, (filters + categories).map { it.bindingId }.distinct().size)
        for (command in filters + categories) {
            assertTrue(command.opensFilter)
            val restored = StudioShortcuts.decode("${command.bindingId}\tF6")
            assertEquals(command, restored.owner("F6"))
            assertEquals(command, StudioShortcuts.decode(restored.encode()).owner("F6"))
            val item = command.filter
            if (item != null) {
                assertEquals(filterItems.getValue(item.id).nameRes, command.title)
            } else {
                assertEquals("filter_cat_${command.category}", command.bindingId)
                assertEquals(filterCategories.single { it.id == command.category }.nameRes, command.title)
            }
        }
    }

    @Test fun defaultKeysUseTheAndroidEditorsAndRespectOlderCustomBindings() {
        val defaults = StudioShortcuts.Default
        assertEquals(Command.FilterHsv, defaults.owner("Ctrl+U"))
        assertEquals(Command.FilterCurves, defaults.owner("Ctrl+M"))
        assertNull(defaults.owner("Ctrl+I"))
        assertTrue(defaults.keys(Command.Tone).isEmpty())
        val custom = StudioShortcuts.decode("undo\tCtrl+U\nfilter_invert\tF7\nfilter_curves\tF8")
        assertEquals(Command.Undo, custom.owner("Ctrl+U"))
        assertTrue(custom.keys(Command.FilterHsv).isEmpty())
        assertEquals(Command.Invert, custom.owner("F7"))
        assertEquals(Command.FilterCurves, custom.owner("F8"))
        assertNull(custom.owner("Ctrl+M"))
    }

    @Test fun filterControlsAreOptInAndReportMissingEditorsOrProtectedTargets() {
        val state = StudioState()
        val controls = listOf(
            Command.FilterRecentEdit, Command.FilterRecentApply, Command.FilterCompare, Command.FilterReset,
        )
        val bindings = controls.mapIndexed { i, cmd -> "${cmd.bindingId}\tF${i + 5}" }
        val custom = StudioShortcuts.decode(bindings.joinToString("\n"))
        val restored = StudioShortcuts.decode(custom.encode())
        controls.forEachIndexed { i, cmd ->
            assertTrue(state.shortcuts.keys(cmd).isEmpty())
            assertEquals(cmd, restored.owner("F${i + 5}"))
            state.activate(cmd) { fail("Cannot execute $cmd without a document") }
            assertEquals(
                if (cmd.targetsFilter) Res.string.shortcut_unavailable else Res.string.shortcut_no_filter,
                state.actions.message,
            )
            assertEquals(Res.drawable.ic_image_adjust, state.actions.icon)
        }
    }

    @Test fun hsvAndHslShareAllFourControlsWhenSwitchingFromTheLibraryOrAShortcut() {
        val values = listOf(-128, 82, 23, 91)
        val paint = StudioLayer(1, "Paint", true, false, 255)
        for (command in listOf(Command.FilterHsl, Command.FilterHsv)) {
            val target = assertNotNull(command.filter)
            val source = if (target == LayerAdjustment.Hsl) LayerAdjustment.Hsv else LayerAdjustment.Hsl
            val node = LayerNode(LayerKind.Adjustment, argument = source.encode(values))
            val doc = StudioDocument(64, 64, listOf(paint, paint.copy(id = 2, node = node)), 1, false, false, false)
            val expected = PixelFilterPlan(target.encode(values))
            fun editor(entry: Command) = StudioCanvasFilter(
                doc, listOf(1), preview = { null }, request = {}, apply = {}, dismiss = {}, entry = entry,
            )
            assertEquals(expected, editor(command).plan)
            val library = editor(Command.Filters)
            library.select(target)
            assertEquals(expected, library.plan)
            assertEquals(PixelFilterPlan(source.encode(values)), doc.filterPlan(source))
            assertEquals(PixelFilterPlan(target.encode()), doc.filterPlan(target, index = 0))
            assertEquals(PixelFilterPlan(target.encode()), doc.filterPlan(target, index = null))
            library.select(LayerAdjustment.DropShadow)
            assertEquals(PixelFilterPlan(LayerAdjustment.DropShadow.encode()), library.plan)
        }
    }

    @Test fun commandsRequireAnEditableTargetAndInvertKeepsItsOwnParameters() {
        val state = StudioState()
        val paint = StudioLayer(1, "Paint", true, false, 255)
        val custom = LayerAdjustment.Invert.encode(listOf(27))
        val adjustment = paint.copy(id = 2, node = LayerNode(LayerKind.Adjustment, argument = custom))
        fun target(layer: StudioLayer, allowed: Boolean) {
            state.document = StudioDocument(64, 64, listOf(paint, layer), 1, false, false, false)
            for (cmd in Command.entries.filter { it.targetsFilter }) {
                assertEquals(allowed, state.available(cmd), cmd.bindingId)
            }
        }
        target(adjustment.copy(locked = true), false)
        target(paint.copy(node = LayerNode(maskEnabled = true, maskSelected = true)), false)
        target(paint.copy(isBackground = true), false)
        target(paint.copy(id = 2), true)
        target(adjustment, true)
        assertEquals(PixelFilterPlan(custom), state.document.filterPlan(LayerAdjustment.Invert))
        for (filter in LayerAdjustment.entries.filterNot { it == LayerAdjustment.Invert }) {
            val expected = PixelFilterPlan(filter.encode(), LayerMapping.defaultFor(filter))
            assertEquals(expected, state.document.filterPlan(filter))
        }
        state.busy = true
        assertFalse(state.available(Command.Invert))
    }
}
