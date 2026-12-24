// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InfiniteExportSelectionTest {
    @Test
    fun `reversed drag includes fractional pixels on both sides of zero`() {
        val expected = InfiniteExportArea(-11, -6, 31, 15)
        assertEquals(expected, draggedExportArea(20f, -5.01f, -10.25f, 8.75f))
        assertEquals(expected, draggedExportArea(-10.25f, 8.75f, 20f, -5.01f))
    }

    @Test
    fun `drag clamps to pen limits and ignores empty or invalid rectangles`() {
        val edge = InfiniteTileWindow.LIMIT
        val beyond = (edge + 50).toFloat()
        val area = draggedExportArea(-beyond, -beyond, beyond, beyond)
        assertEquals(InfiniteExportArea(-edge, -edge, 2 * edge, 2 * edge), area)
        assertTrue(requireNotNull(area).scaled)
        assertNull(draggedExportArea(beyond, 0f, beyond + 8f, beyond))
        assertNull(draggedExportArea(0f, -beyond, 10f, -beyond))
        assertNull(draggedExportArea(0f, 1f, Float.NaN, 4f))
        assertNull(draggedExportArea(Float.NEGATIVE_INFINITY, 1f, 3f, 4f))
        assertNull(draggedExportArea(1.5f, 1.5f, 1.5f, 1.5f))
    }

    @Test
    fun `selecting a document rectangle works with rotated mirrored and offset canvases`() {
        val transform = CanvasViewTransform()
        val dockX = 92f
        val dockY = 53f
        fun docPoint(x: Float, y: Float): FloatArray {
            val out = FloatArray(2)
            transform.docToScreen(x, y, out)
            val rootX = out[0] + dockX
            val rootY = out[1] + dockY
            transform.screenToDoc(rootX - dockX, rootY - dockY, out)
            return out
        }
        for (angle in listOf(0f, 45f, 90f, -37f)) {
            for (flip in 0..3) {
                transform.update(960, 850, 24f, 9f, 1.5f, 0.5f, angle, 320, 240, 320, 240, flip and 1 != 0, flip > 1)
                val start = docPoint(-25.25f, -7.5f)
                val end = docPoint(352.25f, 279.5f)
                assertEquals(
                    InfiniteExportArea(-26, -8, 379, 288),
                    draggedExportArea(start[0], start[1], end[0], end[1]),
                )
            }
        }
    }

    @Test
    fun `editing all artwork bounds makes an independent region and rejects invalid input`() {
        val source = InfiniteExportArea(-100_000, -100_000, 200_000, 200_000, followContent = true)
        val draft = ExportRectDraft(source)
        val manual = requireNotNull(draft.area())
        assertFalse(manual.followContent)
        assertEquals(source.copy(followContent = false), manual)
        assertNull(draft.copy(x = "-").area())
        assertNull(draft.copy(y = "2147483648").area())
        assertNull(draft.copy(width = "0").area())
        assertNull(draft.copy(y = "0").area())
        assertNull(draft.copy(height = "-5").area())
        assertNull(draft.copy(height = "").area())
    }
}
