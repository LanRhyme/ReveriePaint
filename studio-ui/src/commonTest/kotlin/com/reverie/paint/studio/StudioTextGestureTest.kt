// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.SnapGuideType
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.model.TypographySnapGuide
import kotlin.test.*

class StudioTextGestureTest {
    private val config = TypographyConfig(
        id = "caption", text = "Studio", posX = 20f, posY = 30f, fontSize = 40f, boxWidth = 160f,
    )
    private val canvas = IntSize(1000, 600)
    private val layout = IntSize(120, 50)

    private fun assertPoint(x: Float, y: Float, point: Offset) {
        assertEquals(x, point.x, .001f)
        assertEquals(y, point.y, .001f)
    }

    @Test fun hitTestingUsesTheSameRotatedFrameAsThePaintedHandles() {
        val box = StudioTextBox(config.copy(rotationDeg = 90f), layout, density = 2f, scale = 4f)
        assertPoint(80f, 55f, box.center)
        assertPoint(105f, -5f, box.topLeft)
        assertPoint(105f, 115f, box.topRight)
        assertPoint(55f, 115f, box.bottomRight)
        assertPoint(55f, -5f, box.bottomLeft)
        assertPoint(105f, 55f, box.topCenter)
        assertPoint(117f, 55f, box.rotateHandle)
        assertEquals(box.bottomRight, box.resizeHandle)
        assertEquals(StudioTextHandle.Rotate, box.hitHandle(box.rotateHandle))
        assertEquals(StudioTextHandle.Resize, box.hitHandle(box.resizeHandle))
        assertEquals(StudioTextHandle.Move, box.hitHandle(box.center))
        assertTrue(box.hitText(Offset(52f, 55f)))
        assertFalse(box.hitText(Offset(51f, 55f)))
        assertEquals(StudioTextHandle.Move, box.hitHandle(Offset(51f, 55f)))
        assertNull(box.hitHandle(Offset(48f, 55f)))
        assertFalse(box.hitText(Offset(25f, 45f)))
    }

    @Test fun activePlaceholderKeepsHandlesAndLowZoomDoesNotExpandTheMoveMarginIndefinitely() {
        val blank = StudioTextBox(config.copy(text = " "), layout, 1f, 1f)
        assertFalse(blank.hitText(blank.center))
        assertEquals(StudioTextHandle.Move, blank.hitHandle(blank.center))
        // The 28 dp rotation target overlaps the 24 dp stem, and wins over moving the box.
        assertEquals(StudioTextHandle.Rotate, blank.hitHandle(blank.topCenter))
        assertNull(blank.hitHandle(blank.rotateHandle - Offset(0f, 28f)))
        val zoomedOut = StudioTextBox(config, IntSize(8192, 8192), 1f, .001f)
        assertEquals(800f, zoomedOut.tapSlop)
        val edge = Offset(config.posX, zoomedOut.center.y)
        assertTrue(zoomedOut.hitText(edge - Offset(28f, 0f)))
        assertFalse(zoomedOut.hitText(edge - Offset(29f, 0f)))
        assertEquals(StudioTextHandle.Move, zoomedOut.hitHandle(edge - Offset(48f, 0f)))
        assertNull(zoomedOut.hitHandle(edge - Offset(49f, 0f)))
    }

    @Test fun moveSnapsTheMeasuredLayoutToCentersAndMarginsWithoutAccumulatingDeltas() {
        val start = config.copy(posX = 120f, posY = 110f, rotationDeg = 35f)
        val box = StudioTextBox(start, IntSize(200, 100), 1f, 1f)
        val drag = StudioTextDrag(box, StudioTextHandle.Move, box.center, canvas)
        assertEquals(8f, textTapSlop(2f, 2f))
        assertNull(drag.move(box.center + Offset(8f, 0f)))
        assertFalse(drag.dragged)
        val center = assertNotNull(drag.move(box.center + Offset(266f, 155f)))
        assertTrue(drag.dragged)
        assertEquals(start.copy(posX = 400f, posY = 250f), center.config)
        assertEquals(
            listOf(
                TypographySnapGuide(true, 500f, SnapGuideType.CENTER),
                TypographySnapGuide(false, 300f, SnapGuideType.CENTER),
            ),
            center.guides,
        )
        val edge = assertNotNull(drag.move(box.center + Offset(-89f, -83f)))
        assertEquals(start.copy(posX = 30f, posY = 30f), edge.config)
        assertEquals(
            listOf(
                TypographySnapGuide(true, 30f, SnapGuideType.MARGIN),
                TypographySnapGuide(false, 30f, SnapGuideType.MARGIN),
            ),
            edge.guides,
        )
        assertEquals(StudioTextUpdate(start), drag.move(box.center))
    }

    @Test fun disabledSnappingAndDocumentLimitsAllowPartialOffCanvasMovement() {
        val initial = config.copy(snapEnabled = false)
        val box = StudioTextBox(initial, layout, 1f, 1f)
        val drag = StudioTextDrag(box, StudioTextHandle.Move, box.center, canvas)
        assertEquals(StudioTextUpdate(initial.copy(posX = 31f)), drag.move(box.center + Offset(11f, 0f)))
        assertEquals(
            StudioTextUpdate(initial.copy(posX = -8192f, posY = 16384f)),
            drag.move(Offset(-100000f, 100000f)),
        )
    }

    @Test fun rotationTracksThePointerAroundTheMeasuredCenterWithZeroAtTheTop() {
        val box = StudioTextBox(config, layout, 1f, 1f)
        val drag = StudioTextDrag(box, StudioTextHandle.Rotate, box.rotateHandle, canvas)
        assertEquals(90f, assertNotNull(drag.move(box.center + Offset(60f, 0f))).config.rotationDeg, .001f)
        assertEquals(180f, assertNotNull(drag.move(box.center + Offset(0f, 60f))).config.rotationDeg, .001f)
        assertEquals(0f, assertNotNull(drag.move(box.rotateHandle)).config.rotationDeg, .001f)
    }

    @Test fun cornerDragFollowsLocalWritingAxisAndTheInitialSizeSurvivesReflow() {
        fun resize(start: TypographyConfig, delta: Offset): TypographyConfig {
            val box = StudioTextBox(start, layout, 1f, 1f)
            val drag = StudioTextDrag(box, StudioTextHandle.Resize, box.resizeHandle, canvas)
            val update = assertNotNull(drag.move(box.resizeHandle + delta))
            assertTrue(update.guides.isEmpty())
            return update.config
        }
        val horizontal = config.copy(rotationDeg = 90f)
        // Layout width is 120. The stored horizontal writing width is 160.
        assertEquals(horizontal.copy(boxWidth = 210f), resize(horizontal, Offset(60f, 50f)))
        assertEquals(44f, resize(horizontal, Offset(0f, -1000f)).boxWidth, .001f)
        assertEquals(8192f, resize(horizontal, Offset(0f, 20000f)).boxWidth)
        val vertical = horizontal.copy(isVertical = true)
        // Auto height begins at the measured layout height. Explicit height is already in document pixels.
        assertEquals(vertical.copy(boxHeight = 100f), resize(vertical, Offset(-50f, 80f)))
        assertEquals(250f, resize(vertical.copy(boxHeight = 200f), Offset(-50f, 80f)).boxHeight)
        assertEquals(48f, resize(vertical, Offset(500f, 0f)).boxHeight, .001f)
        assertEquals(8192f, resize(vertical, Offset(-20000f, 0f)).boxHeight)
    }

    @Test fun invalidGeometryCannotBeginOrPoisonADrag() {
        val box = StudioTextBox(config, layout, 1f, 1f)
        val drag = StudioTextDrag(box, StudioTextHandle.Move, box.center, canvas)
        for (point in listOf(Offset.Unspecified, Offset(Float.NaN, 0f), Offset(0f, Float.POSITIVE_INFINITY))) {
            assertFalse(box.hitText(point))
            assertNull(box.hitHandle(point))
            assertNull(drag.move(point))
            assertFalse(drag.dragged)
        }
        assertNotNull(drag.move(box.center + Offset(100f, 0f)))
        val missing = StudioTextBox(config, IntSize.Zero, 1f, 1f)
        assertNull(missing.hitHandle(missing.center))
        assertFalse(missing.hitText(missing.center))
        assertNull(StudioTextDrag(missing, StudioTextHandle.Move, Offset.Zero, canvas).move(box.center))
        assertNull(StudioTextDrag(box, StudioTextHandle.Move, Offset.Zero, IntSize.Zero).move(box.center))
    }
}
