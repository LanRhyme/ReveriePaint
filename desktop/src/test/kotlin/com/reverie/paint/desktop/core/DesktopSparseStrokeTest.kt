// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.NodeAction
import kotlin.test.*

class DesktopSparseStrokeTest {
    private val width = 1027
    private val height = 773
    private val ink = 0x805135ab.toInt()
    private val rects = IntArray(32)

    @AfterTest
    fun close() = Core.closeDocument()

    private fun start() {
        assertTrue(Core.newDocument(width, height, 0))
        assertEquals(1, Core.beginRenderTiles(rects))
    }

    private fun move(x: Float, y: Float, pressure: Float = 1f) {
        assertTrue(Core.moveStroke(floatArrayOf(x, y, pressure), 1))
    }

    private fun render() = IntArray(width * height).also { assertTrue(Core.render(it)) }

    // Reconstruct only the rectangles sent to the host. Switching to and from solo forces an
    // independent full redraw of this one-layer document, even after picking a color refreshed the projection.
    private fun update(frame: ByteArray): Int {
        val count = Core.beginRenderTiles(rects)
        assertTrue(count in 1..8)
        var area = 0
        repeat(count) { i ->
            val left = rects[i * 4]
            val top = rects[i * 4 + 1]
            val w = rects[i * 4 + 2]
            val h = rects[i * 4 + 3]
            val tile = ByteArray(w * h * 4)
            assertTrue(Core.renderTile(tile, left, top, w, h))
            repeat(h) { row ->
                tile.copyInto(frame, ((top + row) * width + left) * 4, row * w * 4, (row + 1) * w * 4)
            }
            area += w * h
        }
        assertTrue(Core.beginFrameTiles(rects, false, 0, -2, 0, intArrayOf()) > 0)
        val whole = ByteArray(frame.size)
        assertTrue(Core.renderTile(whole, 0, 0, width, height))
        assertTrue(whole.contentEquals(frame))
        assertEquals(1, Core.beginRenderTiles(rects))
        return area
    }

    @Test
    fun movingADiagonalRefreshesThePreviousPreviewWithoutInvalidatingTheWholeCanvas() {
        start()
        val frame = ByteArray(width * height * 4)
        assertTrue(Core.beginShapeStroke(
            3.5f, 5.5f, ink, 4f, Core.LINE, false, false, false, 0f, floatArrayOf(), floatArrayOf(),
        ))
        move(1025.5f, 772.5f)
        assertEquals(ink, Core.pick(1025, 772))
        assertTrue(update(frame) < width * height / 2)
        // More than one move can arrive between display frames.
        move(992.5f, 195.5f)
        move(350.5f, 764.5f)
        update(frame)
        assertEquals(0, Core.pick(1025, 772))
        assertEquals(ink, Core.pick(350, 764))
        Core.cancelStroke()
        update(frame)
        assertTrue(frame.all { it == 0.toByte() })
        assertFalse(Core.undo())
    }

    @Test
    fun draggingOutsideAndBackToTheAnchorLeavesNoCommittedLine() {
        start()
        val frame = ByteArray(width * height * 4)
        assertTrue(Core.beginShapeStroke(
            1026.5f, 772.5f, ink, 6f, Core.LINE, false, false, false, 0f, floatArrayOf(), floatArrayOf(),
        ))
        move(-1026.5f, -772.5f)
        update(frame)
        assertTrue(frame.any { it != 0.toByte() })
        move(1026.5f, 772.5f)
        assertTrue(Core.endStroke())
        update(frame)
        assertTrue(frame.all { it == 0.toByte() })
        assertFalse(Core.undo())
    }

    @Test
    fun finalTileAndPartialRowKeepTheCornerPixelAtMaximumWidthOrHeight() {
        // Exercise both limits of the fixed-size tile mask without allocating an 8192² frame.
        for ((w, h) in listOf(Core.MAX_SIDE to 129, 129 to Core.MAX_SIDE)) {
            assertTrue(Core.newDocument(w, h, 0))
            assertEquals(1, Core.beginRenderTiles(rects))
            assertTrue(Core.beginStroke(.5f, .5f, 1f, ink, 4f, Core.ROUND))
            move(w - .5f, h - .5f)
            val count = Core.beginRenderTiles(rects)
            assertTrue(count in 1..8)
            assertTrue((0 until count).any { i ->
                rects[i * 4] + rects[i * 4 + 2] == w && rects[i * 4 + 1] + rects[i * 4 + 3] == h
            })
            assertEquals(ink, Core.pick(w - 1, h - 1))
            assertTrue(Core.endStroke())
            assertEquals(ink, Core.pick(w - 1, h - 1))
            assertTrue(Core.undo())
            assertEquals(0, Core.pick(w - 1, h - 1))
            assertTrue(Core.redo())
            assertEquals(ink, Core.pick(w - 1, h - 1))
        }
    }

    @Test
    fun neighbouringWideDabsStayInOneDirtyRectangle() {
        start()
        assertTrue(Core.beginStroke(320.5f, 320.5f, 1f, ink, 256f, Core.ROUND))
        move(410.5f, 410.5f)
        assertEquals(1, Core.beginRenderTiles(rects))
        assertTrue(Core.endStroke())
        assertEquals(ink, Core.pick(380, 380))
    }

    @Test
    fun overlappingPressureSegmentsCommitOnlyOnceAndDoNotLeakIntoTheNextStroke() {
        start()
        assertTrue(Core.beginStroke(2.5f, 3.5f, .4f, ink, 12f, Core.ROUND))
        move(1026.5f, 772.5f)
        move(2.5f, 3.5f, .7f)
        move(1026.5f, 772.5f, .3f)
        val live = render()
        assertTrue(live.any { it == ink })
        assertTrue(live.all { it ushr 24 <= 128 })
        assertTrue(Core.endStroke())
        val pixels = IntArray(width * height)
        assertTrue(Core.readLayer(0, pixels))
        assertTrue(live.contentEquals(pixels))
        assertTrue(Core.undo())
        assertTrue(render().all { it == 0 })
        assertTrue(Core.redo())
        assertTrue(live.contentEquals(render()))
        assertTrue(Core.undo())
        assertTrue(Core.beginStroke(13.5f, 750.5f, 1f, ink, 1f, Core.ROUND))
        assertTrue(Core.endStroke())
        assertEquals(1, render().count { it != 0 })
    }

    @Test
    fun mirroredTracesRespectTheSelectedMaskAndPendingCancellationSurvivesAnotherStroke() {
        start()
        assertTrue(Core.fill(0, 0, -1))
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        assertTrue(Core.setSelection(64, 128, 864, 600))
        assertEquals(1, Core.beginRenderTiles(rects))
        val frame = ByteArray(width * height * 4) { -1 }
        val mirror = floatArrayOf(-1f, 0f, width.toFloat(), 0f, -1f, height.toFloat())
        assertTrue(Core.beginSymmetricStroke(
            3f, 3f, 1f, 0xff000000.toInt(), 13f, Core.ROUND, mirror,
        ))
        move(896f, 704f)
        update(frame)
        assertEquals(-1, Core.pick(3, 3))
        assertEquals(0, Core.pick(896, 704))
        Core.cancelStroke()
        assertTrue(Core.beginStroke(128.5f, 600.5f, 1f, 0xff000000.toInt(), 11f, Core.ROUND))
        move(857.5f, 177.5f)
        update(frame)
        assertEquals(-1, Core.pick(896, 704))
        val preview = render()
        assertTrue(Core.endStroke())
        assertTrue(Core.undo())
        assertTrue(render().all { it == -1 })
        assertTrue(Core.redo())
        assertTrue(render().contentEquals(preview))
        val host = IntArray(width * height)
        assertTrue(Core.readLayer(0, host))
        assertTrue(host.all { it == -1 })
    }
}
