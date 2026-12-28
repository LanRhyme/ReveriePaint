// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class FisheyeStrokeTest {
    private val guide = DrawingGuideConfig(
        mode = GuideMode.PERSPECTIVE, assistedDrawing = true, perspectiveFisheye = true, fisheyeRadius = .5f,
    )

    private fun stroke(origin: Point2D, radial: Boolean = false) = LinearGuideStroke(
        if (radial) guide.copy(fisheyeSnapTarget = FISHEYE_SNAP_CENTER_RAY) else guide,
        origin, 300, 200, 1f,
    )

    @Test fun curveLockMatchesHemisphereProjectionForBothFamilies() = with(FisheyeGuideGeometry) {
        val origin = Point2D(165f, 125f)
        val (dx, dy, dz) = directionFromDocument(165.0, 125.0, 150.0, 100.0, 100.0)
        for (horizontal in listOf(true, false)) {
            val lock = stroke(origin)
            assertFalse(lock.sample(166f, 126f))
            if (horizontal) assertTrue(lock.sample(180f, 125f)) else assertTrue(lock.sample(165f, 140f))
            for (point in listOf(Point2D(190f, 130f), Point2D(120f, 220f), Point2D(150f, 100f))) {
                assertTrue(lock.sample(point.x, point.y))
                val (x, y, z) = directionFromDocument(point.x.toDouble(), point.y.toDouble(), 150.0, 100.0, 100.0)
                val p = if (horizontal) snapToHorizontalCurve(horizontalParameter(dx, dy, dz), x, y, z)
                else snapToVerticalCurve(verticalParameter(dx, dy, dz), x, y, z)
                val expected = documentFromDirection(p.first, p.second, p.third, 150.0, 100.0, 100.0)
                assertEquals(expected.x, lock.x, .001f)
                assertEquals(expected.y, lock.y, .001f)
            }
            assertFalse(lock.finish())
        }
    }

    @Test fun radialLockUsesTheFirstDirectionAndClampsToTheRim() {
        val ray = stroke(Point2D(150f, 100f), radial = true)
        assertTrue(ray.sample(165f, 100f))
        assertTrue(ray.sample(150f, 250f))
        assertEquals(250f, ray.x, .001f)
        assertEquals(100f, ray.y, .001f)
        val short = stroke(Point2D(150f, 110f), radial = true)
        assertFalse(short.sample(153f, 110f))
        assertTrue(short.finish())
        assertEquals(150f, short.x, .001f)
        assertFalse(short.finish())
        val outside = stroke(Point2D(280f, 130f))
        assertTrue(outside.sample(280f, 131f))
        assertTrue(outside.sample(153f, 110f))
        assertEquals(153f, outside.x)
        assertEquals(110f, outside.y)
        assertFalse(outside.finish())
    }

    @Test fun meshReusesQuarterOctaveBucketsAndSpaceModeIsReferenceOnly() {
        val mesh = FisheyeGuideGeometryCache.get(10, 25, 512f)
        assertEquals(11, mesh.horizontal.size)
        assertEquals(25, mesh.vertical.size)
        assertSame(mesh, FisheyeGuideGeometryCache.get(11, 25, 515f))
        val space = guide.copy(perspective3d = true, perspectiveFisheye = false)
        assertFalse(AssistedDrawingGeometry.isDirectionalAssistActive(space))
        val origin = Perspective3DMath.projectWithDepth(0f, 0f, 0f, 45f, -20f, 90f, 60f, 9f, 300f, 200f)
        assertNotNull(origin)
        assertEquals(0f, origin.x, .001f)
        assertEquals(0f, origin.y, .001f)
        assertEquals(9f, origin.camZ)
    }
}
