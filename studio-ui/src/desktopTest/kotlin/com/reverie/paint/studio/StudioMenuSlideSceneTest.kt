// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.CanvasEditAction
import com.reverie.paint.model.GestureAction
import com.reverie.paint.model.GestureConfig
import com.reverie.paint.model.GestureTrigger
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.QuickAction
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.home.StudioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioMenuSlideSceneTest {
    private val first = CanvasEditAction.Shortcut(QuickAction.ROTATE_CW)
    private val state = StudioState().apply {
        document = StudioDocument(900, 700, listOf(StudioLayer(1L, "Ink", true, false, 255)), 0, false, true, true)
        appearance.speed = UiAnimationSpeed.OFF
        sampling.longPressEnabled = false
        canvasMenu.save(
            listOf(
                first, CanvasEditAction.Shortcut(QuickAction.FLIP_V),
                CanvasEditAction.Shortcut(QuickAction.ZOOM_IN), CanvasEditAction.Shortcut(QuickAction.UNDO),
            ),
        )
    }
    private val menu get() = state.canvasMenu
    private val start = Offset(448f, 352f)
    private val slide = GestureConfig().withMapping(
        GestureAction.QUICK_MENU, GestureTrigger.SINGLE_FINGER_TOUCH_SLIDE,
    ).first
    private val actions = mutableListOf<CanvasEditAction>()
    private val commands = mutableListOf<Command>()
    private var downs = 0
    private var ups = 0
    private var time = 0L
    private val input = object : CanvasInput {
        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) { downs++ }
        override fun move(
            x: Float, y: Float, pressure: Float, time: Long,
            isStylus: Boolean, tilt: PenTilt,
        ) = Unit
        override fun cancel() = Unit
        override fun up() { ups++ }
        override fun canvasEditCapabilities(result: (Boolean, Int) -> Unit) = fail("No clipboard slots")
    }

    private fun scene(config: GestureConfig = slide, density: Float = 1f, test: ImageComposeScene.() -> Unit) {
        state.sampling.multiFinger = config
        val scene = ImageComposeScene(900, 700, Density(density), coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state, painting = true) {
                Box {
                    StudioCanvas(
                        state, input, {}, Modifier.padding(start = 40.dp, top = 24.dp),
                        onCommand = { commands += it },
                        onMenuAction = { action ->
                            actions += action
                            state.executeCanvasAction(action, { commands += it }, { fail("Unexpected layer edit") })
                        },
                    )
                    StudioCanvasEditMenu(state, { commands += it }, {})
                }
            }
        }
        try {
            scene.frames()
            scene.test()
        } finally {
            scene.close()
        }
    }

    // Compose the popup and run its focus effects before sending another pointer frame.
    private fun ImageComposeScene.frames() {
        repeat(4) {
            Snapshot.sendApplyNotifications()
            time += 16L
            render(time * 1_000_000L).close()
        }
    }

    private fun ImageComposeScene.assertFirstSlotVisible() {
        val label = runBlocking { getString(first.titleRes) }
        fun contains(node: SemanticsNode): Boolean =
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
                node.children.any(::contains)
        assertTrue(semanticsOwners.any { contains(it.rootSemanticsNode) }, label)
    }

    private fun finger(id: Long, position: Offset, down: Boolean = true, type: PointerType = PointerType.Touch) =
        ComposeScenePointer(PointerId(id), position, down, type)

    private fun ImageComposeScene.point(
        event: PointerEventType, up: Float = 0f, type: PointerType = PointerType.Touch,
    ) {
        val down = event != PointerEventType.Release
        val pointer = finger(1, start - Offset(0f, up), down, type)
        sendPointerEvent(
            event, listOf(pointer), timeMillis = time,
            buttons = PointerButtons(isPrimaryPressed = type == PointerType.Mouse && down),
            button = if (type == PointerType.Mouse && event != PointerEventType.Move) PointerButton.Primary else null,
        )
        frames()
    }

    @Test fun popupKeepsTheCanvasContactAndUpwardReleaseExecutesTheCustomFirstSlotOnce() = scene {
        point(PointerEventType.Press)
        assertTrue(menu.visible && menu.sliding)
        assertEquals(start, menu.anchor)
        assertEquals(-1, menu.hoverIndex)
        assertFirstSlotVisible()
        point(PointerEventType.Move, 56f)
        assertEquals(0, menu.hoverIndex)
        assertTrue(actions.isEmpty())
        point(PointerEventType.Release, 56f)
        assertEquals(listOf<CanvasEditAction>(first), actions)
        assertFalse(menu.visible || menu.sliding || state.keyboard.contact)
        assertEquals(-1, menu.hoverIndex)
        assertEquals(0, downs + ups)
        assertEquals(listOf(Command.RotateRight), commands)
    }

    @Test fun cancelledSlideDoesNotFireOnDelayedReleaseOrCaptureTheNextStroke() = scene {
        point(PointerEventType.Press)
        point(PointerEventType.Move, 70f)
        assertEquals(0, menu.hoverIndex)
        state.keyboard.cancel()
        frames()
        assertFalse(menu.visible || menu.sliding || state.keyboard.contact)
        point(PointerEventType.Release, 70f)
        assertTrue(actions.isEmpty() && commands.isEmpty())
        assertEquals(0, downs + ups)
        draw(PointerType.Stylus)
    }

    @Test fun separatelyPersistedLongPressTakesPrecedenceOverLegacySlide() = scene {
        state.sampling.longPressAction = CanvasLongPress.QuickMenu
        draw(PointerType.Touch)
    }

    @Test fun exactThresholdAtHighDensityLeavesAnInteractivePopupWithKeyboardFocus() = scene(density = 1.5f) {
        point(PointerEventType.Press)
        point(PointerEventType.Move, 72f)
        assertEquals(-1, menu.hoverIndex)
        point(PointerEventType.Release, 72f)
        assertTrue(menu.visible)
        assertFalse(menu.sliding || state.keyboard.contact)
        assertFirstSlotVisible()
        assertTrue(actions.isEmpty() && commands.isEmpty())
        sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyDown))
        sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyUp))
        frames()
        assertFalse(menu.visible)
        assertEquals(0, downs + ups)
    }

    @Test fun returningToTheDeadZoneClearsTheHighlightWithoutCommitting() = scene {
        point(PointerEventType.Press)
        point(PointerEventType.Move, 70f)
        assertEquals(0, menu.hoverIndex)
        point(PointerEventType.Move, 20f)
        assertEquals(-1, menu.hoverIndex)
        point(PointerEventType.Release, 20f)
        assertTrue(menu.visible && !menu.sliding)
        assertTrue(actions.isEmpty() && commands.isEmpty())
        assertEquals(0, downs + ups)
    }

    @Test fun addingASecondFingerCancelsTheHighlightedSlotThroughStaggeredLifts() = scene {
        point(PointerEventType.Press)
        point(PointerEventType.Move, 60f)
        assertEquals(0, menu.hoverIndex)
        val firstPoint = start - Offset(0f, 60f)
        val secondPoint = start + Offset(250f, 0f)
        for (pressed in listOf(true, false)) {
            sendPointerEvent(
                if (pressed) PointerEventType.Press else PointerEventType.Release,
                listOf(finger(1, firstPoint), finger(2, secondPoint, pressed)), timeMillis = time,
            )
            frames()
            assertFalse(menu.visible || menu.sliding)
            assertEquals(-1, menu.hoverIndex)
        }
        point(PointerEventType.Release, 60f)
        assertTrue(actions.isEmpty())
        assertEquals(0, downs + ups)
        assertFalse(state.keyboard.contact)
    }

    private fun ImageComposeScene.draw(type: PointerType) {
        val before = downs
        point(PointerEventType.Press, type = type)
        assertFalse(menu.visible || menu.sliding)
        point(PointerEventType.Move, 60f, type)
        point(PointerEventType.Release, 60f, type)
        assertEquals(before + 1, downs)
        assertEquals(downs, ups)
        assertFalse(menu.visible || menu.sliding)
        assertTrue(actions.isEmpty() && commands.isEmpty())
    }

    @Test fun ordinaryTouchStillDrawsByDefault() = scene(GestureConfig()) {
        draw(PointerType.Touch)
    }

    @Test fun olderDuplicateBindingKeepsTheFirstThreeFingerShortcut() {
        val duplicate = GestureConfig().withTriggerMapping(
            GestureTrigger.SINGLE_FINGER_TOUCH_SLIDE, GestureAction.QUICK_MENU,
        )
        scene(duplicate) { draw(PointerType.Touch) }
    }

    @Test fun slideOnlyInterceptsTouchAndLeavesMouseAndPenStrokesAlone() = scene {
        draw(PointerType.Mouse)
        draw(PointerType.Stylus)
    }
}
