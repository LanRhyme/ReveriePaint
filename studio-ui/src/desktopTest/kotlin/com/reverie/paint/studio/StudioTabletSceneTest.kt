// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import java.awt.Canvas
import java.awt.event.MouseEvent
import kotlin.test.*

class StudioTabletSceneTest {
    private val state = StudioState().apply {
        document = StudioDocument(800, 600, listOf(StudioLayer(1, "Ink", true, false, 255)), 0, false, false, false)
    }
    private val stylus = mutableListOf<Boolean>()
    private val pressures = mutableListOf<Float>()
    private val surface = Canvas()
    private var current: Float? = null
    private var ended = 0
    private var reads = 0
    private var eligible = 0
    private val tablet = TabletPressureSource { event ->
        reads++
        assertSame(surface, (event.nativeEvent as MouseEvent).component)
        current
    }
    private val input = object : CanvasInput {
        override fun down(x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long, density: Float, isStylus: Boolean) {
            stylus += isStylus
            pressures += pressure
        }
        override fun move(x: Float, y: Float, pressure: Float, time: Long, isStylus: Boolean) {
            stylus += isStylus
            pressures += pressure
        }
        override fun up() { ended++ }
        override fun upForDoubleTap(): CanvasTap {
            eligible++
            up()
            return CanvasTap { fail("A pen cannot retract another dab") }
        }
        override fun cancel() = Unit
    }

    private fun scene(block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(800, 600) {
            CompositionLocalProvider(LocalTabletPressureSource provides tablet) { StudioCanvas(state, input, {}) }
        }
        try {
            scene.render(0L).close()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.mouse(
        type: PointerEventType, sample: Float?, time: Long, x: Int = 400, clicks: Int = 1,
    ) {
        current = sample
        val kind = when (type) {
            PointerEventType.Press -> MouseEvent.MOUSE_PRESSED
            PointerEventType.Move -> MouseEvent.MOUSE_DRAGGED
            else -> MouseEvent.MOUSE_RELEASED
        }
        sendPointerEvent(
            type, Offset(x.toFloat(), 300f), timeMillis = time, type = PointerType.Mouse,
            button = if (type == PointerEventType.Move) null else PointerButton.Primary,
            buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
            nativeEvent = MouseEvent(surface, kind, time, 0, x, 300, clicks, false),
        )
    }

    @Test fun pressureSkipsLongPressAndDoubleTapAndMissingPacketsNeverSpike() = scene {
        mouse(PointerEventType.Press, .3f, 20)
        assertNull(state.keyboard.pendingPress)
        assertEquals(listOf(.3f), pressures)
        mouse(PointerEventType.Move, null, 22, 405)
        mouse(PointerEventType.Move, .65f, 26, 410)
        mouse(PointerEventType.Release, null, 40, 410)
        mouse(PointerEventType.Press, .001f, 150, clicks = 2)
        mouse(PointerEventType.Release, null, 160, clicks = 2)
        assertEquals(listOf(.3f, .3f, .65f, .01f), pressures)
        assertEquals(List(4) { true }, stylus)
        assertEquals(2, ended)
        assertEquals(0, eligible)
        assertEquals(4, reads)
        mouse(PointerEventType.Press, null, 500)
        assertNotNull(state.keyboard.pendingPress)
        mouse(PointerEventType.Release, null, 520)
        assertEquals(1f, pressures.last())
        assertFalse(stylus.last())
        assertEquals(1, eligible)
    }

    @Test fun firstMotionCanIdentifyAPenWhileMouseLongPressIsStillPending() = scene {
        mouse(PointerEventType.Press, null, 20)
        assertNotNull(state.keyboard.pendingPress)
        mouse(PointerEventType.Move, .55f, 30, 401)
        assertNull(state.keyboard.pendingPress)
        mouse(PointerEventType.Release, null, 40, 401)
        assertEquals(listOf(.55f, .55f), pressures)
        assertEquals(listOf(true, true), stylus)
        assertEquals(1, ended)
        assertEquals(0, eligible)
    }

    @Test fun invalidSamplesFallBackToNormalMouseAndTouchDoesNotPollTheTablet() = scene {
        mouse(PointerEventType.Press, Float.NaN, 20)
        assertNotNull(state.keyboard.pendingPress)
        mouse(PointerEventType.Release, null, 30)
        assertEquals(listOf(1f), pressures)
        sendPointerEvent(PointerEventType.Press, Offset(250f, 260f), type = PointerType.Touch, timeMillis = 500)
        sendPointerEvent(PointerEventType.Release, Offset(250f, 260f), type = PointerType.Touch, timeMillis = 520)
        assertEquals(1, reads)
    }
}
