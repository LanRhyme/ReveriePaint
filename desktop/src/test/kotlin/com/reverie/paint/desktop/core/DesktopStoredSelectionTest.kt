// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.SelectionShape
import kotlin.test.*

class DesktopStoredSelectionTest {
    private val item = StoredSelectionInfo("a", "Mask 🎨")
    private val other = item.copy(id = "b")
    private val layer = LayerInfo(1, "Layer", true, 255)

    @AfterTest fun close() = Core.closeDocument()

    private fun mask(w: Int, h: Int, selected: (Int, Int) -> Boolean): ByteArray =
        ByteArray(w * h) { if (selected(it % w, it / w)) -1 else 0 }

    private fun stored(id: String = item.id) = assertNotNull(Core.storedSelectionMask(id))

    @Test fun localMasksFollowHostIdsThroughMovingDuplicatingDeletingAndUndo() {
        assertTrue(Core.newDocument(8, 8, 0))
        val host = Core.info().layers.single().id
        assertFalse(Core.saveSelection(item.id, item.name, host))
        assertTrue(Core.setSelection(2, 2, 4, 4))
        val region = mask(8, 8) { x, y -> x in 2..5 && y in 2..5 }
        assertTrue(Core.saveSelection(item.id, item.name, host))
        assertTrue(Core.saveSelection(other.id, other.name))
        assertTrue(Core.addLayer("Other"))
        assertFalse(Core.loadSelection(item.id, 0))
        assertFalse(Core.saveSelection("wrong", item.name, host))
        assertFalse(Core.renameSelection(item.id, "Wrong"))
        assertFalse(Core.deleteSelection(item.id))
        assertTrue(Core.moveLayer(0, 1))
        assertEquals(listOf(item.copy(hostIndex = 1), other), Core.storedSelections())
        assertTrue(Core.selectLayer(1))
        assertTrue(Core.setLayerLocked(1, true))
        assertTrue(Core.deselect())
        assertTrue(Core.loadSelection(item.id, 0))
        assertFalse(Core.deleteSelection(item.id))
        assertFalse(Core.updateSelection(item.id))
        assertTrue(Core.setLayerLocked(1, false))
        assertTrue(Core.duplicateLayer(1, "Copy"))
        val copy = Core.storedSelections().last()
        assertEquals(2, copy.hostIndex)
        assertNotEquals(item.id, copy.id)
        assertContentEquals(region, stored(copy.id))
        assertTrue(Core.invertSelection())
        assertTrue(Core.updateSelection(copy.id))
        assertContentEquals(region, stored())
        assertFalse(stored(copy.id).contentEquals(region))
        assertTrue(Core.removeLayer(1))
        assertEquals(listOf(other, copy.copy(hostIndex = 1)), Core.storedSelections())
        assertTrue(Core.undo())
        assertEquals(listOf(item.copy(hostIndex = 1), other, copy), Core.storedSelections())
        assertContentEquals(region, stored())
        assertTrue(Core.redo())
        assertNull(Core.storedSelectionMask(item.id))
    }

    @Test fun duplicatingAGroupCopiesEachLocalMaskAndFlattenOnlyRemovesItsOwnChildren() {
        assertTrue(Core.newDocument(5, 3, 0))
        assertTrue(Core.setSelection(0, 1, 2, 2))
        assertTrue(Core.saveSelection("one", "First", Core.info().layers.single().id))
        assertTrue(Core.addLayer("Top"))
        assertTrue(Core.setSelection(2, 0, 3, 1))
        assertTrue(Core.saveSelection("two", "Second", Core.info().layers[1].id))
        assertTrue(Core.editBranches(1, intArrayOf(0, 1), NodeAction.Group, name = "Folder"))
        assertTrue(Core.duplicateLayer(2, "Copy"))
        val both = Core.storedSelections()
        assertEquals(listOf(0, 1, 3, 4), both.map { it.hostIndex })
        assertEquals(4, both.map { it.id }.distinct().size)
        assertContentEquals(stored("one"), stored(both[2].id))
        assertContentEquals(stored("two"), stored(both[3].id))
        assertTrue(Core.editNode(5, NodeAction.FlattenGroup))
        assertEquals(both.take(2), Core.storedSelections())
        assertTrue(Core.undo())
        assertEquals(both, Core.storedSelections())
        assertTrue(Core.removeLayer(2))
        assertEquals(both.drop(2).mapIndexed { i, row -> row.copy(hostIndex = i) }, Core.storedSelections())
        assertTrue(Core.undo())
        assertEquals(both, Core.storedSelections())
    }

    @Test fun duplicatingFlatteningAndUngroupingKeepLocalMasksOnTheSurvivingIds() {
        assertTrue(Core.newDocument(5, 3, 0))
        assertTrue(Core.setSelection(0, 1, 2, 2))
        assertTrue(Core.saveSelection("child", "Child", Core.info().layers.single().id))
        assertTrue(Core.editNode(0, NodeAction.Group, name = "Folder"))
        val host = Core.info().layers[1].id
        assertTrue(Core.invertSelection())
        assertTrue(Core.saveSelection("folder", "Folder", host))
        val region = stored("folder")
        assertTrue(Core.duplicateLayer(1, "Copy"))
        val both = Core.storedSelections()
        assertEquals(listOf(0, 1, 2, 3), both.map { it.hostIndex })
        assertEquals(4, both.map { it.id }.distinct().size)
        assertContentEquals(region, stored(both.last().id))
        assertTrue(Core.editNode(3, NodeAction.FlattenGroup))
        assertEquals(both.take(2) + both.last().copy(hostIndex = 2), Core.storedSelections())
        assertTrue(Core.deleteSelection(both.last().id))
        assertContentEquals(region, stored("folder"))
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertEquals(both, Core.storedSelections())
        assertTrue(Core.editNode(3, NodeAction.Ungroup))
        assertEquals(both.take(3), Core.storedSelections())
        assertTrue(Core.undo())
        assertEquals(both, Core.storedSelections())
    }

    @Test fun groupSelectionEditsCheckAncestorsAndMaskTargetAndKeepLegacyAdjustments() {
        val inner = layer.copy(node = LayerNode(LayerKind.Group, depth = 1, passThrough = true))
        val outer = layer.copy(node = LayerNode(LayerKind.Group))
        val ink = layer.copy(node = LayerNode(depth = 2))
        assertTrue(Core.replaceDocument(2, 2, listOf(ink, inner, outer),
            arrayOf(IntArray(4), IntArray(0), IntArray(0)), 1))
        val host = Core.info().layers[1].id
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(Core.setLayerLocked(2, true))
        assertFalse(Core.saveSelection("blocked", "Locked", host))
        assertTrue(Core.setLayerLocked(2, false))
        assertTrue(Core.saveSelection("local", "Edge", host))
        assertTrue(Core.editNode(1, NodeAction.AddMask))
        assertFalse(Core.saveSelection("blocked", "Mask", host))
        assertFalse(Core.deleteSelection("local"))
        assertTrue(Core.loadSelection("local", 0))
        val adjustment = layer.copy(node = LayerNode(LayerKind.Adjustment, argument = LayerAdjustment.Invert.encode()))
        assertTrue(Core.replaceDocument(2, 2, listOf(layer, adjustment), arrayOf(IntArray(4), IntArray(0)), 1,
            selections = listOf(item.copy(hostIndex = 1)), selectionMasks = arrayOf(byteArrayOf(-1, 0, 0, 0))))
        assertTrue(Core.loadSelection(item.id, 0))
        assertFalse(Core.saveSelection("blocked", "Adjustment", Core.info().layers[1].id))
        assertTrue(Core.renameSelection(item.id, "Legacy"))
        assertTrue(Core.deleteSelection(item.id))
    }

    @Test fun localMaskCloningRejectsOverflowWithoutCreatingAPartialLayer() {
        assertTrue(Core.newDocument(2, 2, 0))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        val host = Core.info().layers.single().id
        repeat(Core.MAX_STORED_SELECTIONS) { assertTrue(Core.saveSelection("m$it", "Part", host)) }
        val before = Core.info()
        assertFalse(Core.duplicateLayer(0, "Overflow"))
        assertEquals(before, Core.info())
        assertEquals(Core.MAX_STORED_SELECTIONS, Core.storedSelections().size)
    }

    @Test fun savedMaskKeepsHolesAndIndependentBuffersAndUsesAndroidThumbnailSampling() {
        assertTrue(Core.newDocument(8, 8, 0))
        assertTrue(Core.setSelection(1, 1, 6, 6))
        assertTrue(Core.setSelection(3, 3, 2, 2, 2))
        val ring = mask(8, 8) { x, y -> x in 1..6 && y in 1..6 && !(x in 3..4 && y in 3..4) }
        val shape = Core.info().selection
        assertTrue(Core.saveSelection(item.id, item.name))
        assertEquals(listOf(item), Core.storedSelections())
        assertTrue(Core.invertSelection())
        assertContentEquals(ring, stored())
        stored().fill(0)
        assertContentEquals(ring, stored())
        val thumbnail = assertNotNull(Core.storedSelectionThumbnail(item.id))
        assertContentEquals(IntArray(64 * 64) { index ->
            val x = index % 64
            val y = index / 64
            when {
                ring[y / 8 * 8 + x / 8].toInt() != 0 -> 0xffd8d2c6.toInt()
                (x / 6 + y / 6) % 2 == 1 -> 0xff2a2d32.toInt()
                else -> 0xff222428.toInt()
            }
        }, thumbnail)
        val before = Core.info()
        assertTrue(Core.loadSelection(item.id, 0))
        val loaded = before.copy(selection = shape, undoCount = before.undoCount + 1)
        assertEquals(loaded, Core.info())
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertTrue(Core.redo())
        assertEquals(loaded, Core.info())
        assertTrue(Core.fill(2, 2, -1))
        val painted = IntArray(64)
        assertTrue(Core.readLayer(0, painted))
        assertContentEquals(IntArray(64) { ring[it].toInt() }, painted)
        assertEquals(before.storedSelectionRevision, Core.info().storedSelectionRevision)
        assertTrue(Core.undo())
        assertEquals(before.storedSelectionRevision, Core.info().storedSelectionRevision)
        assertNull(Core.storedSelectionThumbnail("missing"))
        assertNull(Core.storedSelectionMask("missing"))
    }

    @Test fun loadHasItsOwnUndoStepAndOnlyMetadataEditsChangeTheSavedRevision() {
        assertTrue(Core.newDocument(8, 4, 0))
        val blank = Core.info()
        assertTrue(Core.setSelection(0, 0, 4, 2))
        assertTrue(Core.saveSelection(item.id, item.name))
        val first = Core.info()
        assertNotEquals(blank.revision, first.revision)
        assertNotEquals(blank.storedSelectionRevision, first.storedSelectionRevision)
        assertTrue(Core.saveSelection(other.id, other.name))
        assertTrue(Core.renameSelection(other.id, "Second"))
        val renamed = Core.info()
        assertTrue(Core.renameSelection(other.id, "Second"))
        assertTrue(Core.updateSelection(other.id))
        assertEquals(renamed, Core.info())
        assertTrue(Core.setSelection(2, 0, 4, 2))
        val live = Core.info()
        assertTrue(Core.updateSelection(other.id))
        val updated = Core.info()
        assertNotEquals(renamed.storedSelectionRevision, updated.storedSelectionRevision)
        assertContentEquals(mask(8, 4) { x, y -> x in 2..5 && y < 2 }, stored(other.id))
        assertTrue(Core.deleteSelection(item.id))
        assertFalse(Core.renameSelection(item.id, "Wrong"))
        assertEquals(listOf(other.copy(name = "Second")), Core.storedSelections())
        assertTrue(Core.undo())
        assertEquals(updated.copy(redoCount = 1), Core.info())
        // Replacing the current mask with identical coverage must preserve the pending deletion.
        assertTrue(Core.loadSelection(other.id, 0))
        assertEquals(updated.copy(redoCount = 1), Core.info())
        assertTrue(Core.redo())
        assertEquals(listOf(other.copy(name = "Second")), Core.storedSelections())
        assertTrue(Core.undo())
        assertTrue(Core.loadSelection(item.id, 1))
        assertFalse(Core.redo())
        assertEquals(SelectionRect(0, 0, 6, 2), Core.info().selection)
        assertTrue(Core.loadSelection(other.id, 2))
        assertEquals(SelectionRect(0, 0, 2, 2), Core.info().selection)
        assertTrue(Core.loadSelection(other.id, 3))
        assertNull(Core.info().selection)
        assertTrue(Core.loadSelection(other.id, 0))
        assertEquals(updated.copy(undoCount = updated.undoCount + 4), Core.info())
        repeat(4) { assertTrue(Core.undo()) }
        assertEquals(updated.copy(redoCount = 4), Core.info())
        assertTrue(Core.undo())
        assertEquals(live.copy(redoCount = 5), Core.info())
        assertContentEquals(stored(), stored(other.id))
        assertTrue(Core.undo())
        assertEquals(renamed.copy(redoCount = 6), Core.info())
        assertTrue(Core.undo())
        assertEquals(listOf(item, other), Core.storedSelections())
        assertTrue(Core.undo())
        assertEquals(first.copy(redoCount = 8), Core.info())
        assertTrue(Core.undo())
        assertEquals(blank.copy(undoCount = 1, selection = first.selection, redoCount = 9), Core.info())
        assertTrue(Core.undo())
        assertEquals(blank.copy(redoCount = 10), Core.info())
        assertTrue(Core.storedSelections().isEmpty())
    }

    @Test fun importRejectsDuplicateIdsAndMalformedEntriesWithoutReplacingTheDocument() {
        val first = mask(4, 3) { x, y -> x == y }
        val second = mask(4, 3) { x, _ -> x > 1 }
        fun replace(ids: List<StoredSelectionInfo>, vararg masks: ByteArray) = Core.replaceDocument(
            4, 3, listOf(layer), arrayOf(IntArray(12)), 0,
            selections = ids, selectionMasks = arrayOf(*masks),
        )
        val names = listOf(item, other)
        assertTrue(replace(names, first.copyOf(), second))
        assertEquals(names, Core.storedSelections())
        assertContentEquals(first, stored())
        assertTrue(Core.loadSelection(item.id, 0))
        assertIs<SelectionShape.Compound>(Core.info().selection?.shape)
        assertTrue(Core.addLayer("Before"))
        val original = Core.info()
        val transient = "__transient_transform_stash_pre__123"
        assertFalse(Core.renameSelection(item.id, transient))
        assertFalse(Core.saveSelection("third", transient))
        assertFalse(replace(listOf(item.copy(name = transient)), first))
        assertFalse(replace(names, first))
        assertFalse(replace(listOf(item, item), first, second))
        assertFalse(replace(names, first, ByteArray(12)))
        assertFalse(replace(names, first, first.copyOf(11)))
        assertFalse(replace(names, first, first.copyOf(13)))
        for (bad in listOf("", "   ", "A\u0000B", "\uD800", "\uDDFF", "\uFFFE", "x".repeat(Core.MAX_NAME_LENGTH + 1))) {
            assertFalse(replace(listOf(item.copy(name = bad)), first))
            assertFalse(Core.saveSelection(bad, "New"))
            assertFalse(Core.renameSelection(item.id, bad))
        }
        assertFalse(Core.replaceDocument(
            512, 512, listOf(layer), arrayOf(IntArray(512 * 512)), 0,
            selections = listOf(item), selectionMasks = arrayOf(mask(512, 512) { x, y -> (x + y) % 2 == 0 }),
        ))
        assertEquals(original, Core.info())
        assertEquals(names, Core.storedSelections())
        val expected = second.copyOf()
        second.fill(0)
        assertContentEquals(expected, stored(other.id))
        assertTrue(Core.replaceDocument(4, 3, listOf(layer), arrayOf(IntArray(12)), 0))
        assertTrue(Core.storedSelections().isEmpty())
        assertNull(Core.storedSelectionMask(item.id))
        assertFalse(Core.info().canUndo)
    }

    @Test fun aLassoThatWouldExceedTheArchiveContourLimitCannotBeSavedOrReplaceAnExistingMask() {
        assertTrue(Core.newDocument(512, 512, 0))
        assertTrue(Core.setSelection(5, 6, 20, 20))
        assertTrue(Core.saveSelection(item.id, item.name))
        val original = stored()
        // Both combs belong to one polygon. Even-odd fill creates a checkerboard of single pixels.
        val points = buildList {
            for (transpose in listOf(false, true)) {
                fun vertex(x: Int, y: Int) {
                    add(if (transpose) y else x)
                    add(if (transpose) x else y)
                }
                vertex(0, 0)
                vertex(512, 0)
                for (x in 511 downTo 1 step 2) {
                    vertex(x, 1)
                    vertex(x, 512)
                    vertex(x - 1, 512)
                    vertex(x - 1, 1)
                }
                vertex(0, 0)
            }
        }
        assertTrue(Core.selectLasso(points.toIntArray()))
        val before = Core.info()
        assertFalse(Core.saveSelection(other.id, other.name))
        assertFalse(Core.updateSelection(item.id))
        assertEquals(before, Core.info())
        assertContentEquals(original, stored())
    }

    @Test fun canvasTransformsRemapEveryStoredMaskOrRejectAnEditWhichWouldEraseOne() {
        assertTrue(Core.newDocument(6, 4, 0))
        assertTrue(Core.setSelection(1, 1, 2, 1))
        assertTrue(Core.saveSelection(item.id, item.name))
        assertTrue(Core.setSelection(4, 2, 1, 1))
        assertTrue(Core.saveSelection(other.id, other.name))
        assertTrue(Core.deselect())
        val before = Core.info()
        val a = stored()
        val b = stored(other.id)
        assertFalse(Core.cropCanvas(0, 0, 4, 4))
        assertFalse(Core.resizeCanvas(3, 4, 0, 0))
        assertFalse(Core.resizeImage(1, 1, true))
        assertEquals(before, Core.info())
        assertContentEquals(a, stored())
        assertContentEquals(b, stored(other.id))
        assertTrue(Core.rotateCanvas(true))
        val rotated = Core.info()
        assertNotEquals(before.storedSelectionRevision, rotated.storedSelectionRevision)
        assertContentEquals(mask(4, 6) { x, y -> x == 2 && y in 1..2 }, stored())
        assertContentEquals(mask(4, 6) { x, y -> x == 1 && y == 4 }, stored(other.id))
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertContentEquals(a, stored())
        assertTrue(Core.redo())
        assertEquals(rotated, Core.info())
        assertTrue(Core.rotateCanvas(false))
        assertContentEquals(a, stored())
        assertTrue(Core.cropCanvas(1, 1, 4, 2))
        assertContentEquals(mask(4, 2) { x, y -> x <= 1 && y == 0 }, stored())
        assertContentEquals(mask(4, 2) { x, y -> x == 3 && y == 1 }, stored(other.id))
        assertTrue(Core.resizeCanvas(6, 4, 1, 1))
        assertContentEquals(a, stored())
        assertContentEquals(b, stored(other.id))
        for (nearest in listOf(false, true)) {
            assertTrue(Core.resizeImage(12, 8, nearest))
            assertContentEquals(mask(12, 8) { x, y -> x in 2..5 && y in 2..3 }, stored())
            assertContentEquals(mask(12, 8) { x, y -> x in 8..9 && y in 4..5 }, stored(other.id))
            assertTrue(Core.undo())
        }
    }

    @Test fun storageAndPixelLimitsAreEnforcedWithoutInterruptingAStrokeOrDroppingOtherMasks() {
        assertTrue(Core.newDocument(8, 8, 0))
        assertFalse(Core.saveSelection(item.id, item.name))
        assertTrue(Core.selectEllipse(0, 0, 8, 8))
        assertTrue(Core.saveSelection(item.id, item.name))
        assertFalse(Core.saveSelection(item.id, "Duplicate"))
        assertFalse(Core.loadSelection(item.id, 4))
        assertFalse(Core.loadSelection("missing", 0))
        val original = Core.info()
        assertTrue(Core.beginStroke(3f, 3f, 1f, -1, 1f, Core.ROUND))
        assertFalse(Core.loadSelection(item.id, 0))
        assertFalse(Core.saveSelection(other.id, other.name))
        assertFalse(Core.renameSelection(item.id, "Changed"))
        assertFalse(Core.updateSelection(item.id))
        assertFalse(Core.deleteSelection(item.id))
        assertFalse(Core.replaceDocument(
            1, 1, listOf(layer), arrayOf(intArrayOf(0)), 0,
            selections = listOf(item), selectionMasks = arrayOf(byteArrayOf(0)),
        ))
        assertTrue(Core.moveStroke(floatArrayOf(4f, 4f, 1f), 1))
        Core.cancelStroke()
        assertEquals(original, Core.info())
        assertTrue(Core.rotateCanvas(true))
        assertEquals(original.storedSelectionRevision, Core.info().storedSelectionRevision)
        assertTrue(Core.loadSelection(item.id, 0))
        assertEquals(SelectionShape.Ellipse, Core.info().selection?.shape)
        for (i in 1 until Core.MAX_STORED_SELECTIONS) assertTrue(Core.saveSelection("mask$i", "Mask"))
        assertFalse(Core.saveSelection(other.id, other.name))
        assertTrue(Core.deselect())
        val full = Core.info()
        val width = 2048
        val count = Core.MAX_STORED_SELECTIONS
        val height = desktopRasterLimits.pixelsForPlanes(count) / width + 1
        assertTrue(desktopRasterLimits.fitsSelections(width, height, count - 1))
        assertFalse(desktopRasterLimits.fitsSelections(width, height, count))
        assertFalse(Core.resizeImage(width, height, true))
        assertEquals(full, Core.info())
        assertEquals(count, Core.storedSelections().size)
        assertTrue(Core.newDocument(width, height, 0))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        repeat(count - 1) { assertTrue(Core.saveSelection("s$it", "S")) }
        assertFalse(Core.saveSelection("last", "S"))
        Core.closeDocument()
        assertTrue(Core.storedSelections().isEmpty())
    }
}
