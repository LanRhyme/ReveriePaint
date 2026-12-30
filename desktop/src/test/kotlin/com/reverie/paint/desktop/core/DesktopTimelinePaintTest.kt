// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationCycle
import kotlin.test.*

class DesktopTimelinePaintTest {
    private val width = 40
    private val height = 21
    private val black = 0xff000000.toInt()
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val green = 0xff00ff00.toInt()
    private val ink = LayerInfo(0, "Ink", true, 255)
    private val first = canvas().apply { rect(1, 7, 6, 3, red) }
    private val last = canvas().apply { rect(33, 7, 6, 3, blue) }

    @AfterTest fun close() = Core.closeDocument()

    private fun canvas(color: Int = 0) = IntArray(width * height) { color }
    private fun at(x: Int, y: Int) = y * width + x
    private fun IntArray.rect(x: Int, y: Int, w: Int, h: Int, color: Int) {
        for (j in y until y + h) fill(color, at(x, j), at(x + w, j))
    }

    private fun install(
        vararg frames: Pair<Int, IntArray>,
        layer: LayerInfo = ink,
        current: Int = frames.first().first,
        hold: Int = 1,
        cycles: List<AnimationCycle> = emptyList(),
    ): RasterTimeline {
        val keys = frames.mapIndexed { index, frame -> RasterKeyframe(frame.first, tag = index % 3 + 1) }
        val track = RasterTrack(0, keys, hold, onion = true)
        val animation = RasterTimeline(
            24, keys.first().time, keys.last().time + hold - 1, current, listOf(track), cycles = cycles,
        )
        val mask = if (layer.node.hasMask) canvas(-1) else null
        assertTrue(
            Core.replaceTimeline(
                width, height, listOf(layer), arrayOf(canvas()), 0, arrayOf(mask), emptyList(), emptyArray(),
                animation, read = { key -> frames.first { it.first == key.time }.second },
            ),
        )
        assertEquals(animation, Core.timeline())
        return animation
    }

    private fun key(time: Int) = canvas().also { assertTrue(Core.readTimelineKey(0, time, it)) }
    private fun project(time: Int) = canvas().also { assertTrue(Core.renderTimelineAt(time, it, width, height)) }
    private fun layer() = canvas().also { assertTrue(Core.readLayer(0, it)) }
    private fun generate(a: Int, b: Int, target: Int = -1, t: Float = .5f, color: Int = green): Boolean {
        val doc = Core.info()
        return Core.generateInbetween(doc.revision, doc.layers.single().id, a, b, target, t, color)
    }

    private fun propagate(from: Int, to: Int): Int {
        val doc = Core.info()
        return Core.animationPropagateColor(doc.revision, doc.layers.single().id, from, to)
    }

    @Test fun temporalPositionAndMotionFractionAreIndependentAndUseForegroundRgb() {
        val original = install(2 to first, 10 to last, current = 4)
        // 18 ink pixels: enough for the whole-frame fit, too few for a component fit.
        assertTrue(generate(2, 10, target = 7, t = .25f, color = 0x12345678))
        val mid = key(7)
        assertEquals(0xff345678.toInt(), mid[at(11, 8)])
        assertEquals(0, mid[at(3, 8)])
        assertEquals(0, mid[at(20, 8)])
        assertEquals(0, mid[at(35, 8)])
        assertContentEquals(mid, project(9))
        assertContentEquals(mid, layer())
        assertContentEquals(first, key(2))
        assertContentEquals(last, key(10))
        assertEquals(7, Core.timeline()?.current)
        assertTrue(Core.undo())
        assertEquals(original, Core.timeline())
        assertContentEquals(first, layer())
        assertTrue(Core.redo())
        assertContentEquals(mid, key(7))
    }

    @Test fun adjacentInsertionMovesLaterKeysWithTheirTagsAndUndoesInOneStep() {
        val original = install(2 to first, 3 to last, 8 to first, current = 8, hold = 3,
            cycles = listOf(AnimationCycle(2, 4, 2)))
        val before = Core.info()
        val id = before.layers.single().id
        assertTrue(Core.generateInbetween(before.revision, id, 2, 3))
        val expected = listOf(
            RasterKeyframe(2, tag = 1), RasterKeyframe(3), RasterKeyframe(4, tag = 2), RasterKeyframe(9, tag = 3),
        )
        val track = original.tracks.single().copy(frames = expected)
        val after = original.copy(last = 11, current = 3, tracks = listOf(track))
        assertEquals(after, Core.timeline())
        assertEquals(before.undoCount + 1, Core.info().undoCount)
        assertEquals(black, key(3)[at(19, 8)])
        assertContentEquals(last, key(4))
        assertContentEquals(first, key(9))
        assertTrue(Core.undo())
        assertEquals(original, Core.timeline())
        assertContentEquals(last, key(3))
        assertContentEquals(first, key(8))
        assertTrue(Core.redo())
        assertEquals(after, Core.timeline())
        assertEquals(id, Core.info().layers.single().id)
        assertContentEquals(last, project(8))
    }

    @Test fun rotatingAndStationaryPartsUseDistinctMotionFits() {
        val a = canvas().apply {
            rect(8, 8, 13, 3, red)
            rect(29, 7, 6, 5, blue)
        }
        val b = canvas().apply {
            rect(13, 3, 3, 13, red)
            rect(29, 7, 6, 5, blue)
        }
        install(0 to a, 7 to b)
        assertTrue(generate(0, 7))
        val mid = key(3)
        assertTrue(mid[at(17, 12)] ushr 24 > 200)
        assertEquals(0, mid[at(17, 6)])
        assertEquals(green, mid[at(31, 9)])
        assertEquals(0, mid[at(24, 9)])
    }

    @Test fun isolatedDotsFollowTheChamferFallbackAndAndroidBlurAndDenoiseThresholds() {
        val a = canvas().apply { this[at(3, 8)] = 0x11000000 }
        val b = canvas().apply { this[at(21, 8)] = blue }
        install(1 to a, 3 to b)
        assertTrue(generate(1, 3))
        val mid = key(2)
        // The only sample above 50% is a one-pixel island. Its softer neighbours survive.
        assertEquals(0, mid[at(12, 8)])
        assertEquals(104, mid[at(13, 8)] ushr 24)
        assertEquals(76, mid[at(13, 9)] ushr 24)
        assertEquals(8, mid[at(14, 10)] ushr 24)
        assertEquals(0, mid[at(15, 8)])
        assertEquals(mid[at(13, 8)], mid[at(11, 8)])
    }

    @Test fun blankEndpointsOccupiedTargetsAndInvalidRequestsLeaveTheRedoBranchIntact() {
        val faint = canvas(0x10000000)
        val original = install(2 to faint, 3 to first, 8 to last, 9 to canvas(), current = 7)
        assertTrue(generate(3, 8))
        val saved = key(5)
        val stale = Core.info()
        val id = stale.layers.single().id
        assertTrue(Core.undo())
        val before = Core.info()
        // A failed adjacent interpolation must not commit even the initial ripple.
        assertFalse(generate(2, 3))
        assertFalse(generate(8, 9))
        assertFalse(generate(3, 9, target = 8))
        assertFalse(generate(3, 8, target = 3))
        assertFalse(generate(3, 8, target = 10))
        assertFalse(generate(3, 8, target = -2))
        assertFalse(generate(4, 8))
        assertFalse(generate(8, 3))
        for (t in listOf(0f, 1f, -.1f, 1.1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertFalse(generate(3, 8, t = t))
        }
        assertFalse(Core.generateInbetween(stale.revision, id, 3, 8))
        assertFalse(Core.generateInbetween(before.revision, id + 1, 3, 8))
        assertEquals(-1, Core.animationPropagateColor(stale.revision, id, 3, 8))
        assertEquals(-1, Core.animationPropagateColor(before.revision, id + 1, 3, 8))
        assertEquals(-1, propagate(3, 3))
        assertEquals(-1, propagate(4, 8))
        assertEquals(original, Core.timeline())
        assertEquals(before, Core.info())
        assertContentEquals(last, key(8))
        assertTrue(Core.redo())
        assertContentEquals(saved, key(5))
    }

    @Test fun occupiedMidpointMaximumKeyTimeAndExpandedCycleBudgetCannotBeOverwritten() {
        val occupied = install(0 to first, 4 to last, 8 to first)
        assertFalse(generate(0, 8))
        assertFalse(generate(0, 8, 4))
        assertEquals(occupied, Core.timeline())
        assertContentEquals(last, key(4))
        val limit = install(999_999 to first, 1_000_000 to last)
        assertFalse(generate(999_999, 1_000_000))
        assertEquals(limit, Core.timeline())
        val budget = install(2 to first, 3 to last, 102 to first, cycles = listOf(AnimationCycle(2, 103, 99)))
        assertEquals(9_999, budget.playbackCount)
        assertFalse(generate(2, 3))
        assertEquals(budget, Core.timeline())
        assertEquals(0, Core.info().undoCount)
    }

    @Test fun propagateCountsFlatEnclosedRegionsAndPreservesInkAndOtherKeys() {
        val source = canvas(green)
        val lines = canvas()
        for (x in listOf(2, 8, 14, 20, 26, 32)) {
            val w = if (x == 26) 3 else 4
            lines.rect(x - 1, 2, w + 2, 6, 0x11000000)
            lines.rect(x, 3, w, 4, 0)
        }
        lines[at(1, 2)] = 0 // A diagonal opening is still enclosed for a four-connected fill.
        lines[at(8, 3)] = 0x10000000
        lines[at(32, 2)] = 0 // Cardinal opening joins the exterior.
        source.rect(2, 3, 4, 4, 0xc7000000.toInt())
        source.rect(2, 3, 4, 2, 0xc8203040.toInt())
        source[at(2, 5)] = 0xc8203040.toInt()
        source.rect(2, 3, 3, 1, 0xc8506070.toInt())
        source.rect(8, 3, 4, 4, blue)
        source.rect(14, 3, 4, 2, 0) // Eight of sixteen samples is too few.
        source[at(20, 3)] = 0xff00ce00.toInt() // Green channel range is 49.
        val expected = lines.copyOf().apply {
            rect(2, 3, 4, 4, 0xff304050.toInt()) // Nine samples at alpha 200; channel range 48.
            rect(8, 3, 4, 4, blue)
        }
        val animation = install(0 to source, 5 to lines, 10 to lines, current = 7)
        val before = Core.info()
        assertEquals(2, propagate(0, 5))
        assertEquals(animation, Core.timeline())
        assertEquals(before.undoCount + 1, Core.info().undoCount)
        assertContentEquals(expected, layer())
        assertContentEquals(expected, key(5))
        assertContentEquals(expected, project(7))
        assertContentEquals(lines, key(10))
        assertContentEquals(source, key(0))
        val after = Core.info()
        assertEquals(0, propagate(0, 5))
        assertEquals(after, Core.info())
        assertTrue(Core.undo())
        assertEquals(animation, Core.timeline())
        assertContentEquals(lines, key(5))
        assertContentEquals(lines, project(7))
        assertTrue(Core.redo())
        assertEquals(after, Core.info())
        assertContentEquals(expected, key(5))
    }

    @Test fun propagationFromALaterFrameCanEditANonExposedTargetWithoutSeeking() {
        val outline = canvas().apply {
            rect(4, 4, 10, 10, black)
            rect(5, 5, 8, 8, 0)
        }
        val animation = install(3 to outline, 6 to canvas(red), current = 6)
        val before = Core.info()
        assertEquals(1, propagate(6, 3))
        assertEquals(animation, Core.timeline())
        assertEquals(red, project(3)[at(8, 8)])
        assertEquals(black, key(3)[at(4, 4)])
        assertContentEquals(canvas(red), layer())
        assertTrue(Core.undo())
        assertEquals(before.revision, Core.info().revision)
        assertContentEquals(outline, key(3))
        val redo = Core.info()
        assertEquals(0, propagate(3, 6))
        assertEquals(redo, Core.info())
        assertTrue(Core.redo())
        assertEquals(red, key(3)[at(8, 8)])
    }

    @Test fun lockedHiddenAlphaLockedMaskedOrBusyTargetsRejectBothEdits() {
        fun rejected() {
            val before = Core.info()
            assertFalse(generate(2, 8))
            assertEquals(-1, propagate(2, 8))
            assertEquals(before, Core.info())
        }
        for (host in listOf(
            ink.copy(locked = true), ink.copy(visible = false), ink.copy(alphaLocked = true),
            ink.copy(node = LayerNode(maskEnabled = true, maskSelected = true)),
        )) {
            val animation = install(2 to first, 8 to last, layer = host)
            rejected()
            assertEquals(animation, Core.timeline())
        }
        val animation = install(2 to first, 8 to last)
        assertTrue(Core.beginStroke(3.5f, 7.5f, 1f, blue, 2f, Core.ROUND))
        rejected()
        Core.cancelStroke()
        assertTrue(
            Core.withTimelineRenderer(width, height, listOf(ink), arrayOf(canvas()), 0, arrayOfNulls(1)) {
                rejected()
            },
        )
        assertEquals(animation, Core.timeline())
        assertContentEquals(first, key(2))
        assertContentEquals(last, key(8))
    }
}
