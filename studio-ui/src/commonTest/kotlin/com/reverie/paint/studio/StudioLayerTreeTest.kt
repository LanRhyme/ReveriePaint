// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.layerSelectionAfterSwipe
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.RasterView
import com.reverie.paint.model.CanvasOrientation
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import kotlin.test.*

class StudioLayerTreeTest {
    @Test fun clipboardFeedbackOnlyAnnouncesANewLayerWhenOneWasCreated() {
        val actions = StudioActions()
        actions.clipboard(Command.Copy, true)
        assertEquals(Res.string.canvas_edit_copied, actions.message)
        actions.clipboard(Command.Cut, true)
        assertEquals(Res.string.canvas_edit_cut_done, actions.message)
        actions.clipboard(Command.Paste, true)
        assertEquals(Res.string.paste, actions.message)
        actions.clipboard(Command.Paste, true, newLayer = true)
        assertEquals(Res.string.canvas_edit_pasted, actions.message)
        actions.clipboard(Command.Paste, false)
        assertEquals(Res.string.canvas_edit_failed, actions.message)
        assertEquals(Res.drawable.ic_copy, actions.icon)
    }

    @Test
    fun layerSwipesFollowTheSameSelectionAndRevealRules() {
        assertEquals(setOf(3), layerSelectionAfterSwipe(setOf(3), 1, -1, includeActive = true))
        assertEquals(setOf(1, 3), layerSelectionAfterSwipe(emptySet(), 1, 3, includeActive = true))
        assertEquals(emptySet(), layerSelectionAfterSwipe(setOf(1, 3), 1, 3, includeActive = true))
        assertEquals(setOf(3), layerSelectionAfterSwipe(emptySet(), 1, 3, includeActive = false))
        assertEquals(emptySet(), layerSelectionAfterSwipe(emptySet(), 1, 1, includeActive = true))
        assertEquals(64f, layerSelectionOffset(150f, 64))
        assertEquals(-132f, layerDrawerOffset(-40f, -140f, 132))
        assertEquals(0f, layerDrawerOffset(-132f, 200f, 132))
        assertTrue(shouldRevealLayerActions(-53f, 132, 0f))
        assertTrue(shouldRevealLayerActions(-10f, 132, -600f))
        assertFalse(shouldRevealLayerActions(-42f, 132, -420f))
    }

    @Test
    fun drawerActionsRespectProtectedPaintAndFrameDisplayModes() {
        val single = StudioDocument(64, 64, listOf(item(1, 0)), 0, false, false, false)
        val locked = item(2, 0).copy(locked = true)
        val paper = single.copy(layers = listOf(locked.copy(isBackground = true), item(1, 0)))
        assertFalse(single.copy(layers = listOf(locked, item(1, 0))).swipeClears(1))
        assertFalse(single.copy(layers = listOf(locked.copy(isBackground = true))).swipeClears(0))
        val mask = LayerNode(maskSelected = true, maskEnabled = true)
        assertFalse(single.copy(layers = listOf(item(1, 0).copy(node = mask))).swipeClears(0))
        assertFalse(single.copy(layers = listOf(locked)).canClearFromDrawer(0))
        assertFalse(single.copy(layers = listOf(locked.copy(locked = false, alphaLocked = true))).canClearFromDrawer(0))
        assertFalse(single.copy(layers = listOf(item(1, 0).copy(visible = false))).canClearFromDrawer(0))
        assertFalse(single.canClearFromDrawer(1))
        assertTrue(paper.canClearFromDrawer(1))
        assertTrue(single.swipeClears(0))
        assertTrue(paper.swipeClears(1))
        assertFalse(paper.swipeClears(0))
        assertFalse(doc.swipeClears(2))
        assertTrue(paper.canSolo(1, FrameDisplay()))
        assertFalse(paper.canSolo(1, FrameDisplay(pin = true)))
        assertFalse(single.canSolo(0, FrameDisplay(mode = FrameMode.ONION)))
        assertTrue(doc.canSolo(1, FrameDisplay()))
        assertFalse(single.canSolo(99, FrameDisplay()))
    }

    @Test
    fun filterLibraryKeepsEngineIdsAndOrderWhenSomeEffectsAreUnavailable() {
        val all = supportedFilterCategories(null).flatMap { it.filters }.map { it.id }
        assertEquals((0..35).toList(), all.sorted())
        val ids = LayerAdjustment.entries.map { it.id }.toSet()
        val subset = setOf(1, 3, 34)
        val supported = supportedFilterCategories(subset)
        assertEquals(all.filter { it in subset }, supported.flatMap { it.filters }.map { it.id })
        assertTrue(supported.all { it.filters.isNotEmpty() })
        assertTrue(ids.all { it in filterItems })
        assertTrue(supportedFilterCategories(emptySet()).isEmpty())
        assertEquals(all.toSet(), desktopFilters.keys)
        assertEquals(all, supportedFilterCategories(desktopFilters.keys).flatMap { it.filters }.map { it.id })
    }

    private fun item(id: Long, depth: Int, kind: LayerKind = LayerKind.Paint, source: Int = 0) =
        StudioLayer(id, id.toString(), true, false, 255, node = LayerNode(kind, depth, source))

    // Bottom to top: paper, group [paint, nested [paint]], clone.
    private val doc = StudioDocument(
        16, 16, listOf(
            item(10, 0), item(11, 1), item(12, 2), item(13, 1, LayerKind.Group),
            item(14, 0, LayerKind.Group), item(15, 0, LayerKind.Clone, 2),
        ), 2, false, false, false,
    )

    @Test fun aFoldedSelectionStaysHiddenUntilTheUserSelectsAnotherChild() {
        val state = StudioState()
        state.document = doc
        state.restoreProjectView(RasterView(CanvasOrientation.PORTRAIT, setOf(0, 3, 4, 99)))
        assertEquals(setOf(13L, 14L), state.collapsedGroupIds)
        assertEquals(listOf(5, 4, 0), doc.visibleRows(state.collapsedGroupIds).map { it.index })
        state.document = doc.copy(layers = doc.layers.take(1), active = 0, canUndo = true)
        state.document = doc.copy(canRedo = true)
        assertEquals(setOf(13L, 14L), state.collapsedGroupIds)
        state.document = doc.copy(canUndo = true)
        assertEquals(setOf(13L, 14L), state.collapsedGroupIds)
        state.document = doc.copy(active = 1)
        assertEquals(setOf(13L), state.collapsedGroupIds)
        state.document = doc
        assertTrue(state.collapsedGroupIds.isEmpty())
        state.toggleGroupCollapsed(11)
        assertTrue(state.collapsedGroupIds.isEmpty())
    }

    @Test fun queuedSavesBindFoldedIdsToTheFinalRowsAndSkipDeletedGroups() {
        val state = StudioState()
        state.document = doc
        state.toggleGroupCollapsed(13)
        state.viewport.rotateQuarter(false)
        val pending = StudioProjectView(state)
        state.toggleGroupCollapsed(13)
        state.viewport.resetRotation()
        val afterInsert = doc.copy(layers = listOf(item(9, 0)) + doc.layers.take(5), active = 3)
        assertEquals(RasterView(CanvasOrientation.PORTRAIT, setOf(4)), pending.forDocument(afterInsert))
        val afterRemoval = doc.copy(layers = doc.layers.take(1), active = 0)
        assertEquals(RasterView(CanvasOrientation.PORTRAIT), pending.forDocument(afterRemoval))
        assertEquals(RasterView(CanvasOrientation.LANDSCAPE), StudioProjectView(state).forDocument(doc))
    }

    @Test fun copyingLockedPaintToANewLayerRequiresAVisibleSourceAndEditableParent() {
        val state = StudioState()
        val layer = item(10, 1).copy(locked = true)
        val group = item(11, 0, LayerKind.Group)
        fun canCopy(source: StudioLayer, parent: StudioLayer = group): Boolean {
            state.document = doc.copy(
                active = 0, layers = listOf(source, parent), selection = CanvasArea(1, 1, 3, 3),
            )
            return state.available(Command.CopySelectionNew)
        }
        assertTrue(canCopy(layer))
        assertFalse(state.document.editable)
        assertFalse(state.available(Command.CutSelectionNew))
        assertFalse(state.available(Command.CopySelectionHere))
        assertFalse(state.available(Command.CutSelectionHere))
        assertFalse(state.available(Command.EraseSelection))
        assertFalse(canCopy(layer, group.copy(locked = true)))
        assertFalse(canCopy(layer, group.copy(visible = false)))
        assertFalse(canCopy(layer.copy(visible = false)))
        assertFalse(canCopy(layer.copy(isBackground = true)))
        assertFalse(canCopy(layer.copy(node = layer.node.copy(maskEnabled = true, maskSelected = true))))
    }

    @Test fun markedFillsEditPixelsWithoutBecomingPlainPaintLayers() {
        val state = StudioState()
        val base = item(1, 0)
        val region = CanvasArea(1, 1, 3, 3)
        val commands = listOf(
            Command.Clear, Command.FlipLayerH, Command.FlipLayerV, Command.Transform, Command.Cut,
            Command.CopySelectionHere, Command.CutSelectionHere,
            Command.CopySelectionNew, Command.CutSelectionNew, Command.Filters, Command.Tone,
        )
        for (kind in listOf(LayerKind.Fill, LayerKind.PaintedFill, LayerKind.Pattern)) {
            val layer = item(2, 0, kind, if (kind == LayerKind.Pattern) (2 shl 16) or 3 else -1)
            val editable = kind != LayerKind.Pattern
            val single = doc.copy(active = 0, layers = listOf(layer), selection = region)
            state.document = single
            assertEquals(editable, state.canDraw())
            assertEquals(editable, state.canDraw(erase = true))
            assertEquals(editable, single.canClearFromDrawer(0))
            assertFalse(layer.supportsPaint)
            assertFalse(state.available(Command.EraseSelection), kind.name)
            assertTrue(single.structured)
            assertFalse(single.independentFrames)
            assertTrue(state.available(Command.Rasterize))
            for (command in commands) assertEquals(editable, state.available(command), "$kind $command")
            for (protected in listOf(layer.copy(locked = true), layer.copy(visible = false))) {
                state.document = single.copy(layers = listOf(protected))
                assertFalse(state.canDraw())
                assertFalse(state.document.canClearFromDrawer(0))
                for (command in commands) assertFalse(state.available(command), "$kind $command")
            }
            state.document = single.copy(active = 1, layers = listOf(base, layer))
            assertFalse(state.available(Command.MergeDown))
            assertFalse(state.available(Command.Animation))
            assertFalse(state.available(Command.ApplyMask))
        }
    }

    @Test fun foregroundFillAcceptsHiddenTargetsButRespectsPlaneAndAncestorLocks() {
        val group = item(2, 0, LayerKind.Group).copy(visible = false)
        fun allowed(target: StudioLayer, parent: StudioLayer = group) =
            doc.copy(active = 0, layers = listOf(target, parent)).canFillLayerForeground()

        assertFalse(doc.copy(active = -1).canFillLayerForeground())
        for (kind in listOf(LayerKind.Paint, LayerKind.Fill, LayerKind.PaintedFill)) {
            val host = item(1, 1, kind).copy(visible = false, alphaLocked = true)
            val mask = host.copy(node = host.node.copy(maskSelected = true, maskEnabled = false))
            for (target in listOf(host, mask)) {
                assertTrue(allowed(target), kind.name)
                assertFalse(allowed(target.copy(locked = true)))
                assertFalse(allowed(target, group.copy(locked = true)))
            }
            val lockedMask = mask.node.copy(maskLocked = true)
            assertFalse(allowed(mask.copy(node = lockedMask)))
            assertTrue(allowed(host.copy(node = lockedMask.copy(maskSelected = false))))
        }
        for (kind in listOf(LayerKind.Group, LayerKind.Adjustment, LayerKind.Clone, LayerKind.Pattern)) {
            assertFalse(allowed(item(1, 1, kind)), kind.name)
        }
    }

    @Test fun localSelectionMasksAreScopedToTheCurrentLayerAndHonorGroupLocks() {
        val state = StudioState()
        val child = StudioLayer(1, "Ink", true, false, 255, node = LayerNode(depth = 1))
        val folder = StudioLayer(2, "Folder", true, false, 255, node = LayerNode(kind = LayerKind.Group))
        val global = PaintingSavedSelection("a", "Any", null)
        val local = PaintingSavedSelection("b", "Edge", null, child.id)
        state.savedSelections.publish(listOf(global, local), true)
        val doc = StudioDocument(16, 16, listOf(child, folder), 0, false, false, false, CanvasArea(1, 2, 4, 5))
        state.document = doc
        assertTrue(state.available(Command.AddSelectionMask))
        assertEquals(listOf(global, local), state.savedSelections.forLayer(doc))
        state.markedLayerIds = setOf(child.id, folder.id)
        assertFalse(state.available(Command.AddSelectionMask))
        state.markedLayerIds = emptySet()
        state.document = doc.copy(active = 1)
        assertTrue(state.available(Command.AddSelectionMask))
        assertEquals(listOf(global), state.savedSelections.forLayer(state.document))
        val groupMask = local.copy(id = "c", hostId = folder.id)
        state.savedSelections.publish(listOf(global, local, groupMask), false)
        assertEquals(listOf(global, groupMask), state.savedSelections.forLayer(state.document))
        for (row in listOf(
            folder.copy(locked = true),
            folder.copy(node = folder.node.copy(maskEnabled = true, maskSelected = true)),
        )) {
            state.document = doc.copy(layers = listOf(child, row), active = 1)
            assertFalse(state.available(Command.AddSelectionMask))
            assertEquals(listOf(global, groupMask.copy(readOnly = true)), state.savedSelections.forLayer(state.document))
        }
        for (kind in LayerKind.entries) {
            val target = child.copy(node = LayerNode(kind, depth = 1))
            state.document = doc.copy(layers = listOf(target, folder))
            assertEquals(kind != LayerKind.Adjustment, state.available(Command.AddSelectionMask), kind.name)
        }
        state.document = doc.copy(layers = listOf(child, folder.copy(locked = true)))
        assertFalse(state.available(Command.AddSelectionMask))
        assertEquals(listOf(global, local.copy(readOnly = true)), state.savedSelections.forLayer(state.document))
        state.document = doc.copy(selection = null)
        assertFalse(state.available(Command.AddSelectionMask))
    }

    @Test fun layerStackKeysMoveWholeSiblingsAndKeepEditingWithinTheParent() {
        val state = StudioState()
        val base = StudioLayer(1, "Base", true, false, 255)
        val child = StudioLayer(2, "Child", true, false, 255, node = LayerNode(depth = 1))
        val folder = StudioLayer(3, "Folder", true, false, 255, node = LayerNode(kind = LayerKind.Group))
        val doc = StudioDocument(32, 24, listOf(base, child, folder), 0, false, false, false)
        state.document = doc
        assertFalse(state.available(Command.PreviousLayer))
        assertEquals(1, doc.adjacentLayer(Command.NextLayer))
        assertEquals(LayerEdit.Move(0, 2), state.layerShortcutEdit(Command.MoveLayerUp))
        assertFalse(state.available(Command.MoveLayerDown))
        assertFalse(state.available(Command.MoveLayerOut))
        state.document = doc.copy(active = 2)
        assertFalse(state.available(Command.NextLayer))
        assertEquals(1, state.document.adjacentLayer(Command.PreviousLayer))
        assertEquals(LayerEdit.Move(2, 0), state.layerShortcutEdit(Command.MoveLayerDown))
        assertEquals(LayerEdit.Node(2, NodeAction.FlattenGroup), state.layerShortcutEdit(Command.FlattenGroup))
        state.document = doc.copy(active = 2, layers = listOf(base, child.copy(locked = true), folder))
        assertFalse(state.available(Command.FlattenGroup))
        state.document = doc.copy(active = 1)
        assertFalse(state.available(Command.MoveLayerDown))
        assertFalse(state.available(Command.MoveLayerUp))
        assertEquals(LayerEdit.Node(1, NodeAction.MoveOut), state.layerShortcutEdit(Command.MoveLayerOut))
        state.markedLayerIds = setOf(child.id, base.id)
        assertEquals(LayerEdit.Branches(1, listOf(0, 1), NodeAction.Group, name = "Team"),
            state.layerShortcutEdit(Command.NewGroup, groupName = "Team"))
        state.document = doc.copy(active = 1, layers = listOf(base, child, folder.copy(locked = true)))
        assertFalse(state.available(Command.MoveLayerOut))
        assertFalse(state.available(Command.NewGroup))
        state.document = doc.copy(active = 1, layers = listOf(base, child.copy(
            node = child.node.copy(maskEnabled = true, maskSelected = true)), folder))
        assertFalse(state.available(Command.MoveLayerOut))
    }

    @Test fun propertyShortcutsDistinguishMaskAndHostAndRespectParentLocks() {
        val state = StudioState()
        val host = StudioLayer(1, "Ink", true, false, 255, node = LayerNode(maskEnabled = true))
        val mask = host.copy(node = host.node.copy(maskSelected = true))
        fun focus(row: StudioLayer) {
            state.document = StudioDocument(32, 24, listOf(row), 0, false, false, false)
        }
        focus(host)
        assertEquals(LayerEdit.Node(0, NodeAction.SelectMask), state.layerShortcutEdit(Command.AddMask))
        assertEquals(LayerEdit.Show(0, false), state.layerShortcutEdit(Command.ToggleLayerVisibility))
        assertEquals(LayerEdit.AlphaLock(0, true), state.layerShortcutEdit(Command.ToggleAlphaLock))
        assertEquals(LayerEdit.Lock(0, true), state.layerShortcutEdit(Command.ToggleLayerLock))
        for (row in listOf(host, mask)) {
            focus(row)
            assertEquals(LayerEdit.Node(0, NodeAction.InvertMask), state.layerShortcutEdit(Command.InvertMask))
            assertEquals(LayerEdit.Node(0, NodeAction.RemoveMask), state.layerShortcutEdit(Command.RemoveMask))
            focus(row.copy(node = row.node.copy(maskLocked = true)))
            assertFalse(state.available(Command.InvertMask))
            assertFalse(state.available(Command.RemoveMask))
        }
        focus(mask)
        assertFalse(state.available(Command.AddMask))
        assertFalse(state.available(Command.ToggleAlphaLock))
        assertEquals(LayerEdit.Node(0, NodeAction.LockMask, 1), state.layerShortcutEdit(Command.ToggleLayerLock))
        assertEquals(LayerEdit.Node(0, NodeAction.EnableMask, 0), state.layerShortcutEdit(Command.ToggleLayerVisibility))
        state.document = state.document.copy(layers = listOf(
            host.copy(node = host.node.copy(depth = 1)),
            StudioLayer(2, "Group", true, true, 255, node = LayerNode(kind = LayerKind.Group)),
        ))
        for (action in listOf(Command.AddMask, Command.ToggleAlphaLock, Command.InvertMask,
            Command.RemoveMask)) assertFalse(state.available(action))
        assertFalse(state.available(Command.AddLayer))
        assertTrue(state.available(Command.StampVisible))
        assertEquals(
            LayerEdit.Node(0, NodeAction.StampVisible, name = "Projection"),
            state.layerShortcutEdit(Command.StampVisible, stampName = "Projection"),
        )
        focus(host.copy(isBackground = true, node = LayerNode()))
        assertFalse(state.available(Command.AddMask))
        assertFalse(state.available(Command.ToggleLayerLock))
        assertFalse(state.available(Command.ToggleAlphaLock))
        assertTrue(state.available(Command.StampVisible))
        state.editingText = true
        for (action in layerEditCommands) assertFalse(state.available(action))
    }

    @Test fun alphaLockedFillsCanStillDrawButRejectErasuresAndMoves() {
        val state = StudioState()
        for (kind in listOf(LayerKind.Fill, LayerKind.PaintedFill)) {
            val layer = item(2, 0, kind, -1).copy(alphaLocked = true)
            state.document = doc.copy(active = 0, layers = listOf(layer), selection = CanvasArea(1, 1, 3, 3))
            assertTrue(state.canDraw())
            assertFalse(state.canDraw(erase = true))
            assertEquals(Res.string.layer_alpha_lock, state.actions.message)
            assertFalse(state.document.canClearFromDrawer(0))
            assertTrue(state.available(Command.Filters))
            for (command in listOf(Command.Clear, Command.Cut, Command.EraseSelection, Command.Transform)) {
                assertFalse(state.available(command), "$kind $command")
            }
        }
    }

    @Test fun markedFillMasksHaveIndependentInkOpacityAndLocks() {
        val state = StudioState()
        val group = item(3, 0, LayerKind.Group)
        fun select(layer: StudioLayer, parent: StudioLayer = group) {
            state.document = doc.copy(active = 0, layers = listOf(layer, parent))
        }
        for (kind in listOf(LayerKind.Fill, LayerKind.PaintedFill)) {
            val node = LayerNode(kind, 1, -1, maskEnabled = true, maskSelected = true, maskOpacity = 181)
            val mask = item(2, 1).copy(node = node, opacity = 107, alphaLocked = true)
            select(mask)
            assertTrue(mask.supportsTransparencyMask)
            assertTrue(state.canDraw(erase = true))
            assertTrue(state.available(Command.Transform))
            assertFalse(state.available(Command.ApplyMask))
            assertFalse(state.available(Command.Filters))
            assertFalse(state.available(Command.Rasterize))
            assertTrue(state.available(Command.IncreaseLayerOpacity))
            assertEquals(181, mask.targetOpacity)
            val edits = mutableListOf<LayerEdit.Opacity>()
            state.layerOpacity.onPreview = { fail("Mask opacity must not preview on the host") }
            val drag = state.layerOpacity.begin(0, mask.id, inline = true)
            drag.change(80)
            drag.finish(edits::add)
            assertEquals(LayerEdit.Opacity(0, 80, mask = true), edits.single())
            val unlocked = mask.copy(alphaLocked = false)
            select(unlocked)
            assertEquals(LayerEdit.Node(0, NodeAction.ApplyMask), state.layerShortcutEdit(Command.ApplyMask))
            select(unlocked.copy(node = node.copy(maskEnabled = false)))
            assertFalse(state.canDraw())
            assertFalse(state.available(Command.ApplyMask))
            assertTrue(state.document.canStepLayerOpacity())
            val locked = node.copy(maskLocked = true)
            select(unlocked.copy(node = locked))
            assertFalse(state.canDraw())
            assertFalse(state.document.canStepLayerOpacity())
            assertFalse(state.available(Command.ApplyMask))
            assertFalse(state.available(Command.DeleteLayer))
            select(unlocked, group.copy(locked = true))
            assertFalse(state.canDraw())
            assertFalse(state.document.canStepLayerOpacity())
            assertFalse(state.available(Command.ApplyMask))
            val host = unlocked.copy(node = locked.copy(maskSelected = false))
            select(host)
            assertEquals(107, host.targetOpacity)
            assertTrue(state.canDraw())
            assertFalse(state.available(Command.ApplyMask))
            assertFalse(state.available(Command.DeleteLayer))
        }
    }

    @Test fun liveGeneratorOnlyExposesPixelsOnTheMask() {
        val state = StudioState()
        val generator = item(1, 0, LayerKind.Pattern, (2 shl 16) or 3)
        fun select(node: LayerNode) {
            state.document = doc.copy(layers = listOf(generator.copy(node = node)), active = 0)
        }
        select(generator.node)
        assertTrue(generator.supportsTransparencyMask)
        assertEquals(LayerEdit.Node(0, NodeAction.AddMask), state.layerShortcutEdit(Command.AddMask))
        assertFalse(state.document.editable)
        assertFalse(state.available(Command.ToggleAlphaLock))
        val mask = generator.node.copy(maskSelected = true, maskEnabled = true)
        select(mask)
        assertTrue(state.canDraw(erase = true))
        assertTrue(state.document.canStepLayerOpacity())
        assertTrue(state.available(Command.Transform))
        assertTrue(state.available(Command.InvertMask))
        assertFalse(state.available(Command.ApplyMask))
        assertFalse(state.available(Command.Rasterize))
        select(mask.copy(maskLocked = true))
        assertFalse(state.canDraw())
        assertFalse(state.available(Command.InvertMask))
        select(mask.copy(maskSelected = false))
        assertFalse(state.document.editable)
        assertEquals(LayerEdit.Node(0, NodeAction.SelectMask), state.layerShortcutEdit(Command.AddMask))
    }

    @Test fun cloneAndPaperNeverAcquireMaskOperations() {
        val state = StudioState()
        val rows = listOf(item(1, 0, LayerKind.Clone), item(2, 0).copy(isBackground = true))
        for (row in rows) {
            val selected = row.copy(node = row.node.copy(maskSelected = true, maskEnabled = true))
            state.document = doc.copy(layers = listOf(selected), active = 0)
            assertFalse(selected.supportsTransparencyMask)
            assertFalse(state.document.editable)
            assertFalse(state.document.canStepLayerOpacity())
            assertFalse(state.available(Command.ApplyMask))
            assertFalse(state.available(Command.DeleteLayer))
        }
    }

    @Test fun groupAndMultiLayerPixelOperationsIncludeMarkedFillsButSkipGeneratorsAndProtectedChildren() {
        val state = StudioState()
        val rows = listOf(
            item(1, 0), item(2, 1, LayerKind.Fill), item(3, 1, LayerKind.Pattern, (2 shl 16) or 3),
            item(4, 1, LayerKind.PaintedFill), item(5, 1, LayerKind.Fill).copy(locked = true),
            item(6, 0, LayerKind.Group),
        )
        state.document = doc.copy(active = 5, layers = rows)
        assertEquals(listOf(1, 3), state.filterTargets())
        assertEquals(listOf(1, 3), state.transformTargets())
        state.markedLayerIds = setOf(1L, 2L, 3L, 4L)
        assertEquals(listOf(0, 1, 3), state.filterTargets())
        assertEquals(listOf(0, 1, 3), state.transformTargets())
        state.document = state.document.copy(layers = rows.dropLast(1) + rows.last().copy(visible = false))
        assertEquals(listOf(0), state.filterTargets())
        assertEquals(listOf(0), state.transformTargets())
        state.markedLayerIds = emptySet()
        state.document = state.document.copy(active = 3)
        assertFalse(state.canDraw())
        assertFalse(state.available(Command.Filters))
        assertFalse(state.available(Command.Transform))
    }

    @Test fun filterTargetsExpandNestedGroupsOnceAndRespectProtectedBranches() {
        val state = StudioState()
        state.document = doc.copy(active = 4)
        assertEquals(listOf(1, 2), state.filterTargets())
        assertTrue(state.available(Command.Filters))
        state.markedLayerIds = setOf(10L, 12L, 13L, 14L, 15L)
        assertEquals(listOf(0, 1, 2), state.filterTargets())
        state.markedLayerIds = setOf(12L, 13L)
        fun change(index: Int, layer: StudioLayer) {
            val old = state.document
            state.document = old.copy(layers = old.layers.toMutableList().apply { set(index, layer) })
        }
        change(3, doc.layers[3].copy(visible = false))
        assertEquals(listOf(1), state.filterTargets())
        assertEquals(setOf(12L, 13L), state.markedLayerIds)
        change(1, doc.layers[1].copy(locked = true))
        assertTrue(state.markedLayerIds.isEmpty())
        assertFalse(state.available(Command.FilterRecentApply))
        change(3, doc.layers[3])
        assertEquals(listOf(2), state.filterTargets())
        change(2, doc.layers[2].copy(node = LayerNode(depth = 2, maskEnabled = true, maskSelected = true)))
        assertFalse(state.available(Command.Filters))
    }

    @Test fun adjustmentShortcutsUseOneUnlockedEffectEvenWhenHiddenOrReachedThroughAGroup() {
        val state = StudioState()
        val effect = item(12, 2, LayerKind.Adjustment, LayerAdjustment.Invert.encode()).copy(visible = false)
        val inner = item(13, 1, LayerKind.Group).copy(visible = false)
        val outer = item(14, 0, LayerKind.Group)
        val rows = listOf(item(10, 0), effect, inner, outer)
        state.document = doc.copy(layers = rows, active = 1)
        assertEquals(listOf(1), state.filterTargets())
        state.markedLayerIds = setOf(effect.id)
        assertEquals(listOf(1), state.filterTargets())
        state.document = state.document.copy(active = 3)
        state.markedLayerIds = setOf(inner.id, effect.id)
        assertEquals(listOf(1), state.filterTargets())
        assertTrue(state.available(Command.FilterRecentApply))
        assertTrue(state.transformTargets().isEmpty())
        for (index in 1..3) {
            val locked = rows.toMutableList().apply { this[index] = this[index].copy(locked = true) }
            state.document = doc.copy(layers = locked, active = 3)
            assertFalse(state.available(Command.Filters))
            state.document = state.document.copy(active = 1)
            assertFalse(state.available(Command.Invert))
        }
    }

    @Test fun mixedFilterTargetsNeverFallBackToReplacingAnEffect() {
        val state = StudioState()
        val layer = item(10, 0)
        val effect = item(11, 0, LayerKind.Adjustment, LayerAdjustment.Invert.encode())
        fun targets(other: StudioLayer): List<Int> {
            state.document = doc.copy(layers = listOf(other, effect), active = 1)
            state.markedLayerIds = setOf(other.id)
            return state.filterTargets()
        }
        assertEquals(listOf(0), targets(layer))
        assertTrue(targets(layer.copy(visible = false)).isEmpty())
        assertTrue(targets(effect.copy(id = 12)).isEmpty())
        assertEquals(listOf(1), targets(layer.copy(locked = true)))
    }

    @Test fun transformTargetsShareTheGroupWalkButRespectAlphaAndMaskLocks() {
        val state = StudioState()
        val rows = doc.layers.toMutableList()
        rows[1] = rows[1].copy(alphaLocked = true)
        state.document = doc.copy(active = 4, layers = rows.toList())
        assertTrue(state.available(Command.Transform))
        assertEquals(listOf(2), state.transformTargets())
        state.markedLayerIds = setOf(10L, 12L, 13L, 14L)
        assertEquals(listOf(0, 2), state.transformTargets())
        assertEquals(listOf(0, 1, 2), state.filterTargets())
        state.markedLayerIds = emptySet()
        state.document = state.document.copy(active = 1)
        assertFalse(state.available(Command.Transform))
        rows[1] = rows[1].copy(node = rows[1].node.copy(maskEnabled = true, maskSelected = true))
        state.document = state.document.copy(layers = rows.toList())
        assertEquals(listOf(1), state.transformTargets())
        state.markedLayerIds = setOf(12L)
        assertEquals(listOf(2), state.transformTargets())
    }

    @Test fun filterMarksTrackIdsAndAreNotResurrectedAfterRemovingARow() {
        val state = StudioState()
        val rows = listOf(item(41, 0), item(42, 0), item(43, 0))
        state.document = doc.copy(layers = rows, active = 0)
        state.markedLayerIds = setOf(42L)
        assertEquals(listOf(0, 1), state.filterTargets())
        state.document = state.document.copy(layers = listOf(rows[0], rows[2], rows[1]))
        assertEquals(listOf(0, 2), state.filterTargets())
        state.document = state.document.copy(layers = rows.take(2))
        state.document = state.document.copy(layers = rows)
        assertTrue(state.markedLayerIds.isEmpty())
        assertEquals(listOf(0), state.filterTargets())
    }

    @Test fun rejectedStrokesRepeatTheReasonForTheActiveLayerOrItsAncestors() {
        val state = StudioState()
        fun rejected(document: StudioDocument, message: StringResource, icon: DrawableResource) {
            state.document = document
            repeat(2) {
                val before = state.actions.revision
                assertFalse(state.canDraw())
                assertEquals(message, state.actions.message)
                assertEquals(icon, state.actions.icon)
                assertEquals(before + 1, state.actions.revision)
            }
        }
        fun replace(index: Int, layer: StudioLayer) = doc.copy(
            layers = doc.layers.mapIndexed { i, row -> if (i == index) layer else row },
        )
        val ink = doc.layers[2]
        val mask = ink.node.copy(maskSelected = true, maskEnabled = true)
        val filter = item(16, 0, LayerKind.Adjustment, LayerAdjustment.Invert.encode())
        rejected(doc.copy(active = 4), Res.string.canvas_toast_group_not_drawable, Res.drawable.ic_folder)
        rejected(
            doc.copy(active = 1, layers = listOf(item(10, 0), filter)),
            Res.string.canvas_toast_filter_not_drawable, Res.drawable.ic_image_adjust,
        )
        for (locked in listOf(
            doc.copy(active = 0, layers = listOf(item(10, 0).copy(isBackground = true))),
            replace(2, ink.copy(locked = true)),
            replace(2, ink.copy(node = mask.copy(maskLocked = true))),
            replace(2, ink.copy(node = mask, locked = true)),
            replace(4, doc.layers[4].copy(locked = true)),
        )) rejected(locked, Res.string.canvas_toast_layer_locked, Res.drawable.ic_lock)
        for (hidden in listOf(
            replace(2, ink.copy(visible = false)),
            replace(2, ink.copy(node = mask.copy(maskEnabled = false))),
            replace(4, doc.layers[4].copy(visible = false)),
        )) rejected(hidden, Res.string.canvas_toast_layer_hidden, Res.drawable.ic_eye_off)
    }

    @Test fun successfulStrokesStaySilentAndAlphaLockOnlyBlocksErasingHostPixels() {
        val state = StudioState()
        val ink = item(10, 0)
        val mask = LayerNode(maskEnabled = true, maskSelected = true)
        val alphaLocked = ink.copy(alphaLocked = true)
        for (target in listOf(
            ink,
            ink.copy(node = mask.copy(maskEnabled = false, maskLocked = true, maskSelected = false)),
            alphaLocked.copy(node = mask),
        )) {
            state.document = doc.copy(active = 0, layers = listOf(target))
            assertTrue(state.canDraw())
            assertTrue(state.canDraw(erase = true))
        }
        state.document = doc.copy(active = 0, layers = listOf(alphaLocked))
        assertTrue(state.canDraw())
        assertNull(state.actions.message)
        assertNull(state.actions.icon)
        assertEquals(0L, state.actions.revision)
        assertFalse(state.canDraw(erase = true))
        assertEquals(Res.string.layer_alpha_lock, state.actions.message)
        assertEquals(Res.drawable.ic_lock, state.actions.icon)
        assertEquals(1L, state.actions.revision)
    }

    @Test fun onlyMarkedPaperRejectsPaintEvenIfOlderMetadataOmitsTheLock() {
        val bottom = item(1, 0).copy(name = "Paper")
        val paper = item(2, 0).copy(isBackground = true)
        val state = StudioState()
        state.document = doc.copy(layers = listOf(bottom, paper), active = 1)
        assertFalse(state.document.editable)
        assertFalse(state.available(Command.Clear))
        assertFalse(state.available(Command.Filters))
        state.document = state.document.copy(active = 0)
        assertTrue(state.document.editable)
        assertTrue(state.available(Command.Clear))
    }

    @Test fun alphaDependenciesDisableFrameIsolationAndMergingWithoutRestrictingStaticRevp() {
        val rows = listOf(item(10, 0), item(11, 0), item(12, 0))
        val state = StudioState()
        for (mode in LayerAlpha.entries) {
            val top = rows.last().copy(node = LayerNode(alpha = mode))
            val layerStack = rows.dropLast(1) + top
            state.document = doc.copy(active = 2, layers = layerStack)
            assertFalse(state.document.structured)
            assertEquals(mode == LayerAlpha.Normal, state.available(Command.Animation))
            assertEquals(mode == LayerAlpha.Normal, state.available(Command.MergeDown))
            assertEquals(mode == LayerAlpha.Normal, FrameSequence.from(state.document, false).playable)
            assertEquals(mode == LayerAlpha.Normal, FrameDisplay().destination(state.document, Command.PreviousFrame) != null)
            state.document = state.document.copy(active = 1)
            assertEquals(mode != LayerAlpha.Clip, state.available(Command.MergeDown))
        }
    }

    @Test fun mergeDownAcceptsEitherMaskButCannotDiscardProtectedPixelsOrDependencies() {
        val state = StudioState()
        val lower = item(10, 1).copy(node = LayerNode(depth = 1, maskEnabled = false))
        val upper = item(11, 1).copy(node = LayerNode(depth = 1, maskEnabled = true))
        val group = item(12, 0, LayerKind.Group).copy(node = LayerNode(LayerKind.Group, maskEnabled = true))
        fun allowed(
            bottom: StudioLayer = lower, top: StudioLayer = upper,
            parent: StudioLayer = group, extra: StudioLayer? = null,
        ): Boolean {
            state.document = doc.copy(active = 1, layers = listOfNotNull(bottom, top, extra, parent))
            return state.available(Command.MergeDown)
        }
        for (a in listOf(null, true, false)) for (b in listOf(null, true, false)) {
            val bottom = lower.copy(node = lower.node.copy(maskEnabled = a))
            val top = upper.copy(node = upper.node.copy(maskEnabled = b))
            assertTrue(allowed(bottom, top), "lower=$a upper=$b")
        }
        assertTrue(allowed(top = upper.copy(isReference = true)))
        assertFalse(allowed(parent = group.copy(locked = true)))
        assertFalse(allowed(parent = group.copy(visible = false)))
        assertFalse(allowed(extra = upper.copy(id = 13, node = upper.node.copy(alpha = LayerAlpha.Clip))))
        for (index in 0..1) {
            assertFalse(allowed(extra = item(13, 1, LayerKind.Clone, index)))
            val row = if (index == 0) lower else upper
            val protected = listOf(
                row.copy(node = row.node.copy(maskSelected = true)), row.copy(node = row.node.copy(maskLocked = true)),
                row.copy(node = row.node.copy(alpha = LayerAlpha.Inherit)), row.copy(blend = LayerMode.Multiply),
                row.copy(locked = true), row.copy(alphaLocked = true), row.copy(visible = false),
            )
            for (layer in protected) {
                assertFalse(if (index == 0) allowed(bottom = layer) else allowed(top = layer), layer.toString())
            }
        }
        state.document = doc.copy(active = 1, layers = listOf(item(1, 0).copy(isBackground = true), item(2, 0)))
        assertFalse(state.available(Command.MergeDown))
    }

    @Test
    fun maskSelectionSeparatesPaintAlphaLocksAndDisablesUnsafeCommands() {
        val state = StudioState()
        fun select(mask: Boolean, enabled: Boolean) {
            val target = LayerNode(maskEnabled = enabled, maskSelected = mask)
            val row = item(11, 0).copy(node = target, alphaLocked = true)
            state.document = doc.copy(active = 1, layers = listOf(item(10, 0), row))
        }
        select(mask = true, enabled = true)
        assertTrue(state.document.structured)
        assertTrue(state.available(Command.Clear))
        assertFalse(state.available(Command.MergeDown))
        assertFalse(state.available(Command.Animation))
        select(mask = true, enabled = false)
        assertFalse(state.document.editable)
        select(mask = false, enabled = false)
        assertTrue(state.document.editable)
        assertFalse(state.available(Command.Clear))
    }

    @Test fun maskLockKeepsItsHostPaintableButProtectsTheWholeBranchFromDestructiveActions() {
        val state = StudioState()
        val ink = doc.layers[2]
        val selected = ink.node.copy(maskEnabled = true, maskSelected = true, maskLocked = true)
        fun layers(node: LayerNode, hostLocked: Boolean = false, ancestorLocked: Boolean = false) =
            doc.layers.dropLast(1).mapIndexed { i, layer ->
                when (i) {
                    2 -> ink.copy(node = node, locked = hostLocked)
                    4 -> layer.copy(locked = ancestorLocked)
                    else -> layer
                }
            }
        state.document = doc.copy(layers = layers(selected))
        assertFalse(state.document.editable)
        assertFalse(state.available(Command.Clear))
        assertFalse(state.available(Command.Transform))
        assertTrue(state.available(Command.LayerToSelection))
        assertEquals(LayerEdit.Node(2, NodeAction.LockMask, 0), state.document.layers[2].toggleTargetLock(2))

        state.document = doc.copy(layers = layers(selected.copy(maskSelected = false)))
        assertTrue(state.document.editable)
        assertTrue(state.available(Command.Clear))
        assertEquals(LayerEdit.Lock(2, true), state.document.layers[2].toggleTargetLock(2))
        assertFalse(state.document.canDelete(2))
        assertFalse(state.document.canDelete(4))
        assertFalse(state.document.canDeleteSelection(setOf(1, 3)))
        assertFalse(state.document.canFlatten(4))
        assertTrue(state.document.canDelete(1))

        val unlocked = selected.copy(maskLocked = false)
        assertFalse(doc.copy(layers = layers(unlocked, hostLocked = true)).editable)
        assertFalse(doc.copy(layers = layers(unlocked, ancestorLocked = true)).editable)
        val restored = doc.copy(layers = layers(unlocked))
        assertTrue(restored.editable)
        assertTrue(restored.canDelete(2))
        assertTrue(restored.canDelete(4))
        assertTrue(restored.canDeleteSelection(setOf(1, 3)))
        assertTrue(restored.canFlatten(4))
    }

    @Test fun filterRasterizationRemovesALayerAndHonorsAncestorLocks() {
        val filter = item(11, 0, LayerKind.Adjustment, LayerAdjustment.Invert.encode())
        val single = doc.copy(layers = listOf(filter), active = 0)
        assertFalse(single.canRasterize(0))
        assertFalse(single.canRasterize(-1))
        assertFalse(single.canRasterize(1))
        val stack = single.copy(layers = listOf(item(12, 0), filter), active = 1)
        assertTrue(stack.canRasterize(1))
        assertFalse(stack.canRasterize(0))
        assertFalse(stack.copy(layers = listOf(item(12, 0), filter.copy(locked = true))).canRasterize(1))
        val nested = listOf(
            item(1, 1), filter.copy(node = filter.node.copy(depth = 1)),
            item(2, 0, LayerKind.Group).copy(locked = true),
        )
        assertFalse(stack.copy(layers = nested).canRasterize(1))
        assertFalse(stack.copy(layers = nested).canRasterize(2))
        assertTrue(single.copy(layers = listOf(item(11, 0, LayerKind.Fill))).canRasterize(0))
        assertTrue(doc.canRasterize(5))
    }

    @Test fun flattenRequiresChildrenWithoutLocksOrExternalReferences() {
        assertFalse(doc.canFlatten(4))
        assertFalse(doc.canFlatten(2))
        val stack = doc.layers.dropLast(1)
        assertTrue(doc.copy(layers = stack).canFlatten(4))
        val locked = stack.mapIndexed { index, row -> if (index == 2) row.copy(locked = true) else row }
        assertFalse(doc.copy(layers = locked).canFlatten(4))
        assertFalse(doc.copy(layers = listOf(item(1, 0, LayerKind.Group))).canFlatten(0))
    }

    @Test fun passThroughBlocksMergingOnlyTheDependentBranchAndPreservesItsStyleControls() {
        val stack = doc.layers.dropLast(1).mapIndexed { index, layer ->
            if (index == 3) layer.copy(node = layer.node.copy(passThrough = true)) else layer
        }
        val state = StudioState()
        state.document = doc.copy(layers = stack, active = 3)
        assertFalse(state.document.canFlatten(3))
        assertFalse(state.available(Command.FlattenGroup))
        assertNull(state.layerShortcutEdit(Command.FlattenGroup))
        assertTrue(state.available(Command.DecreaseLayerOpacity))
        state.document = state.document.copy(active = 4)
        assertEquals(LayerEdit.Node(4, NodeAction.FlattenGroup), state.layerShortcutEdit(Command.FlattenGroup))
    }

    @Test fun foldingSkipsWholeBranchesAndRetainsTheDocumentIndex() {
        assertEquals(listOf(5, 4, 0), doc.visibleRows(setOf(14L)).map { it.index })
        assertEquals(listOf(5, 4, 3, 1, 0), doc.visibleRows(setOf(13L)).map { it.index })
        assertEquals(listOf(3, 4), doc.ancestors(2).toList())
        assertEquals(3, doc.sibling(1, true))
        assertNull(doc.sibling(2, true))
        assertEquals(0, doc.sibling(4, false))
        assertEquals(4, doc.sibling(0, true))
        assertEquals(listOf(3), doc.groupTargets(1))
        assertEquals(emptyList(), doc.groupTargets(4))
    }

    @Test fun batchMoveUsesOutermostRootsAndOnlyOffersSafeGroupBoundaries() {
        // Marking a nested group's child does not make that parent a destination or add a second root.
        assertEquals(LayerGroupMoves(parent = 4), doc.groupMoves(setOf(1, 2, 3)))
        assertEquals(LayerGroupMoves(listOf(4, 3)), doc.groupMoves(setOf(2, 5)))
        assertEquals(LayerGroupMoves(), doc.groupMoves(setOf(2, 4)))
        assertEquals(LayerGroupMoves(), doc.groupMoves(emptySet()))
        assertEquals(LayerGroupMoves(), doc.groupMoves(setOf(0, 99)))
        val locked = doc.copy(layers = doc.layers.map { if (it.id == 14L) it.copy(locked = true) else it })
        assertEquals(LayerGroupMoves(), locked.groupMoves(setOf(1, 5)))
        assertEquals(LayerGroupMoves(), locked.groupMoves(setOf(0, 5)))

        val limit = LayerNode.MAX_DEPTH
        val groups = (limit downTo 0).map { item(it.toLong(), it, LayerKind.Group) }
        val deep = doc.copy(layers = groups + item(100, 1) + item(101, 0, LayerKind.Group))
        val moves = deep.groupMoves(setOf(limit + 1, limit + 2))
        assertEquals((limit downTo 2).toList(), moves.targets)
    }

    @Test fun protectedSourcesAndHiddenAncestorsDisableInvalidEdits() {
        assertFalse(doc.canDelete(2))
        assertFalse(doc.canDelete(4))
        assertTrue(doc.canDelete(5))
        assertTrue(doc.editable)
        val layers = doc.layers.toMutableList()
        layers[4] = layers[4].copy(visible = false, locked = true)
        val locked = doc.copy(layers = layers)
        assertFalse(locked.editable)
        assertFalse(locked.canDelete(1))
        assertFalse(locked.canGroup(2))
        assertFalse(doc.copy(active = 4).editable)
        assertNull(FrameDisplay(FrameMode.ONION).projection(doc))
        assertNull(FrameDisplay().destination(doc, Command.NextFrame))
    }

    @Test fun draggingIntoCollapsedGroupsAndAcrossScrolledBoundariesUsesActualSlots() {
        val drag = StudioLayerDrag(doc, doc.visibleRows(setOf(14L)), 5, Offset(120f, 20f))
        drag.pointer = Offset(120f, 75f)
        drag.update(320f, 400f, 50f, 0f, 14f)
        assertEquals(LayerEdit.Node(5, NodeAction.MoveInto, 4), drag.operation())
        assertEquals(-1, drag.slot)
        drag.pointer = Offset(120f, 96f)
        drag.update(320f, 400f, 50f, 0f, 14f)
        assertEquals(LayerEdit.Node(5, NodeAction.MoveBelow, 4), drag.operation())
        assertEquals(2, drag.slot)
        drag.pointer = Offset(325f, 96f)
        drag.update(320f, 400f, 50f, 0f, 14f)
        assertNull(drag.operation())

        val scrolled = StudioLayerDrag(doc, doc.visibleRows(emptySet()), 0, Offset(120f, 120f))
        scrolled.pointer = Offset(120f, 39f)
        scrolled.update(320f, 150f, 50f, -150f, 14f)
        assertEquals(LayerEdit.Node(0, NodeAction.MoveBelow, 2), scrolled.operation())
        assertEquals(4, scrolled.slot)
        scrolled.pointer = Offset(106f, 39f)
        scrolled.update(320f, 150f, 50f, -150f, 14f)
        assertEquals(LayerEdit.Node(0, NodeAction.MoveBelow, 3), scrolled.operation())
    }

    @Test fun droppingOntoOwnDescendantsOrIntoALockedAncestorIsCancelled() {
        val rows = doc.visibleRows(emptySet())
        val drag = StudioLayerDrag(doc, rows, 4, Offset(120f, 70f))
        drag.pointer = Offset(120f, 125f)
        drag.update(320f, 400f, 50f, 0f, 14f)
        assertNull(drag.operation())
        val locked = doc.copy(layers = doc.layers.map { if (it.id == 14L) it.copy(locked = true) else it })
        val nested = StudioLayerDrag(locked, rows, 5, Offset(120f, 20f))
        nested.pointer = Offset(120f, 125f)
        nested.update(320f, 400f, 50f, 0f, 14f)
        assertNull(nested.operation())
    }
}
