// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.Point2D
import com.reverie.paint.studio.StudioGuides
import java.util.Properties
import kotlin.test.*

class DesktopGuidePreferencesTest {
    @Test fun linesAndSnappingAreIndependentAcrossRestarts() {
        assertFalse(Properties().restoreGuides().config.assistedDrawing)
        val settings = StudioGuides(
            config = DrawingGuideConfig(
                mode = GuideMode.PERSPECTIVE, assistedDrawing = true, gridOffsetX = 0f, gridOffsetY = 1f,
                perspectiveRayCount = 96,
            ),
            linesVisible = false, vanishingPoints = listOf(Point2D(.1f, .38f), Point2D(.9f, .38f)),
        )
        val values = Properties()
        values.storeGuides(settings)
        assertEquals(settings, values.restoreGuides())
        values.remove("guide_vanishing_points")
        assertEquals(listOf(Point2D(0f, 160f)), values.restoreGuides().resolve(100, 160).perspectiveVanishingPoints)
    }
}
