// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import kotlin.test.*

class DesktopAutoKeyframeTest {
    private val width = 129
    private val height = 19
    private val count = width * height
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val green = 0xff00ff00.toInt()
    private val ink = LayerInfo(0, "Ink", true, 255)
    private val held = IntArray(count) { red }
    private val later = IntArray(count) { green }
    private val track = RasterTrack(0, listOf(RasterKeyframe(2, tag = 1), RasterKeyframe(8, tag = 2)), 3)
    private val source = RasterTimeline(24, 2, 10, 5, listOf(track))

    @BeforeTest fun enable() {
        assertTrue(Core.setAutoKeyframes(true))
    }

    @AfterTest fun close() {
        Core.closeDocument()
        assertTrue(Core.setAutoKeyframes(false))
    }

    private fun install(timeline: RasterTimeline = source, clone: Boolean = false) {
        val layers = if (clone) listOf(ink, ink.copy(node = LayerNode(LayerKind.Clone, argument = 0))) else listOf(ink)
        val planes = if (clone) arrayOf(held, intArrayOf()) else arrayOf(held)
        assertTrue(Core.replaceTimeline(
            width, height, layers, planes, 0, arrayOfNulls(layers.size), emptyList(), emptyArray(), timeline,
            read = { if (it.time == 2) held else later },
        ))
    }

    private fun timeline() = assertNotNull(Core.timeline())
    private fun key(time: Int, layer: Int = 0) = IntArray(count).also {
        assertTrue(Core.readTimelineKey(layer, time, it))
    }
    private fun canvas() = IntArray(count).also { assertTrue(Core.render(it)) }
    private fun dab(x: Float = 6.5f, color: Int = blue, brush: Int = Core.ROUND) =
        Core.beginStroke(x, 8.5f, 1f, color, 4f, brush)
    private fun drag() = assertTrue(Core.moveStroke(floatArrayOf(28.5f, 13.5f, 1f), 1))
    private fun fullDamage() {
        val rects = IntArray(32)
        assertEquals(1, Core.beginRenderTiles(rects))
        assertContentEquals(intArrayOf(0, 0, width, height), rects.copyOf(4))
    }
    private fun assertSplit() {
        val frames = listOf(track.frames.first(), RasterKeyframe(5), track.frames.last())
        assertEquals(source.copy(tracks = listOf(track.copy(frames = frames))), timeline())
        assertContentEquals(held, key(2))
        assertContentEquals(later, key(8))
        assertTrue(key(5).any { it ushr 24 != 0 })
        assertEquals(0, key(5).last())
    }

    @Test fun previewReplacesTheEntireHoldAndItsCloneThenPublishesInkAndKeyAsOneStep() {
        install(clone = true)
        val original = Core.info()
        fullDamage()
        assertTrue(dab())
        assertFalse(Core.setAutoKeyframes(false))
        assertFalse(Core.seekTimeline(6))
        assertEquals(source, timeline())
        fullDamage()
        assertEquals(blue, Core.pick(6, 8))
        assertEquals(0, Core.pick(width - 1, height - 1))
        Core.cancelStroke()
        fullDamage()
        assertContentEquals(held, canvas())
        assertEquals(original, Core.info())
        assertTrue(dab())
        drag()
        val preview = canvas()
        assertTrue(Core.endStroke())
        fullDamage()
        val after = Core.info()
        assertEquals(1, after.undoCount)
        assertSplit()
        assertContentEquals(preview, canvas())
        assertContentEquals(key(5), IntArray(count).also { assertTrue(Core.readLayer(1, it)) })
        assertTrue(Core.undo())
        assertEquals(original.copy(redoCount = 1), Core.info())
        assertEquals(source, timeline())
        assertContentEquals(held, canvas())
        assertTrue(Core.redo())
        assertEquals(after, Core.info())
        assertContentEquals(preview, canvas())
        assertTrue(Core.seekTimeline(4))
        assertContentEquals(held, canvas())
        assertTrue(Core.seekTimeline(6))
        assertContentEquals(preview, canvas())
    }

    @Test fun manualExposureExactKeyAndBeforeFirstKeyHaveDistinctTargets() {
        install(source.copy(current = 0))
        assertTrue(Core.setAutoKeyframes(false))
        assertFalse(dab())
        assertEquals(0, Core.info().undoCount)
        assertTrue(Core.setAutoKeyframes(true))
        assertTrue(dab())
        assertTrue(Core.endStroke())
        assertEquals(0, timeline().first)
        assertEquals(0, key(0).last())
        assertEquals(blue, key(0)[8 * width + 6])
        assertContentEquals(held, key(2))
        assertTrue(Core.undo())
        assertEquals(source.copy(current = 0), timeline())
        assertContentEquals(IntArray(count), canvas())
        assertTrue(Core.seekTimeline(2))
        assertTrue(dab())
        assertTrue(Core.endStroke())
        assertEquals(red, key(2).last())
        assertEquals(blue, key(2)[8 * width + 6])
        assertTrue(Core.seekTimeline(5))
        assertTrue(Core.setAutoKeyframes(false))
        assertTrue(dab(32.5f))
        assertTrue(Core.endStroke())
        assertEquals(source, timeline())
        assertEquals(blue, key(2)[8 * width + 32])
        assertEquals(blue, key(2)[8 * width + 6])
        assertContentEquals(later, key(8))
    }

    @Test fun rejectedCancelledTransparentAndErasingStrokesKeepTheEditorsRedoBranch() {
        install()
        assertTrue(Core.setSelection(0, 0, 45, height))
        assertTrue(Core.renameLayer(0, "Future"))
        assertTrue(Core.undo())
        val before = Core.info()
        assertEquals(1, before.redoCount)
        fun unchanged() {
            assertEquals(before, Core.info())
            assertEquals(source, timeline())
            assertContentEquals(held, canvas())
            assertContentEquals(held, key(2))
        }
        assertFalse(dab(-1f))
        assertFalse(Core.beginShapeStroke(
            3f, 3f, blue, 4f, Core.POLYGON, true, false, false, 0f, floatArrayOf(), floatArrayOf(),
        ))
        assertFalse(Core.stampShape(1, 1, 2, 2) { _, _ -> intArrayOf() })
        unchanged()
        assertTrue(dab())
        assertFalse(dab(15f))
        Core.cancelStroke()
        unchanged()
        fun empty(begin: () -> Boolean) {
            assertTrue(begin())
            assertTrue(Core.endStroke())
            unchanged()
        }
        empty { dab(100f) }
        empty { dab(color = 0) }
        empty { dab(brush = Core.ERASER) }
        empty { Core.beginStampStroke(4f, 4f, 1f, blue, 4f, 1, 1, byteArrayOf(0), .1f, 0f, false, floatArrayOf()) }
        empty { Core.beginGradientStroke(3f, 3f, 0, 0, floatArrayOf(0f, 1f), intArrayOf(blue, green)) }
        empty {
            Core.beginShapeStroke(3f, 3f, blue, 4f, Core.LINE, false, false, false, 0f, floatArrayOf(), floatArrayOf())
        }
        assertTrue(dab(brush = Core.SMUDGE))
        drag()
        assertTrue(Core.endStroke())
        unchanged()
        assertTrue(Core.redo())
        assertEquals("Future", Core.info().layers.single().name)
    }

    private fun exerciseTool(begin: () -> Boolean) {
        install()
        assertTrue(Core.setSelection(1, 1, 55, 17))
        val before = Core.info()
        assertTrue(begin())
        drag()
        assertEquals(0, Core.pick(width - 1, 0))
        Core.cancelStroke()
        assertContentEquals(held, canvas())
        assertEquals(before, Core.info())
        assertTrue(begin())
        drag()
        val preview = canvas()
        assertTrue(Core.endStroke())
        assertSplit()
        assertContentEquals(preview, key(5))
        assertEquals(before.undoCount + 1, Core.info().undoCount)
        assertTrue(Core.undo())
        assertEquals(source, timeline())
        assertContentEquals(held, canvas())
        assertTrue(Core.redo())
        assertContentEquals(preview, canvas())
    }

    @Test fun stampsMirrorsShapesAndGradientsUseTheSameBlankSource() {
        exerciseTool {
            Core.beginStampStroke(6f, 6f, 1f, blue, 6f, 1, 1, byteArrayOf(-1), .15f, 0f, false, floatArrayOf())
        }
        exerciseTool {
            Core.beginSymmetricStroke(6f, 6f, 1f, blue, 5f, Core.ROUND, floatArrayOf(-1f, 0f, 46f, 0f, 1f, 0f))
        }
        exerciseTool {
            Core.beginShapeStroke(6f, 6f, blue, 2f, Core.RECT, true, false, false, 0f, floatArrayOf(), floatArrayOf())
        }
        exerciseTool {
            Core.beginGradientStroke(6f, 6f, 0, 0, floatArrayOf(0f, 1f), intArrayOf(blue, green))
        }
    }

    @Test fun kritaTipsAndPresetsCanCancelAndRetryTheProspectiveCel() {
        if (!Core.hasKritaBrushes()) return
        exerciseTool {
            Core.beginKritaStroke(6f, 6f, 1f, blue, 6f, 0, 1f, .8f, .12f, 0f, false, floatArrayOf())
        }
        exerciseTool {
            assertNotNull(Core.loadKritaPreset("Basic_circle.kpp"))
            Core.beginPresetStroke(6f, 6f, 1f, blue, 6f, 1f, 0f, .15f, false, floatArrayOf())
        }
    }

    @Test fun freehandFallbackAndAcceptedFittedPathEachCommitExactlyOneKey() {
        install()
        assertTrue(Core.setSelection(0, 0, 45, height))
        val before = Core.info()
        assertTrue(dab())
        val drawn = canvas()
        assertTrue(Core.stashFreehand())
        assertFalse(Core.setAutoKeyframes(false))
        assertFalse(Core.seekTimeline(6))
        assertEquals(before, Core.info())
        assertEquals(source, timeline())
        assertContentEquals(held, canvas())
        assertTrue(dab(100f))
        assertFalse(Core.endStroke())
        assertTrue(Core.restoreFreehand())
        assertSplit()
        assertContentEquals(drawn, key(5))
        assertTrue(Core.undo())
        assertEquals(source, timeline())
        assertTrue(dab())
        assertTrue(Core.stashFreehand())
        assertTrue(dab(28.5f))
        val fitted = canvas()
        assertTrue(Core.endStroke())
        assertFalse(Core.restoreFreehand())
        assertFalse(fitted.contentEquals(drawn))
        assertContentEquals(fitted, key(5))
        assertEquals(before.undoCount + 1, Core.info().undoCount)
        assertEquals(0, Core.info().redoCount)
    }

    @Test fun streamedShapeRefusesAChangedTargetAndNeverCommitsTransparentRows() {
        install()
        val before = Core.info()
        assertFalse(Core.stampShape(1, 1, 2, 2) { _, _ ->
            assertTrue(Core.seekTimeline(6))
            IntArray(4) { blue }
        })
        assertEquals(before, Core.info())
        assertEquals(source.copy(current = 6), timeline())
        assertTrue(Core.seekTimeline(5))
        assertTrue(Core.stampShape(1, 1, 2, 2) { _, _ -> IntArray(4) })
        assertEquals(source, timeline())
        assertEquals(before, Core.info())
        assertTrue(Core.stampShape(1, 1, 2, 2) { _, _ -> intArrayOf(blue, green, red, 0) })
        assertSplit()
        val expected = IntArray(count)
        expected[width + 1] = blue
        expected[width + 2] = green
        expected[2 * width + 1] = red
        assertContentEquals(expected, key(5))
        assertTrue(Core.undo())
        assertEquals(source, timeline())
        assertTrue(Core.redo())
        assertContentEquals(expected, key(5))
    }

    @Test fun lockedHiddenMaskedAndStaticTargetsNeverSplitTheUnderlyingExposure() {
        install()
        assertTrue(Core.setLayerLocked(0, true))
        assertFalse(dab())
        assertTrue(Core.setLayerLocked(0, false))
        assertTrue(Core.setLayerVisible(0, false))
        assertFalse(dab())
        assertTrue(Core.setLayerVisible(0, true))
        assertTrue(Core.setLayerAlphaLocked(0, true))
        val before = Core.info()
        assertTrue(dab())
        assertTrue(Core.endStroke())
        assertEquals(before, Core.info())
        assertTrue(Core.setLayerAlphaLocked(0, false))
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        assertTrue(dab(color = 0xff000000.toInt()))
        assertTrue(Core.endStroke())
        val mask = IntArray(count).also { assertTrue(Core.readLayer(0, it, mask = true)) }
        assertEquals(0xff000000.toInt(), mask[8 * width + 6])
        assertEquals(-1, mask.last())
        assertEquals(source, timeline())
        assertTrue(Core.addLayer("Static"))
        val layerId = Core.info().layers[1].id
        assertTrue(Core.setTimelineStatic(Core.info().revision, layerId, foreground = true, enabled = true))
        val marked = source.copy(
            tracks = listOf(track, RasterTrack(1, listOf(RasterKeyframe(5)))), foregroundLayer = 1,
        )
        assertEquals(marked, timeline())
        assertTrue(Core.seekTimeline(8))
        assertTrue(dab())
        assertTrue(Core.endStroke())
        assertEquals(marked.copy(current = 8), timeline())
        assertContentEquals(held, key(2))
        assertContentEquals(later, key(8))
        assertTrue(Core.seekTimeline(5))
        assertEquals(blue, Core.pick(6, 8))
    }

    @Test fun onlyTheActiveTrackSplitsAndCustomRangesStayFixedOutsidePlayback() {
        val overlay = RasterTrack(1, listOf(RasterKeyframe(1)))
        val outside = source.copy(first = 7, last = 7, customRange = true, tracks = listOf(track, overlay))
        assertTrue(Core.replaceTimeline(
            width, height, listOf(ink, ink), arrayOf(held, later), 1, arrayOfNulls(2),
            emptyList(), emptyArray(), outside, read = { if (it.time == 2) held else later },
        ))
        assertTrue(dab())
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.endStroke())
        val updated = overlay.copy(frames = overlay.frames + RasterKeyframe(5))
        assertEquals(outside.copy(tracks = listOf(track, updated)), timeline())
        assertContentEquals(held, key(2))
        assertContentEquals(later, key(1, 1))
        assertEquals(blue, key(5, 1)[8 * width + 6])
        assertEquals(0, key(5, 1).last())
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.undo())
        assertEquals(outside, timeline())
        assertContentEquals(later, canvas())
    }

    @Test fun anImpossibleSplitRefusesTheStrokeInsteadOfPaintingOverThePreviousKey() {
        install(source.copy(current = 10_001))
        val initial = Core.info()
        assertFalse(dab())
        assertEquals(initial, Core.info())
        assertContentEquals(later, key(8))
        val keys = RasterTrack(0, List(128) { RasterKeyframe(it * 2) })
        val animation = RasterTimeline(12, 0, 254, 1, listOf(keys))
        assertTrue(Core.replaceTimeline(
            1, 1, listOf(ink), arrayOf(intArrayOf(red)), 0, arrayOfNulls(1),
            emptyList(), emptyArray(), animation, read = { intArrayOf(red) },
        ))
        repeat(31) { assertTrue(Core.duplicateLayer(0, "Duplicate $it")) }
        val full = Core.info()
        assertEquals(4096, timeline().tracks.sumOf { it.frames.size })
        assertFalse(Core.beginStroke(.5f, .5f, 1f, blue, 1f, Core.ROUND))
        assertEquals(full, Core.info())
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.seekTimeline(0))
        assertTrue(Core.beginStroke(.5f, .5f, 1f, blue, 1f, Core.ROUND))
        assertTrue(Core.endStroke())
        assertEquals(blue, IntArray(1).also { assertTrue(Core.readTimelineKey(full.active, 0, it)) }.single())
    }
}
