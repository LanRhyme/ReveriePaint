// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.scene.ComposeScenePointer
import com.reverie.paint.model.GestureAction
import com.reverie.paint.model.GestureTrigger
import com.reverie.paint.model.PenTilt
import kotlin.test.*

class StudioPenOnlySceneTest {
    private val state = StudioState().apply {
        document = StudioDocument(800, 600, listOf(StudioLayer(1L, "Ink", true, false, 255)), 0, true, false, true)
        penOnlyMode = true
        penModeSingleFingerPanEnabled = true
        sampling.longPressAction = CanvasLongPress.None
        sampling.doubleTapAction = CanvasDoubleTap.None
    }
    private val view get() = state.viewport.view
    private val starts = mutableListOf<Pair<StudioTool, Boolean>>()
    private val commands = mutableListOf<Command>()
    private var moves = 0
    private var ends = 0
    private var cancels = 0
    private var picks = 0
    private var selected: Offset? = null
    private val input = object : CanvasInput {
        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) {
            starts += tool to isStylus
        }
        override fun move(
            x: Float, y: Float, pressure: Float, time: Long,
            isStylus: Boolean, tilt: PenTilt,
        ) { moves++ }
        override fun cancel() { cancels++ }
        override fun up() { ends++ }
        override fun upForDoubleTap(): CanvasTap = fail("An empty tap cannot roll back a stroke")
        override fun longPressPick(x: Float, y: Float) { picks++ }
        override fun selectLayerAtPoint(anchor: Offset, x: Float, y: Float) { selected = anchor }
    }

    private fun scene(block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(800, 600) { StudioCanvas(state, input, {}, onCommand = { commands += it }) }
        try {
            scene.render(0L).close()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun finger(
        x: Int, id: Long = 1, down: Boolean = true, type: PointerType = PointerType.Touch,
    ) = ComposeScenePointer(PointerId(id), Offset(x.toFloat(), 300f), down, type)

    private fun ImageComposeScene.send(event: PointerEventType, time: Long, vararg points: ComposeScenePointer) {
        val mouse = points.singleOrNull()?.type == PointerType.Mouse
        sendPointerEvent(
            event, points.toList(), timeMillis = time,
            buttons = PointerButtons(isPrimaryPressed = mouse && event != PointerEventType.Release),
            button = if (mouse && event != PointerEventType.Move) PointerButton.Primary else null,
        )
    }

    private fun ImageComposeScene.drag(time: Long, type: PointerType = PointerType.Touch) {
        send(PointerEventType.Press, time, finger(300, type = type))
        send(PointerEventType.Move, time + 20, finger(340, type = type))
        send(PointerEventType.Release, time + 40, finger(340, down = false, type = type))
    }

    private fun ImageComposeScene.tap(time: Long) {
        send(PointerEventType.Press, time, finger(300))
        send(PointerEventType.Release, time + 30, finger(300, down = false))
    }

    private fun noInk() {
        assertTrue(starts.isEmpty(), starts.toString())
        assertEquals(0, moves + ends)
        assertFalse(state.keyboard.contact)
        assertNull(state.keyboard.pendingPress)
    }

    @Test fun fingerPanCoversDrawingSelectionAndTapToolsWithoutTriggeringTheirEdits() = scene {
        val tools = listOf(
            StudioTool.Brush, StudioTool.Eraser, StudioTool.Smudge, StudioTool.Liquify, StudioTool.Line,
            StudioTool.Select, StudioTool.Lasso, StudioTool.MagicWand, StudioTool.Fill, StudioTool.EncloseFill,
            StudioTool.RadialGradient, StudioTool.Picker, StudioTool.Text, StudioTool.Measure,
        )
        for ((index, tool) in tools.withIndex()) {
            state.tool = tool
            val pan = view.panX
            drag(100L * index)
            assertEquals(pan + 40f, view.panX, tool.name)
            assertEquals(0f, view.panY)
            noInk()
        }
        state.tool = StudioTool.Move
        val initial = view
        drag(1800)
        assertEquals(initial, view)
        noInk()
    }

    @Test fun disabledSingleFingerPanStillAllowsHandAndZoomTools() = scene {
        state.penModeSingleFingerPanEnabled = false
        drag(10)
        assertEquals(0f, view.panX)
        state.tool = StudioTool.Hand
        drag(100)
        assertEquals(40f, view.panX)
        state.tool = StudioTool.Zoom
        tap(200)
        assertTrue(view.zoom > 1f)
        noInk()
    }

    @Test fun holdSlopSuppressesJitterAndLiftNeverCompletesAPendingStroke() = scene {
        state.sampling.longPressAction = CanvasLongPress.Eyedropper
        tap(10)
        noInk()
        send(PointerEventType.Press, 100, finger(300))
        assertNotNull(state.keyboard.pendingPress)
        send(PointerEventType.Move, 110, finger(301))
        assertEquals(0f, view.panX)
        send(PointerEventType.Move, 120, finger(341))
        assertNull(state.keyboard.pendingPress)
        assertEquals(40f, view.panX)
        send(PointerEventType.Release, 130, finger(361, down = false))
        assertEquals(40f, view.panX)
        noInk()
    }

    @Test fun penOnlyLongPressStillSamplesColorWithSingleFingerPanOff() = scene {
        state.penModeSingleFingerPanEnabled = false
        state.sampling.longPressAction = CanvasLongPress.Eyedropper
        state.sampling.sensitivity = 5
        send(PointerEventType.Press, 100, finger(300))
        val start = System.nanoTime()
        while (picks == 0 && System.nanoTime() - start < 3_000_000_000L) {
            Thread.sleep(15)
            render(System.nanoTime() - start).close()
        }
        assertEquals(1, picks)
        send(PointerEventType.Release, 900, finger(300, down = false))
        assertEquals(1, ends)
        assertTrue(starts.isEmpty())
        assertFalse(state.keyboard.contact)
    }

    @Test fun doubleTapSelectsALayerWithNoInkToUndoAndFocusLossResetsThePair() = scene {
        state.sampling.doubleTapAction = CanvasDoubleTap.SelectLayer
        tap(100)
        state.cancelShortcutInput()
        tap(200)
        assertNull(selected)
        tap(300)
        assertEquals(Offset(300f, 300f), selected)
        assertTrue(commands.isEmpty())
        noInk()
    }

    @Test fun twoFingersStillUndoAndPinchButTouchDisabledStopsBoth() = scene {
        state.penModeSingleFingerPanEnabled = false
        state.sampling.longPressAction = CanvasLongPress.Eyedropper
        fun pair(time: Long, end: Int) {
            send(PointerEventType.Press, time, finger(300))
            send(PointerEventType.Press, time + 10, finger(300), finger(500, 2))
            send(PointerEventType.Move, time + 20, finger(300), finger(end, 2))
            send(PointerEventType.Release, time + 30, finger(300), finger(end, 2, false))
            send(PointerEventType.Release, time + 40, finger(300, down = false))
        }
        pair(100, 500)
        assertEquals(listOf(Command.Undo), commands)
        pair(200, 560)
        assertEquals(1.3f, view.zoom, .001f)
        val initial = view
        state.toggleTouch()
        pair(300, 500)
        pair(400, 560)
        assertEquals(initial, view)
        assertEquals(listOf(Command.Undo), commands)
        noInk()
    }

    @Test fun slideMenuWinsOverPanningWhileTouchIsEnabled() = scene {
        state.sampling.multiFinger = state.sampling.multiFinger.withMapping(
            GestureAction.QUICK_MENU, GestureTrigger.SINGLE_FINGER_TOUCH_SLIDE,
        ).first
        drag(100)
        assertTrue(state.canvasMenu.visible)
        assertFalse(state.canvasMenu.sliding)
        state.canvasMenu.dismiss()
        state.toggleTouch()
        drag(200)
        assertFalse(state.canvasMenu.visible)
        assertEquals(0f, view.panX)
        noInk()
    }

    @Test fun restingFingerYieldsToAnIncomingPenWithoutFirstPaintingOrFinishingATap() = scene {
        state.sampling.longPressAction = CanvasLongPress.Eyedropper
        val palm = finger(320)
        fun pen(x: Int, pressed: Boolean = true) = finger(x, 2, pressed, PointerType.Stylus)
        send(PointerEventType.Press, 10, palm)
        assertNotNull(state.keyboard.pendingPress)
        send(PointerEventType.Press, 20, palm, pen(440))
        assertNull(state.keyboard.pendingPress)
        send(PointerEventType.Move, 30, palm, pen(460))
        send(PointerEventType.Release, 40, palm, pen(460, false))
        send(PointerEventType.Release, 50, finger(320, down = false))
        assertEquals(listOf(StudioTool.Brush to true), starts)
        assertEquals(1, moves)
        assertEquals(1, ends)
        assertEquals(0f, view.panX)
    }

    @Test fun penStartsBeforeAPendingFingerCanTriggerTheLongPressPicker() = scene {
        state.penOnlyMode = false
        state.sampling.longPressAction = CanvasLongPress.Eyedropper
        val palm = finger(320)
        val pen = finger(440, 2, type = PointerType.Stylus)
        send(PointerEventType.Press, 10, palm)
        assertNotNull(state.keyboard.pendingPress)
        send(PointerEventType.Press, 20, palm, pen)
        assertNull(state.keyboard.pendingPress)
        assertEquals(listOf(StudioTool.Brush to true), starts)
        send(PointerEventType.Release, 30, finger(320, down = false), pen)
        assertEquals(0, ends)
        send(PointerEventType.Release, 40, finger(440, 2, false, PointerType.Stylus))
        assertEquals(1, ends)
        assertEquals(0, picks)
    }

    @Test fun penTakesOverATouchSeedAndTheRestingFingerCannotCommitIt() = scene {
        state.penOnlyMode = false
        fun pen(x: Int, pressed: Boolean = true) = finger(x, 2, pressed, PointerType.Stylus)
        var time = 0L
        fun event(type: PointerEventType, vararg points: ComposeScenePointer) {
            time += 10
            send(type, time, *points)
        }
        for (tool in listOf(StudioTool.Fill, StudioTool.MagicWand, StudioTool.SelectSimilar)) {
            state.tool = tool
            fun tolerance() = if (tool == StudioTool.Fill) state.sampling.fill.tolerance else state.selectionOptions.tolerance
            for (preview in listOf(false, true)) {
                val original = tolerance()
                val before = ends
                val cancelled = cancels
                starts.clear()
                event(PointerEventType.Press, finger(320))
                if (preview) {
                    event(PointerEventType.Move, finger(332))
                    event(PointerEventType.Move, finger(357))
                    assertEquals(original + 10, tolerance())
                }
                val palm = finger(if (preview) 357 else 320)
                event(PointerEventType.Press, palm, pen(440))
                assertEquals(listOf(tool to false, tool to true), starts)
                assertEquals(cancelled + 1, cancels)
                assertEquals(original, tolerance())
                assertFalse(state.toleranceDrag.visible)
                event(PointerEventType.Move, palm, pen(452))
                event(PointerEventType.Move, palm, pen(457))
                assertEquals(original + 2, tolerance())
                event(PointerEventType.Release, palm, pen(457, false))
                assertEquals(before + 1, ends)
                event(PointerEventType.Release, finger(320, down = false))
                assertEquals(before + 1, ends)
                assertEquals(original + 2, tolerance())
                assertFalse(state.toleranceDrag.active)
            }
        }
    }

    @Test fun mousePenAndEraserStillDrawAndDisablingPenModeRestoresFingerInk() = scene {
        state.penModeSingleFingerPanEnabled = false
        drag(10, PointerType.Mouse)
        drag(100, PointerType.Stylus)
        drag(200, PointerType.Eraser)
        state.penOnlyMode = false
        drag(300)
        assertEquals(
            listOf(
                StudioTool.Brush to false, StudioTool.Brush to true,
                StudioTool.Eraser to true, StudioTool.Brush to false,
            ),
            starts,
        )
        assertEquals(4, ends)
        assertEquals(4, moves)
    }
}
