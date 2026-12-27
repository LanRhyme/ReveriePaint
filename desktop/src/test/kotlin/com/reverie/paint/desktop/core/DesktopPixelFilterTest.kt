// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAdjustment.*
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction.*
import com.reverie.paint.model.Point2D
import kotlin.test.*

class DesktopPixelFilterTest {
    private val ink = LayerInfo(1, "Ink", true, 255)

    @AfterTest
    fun close() = Core.closeDocument()

    private fun pixels(index: Int = 0, mask: Boolean = false) = Core.info().let { doc ->
        IntArray(doc.width * doc.height).also { assertTrue(Core.readLayer(index, it, mask)) }
    }

    private fun frame() = Core.info().let { doc ->
        ByteArray(doc.width * doc.height * 4).also { assertTrue(Core.renderFrame(it)) }
    }

    @Test
    fun allAvailablePresetsPreviewTheCommittedProjectionAndOnlyEditSelectedPaint() {
        val w = 71
        val h = 19
        val background = IntArray(w * h) { 0x80664422.toInt() }
        val source = IntArray(w * h) { i -> if (i % 7 == 0) 0x0000abcd else i * 1103515245 }
        val mask = IntArray(w * h) { if (it % 5 == 0) 0xff808080.toInt() else -1 }
        val layers = listOf(
            ink.copy(name = "Paper"),
            ink.copy(id = 2, opacity = 203, node = LayerNode(maskEnabled = true)),
        )
        for (filter in LayerAdjustment.entries) {
            assertTrue(Core.replaceDocument(w, h, layers, arrayOf(background, source), 1, arrayOf(null, mask)))
            assertTrue(Core.setSelection(58, 1, 9, 15))
            val before = Core.info()
            val value = filter.encode()
            val mapping = LayerMapping.defaultFor(filter)
            val projected = Core.renderPixelFilterPreview(w, h, 1, value, mapping = mapping)
            assertEquals(before, Core.info())
            if (filter.requiresQt && !Core.hasKritaBrushes()) {
                assertNull(projected)
                assertFalse(Core.applyPixelFilter(1, value, mapping))
                assertEquals(before, Core.info())
                continue
            }
            assertNotNull(projected, filter.name)
            assertEquals(1, Core.beginRenderTiles(IntArray(32)))
            assertNotNull(Core.renderPixelFilterPreview(17, 5, 1, value, mapping = mapping))
            val original = Core.renderPixelFilterPreview(w, h, 1, value, true, mapping)
            assertEquals(0, Core.beginRenderTiles(IntArray(32)))
            assertContentEquals(frame(), original)
            assertContentEquals(source, pixels(1))
            assertEquals(before, Core.info())
            assertTrue(Core.applyPixelFilter(1, value, mapping), filter.name)
            val committed = Core.info()
            assertEquals(before.layers, committed.layers)
            assertEquals(before.selection, committed.selection)
            assertContentEquals(projected, frame(), filter.name)
            assertContentEquals(mask, pixels(1, mask = true))
            assertContentEquals(background, pixels())
            val changed = pixels(1)
            assertTrue(changed.indices.all { i ->
                (i % w in 58..66 && i / w in 1..15) || changed[i] == source[i]
            })
            if (changed.contentEquals(source)) {
                assertEquals(before, committed)
            } else {
                assertEquals(before.undoCount + 1, committed.undoCount)
                assertTrue(Core.undo())
                assertEquals(before.selection, Core.info().selection)
                assertContentEquals(source, pixels(1))
                assertTrue(Core.redo())
                assertEquals(committed.selection, Core.info().selection)
                assertContentEquals(changed, pixels(1))
            }
        }
    }

    @Test
    fun blurReadsOutsideSelectionAndWritesAcrossEmptyTileBoundariesUnderAnotherSpatialFilter() {
        if (!Core.hasKritaBrushes()) return
        val w = 129
        val h = 21
        val source = IntArray(w * h) { if (it % w < 64) -1 else 0 }
        assertTrue(Core.replaceDocument(w, h, listOf(ink), arrayOf(source), 0))
        assertTrue(Core.editNode(0, AddAdjustment, Gaussian.encode(listOf(3)), "Halo"))
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.setSelection(64, 10, 1, 1))
        val value = Gaussian.encode(listOf(5))
        val preview = assertNotNull(Core.renderPixelFilterPreview(w, h, 0, value))
        assertTrue(Core.applyPixelFilter(0, value))
        val output = pixels()
        val selected = w * 10 + 64
        assertTrue(output[selected] ushr 24 in 1..254)
        assertTrue(output.indices.all { it == selected || output[it] == source[it] })
        assertContentEquals(preview, frame())
        assertTrue(Core.undo())
        assertContentEquals(source, pixels())
        assertTrue(Core.setLayerAlphaLocked(0, true))
        val before = Core.info()
        assertTrue(Core.applyPixelFilter(0, value))
        assertContentEquals(source, pixels())
        assertEquals(before, Core.info())
    }

    @Test
    fun curveMappingAndAlphaLockPreserveHiddenColorsAndNoOpKeepsRedo() {
        val source = intArrayOf(0xff123456.toInt(), 0x40abcdef, 0x00123456)
        val locked = ink.copy(alphaLocked = true)
        assertTrue(Core.replaceDocument(3, 1, listOf(locked), arrayOf(source), 0))
        val mapping = LayerMapping.Curves().let { defaults ->
            val inverted = listOf(Point2D(0f, 255f), Point2D(255f, 0f))
            defaults.copy(channels = listOf(inverted) + defaults.channels.drop(1))
        }
        assertTrue(Core.applyPixelFilter(0, Curves.encode(), mapping))
        assertContentEquals(intArrayOf(0xffedcba9.toInt(), 0x40543210, 0x00123456), pixels())
        assertTrue(Core.undo())
        val before = Core.info()
        assertTrue(Core.applyPixelFilter(0, Curves.encode(), LayerMapping.Curves()))
        assertEquals(before, Core.info())
        assertTrue(Core.redo())
        assertTrue(Core.applyPixelFilter(0, Lineart.encode()))
        assertEquals(0x40, pixels()[1] ushr 24)
        assertEquals(source.last(), pixels().last())
    }

    @Test
    fun rejectsInvalidMappingsStaleTargetsAndMasksWithoutChangingHistory() {
        val code = Invert.encode()
        fun reject(index: Int = 0, value: Int = code, mapping: LayerMapping? = null) {
            val before = Core.info()
            assertNull(Core.renderPixelFilterPreview(2, 1, index, value, mapping = mapping))
            assertFalse(Core.applyPixelFilter(index, value, mapping))
            assertEquals(before, Core.info())
        }
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.fill(0, 0, -1))
        reject(-1)
        reject(value = -1)
        reject(value = Curves.encode())
        reject(value = GradientMap.encode(), mapping = LayerMapping.Curves())
        assertNull(Core.renderPixelFilterPreview(0, 1, 0, code))
        assertNull(Core.renderPixelFilterPreview(513, 1, 0, code))
        assertTrue(Core.setLayerLocked(0, true))
        reject()
        assertTrue(Core.setLayerLocked(0, false))
        assertTrue(Core.setLayerVisible(0, false))
        reject()
        assertTrue(Core.setLayerVisible(0, true))
        assertTrue(Core.editNode(0, AddMask))
        reject()
        assertContentEquals(intArrayOf(-1, -1), pixels(mask = true))
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.editNode(0, AddAdjustment, code, "Invert"))
        reject()
        reject(1)
        assertContentEquals(intArrayOf(-1, -1), pixels())
    }
}
