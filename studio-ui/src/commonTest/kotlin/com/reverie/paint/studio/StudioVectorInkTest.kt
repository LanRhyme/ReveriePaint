// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.*
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioVectorInkTest {
    private val paint = StudioLayer(31, "Paint", true, false, 255)
    private val lines = StudioLayer(32, "Lines", true, false, 210, node = LayerNode(LayerKind.Vector))
    private val group = StudioLayer(33, "Folder", true, false, 255, node = LayerNode(LayerKind.Group))
    private val selected = CanvasArea(1, 2, 6, 7)
    private val doc = StudioDocument(16, 16, listOf(paint, lines), 1, false, false, false)
    private val state = StudioState().apply { document = doc }

    @Test fun onlyActualBrushAndEraserContactsUseTheVectorPath() {
        assertTrue(doc.hasVectorLayers && doc.canDrawVector)
        assertTrue(state.showVectorInkPanel)
        assertFalse(doc.editable)
        assertFalse(state.canDraw()) // A shape may be committed after switching back to Brush.
        assertFalse(state.canDraw(erase = true))
        assertEquals(Res.string.vector_ink_rasterize, state.actions.message)
        for (tool in StudioTool.entries) {
            val supported = tool == StudioTool.Brush || tool == StudioTool.Eraser
            assertEquals(supported, state.canDraw(tool = tool), tool.name)
        }
        assertEquals(StudioVectorInkMode.Draw, state.vectorInkMode)
        assertEquals(listOf(0, 1, 2, 3, 4), StudioVectorInkMode.entries.map { it.id })
        state.document = doc.copy(selection = selected)
        for (mode in StudioVectorInkMode.entries) {
            state.vectorInkMode = mode
            assertEquals(mode == StudioVectorInkMode.Draw, state.canDraw(tool = StudioTool.Brush))
            if (mode != StudioVectorInkMode.Draw) assertEquals(Res.string.vector_ink_selection, state.actions.message)
            assertTrue(state.canDraw(tool = StudioTool.Eraser))
            assertTrue(state.canDraw(erase = true, tool = StudioTool.Brush))
            state.toggleBrushEraseMode()
            assertTrue(state.canDraw(tool = StudioTool.Brush))
            state.toggleBrushEraseMode()
        }
    }

    @Test fun vectorHitRadiiUseDocumentPixelsAndStayWithinAndroidLimits() {
        val trim = StudioVectorInkMode.Trim
        assertEquals(5f, trim.radius(150f, 2f, 4f))
        assertEquals(10_000f, trim.radius(150f, 2f, 0f))
        assertEquals(.1f, trim.radius(150f, 1f, 400f))
        assertTrue(trim.radius(Float.NaN, Float.NaN, Float.NaN).isFinite())
        for (mode in StudioVectorInkMode.entries - trim) {
            assertEquals(75f, mode.radius(150f, 2f, 4f))
            assertEquals(1024f, mode.radius(4000f, 1f, .5f))
            assertEquals(.05f, mode.radius(-1f, 1f, 1f))
        }
    }

    @Test fun vectorToolsRespectHiddenAndLockedBranches() {
        val nested = lines.copy(node = lines.node.copy(depth = 1))
        for (parent in listOf(group.copy(locked = true), group.copy(visible = false))) {
            state.document = doc.copy(layers = listOf(nested, parent), active = 0)
            assertFalse(state.document.canDrawVector)
            assertFalse(state.canDraw(tool = StudioTool.Brush))
            assertFalse(state.canDraw(tool = StudioTool.Eraser))
            val reason = if (parent.locked) Res.string.canvas_toast_layer_locked
            else Res.string.canvas_toast_layer_hidden
            assertEquals(reason, state.actions.message)
            assertEquals(!parent.locked, state.available(Command.Rasterize))
            assertFalse(state.document.canClearTarget)
            assertFalse(state.document.canFlipTarget)
            state.document = state.document.copy(selection = selected)
            assertFalse(state.available(Command.EraseSelection))
            assertFalse(state.available(Command.CopySelectionNew))
            assertFalse(state.available(Command.CutSelectionNew))
        }
    }

    @Test fun hostPreservesLayerStructureWithoutAllowingPixelWrites() {
        state.document = doc.copy(selection = selected)
        for (command in listOf(
            Command.AddMask, Command.ToggleLayerVisibility, Command.ToggleLayerLock, Command.DecreaseLayerOpacity,
            Command.Duplicate, Command.MoveLayerDown, Command.DeleteLayer, Command.Rasterize, Command.Copy,
            Command.Clear, Command.EraseSelection, Command.CopySelectionNew, Command.CutSelectionNew,
        )) assertTrue(state.available(command), command.name)
        assertFalse(state.document.canPasteInPlace)
        assertFalse(state.document.swipeClears(1))
        for (command in listOf(
            Command.Cut, Command.MergeDown, Command.FillLayerForeground, Command.ToggleAlphaLock,
            Command.Transform, Command.Tone, Command.Filters, Command.FlipLayerH, Command.FlipLayerV,
            Command.CopySelectionHere, Command.CutSelectionHere,
        )) assertFalse(state.available(command), command.name)
        state.activate(Command.FillLayerForeground) { fail("Unexpected fill") }
        assertEquals(Res.string.vector_ink_rasterize, state.actions.message)
        state.document = doc.copy(layers = listOf(lines, paint))
        assertFalse(state.available(Command.MergeDown))
        assertTrue(state.available(Command.Transform))
        assertTrue(state.available(Command.Filters))
    }

    @Test fun vectorClearRespectsSelectionButLayerMirroringNeedsTheWholeDrawing() {
        assertTrue(doc.canClearTarget && doc.canFlipTarget)
        assertTrue(state.available(Command.FlipLayerH))
        assertTrue(state.available(Command.FlipLayerV))
        assertFalse(doc.canEraseSelection)
        assertFalse(state.available(Command.CopySelectionNew))
        assertFalse(state.available(Command.CutSelectionNew))
        state.document = doc.copy(selection = selected)
        assertTrue(state.document.canClearTarget && state.document.canEraseSelection)
        assertFalse(state.document.canFlipTarget)
        state.activate(Command.FlipLayerH) { fail("Cannot flip part of the drawing") }
        assertEquals(Res.string.vector_ink_selection, state.actions.message)
        state.document = state.document.copy(active = 0)
        assertTrue(state.document.canFlipTarget)
        assertTrue(state.available(Command.CopySelectionHere))
        assertTrue(state.available(Command.CutSelectionHere))
    }

    @Test fun selectionTransferChecksCapacityAndDrawerClearRequiresTheActiveDrawing() {
        val full = StudioState(RasterLimits(64, 4096, 2, 4096 * 5, 255))
        val paper = paint.copy(isBackground = true, locked = true)
        full.document = doc.copy(layers = listOf(paper, lines), selection = selected)
        assertTrue(full.document.canClearFromDrawer(1))
        assertTrue(full.available(Command.Clear))
        assertTrue(full.available(Command.EraseSelection))
        assertFalse(full.available(Command.CopySelectionNew))
        assertFalse(full.available(Command.CutSelectionNew))
        full.document = full.document.copy(active = 0)
        assertTrue(full.document.swipeClears(1))
        assertFalse(full.document.canClearFromDrawer(1))
    }

    @Test fun selectedMaskIsAnIndependentPixelTargetButCannotBeAppliedToLines() {
        val mask = lines.copy(node = lines.node.copy(maskEnabled = true, maskSelected = true))
        state.document = doc.copy(layers = listOf(paint, mask))
        assertFalse(mask.targetsVector)
        assertFalse(state.showVectorInkPanel)
        assertFalse(state.document.canDrawVector)
        assertTrue(state.document.editable)
        assertTrue(state.canDraw())
        assertTrue(state.canDraw(tool = StudioTool.Smudge))
        assertEquals(listOf(1), state.liquifyTargets())
        assertEquals(listOf(1), state.transformTargets())
        assertEquals(LayerEdit.Node(1, NodeAction.InvertMask), state.layerShortcutEdit(Command.InvertMask))
        assertEquals(LayerEdit.Node(1, NodeAction.RemoveMask), state.layerShortcutEdit(Command.RemoveMask))
        assertFalse(state.available(Command.ApplyMask))
        assertFalse(state.available(Command.Rasterize))
        assertFalse(state.available(Command.ResizeImage))
        state.document = state.document.copy(selection = selected)
        assertTrue(state.available(Command.Clear))
        assertTrue(state.available(Command.FlipLayerH))
        assertFalse(state.available(Command.EraseSelection))
        assertFalse(state.available(Command.CopySelectionNew))
        assertFalse(state.available(Command.CutSelectionNew))
        for (node in listOf(mask.node.copy(maskEnabled = false), mask.node.copy(maskLocked = true))) {
            state.document = doc.copy(layers = listOf(paint, lines.copy(node = node)))
            assertFalse(state.canDraw(tool = StudioTool.Brush))
        }
    }

    @Test fun mixedBranchesCannotBePartiallyMovedOrBaked() {
        val nested = listOf(
            paint.copy(node = LayerNode(depth = 1)),
            lines.copy(node = lines.node.copy(depth = 2)),
            group.copy(id = 34, node = group.node.copy(depth = 1)),
            group,
        )
        state.document = doc.copy(layers = nested, active = 3)
        assertTrue(state.available(Command.Duplicate))
        assertFalse(state.available(Command.FlattenGroup))
        fun blocked() {
            assertTrue(state.transformTargets().isEmpty())
            assertTrue(state.filterTargets().isEmpty())
            assertTrue(state.liquifyTargets().isEmpty())
            assertFalse(state.canDraw(tool = StudioTool.Liquify))
            assertEquals(Res.string.vector_ink_rasterize_all, state.actions.message)
        }
        blocked()
        state.document = state.document.copy(active = 0)
        assertEquals(listOf(0), state.transformTargets())
        state.markedLayerIds = setOf(34L)
        blocked()
        state.markedLayerIds = setOf(lines.id)
        blocked()
        val effect = LayerNode(LayerKind.Adjustment, argument = LayerAdjustment.Invert.encode())
        val invert = paint.copy(id = 35, node = effect)
        assertFalse(doc.copy(layers = nested + invert).canRasterize(4))
        assertTrue(doc.copy(layers = listOf(lines.copy(visible = false), invert)).canRasterize(1))
    }

    @Test fun pageGeometryProtectsHiddenInkEvenWhenAnotherLayerIsActive() {
        state.document = doc.copy(layers = listOf(paint, lines.copy(visible = false)), active = 0)
        for (command in listOf(Command.ResizeCanvas, Command.Crop, Command.ResizeImage)) {
            assertFalse(state.available(command))
            state.activate(command) { fail("Unexpected page edit") }
            assertEquals(Res.string.vector_ink_rasterize_all, state.actions.message)
        }
        for (command in listOf(
            Command.CanvasCW, Command.CanvasCCW, Command.RotateQuarterLeft, Command.Mirror, Command.FlipVertical,
        )) assertTrue(state.available(command), command.name)
        assertTrue(state.canDraw())
    }

    @Test fun rasterizeConfirmationCannotTargetAnotherSnapshotOrRepeat() {
        val edits = mutableListOf<LayerEdit>()
        state.requestVectorRasterization()
        val stale = assertNotNull(state.pendingVectorRasterization)
        state.document = doc.copy(active = 0)
        stale.confirm(state, edits::add)
        state.requestVectorRasterization()
        assertNull(state.pendingVectorRasterization)
        state.document = doc
        state.requestVectorRasterization()
        val current = assertNotNull(state.pendingVectorRasterization)
        stale.confirm(state, edits::add)
        assertTrue(edits.isEmpty())
        current.confirm(state, edits::add)
        current.confirm(state, edits::add)
        assertEquals(LayerEdit.Node(1, NodeAction.Rasterize), edits.single())
        assertNull(state.pendingVectorRasterization)
    }
}
