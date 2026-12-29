// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.core.StoredSelectionInfo
import com.reverie.paint.studio.CanvasArea
import com.reverie.paint.studio.StudioDocument
import kotlin.test.*

class DesktopSelectionMasksTest {
    private val cache = DesktopSelectionMasks()

    @AfterTest fun close() = Core.closeDocument()

    private fun document() = Core.info().run {
        val area = selection?.let { CanvasArea(it.x, it.y, it.width, it.height, it.shape) }
        StudioDocument(width, height, emptyList(), -1, false, false, false, area)
    }

    private fun current() = cache.committed(document(), Core.selectionRevision(), false)
    private fun ImageBitmap.alpha(x: Int) = asSkiaBitmap().getColor(x, 0) ushr 24

    @Test fun maskUsesInverseCoverageAndTheDocumentStrideAndChecksTransferBounds() {
        val mask = byteArrayOf(0, 64, 128.toByte(), -1, 50, 9)
        assertTrue(Core.replaceDocument(
            6, 1, listOf(LayerInfo(0, "Paint", true, 255)), arrayOf(IntArray(6)), 0,
            selections = listOf(StoredSelectionInfo("s", "Feathered"), StoredSelectionInfo("t", "Darker")),
            selectionMasks = arrayOf(mask, mask.copyOf().also { it[2] = 192.toByte() }),
        ))
        assertTrue(Core.loadSelection("s", 0))
        val image = assertNotNull(current())
        assertEquals(listOf(255, 191, 127, 0, 205, 246), List(6) { image.alpha(it) })
        val pixels = ByteArray(3)
        assertTrue(Core.renderSelectionMask(pixels, 3, 1))
        assertContentEquals(byteArrayOf(-1, 127, 205.toByte()), pixels)
        // If all selected pixels fall between samples, keep the vector outline and its exact cutout.
        assertFalse(Core.renderSelectionMask(pixels, 1, 1))
        assertFalse(Core.renderSelectionMask(pixels, 0, 1))
        assertFalse(Core.renderSelectionMask(pixels, 6, 1))
        assertFalse(Core.renderSelectionMask(pixels, Int.MAX_VALUE, Int.MAX_VALUE))
        assertSame(image, current())
        val first = document().selection
        assertTrue(Core.loadSelection("t", 0))
        assertEquals(first, document().selection)
        assertEquals(63, assertNotNull(current()).alpha(2))
        assertEquals(127, image.alpha(2))
        assertTrue(Core.deselect())
        assertNull(current())
    }

    @Test fun hardSelectionsWithHolesStayOnTheExactVectorPath() {
        assertTrue(Core.replaceDocument(
            3, 1, listOf(LayerInfo(0, "Paint", true, 255)), arrayOf(IntArray(3)), 0,
            selections = listOf(StoredSelectionInfo("s", "Hard")), selectionMasks = arrayOf(byteArrayOf(-1, 0, -1)),
        ))
        assertTrue(Core.loadSelection("s", 0))
        assertNotNull(document().selection)
        assertFalse(Core.renderSelectionMask(ByteArray(3), 3, 1))
        assertNull(current())
    }

    @Test fun committedImageSurvivesLiveToleranceAndChangesOnlyWithTheSelection() {
        val ink = 0xff1166ee.toInt()
        assertTrue(Core.replaceDocument(
            5, 1, listOf(LayerInfo(0, "Paint", true, 255)),
            arrayOf(intArrayOf(ink, -1, -1, -1, -1)), 0,
        ))
        assertTrue(Core.setSelection(2, 0, 1, 1))
        assertNull(current())
        assertTrue(Core.applySelectionModifiers(0, 0, 1))
        val first = assertNotNull(current())
        assertEquals(170, first.alpha(2))
        assertTrue(Core.beginSelectionPreview(true, 0, 0, 1, sampleLayers = 0, feather = 1))
        val preview = document()
        val transient = assertNotNull(cache.preview(preview, preview.selection))
        assertTrue(transient.alpha(0) < 255)
        assertEquals(255, first.alpha(0))
        assertTrue(Core.cancelSelectionPreview())
        assertSame(first, current())
        assertTrue(Core.applySelectionModifiers(0, 0, 2))
        val second = assertNotNull(current())
        assertEquals(204, second.alpha(2))
        assertEquals(170, first.alpha(2))
        assertTrue(Core.undo())
        assertEquals(170, assertNotNull(current()).alpha(2))
    }

    @Test fun samplingBudgetPreservesSmallImagesAndBoundsLargeAndThinDocuments() {
        assertEquals(IntSize.Zero, selectionOverlaySize(0, 1))
        assertEquals(IntSize(1920, 1080), selectionOverlaySize(1920, 1080))
        assertEquals(IntSize(2_100_000, 1), selectionOverlaySize(Int.MAX_VALUE, 1))
        val size = selectionOverlaySize(4096, 4096)
        assertEquals(size.width, size.height)
        assertTrue(size.width * size.height in 2_090_000..2_100_000)
    }
}
