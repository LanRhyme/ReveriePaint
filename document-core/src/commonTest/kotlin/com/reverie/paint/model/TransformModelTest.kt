// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class TransformModelTest {
    @Test fun desktopPreviewFitsTheNativeBoundsEvenForVeryNarrowImages() {
        for (width in listOf(1, 15, 511, 512, 8192)) for (height in listOf(1, 12, 512, 2048)) {
            val (w, h) = TransformPreviewPolicy.previewSize(width, height, 512)
            assertTrue(w in 1..minOf(width, 512))
            assertTrue(h in 1..minOf(height, 512))
            assertEquals(minOf(512, maxOf(width, height)), maxOf(w, h))
        }
    }

    @Test fun rotatedGridAndAxisSnappingUseTheSameDocumentUnitsAsAndroid() {
        val guide = DrawingGuideConfig(
            mode = GuideMode.GRID_2D, gridRotationDeg = 45f, gridSize = 40f,
            gridOffsetX = .5f, gridOffsetY = .5f,
        )
        val hit = TransformSnap.snapTranslation(0f, 0f, 31f, 26f, 100f, 75f, 200, 150, 1f, guide)
        assertTrue(hit.snappedToGrid)
        assertEquals(28.284271f, hit.tx, .0001f)
        assertEquals(28.284271f, hit.ty, .0001f)
        assertEquals(180f, TransformSnap.snapRotationDeg(-179f))
        val centered = TransformSnap.snapTranslation(0f, 0f, -20.5f, 3f, 120f, 75f, 200, 150, 1f)
        assertEquals(-20f, centered.tx)
        assertEquals(0f, centered.ty, .0001f)
        assertTrue(centered.snappedCenterX)
    }
}
