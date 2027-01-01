// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.Density
import com.reverie.paint.model.*
import kotlin.test.*

class StudioGuideHandlesTest {
    private val center = Offset(500f, 500f)
    private val perspective = DrawingGuideConfig(mode = GuideMode.PERSPECTIVE)

    private fun hit(config: DrawingGuideConfig, down: Offset, density: Float = 1f): Int =
        PaintingGuideHandles.hit(config, 1000, 1000, down, density, false) { it }

    private fun drag(config: DrawingGuideConfig, start: Offset, end: Offset): DrawingGuideConfig {
        val handle = hit(config, start)
        assertTrue(handle >= 0)
        return PaintingGuideHandles.move(config, 1000, 1000, handle, end, start, false)
    }

    @Test fun handleRadiusIsMeasuredInScreenDp() {
        val config = perspective.copy(perspectiveVanishingPoints = listOf(Point2D(500f, 500f)))
        assertEquals(0, hit(config, center + Offset(43f, 0f), 2f))
        assertEquals(-1, hit(config, center + Offset(44f, 0f), 2f))
        assertEquals(-1, hit(config, center + Offset(43f, 0f)))
    }

    @Test fun gridAndSymmetrySupportTranslationAndRotation() {
        for (mode in listOf(GuideMode.GRID_2D, GuideMode.ISOMETRIC)) {
            val config = DrawingGuideConfig(mode = mode, gridRotationDeg = 0f)
            val moved = drag(config, center, Offset(-30f, 780f))
            assertEquals(0f, moved.gridOffsetX)
            assertEquals(.78f, moved.gridOffsetY)
            val rotated = drag(config, Offset(780f, 500f), Offset(699f, 700f))
            assertEquals(45f, rotated.gridRotationDeg)
        }
        val config = DrawingGuideConfig(mode = GuideMode.SYMMETRY, symmetryType = SymmetryType.VERTICAL)
        val moved = drag(config, center, Offset(300f, 780f))
        assertEquals(.3f, moved.symmetryCenterX)
        assertEquals(.5f, moved.symmetryCenterY)
        val rotated = drag(config, Offset(500f, 850f), Offset(300f, 702f))
        assertEquals(45f, rotated.symmetryRotationDeg)
        assertEquals(.78f, drag(rotated, center, Offset(300f, 780f)).symmetryCenterY)
        assertEquals(-1, PaintingGuideHandles.hit(config, 1000, 1000, center, 1f, true) { it })
    }

    @Test fun fisheyeAndOrbitRetainTheirOwnLimits() {
        val fish = perspective.copy(perspectiveFisheye = true, fisheyeRadius = .35f)
        val moved = drag(fish, center, Offset(-20f, 1200f))
        assertEquals(.02f, moved.fisheyeCenterX)
        assertEquals(.98f, moved.fisheyeCenterY)
        assertEquals(.05f, drag(fish, Offset(850f, 500f), center).fisheyeRadius)
        val orbit = perspective.copy(perspective3d = true, perspectiveYawDeg = 170f, perspectivePitchDeg = 0f)
        assertEquals(-1, hit(orbit, Offset(50f, 300f)))
        val rotated = drag(orbit, center, Offset(600f, 1000f))
        assertEquals(-154f, rotated.perspectiveYawDeg)
        assertEquals(-85f, rotated.perspectivePitchDeg)
    }

    @Test fun eachVanishingPointFollowsTheTransformedCanvasWithoutPainting() {
        val points = listOf(Point2D(.25f, .4f), Point2D(.75f, .4f), Point2D(.5f, .8f))
        val state = StudioState().apply {
            document = StudioDocument(1024, 640, emptyList(), -1, false, false, false)
            guidePanelOpen = true
        }
        var strokes = 0
        val input = object : CanvasInput {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) {
                strokes++
            }
            override fun move(
                x: Float, y: Float, pressure: Float, time: Long,
                isStylus: Boolean, tilt: PenTilt,
            ) = Unit
            override fun up() = Unit
            override fun cancel() = Unit
        }
        val scene = ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, input, {}) }
        try {
            scene.render(0L).close()
            val view = state.viewport
            view.rotate(true)
            view.mirror()
            view.pan(12f, 8f)
            var time = 0L
            fun pointer(type: PointerEventType, doc: Offset) {
                time += 20
                scene.sendPointerEvent(
                    type, view.docToScreen(doc), timeMillis = time, type = PointerType.Mouse,
                    button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                    buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                )
            }
            for (n in 1..3) {
                state.guides = StudioGuides(config = perspective, vanishingPoints = points.take(n))
                scene.render(time * 1_000_000).close()
                val last = points[n - 1]
                pointer(PointerEventType.Press, Offset(last.x * 1024, last.y * 640))
                pointer(PointerEventType.Move, Offset(180f, 370f))
                pointer(PointerEventType.Release, Offset(-16f, 320f))
                val stored = state.guides.vanishingPoints
                assertEquals(points.take(n - 1), stored.dropLast(1))
                assertEquals(-16f / 1024, stored.last().x, .0001f)
                assertEquals(.5f, stored.last().y, .0001f)
                assertFalse(state.keyboard.contact)
                assertEquals(0, strokes)
            }
            state.guidePanelOpen = false
            pointer(PointerEventType.Press, Offset(256f, 256f))
            pointer(PointerEventType.Release, Offset(256f, 256f))
            assertEquals(1, strokes)
        } finally {
            scene.close()
        }
    }
}
