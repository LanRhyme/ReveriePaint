// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.DesktopFrameProjection
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.model.PuppetPin
import com.reverie.paint.model.PuppetWarpGeometry
import com.reverie.paint.studio.FrameProjection
import com.reverie.paint.studio.OnionFrame
import kotlin.test.*

class DesktopTransformFrameProjectionTest {
    private val width = 128
    private val height = 80
    private val size = width * height
    private val rects = IntArray(32)
    private val solo = DesktopFrameProjection(FrameProjection(2, -1, 0, emptyList()))
    private val onion = DesktopFrameProjection(
        FrameProjection(2, 0, 71, listOf(OnionFrame(3, 85), OnionFrame(1, 180))),
    )
    private val active = intArrayOf(2)
    private val red = 0xffff0000.toInt()

    @AfterTest fun close() = Core.closeDocument()

    private fun open() {
        val layers = List(5) { LayerInfo(it + 1L, "Row $it", true, if (it == 1) 167 else 255) }
        val input = arrayOf(
            IntArray(size) { -1 },
            IntArray(size) { if (it % width in 8..55 && it / width in 8..55) 0x8000ff00.toInt() else 0 },
            IntArray(size) { if (it % width in 8..55 && it / width in 8..55) red else 0 },
            IntArray(size) { 0xff00ffff.toInt() },
            IntArray(size) { 0xff0000ff.toInt() }, // Occludes the drawing in the full stack only.
        )
        assertTrue(Core.replaceDocument(width, height, layers, input, 2))
    }

    private fun frame(view: DesktopFrameProjection): ByteArray {
        assertTrue(view.begin(rects, true) > 0)
        return ByteArray(size * 4).also { assertTrue(Core.renderTile(it, 0, 0, width, height)) }
    }

    @Test fun isolatedFrameShowsClipboardBeforeMovingAndAfterReset() {
        open()
        val info = Core.info()
        val original = frame(solo)
        val ink = IntArray(8 * 8) { 0x80ff0080.toInt() }
        assertTrue(Core.beginClipboardTransform(info.revision, info.layers[2].id, ink, 8, 8, 72, 20))
        val bounds = assertNotNull(Core.transformBounds(active, 3))
        fun preview(tx: Float) = assertNotNull(Core.renderLayersTransform(
            width, height, active, bounds, tx, 0f, 1f, 1f, 0f, true, 3, frame = solo.transformView(),
        ))
        val initial = preview(0f)
        assertEquals(128, initial[(20 * width + 72) * 4 + 3].toInt() and 255)
        assertFalse(initial.contentEquals(original))
        assertFalse(initial.contentEquals(preview(8f)))
        assertContentEquals(initial, preview(0f))
        assertEquals(0, solo.begin(rects, false))
        assertTrue(Core.applyLayersTransform(active, bounds, 0f, 0f, 1f, 1f, 0f, true, 3))
        assertContentEquals(initial, frame(solo))
        assertTrue(Core.undo())
        assertContentEquals(original, frame(solo))
    }

    @Test fun onionPreviewMovesSelectedGhostsBeforeTintingAndMatchesCommittedFrames() {
        val targets = intArrayOf(1, 2)
        val perspective = floatArrayOf(66f, 9f, 116f, 10f, 118f, 63f, 64f, 61f)
        val mesh = FloatArray(32) { k ->
            val i = k / 2
            if (k % 2 == 0) 64f + i % 4 * 16f else 8f + i / 4 * 16f
        }.also { it[10] += 3f }
        val puppet = floatArrayOf(PuppetWarpGeometry.DENSITY_NORMAL.toFloat()) +
            PuppetWarpGeometry.packPins(listOf(PuppetPin(32f, 32f, 88f, 32f)))
        for (case in 0..3) {
            open()
            val original = frame(onion)
            val info = Core.info()
            val bounds = assertNotNull(Core.transformBounds(targets))
            val dx = if (case == 0) 56f else 0f
            val quad = perspective.takeIf { case == 1 }
            val grid = mesh.takeIf { case == 2 }
            val pins = puppet.takeIf { case == 3 }
            val image = assertNotNull(Core.renderLayersTransform(
                width, height, targets, bounds, dx, 0f, 1f, 1f, 0f, false,
                quad = quad, mesh = grid, puppet = pins, frame = onion.transformView(),
            ))
            assertFalse(image.contentEquals(original), "mode $case")
            assertEquals(info, Core.info())
            assertEquals(0, onion.begin(rects, false))
            assertTrue(Core.applyLayersTransform(
                targets, bounds, dx, 0f, 1f, 1f, 0f, false, quad = quad, mesh = grid, puppet = pins,
            ))
            assertContentEquals(image, frame(onion), "mode $case")
        }
    }

    @Test fun spatialFilterSamplesSelectedGhostsBeforeTintingAndSharesNoHistoryWithPreview() {
        open()
        assertTrue(Core.setSelection(5, 5, 60, 47))
        val original = frame(onion)
        val info = Core.info()
        val targets = intArrayOf(1, 2)
        val blur = LayerAdjustment.Gaussian.encode(listOf(6))
        val view = onion.transformView()
        fun preview(compare: Boolean) = assertNotNull(
            Core.renderPixelFilterPreview(width, height, targets, blur, original = compare, frame = view),
        )
        val filtered = preview(false)
        assertFalse(original.contentEquals(filtered))
        val onlyActive = assertNotNull(Core.renderPixelFilterPreview(width, height, 2, blur, frame = view))
        assertFalse(filtered.contentEquals(onlyActive))
        assertContentEquals(original, preview(true))
        assertNotNull(Core.renderPixelFilterPreview(32, 20, targets, blur, frame = view))
        assertEquals(info, Core.info())
        assertEquals(0, onion.begin(rects, false))
        assertTrue(Core.applyPixelFilter(targets, blur))
        assertContentEquals(filtered, frame(onion))
        assertTrue(Core.undo())
        assertContentEquals(original, frame(onion))
        assertTrue(Core.redo())
        assertContentEquals(filtered, frame(onion))
    }

    @Test fun malformedOrStaleFrameDoesNotChangeTheLiveProjection() {
        open()
        val bounds = assertNotNull(Core.transformBounds(active))
        val before = frame(onion)
        val invalid = listOf(
            intArrayOf(), intArrayOf(2, 0), intArrayOf(2, 0, 50, 1), intArrayOf(1, 0, 0),
            intArrayOf(2, 1, 0), intArrayOf(2, 0, 101), intArrayOf(2, 0, 0, 1, red, 1, red),
            intArrayOf(2, 0, 0, 2, red), intArrayOf(2, 0, 0, Int.MAX_VALUE, red),
            intArrayOf(2, 0, 0) + IntArray(42),
        )
        val invert = LayerAdjustment.Invert.encode()
        for (view in invalid) {
            assertNull(Core.renderPixelFilterPreview(width, height, 2, invert, frame = view))
            assertNull(Core.renderPixelFilterPreview(width, height, active, invert, original = true, frame = view))
            assertNull(Core.renderLayersTransform(
                width, height, active, bounds, 4f, 0f, 1f, 1f, 0f, true, frame = view,
            ))
        }
        assertEquals(0, onion.begin(rects, false))
        assertContentEquals(before, frame(onion))
    }
}
