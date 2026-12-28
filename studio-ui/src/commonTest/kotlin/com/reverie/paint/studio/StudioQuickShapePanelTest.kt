// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.Point2D
import com.reverie.paint.model.QuickShapeResult
import com.reverie.paint.model.QuickShapeType
import kotlin.math.PI
import kotlin.test.*

class StudioQuickShapePanelTest {
    private val rect = QuickShapeResult(QuickShapeType.RECTANGLE, emptyList(), Point2D(60f, 50f), 30f, 20f)

    private fun shapeEdits(type: QuickShapeType, box: Boolean, contour: Boolean): List<ShapeEdit> {
        val menu = ShapeMenu(type, box, contour)
        return listOfNotNull(menu.primary) + menu.groups.flatten()
    }

    @Test fun directConversionsRemainOutsideThePropertyGroups() {
        for (type in listOf(QuickShapeType.RECTANGLE, QuickShapeType.QUADRILATERAL)) {
            val menu = ShapeMenu(type, true, true)
            assertEquals(ShapeEdit.Square, menu.primary)
            assertEquals(listOf(ShapeEdit.Parallelogram, ShapeEdit.Rectangle), menu.groups.first())
            assertEquals(listOf(ShapeEdit.Horizontal, ShapeEdit.Vertical, ShapeEdit.Diagonal), menu.groups[1])
        }
        val contour = ShapeMenu(QuickShapeType.CONTOUR, true, true)
        assertNull(contour.primary)
        assertEquals(ShapeEdit.Square, contour.groups.first().last())
        assertEquals(listOf(ShapeEdit.Straight, ShapeEdit.Curved), contour.groups.last())
        assertEquals(ShapeEdit.Equilateral, ShapeMenu(QuickShapeType.TRIANGLE, false, false).primary)
    }

    @Test fun lineSnapsAreTheOnlyEditingActionsForALine() {
        val line = QuickShapeResult(QuickShapeType.LINE, listOf(Point2D(2f, 3f), Point2D(5f, 7f)))
        val actions = shapeEdits(line.type, true, true)
        assertEquals(listOf(ShapeEdit.Horizontal, ShapeEdit.Vertical, ShapeEdit.Diagonal), actions)
        for (action in actions) {
            val next = action.transform(line)
            assertEquals(Point2D(3.5f, 5f), next.center)
            val (a, b) = next.points
            assertEquals(5f, a.distanceTo(b), .001f)
            when (action) {
                ShapeEdit.Horizontal -> assertEquals(a.y, b.y, .001f)
                ShapeEdit.Vertical -> assertEquals(a.x, b.x, .001f)
                else -> assertEquals(b.x - a.x, b.y - a.y, .001f)
            }
        }
    }

    @Test fun contourRequiresBothOptionsAndAQuadrilateral() {
        val quad = ShapeEdit.Parallelogram.transform(rect)
        assertEquals(QuickShapeType.QUADRILATERAL, quad.type)
        assertFalse(ShapeEdit.Curved in shapeEdits(rect.type, true, true))
        assertFalse(ShapeEdit.Curved in shapeEdits(quad.type, false, true))
        assertFalse(ShapeEdit.Curved in shapeEdits(quad.type, true, false))
        assertTrue(ShapeEdit.Curved in shapeEdits(quad.type, true, true))
        val curved = ShapeEdit.Curved.transform(quad)
        assertTrue(curved.contourCurved)
        assertFalse(ShapeEdit.Straight.transform(curved).contourCurved)
        val square = ShapeEdit.Square.transform(curved)
        assertEquals(QuickShapeType.RECTANGLE, square.type)
        assertEquals(square.radiusX, square.radiusY)
    }

    @Test fun circleAndEllipseExposeDifferentTransforms() {
        val circle = ShapeEdit.Circle.transform(rect.copy(type = QuickShapeType.ELLIPSE))
        val actions = shapeEdits(circle.type, true, true)
        assertFalse(ShapeEdit.Clockwise in actions)
        assertTrue(ShapeEdit.Ellipse in actions)
        val ellipse = ShapeEdit.Ellipse.transform(circle)
        assertTrue(ShapeEdit.Clockwise in shapeEdits(ellipse.type, false, false))
        val turned = ShapeEdit.Clockwise.transform(ellipse)
        assertEquals(PI.toFloat() / 12, turned.rotationRad, .001f)
        assertEquals(0f, ShapeEdit.Counterclockwise.transform(turned).rotationRad, .001f)
        assertEquals(ellipse.radiusX, ShapeEdit.Smaller.transform(ShapeEdit.Larger.transform(ellipse)).radiusX, .001f)
    }
}
