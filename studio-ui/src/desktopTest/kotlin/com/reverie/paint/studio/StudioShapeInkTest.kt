// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.LayoutDirection
import com.reverie.paint.model.*
import kotlin.test.*

class StudioShapeInkTest {
    private val state = StudioState().apply {
        document = StudioDocument(160, 128, listOf(StudioLayer(1, "Ink", true, false, 255)), 0, false, false, false)
        color = Color.Red
    }

    private fun mirror() {
        state.guides = StudioGuides(DrawingGuideConfig(mode = GuideMode.SYMMETRY, assistedDrawing = true))
    }

    private fun StudioShapeInk.render(): PixelMap {
        val bitmap = ImageBitmap(160, 128)
        draw(Canvas(bitmap))
        return bitmap.toPixelMap()
    }

    private fun preview(): PixelMap {
        val bitmap = ImageBitmap(160, 128)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(160f, 128f)) {
            drawShapeOverlay(state, Color.Magenta, Color.Yellow)
        }
        return bitmap.toPixelMap()
    }

    @Test fun mirroredFillKeepsOverlappingAlphaAndLeavesHandlesOutOfTheStamp() {
        mirror()
        state.brushOpacity = .5f
        state.shape.apply {
            reset(ShapeType.RECT, Offset(20f, 32f))
            p2 = Offset(92f, 88f)
            fillMode = ShapeFillMode.FILL
            activeHandle = ShapeHandleId.CORNER_TL
        }
        val overlay = preview()
        val snapshot = assertNotNull(state.shapeInk())
        state.shape.clear()
        state.color = Color.Blue
        state.brushOpacity = 1f
        state.guides = StudioGuides()
        val pixels = snapshot.render()
        assertEquals(0x7fff0000, pixels[32, 64].toArgb())
        assertEquals(pixels[32, 64], pixels[127, 64])
        // Two 127/255 samples over transparent. Skia can truncate the premultiplied sum.
        assertTrue((pixels[80, 64].toArgb() ushr 24) in 190..191)
        for (x in listOf(32, 80, 127)) assertEquals(pixels[x, 64], overlay[x, 64])
        assertEquals(Color.White, overlay[20, 32])
        assertEquals(Color.Magenta, overlay[23, 32])
        assertEquals(Color.Transparent, pixels[17, 32])
        assertEquals(Color.Transparent, overlay[142, 32])
        assertNull(state.shapeInk())
    }

    @Test fun zeroHeightLinesHaveRoundCapsAndACroppedStampCoversBothBranches() {
        mirror()
        state.shape.apply {
            reset(ShapeType.LINE, Offset(8f, 60f))
            p2 = Offset(45f, 60f)
            strokeWidth = 12f
            fillMode = ShapeFillMode.FILL
        }
        val ink = assertNotNull(state.shapeInk())
        val bounds = ink.bounds
        assertEquals(IntRect(0, 44, 160, 76), bounds)
        val bitmap = ImageBitmap(bounds.width, bounds.height)
        val canvas = Canvas(bitmap)
        canvas.translate(-bounds.left.toFloat(), -bounds.top.toFloat())
        ink.draw(canvas)
        val pixels = bitmap.toPixelMap()
        assertEquals(Color.Red, pixels[3, 16])
        assertEquals(Color.Red, pixels[156, 16])
        assertEquals(Color.Transparent, pixels[3, 10])
        assertEquals(Color.Transparent, pixels[80, 16])
    }

    @Test fun rotatedRoundedBoxUsesTheSamePivotForTheStampAndInteractiveHandles() {
        state.shape.apply {
            reset(ShapeType.ROUNDED_RECT, Offset(40f, 48f))
            p2 = Offset(120f, 80f)
            rotationDegrees = 90f
            cornerRadius = 100f
            fillMode = ShapeFillMode.FILL
            pivot = ShapePivot.CENTER
        }
        val stamp = assertNotNull(state.shapeInk()).render()
        val overlay = preview()
        assertEquals(Color.Red, stamp[80, 32])
        assertEquals(Color.Transparent, stamp[50, 64])
        assertEquals(Color.Transparent, stamp[65, 25])
        assertEquals(Color.Red, stamp[80, 64])
        assertEquals(Color.Yellow, overlay[80, 64])
        assertEquals(Color.Magenta, overlay[124, 64])
    }

    @Test fun bezierKeepsTheClosingCubicAfterEditingNodesAreCleared() {
        state.shape.apply {
            reset(ShapeType.BEZIER, Offset(24f, 64f))
            nodes[0] = ShapeNode(Point2D(24f, 64f), Point2D(24f, 120f), Point2D(24f, 8f))
            assertNull(state.shapeInk())
            nodes.add(ShapeNode(Point2D(136f, 64f), Point2D(136f, 8f), Point2D(136f, 120f)))
            fillMode = ShapeFillMode.FILL
        }
        val open = assertNotNull(state.shapeInk())
        state.shape.closed = true
        val loop = assertNotNull(state.shapeInk())
        state.shape.clear()
        val upper = open.render()
        val both = loop.render()
        assertEquals(Color.Red, upper[80, 40])
        assertEquals(Color.Transparent, upper[80, 91])
        assertEquals(Color.Red, both[80, 91])
        assertEquals(Color.Transparent, both[80, 110])
    }

    @Test fun everyShapeFitsItsStampAndAnOffCanvasShapeCanStillHaveAVisibleReflection() {
        for (type in ShapeType.entries) {
            state.shape.apply {
                reset(type, Offset(42f, 40f))
                p2 = Offset(112f, 88f)
                rotationDegrees = 26f
                strokeWidth = 8f
                fillMode = ShapeFillMode.STROKE_AND_FILL
                if (type.hasNodes) {
                    nodes.add(ShapeNode(Point2D(90f, 88f)))
                    nodes.add(ShapeNode(Point2D(112f, 62f)))
                }
            }
            val ink = assertNotNull(state.shapeInk(), type.name)
            val pixels = ink.render()
            var count = 0
            for (y in 0 until 128) for (x in 0 until 160) {
                if (pixels[x, y].alpha == 0f) continue
                count++
                val b = ink.bounds
                assertTrue(x in b.left until b.right && y in b.top until b.bottom, type.name)
            }
            assertTrue(count > 0, type.name)
        }
        state.shape.reset(ShapeType.RECT, Offset(-50f, 40f))
        state.shape.p2 = Offset(-20f, 80f)
        assertNull(state.shapeInk())
        val guide = DrawingGuideConfig(mode = GuideMode.SYMMETRY, assistedDrawing = true, symmetryCenterX = .25f)
        state.guides = StudioGuides(guide)
        val reflected = assertNotNull(state.shapeInk())
        assertTrue(reflected.bounds.left > 0)
        assertEquals(Color.Red, reflected.render()[112, 64])
    }
}
