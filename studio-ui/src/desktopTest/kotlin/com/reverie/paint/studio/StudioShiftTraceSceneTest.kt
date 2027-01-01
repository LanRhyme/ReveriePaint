// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(
    androidx.compose.ui.ExperimentalComposeUiApi::class,
    androidx.compose.ui.InternalComposeUiApi::class,
)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.semantics.*
import com.reverie.paint.document.*
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.Point2D
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt
import kotlin.test.*

class StudioShiftTraceSceneTest {
    private val calls = mutableListOf<Boolean>()
    private val requests = mutableListOf<Pair<Long, Int>>()
    private val keys = listOf(RasterKeyframe(0), RasterKeyframe(5), RasterKeyframe(8))
    private val timeline = RasterTimeline(12, 0, 8, 5, listOf(RasterTrack(0, keys)))
    private val proxy = ImageBitmap(12, 8).also {
        Canvas(it).drawRect(5f, 3f, 7f, 5f, Paint().apply { color = Color.Black })
    }
    private val state = StudioState().also { studio ->
        val layer = StudioLayer(31, "Ink", true, false, 255)
        studio.document = StudioDocument(120, 80, listOf(layer), 0, false, false, false)
        studio.tool = StudioTool.Brush
        studio.animation.timeline = timeline
        studio.animation.onEdit = { fail("Reference adjustment edited the timeline") }
        studio.animation.onShiftTrace = { calls.add(it) }
        studio.animation.onShiftFrame = { id, time, ready ->
            requests += id to time
            ready(proxy)
        }
        studio.animation.onionSettings = OnionSettings(opacity = 255, tint = 100)
    }
    private val animation get() = state.animation
    private val strokes = mutableListOf<StudioTool>()
    private val input = object : CanvasInput {
        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) {
            strokes.add(tool)
        }

        override fun move(
            x: Float, y: Float, pressure: Float, time: Long,
            isStylus: Boolean, tilt: PenTilt,
        ) = Unit
        override fun up() = Unit
        override fun cancel() = Unit
    }

    private fun label(id: StringResource) = runBlocking { getString(id) }

    private fun Panel.activate(id: StringResource) {
        val value = label(id)
        val target = control {
            it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == value } == true ||
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true
        }
        val button = generateSequence(target) { it.parent }.first { SemanticsActions.OnClick in it.config }
        assertTrue(button.config[SemanticsActions.OnClick].action?.invoke() == true, value)
        settleDialog()
    }

    @Test fun compactControlsTargetOneSideResetAndExitWithoutChangingTheOtherSide() {
        Panel(340, 218) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                Column {
                    TimelineShiftButton(state)
                    ShiftTraceControls(state)
                }
            }
        }.use { panel ->
            panel.activate(Res.string.anim_shift_trace)
            assertTrue(animation.tracing)
            animation.shiftTrace = animation.shiftTrace.adjust(2f, 5f)
            panel.settleDialog()
            panel.activate(Res.string.timeline_shift_trace_next)
            assertEquals(ShiftTraceTarget.NEXT, animation.shiftTrace.target)
            animation.shiftTrace = animation.shiftTrace.adjust(-6f, 10f)
            panel.settleDialog()
            panel.activate(Res.string.timeline_shift_trace_align)
            assertEquals(ShiftTraceGestureMode.MOVE_CANVAS, animation.shiftTrace.gestureMode)
            panel.activate(Res.string.timeline_shift_values)
            panel.text(label(Res.string.anim_motion_x))
            panel.activate(Res.string.common_reset)
            assertEquals(ShiftTransform(), animation.shiftTrace.next)
            assertEquals(Point2D(2f, 5f), animation.shiftTrace.previous.translation)
            panel.activate(Res.string.common_done)
            assertEquals(listOf(true, false), calls)
            assertFalse(animation.tracing)
            assertTrue(strokes.isEmpty())
        }
    }

    private fun Panel.sample(x: Float, y: Float): Color {
        val screen = state.viewport.docToScreen(Offset(x, y))
        return pixels()[screen.x.roundToInt(), screen.y.roundToInt()]
    }

    @Test fun transparentProxiesFollowMirroringAndRenderNextThenPreviousWithoutTintingTheCanvas() {
        assertTrue(state.toggleShiftTrace())
        Panel(540, 400) {
            StudioCanvas(state, input, { drawRect(Color.White, size = Size(120f, 80f)) })
        }.use { panel ->
            panel.settleDialog()
            val keys = setOf(31L to 0, 31L to 8)
            assertEquals(keys, requests.toSet())
            val past = panel.sample(60f, 40f)
            assertTrue(past.red > past.green + .35f)
            requests.clear()
            animation.shiftTrace = animation.shiftTrace.adjust(26f, 0f)
            state.viewport.mirror()
            state.viewport.rotateQuarter(true)
            panel.settleDialog()
            val future = panel.sample(60f, 40f)
            val moved = panel.sample(86f, 40f)
            val clear = panel.sample(44f, 40f)
            assertTrue(future.green > future.red + .15f)
            assertTrue(moved.red > moved.green + .35f)
            assertTrue(clear.red > .95f && clear.blue > .95f && clear.green > .95f)
            assertTrue(requests.isEmpty())
            animation.onionSettings = OnionSettings(opacity = 128, tint = 0)
            panel.settleDialog()
            assertTrue(panel.sample(86f, 40f).red in 0.45f..0.55f)
            assertTrue(requests.isEmpty())
            animation.thumbnailRevision++
            panel.settleDialog()
            assertEquals(keys, requests.toSet())
            assertTrue(state.toggleShiftTrace())
            panel.settleDialog()
            assertTrue(panel.sample(60f, 40f).blue > .95f)
            assertSame(timeline, animation.timeline)
        }
    }

    @Test fun aLateResponseFromAnotherDrawingCannotReplaceTheCurrentReference() {
        val replies = mutableMapOf<Int, (ImageBitmap?) -> Unit>()
        animation.onShiftFrame = { _, time, ready -> replies[time] = ready }
        assertTrue(state.toggleShiftTrace())
        Panel(540, 400) {
            StudioCanvas(state, input, { drawRect(Color.White, size = Size(120f, 80f)) })
        }.use { panel ->
            panel.settleDialog()
            val late = replies.getValue(0)
            animation.timeline = timeline.copy(current = 8)
            panel.settleDialog()
            late(proxy)
            panel.settleDialog()
            assertTrue(panel.sample(60f, 40f).blue > .95f)
            replies.getValue(5)(proxy)
            panel.settleDialog()
            assertTrue(panel.sample(60f, 40f).blue < .6f)
        }
    }

    private fun withCanvas(block: (ImageComposeScene) -> Unit) {
        val scene = ImageComposeScene(640, 480) { StudioCanvas(state, input, {}) }
        try {
            repeat(3) {
                Snapshot.sendApplyNotifications()
                scene.render(it * 16_000_000L).close()
            }
            block(scene)
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.drag(button: PointerButton) {
        val from = Offset(300f, 248f)
        val to = from + Offset(32f, -17f)
        val down = PointerButtons(
            isPrimaryPressed = button == PointerButton.Primary, isTertiaryPressed = button == PointerButton.Tertiary,
        )
        sendPointerEvent(PointerEventType.Press, from, type = PointerType.Mouse, buttons = down, button = button)
        sendPointerEvent(PointerEventType.Move, to, type = PointerType.Mouse, buttons = down)
        sendPointerEvent(
            PointerEventType.Release, to, type = PointerType.Mouse, buttons = PointerButtons(), button = button,
        )
    }

    @Test fun mouseAlignmentDoesNotStartInkAndPrimaryDrawingStillReachesTheBrush() {
        assertTrue(state.toggleShiftTrace())
        withCanvas { scene ->
            val before = state.viewport.view
            scene.drag(PointerButton.Tertiary)
            val moved = animation.shiftTrace.previous.translation
            assertEquals(32f / state.viewport.scale, moved.x, .001f)
            assertEquals(-17f / state.viewport.scale, moved.y, .001f)
            for (rotate in listOf(false, true)) {
                scene.sendPointerEvent(
                    PointerEventType.Scroll, Offset(300f, 240f), type = PointerType.Mouse,
                    keyboardModifiers = PointerKeyboardModifiers(isShiftPressed = rotate),
                    scrollDelta = Offset(0f, -1f),
                )
            }
            val aligned = animation.shiftTrace.previous
            assertEquals(1.2f, aligned.scale, .001f)
            assertEquals(5f, aligned.rotation)
            assertEquals(before, state.viewport.view)
            assertTrue(strokes.isEmpty())
            scene.drag(PointerButton.Primary)
            assertEquals(listOf(StudioTool.Brush), strokes)
            assertEquals(aligned, animation.shiftTrace.previous)
            animation.shiftTrace = animation.shiftTrace.copy(gestureMode = ShiftTraceGestureMode.MOVE_CANVAS)
            scene.drag(PointerButton.Tertiary)
            assertEquals(before.panX + 32f, state.viewport.view.panX)
            assertEquals(aligned, animation.shiftTrace.previous)
            assertFalse(state.keyboard.contact)
        }
    }

    @Test fun pinchAdjustsTheGhostWhileTouchDisableAndCanvasModeTakePrecedence() {
        assertTrue(state.toggleShiftTrace())
        state.penOnlyMode = true
        withCanvas { scene ->
            fun pointer(id: Long, x: Float, down: Boolean = true) =
                ComposeScenePointer(PointerId(id), Offset(x, 240f), down, PointerType.Touch)
            var time = 0L
            fun pinch() {
                time += 100L
                scene.sendPointerEvent(PointerEventType.Press, listOf(pointer(1, 240f)), timeMillis = time + 10L)
                scene.sendPointerEvent(
                    PointerEventType.Press, listOf(pointer(1, 240f), pointer(2, 400f)), timeMillis = time + 20L,
                )
                scene.sendPointerEvent(
                    PointerEventType.Move, listOf(pointer(1, 224f), pointer(2, 416f)), timeMillis = time + 30L,
                )
                scene.sendPointerEvent(
                    PointerEventType.Release, listOf(pointer(1, 224f), pointer(2, 416f, false)),
                    timeMillis = time + 40L,
                )
                scene.sendPointerEvent(
                    PointerEventType.Release, listOf(pointer(1, 224f, false)), timeMillis = time + 50L,
                )
            }
            val view = state.viewport.view
            state.toggleTouch()
            pinch()
            assertEquals(ShiftTransform(), animation.shiftTrace.previous)
            state.toggleTouch()
            pinch()
            assertEquals(1.2f, animation.shiftTrace.previous.scale, .001f)
            assertEquals(view, state.viewport.view)
            animation.shiftTrace = animation.shiftTrace.copy(gestureMode = ShiftTraceGestureMode.MOVE_CANVAS)
            pinch()
            assertTrue(state.viewport.view.zoom > view.zoom)
            assertEquals(1.2f, animation.shiftTrace.previous.scale, .001f)
            assertTrue(strokes.isEmpty())
        }
    }
}
