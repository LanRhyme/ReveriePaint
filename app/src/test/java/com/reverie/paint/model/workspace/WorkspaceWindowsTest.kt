// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import com.reverie.paint.model.workspace.DockItem.*
import org.junit.Assert.*
import org.junit.Test

class WorkspaceWindowsTest {
    @Test fun onlyLockedLayoutsWithoutABrushTabNeedATemporaryPicker() {
        val layout = Workspace.default()
        val hidden = layout.hide(BRUSH)
        assertFalse(hidden.needsBrushPopup)
        assertFalse(layout.copy(locked = true).needsBrushPopup)
        val locked = hidden.copy(locked = true)
        assertTrue(locked.needsBrushPopup)
        assertSame(locked, locked.focus(BRUSH))
        assertEquals(layout.items.toSet(), hidden.focus(BRUSH).items.toSet())
    }

    private val anchor = PaletteAnchor(150f, 200f)

    @Test fun consumingDetailIdDoesNotDismissThePopupOrReopenAfterClose() {
        val request = LayerPanelRoute.Detail(71L)
        for (studio in listOf(true, false)) {
            assertTrue(request.showsPopup(studio))
            val displayed = request.consumeDetail(71L)
            assertTrue(displayed.showsPopup(studio))
            assertNull((displayed as LayerPanelRoute.Detail).pendingId)
            assertFalse(LayerPanelRoute.Closed.consumeDetail(71L).showsPopup(studio))
        }
        val other = LayerPanelRoute.Detail(72L)
        assertSame(other, other.consumeDetail(71L))
        assertTrue(LayerPanelRoute.Layers.showsPopup(false))
        assertFalse(LayerPanelRoute.Layers.showsPopup(true))
        assertTrue(LayerPanelRoute.Filters(listOf(1)).showsPopup(true))
    }

    @Test fun temporaryPaletteDoesNotChangeTheLayoutEvenWhenLocked() {
        for (locked in listOf(false, true)) {
            val before = WorkspaceWindows(Workspace.default().copy(locked = locked))
            val held = before.toggleTemporaryColor(anchor)
            assertTrue(held.visible(QUICK_COLOR, studio = true))
            assertFalse(held.visible(QUICK_COLOR, studio = false))
            assertSame(before.layout, held.layout)
            assertEquals(before.layout, WorkspaceCodec.decode(WorkspaceCodec.encode(held.layout)))
            assertEquals(before, held.dismissTemporaryColor())
            assertEquals(before, held.setOpen(QUICK_COLOR, false, studio = true))
        }
    }

    @Test fun releaseKeepsEditsMadeDuringTheHoldAndNeverClosesAPermanentTab() {
        val original = Workspace.default().focus(QUICK_COLOR)
        val permanent = WorkspaceWindows(original)
        assertSame(permanent, permanent.toggleTemporaryColor(anchor))
        assertSame(permanent, permanent.dismissTemporaryColor())
        val grouped = original.move(
            QUICK_COLOR.single(), DockTarget(COLOR.single(), Side.TAB), DockRect(0f, 0f, 300f, 320f),
        ).focus(COLOR)
        val held = WorkspaceWindows(grouped).toggleTemporaryColor(anchor)
        assertTrue(held.layout.visible(COLOR))
        val edited = held.setOpen(REFERENCE, true, studio = true).dismissTemporaryColor()
        assertTrue(edited.layout.visible(REFERENCE))
        assertTrue(edited.layout.visible(COLOR))
        assertFalse(edited.visible(QUICK_COLOR, studio = true))
        val selected = held.withLayout(grouped.focus(QUICK_COLOR))
        assertNull(selected.temporaryColor)
        assertTrue(selected.dismissTemporaryColor().layout.visible(QUICK_COLOR))
    }

    @Test fun legacyRefreshDuringHoldCannotPromoteTheTemporaryPalette() {
        val state = WorkspaceWindows().toggleTemporaryColor(anchor)
        val refreshed = state.restoreLegacy(QUICK_COLOR, true).restoreLegacy(QUICK_ACTION, true)
        assertTrue(refreshed.visible(QUICK_COLOR, studio = true))
        val released = refreshed.setOpen(QUICK_COLOR, false, studio = true)
        assertFalse(released.visible(QUICK_COLOR, studio = true))
        assertTrue(released.visible(QUICK_COLOR, studio = false))
        assertTrue(released.visible(QUICK_ACTION, studio = false))
        assertSame(state.layout, released.layout)
    }

    @Test fun rotatingDockingAndLockingQuickBrushPreserveFloatingVisibilityAcrossRestore() {
        for (visible in listOf(true, false)) {
            val original = WorkspaceWindows().setOpen(QUICK_BRUSH, visible, studio = false)
            val opened = original.setOpen(QUICK_BRUSH, true, studio = true)
            val rotated = opened.layout.rotateBrushStrip()
            val window = rotated.windows.single()
            val docked = rotated.move(window.root, DockTarget(rotated.main, Side.BELOW), window.bounds)
            val locked = docked.copy(locked = true)
            val restored = opened.withLayout(checkNotNull(WorkspaceCodec.decode(WorkspaceCodec.encode(locked))))
            assertEquals(visible, restored.visible(QUICK_BRUSH, studio = false))
            assertTrue(restored.visible(QUICK_BRUSH, studio = true))
            val toggled = restored.setOpen(QUICK_BRUSH, !visible, studio = false)
            assertEquals(locked, toggled.layout)
            assertEquals(!visible, toggled.visible(QUICK_BRUSH, studio = false))
        }
    }

    @Test fun legacySettingsNeverOpenOrCloseStudioPanels() {
        val shortcuts = listOf(QUICK_ACTION, QUICK_BRUSH, QUICK_COLOR, QUICK_LAYER, QUICK_OKLCH, PLUGINS, REFERENCE)
        for (item in shortcuts) {
            val open = Workspace.default().focus(item)
            val oldOpen = WorkspaceWindows().restoreLegacy(item, true)
            assertTrue(oldOpen.visible(item, studio = false))
            assertFalse(oldOpen.visible(item, studio = true))
            val restored = oldOpen.withLayout(open).restoreLegacy(item, false)
            assertSame(open, restored.layout)
            assertTrue(restored.visible(item, studio = true))
            assertFalse(restored.visible(item, studio = false))
            assertEquals(open, WorkspaceCodec.decode(WorkspaceCodec.encode(restored.layout)))
        }
    }

    @Test fun temporaryPaletteIsClampedAndUsesCanvasLocalPixels() {
        val canvas = DockRect(90f, 30f, 700f, 500f)
        val area = DockRect(10f, 0f, 990f, 740f)
        val rect = PaletteAnchor(500f, 500f).bounds(canvas, area, 2f)
        assertEquals(340f, rect.x + rect.w / 2, .01f)
        assertEquals(280f, rect.y + rect.h / 2, .01f)
        assertEquals(10f, PaletteAnchor(-10_000f, 0f).bounds(canvas, area, 2f).x, .01f)
        val tiny = DockRect(5f, 5f, 80f, 70f)
        assertEquals(tiny, PaletteAnchor().bounds(canvas, tiny, 1f))
    }
}
