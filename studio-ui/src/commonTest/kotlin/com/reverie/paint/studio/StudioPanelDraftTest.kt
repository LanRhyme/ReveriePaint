// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.*
import kotlin.test.*

class StudioPanelDraftTest {
    private val defaults = PanelDefaults(
        borderWidth = 4f, borderColor = 0xff000000.toInt(), hGap = 10f, vGap = 5f,
        fillColor = 0xffeeeeee.toInt(), fillEnabled = false, cornerRadius = 2f,
    )
    private val first = PanelMeta(
        insetForDefaultGaps(PanelBounds(0f, 0f, 120f, 100f), 10f, 5f),
        PanelStyle(fillEnabled = true, borderColor = 0x8800ffee.toInt()), true, panelId = 12, drawId = -86,
    )
    private val other = first.copy(quad = first.quad.movedBy(Point2D(110f, 0f)), panelId = 19)
    private val group = StudioPanelGroup(42L, "Group", listOf(first, other), true)
    private val page = StudioPanelPage(230, 100, defaults, listOf(group), group.id, 10)

    @Test fun gridUsesOuterMarginsAndOneSharedGap() {
        val draft = page.panelDraft(null)
        assertFalse(draft.dirty)
        assertEquals(PanelBounds(10f, 5f, 220f, 95f), draft.quads.single().bounds())
        val grid = draft.grid(rows = 2, columns = 2)
        val create = assertIs<StudioPanelEdit.Create>(grid.edit())
        assertEquals(defaults, create.defaults)
        assertEquals(4, create.quads.size)
        assertEquals(PanelBounds(10f, 5f, 110f, 47.5f), create.quads[0].bounds())
        assertEquals(PanelBounds(120f, 52.5f, 220f, 95f), create.quads[3].bounds())
        assertEquals(create.quads, grid.quads)
    }

    @Test fun sizeAndLayerBudgetAreCheckedBeforeSubmittingAnything() {
        val tiny = page.copy(width = 8, height = 8, capacity = 1).panelDraft(null)
        assertFalse(tiny.dirty)
        assertEquals(64f, assertIs<StudioPanelEdit.Create>(tiny.edit()).quads.single().area())
        assertNull(page.copy(width = 7, height = 9).panelDraft(null).edit())
        assertNull(page.copy(width = 0).panelDraft(null).edit())
        assertNull(page.copy(capacity = 0).panelDraft(null).edit())
        val draft = page.panelDraft(null)
        assertNull(draft.grid(5, 3).edit())
        assertNotNull(draft.grid(5, 2).edit())
        assertEquals(draft, draft.grid(6, 1))
        assertEquals(draft, draft.grid(1, 0))
        assertEquals(draft, draft.gaps(Float.NaN))
        assertNull(draft.gaps(vertical = 61f).edit())
        assertNull(draft.grid(3, 2).gaps(vertical = 25f).edit())
    }

    @Test fun creatingOneStyleDoesNotModifyDefaultsOrAnExistingGroup() {
        val draft = page.panelDraft(null)
        val next = draft.styled(PanelStyle(borderWidth = 8f, fillColor = 0x55223344, fillEnabled = true))
            .cropped(false).gaps(2f, 3f)
        assertEquals(
            defaults.copy(borderWidth = 8f, fillColor = 0x55223344, fillEnabled = true, cropEnabled = false,
                hGap = 2f, vGap = 3f),
            assertIs<StudioPanelEdit.Create>(next.edit()).defaults,
        )
        assertEquals(defaults, page.defaults)
        assertFalse(page.panelDraft().dirty)
    }

    @Test fun editingOnlyTouchesSelectedStyleAndGroupCrop() {
        val draft = page.panelDraft().select(1)
        assertFalse(draft.dirty)
        assertNull(draft.edit())
        val style = other.style.copy(cornerRadius = 23f)
        val changed = draft.styled(style).cropped(false)
        val update = assertIs<StudioPanelEdit.Update>(changed.edit())
        assertEquals(group.id, update.groupId)
        assertEquals(first.copy(cropEnabled = false), update.panels.first())
        assertEquals(other.copy(cropEnabled = false, style = style), update.panels.last())
        assertNull(update.panels.last().style.borderWidth)
        assertEquals(draft, draft.styled(style.copy(borderWidth = 36f)))
        assertEquals(draft, draft.styled(style.copy(cornerRadius = Float.POSITIVE_INFINITY)))
        assertNull(draft.copy(panels = listOf(first)).edit())
        assertNull(draft.copy(panels = listOf(other, first)).edit())
        assertNull(draft.copy(panels = draft.panels + first).edit())
        assertNull(draft.copy(panels = draft.panels + first.copy(panelId = 0L, drawId = 9L)).edit())
    }

    @Test fun aLockedGroupCanBeInspectedWithoutChangingItsPanels() {
        val doc = page.copy(groups = listOf(group.copy(editable = false)))
        val draft = doc.panelDraft().select(1)
        assertEquals(other, draft.selected)
        assertFalse(draft.editable)
        assertEquals(draft, draft.cropped(false))
        assertEquals(draft, draft.styled(PanelStyle(borderWidth = 14f)))
        assertNull(draft.drag(null, Point2D(2f, 2f)))
        assertNull(draft.splitCenter(false, 4f))
        assertNull(draft.edit())
        assertIs<StudioPanelEdit.Create>(doc.panelDraft(null).edit())
    }

    @Test fun dragsUseOriginalGeometryAndCannotFlipOrCollapseAPanel() {
        val draft = page.panelDraft()
        val moved = assertNotNull(draft.drag(null, Point2D(-100f, 33f)))
        assertEquals(PanelBounds(0f, 10f, 100f, 100f), moved.quads.first().bounds())
        val changed = assertNotNull(draft.drag(0, Point2D(6f, 3f)))
        assertEquals(Point2D(16f, 8f), changed.quads.first().corners[0])
        assertEquals(other, changed.panels[1])
        assertNull(draft.drag(0, Point2D(100f, 90f)))
        assertNull(draft.drag(0, Point2D(70f, 55f)))
        assertNull(draft.drag(1, Point2D(Float.NaN, 0f)))
        assertNull(draft.drag(8, Point2D(0f, 0f)))
        assertEquals(draft, draft.drag(null, Point2D(0f, 0f)))
    }

    @Test fun importedPanelsMayExtendPastTheEdgeAndUseLargerStyleValues() {
        val imported = first.copy(
            quad = first.quad.movedBy(Point2D(-30f, 0f)),
            style = first.style.copy(borderWidth = 82f, cornerRadius = 85f),
        )
        val draft = page.copy(groups = listOf(group.copy(panels = listOf(imported)))).panelDraft()
        val changed = draft.styled(imported.style.copy(fillColor = 0x66ff0000))
        assertEquals(imported.quad, changed.selected?.quad)
        assertEquals(82f, changed.style.borderWidth)
        val shifted = assertNotNull(changed.drag(null, Point2D(3f, 0f)))
        assertEquals(-17f, shifted.quads.first().bounds().left)
        assertEquals(85f, shifted.style.cornerRadius)
    }

    @Test fun aFlippedPageKeepsItsWindingAndACompletelyOffPageCutIsRejected() {
        val original = insetForDefaultGaps(PanelBounds(-40f, -40f, 80f, 80f), 0f, 0f)
        val flipped = first.copy(quad = PanelQuad(original.corners.reversed()))
        val draft = page.copy(groups = listOf(group.copy(panels = listOf(flipped)))).panelDraft()
        val moved = assertNotNull(draft.drag(null, Point2D(5f, 7f)))
        assertTrue(moved.quads.first().signedArea() < 0f)
        // The small triangle overlaps both page axes but falls entirely outside the top-left corner.
        assertNull(draft.split(Point2D(-45f, 25f), Point2D(25f, -45f), 0f))
        val split = assertNotNull(draft.split(Point2D(-50f, 80f), Point2D(80f, -50f), 0f))
        assertTrue(split.quads.all { it.signedArea() < 0f })
    }

    @Test fun cutsKeepTheLargerPieceAndShareTheSameDrawingEvenBeforeIdsAreAssigned() {
        val draft = page.copy(capacity = 0).panelDraft()
        val split = assertNotNull(draft.split(Point2D(40f, 0f), Point2D(40f, 100f), 8f))
        val update = assertIs<StudioPanelEdit.Update>(split.edit())
        assertEquals(3, update.panels.size)
        assertEquals(44f, update.panels.first().quad.bounds().left, 0.001f)
        assertEquals(36f, update.panels.last().quad.bounds().right, 0.001f)
        assertEquals(first.panelId, update.panels.first().panelId)
        assertEquals(other, update.panels[1])
        assertEquals(first.style, update.panels[2].style)
        assertEquals(first.drawId, update.panels[2].drawId)
        assertEquals(0L, update.panels[2].panelId)
        val again = assertNotNull(split.select(2).splitCenter(false, 2f))
        assertEquals(listOf(12L, 19L, 0L, 0L), again.panels.map { it.panelId })
        val styled = again.select(3).styled(first.style.copy(fillEnabled = false))
        assertEquals(true, styled.panels[2].style.fillEnabled)
        assertEquals(false, styled.panels[3].style.fillEnabled)
        assertTrue(assertIs<StudioPanelEdit.Update>(styled.edit()).panels.all { it.drawId == -86L })
    }

    @Test fun cuttingMustCrossTheSelectedShapeAndLeaveTwoUsablePiecesWithinTheGroupBudget() {
        val draft = page.panelDraft()
        for (x in listOf(10f, 10.5f, 140f)) {
            assertNull(draft.split(Point2D(x, 0f), Point2D(x, 100f), 0f))
        }
        assertNull(draft.split(Point2D(40f, 20f), Point2D(40f, 35f), 0f))
        assertNull(draft.splitCenter(false, -1f))
        val limit = page.copy(groups = listOf(group.copy(maxPanels = 3))).panelDraft()
        val split = assertNotNull(limit.splitCenter(true, 4f))
        assertFalse(split.canSplit)
        assertNull(split.splitCenter(false, 4f))
        assertNotNull(split.edit())
        assertTrue(draft.panels.size == 2 && !draft.dirty)
    }
}
