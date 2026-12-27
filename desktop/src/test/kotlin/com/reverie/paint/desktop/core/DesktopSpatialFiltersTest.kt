// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAdjustment.*
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.NodeAction.*
import kotlin.test.*

class DesktopSpatialFiltersTest {
    @AfterTest
    fun close() = Core.closeDocument()

    private fun frame(w: Int, h: Int) = ByteArray(w * h * 4).also { assertTrue(Core.renderFrame(it)) }

    @Test
    fun previewMatchesFinalPixelsAndOpeningAnotherDocumentDoesNotKeepThePreviousEffect() {
        val width = 59
        val height = 41
        val source = IntArray(width * height) { i ->
            if (i % 11 == 0) 0 else ((i * 1103515245) or 0x80000000.toInt())
        }
        for (filter in LayerAdjustment.entries.filter { it.requiresQt }) {
            assertTrue(Core.newDocument(width, height, 0))
            assertTrue(Core.importLayer("Pixels", source, width, height, 0, 0))
            val original = frame(width, height)
            val info = Core.info()
            val code = filter.encode()
            val preview = Core.renderAdjustmentPreview(width, height, 1, AddAdjustment.code, code, false)
            assertEquals(info, Core.info())
            if (!Core.hasKritaBrushes()) {
                assertNull(preview)
                assertFalse(Core.editNode(1, AddAdjustment, code))
                assertEquals(info, Core.info())
                continue
            }
            assertNotNull(preview, filter.name)
            assertFalse(original.contentEquals(preview), filter.name)
            assertTrue(Core.editNode(1, AddAdjustment, code, filter.name))
            assertContentEquals(preview, frame(width, height), filter.name)
            assertContentEquals(source, IntArray(source.size).also { assertTrue(Core.readLayer(1, it)) })
            assertTrue(Core.undo())
            assertContentEquals(original, frame(width, height))
            assertTrue(Core.redo())
            assertContentEquals(preview, frame(width, height))
            for (bounds in listOf(filter.ranges.map { it.first }, filter.ranges.map { it.last })) {
                val next = filter.encode(bounds)
                assertNotNull(Core.renderAdjustmentPreview(13, 7, 2, SetAdjustment.code, next, false), filter.name)
                assertTrue(Core.editNode(2, SetAdjustment, next), filter.name)
            }
        }
    }

    @Test
    fun stackedBlurExpandsLiveDamageAcrossTileEdgesAndPreservesPreviewAndGroupSemantics() {
        if (!Core.hasKritaBrushes()) return
        val w = 241
        val h = 133
        assertTrue(Core.newDocument(w, h, 0))
        assertTrue(Core.editNode(0, Group, name = "Blurred"))
        assertTrue(Core.editNode(1, AddAdjustment, Gaussian.encode(listOf(6)), "Halo"))
        assertTrue(Core.editNode(2, AddAdjustment, DropShadow.encode(listOf(4, 7, 320, 100)), "Shadow"))
        assertTrue(Core.selectLayer(0))
        assertTrue(frame(w, h).all { it == 0.toByte() })
        assertTrue(Core.beginStroke(127.5f, 65.5f, 1f, -1, 10f, Core.ROUND))
        val live = frame(w, h)
        assertTrue((Core.pick(133, 65) ushr 24) in 1..254)
        assertTrue(Core.endStroke())
        assertContentEquals(live, frame(w, h))
        assertContentEquals(live, Core.renderTransformPreview(w, h, 0f, 0f, 1f, 1f, 0f, true))
        val identity = IntArray(256) { 0xff000000.toInt() or (it * 0x010101) }
        assertContentEquals(live, Core.renderTonePreview(w, h, identity, false, 255))
        assertTrue(Core.setLayerVisible(1, false))
        frame(w, h)
        assertTrue(Core.setLayerVisible(1, true))
        assertContentEquals(live, frame(w, h))
        assertTrue(Core.editNode(3, FlattenGroup))
        assertContentEquals(live, frame(w, h))
        assertTrue(Core.undo())
        assertContentEquals(live, frame(w, h))
    }

    @Test
    fun clippedEffectCannotSpillIntoOtherGroupsOrRevealTransparentPixels() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(47, 1, 0))
        assertTrue(Core.fill(0, 0, 0xff0000ff.toInt()))
        assertTrue(Core.importLayer("Dot", intArrayOf(-1), 1, 1, 23, 0))
        assertTrue(Core.editNode(1, Group, name = "Isolated"))
        assertTrue(Core.editNode(2, AddAdjustment, Gaussian.encode(), "Blur"))
        assertNotEquals(0xff0000ff.toInt(), Core.pick(22, 0))
        assertTrue(Core.editNode(2, SetAlpha, LayerAlpha.Clip.code))
        assertEquals(0xff0000ff.toInt(), Core.pick(22, 0))
        assertEquals(-1, Core.pick(23, 0))
        assertTrue(Core.undo())
        assertNotEquals(0xff0000ff.toInt(), Core.pick(22, 0))
    }
}
