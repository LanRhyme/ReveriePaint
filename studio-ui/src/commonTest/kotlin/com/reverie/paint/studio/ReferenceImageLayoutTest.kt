// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.CanvasViewportTransform
import kotlin.test.*

class ReferenceImageLayoutTest {
    private val identity = CanvasViewportTransform(1f, 0f, 0f, 0f)

    @Test fun emptyAndSingleImageKeepTheirNativeExtents() {
        val empty = referenceImageLayout(emptyList())
        assertEquals(Size.Zero, empty.size)
        assertNull(empty.sample<Int>(Offset.Zero, Size(100f, 100f), identity, false) { _, _, _ -> fail() })
        val single = referenceImageLayout(listOf(IntSize(15, 9)))
        assertEquals(Size(15f, 9f), single.size)
        assertEquals(listOf(Rect(-7.5f, -4.5f, 7.5f, 4.5f)), single.bounds)
        assertEquals(7 to 4, single.sample(Offset(50f, 50f), Size(100f, 100f), identity, false) { _, x, y -> x to y })
    }

    @Test fun preservesAspectRatiosAndCentersTheLastRow() {
        val layout = referenceImageLayout(listOf(IntSize(10, 10), IntSize(20, 20), IntSize(5, 10)))
        assertEquals(Size(1216f, 1216f), layout.size)
        assertEquals(
            listOf(
                Rect(-608f, -608f, -8f, -8f), Rect(8f, -608f, 608f, -8f), Rect(-150f, 8f, 150f, 608f),
            ),
            layout.bounds,
        )
    }

    @Test fun samplesOriginalPixelsAfterRotationMirrorAndPanWithoutPickingInGaps() {
        val layout = referenceImageLayout(listOf(IntSize(4, 8), IntSize(10, 20)))
        val view = CanvasViewportTransform(2f, 90f, 11f, -23f)
        val panel = Size(616f, 616f)
        fun sample(x: Float, y: Float): Triple<Int, Int, Int>? {
            val point = Offset(319f - y * 1.84f, 285f - x * 1.84f)
            return layout.sample(point, panel, view, true) { i, col, row -> Triple(i, col, row) }
        }
        assertEquals(Triple(0, 3, 3), sample(-75f, -20f))
        assertEquals(Triple(1, 2, 11), sample(77f, 50f))
        assertNull(sample(0f, 0f))
        assertNull(sample(307f, 301f))
    }
}
