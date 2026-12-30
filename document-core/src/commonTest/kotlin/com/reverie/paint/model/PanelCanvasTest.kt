// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class PanelCanvasTest {
    private fun triangle() = PanelQuad.of(
        listOf(Point2D(-2f, -2f), Point2D(14f, -2f), Point2D(-2f, 14f)),
    )

    @Test fun eitherWindingKeepsAConvexFrameEditableAndRejectsAFlippedHole() {
        val forward = triangle()
        val reverse = PanelQuad.of(forward.corners.reversed())
        for (quad in listOf(forward, reverse)) {
            assertTrue(quad.isConvexEitherWay())
            assertTrue(quad.overlapsCanvas(10, 10))
            assertFalse(quad.overlapsCanvas(10, 0))
            assertSame(quad, quad.insetBorder(12f))
            assertNotEquals(quad, quad.insetBorder(2f))
        }
    }

    @Test fun separatingDiagonalDuplicatePointsAndSelfCrossingsAreRejected() {
        val outside = triangle().movedBy(Point2D(-7f, -7f))
        assertTrue(outside.bounds().right > 0 && outside.bounds().bottom > 0)
        assertFalse(outside.overlapsCanvas(10, 10))
        val a = Point2D(0f, 0f)
        val b = Point2D(10f, 0f)
        val c = Point2D(10f, 10f)
        val d = Point2D(0f, 10f)
        assertFalse(PanelQuad.of(a, b, c, c).overlapsCanvas(10, 10))
        assertFalse(PanelQuad.of(a, c, b, d).overlapsCanvas(10, 10))
        val star = PanelQuad.of(listOf(Point2D(5f, 0f), c, Point2D(0f, 4f), Point2D(10f, 4f), d))
        assertFalse(star.isConvexEitherWay())
        assertFalse(star.overlapsCanvas(10, 10))
    }
}
