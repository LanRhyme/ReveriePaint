// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import com.reverie.paint.model.PenTilt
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
    private var cancelled = 0
    private var picked: Offset? = null
    private var reads = 0
    private var eligible = 0
    private val tilts = mutableListOf<PenTilt>()
    private val positions = mutableListOf<Offset>()
    private val times = mutableListOf<Long>()
    private var history: ((TabletMotionSink) -> Unit)? = null
    private val tools = mutableListOf<StudioTool>()
    private var inverted = false
    private var axes = PenTilt.Upright
    private val tablet = object : TabletPressureSource {
        override fun pressure(event: PointerEvent): Float? {
            reads++
            assertSame(surface, (event.nativeEvent as MouseEvent).component)
            return current
        }
        override fun matchedTilt() = axes
        override fun matchedEraser() = inverted
        override fun replayMotion(sink: TabletMotionSink) {
            history?.invoke(sink)
        }
    }
    private val input = object : CanvasInput {
        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) {
            positions += Offset(x, y)
            times += time
            tilts += tilt
            tools += tool
            stylus += isStylus
            pressures += pressure
        }
        override fun move(x: Float, y: Float, pressure: Float, time: Long, isStylus: Boolean, tilt: PenTilt) {
            positions += Offset(x, y)
            times += time
            tilts += tilt
            stylus += isStylus
            pressures += pressure
        }
        override fun up() { ended++ }
        override fun upForDoubleTap(): CanvasTap {
            eligible++
            up()
            return CanvasTap { fail("A pen cannot retract another dab") }
        }
        override fun cancel() { cancelled++ }
        override fun longPressPick(x: Float, y: Float) {
            assertEquals(1, cancelled, "Sampling must follow stroke cancellation")
            picked = Offset(x, y)
        }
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

    private fun assertOriginalSamplePoint() {
        assertEquals(Offset(400f, 236f), state.sampling.samplePoint)
        val doc = FloatArray(2)
        state.viewport.screenToDoc(400f, 236f, doc)
        assertEquals(Offset(doc[0], doc[1]), picked)
    }

    private fun ImageComposeScene.awaitHold() {
        val start = System.nanoTime()
        while (state.awaitingPick && System.nanoTime() - start < 3_000_000_000L) {
            Thread.sleep(12)
            render(System.nanoTime() - start).close()
        }
        assertFalse(state.awaitingPick)
    }

    @Test fun mergedPenMovesUseTheViewportAndRetainTheOriginalTimePressureAndTilt() = scene {
        val view = state.viewport
        view.mirror()
        view.rotateQuarter(true)
        view.pan(37f, -21f)
        val expected = listOf(Offset(400f, 300f), Offset(410f, 270f), Offset(460f, 300f)).map { point ->
            val doc = FloatArray(2)
            view.screenToDoc(point.x, point.y, doc)
            Offset(doc[0], doc[1])
        }
        val tilt = PenTilt.of(7f, -35f, 123f)
        mouse(PointerEventType.Press, .39f, 100)
        history = {
            assertFalse(it.sample(-60f, 0f, 24, .31f, tilt))
            assertFalse(it.sample(-50f, -30f, 27, .4f, tilt))
            assertTrue(it.sample(-50f, -30f, 11, .498f, tilt))
            assertFalse(it.sample(-45f, -30f, 14, .45f, tilt))
            assertFalse(it.sample(-10f, -30f, 6, Float.NaN, tilt))
        }
        mouse(PointerEventType.Move, .25f, 126, 460)
        mouse(PointerEventType.Release, null, 137, 460)
        assertEquals(listOf(.39f, .498f, .25f), pressures)
        assertEquals(expected, positions)
        assertEquals(listOf(100L, 115L, 126L), times)
        assertEquals(listOf(PenTilt.Upright, tilt, PenTilt.Upright), tilts)
        assertTrue(stylus.all { it })
        assertEquals(1, ended)
    }

    @Test fun replayCannotCrossAStrokeBoundaryOrTurnAPickerOrMouseIntoABrush() = scene {
        history = { fail("No pen motion expected") }
        mouse(PointerEventType.Press, .3f, 100)
        mouse(PointerEventType.Move, null, 113, 440)
        mouse(PointerEventType.Release, null, 120, 440)
        mouse(PointerEventType.Press, null, 250)
        mouse(PointerEventType.Move, .4f, 264, 455)
        mouse(PointerEventType.Release, null, 270, 455)
        state.tool = StudioTool.Picker
        mouse(PointerEventType.Press, .71f, 500)
        mouse(PointerEventType.Move, .32f, 530, 440)
        mouse(PointerEventType.Release, null, 552, 440)
        assertEquals(3, ended)
    }

    @Test fun invertedTipAppliesToOneStrokeWithoutTogglingTheToolbarOrForcingAHold() = scene {
        state.penModeStylusEyedropperEnabled = false
        inverted = true
        mouse(PointerEventType.Press, .4f, 10)
        assertEquals(listOf(StudioTool.Eraser), tools)
        assertFalse(state.awaitingPick)
        assertEquals(StudioTool.Brush, state.tool)
        inverted = false
        mouse(PointerEventType.Move, null, 12, 408)
        mouse(PointerEventType.Move, .6f, 14, 416)
        mouse(PointerEventType.Release, null, 16, 416)
        assertEquals(listOf(.4f, .4f, .6f), pressures)
        mouse(PointerEventType.Press, .3f, 21)
        inverted = true
        mouse(PointerEventType.Move, .7f, 24, 438)
        mouse(PointerEventType.Release, null, 26, 438)
        state.sampling.longPressAction = CanvasLongPress.None
        mouse(PointerEventType.Press, null, 700)
        mouse(PointerEventType.Release, null, 720)
        assertEquals(listOf(StudioTool.Eraser, StudioTool.Brush, StudioTool.Brush), tools)
        assertEquals(StudioTool.Brush, state.tool)
        assertEquals(3, ended)
    }

    @Test fun firstPacketWhileWaitingForALongPressCanStillIdentifyThePhysicalEraser() = scene {
        state.penModeStylusEyedropperEnabled = true
        mouse(PointerEventType.Press, null, 10)
        assertTrue(tools.isEmpty())
        inverted = true
        mouse(PointerEventType.Move, .6f, 12, 401)
        assertEquals(listOf(StudioTool.Eraser), tools)
        assertTrue(state.awaitingPick)
        mouse(PointerEventType.Release, null, 22, 401)
        assertEquals(1, ended)
    }

    @Test fun tiltTracksTheMatchedSampleThroughAPendingPressButNeverCrossesToANewMouseStroke() = scene {
        val first = PenTilt.of(-32f, 7f)
        val second = PenTilt.of(0f, 54f)
        mouse(PointerEventType.Press, null, 10)
        axes = first
        mouse(PointerEventType.Move, .6f, 20, 401)
        assertEquals(listOf(first, first), tilts)
        axes = second
        mouse(PointerEventType.Move, null, 24, 415)
        mouse(PointerEventType.Move, .2f, 28, 420)
        mouse(PointerEventType.Release, null, 32, 420)
        assertEquals(listOf(first, first, first, second), tilts)
        state.sampling.longPressAction = CanvasLongPress.None
        mouse(PointerEventType.Press, null, 700)
        mouse(PointerEventType.Move, null, 710, 450)
        mouse(PointerEventType.Release, null, 720, 450)
        assertEquals(listOf(PenTilt.Upright, PenTilt.Upright), tilts.drop(4))
    }

    @Test fun matchedPenStartsInkImmediatelyThenCancelsOnlyThatStrokeBeforeSampling() = scene {
        state.sampling.sensitivity = 5
        state.penModeStylusEyedropperEnabled = true
        assertFalse(state.penOnlyMode)
        mouse(PointerEventType.Press, .4f, 10)
        assertEquals(listOf(.4f), pressures)
        assertTrue(state.awaitingPick)
        mouse(PointerEventType.Move, .6f, 22, 401)
        assertEquals(listOf(.4f, .6f), pressures)
        awaitHold()
        assertOriginalSamplePoint()
        mouse(PointerEventType.Move, .6f, 600, 425)
        assertEquals(Offset(425f, 236f), state.sampling.samplePoint)
        mouse(PointerEventType.Release, null, 625, 425)
        assertEquals(1, ended)
        assertEquals(0, eligible)
    }

    @Test fun latePressureKeepsTheOriginalHoldPointButAStrokeBeyondSlopCannotSample() = scene {
        state.sampling.sensitivity = 5
        state.penModeStylusEyedropperEnabled = true
        mouse(PointerEventType.Press, null, 10)
        mouse(PointerEventType.Move, .5f, 24, 401)
        assertTrue(state.awaitingPick)
        assertEquals(listOf(.5f, .5f), pressures)
        mouse(PointerEventType.Move, .7f, 36, 404)
        assertFalse(state.awaitingPick)
        mouse(PointerEventType.Release, null, 50, 404)
        assertEquals(1, ended)
        assertEquals(0, cancelled)
        mouse(PointerEventType.Press, null, 500)
        mouse(PointerEventType.Move, .3f, 508, 402)
        awaitHold()
        assertOriginalSamplePoint()
        mouse(PointerEventType.Release, null, 801, 402)
    }

    @Test fun stylusEraserAndLiquifyRespectTheSwitchAndAReboundGestureKeepsTheStroke() = scene {
        state.penOnlyMode = true
        state.sampling.sensitivity = 5
        val center = Offset(400f, 300f)
        for (tool in listOf(StudioTool.Brush, StudioTool.Eraser, StudioTool.Smudge, StudioTool.Liquify)) {
            state.tool = tool
            state.penModeStylusEyedropperEnabled = true
            val type = if (tool == StudioTool.Eraser) PointerType.Eraser else PointerType.Stylus
            sendPointerEvent(PointerEventType.Press, center, type = type)
            assertTrue(state.awaitingPick, tool.name)
            sendPointerEvent(PointerEventType.Release, center, type = type)
            assertFalse(state.awaitingPick)
        }
        assertEquals(4, ended)
        state.tool = StudioTool.Brush
        mouse(PointerEventType.Press, .4f, 600)
        state.penModeStylusEyedropperEnabled = false
        awaitHold()
        mouse(PointerEventType.Release, null, 910)
        assertEquals(5, ended)
        assertNull(picked)
        assertEquals(0, cancelled)
    }

    @Test fun onlyRotationCanInterruptThePenIndependentlyOfItsPickerSwitch() = scene {
        state.sampling.sensitivity = 5
        for (action in listOf(CanvasLongPress.QuickMenu, CanvasLongPress.SelectLayer, CanvasLongPress.None)) {
            state.sampling.longPressAction = action
            mouse(PointerEventType.Press, .4f, 200L * action.ordinal)
            assertFalse(state.awaitingPick)
            mouse(PointerEventType.Release, null, 200L * action.ordinal + 10L)
        }
        state.sampling.longPressAction = CanvasLongPress.RotateHold
        mouse(PointerEventType.Press, .6f, 1200)
        assertTrue(state.awaitingPick)
        awaitHold()
        mouse(PointerEventType.Release, null, 1550)
        assertEquals(1, cancelled)
        assertEquals(3, ended)
        assertNull(picked)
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
