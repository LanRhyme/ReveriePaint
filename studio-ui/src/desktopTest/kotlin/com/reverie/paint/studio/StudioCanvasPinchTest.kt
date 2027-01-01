// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.unit.Density
import com.reverie.paint.model.PenTilt
import kotlin.test.*

class StudioCanvasPinchTest {
    private val state = StudioState().apply {
        document = StudioDocument(1024, 640, emptyList(), -1, false, false, false)
        appearance.gestures = CanvasGestureOptions(snapDegrees = 0f)
        sampling.longPressEnabled = false
    }
    private val view get() = state.viewport
    private val events = mutableListOf<String>()
    private val input = object : CanvasInput {
        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) {
            events.add("down")
        }
        override fun move(
            x: Float, y: Float, pressure: Float, time: Long,
            isStylus: Boolean, tilt: PenTilt,
        ) { events.add("move") }
        override fun up() { events.add("up") }
        override fun cancel() { events.add("cancel") }
    }

    private fun scene(block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, input, {}) }
        try {
            scene.render(0L).close()
            events.clear()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun finger(id: Long, x: Int, y: Int, down: Boolean = true, type: PointerType = PointerType.Touch) =
        ComposeScenePointer(PointerId(id), Offset(x.toFloat(), y.toFloat()), down, type)

    private fun ImageComposeScene.contacts(event: PointerEventType, time: Long, vararg pointers: ComposeScenePointer) {
        sendPointerEvent(event, pointers.toList(), timeMillis = time)
    }

    private fun ImageComposeScene.start() {
        val first = finger(1, 200, 240)
        contacts(PointerEventType.Press, 10, first)
        contacts(PointerEventType.Press, 20, first, finger(2, 400, 240))
    }

    @Test fun firstRealPinchUsesTheOriginalPairIncludingRotationBeforeTheThreshold() = scene {
        start()
        val before = view.view
        contacts(PointerEventType.Move, 31, finger(1, 202, 239), finger(2, 404, 241))
        assertEquals(before, view.view)
        contacts(PointerEventType.Move, 42, finger(1, 200, 230), finger(2, 440, 270))
        assertEquals(1.21655f, view.view.zoom, .001f)
        assertEquals(9.462f, view.view.rotation, .001f)
        contacts(PointerEventType.Move, 50, finger(1, 201, 230), finger(2, 441, 270))
        assertEquals(9.462f, view.view.rotation, .001f)
    }

    @Test fun survivingFingerAccumulatesMovementBeforeContinuingAsAPan() = scene {
        start()
        val before = view.view
        contacts(PointerEventType.Release, 30, finger(1, 200, 240, false), finger(2, 400, 240))
        for (dx in 1..6) {
            contacts(PointerEventType.Move, 30L + dx * 6, finger(2, 400 + dx, 240))
            assertEquals(before, view.view)
        }
        contacts(PointerEventType.Move, 76, finger(2, 407, 240))
        assertEquals(before.panX + 7f, view.view.panX, .001f)
        contacts(PointerEventType.Move, 84, finger(2, 408, 240))
        assertEquals(before.panX + 8f, view.view.panX, .001f)
    }

    @Test fun secondTouchCancelsInkAndKeepsMirroredDocumentPointBetweenTheFingers() = scene {
        view.rotateQuarter(true)
        view.mirror()
        view.pan(28f, -16f)
        val before = FloatArray(2)
        view.screenToDoc(300f, 240f, before)
        start()
        assertEquals(listOf("down", "cancel"), events)
        assertFalse(state.keyboard.contact)
        contacts(PointerEventType.Move, 30, finger(1, 200, 230), finger(2, 440, 270))
        assertEquals(1.21655f, view.view.zoom, .001f)
        assertEquals(99.462f, view.view.rotation, .001f)
        val anchor = view.docToScreen(Offset(before[0], before[1]))
        assertEquals(320f, anchor.x, .001f)
        assertEquals(250f, anchor.y, .001f)
        contacts(PointerEventType.Release, 40, finger(1, 200, 230), finger(2, 440, 270, false))
        contacts(PointerEventType.Move, 55, finger(1, 210, 245))
        val afterLift = view.docToScreen(Offset(before[0], before[1]))
        assertEquals(330f, afterLift.x, .001f)
        assertEquals(265f, afterLift.y, .001f)
        contacts(PointerEventType.Release, 70, finger(1, 210, 245, false))
        assertEquals(listOf("down", "cancel"), events)
        contacts(PointerEventType.Press, 80, finger(3, 210, 245))
        contacts(PointerEventType.Release, 90, finger(3, 210, 245, false))
        assertEquals(listOf("down", "cancel", "down", "up"), events)
    }

    @Test fun lockedViewAllowsTwoFingerPanButNotScaleOrRotation() = scene {
        view.locked = true
        start()
        contacts(PointerEventType.Move, 30, finger(1, 200, 230), finger(2, 440, 270))
        assertEquals(1f, view.view.zoom)
        assertEquals(0f, view.view.rotation)
        assertEquals(20f, view.view.panX)
        assertEquals(10f, view.view.panY)
    }

    @Test fun pendingLongPressCannotBecomeAPickOrTapAfterPinching() = scene {
        state.sampling.longPressEnabled = true
        start()
        assertNull(state.keyboard.pendingPress)
        assertFalse(state.keyboard.contact)
        contacts(PointerEventType.Release, 40, finger(1, 200, 240), finger(2, 400, 240, false))
        contacts(PointerEventType.Move, 210, finger(1, 210, 240))
        contacts(PointerEventType.Release, 225, finger(1, 210, 240, false))
        assertEquals(0f, view.view.panX)
        assertTrue(events.isEmpty())
    }

    @Test fun anActivePenStrokeKeepsItsPointerWhenTwoFingersLand() = scene {
        fun pen(x: Int, down: Boolean = true) = finger(1, x, 240, down, PointerType.Stylus)
        contacts(PointerEventType.Press, 10, pen(200))
        contacts(PointerEventType.Press, 20, pen(200), finger(2, 400, 240))
        contacts(PointerEventType.Press, 30, pen(200), finger(2, 400, 240), finger(3, 600, 240))
        contacts(PointerEventType.Move, 40, pen(250), finger(2, 420, 250), finger(3, 650, 240))
        contacts(PointerEventType.Release, 50, pen(250, false), finger(2, 420, 250), finger(3, 650, 240))
        assertEquals(listOf("down", "move", "up"), events)
        assertEquals(1f, view.view.zoom)
        assertEquals(0f, view.view.panX)
    }

    @Test fun aPenLandingDuringNavigationCanImmediatelyDraw() = scene {
        start()
        fun pen(x: Int, down: Boolean = true) = finger(3, x, 340, down, PointerType.Stylus)
        val a = finger(1, 200, 240)
        val b = finger(2, 400, 240)
        contacts(PointerEventType.Press, 30, a, b, pen(220))
        contacts(PointerEventType.Move, 40, a, b, pen(270))
        contacts(PointerEventType.Release, 50, a, b, pen(270, false))
        assertEquals(listOf("down", "cancel", "down", "move", "up"), events)
    }

    @Test fun largeJumpsRebaseAndTheSurvivingFingerCannotDragAnArbitraryDistance() = scene {
        start()
        val before = view.view
        contacts(PointerEventType.Move, 35, finger(1, 300, 240), finger(2, 500, 240))
        assertEquals(before, view.view)
        contacts(PointerEventType.Release, 45, finger(1, 300, 240), finger(2, 500, 240, false))
        contacts(PointerEventType.Move, 55, finger(1, 360, 240))
        assertEquals(before, view.view)
        contacts(PointerEventType.Release, 65, finger(1, 360, 240, false))
        assertEquals(listOf("down", "cancel"), events)
    }

    @Test fun replacingAFingerAndResumingAfterAPauseBothRebaseBeforeMoving() = scene {
        state.appearance.gestures = CanvasGestureOptions(rotation = false)
        start()
        contacts(PointerEventType.Move, 40, finger(1, 200, 230), finger(2, 440, 270))
        val previous = view.view
        assertTrue(previous.zoom > 1f)
        assertEquals(0f, previous.rotation)
        contacts(PointerEventType.Release, 50, finger(1, 200, 230), finger(2, 440, 270, false))
        contacts(PointerEventType.Press, 60, finger(1, 200, 230), finger(3, 540, 270))
        contacts(PointerEventType.Move, 230, finger(1, 240, 230), finger(3, 560, 270))
        assertEquals(previous, view.view)
        contacts(PointerEventType.Move, 250, finger(1, 255, 230), finger(3, 575, 270))
        assertEquals(previous.panX + 15f, view.view.panX, .001f)
        assertEquals(previous.zoom, view.view.zoom)
    }
}
