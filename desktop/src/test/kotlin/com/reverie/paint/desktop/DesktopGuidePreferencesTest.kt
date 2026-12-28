// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.FISHEYE_SNAP_CENTER_RAY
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

    @Test fun perspectiveParametersAndOffCanvasPointsSurviveBackup() {
        val space = DrawingGuideConfig(
            mode = GuideMode.PERSPECTIVE, perspective3d = true,
            perspectivePitchDeg = 85f, perspectiveYawDeg = -180f, perspectiveRollDeg = 90f,
            perspectiveGridDensity = 24, perspectiveFovDeg = 110f, perspectiveShowGround = false,
            perspectiveShowCube = false,
        )
        val fish = space.copy(
            perspective3d = false, perspectiveFisheye = true, assistedDrawing = true,
            fisheyeCenterX = .02f, fisheyeCenterY = .98f, fisheyeRadius = 1.5f,
            fisheyeHorizontalCount = 5, fisheyeVerticalCount = 25, fisheyeRayCount = 48,
            fisheyeSnapTarget = FISHEYE_SNAP_CENTER_RAY,
        )
        val outside = listOf(Point2D(-2f, .1f), Point2D(3.5f, .1f), Point2D(.4f, -1f))
        val values = Properties()
        for (config in listOf(space, fish, space.copy(mode = GuideMode.GRID_2D, assistedDrawing = true))) {
            val settings = StudioGuides(config, vanishingPoints = outside)
            values.storeGuides(settings)
            assertEquals(settings, values.restoreGuides())
        }
        values.storeGuides(StudioGuides(space))
        assertEquals(StudioGuides(space), values.restoreGuides())
        values.setProperty("guide_assist", "true")
        values.setProperty("guide_pitch", "NaN")
        values.setProperty("guide_vanishing_points", "Infinity,0.1;0.4,NaN")
        val restored = values.restoreGuides()
        assertFalse(restored.config.assistedDrawing)
        assertEquals(-20f, restored.config.perspectivePitchDeg)
        assertTrue(restored.vanishingPoints.isEmpty())
    }
}
