// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioLiquifyTargetsTest {
    private fun row(id: Long, depth: Int = 0, kind: LayerKind = LayerKind.Paint) =
        StudioLayer(id, "Ink", true, false, 255, node = LayerNode(kind, depth))

    private val outer = row(7, kind = LayerKind.Group)
    private val inner = row(6, 1, LayerKind.Group)
    private val stack = listOf(
        row(1), row(2, 1).copy(alphaLocked = true), row(3, 2, LayerKind.Fill),
        row(4, 2, LayerKind.PaintedFill), row(5, 2).copy(visible = false), inner, outer,
    )
    private val doc = StudioDocument(16, 16, stack, 6, false, false, false)
    private val state = StudioState().apply { document = doc }

    @Test fun overlappingGroupsIncludeAlphaLockedPaintOnceAndDoNotEnableOrdinaryStrokes() {
        val tool = StudioToolbarEntry.Tool(StudioTool.Liquify)
        assertTrue(tool.enabled(state))
        tool.activate(state) { fail("Unexpected command $it") }
        assertEquals(StudioTool.Liquify, state.tool)
        assertEquals(listOf(1, 2, 3), state.liquifyTargets())
        assertTrue(state.canDraw(tool = StudioTool.Liquify))
        assertNull(state.actions.message)
        assertFalse(state.canDraw())
        assertFalse(state.canDraw(tool = StudioTool.Brush))
        assertFalse(state.canDraw(erase = true, tool = StudioTool.Eraser))
        assertFalse(state.canDraw(tool = StudioTool.LinearGradient))
        assertEquals(Res.string.canvas_toast_group_not_drawable, state.actions.message)
        state.markedLayerIds = setOf(1L, 2L, 3L, inner.id, outer.id, 99L)
        assertEquals(listOf(0, 1, 2, 3), state.liquifyTargets())
        assertEquals(listOf(0, 2, 3), state.transformTargets())
        assertEquals(listOf(0, 1, 2, 3), state.filterTargets())
        state.document = doc.copy(active = 0)
        state.markedLayerIds = setOf(inner.id)
        assertEquals(listOf(0, 2, 3), state.liquifyTargets())
    }

    @Test fun blockedAncestorsExcludeOnlyTheirChildrenAndHiddenOrEmptyGroupsReportTheReason() {
        for (blocked in listOf(inner.copy(locked = true), inner.copy(visible = false))) {
            val layers = stack.map { if (it == inner) blocked else it }
            val changed = doc.copy(layers = layers, active = 2)
            assertEquals(listOf(1), changed.liquifyTargets(setOf(outer.id, 4L)))
            state.document = changed
            assertFalse(state.canDraw(tool = StudioTool.Liquify))
            state.markedLayerIds = setOf(1L)
            assertTrue(state.canDraw(tool = StudioTool.Liquify))
            assertFalse(state.canDraw())
            state.markedLayerIds = emptySet()
        }
        state.document = doc.copy(layers = stack.dropLast(1) + outer.copy(visible = false))
        assertFalse(state.canDraw(tool = StudioTool.Liquify))
        assertEquals(Res.string.canvas_toast_layer_hidden, state.actions.message)
        state.document = doc.copy(layers = listOf(outer), active = 0)
        assertFalse(state.canDraw(tool = StudioTool.Liquify))
        assertEquals(Res.string.layer_not_editable, state.actions.message)
    }

    @Test fun selectedGroupMaskMixesWithMarkedPaintWithoutImplicitlyWarpingItsChildren() {
        val selected = outer.node.copy(maskEnabled = true, maskSelected = true)
        fun select(node: LayerNode) {
            state.document = doc.copy(layers = stack.dropLast(1) + outer.copy(node = node))
            state.markedLayerIds = setOf(1L)
        }
        select(selected)
        assertEquals(listOf(0, 6), state.liquifyTargets())
        assertEquals(listOf(0), state.transformTargets())
        state.markedLayerIds = setOf(inner.id)
        assertEquals(listOf(2, 3, 6), state.liquifyTargets())
        for (node in listOf(selected.copy(maskLocked = true), selected.copy(maskEnabled = false))) {
            select(node)
            assertEquals(listOf(0), state.liquifyTargets())
            state.markedLayerIds = emptySet()
            assertFalse(state.canDraw(tool = StudioTool.Liquify))
        }
        select(selected.copy(maskSelected = false))
        assertEquals(listOf(0, 1, 2, 3), state.liquifyTargets())
    }

    @Test fun workerSnapshotResolvesMarksByIdentityAndNeverWarpsTextOrGeneratedProjections() {
        val text = LayerNode(textItems = listOf(TypographyConfig(id = "a", text = "Caption")), maskEnabled = true)
        val layers = listOf(
            row(1).copy(isBackground = true), row(2), row(3).copy(node = text),
            row(4, kind = LayerKind.Clone), row(5, kind = LayerKind.Adjustment), row(6, kind = LayerKind.Pattern),
        )
        val snapshot = doc.copy(layers = layers, active = 2)
        val marked = layers.mapTo(mutableSetOf()) { it.id }
        assertEquals(listOf(1), snapshot.liquifyTargets(marked))
        val mask = layers[2].copy(node = text.copy(maskSelected = true))
        val changed = snapshot.copy(layers = listOf(layers[0], mask, layers[1]) + layers.drop(3), active = 1)
        assertEquals(listOf(1, 2), changed.liquifyTargets(marked))
        assertEquals(listOf(1), changed.liquifyTargets(marked - 2L))
        assertTrue(changed.copy(active = -1).liquifyTargets(marked).isEmpty())
    }
}
