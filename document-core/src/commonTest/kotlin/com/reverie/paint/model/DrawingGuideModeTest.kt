// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class DrawingGuideModeTest {
    @Test fun togglingAssistOnlyChangesSnappingForModesThatCanConstrainStrokes() {
        for (mode in GuideMode.entries) for (space in listOf(false, true)) {
            val guide = DrawingGuideConfig(
                mode = mode, perspective3d = space,
                perspectiveVanishingPoints = listOf(Point2D(-30f, 100f), Point2D(800f, 100f)),
            )
            val supported = mode != GuideMode.OFF && !(mode == GuideMode.PERSPECTIVE && space)
            assertEquals(supported, guide.supportsAssist())
            val next = guide.toggledAssist()
            assertEquals(guide.copy(assistedDrawing = supported), next)
            assertEquals(guide, next.toggledAssist())
        }
    }

    @Test fun modesKeepVanishingPointsAndDisableSnappingOnlyWhereUnsupported() {
        val initial = DrawingGuideConfig(mode = GuideMode.GRID_2D, assistedDrawing = true)
        val symmetry = initial.withMode(GuideMode.SYMMETRY, 600, 400)
        val points = listOf(Point2D(300f, 140f))
        assertEquals(initial.copy(mode = GuideMode.SYMMETRY, perspectiveVanishingPoints = points), symmetry)
        val custom = listOf(Point2D(-78f, 133f), Point2D(710f, 133f))
        val perspective = symmetry.copy(perspectiveVanishingPoints = custom).withMode(GuideMode.PERSPECTIVE, 600, 400)
        assertTrue(perspective.assistedDrawing)
        assertEquals(custom, perspective.perspectiveVanishingPoints)
        val space = perspective.copy(perspective3d = true)
        assertTrue(space.withMode(GuideMode.SYMMETRY, 600, 400).assistedDrawing)
        assertEquals(space.copy(assistedDrawing = false), space.withMode(GuideMode.PERSPECTIVE, 600, 400))
        assertEquals(perspective.copy(mode = GuideMode.OFF, assistedDrawing = false),
            perspective.withMode(GuideMode.OFF, 600, 400))
        assertTrue(DrawingGuideConfig().withMode(GuideMode.OFF, 600, 400).perspectiveVanishingPoints.isEmpty())
    }
}
