// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class FrameViewTest {
    private val rects = IntArray(32)
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()

    @AfterTest fun close() = Core.closeDocument()

    private fun view(vararg ghosts: Int, tint: Int = 100, paper: Int = 0, active: Int = 2) =
        Core.beginFrameTiles(rects, false, active, paper, tint, ghosts)

    private fun pixel(x: Int, y: Int = 0): List<Int> {
        val bytes = ByteArray(4)
        assertTrue(Core.renderTile(bytes, x, y, 1, 1))
        return bytes.map { it.toInt() and 255 }
    }

    private fun create() {
        val layers = List(5) { LayerInfo(it.toLong(), "Layer $it", it != 4, if (it == 1) 128 else 255) }
        val pixels = arrayOf(
            intArrayOf(-1, -1, -1), intArrayOf(blue, 0, 0), intArrayOf(0, 0, red),
            intArrayOf(0, red, blue), intArrayOf(-1, -1, -1),
        )
        assertTrue(Core.replaceDocument(3, 1, layers, pixels, 2))
    }

    @Test fun displayUsesTintAlphaAndLayerOpacityButPickingAndFileReadsExcludeGhosts() {
        create()
        val before = Core.info()
        assertEquals(1, view(1, red, 3, blue))
        assertEquals(listOf(127, 127, 255, 255), pixel(0))
        assertEquals(listOf(255, 0, 0, 255), pixel(1))
        assertEquals(listOf(0, 0, 255, 255), pixel(2))
        assertEquals(-1, Core.pickFrame(1, 0, 0))
        assertEquals(0, Core.pickFrame(1, 0, -1))
        assertEquals(red, Core.pickFrame(2, 0, 0))
        assertEquals(0, view(1, red, 3, blue))
        assertEquals(1, view(1, 0x80ff0000.toInt(), tint = 0, paper = -1))
        assertEquals(listOf(64, 0, 0, 64), pixel(0))
        val pixels = IntArray(3)
        assertTrue(Core.render(pixels))
        assertContentEquals(intArrayOf(0xff7f7fff.toInt(), red, blue), pixels)
        assertEquals(1, view())
        assertEquals(listOf(255, 255, 255, 255), pixel(0))
        assertEquals(1, Core.beginRenderTiles(rects))
        assertEquals(listOf(255, 0, 0, 255), pixel(2))
        assertEquals(before, Core.info())
    }

    @Test fun invalidViewsCannotConsumeDamageOrChangeProjection() {
        create()
        assertEquals(-1, view(1))
        assertEquals(-1, view(1, red, 1, red))
        for (index in listOf(-1, 0, 2, 4, Int.MAX_VALUE)) assertEquals(-1, view(index, red))
        assertEquals(-1, view(paper = 1))
        assertEquals(-1, view(tint = 101))
        assertEquals(-1, view(active = 3))
        assertEquals(-1, view(*IntArray(42)))
        assertEquals(1, Core.beginRenderTiles(rects))
        assertEquals(0, Core.beginRenderTiles(rects))
    }

    @Test fun liveStrokeDamageStaysLocalAndCancellationRestoresTheFrame() {
        assertTrue(Core.newDocument(1024, 256))
        assertTrue(Core.addLayer("Next"))
        assertEquals(1, view(1, red))
        assertTrue(Core.beginStroke(700.5f, 60.5f, 1f, blue, 12f, Core.ROUND))
        assertEquals(1, view(1, red))
        assertTrue(rects[0] > 512 && rects[2] < 24)
        assertEquals(listOf(255, 0, 0, 255), pixel(700, 60))
        Core.cancelStroke()
        assertEquals(1, view(1, red))
        assertEquals(listOf(255, 255, 255, 255), pixel(700, 60))
        assertEquals(0, view(1, red))
    }
}
