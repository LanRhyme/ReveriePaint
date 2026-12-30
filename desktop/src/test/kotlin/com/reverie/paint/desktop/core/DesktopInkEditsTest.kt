// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.DesktopVectorStroke
import com.reverie.paint.desktop.core.DesktopInkEdits.Result
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.ink.InkCodec
import com.reverie.paint.document.ink.InkDrawing
import com.reverie.paint.document.ink.InkPatch
import com.reverie.paint.document.ink.InkPoint
import com.reverie.paint.document.ink.InkStroke
import com.reverie.paint.studio.StudioVectorInkMode
import kotlin.test.*

class DesktopInkEditsTest {
    private val w = 96
    private val h = 64
    private val current get() = Core.info().active
    private val id get() = Core.info().layers[current].id
    private fun ink(index: Int = current) = assertNotNull(Core.readVectorInk(index))
    private fun pixels(index: Int = current) = IntArray(w * h).also { assertTrue(Core.readLayer(index, it)) }

    @BeforeTest fun draw() {
        assertTrue(Core.newDocument(w, h))
        assertTrue(Core.editNode(current, NodeAction.AddVector, name = "Outline"))
        val line = DesktopVectorStroke(id, -65536, 9f, 4.5f, StudioVectorInkMode.Draw, false)
        assertTrue(line.start(10f, 14f, 1f))
        assertTrue(Core.setBrushFlow(1f))
        assertTrue(Core.beginStroke(10f, 14f, 1f, -65536, 9f, Core.ROUND))
        assertTrue(line.move(floatArrayOf(74f, 14f, 1f, 74f, 47f, 1f), 2, intArrayOf(12, 27)))
        assertTrue(line.finish())
    }

    @AfterTest fun close() = Core.closeDocument()

    @Test fun copyKeepsSourceAndCutReplacesItInTheSameUndoStepAsInsertion() {
        val row = current
        val original = ink()
        val before = pixels()
        val host = id
        for (cut in listOf(false, true)) {
            assertTrue(Core.setSelection(23, 5, 19, 22))
            val state = Core.info()
            assertEquals(Result.Applied, DesktopInkEdits.selection(host, "Piece", cut))
            val next = Core.info()
            assertEquals(state.undoCount + 1, next.undoCount)
            assertNull(next.selection)
            assertEquals(row + 1, current)
            assertTrue(next.layers[current].node.vector)
            assertEquals(host, next.layers[row].id)
            assertNotEquals(id, host)
            assertEquals("Piece", next.layers[current].name)
            val picked = pixels()
            val rest = pixels(row)
            assertNotEquals(0, picked[14 * w + 30])
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                val selected = x in 23..41 && y in 5..26
                assertEquals(if (selected) before[i] else 0, picked[i])
                assertEquals(if (cut && selected) 0 else before[i], rest[i])
            }
            if (!cut) assertContentEquals(original, ink(row))
            assertContentEquals(picked, DesktopInkRenderer(w, h).render(InkCodec.decode(ink())))
            assertContentEquals(rest, DesktopInkRenderer(w, h).render(InkCodec.decode(ink(row))))
            assertTrue(Core.undo())
            assertEquals(state.layers.size, Core.info().layers.size)
            assertEquals(host, id)
            assertContentEquals(original, ink())
            assertContentEquals(before, pixels())
            assertTrue(Core.redo())
            assertContentEquals(picked, pixels())
            assertContentEquals(rest, pixels(row))
            assertTrue(Core.undo())
        }
    }

    @Test fun selectionClearKeepsHiddenEditablePartsAndWholeClearCanBeUndone() {
        val original = ink()
        val before = pixels()
        assertTrue(Core.setSelection(25, 3, 15, 21))
        val selected = Core.info().selection
        assertEquals(Result.Rejected, DesktopInkEdits.flip(id, horizontal = true))
        assertEquals(Result.Applied, DesktopInkEdits.clear(id))
        assertEquals(selected, Core.info().selection)
        assertEquals(0, pixels()[14 * w + 31])
        assertEquals(before[14 * w + 22], pixels()[14 * w + 22])
        assertEquals(before[14 * w + 43], pixels()[14 * w + 43])
        assertTrue(InkCodec.decode(ink()).strokes.size >= 2)
        assertTrue(Core.undo())
        assertContentEquals(original, ink())
        if (Core.info().selection != null) assertTrue(Core.deselect())
        assertEquals(Result.Applied, DesktopInkEdits.clear(id))
        assertTrue(InkCodec.decode(ink()).strokes.isEmpty())
        assertTrue(pixels().all { it == 0 })
        val count = Core.info().undoCount
        assertEquals(Result.Empty, DesktopInkEdits.clear(id))
        assertEquals(count, Core.info().undoCount)
        assertTrue(Core.undo())
        assertContentEquals(original, ink())
        assertContentEquals(before, pixels())
    }

    @Test fun layerFlipUsesInkBoundsAndPreservesPressureAndPatches() {
        val original = ink()
        val before = pixels()
        for (horizontal in listOf(true, false)) {
            assertEquals(Result.Applied, DesktopInkEdits.flip(id, horizontal))
            val after = pixels()
            assertFalse(before.contentEquals(after))
            assertContentEquals(after, DesktopInkRenderer(w, h).render(InkCodec.decode(ink())))
            val valid = before.indices.filter { before[it] ushr 24 != 0 }
            val xs = valid.map { it % w }
            val ys = valid.map { it / w }
            val axisX = xs.min() + xs.max()
            val axisY = ys.min() + ys.max()
            for (i in valid) {
                val x = if (horizontal) axisX - i % w else i % w
                val y = if (horizontal) i / w else axisY - i / w
                assertEquals(before[i], after[y * w + x])
            }
            assertEquals(Result.Applied, DesktopInkEdits.flip(id, horizontal))
            assertContentEquals(before, pixels())
            assertEquals(InkCodec.decode(original).strokes, InkCodec.decode(ink()).strokes)
        }
    }

    @Test fun layerFlipRevealsPreviouslyOffCanvasImpressionsOnEveryEdge() {
        val renderer = DesktopInkRenderer(w, h)
        for (horizontal in listOf(false, true)) for (reverse in listOf(false, true)) {
            val length = if (horizontal) w else h
            fun mark(offset: Int): InkStroke {
                val position = if (reverse) length - 1 - offset else offset
                val x = if (horizontal) position else 2
                val y = if (horizontal) 2 else position
                return InkStroke(-1, listOf(InkPoint(x + .5f, y + .5f, 1f)),
                    listOf(InkPatch.fromArgb(x, y, 1, 1, intArrayOf(-1))))
            }
            val input = InkDrawing(listOf(mark(3), mark(-3)))
            val plane = renderer.render(input)
            assertEquals(1, plane.count { it == -1 })
            assertTrue(Core.replaceVectorDrawing(Core.info().revision, id, plane, input))
            assertEquals(Result.Applied, DesktopInkEdits.flip(id, horizontal))
            val after = pixels()
            assertEquals(2, after.count { it == -1 })
            assertContentEquals(renderer.render(InkCodec.decode(ink())), after)
            assertTrue(Core.undo())
            assertContentEquals(plane, pixels())
        }
    }

    @Test fun lowCoverageStrokesMatchPreviewAndDoNotDarkenOutsideALaterSelection() {
        assertTrue(Core.newDocument(w, h))
        val lower = current
        assertTrue(Core.fill(0, 0, 0x06000000))
        assertTrue(Core.editNode(lower, NodeAction.AddVector, name = "Pale"))
        assertTrue(Core.selectFromLayer(lower))
        val color = 0x40ff0000
        val preview = IntArray(w * h)
        val committed = IntArray(w * h)
        repeat(24) {
            val line = DesktopVectorStroke(id, color, 10f, 5f, StudioVectorInkMode.Draw, false)
            assertTrue(line.start(5f, 12f, 1f))
            assertTrue(Core.beginStroke(5f, 12f, 1f, color, 10f, Core.ROUND))
            assertTrue(line.move(floatArrayOf(58f, 12f, 1f), 1, intArrayOf(10)))
            assertTrue(Core.render(preview))
            assertTrue(line.finish())
            assertTrue(Core.render(committed))
            assertContentEquals(preview, committed)
        }
        val stored = pixels()
        assertContentEquals(stored, DesktopInkRenderer(w, h).render(InkCodec.decode(ink())))
        assertTrue(Core.deselect())
        assertTrue(Core.setSelection(10, 6, 7, 12))
        assertEquals(Result.Applied, DesktopInkEdits.clear(id))
        val after = pixels()
        assertEquals(0, after[12 * w + 13])
        assertNotEquals(0, stored[12 * w + 47])
        for (y in 0 until h) for (x in 0 until w) {
            if (x !in 10..16 || y !in 6..17) assertEquals(stored[y * w + x], after[y * w + x])
        }
    }

    @Test fun insertingSelectedInkIntoAClipChainNeverRebindsTheUpperPaintToThePiece() {
        val row = current
        val host = id
        val color = 0xff334466.toInt()
        assertTrue(Core.addLayer("Shading"))
        assertTrue(Core.fill(0, 0, color))
        assertTrue(Core.editNode(current, NodeAction.SetAlpha, LayerAlpha.Clip.code))
        assertTrue(Core.selectLayer(row))
        for (cut in listOf(false, true)) {
            assertTrue(Core.setSelection(20, 4, 10, 18))
            assertEquals(color, Core.pick(50, 14))
            assertEquals(Result.Applied, DesktopInkEdits.selection(host, "Extract", cut))
            assertEquals(LayerAlpha.Clip, Core.info().layers[current].node.alpha)
            assertEquals(color, Core.pick(50, 14))
            assertTrue(Core.undo())
            assertEquals(color, Core.pick(50, 14))
        }
    }

    @Test fun staleMaskCorruptPlaneAndWrongLayerDoNotAddOrDetachAnything() {
        val original = ink()
        val before = pixels()
        val host = id
        assertTrue(Core.setSelection(24, 3, 8, 26))
        val revision = Core.info().revision
        val oldSelection = Core.selectionRevision()
        val payload = DesktopInkLayers(1).apply { accept(0, original, true) }
        assertTrue(Core.setSelection(34, 3, 8, 26))
        val selection = Core.selectionRevision()
        val marked = Core.info()
        fun attempt(seq: Long, rev: Long, layerId: Long, data: IntArray) = Core.pasteVectorSelection(
            rev, seq, layerId, "Snippet", arrayOf(data), payload,
        )
        assertFalse(attempt(oldSelection, revision, host, before))
        assertFalse(attempt(selection, revision - 1, host, before))
        assertFalse(attempt(selection, revision, host + 1, before))
        assertFalse(attempt(selection, revision, host, IntArray(1)))
        assertEquals(Result.Rejected, DesktopInkEdits.selection(host + 1, "Snippet", true))
        assertEquals(marked, Core.info())
        assertContentEquals(original, ink())
        assertContentEquals(before, pixels())
        assertTrue(Core.setSelection(1, 50, 7, 6))
        assertEquals(Result.Empty, DesktopInkEdits.selection(host, "Empty", true))
        assertTrue(Core.setLayerLocked(current, true))
        assertEquals(Result.Rejected, DesktopInkEdits.clear(host))
        assertContentEquals(original, ink())
        assertContentEquals(before, pixels())
    }
}
