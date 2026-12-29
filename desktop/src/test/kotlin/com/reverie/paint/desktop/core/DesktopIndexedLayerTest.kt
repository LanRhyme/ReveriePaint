// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.TypographyConfig
import kotlin.test.*

class DesktopIndexedLayerTest {
    private val width = 7
    private val height = 5
    private val paint = LayerInfo(1, "Ink", true, 255)
    private val group = LayerInfo(2, "Folder", true, 255, node = LayerNode(LayerKind.Group))
    private val red = 0xffff0000.toInt()
    private val green = 0x4000ff00
    private val blue = 0xff0000ff.toInt()

    // Ink bounds [1,5) x [1,3) are off-center on both axes, with holes between the three marks.
    private fun marks(rx: Int, ry: Int, gx: Int, gy: Int, bx: Int, by: Int) = IntArray(width * height).apply {
        this[ry * width + rx] = red
        this[gy * width + gx] = green
        this[by * width + bx] = blue
    }

    private val ink = marks(1, 1, 4, 1, 2, 2)
    private val empty = IntArray(width * height)
    private val mask = IntArray(width * height) { if (it == width + 1) 0xff000000.toInt() else -1 }

    @AfterTest fun close() = Core.closeDocument()

    private fun pixels(index: Int, mask: Boolean = false) =
        IntArray(width * height).also { assertTrue(Core.readLayer(index, it, mask)) }

    private fun checkEdit(
        index: Int, expected: IntArray, edit: () -> Boolean,
        invertDefault: Boolean = false, checkOtherPlanes: () -> Unit,
    ) {
        val before = Core.info()
        val targetMask = before.layers[index].node.maskSelected
        val original = pixels(index, targetMask)
        val selection = Core.selectionRevision()
        fun checkPixels(result: IntArray) {
            assertContentEquals(result, pixels(index, targetMask))
            assertEquals(selection, Core.selectionRevision())
            checkOtherPlanes()
        }
        assertTrue(edit())
        val after = Core.info()
        assertNotEquals(before.revision, after.revision)
        val layers = if (!invertDefault) before.layers else before.layers.mapIndexed { i, layer ->
            if (i != index) layer else layer.copy(node = layer.node.copy(maskDefaultBlack = !layer.node.maskDefaultBlack))
        }
        assertEquals(
            before.copy(layers = layers, revision = after.revision, undoCount = before.undoCount + 1, redoCount = 0),
            after,
        )
        checkPixels(expected)
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        checkPixels(original)
        assertTrue(Core.redo())
        assertEquals(after, Core.info())
        checkPixels(expected)
    }

    @Test fun wholeLayerOperationsKeepTheActiveGroupAndTheTargetsAttachedMask() {
        val child = paint.copy(node = LayerNode(depth = 1, maskEnabled = true))
        assertTrue(Core.replaceDocument(
            width, height, listOf(child, group), arrayOf(ink, intArrayOf()), 1, arrayOf(mask, null),
        ))
        assertTrue(Core.setSelection(1, 1, 2, 1))
        assertEquals(1, Core.info().active)
        // The leftmost mark is hidden by the mask. It still defines the paint plane's flip axis.
        val flipped = marks(4, 1, 1, 1, 3, 2)
        checkEdit(0, flipped, { Core.flipLayerAt(0, horizontal = true) }) {
            assertContentEquals(mask, pixels(0, mask = true))
        }
        checkEdit(0, empty, { Core.clearLayerAt(0) }) {
            assertContentEquals(mask, pixels(0, mask = true))
        }
    }

    @Test fun verticalFlipAndClearPreserveAnotherLayersMaskFocusAndEveryFeatherValue() {
        val host = paint.copy(node = LayerNode(maskEnabled = true))
        val hostPixels = IntArray(width * height) { blue }
        val coverage = ByteArray(width * height).apply {
            this[width + 1] = 64
            this[width + 2] = -1
            this[2 * width + 2] = 127
        }
        assertTrue(Core.replaceDocument(
            width, height, listOf(host, paint), arrayOf(hostPixels, ink), 0, arrayOf(mask, null),
            selections = listOf(StoredSelectionInfo("a", "Feather")), selectionMasks = arrayOf(coverage),
        ))
        assertTrue(Core.editNode(0, NodeAction.SelectMask))
        assertTrue(Core.loadSelection("a", 0))
        val inverse = ByteArray(coverage.size) { coverage[it].toInt().inv().toByte() }
        fun checkFocus(expectedMask: IntArray = mask) {
            val doc = Core.info()
            assertEquals(0, doc.active)
            assertTrue(doc.layers[0].node.maskSelected)
            assertContentEquals(expectedMask, pixels(0, mask = true))
            assertContentEquals(hostPixels, pixels(0))
            val overlay = ByteArray(coverage.size)
            assertTrue(Core.renderSelectionMask(overlay, width, height))
            assertContentEquals(inverse, overlay)
        }
        checkFocus()
        val focused = Core.info()
        assertFalse(Core.clearLayerAt(0))
        assertEquals(focused, Core.info())
        // The single mark at (1, 1) moves to (1, 3) even though the selection ends at y = 2.
        assertTrue(Core.flipLayerAt(0, horizontal = false))
        checkFocus(IntArray(width * height) { if (it == 3 * width + 1) 0xff000000.toInt() else -1 })
        assertContentEquals(ink, pixels(1))
        assertTrue(Core.undo())
        assertEquals(focused.copy(redoCount = 1), Core.info())
        checkFocus()
        checkEdit(1, marks(1, 2, 4, 2, 2, 1), { Core.flipLayerAt(1, horizontal = false) }) { checkFocus() }
        checkEdit(1, empty, { Core.clearLayerAt(1) }) { checkFocus() }
    }

    private fun selectMask(values: IntArray) {
        val host = paint.copy(node = LayerNode(maskEnabled = true))
        assertTrue(Core.replaceDocument(width, height, listOf(host), arrayOf(ink), 0, arrayOf(values)))
        assertTrue(Core.editNode(0, NodeAction.SelectMask))
        assertTrue(Core.setSelection(2, 2, 2, 1))
        assertTrue(Core.info().layers.single().node.maskSelected)
    }

    private fun coverage(lightX: Int, blackX: Int, pairY: Int, grayX: Int, grayY: Int) =
        IntArray(width * height) { -1 }.apply {
            this[pairY * width + lightX] = 0xfffefefe.toInt()
            this[pairY * width + blackX] = 0xff000000.toInt()
            this[grayY * width + grayX] = 0xff808080.toInt()
        }

    @Test fun selectedMaskFlipsAcrossTheFullCanvasOnBothAxes() {
        // The white default spans the full 7 x 5 canvas. Both axes include the empty margin.
        selectMask(coverage(2, 6, 2, 3, 4))
        checkEdit(0, coverage(4, 0, 2, 3, 4), { Core.flipLayerAt(0, horizontal = true) }) {
            assertContentEquals(ink, pixels(0))
        }
        checkEdit(0, coverage(4, 0, 2, 3, 0), { Core.flipLayerAt(0, horizontal = false) }) {
            assertContentEquals(ink, pixels(0))
        }
    }

    @Test fun invertedMaskUsesNonBlackBoundsUntilTheWhiteDefaultIsRestored() {
        fun inverted(values: IntArray) = IntArray(values.size) { values[it] xor 0x00ffffff }
        fun checkHost() = assertContentEquals(ink, pixels(0))
        val initial = coverage(2, 6, 2, 3, 4)
        selectMask(initial)
        checkEdit(0, inverted(initial), { Core.editNode(0, NodeAction.InvertMask) }, invertDefault = true) { checkHost() }

        // Coverage 1 at (2, 2) still counts. The black default leaves bounds [2, 7) x [2, 5).
        checkEdit(0, inverted(coverage(6, 2, 2, 5, 4)), { Core.flipLayerAt(0, horizontal = true) }) { checkHost() }
        val reversed = coverage(6, 2, 4, 5, 2)
        checkEdit(0, inverted(reversed), { Core.flipLayerAt(0, horizontal = false) }) { checkHost() }

        checkEdit(0, reversed, { Core.editNode(0, NodeAction.InvertMask) }, invertDefault = true) { checkHost() }
        checkEdit(0, coverage(0, 4, 4, 1, 2), { Core.flipLayerAt(0, horizontal = true) }) { checkHost() }
    }

    @Test fun disabledOrLockedMasksRejectFlipsWithoutFallingBackToHostPaint() {
        selectMask(mask)
        fun checkProtected() {
            val before = Core.info()
            assertTrue(before.layers.single().node.maskSelected)
            assertFalse(Core.flipLayerAt(0, horizontal = true))
            assertFalse(Core.flipLayerAt(0, horizontal = false))
            assertEquals(before, Core.info())
            assertContentEquals(ink, pixels(0))
            assertContentEquals(mask, pixels(0, mask = true))
        }
        assertTrue(Core.editNode(0, NodeAction.EnableMask, 0))
        checkProtected()
        assertTrue(Core.editNode(0, NodeAction.EnableMask, 1))
        assertTrue(Core.editNode(0, NodeAction.LockMask, 1))
        checkProtected()
    }

    @Test fun emptyMaskFlipsPreserveTheNextRedoAndSelection() {
        val white = IntArray(width * height) { -1 }
        selectMask(white)
        assertTrue(Core.editNode(0, NodeAction.InvertMask))
        val inverted = Core.info()
        assertTrue(Core.undo())
        val before = Core.info()
        val selection = Core.selectionRevision()
        assertTrue(before.canRedo)
        assertTrue(Core.flipLayerAt(0, horizontal = true))
        assertTrue(Core.flipLayerAt(0, horizontal = false))
        assertEquals(before, Core.info())
        assertEquals(selection, Core.selectionRevision())
        assertContentEquals(white, pixels(0, mask = true))
        assertContentEquals(ink, pixels(0))
        assertTrue(Core.redo())
        assertEquals(inverted, Core.info())
        assertContentEquals(IntArray(white.size) { 0xff000000.toInt() }, pixels(0, mask = true))
        assertContentEquals(ink, pixels(0))
    }

    @Test fun clearRemovesHiddenRgbEvenWhenTheEntirePlaneIsTransparent() {
        val hidden = empty.copyOf().apply { this[lastIndex] = 0x00114488 }
        assertTrue(Core.replaceDocument(width, height, listOf(paint, paint), arrayOf(ink, hidden), 0))
        assertContentEquals(hidden, pixels(1))
        checkEdit(1, empty, { Core.clearLayerAt(1) }) { assertContentEquals(ink, pixels(0)) }
    }

    @Test fun emptyTargetsLeaveTheNextRedoIntact() {
        assertTrue(Core.replaceDocument(width, height, listOf(paint, paint), arrayOf(empty, ink), 1))
        assertTrue(Core.flipLayerAt(1, horizontal = true))
        val flipped = Core.info()
        assertTrue(Core.undo())
        val before = Core.info()
        assertTrue(before.canRedo)
        assertTrue(Core.clearLayerAt(0))
        assertTrue(Core.flipLayerAt(0, horizontal = true))
        assertTrue(Core.flipLayerAt(0, horizontal = false))
        assertEquals(before, Core.info())
        assertContentEquals(empty, pixels(0))
        assertContentEquals(ink, pixels(1))
        assertTrue(Core.redo())
        assertEquals(flipped, Core.info())
        assertContentEquals(marks(4, 1, 1, 1, 3, 2), pixels(1))
    }

    @Test fun invalidOrProtectedTargetsCannotTouchTheActiveLayerOrDiscardRedo() {
        val child = paint.copy(node = LayerNode(depth = 1))
        val layers = listOf(
            paint.copy(isBackground = true), paint.copy(locked = true), paint.copy(alphaLocked = true),
            paint.copy(visible = false), child, group.copy(locked = true), child, group.copy(visible = false),
            paint.copy(node = LayerNode(LayerKind.Pattern, argument = (1 shl 16) or 1)),
            paint.copy(node = LayerNode(textItems = listOf(TypographyConfig(text = "A")))),
            paint,
        )
        val data = Array(layers.size) {
            when (layers[it].node.kind) {
                LayerKind.Pattern -> intArrayOf(red)
                LayerKind.Paint -> ink
                else -> intArrayOf()
            }
        }
        assertTrue(Core.replaceDocument(width, height, layers, data, layers.lastIndex))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(Core.undo())
        val before = Core.info()
        assertTrue(before.canRedo)
        for (index in listOf(Int.MIN_VALUE, -1, layers.size, Int.MAX_VALUE) + (0 until layers.lastIndex)) {
            assertFalse(Core.clearLayerAt(index), "Clear row $index")
            assertFalse(Core.flipLayerAt(index, horizontal = true), "Flip row $index")
            assertEquals(before, Core.info())
        }
        layers.indices.filter { layers[it].node.paint }.forEach { assertContentEquals(ink, pixels(it)) }
        assertTrue(Core.redo())
        assertEquals(SelectionRect(0, 0, 1, 1), Core.info().selection)
    }
}
