// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.*

class PaintingShapeStateTest {
    private val shape = PaintingShapeState()

    private fun press(pos: Offset) = shape.down(pos, 1f, 1f) { fail("Unexpected shape commit") }

    private fun drag(start: Offset, end: Offset) {
        press(start)
        shape.move(end)
        shape.up()
        assertEquals(ShapeHandleId.NONE, shape.activeHandle)
    }

    private fun assertPoint(expected: Point2D, actual: Point2D) {
        assertEquals(expected.x, actual.x, .002f)
        assertEquals(expected.y, actual.y, .002f)
    }

    @Test fun newShapeCapturesItsPredecessorBeforeResetAndCancellingOnlyRemovesTheNewDraft() {
        val options = ShapeOptions(ShapeFillMode.STROKE_AND_FILL, 12f, true, true, 23f, 8, 7, .31f)
        shape.options = options
        drag(Offset(100f, 100f), Offset(160f, 130f))
        assertEquals(Offset(40f, 40f), shape.p1)
        assertEquals(Offset(160f, 160f), shape.p2)
        val initial = shape.box()
        val captured = mutableListOf<ShapeBox>()
        shape.down(Offset(400f, 300f), 1f, 1f) {
            captured.add(shape.box())
            shape.clear()
        }
        assertEquals(listOf(initial), captured)
        assertEquals(Offset(400f, 300f), shape.p1)
        assertEquals(shape.p1, shape.p2)
        shape.cancelGesture()
        assertFalse(shape.active)
        assertEquals(options, shape.options)
        // A tap without a drag has no ink to commit.
        press(Offset.Zero)
        shape.up()
        press(Offset(80f, 80f))
        assertEquals(Offset(80f, 80f), shape.p1)
    }

    @Test fun duplicateKeepsAnEditableConcentricCopyUntilExplicitPivotOrNextShape() {
        shape.type = ShapeType.ELLIPSE
        drag(Offset(40f, 60f), Offset(160f, 140f))
        val original = shape.box()
        shape.duplicate()
        assertTrue(shape.active)
        assertFalse(shape.fromCenter)
        assertEquals(original, shape.box())
        assertEquals(ShapePivot.CENTER, shape.effectivePivot)
        drag(shape.p2, Offset(180f, 160f))
        assertEquals(original.center, shape.box().center)
        assertEquals(Offset(20f, 40f), shape.p1)
        shape.pivot = ShapePivot.BOTTOM_LEFT
        val fixed = shape.box().point(shape.pivot)
        shape.options = shape.options.copy(keepAspect = true)
        assertEquals(shape.box().width, shape.box().height)
        assertPoint(fixed, shape.box().point(shape.pivot))
        shape.reset()
        assertFalse(shape.centeredCopy)
        assertEquals(ShapePivot.BOTTOM_LEFT, shape.effectivePivot)
    }

    @Test fun rotationAndResizeKeepTheChosenPivotInDocumentSpaceAndCancelRestoresGeometry() {
        drag(Offset(100f, 100f), Offset(300f, 200f))
        shape.pivot = ShapePivot.TOP_LEFT
        val fixed = shape.box().point(shape.pivot)
        // 28 dp stem at 2x density and 4 screen pixels per document pixel.
        shape.down(Offset(200f, 86f), 4f, 2f) { fail() }
        assertEquals(ShapeHandleId.ROTATE, shape.activeHandle)
        shape.move(Offset(114f, 200f))
        shape.up()
        assertEquals(90f, shape.rotationDegrees, .001f)
        val rotated = shape.box()
        assertPoint(fixed, rotated.point(shape.pivot))
        val corner = rotated.point(ShapePivot.BOTTOM_RIGHT)
        press(Offset(corner.x, corner.y))
        assertEquals(ShapeHandleId.CORNER_BR, shape.activeHandle)
        shape.move(Offset(corner.x - 30f, corner.y + 45f))
        assertPoint(fixed, shape.box().point(shape.pivot))
        assertEquals(245f, shape.box().width, .001f)
        shape.cancelGesture()
        assertEquals(rotated, shape.box())
    }

    @Test fun roundedCornerAndBodyDragsUseTheNearestHandleAndCancelIndependently() {
        shape.type = ShapeType.ROUNDED_RECT
        drag(Offset.Zero, Offset(200f, 100f))
        press(Offset(16f, 16f))
        assertEquals(ShapeHandleId.CORNER_RADIUS, shape.activeHandle)
        shape.move(Offset(90f, 100f))
        assertEquals(50f, shape.options.cornerRadius)
        shape.cancelGesture()
        assertEquals(16f, shape.cornerRadius)
        drag(Offset(100f, 50f), Offset(110f, 65f))
        assertEquals(Offset(10f, 15f), shape.p1)
        assertEquals(Offset(210f, 115f), shape.p2)
    }

    @Test fun lineSnapsOnlyAtPressAndReleaseAndPreservesTheMirroredEndpoint() {
        shape.type = ShapeType.LINE
        shape.fromCenter = true
        shape.strokeWidth = 0f
        shape.down(Offset(102f, 101f), 1f, 1f, 130f, { Point2D(100f, 100f) }) { fail() }
        assertEquals(100f, shape.strokeWidth)
        shape.move(Offset(159f, 100f))
        assertEquals(Offset(41f, 100f), shape.p1)
        shape.up { Point2D(160f, 100f) }
        assertEquals(Offset(40f, 100f), shape.p1)
        assertEquals(Offset(160f, 100f), shape.p2)
        drag(Offset(40f, 100f), Offset(10f, 100f))
        assertEquals(Offset(190f, 100f), shape.p2)
        drag(Offset(59f, 100f), Offset(59f, 200f))
        assertEquals(Offset(10f, 200f), shape.p1)
        assertEquals(Offset(190f, 200f), shape.p2)
    }

    @Test fun centeredRadialShapesSetTheirOuterAngleAndStarInnerRadiusIndependently() {
        for (type in listOf(ShapeType.REGULAR_POLYGON, ShapeType.STAR)) {
            shape.clear()
            shape.type = type
            shape.fromCenter = true
            drag(Offset.Zero, Offset(100f, 0f))
            assertEquals(90f, shape.rotationDegrees)
            drag(Offset(100f, 0f), Offset(0f, -120f))
            assertEquals(0f, shape.rotationDegrees, .001f)
            assertEquals(120f, (shape.p2 - shape.p1).getDistance() / 2f, .001f)
        }
        val angle = (-PI / 2 + PI / shape.starPoints).toFloat()
        val ray = Offset(cos(angle), sin(angle))
        press(ray * 60f)
        assertEquals(ShapeHandleId.STAR_INNER, shape.activeHandle)
        shape.move(ray * 200f)
        assertEquals(.9f, shape.starInnerRatio)
        shape.cancelGesture()
        assertEquals(.5f, shape.starInnerRatio)
    }

    @Test fun bezierCreationMirrorsTheControlsThenEachControlOrAnchorCanMoveAlone() {
        shape.type = ShapeType.BEZIER
        drag(Offset(100f, 100f), Offset(140f, 100f))
        val first = ShapeNode(Point2D(100f, 100f), Point2D(60f, 100f), Point2D(140f, 100f))
        assertEquals(first, shape.nodes.single())
        drag(Offset(60f, 100f), Offset(70f, 80f))
        val edited = first.copy(cpIn = Point2D(70f, 80f))
        assertEquals(edited, shape.nodes.single())
        press(Offset(140f, 100f))
        shape.move(Offset(150f, 180f))
        assertEquals(Point2D(150f, 180f), shape.nodes.single().cpOut)
        shape.cancelGesture()
        assertEquals(edited, shape.nodes.single())
        drag(Offset(100f, 100f), Offset(100f, 105f))
        assertEquals(Point2D(70f, 85f), shape.nodes.single().cpIn)
        assertEquals(Point2D(140f, 105f), shape.nodes.single().cpOut)
        press(Offset(230f, 200f))
        shape.cancelGesture()
        assertEquals(1, shape.nodes.size)
        assertEquals(0, shape.selectedNodeIndex)
    }

    @Test fun switchingTypesReusesEndpointsAndOnlyRemovesTheLastVertexOnUndo() {
        drag(Offset(10f, 20f), Offset(210f, 120f))
        shape.switchType(ShapeType.POLYLINE)
        assertEquals(listOf(Point2D(10f, 20f), Point2D(210f, 120f)), shape.nodes.map { it.pos })
        press(Offset(240f, 300f))
        shape.up()
        shape.switchType(ShapeType.POLYGON)
        assertTrue(shape.closed)
        assertEquals(3, shape.nodes.size)
        assertTrue(shape.undoNode())
        assertEquals(1, shape.selectedNodeIndex)
        shape.switchType(ShapeType.BEZIER)
        press(Offset(210f, 120f))
        assertEquals(ShapeHandleId.NODE_ANCHOR_BASE + 1, shape.activeHandle)
        shape.move(Offset(230f, 140f))
        shape.up()
        shape.switchType(ShapeType.RECT)
        assertEquals(Offset(10f, 20f), shape.p1)
        assertEquals(Offset(230f, 140f), shape.p2)
        shape.clear()
        assertFalse(shape.undoNode())
    }
}
