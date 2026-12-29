// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.ShapeFillMode
import com.reverie.paint.model.ShapeType
import com.reverie.paint.studio.ShapeOptions
import java.util.Properties
import kotlin.test.*

class DesktopShapesTest {
    private val red = 0xffff0000.toInt()
    private val mirror = floatArrayOf(-1f, 0f, 128f, 0f, 1f, 0f)

    @AfterTest fun close() = Core.closeDocument()

    private fun begin(
        brush: Int, fill: Boolean = true, square: Boolean = false, radius: Float = 0f,
        vertices: FloatArray = floatArrayOf(), copies: FloatArray = mirror,
        center: Boolean = true,
    ) = Core.beginShapeStroke(20f, 40f, red, 4f, brush, fill, center, square, radius, vertices, copies)

    private fun pixels() = IntArray(128 * 96).also { assertTrue(Core.render(it)) }

    @Test fun committedShapeStripsAreAtomicAndRejectTruncatedOrInvalidTransfers() {
        assertTrue(Core.newDocument(1024, 1050, 0))
        val revision = Core.info().revision
        val block = IntArray(1024 * 1024) { red }
        assertFalse(Core.stampShape(-1, 0, 1, 1) { _, _ -> fail() })
        assertFalse(Core.stampShape(0, 0, Int.MAX_VALUE, 1) { _, _ -> fail() })
        assertFalse(Core.stampShape(0, 0, 1024, 1050) { y, _ -> if (y == 0) block else IntArray(0) })
        assertEquals(revision, Core.info().revision)
        assertEquals(0, Core.pick(40, 60))
        assertFalse(Core.info().canUndo)
        val calls = mutableListOf<Pair<Int, Int>>()
        assertTrue(Core.stampShape(0, 0, 1024, 1050) { y, rows ->
            calls += y to rows
            block
        })
        assertEquals(listOf(0 to 1024, 1024 to 26), calls)
        for (y in listOf(0, 1023, 1024, 1049)) assertEquals(red, Core.pick(20, y))
        assertTrue(Core.undo())
        assertFalse(Core.info().canUndo)
        assertEquals(0, Core.pick(20, 1049))
    }

    @Test fun shapeStampPreservesHardAndSoftSelectionAndLockedAlpha() {
        assertTrue(Core.newDocument(128, 96, 0))
        assertTrue(Core.setSelection(30, 10, 1, 1))
        val paint = IntArray(9) { red }
        assertTrue(Core.stampShape(29, 9, 3, 3) { _, _ -> paint })
        assertEquals(red, Core.pick(30, 10))
        assertEquals(0, Core.pick(29, 10))
        assertEquals(1, Core.info().selection?.width)
        assertTrue(Core.undo())
        assertTrue(Core.applySelectionModifiers(0, 0, 1))
        val revision = Core.selectionRevision()
        assertTrue(Core.stampShape(29, 9, 3, 3) { _, _ -> paint })
        assertEquals(revision, Core.selectionRevision())
        val alpha = Core.pick(30, 10) ushr 24
        assertTrue(alpha in 1..254)
        assertTrue(Core.deselect())
        assertTrue(Core.setLayerAlphaLocked(Core.info().active, true))
        assertTrue(Core.stampShape(29, 9, 4, 4) { _, _ -> IntArray(16) { -1 } })
        assertEquals(alpha, Core.pick(30, 10) ushr 24)
        assertEquals(0, Core.pick(32, 12))
        assertTrue(Core.setLayerLocked(Core.info().active, true))
        assertFalse(Core.stampShape(29, 9, 3, 3) { _, _ -> fail() })
    }

    @Test fun invalidShapesAreRejectedBeforeTouchingTheCurrentPreview() {
        assertTrue(Core.newDocument(128, 96, 0))
        assertFalse(begin(Core.LINE))
        assertFalse(begin(Core.RECT, radius = Float.NaN))
        assertFalse(begin(Core.ELLIPSE, radius = 4f))
        assertFalse(begin(Core.POLYGON, vertices = FloatArray(5)))
        assertFalse(begin(Core.POLYGON, vertices = FloatArray(50)))
        assertFalse(begin(Core.POLYGON, vertices = FloatArray(6) { Float.NaN }))
        assertFalse(begin(Core.POLYGON, vertices = FloatArray(6) { 2f }))
        assertFalse(begin(Core.RECT, copies = FloatArray(6)))
        assertTrue(begin(Core.LINE, fill = false))
        assertTrue(Core.moveStroke(floatArrayOf(26f, 40f, .1f), 1))
        assertEquals(red, Core.pick(15, 40))
        assertEquals(red, Core.pick(25, 40))
        val preview = pixels()
        assertFalse(begin(Core.RECT))
        assertContentEquals(preview, pixels())
        Core.cancelStroke()
        assertTrue(pixels().all { it == 0 })
        assertFalse(Core.info().canUndo)
    }

    @Test fun centeredBoxesConstrainBothDirectionsAndUseTheLastPointerOnly() {
        for (kind in listOf(Core.RECT, Core.ELLIPSE)) {
            assertTrue(Core.newDocument(128, 96, 0))
            assertTrue(begin(kind, square = true, radius = if (kind == Core.RECT) 8f else 0f))
            assertTrue(Core.moveStroke(floatArrayOf(46f, 16f, 1f), 1))
            assertEquals(red, Core.pick(36, 40))
            assertTrue(Core.moveStroke(floatArrayOf(6f, 34f, 1f, 26f, 28f, .1f), 2))
            assertEquals(0, Core.pick(36, 40))
            assertEquals(red, Core.pick(20, 40))
            assertEquals(red, Core.pick(108, 40))
            assertEquals(0, Core.pick(9, 29))
            assertEquals(red, Core.pick(9, 40))
            assertEquals(0, Core.pick(95, 40))
            val preview = pixels()
            assertTrue(Core.endStroke())
            assertContentEquals(preview, pixels())
            assertTrue(Core.undo())
            assertTrue(pixels().all { it == 0 })
            assertTrue(Core.redo())
            assertContentEquals(preview, pixels())
            assertTrue(Core.undo())
            // Legacy outline paths must forget the previous center, square and fill state.
            assertTrue(Core.beginStroke(16f, 16f, 1f, red, 2f, kind))
            assertTrue(Core.moveStroke(floatArrayOf(36f, 36f, 1f), 1))
            assertEquals(0, Core.pick(26, 26))
            assertEquals(red, Core.pick(16, 26))
            Core.cancelStroke()
        }
    }

    @Test fun filledBoxesKeepTwoPixelMinimumForFlatAndNearlyVerticalDrags() {
        for (kind in listOf(Core.RECT, Core.ELLIPSE)) {
            assertTrue(Core.newDocument(128, 96, 0))
            assertTrue(begin(kind))
            assertTrue(Core.moveStroke(floatArrayOf(36f, 40f, 1f), 1))
            assertEquals(0, Core.pick(20, 38))
            assertEquals(red, Core.pick(20, 39))
            assertEquals(red, Core.pick(20, 40))
            assertEquals(0, Core.pick(20, 41))
            Core.cancelStroke()

            assertTrue(begin(kind, center = false))
            assertTrue(Core.moveStroke(floatArrayOf(19.8f, 72f, 1f), 1))
            assertEquals(0, Core.pick(17, 56))
            assertEquals(red, Core.pick(18, 56))
            assertEquals(red, Core.pick(19, 56))
            assertEquals(0, Core.pick(20, 56))
            val preview = pixels()
            assertTrue(Core.endStroke())
            assertContentEquals(preview, pixels())
            assertTrue(Core.undo())
            assertTrue(pixels().all { it == 0 })

            assertTrue(begin(kind, square = true))
            assertTrue(Core.moveStroke(floatArrayOf(20f, 40f, 1f), 1))
            assertTrue(pixels().all { it == 0 })
            assertTrue(Core.moveStroke(floatArrayOf(20.1f, 40f, 1f), 1))
            assertTrue(Core.pick(19, 39) != 0)
            assertEquals(0, Core.pick(21, 40))
            Core.cancelStroke()
        }
    }

    @Test fun polygonAndStarUseSharedVerticesAndRespectAnEllipticSelection() {
        val options = ShapeOptions(polygonSides = 16, starPoints = 12, starInnerRatio = .4f)
        for (type in listOf(ShapeType.REGULAR_POLYGON, ShapeType.STAR)) {
            val points = options.pathVertices(type)
            assertEquals(if (type == ShapeType.STAR) 48 else 32, points.size)
            assertTrue(Core.newDocument(128, 96, 0))
            assertTrue(Core.selectEllipse(16, 36, 8, 8))
            assertTrue(begin(Core.POLYGON, vertices = points))
            assertTrue(Core.moveStroke(floatArrayOf(52f, 40f, 1f), 1))
            assertEquals(red, Core.pick(20, 40))
            assertEquals(0, Core.pick(108, 40))
            assertEquals(0, Core.pick(16, 36))
            val edge = Core.pick(16, 40)
            assertTrue((edge ushr 24) in 223..239)
            assertEquals(red and 0xffffff, edge and 0xffffff)
            assertTrue(Core.endStroke())
            assertEquals(edge, Core.pick(16, 40))
            assertTrue(Core.undo())
            assertTrue(pixels().all { it == 0 })
        }
    }

    @Test fun shapeOptionsRoundTripAndRejectNonFiniteOrOutOfRangeValues() {
        val settings = ShapeOptions(ShapeFillMode.FILL, 7.5f, true, true, 7f, 13, 12, .32f)
        val props = Properties().apply { storeShapeOptions(settings) }
        assertEquals(settings, props.restoreShapeOptions())
        props.setProperty("shape_w", "NaN")
        props.setProperty("shape_ratio", "Infinity")
        props.setProperty("shape_sides", "17")
        props.setProperty("shape_fill", "-1")
        assertEquals(
            settings.copy(strokeWidth = 4f, starInnerRatio = .5f, polygonSides = 5, fillMode = ShapeFillMode.STROKE),
            props.restoreShapeOptions(),
        )
    }
}
