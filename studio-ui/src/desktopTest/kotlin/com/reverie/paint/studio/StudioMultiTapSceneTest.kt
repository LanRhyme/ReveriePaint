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
import kotlin.test.*

class StudioMultiTapSceneTest {
    private val state = StudioState().apply {
        document = StudioDocument(900, 700, listOf(StudioLayer(1, "Ink", true, false, 255)), 0, false, true, true)
    }
    private val commands = mutableListOf<Command>()
    private val input = object : CanvasInput {
        override fun down(x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long, density: Float) = Unit
        override fun move(x: Float, y: Float, pressure: Float, time: Long) = Unit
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
