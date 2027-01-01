// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.scene.ComposeScenePointer
import com.reverie.paint.model.GestureAction
import com.reverie.paint.model.GestureTrigger
import com.reverie.paint.model.PenTilt
import kotlin.test.*

class StudioMultiTapSceneTest {
    private val state = StudioState().apply {
        document = StudioDocument(900, 700, listOf(StudioLayer(1, "Ink", true, false, 255)), 0, false, true, true)
    }
    private val commands = mutableListOf<Command>()
    private val input = object : CanvasInput {
        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) = Unit
        override fun move(
            x: Float, y: Float, pressure: Float, time: Long,
            isStylus: Boolean, tilt: PenTilt,
        ) = Unit
        override fun cancel() = Unit
        override fun up() = fail("A contact group must not commit a stroke")
    }

    private fun scene(block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(900, 700) { StudioCanvas(state, input, {}, onCommand = { commands += it }) }
        try {
            scene.render(0L).close()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun bind(trigger: GestureTrigger, action: GestureAction) {
        state.sampling.multiFinger = state.sampling.multiFinger.withTriggerMapping(trigger, action)
    }

    @Test fun smallJitterAndAnUnevenLiftUndoWithoutAnyViewportWrites() = scene {
        val before = state.viewport.view
        fun finger(id: Long, x: Float, y: Float, down: Boolean = true) =
            ComposeScenePointer(PointerId(id), Offset(x, y), down, PointerType.Touch)
        val a = finger(1, 310f, 280f)
        val b = finger(2, 510f, 280f)
        sendPointerEvent(PointerEventType.Press, listOf(a), timeMillis = 0)
        sendPointerEvent(PointerEventType.Press, listOf(a, b), timeMillis = 10)
        val c = finger(1, 312f, 281f)
        val d = finger(2, 514f, 284f)
        sendPointerEvent(PointerEventType.Move, listOf(c, d), timeMillis = 24)
        assertEquals(before, state.viewport.view)
        sendPointerEvent(PointerEventType.Release, listOf(c, finger(2, 514f, 284f, false)), timeMillis = 40)
        sendPointerEvent(PointerEventType.Move, listOf(finger(1, 315f, 281f)), timeMillis = 50)
        assertEquals(before, state.viewport.view)
        sendPointerEvent(PointerEventType.Release, listOf(finger(1, 315f, 280f, false)), timeMillis = 72)
        assertEquals(listOf(Command.Undo), commands)
        assertEquals(before, state.viewport.view)
    }

    private fun ImageComposeScene.tap(count: Int, end: Long, beforeRelease: () -> Unit = {}) {
        fun finger(id: Int, down: Boolean) = ComposeScenePointer(
            PointerId(id.toLong()), Offset(240f + 40f * id, 260f), down, PointerType.Touch,
        )
        for (n in 1..count) sendPointerEvent(
            PointerEventType.Press, (1..n).map { finger(it, true) }, timeMillis = end - 100 + n * 10,
        )
        beforeRelease()
        for (n in count downTo 1) sendPointerEvent(
            PointerEventType.Release, (1..n).map { finger(it, it != n) }, timeMillis = end - (n - 1) * 10,
        )
    }

    @Test fun longPressMenuUsesTheInitialCenterAndCannotBecomeATap() = scene {
        bind(GestureTrigger.TWO_FINGER_TAP, GestureAction.NONE)
        bind(GestureTrigger.TWO_FINGER_LONG_PRESS, GestureAction.QUICK_MENU)
        val sequence = state.keyboard.multiTap
        tap(2, 200) {
            val hold = assertNotNull(sequence.hold)
            sequence.fireHold(hold, input, commands::add)
            assertTrue(state.canvasMenu.visible)
            assertEquals(state.layerHit.origin + Offset(300f, 260f), state.canvasMenu.anchor)
            state.canvasMenu.dismiss()
            sequence.fireHold(hold, input, commands::add)
        }
        assertFalse(state.canvasMenu.visible)
        bind(GestureTrigger.THREE_FINGER_TAP, GestureAction.NONE)
        bind(GestureTrigger.THREE_FINGER_LONG_PRESS, GestureAction.CLEAR_LAYER)
        tap(3, 500) {
            val hold = assertNotNull(sequence.hold)
            assertEquals(3, hold.fingers)
            sequence.fireHold(hold, input, commands::add)
        }
        assertEquals(listOf(Command.Clear), commands)
    }

    @Test fun disabledLongPressDoesNotBlockContinuousHistoryOrSurviveCancellation() = scene {
        val sequence = state.keyboard.multiTap
        bind(GestureTrigger.TWO_FINGER_LONG_PRESS, GestureAction.QUICK_MENU)
        tap(2, 100) {
            sequence.fireHold(assertNotNull(sequence.hold), input, commands::add)
            assertNull(sequence.hold)
            assertFalse(state.history.session.needsCounts)
        }
        assertTrue(commands.isEmpty())
        state.document = state.document.copy(canUndo = true)
        tap(2, 300) {
            val hold = assertNotNull(sequence.hold)
            assertEquals(GestureAction.UNDO, hold.action)
            sequence.fireHold(hold, input, commands::add)
            assertTrue(state.history.session.needsCounts)
            assertTrue(hold.repeating)
            state.keyboard.cancel()
            sequence.fireHold(hold, input, commands::add)
        }
        state.sampling.continuousUndo = false
        tap(2, 400) { assertNull(sequence.hold) }
        tap(3, 600) { assertNull(sequence.hold) }
        state.sampling.continuousUndo = true
        tap(3, 800) {
            val hold = assertNotNull(sequence.hold)
            sequence.fireHold(hold, input, commands::add)
            sequence.fireHold(hold, input, commands::add)
        }
        assertEquals(listOf(Command.Undo, Command.Undo, Command.Redo, Command.Redo, Command.Redo), commands)
        assertFalse(state.canvasMenu.visible)
    }

    @Test fun quickPinchUsesTheSelectedActionOnlyAfterBothFingersLift() = scene {
        fun pinch(start: Long) {
            fun send(type: PointerEventType, elapsed: Long, spread: Float, remaining: Int) {
                val count = if (remaining == 0 || elapsed == 0L) 1 else 2
                sendPointerEvent(type, (1..count).map { id ->
                    val center = Offset(400f, 300f)
                    val position = center + Offset(if (id == 1) -spread else spread, 0f)
                    ComposeScenePointer(PointerId(id.toLong()), position, id <= remaining, PointerType.Touch)
                }, timeMillis = start + elapsed)
            }
            val before = commands.size
            send(PointerEventType.Press, 0, 140f, 1)
            send(PointerEventType.Press, 10, 140f, 2)
            send(PointerEventType.Move, 80, 40f, 2)
            assertNull(state.keyboard.multiTap.hold)
            send(PointerEventType.Release, 100, 40f, 1)
            assertEquals(before, commands.size)
            send(PointerEventType.Release, 120, 40f, 0)
        }
        pinch(0)
        bind(GestureTrigger.QUICK_PINCH, GestureAction.RESET_ROTATION)
        pinch(200)
        bind(GestureTrigger.QUICK_PINCH, GestureAction.NONE)
        pinch(400)
        assertEquals(listOf(Command.Fit, Command.ResetRotation), commands)
    }

    @Test fun verticalSlideAdjustsBrushBeforeSwipeAndCapturesTheSurvivingPair() = scene {
        fun swipe(start: Long, slide: Boolean) {
            fun send(type: PointerEventType, time: Long, total: Int, down: Int, dy: Float) {
                sendPointerEvent(type, (1..total).map { id ->
                    val position = Offset(250f + id * 45f, 270f + dy)
                    ComposeScenePointer(PointerId(id.toLong()), position, id <= down, PointerType.Touch)
                }, timeMillis = start + time)
            }
            val view = state.viewport.view
            for (n in 1..3) send(PointerEventType.Press, 10L * n, n, n, 0f)
            send(PointerEventType.Move, 80, 3, 3, 90f)
            assertEquals(slide, state.toolPreview.pinned)
            assertNull(state.keyboard.multiTap.hold)
            send(PointerEventType.Release, 90, 3, 2, 90f)
            assertFalse(state.toolPreview.pinned)
            send(PointerEventType.Move, 110, 2, 2, 100f)
            send(PointerEventType.Move, 130, 2, 2, 125f)
            assertEquals(view, state.viewport.view)
            send(PointerEventType.Release, 140, 2, 1, 125f)
            assertFalse(state.canvasMenu.visible)
            send(PointerEventType.Release, 150, 1, 0, 125f)
        }
        state.diameter = 40f
        swipe(0, true)
        assertEquals(20f, state.diameter, .01f)
        assertFalse(state.canvasMenu.visible)
        state.sampling.brushSlideAdjustEnabled = false
        swipe(200, false)
        assertTrue(state.canvasMenu.visible)
        assertNull(state.canvasMenu.anchor)
        state.canvasMenu.dismiss()
        bind(GestureTrigger.THREE_FINGER_SWIPE_DOWN, GestureAction.NONE)
        swipe(400, false)
        assertFalse(state.canvasMenu.visible)
        bind(GestureTrigger.THREE_FINGER_SWIPE_DOWN, GestureAction.FLIP_CANVAS_V)
        swipe(600, false)
        assertEquals(20f, state.diameter, .01f)
        assertEquals(listOf(Command.FlipVertical), commands)
    }

    @Test fun peakCountFiresOnceWhenAllFingersLift() = scene {
        tap(2, 200) { assertTrue(commands.isEmpty()) }
        tap(3, 400)
        tap(4, 600)
        assertTrue(state.zenMode)
        tap(4, 800)
        assertFalse(state.zenMode)
        assertEquals(listOf(Command.Undo, Command.Redo), commands)
    }

    @Test fun singleTapSuppressesDoubleUntilUnboundAndPairsDoNotOverlap() = scene {
        bind(GestureTrigger.TWO_FINGER_DOUBLE_TAP, GestureAction.FLIP_CANVAS_H)
        tap(2, 200)
        tap(2, 400)
        assertEquals(listOf(Command.Undo, Command.Undo), commands)
        bind(GestureTrigger.TWO_FINGER_TAP, GestureAction.NONE)
        commands.clear()
        tap(2, 600)
        tap(2, 950)
        assertTrue(commands.isEmpty())
        tap(2, 1299)
        tap(2, 1450)
        assertEquals(listOf(Command.Mirror), commands)
        tap(2, 1600)
        assertEquals(listOf(Command.Mirror, Command.Mirror), commands)
    }

    @Test fun mismatchedCountsFocusLossAndRebindingInvalidatePreviousLift() = scene {
        bind(GestureTrigger.TWO_FINGER_TAP, GestureAction.NONE)
        bind(GestureTrigger.THREE_FINGER_TAP, GestureAction.NONE)
        bind(GestureTrigger.TWO_FINGER_DOUBLE_TAP, GestureAction.FIT_CANVAS)
        bind(GestureTrigger.THREE_FINGER_DOUBLE_TAP, GestureAction.RESET_ROTATION)
        tap(2, 200)
        tap(3, 320)
        tap(2, 440)
        tap(3, 560)
        state.cancelShortcutInput()
        tap(3, 680)
        bind(GestureTrigger.THREE_FINGER_DOUBLE_TAP, GestureAction.FLIP_CANVAS_V)
        tap(3, 800)
        assertTrue(commands.isEmpty())
        tap(3, 920)
        assertEquals(listOf(Command.FlipVertical), commands)
    }

    @Test fun canceledAndDisabledTouchesCannotUndoOrOpenTheMenu() = scene {
        tap(2, 200) { state.cancelShortcutInput() }
        state.toggleTouch()
        tap(2, 400)
        tap(3, 600)
        tap(4, 800)
        assertFalse(state.zenMode)
        assertTrue(commands.isEmpty())
        state.toggleTouch()
        bind(GestureTrigger.FOUR_FINGER_TAP, GestureAction.QUICK_MENU)
        tap(4, 1000)
        assertTrue(state.canvasMenu.visible)
        assertNull(state.canvasMenu.anchor)
    }

    @Test fun eraserAndFourFingerLayerAndViewActionsUseTheirOwnMappings() = scene {
        bind(GestureTrigger.TWO_FINGER_TAP, GestureAction.TOGGLE_ERASER)
        tap(2, 200)
        assertEquals(StudioTool.Eraser, state.tool)
        tap(2, 400)
        assertEquals(StudioTool.Brush, state.tool)
        bind(GestureTrigger.FOUR_FINGER_TAP, GestureAction.NEW_LAYER)
        tap(4, 600)
        bind(GestureTrigger.FOUR_FINGER_TAP, GestureAction.LOCK_VIEW)
        tap(4, 800)
        assertEquals(listOf(Command.AddLayer, Command.LockView), commands)
    }
}
