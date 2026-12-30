// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.model.TypographyConfig
import java.util.concurrent.CancellationException
import kotlin.test.*

class DesktopTimelineRendererTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val black = 0xff000000.toInt()
    private val ink = LayerInfo(0, "Ink", true, 255)
    private val pair = intArrayOf(red, blue)
    private val blank = IntArray(2)

    @AfterTest fun close() = Core.closeDocument()

    private fun session(block: () -> Unit) =
        Core.withTimelineRenderer(2, 1, listOf(ink), arrayOf(pair), 0, arrayOfNulls(1), block)

    private fun frame(
        width: Int = 2,
        height: Int = 1,
        indices: IntArray = intArrayOf(),
        updates: Array<IntArray> = emptyArray(),
    ) = IntArray(width * height).also { assertTrue(Core.renderTimelineFrame(indices, updates, it, width, height)) }

    @Test fun cancellationReleasesTheSessionAndPreservesEditorHistoryAndSavedSelection() {
        assertTrue(Core.newDocument(8, 6, 0))
        assertTrue(Core.fill(0, 0, blue))
        assertTrue(Core.setSelection(2, 1, 4, 3))
        assertTrue(Core.saveSelection("keep", "Keep", Core.info().layers.single().id))
        val mask = assertNotNull(Core.storedSelectionMask("keep"))
        assertTrue(Core.addLayer("Redo me"))
        assertTrue(Core.undo())
        val before = Core.info()
        assertTrue(before.redoCount > 0)
        assertFailsWith<CancellationException> {
            session {
                assertFalse(session { fail("Nested session entered") })
                var result: Boolean? = null
                val other = Thread {
                    result = Core.renderTimelineFrame(intArrayOf(), emptyArray(), IntArray(2), 2, 1)
                }
                other.start()
                other.join()
                assertEquals(false, result)
                assertContentEquals(pair, frame())
                assertContentEquals(blank, frame(indices = intArrayOf(0), updates = arrayOf(blank)))
                assertEquals(before, Core.info())
                throw CancellationException("Preview dismissed")
            }
        }
        assertFalse(Core.renderTimelineFrame(intArrayOf(), emptyArray(), IntArray(2), 2, 1))
        assertTrue(session {
            repeat(64) {
                val plane = if (it % 2 == 0) pair else blank
                assertContentEquals(plane, frame(indices = intArrayOf(0), updates = arrayOf(plane)))
            }
        })
        assertEquals(before, Core.info())
        assertContentEquals(mask, Core.storedSelectionMask("keep"))
        assertEquals(blue, Core.pick(2, 2))
        assertTrue(Core.redo())
        assertEquals("Redo me", Core.info().layers.last().name)
    }

    @Test fun renderingDoesNotUseOrInvalidateTheEditorsSoloAndOnionSkinViews() {
        val layers = listOf(ink, ink)
        val planes = arrayOf(pair, blank)
        assertTrue(Core.replaceDocument(2, 1, layers, planes, 1))
        val rects = IntArray(32)
        fun tile() = ByteArray(8).also { assertTrue(Core.renderTile(it, 0, 0, 2, 1)) }
        fun checkView(mode: Int, tint: Int, ghosts: IntArray) {
            assertEquals(1, Core.beginFrameTiles(rects, false, 1, mode, tint, ghosts))
            val before = tile()
            assertTrue(Core.withTimelineRenderer(2, 1, layers, planes, 1, arrayOfNulls(2)) {
                assertContentEquals(pair, frame())
                assertContentEquals(blank, frame(indices = intArrayOf(0), updates = arrayOf(blank)))
            })
            assertContentEquals(before, tile())
            assertEquals(0, Core.beginFrameTiles(rects, false, 1, mode, tint, ghosts))
        }
        checkView(-1, 100, intArrayOf(0, blue))
        checkView(-2, 0, intArrayOf())
        assertContentEquals(pair, IntArray(2).also { assertTrue(Core.render(it)) })
    }

    @Test fun compositesMaskedPassThroughAndHiddenCloneSourceAcrossFilterBands() {
        val width = 131
        val height = 139
        val size = width * height
        val layers = listOf(
            ink.copy(isBackground = true),
            ink.copy(visible = false),
            ink.copy(node = LayerNode(LayerKind.Clone, depth = 1, argument = 1)),
            ink.copy(blendMode = "multiply", node = LayerNode(depth = 1, maskEnabled = true)),
            ink.copy(node = LayerNode(LayerKind.Adjustment, depth = 1, argument = LayerAdjustment.Gaussian.encode())),
            ink.copy(node = LayerNode(LayerKind.Group, passThrough = true)),
            ink.copy(visible = false),
        )
        val masks = arrayOfNulls<IntArray>(layers.size)
        masks[3] = IntArray(size) { if (it % width > 65) -1 else black }
        val planes = arrayOf(
            IntArray(size) { -1 }, IntArray(size), intArrayOf(), IntArray(size), intArrayOf(), intArrayOf(),
            IntArray(size) { black },
        )
        val changed = planes.copyOf()
        changed[1] = IntArray(size) { if (it / width < 67) blue else red }
        changed[3] = IntArray(size) { red }
        assertTrue(Core.replaceDocument(width, height, layers, changed, 3, masks))
        val expected = IntArray(size).also { assertTrue(Core.render(it)) }
        assertEquals(blue, expected.first())
        assertEquals(red, expected.last())
        assertTrue(Core.newDocument(2, 1, 0))
        val before = Core.info()
        assertTrue(Core.withTimelineRenderer(width, height, layers, planes, 3, masks) {
            assertContentEquals(planes[0], frame(width, height))
            val updates = arrayOf(changed[3], changed[1])
            assertContentEquals(expected, frame(width, height, intArrayOf(3, 1), updates))
            assertContentEquals(expected, frame(width, height))
            assertContentEquals(planes[0], frame(width, height, intArrayOf(1, 3), arrayOf(planes[1], planes[3])))
        })
        assertEquals(before, Core.info())
    }

    @Test fun fractionalReductionPreservesStraightAlphaAndDiscardsTransparentRgb() {
        val pixels = intArrayOf(0x4000ff00, blue, 0, 0x00ffffff, 0x7fff0000, red, 0, 0, blue)
        assertTrue(Core.replaceDocument(3, 3, listOf(ink), arrayOf(pixels), 0))
        val expected = IntArray(4).also { assertTrue(Core.renderAnimationFrame(0, -1, it, 2, 2)) }
        Core.closeDocument()
        assertTrue(Core.withTimelineRenderer(3, 3, listOf(ink), arrayOf(pixels), 0, arrayOfNulls(1)) {
            assertContentEquals(expected, frame(2, 2))
            assertContentEquals(pixels.copyOf().also { it[3] = 0 }, frame(3, 3))
            assertContentEquals(IntArray(4), frame(2, 2, intArrayOf(0), arrayOf(IntArray(9))))
        })
    }

    @Test fun badImportsAndFailedBatchesNeverEnterTheCallbackOrReplaceEarlierPlanes() {
        val invalid = ink.copy(node = LayerNode(LayerKind.Clone, argument = 0))
        assertFalse(Core.withTimelineRenderer(2, 1, listOf(invalid), arrayOf(intArrayOf()), 0, arrayOfNulls(1)) {
            fail("Invalid clone accepted")
        })
        assertFalse(Core.withTimelineRenderer(2, 1, listOf(ink), arrayOf(IntArray(1)), 0, arrayOfNulls(1)) {
            fail("Incomplete plane accepted")
        })
        val layers = listOf(
            ink.copy(isBackground = true), ink, ink,
            ink.copy(node = LayerNode(LayerKind.Group)),
            ink.copy(node = LayerNode(LayerKind.Clone, argument = 2)),
            ink.copy(node = LayerNode(textItems = listOf(TypographyConfig(text = "A")))),
        )
        val planes = arrayOf(blank, pair, blank, intArrayOf(), intArrayOf(), blank)
        assertTrue(Core.withTimelineRenderer(2, 1, layers, planes, 1, arrayOfNulls(layers.size)) {
            val out = IntArray(2) { black }
            for (bad in listOf(-1, 0, 1, 3, 4, 5, 6)) {
                assertFalse(Core.renderTimelineFrame(intArrayOf(1, bad), arrayOf(blank, pair), out, 2, 1))
            }
            assertFalse(Core.renderTimelineFrame(intArrayOf(1, 2), arrayOf(blank, IntArray(1)), out, 2, 1))
            assertFalse(Core.renderTimelineFrame(intArrayOf(1), emptyArray(), out, 2, 1))
            assertFalse(Core.renderTimelineFrame(intArrayOf(1), arrayOf(blank), IntArray(1), 2, 1))
            assertFalse(Core.renderTimelineFrame(intArrayOf(1), arrayOf(blank), IntArray(3), 3, 1))
            assertFalse(Core.renderTimelineFrame(intArrayOf(), emptyArray(), out, Int.MAX_VALUE, 2))
            assertContentEquals(intArrayOf(black, black), out)
            assertContentEquals(pair, frame())
        })
    }
}
