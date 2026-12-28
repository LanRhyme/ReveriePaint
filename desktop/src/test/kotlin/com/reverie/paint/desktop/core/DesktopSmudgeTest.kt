// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class DesktopSmudgeTest {
    private val width = 256
    private val height = 40
    private val size = width * height
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val green = 0xff00ff00.toInt()
    private val ink = LayerInfo(1, "Ink", true, 255)
    private val source = IntArray(size) { if (it % width < 64) red else blue }
    private val mirror = floatArrayOf(-1f, 0f, width.toFloat(), 0f, 1f, 0f)

    @AfterTest fun close() = Core.closeDocument()

    private fun open(data: IntArray = source, layer: LayerInfo = ink) {
        assertTrue(Core.replaceDocument(width, height, listOf(layer), arrayOf(data), 0))
    }

    private fun pixels() = IntArray(size).also { assertTrue(Core.readLayer(0, it)) }
    private fun preview() = IntArray(size).also { assertTrue(Core.render(it)) }

    private fun drag(
        color: Int = green, diameter: Float = 24f, pressure: Float = 1f, from: Float = 44.5f, to: Float = 87.5f,
    ) {
        assertTrue(Core.beginStroke(from, 19.5f, pressure, color, diameter, Core.SMUDGE))
        assertTrue(Core.moveStroke(floatArrayOf(to, 19.5f, pressure), 1))
    }

    // Measure the total red carried past the tile boundary without prescribing the dab spacing or falloff.
    private fun transferred(data: IntArray) = data.indices.sumOf { i ->
        if (i % width >= 64) (data[i] ushr 16) and 255 else 0
    }

    @Test fun dragCarriesLocalColorInTheStrokeDirectionRegardlessOfForegroundRgb() {
        open()
        drag()
        assertTrue(Core.endStroke())
        val forward = pixels()
        assertTrue(transferred(forward) > 0)
        assertTrue(forward.all { it ushr 24 == 255 && (it and 0xff00) == 0 })
        assertTrue(forward.indices.all { it / width in 5..33 || forward[it] == source[it] })
        assertTrue(Core.undo())
        drag(color = -1)
        assertTrue(Core.endStroke())
        assertContentEquals(forward, pixels())
        assertTrue(Core.undo())
        drag(from = 87.5f, to = 44.5f)
        assertTrue(Core.endStroke())
        val reverse = pixels()
        assertTrue(reverse.indices.any { it % width < 64 && (reverse[it] and 255) > 0 })
        assertFalse(reverse.contentEquals(forward))
    }

    @Test fun flowOpacityPressureAndDiameterControlHowMuchPaintCrossesTheBoundary() {
        fun amount(flow: Float = 1f, color: Int = green, pressure: Float = 1f, diameter: Float = 32f): Int {
            open()
            assertTrue(Core.setBrushFlow(flow))
            drag(color, diameter, pressure)
            assertTrue(Core.endStroke())
            return transferred(pixels())
        }
        val full = amount()
        assertTrue(full > 0)
        assertTrue(amount(flow = .2f) in 1 until full)
        assertTrue(amount(color = 0x4000ff00) in 1 until full)
        assertTrue(amount(pressure = .25f) in 1 until full)
        assertTrue(amount(diameter = 12f) in 1 until full)
    }

    @Test fun transparentDestinationsReceiveOnlyTheVisiblePaintAndNoHiddenRgb() {
        val data = IntArray(size) { if (it % width < 64) red else 0x000000ff }
        open(data)
        drag()
        assertTrue(Core.endStroke())
        val moved = pixels()
        val trail = moved.indices.filter { it % width >= 64 && moved[it] ushr 24 > 0 }
        assertTrue(trail.isNotEmpty())
        assertTrue(trail.all { (moved[it] and 0xffffff) == 0xff0000 })
        assertTrue(trail.any { moved[it] ushr 24 in 1..254 })
        assertTrue(Core.undo())
        assertContentEquals(data, pixels())
    }

    @Test fun clicksEmptyLayersAndZeroStrengthPreserveHistoryAndRedo() {
        open()
        drag()
        assertTrue(Core.endStroke())
        val changed = pixels()
        assertTrue(Core.undo())
        val before = Core.info()
        assertTrue(Core.beginStroke(63.5f, 19.5f, 1f, green, 24f, Core.SMUDGE))
        assertTrue(Core.endStroke())
        assertEquals(before, Core.info())
        drag(color = 0x0000ff00)
        assertTrue(Core.endStroke())
        assertEquals(before, Core.info())
        assertTrue(Core.setBrushFlow(0f))
        drag()
        assertTrue(Core.endStroke())
        assertEquals(before, Core.info())
        assertContentEquals(source, pixels())
        assertTrue(Core.redo())
        assertContentEquals(changed, pixels())

        open(IntArray(size))
        assertTrue(Core.setBrushFlow(1f))
        val empty = Core.info()
        drag()
        assertTrue(Core.endStroke())
        assertEquals(empty, Core.info())
        assertTrue(pixels().all { it == 0 })
    }

    @Test fun previewCanBeCancelledOrCommittedAsOneUndoableEdit() {
        open()
        val before = Core.info()
        drag()
        val result = preview()
        assertTrue(transferred(result) > 0)
        assertEquals(before.revision, Core.info().revision)
        assertFalse(Core.undo())
        assertFalse(Core.setBrushFlow(.5f))
        Core.cancelStroke()
        assertEquals(before, Core.info())
        assertContentEquals(source, preview())
        assertFalse(Core.endStroke())
        drag()
        assertContentEquals(result, preview())
        assertTrue(Core.endStroke())
        val after = Core.info()
        assertEquals(before.undoCount + 1, after.undoCount)
        assertContentEquals(result, pixels())
        assertTrue(Core.undo())
        assertContentEquals(source, pixels())
        assertTrue(Core.redo())
        assertEquals(after, Core.info())
        assertContentEquals(result, pixels())
    }

    @Test fun selectionClipsTheTrailAndAlphaLockProtectsEmptyAndTranslucentPixels() {
        open()
        assertTrue(Core.setSelection(40, 18, 32, 4))
        val selected = Core.info().selection
        drag()
        assertTrue(Core.endStroke())
        val clipped = pixels()
        assertTrue(transferred(clipped) > 0)
        assertTrue(clipped.indices.all { i ->
            (i % width in 40..71 && i / width in 18..21) || clipped[i] == source[i]
        })
        assertEquals(selected, Core.info().selection)

        val data = IntArray(size) { i ->
            when (i % width) {
                in 0..63 -> red
                in 64..69 -> 0x600000ff
                else -> 0
            }
        }
        open(data, ink.copy(alphaLocked = true))
        drag()
        assertTrue(Core.endStroke())
        val locked = pixels()
        assertTrue(transferred(locked) > 0)
        assertTrue(locked.indices.all { locked[it] ushr 24 == data[it] ushr 24 })
        assertTrue(locked.indices.all { it % width < 70 || locked[it] == 0 })
    }

    @Test fun mirroredBranchesPickUpDifferentColorsAndKeepTheirOwnTrailsAcrossBatches() {
        val data = IntArray(size) { i ->
            when (i % width) {
                in 0..63 -> red
                in 192..255 -> blue
                else -> 0
            }
        }
        val points = floatArrayOf(54.5f, 18.5f, .8f, 64.5f, 19.5f, 1f, 74.5f, 22f, .6f, 88f, 24f, 1f)
        fun draw(split: Boolean): IntArray {
            open(data)
            assertTrue(Core.beginSymmetricStroke(44.5f, 19.5f, 1f, green, 24f, Core.SMUDGE, mirror))
            if (split) {
                for (i in points.indices step 3) assertTrue(Core.moveStroke(points.copyOfRange(i, i + 3), 1))
            } else {
                assertTrue(Core.moveStroke(points, points.size / 3))
            }
            assertTrue(Core.endStroke())
            return pixels()
        }
        val moved = draw(false)
        assertContentEquals(moved, draw(true))
        val trail = moved.indices.filter { data[it] == 0 && moved[it] ushr 24 > 0 }
        assertTrue(trail.any { it % width < 128 })
        assertTrue(trail.any { it % width >= 128 })
        for (i in trail) {
            val expected = if (i % width < 128) red else blue
            assertEquals(expected and 0xffffff, moved[i] and 0xffffff)
        }
        assertTrue(Core.undo())
        assertContentEquals(data, pixels())
    }

    @Test fun scratchpadSmearsTheExistingDabAndKeepsItsOwnUndo() {
        open()
        val bytes = ByteArray(size * 4)
        val points = floatArrayOf(44.5f, 19.5f, 1f, 88.5f, 19.5f, 1f)
        fun trial(action: Int, count: Int, brush: Int = Core.SMUDGE) = Core.processScratchpad(
            action, width, height, points, count, brush, if (brush == Core.ROUND) red else green,
            32f, 1f, 0f, .1f, 0, 1f, 1f, bytes,
        )
        assertEquals(2, trial(Core.SCRATCH_BEGIN, 1, Core.ROUND))
        assertEquals(1, trial(Core.SCRATCH_END, 0))
        val initial = bytes.copyOf()
        assertTrue((64..91).all { initial[(19 * width + it) * 4 + 3].toInt() == 0 })
        assertTrue(trial(Core.SCRATCH_BEGIN, 2) >= 0)
        val dragged = bytes.copyOf()
        assertTrue((64..91).any { dragged[(19 * width + it) * 4 + 3].toInt() != 0 })
        assertTrue((0 until size).all { dragged[it * 4 + 1].toInt() == 0 })
        assertEquals(1, trial(Core.SCRATCH_END, 0))
        assertContentEquals(dragged, bytes)
        assertEquals(1, trial(Core.SCRATCH_UNDO, 0))
        assertContentEquals(initial, bytes)
        assertEquals(0, trial(Core.SCRATCH_UNDO, 0))
        assertContentEquals(source, pixels())
        assertFalse(Core.info().canUndo)
    }

    @Test fun lockedLayersSurfacesAndInvalidBatchesCannotLeavePartialEdits() {
        open(layer = ink.copy(locked = true))
        assertFalse(Core.beginStroke(44.5f, 19.5f, 1f, green, 24f, Core.SMUDGE))
        assertFalse(Core.beginSymmetricStroke(44.5f, 19.5f, 1f, green, 24f, Core.SMUDGE, mirror))
        assertContentEquals(source, pixels())
        open()
        val key = Core.configureRasterSurface(1, 1, byteArrayOf(-1), 1f, 0, 0, null, 1f, .2f, 0f, 0)
        assertTrue(key > 0)
        assertFalse(Core.beginStroke(44.5f, 19.5f, 1f, green, 24f, Core.SMUDGE, surface = key))
        assertFalse(Core.beginSymmetricStroke(44.5f, 19.5f, 1f, green, 24f, Core.SMUDGE, mirror, key))
        val before = Core.info()
        assertTrue(Core.beginStroke(44.5f, 19.5f, 1f, green, 24f, Core.SMUDGE))
        assertFalse(Core.moveStroke(floatArrayOf(83.5f, 19.5f, 1f, Float.NaN, 19.5f, 1f), 2))
        assertContentEquals(source, preview())
        assertTrue(Core.endStroke())
        assertEquals(before, Core.info())
    }
}
