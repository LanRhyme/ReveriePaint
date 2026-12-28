// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class DesktopMeshTransformTest {
    private val width = 104
    private val height = 54
    private val size = width * height
    private val ink = LayerInfo(1, "Ink", true, 255)
    private val single = intArrayOf(0)
    private val box = intArrayOf(3, 4, 42, 42)
    private val source = IntArray(size) { i ->
        val x = i % width
        val y = i / width
        if (x in 3..44 && y in 4..45) {
            0xff000000.toInt() or (x shl 16) or (y shl 8) or (((x xor y) and 1) * 255)
        } else 0
    }

    @AfterTest fun close() = Core.closeDocument()

    private fun open() {
        assertTrue(Core.replaceDocument(width, height, listOf(ink), arrayOf(source), 0))
        assertContentEquals(box, Core.transformBounds(single))
    }

    private fun index(x: Int, y: Int) = y * width + x
    private fun pixels(layer: Int = 0) = IntArray(size).also { assertTrue(Core.readLayer(layer, it)) }
    private fun frame() = ByteArray(size * 4).also { assertTrue(Core.renderFrame(it)) }

    private fun grid(dx: Float = 0f, dy: Float = 0f) = FloatArray(32) { k ->
        val point = k / 2
        if (k % 2 == 0) 3f + 14f * (point % 4) + dx else 4f + 14f * (point / 4) + dy
    }

    // Move just the interior control at (17,18) relative to the translated grid.
    private fun warped(dx: Float = 50f) = grid(dx).also {
        it[10] += 4f
        it[11] += 2f
    }

    // A mesh supplies absolute document coordinates even with non-neutral affine parameters.
    private fun preview(
        mesh: FloatArray, nearest: Boolean = true, targets: IntArray = single, mode: Int = 0, quad: FloatArray? = null,
    ) = Core.renderLayersTransform(width, height, targets, box, 2f, 1f, .5f, 2f, 30f, nearest, mode, quad, mesh)

    private fun commit(
        mesh: FloatArray, nearest: Boolean = true, targets: IntArray = single, mode: Int = 0, quad: FloatArray? = null,
    ) = Core.applyLayersTransform(targets, box, 2f, 1f, .5f, 2f, 30f, nearest, mode, quad, mesh)

    @Test fun interiorControlBendsTheImageBetweenHandlesWithoutMovingTheFarHandle() {
        open()
        val before = Core.info()
        val projected = assertNotNull(preview(warped()))
        assertFalse(projected.contentEquals(assertNotNull(preview(grid(50f)))))
        assertContentEquals(source, pixels())
        assertEquals(before, Core.info())
        assertTrue(commit(warped()))
        assertContentEquals(projected, frame())
        val result = pixels()
        // Android's rigid MLS maps these pixel centers back near (16.7,17.6), (14.3,21.5) and (31.5,32.5).
        assertEquals(source[index(16, 17)], result[index(70, 19)])
        assertEquals(source[index(14, 21)], result[index(66, 22)])
        assertEquals(source[index(31, 32)], result[index(81, 32)])
        assertTrue(result.indices.all { it % width >= 50 || result[it] == 0 })
        assertNull(Core.info().selection)
    }

    @Test fun smoothSamplingInterpolatesTheCheckerboardAndClipsAtTheLeftEdge() {
        open()
        val mesh = warped(-8f)
        val projected = assertNotNull(preview(mesh, nearest = false))
        assertFalse(projected.contentEquals(assertNotNull(preview(mesh))))
        assertTrue(commit(mesh, nearest = false))
        assertContentEquals(projected, frame())
        val result = pixels()
        assertEquals(255, result[index(0, 18)] ushr 24)
        assertEquals(0, result[index(44, 18)])
        assertTrue(result.any { it ushr 24 == 255 && (it and 255) in 1..254 })
        assertTrue(Core.undo())
        assertContentEquals(source, pixels())
    }

    @Test fun softCoverageHolesAndEmptyMarginsFollowTheSameMeshAcrossLayersAndCutClearsSelection() {
        val red = 0xffff0000.toInt()
        val blue = 0xff0000ff.toInt()
        val lower = IntArray(size) { if (source[it] != 0 && it % width < 24) red else 0 }
        val upper = IntArray(size) { if (source[it] != 0 && it % width >= 24) blue else 0 }
        val blank = IntArray(size)
        val mask = ByteArray(size) { i ->
            when {
                source[i] != 0 -> -1
                i % width in 2..46 && i / width in 3..46 -> 17
                else -> 0
            }
        }
        mask[index(16, 17)] = -128
        mask[index(31, 32)] = 64
        mask[index(37, 7)] = 0
        val targets = intArrayOf(2, 1, 0)
        for (mode in listOf(0, 1)) {
            assertTrue(Core.replaceDocument(
                width, height, listOf(ink, ink, ink), arrayOf(lower, upper, blank), 0,
                selections = listOf(StoredSelectionInfo("soft", "Soft")), selectionMasks = arrayOf(mask),
            ))
            assertTrue(Core.loadSelection("soft", 0))
            assertContentEquals(box, Core.transformBounds(targets, mode))
            val before = Core.info()
            val projected = assertNotNull(preview(warped(), targets = targets, mode = mode))
            assertEquals(before, Core.info())
            assertTrue(commit(warped(), targets = targets, mode = mode))
            val after = Core.info()
            assertEquals(before.undoCount + 1, after.undoCount)
            assertContentEquals(projected, frame())
            assertContentEquals(blank, pixels(2))
            val a = pixels(0)
            val b = pixels(1)
            assertEquals(0x7fff0000, a[index(16, 17)])
            assertEquals(0x80ff0000.toInt(), a[index(70, 19)])
            assertEquals(0xbf0000ff.toInt(), b[index(31, 32)])
            assertEquals(0x400000ff, b[index(81, 32)])
            assertEquals(blue, b[index(37, 7)])
            assertEquals(0, b[index(87, 7)])
            assertTrue(Core.undo())
            assertEquals(before.copy(redoCount = 1), Core.info())
            assertContentEquals(lower, pixels(0))
            assertContentEquals(upper, pixels(1))
            assertTrue(Core.redo())
            assertEquals(after, Core.info())
            assertContentEquals(projected, frame())
            if (mode == 0) {
                assertTrue(Core.saveSelection("mapped", "Mapped"))
                val mapped = assertNotNull(Core.storedSelectionMask("mapped"))
                assertEquals(128, mapped[index(70, 19)].toInt() and 255)
                assertEquals(64, mapped[index(81, 32)].toInt())
                assertEquals(0, mapped[index(87, 7)].toInt())
                assertEquals(17, mapped[index(96, 16)].toInt())
                assertEquals(0, mapped[index(16, 17)].toInt())
            } else {
                assertNull(after.selection)
            }
            assertContentEquals(mask, Core.storedSelectionMask("soft"))
        }
    }

    @Test fun integralTranslationMatchesAffineAndIdentityKeepsRedo() {
        open()
        assertTrue(Core.setSelection(3, 4, 42, 42))
        assertTrue(Core.applyLayersTransform(single, box, 2f, -1f, 1f, 1f, 0f, false))
        val expected = pixels()
        val selection = Core.info().selection
        assertTrue(Core.undo())
        val before = Core.info()
        assertContentEquals(frame(), preview(grid(), nearest = false))
        assertTrue(commit(grid(), nearest = false))
        assertEquals(before, Core.info())
        assertContentEquals(source, pixels())
        val moved = grid(2f, -1f)
        val projected = assertNotNull(preview(moved, nearest = false))
        assertTrue(commit(moved, nearest = false))
        assertContentEquals(expected, pixels())
        assertContentEquals(projected, frame())
        assertEquals(selection, Core.info().selection)
    }

    @Test fun malformedMeshesConflictingOptionsOffscreenResultsAndStaleBoundsPreserveDocument() {
        open()
        assertTrue(Core.setSelection(3, 4, 42, 42))
        val before = Core.info()
        for (bad in listOf(
            floatArrayOf(), grid().copyOf(31), grid().copyOf(33), FloatArray(32),
            FloatArray(32) { (it / 2).toFloat() },
            warped().also { it[10] = Float.NaN },
            warped().also { it[31] = Float.POSITIVE_INFINITY },
            warped().also { it[4] = 1048577f },
        )) {
            assertNull(preview(bad), bad.contentToString())
            assertFalse(commit(bad), bad.contentToString())
        }
        val quad = floatArrayOf(3f, 4f, 45f, 4f, 45f, 46f, 3f, 46f)
        assertNull(preview(warped(), quad = quad))
        assertFalse(commit(warped(), quad = quad))
        assertNull(preview(warped(), mode = 2))
        assertFalse(commit(warped(), mode = 2))
        assertFalse(commit(warped(110f)))
        assertEquals(before, Core.info())
        assertContentEquals(source, pixels())
        assertNotNull(preview(warped()))
        assertTrue(Core.setSelection(4, 4, 41, 42))
        val changed = Core.info()
        assertFalse(commit(warped()))
        assertEquals(changed, Core.info())
        assertContentEquals(source, pixels())
    }
}
