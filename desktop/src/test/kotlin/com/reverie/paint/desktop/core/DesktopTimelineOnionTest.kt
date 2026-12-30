// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.studio.FrameProjection
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.*

class DesktopTimelineOnionTest {
    private val keys = FrameProjection.TIMELINE_KEYS
    private val times = FrameProjection.TIMELINE_EXPOSURES
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val green = 0xff00ff00.toInt()
    private val black = 0xff000000.toInt()
    private val previous = intArrayOf(-1, red)
    private val both = intArrayOf(-1, red, 1, blue)
    private val rects = IntArray(32)
    private val width = 129
    private val ink = LayerInfo(0, "Ink", true, 255)
    private val track = RasterTrack(0, listOf(RasterKeyframe(0), RasterKeyframe(4), RasterKeyframe(9)))
    private val source = RasterTimeline(12, 0, 9, 4, listOf(track))

    @AfterTest fun close() {
        Core.closeDocument()
        assertTrue(Core.setAutoKeyframes(false))
    }

    private fun solid(color: Int) = IntArray(width) { color }

    private fun install(grouped: Boolean = false, paint: IntArray = solid(green)) {
        val layers = if (grouped) listOf(
            ink.copy(node = LayerNode(depth = 1, maskEnabled = true)),
            ink.copy(opacity = 128, node = LayerNode(LayerKind.Group)),
            ink.copy(visible = false, node = LayerNode(LayerKind.Clone, argument = 0)),
        ) else listOf(ink)
        val planes = Array(layers.size) { if (it == 0) solid(0) else intArrayOf() }
        val masks = arrayOfNulls<IntArray>(layers.size)
        if (grouped) masks[0] = IntArray(width) { if (it < 64) -1 else black }
        assertTrue(Core.replaceTimeline(
            width, 1, layers, planes, 0, masks, emptyList(), emptyArray(),
            source.copy(tracks = listOf(track.copy(onion = grouped))),
            read = { if (it.time == 4) solid(0) else paint },
        ))
    }

    private fun begin(mode: Int, ghosts: IntArray = both, active: Int = 0, tint: Int = 100) =
        Core.beginFrameTiles(rects, false, active, mode, tint, ghosts)

    // Read the compositor's premultiplied BGRA tile. Do not call render() to inspect display damage.
    private fun pixel(x: Int = 0): Int {
        val bytes = ByteArray(4)
        assertTrue(Core.renderTile(bytes, x, 0, 1, 1))
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int
    }

    @Test fun relativeKeyAndTimeModesResolveHoldsWithoutTintingTheCurrentExposureTwice() {
        install()
        assertEquals(1, begin(keys))
        assertEquals(blue, pixel(width - 1))
        assertEquals(0, begin(keys))
        assertEquals(1, begin(times))
        assertEquals(red, pixel())
        // No track changes between times 4 and 8. The neighboring exposures still change.
        assertTrue(Core.seekTimeline(5))
        assertEquals(1, begin(times))
        assertEquals(0, pixel())
        assertTrue(Core.seekTimeline(8))
        assertEquals(1, begin(times))
        assertEquals(blue, pixel())
        assertTrue(Core.seekTimeline(4))
        val repeated = intArrayOf(-1, 0x80ff0000.toInt(), -2, 0x40ff0000)
        assertEquals(1, begin(times, repeated))
        assertEquals(0x80800000.toInt(), pixel())
        assertEquals(1, begin(keys, previous, tint = 0))
        assertEquals(green, pixel())
        assertEquals(1, begin(keys, previous, tint = 50))
        assertEquals(0xff808000.toInt(), pixel())
        assertEquals(1, begin(keys, previous, active = -1))
        assertEquals(0, pixel())
        assertEquals(source, Core.timeline())
    }

    @Test fun displayDoesNotLeakIntoExportsPickingSourcePixelsOrEditing() {
        install()
        val before = Core.info()
        assertEquals(1, begin(keys))
        val real = solid(red)
        assertTrue(Core.renderTimelineAt(4, real, width, 1))
        assertContentEquals(solid(0), real)
        assertTrue(Core.readTimelineKey(0, 4, real))
        assertContentEquals(solid(0), real)
        assertEquals(0, begin(keys))
        assertEquals(0, Core.pick(0, 0))
        assertEquals(1, begin(keys))
        assertEquals(blue, pixel())
        assertTrue(Core.render(real))
        assertContentEquals(solid(0), real)
        assertEquals(before, Core.info())

        assertEquals(1, begin(keys, previous))
        assertTrue(Core.beginStroke(74.5f, .5f, 1f, blue, 4f, Core.ROUND))
        assertEquals(1, begin(keys, previous))
        assertTrue(rects[0] > 64 && rects[2] < 16)
        assertEquals(blue, pixel(74))
        assertEquals(red, pixel(8))
        assertTrue(Core.endStroke())
        assertTrue(Core.readTimelineKey(0, 4, real))
        assertEquals(blue, real[74])
        assertEquals(0, real[8])
        assertTrue(Core.undo())
        assertEquals(1, begin(keys, previous))
        assertEquals(red, pixel(74))
        assertEquals(0, Core.pick(74, 0))
    }

    @Test fun pinnedReferencesStayInsideTheirMasksAndGroupButClonesReadTheRawSource() {
        install(grouped = true)
        fun pinned() = assertEquals(1, begin(keys, previous, active = -1))
        pinned()
        assertEquals(0x80800000.toInt(), pixel())
        assertEquals(0, pixel(width - 1))
        assertEquals(1, Core.beginOpacityTiles(rects, 1, 0, -1, keys, 100, previous))
        assertEquals(0, pixel())
        pinned()
        assertEquals(0x80800000.toInt(), pixel())
        assertTrue(Core.setLayerVisible(1, false))
        pinned()
        assertEquals(0, pixel())
        assertTrue(Core.setLayerVisible(2, true))
        pinned()
        assertEquals(red, pixel(width - 1))
        assertTrue(Core.setLayerVisible(2, false))
        assertTrue(Core.setLayerVisible(1, true))
        assertTrue(Core.setLayerOpacity(1, 255))
        pinned()
        assertTrue(Core.beginStroke(4.5f, .5f, 1f, blue, 4f, Core.ROUND))
        pinned()
        assertEquals(blue, pixel(4))
        assertEquals(red, pixel(20))
        Core.cancelStroke()
        pinned()
        assertEquals(red, pixel(4))
        assertEquals(0, Core.pick(4, 0))
    }

    @Test fun beforeFirstKeyAndIndependentHoldsUseEachTracksOwnOffsets() {
        val pinned = RasterTrack(1, listOf(RasterKeyframe(6), RasterKeyframe(12)), onion = true)
        val timeline = source.copy(last = 12, tracks = listOf(track, pinned))
        assertTrue(Core.replaceTimeline(
            3, 1, listOf(ink, ink, ink), Array(3) { IntArray(3) }, 0,
            arrayOfNulls(3), emptyList(), emptyArray(), timeline,
            read = { when (it.time) {
                0 -> intArrayOf(green, 0, 0)
                6 -> intArrayOf(0, green, 0)
                else -> IntArray(3)
            } },
        ))
        assertEquals(1, begin(keys))
        assertEquals(red, pixel(0))
        assertEquals(blue, pixel(1))
        assertEquals(1, begin(times))
        assertEquals(red, pixel(0))
        assertEquals(0, pixel(1))
        assertEquals(1, begin(keys, active = -1))
        assertEquals(0, pixel(0))
        assertEquals(blue, pixel(1))
        assertTrue(Core.setLayerVisible(1, false))
        assertEquals(1, begin(keys))
        assertEquals(red, pixel(0))
        assertEquals(0, pixel(1))
        assertTrue(Core.selectLayer(2))
        assertEquals(1, begin(keys, active = 2))
        assertEquals(0, pixel(0))
    }

    @Test fun automaticBlankTemporarilyMakesTheOriginalHoldAPastKey() {
        install()
        assertTrue(Core.seekTimeline(2))
        assertTrue(Core.setAutoKeyframes(true))
        assertEquals(1, begin(keys, previous))
        assertEquals(green, pixel())
        assertTrue(Core.beginStroke(4.5f, .5f, 1f, blue, 4f, Core.ROUND))
        assertEquals(1, begin(keys, previous))
        assertEquals(blue, pixel(4))
        assertEquals(red, pixel(width - 1))
        assertEquals(1, begin(times))
        assertEquals(red, pixel(width - 1))
        Core.cancelStroke()
        assertEquals(1, begin(times))
        assertEquals(green, pixel(width - 1))
        assertEquals(source.copy(current = 2), Core.timeline())
    }

    @Test fun spatialEffectsProcessTheReferencesButNeverStoreThem() {
        install(paint = IntArray(width) { if (it == 63) green else 0 })
        assertTrue(Core.editNode(0, NodeAction.AddAdjustment, LayerAdjustment.Gaussian.encode(listOf(3)), "Blur"))
        assertTrue(Core.selectLayer(0))
        assertEquals(1, begin(keys, previous))
        val edge = pixel(64)
        assertTrue((edge ushr 24) in 1..254)
        assertEquals(0, edge and 0xffff)
        assertEquals(0, Core.pick(64, 0))
        assertContentEquals(solid(0), IntArray(width).also { assertTrue(Core.render(it)) })
    }

    @Test fun invalidTimelineViewsAndSampledFilterPacketsCannotConsumeTileDamage() {
        assertTrue(Core.newDocument(3, 2))
        assertEquals(-1, begin(keys, active = -1))
        install()
        for (mode in intArrayOf(keys, times)) {
            for (offset in intArrayOf(0, -11, 11, Int.MIN_VALUE, Int.MAX_VALUE)) {
                assertEquals(-1, begin(mode, intArrayOf(offset, red)))
            }
            assertEquals(-1, begin(mode, intArrayOf(-1, red, -1, blue)))
            assertEquals(-1, begin(mode, intArrayOf()))
            assertEquals(-1, begin(mode, active = 1))
            assertEquals(-1, begin(mode, tint = 101))
            assertFalse(Core.previewPixelFilterTiles(
                intArrayOf(0), LayerAdjustment.Invert.encode(), false, frame = intArrayOf(0, mode, 100) + both,
            ))
        }
        assertEquals(1, begin(keys))
        assertEquals(blue, pixel())
        assertEquals(0, begin(keys))
    }
}
