// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import kotlin.test.*

class MultiLayerTransformTest {
    private val ink = LayerInfo(1, "Ink", true, 255)
    private val child = ink.copy(node = LayerNode(depth = 1))
    private val group = ink.copy(node = LayerNode(LayerKind.Group))
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val cutSelection = 1
    private val copySelection = 2

    @AfterTest
    fun close() = Core.closeDocument()

    private fun pixels(index: Int, mask: Boolean = false) = Core.info().let { doc ->
        IntArray(doc.width * doc.height).also { assertTrue(Core.readLayer(index, it, mask)) }
    }

    private fun frame() = Core.info().let { doc ->
        ByteArray(doc.width * doc.height * 4).also { assertTrue(Core.renderFrame(it)) }
    }

    @Test
    fun livePreviewKeepsSinglePixelsAcrossTileBoundariesAndCapsBothAxes() {
        val base = IntArray(1024) { if (it % 2 == 0) blue else -1 }
        val top = IntArray(1024).also { it[511] = red }
        assertTrue(Core.replaceDocument(1024, 1, listOf(ink, ink), arrayOf(base, top), 1))
        val targets = intArrayOf(1)
        val bounds = assertNotNull(Core.transformBounds(targets))
        fun render(w: Int, h: Int) =
            Core.renderLayersTransform(w, h, targets, bounds, 1f, 0f, 1f, 1f, 0f, false)
        assertNull(render(1025, 1))
        assertNull(render(1, 1025))
        val preview = assertNotNull(render(1024, 1))
        assertTrue(Core.applyLayersTransform(targets, bounds, 1f, 0f, 1f, 1f, 0f, false))
        assertContentEquals(frame(), preview)
        assertContentEquals(base, pixels(0))
        assertEquals(red, pixels(1)[512])
    }

    @Test
    fun boundsIntersectTheUnionWithTheSelectionAndFallBackToSelectionThenCanvas() {
        val lower = IntArray(80).also { it[12] = red }
        val upper = IntArray(80).also { it[65] = 0x01000000 }
        val transparent = IntArray(80) { 0x00ffffff }
        val layers = listOf(ink, ink, ink, ink)
        assertTrue(Core.replaceDocument(10, 8, layers, arrayOf(lower, upper, transparent, IntArray(80) { -1 }), 3))
        val targets = intArrayOf(2, 1, 0)
        assertContentEquals(intArrayOf(2, 1, 4, 6), Core.transformBounds(targets))
        assertContentEquals(intArrayOf(2, 1, 1, 1), Core.transformBounds(intArrayOf(0)))
        assertContentEquals(intArrayOf(0, 0, 10, 8), Core.transformBounds(intArrayOf(2)))
        // Android intersects the rectangles even if no individual nonzero sample lies in the intersection.
        assertTrue(Core.setSelection(3, 0, 6, 4))
        assertContentEquals(intArrayOf(3, 1, 3, 3), Core.transformBounds(targets))
        assertContentEquals(intArrayOf(3, 0, 6, 4), Core.transformBounds(intArrayOf(2)))
        assertTrue(Core.setSelection(8, 1, 2, 2))
        assertContentEquals(intArrayOf(8, 1, 2, 2), Core.transformBounds(targets))
    }

    @Test
    fun groupChildrenRotateAroundOneContentCenterWithLiveClonesAndOneHistoryEntry() {
        val layers = listOf(
            child, child.copy(node = LayerNode(depth = 1, maskEnabled = true)), group.copy(opacity = 173),
            ink, ink.copy(opacity = 99, node = LayerNode(LayerKind.Clone, argument = 0)),
        )
        val lower = IntArray(54).also { it[2 * 9 + 1] = red }
        val upper = IntArray(54).also { it[2 * 9 + 3] = blue }
        val mask = IntArray(54) { if (it % 9 == 3) 0xff808080.toInt() else -1 }
        val untouched = IntArray(54).also { it[it.lastIndex] = -1 }
        assertTrue(Core.replaceDocument(
            9, 6, layers, arrayOf(lower, upper, intArrayOf(), untouched, intArrayOf()), 2,
            arrayOf(null, mask, null, null, null),
        ))
        val targets = intArrayOf(1, 0)
        val before = Core.info()
        val original = frame()
        val bounds = assertNotNull(Core.transformBounds(targets))
        assertContentEquals(intArrayOf(1, 2, 3, 1), bounds)
        val preview = assertNotNull(Core.renderLayersTransform(9, 6, targets, bounds, 2f, -1f, 1f, 1f, 90f, true))
        assertFalse(original.contentEquals(preview))
        assertContentEquals(original, frame())
        assertContentEquals(lower, pixels(0))
        assertContentEquals(upper, pixels(1))
        assertEquals(before, Core.info())
        assertTrue(Core.applyLayersTransform(targets, bounds, 2f, -1f, 1f, 1f, 90f, true))
        val committed = Core.info()
        assertEquals(before.undoCount + 1, committed.undoCount)
        assertEquals(before.active, committed.active)
        assertEquals(before.layers, committed.layers)
        assertNull(committed.selection)
        fun checkProjection() {
            assertContentEquals(IntArray(54).also { it[4] = red }, pixels(0))
            assertContentEquals(IntArray(54).also { it[2 * 9 + 4] = blue }, pixels(1))
            assertContentEquals(pixels(0), pixels(4))
            assertContentEquals(mask, pixels(1, mask = true))
            assertContentEquals(untouched, pixels(3))
            assertContentEquals(preview, frame())
        }
        checkProjection()
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertContentEquals(lower, pixels(0))
        assertContentEquals(upper, pixels(1))
        assertContentEquals(lower, pixels(4))
        assertContentEquals(original, frame())
        assertTrue(Core.applyLayersTransform(targets, bounds, 0f, 0f, 1f, 1f, 0f, true))
        assertTrue(Core.redo())
        assertEquals(committed, Core.info())
        checkProjection()
    }

    @Test
    fun mirrorMapsTheEntireSoftSelectionAroundTheSmallerContentPivotOnce() {
        val lower = IntArray(11).also { it[3] = red }
        val upper = IntArray(11).also { it[5] = blue }
        val selection = byteArrayOf(0, 64, 0, -128, 0, -1, 17, 0, 0, 0, 0)
        assertTrue(Core.replaceDocument(
            11, 1, listOf(ink, ink, ink), arrayOf(lower, upper, IntArray(11)), 0,
            selections = listOf(StoredSelectionInfo("soft", "Soft")),
            selectionMasks = arrayOf(selection),
        ))
        assertTrue(Core.loadSelection("soft", 0))
        val before = Core.info()
        // The selection has its own coverage even when the first target is blank.
        val targets = intArrayOf(2, 0, 1)
        val bounds = assertNotNull(Core.transformBounds(targets))
        assertContentEquals(intArrayOf(3, 0, 3, 1), bounds)
        // Only the empty margin would survive this translation.
        assertFalse(Core.applyLayersTransform(targets, bounds, 8f, 0f, 1f, 1f, 0f, true))
        assertEquals(before, Core.info())
        val preview = assertNotNull(Core.renderLayersTransform(11, 1, targets, bounds, 0f, 0f, -1f, 1f, 0f, false))
        assertEquals(before, Core.info())
        assertTrue(Core.applyLayersTransform(targets, bounds, 0f, 0f, -1f, 1f, 0f, false))
        val mirrored = IntArray(11)
        mirrored[3] = 0x7fff0000
        mirrored[5] = 0x80ff0000.toInt()
        assertContentEquals(mirrored, pixels(0))
        assertContentEquals(IntArray(11).also { it[3] = blue }, pixels(1))
        assertContentEquals(IntArray(11), pixels(2))
        assertContentEquals(preview, frame())
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertContentEquals(lower, pixels(0))
        assertContentEquals(upper, pixels(1))
        assertTrue(Core.redo())
        assertTrue(Core.saveSelection("mirror", "Mirror"))
        assertContentEquals(byteArrayOf(0, 0, 17, -1, 0, -128, 0, 64, 0, 0, 0), Core.storedSelectionMask("mirror"))
        assertContentEquals(selection, Core.storedSelectionMask("soft"))
    }

    @Test
    fun selectionActionsMirrorOnlyCoveredInkAndUndoTheSelectionAndBothLayersTogether() {
        val lower = intArrayOf(blue, 0, blue, red, 0, 0, 0, 0, 0, 0, blue)
        val upper = IntArray(11).also { it[5] = blue }
        val selection = byteArrayOf(0, 64, 0, -128, 0, -1, 17, 0, 0, 0, 0)
        val targets = intArrayOf(1, 0)
        for (mode in listOf(cutSelection, copySelection)) {
            assertTrue(Core.replaceDocument(
                11, 1, listOf(ink, ink), arrayOf(lower, upper), 0,
                selections = listOf(StoredSelectionInfo("soft", "Soft")), selectionMasks = arrayOf(selection),
            ))
            assertTrue(Core.loadSelection("soft", 0))
            val before = Core.info()
            val original = frame()
            // Ordinary transforms include the mask margins. Selection actions ignore them and the hole at x=2.
            val broad = assertNotNull(Core.transformBounds(targets))
            assertContentEquals(intArrayOf(1, 0, 6, 1), broad)
            val box = assertNotNull(Core.transformBounds(targets, mode))
            assertContentEquals(intArrayOf(3, 0, 3, 1), box)
            assertFalse(Core.applyLayersTransform(targets, broad, 4f, 0f, -1f, 1f, 0f, false, mode))
            val preview = assertNotNull(
                Core.renderLayersTransform(11, 1, targets, box, 4f, 0f, -1f, 1f, 0f, false, mode),
            )
            assertEquals(before, Core.info())
            assertContentEquals(original, frame())
            assertTrue(Core.applyLayersTransform(targets, box, 4f, 0f, -1f, 1f, 0f, false, mode))
            val after = Core.info()
            assertEquals(before.undoCount + 1, after.undoCount)
            assertNull(after.selection)
            fun verify() {
                assertContentEquals(preview, frame())
                assertContentEquals(lower.copyOf().also {
                    if (mode == cutSelection) it[3] = 0x7fff0000
                    it[9] = 0x80ff0000.toInt()
                }, pixels(0))
                assertContentEquals(upper.copyOf().also {
                    if (mode == cutSelection) it[5] = 0
                    it[7] = blue
                }, pixels(1))
            }
            verify()
            assertTrue(Core.undo())
            assertEquals(before.copy(redoCount = 1), Core.info())
            assertContentEquals(lower, pixels(0))
            assertContentEquals(upper, pixels(1))
            assertContentEquals(box, Core.transformBounds(targets, mode))
            assertTrue(Core.redo())
            assertEquals(after, Core.info())
            verify()
            assertTrue(Core.undo())
            assertTrue(Core.saveSelection("restored", "Restored"))
            assertContentEquals(selection, Core.storedSelectionMask("restored"))
        }
    }

    @Test
    fun overlappingCopyCompositesOverTheUnmodifiedSourceAndReadsTheOriginalNeighbor() {
        val halfRed = 0x80ff0000.toInt()
        val source = intArrayOf(halfRed, blue, 0)
        assertTrue(Core.replaceDocument(3, 1, listOf(ink), arrayOf(source), 0))
        assertTrue(Core.setSelection(0, 0, 2, 1))
        val targets = intArrayOf(0)
        val box = assertNotNull(Core.transformBounds(targets, copySelection))
        val preview = Core.renderLayersTransform(3, 1, targets, box, 1f, 0f, 1f, 1f, 0f, true, copySelection)
        assertContentEquals(source, pixels(0))
        assertTrue(Core.applyLayersTransform(targets, box, 1f, 0f, 1f, 1f, 0f, true, copySelection))
        assertContentEquals(intArrayOf(halfRed, 0xff80007f.toInt(), blue), pixels(0))
        assertContentEquals(frame(), preview)
        assertNull(Core.info().selection)
    }

    @Test
    fun confirmingAnUnchangedSelectionOnlyClearsTheMaskWithoutDoublingAlpha() {
        val source = intArrayOf(0, 0x80ff0000.toInt(), 0)
        val targets = intArrayOf(0)
        for (mode in listOf(cutSelection, copySelection)) {
            assertTrue(Core.replaceDocument(3, 1, listOf(ink), arrayOf(source), 0))
            assertTrue(Core.setSelection(0, 0, 3, 1))
            val before = Core.info()
            val box = assertNotNull(Core.transformBounds(targets, mode))
            assertContentEquals(frame(), Core.renderLayersTransform(3, 1, targets, box, 0f, 0f, 1f, 1f, 0f, true, mode))
            assertTrue(Core.applyLayersTransform(targets, box, 0f, 0f, 1f, 1f, 0f, true, mode))
            assertEquals(before.copy(selection = null, undoCount = before.undoCount + 1), Core.info())
            assertContentEquals(source, pixels(0))
            assertTrue(Core.undo())
            assertEquals(before.copy(redoCount = 1), Core.info())
        }
    }

    @Test
    fun selectionActionsRejectMissingMasksEmptyCoverageUnknownModesAndLayerMasks() {
        val source = intArrayOf(0, 0x01000000, red, 0, 0)
        val soft = byteArrayOf(-1, 1, 0, 0, -1)
        assertTrue(Core.replaceDocument(
            5, 1, listOf(ink), arrayOf(source), 0,
            selections = listOf(StoredSelectionInfo("soft", "Soft")), selectionMasks = arrayOf(soft),
        ))
        val targets = intArrayOf(0)
        fun reject(mode: Int, checkPreview: Boolean = true) {
            val before = Core.info()
            val box = assertNotNull(Core.transformBounds(targets))
            assertNull(Core.transformBounds(targets, mode))
            if (checkPreview) assertNull(Core.renderLayersTransform(5, 1, targets, box, 1f, 0f, 1f, 1f, 0f, true, mode))
            assertFalse(Core.applyLayersTransform(targets, box, 1f, 0f, 1f, 1f, 0f, true, mode))
            assertEquals(before, Core.info())
            assertContentEquals(source, pixels(0))
        }
        val modes = listOf(cutSelection, copySelection)
        for (mode in modes) reject(mode)
        // Ink in a hole and an alpha of 1 covered by 1/255 both contribute zero selected opacity.
        assertTrue(Core.loadSelection("soft", 0))
        for (mode in modes) reject(mode, checkPreview = false)
        assertTrue(Core.setSelection(0, 0, 5, 1))
        for (mode in listOf(-1, 3, 257)) reject(mode)
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        for (mode in modes) reject(mode)
        assertContentEquals(IntArray(5) { -1 }, pixels(0, mask = true))
    }

    @Test
    fun smoothTranslationReachesEmptyTilesBelowASpatialAdjustment() {
        val width = 136
        val size = width * 9
        val start = width * 4 + 2
        val lower = IntArray(size).also { it[start] = red }
        val upper = IntArray(size).also { it[start + 3] = blue }
        val blur = LayerAdjustment.Gaussian.encode(listOf(3))
        val adjustment = ink.copy(node = LayerNode(LayerKind.Adjustment, argument = blur))
        assertTrue(Core.replaceDocument(
            width, 9, listOf(ink, ink, adjustment), arrayOf(lower, upper, intArrayOf()), 2,
        ))
        val targets = intArrayOf(0, 1)
        val bounds = assertNotNull(Core.transformBounds(targets))
        val preview = assertNotNull(
            Core.renderLayersTransform(width, 9, targets, bounds, 96.5f, 0f, 1f, 1f, 0f, false),
        )
        assertTrue(Core.applyLayersTransform(targets, bounds, 96.5f, 0f, 1f, 1f, 0f, false))
        assertContentEquals(IntArray(size) { if (it - start in 96..97) 0x80ff0000.toInt() else 0 }, pixels(0))
        assertContentEquals(IntArray(size) { if (it - start in 99..100) 0x800000ff.toInt() else 0 }, pixels(1))
        assertContentEquals(preview, frame())
        assertTrue(Core.undo())
        assertContentEquals(lower, pixels(0))
        assertContentEquals(upper, pixels(1))
    }

    @Test
    fun selectedMaskOfOneActiveLayerCanMoveWithoutTouchingAlphaLockedPaint() {
        val paint = intArrayOf(red, blue, -1, blue)
        val mask = intArrayOf(-1, 0xff808080.toInt(), 0, 0)
        val host = ink.copy(alphaLocked = true, node = LayerNode(maskEnabled = true))
        assertTrue(Core.replaceDocument(4, 1, listOf(host), arrayOf(paint), 0, arrayOf(mask)))
        assertTrue(Core.editNode(0, NodeAction.SelectMask))
        val targets = intArrayOf(0)
        val bounds = assertNotNull(Core.transformBounds(targets))
        assertContentEquals(intArrayOf(0, 0, 2, 1), bounds)
        val before = Core.info()
        val preview = assertNotNull(Core.renderLayersTransform(4, 1, targets, bounds, 2f, 0f, 1f, 1f, 0f, true))
        assertContentEquals(mask, pixels(0, mask = true))
        assertTrue(Core.applyLayersTransform(targets, bounds, 2f, 0f, 1f, 1f, 0f, true))
        assertContentEquals(preview, frame())
        assertContentEquals(paint, pixels(0))
        assertContentEquals(intArrayOf(0, 0, -1, 0xff808080.toInt()), pixels(0, mask = true))
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertContentEquals(mask, pixels(0, mask = true))
    }

    @Test
    fun batchRejectsProtectedPlanesAndInvalidGeometryWithoutMovingAnyPixelsOrSelection() {
        val layers = listOf(
            ink.copy(isBackground = true), ink, ink.copy(locked = true), ink.copy(visible = false),
            child, group.copy(locked = true), child, group.copy(visible = false),
            ink.copy(node = LayerNode(LayerKind.Clone, argument = 1)),
            ink.copy(node = LayerNode(LayerKind.Adjustment, argument = LayerAdjustment.Invert.encode())),
            ink.copy(node = LayerNode(LayerKind.Pattern, argument = (1 shl 16) or 1)),
            ink.copy(alphaLocked = true), ink,
        )
        val data = Array(layers.size) {
            when (layers[it].node.kind) {
                LayerKind.Pattern -> intArrayOf(-1)
                LayerKind.Paint -> intArrayOf(red, blue, 0)
                else -> intArrayOf()
            }
        }
        assertTrue(Core.replaceDocument(3, 1, layers, data, 12))
        assertTrue(Core.setSelection(0, 0, 2, 1))
        val valid = intArrayOf(1, 12)
        val bounds = assertNotNull(Core.transformBounds(valid))
        fun reject(indices: IntArray, box: IntArray = bounds, scale: Float = 1f) {
            val before = Core.info()
            assertNull(Core.renderLayersTransform(3, 1, indices, box, 1f, 0f, scale, 1f, 0f, true))
            assertFalse(Core.applyLayersTransform(indices, box, 1f, 0f, scale, 1f, 0f, true))
            assertEquals(before, Core.info())
            assertContentEquals(data[1], pixels(1))
            assertContentEquals(data[12], pixels(12))
        }
        reject(intArrayOf())
        reject(IntArray(Core.MAX_LAYERS + 1) { it })
        for (bad in -1..layers.size) {
            if (bad == 12) continue
            val targets = intArrayOf(1, bad)
            assertNull(Core.transformBounds(targets))
            reject(targets)
        }
        reject(valid, intArrayOf())
        reject(valid, intArrayOf(0, 0, 0, 1))
        reject(valid, intArrayOf(Int.MAX_VALUE, 0, 2, 1))
        reject(valid, scale = Float.NaN)
        reject(valid, scale = 0f)
        // Even an in-bounds rectangle cannot commit a stale crop of the current content.
        val before = Core.info()
        assertFalse(Core.applyLayersTransform(valid, intArrayOf(0, 0, 1, 1), 1f, 0f, 1f, 1f, 0f, true))
        assertEquals(before, Core.info())
        assertTrue(Core.editNode(12, NodeAction.AddMask))
        reject(valid)
        assertContentEquals(IntArray(3) { -1 }, pixels(12, mask = true))
    }
}
