// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.scene.ComposeScenePointer
import com.reverie.paint.studio.LocalTabletPressureSource
import com.reverie.paint.studio.TabletPressureSource
import com.reverie.paint.studio.Command
import com.reverie.paint.studio.StudioCanvas
import top.reverienook.revo.ui.RevoTheme

/** Drive the real canvas on the EDT, leaving the worker free to publish intermediate frames. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
internal class DesktopCanvasTouchScene(
    private val session: DesktopSession,
    private val onCommand: (Command) -> Unit = { error("Unexpected gesture $it") },
    tablet: TabletPressureSource? = null,
) {
    private val window = object : WindowInfo { override val isWindowFocused = true }
    private val scene = ImageComposeScene(1050, 580) {
        RevoTheme {
            CompositionLocalProvider(LocalWindowInfo provides window, LocalTabletPressureSource provides tablet) {
                StudioCanvas(session.state, session, session.drawTiles, onCommand = onCommand)
            }
        }
    }
    private var time = 0L

    private fun render() {
        Snapshot.sendApplyNotifications()
        time += 16L
        scene.render(time * 1_000_000L).close()
    }

    private fun finger(id: Long, point: Offset, down: Boolean = true) =
        ComposeScenePointer(PointerId(id), point, down, PointerType.Touch)

    private fun send(type: PointerEventType, vararg fingers: ComposeScenePointer) {
        scene.sendPointerEvent(type, fingers.toList(), timeMillis = time)
        render()
    }

    fun mouseDab(x: Float) {
        repeat(4) { render() }
        session.state.viewport.actualSize()
        render()
        for (pressed in listOf(true, false)) {
            scene.sendPointerEvent(
                if (pressed) PointerEventType.Press else PointerEventType.Release,
                Offset(x, 290f), type = PointerType.Mouse, button = PointerButton.Primary,
                buttons = PointerButtons(isPrimaryPressed = pressed), timeMillis = time,
            )
            render()
        }
    }

    fun beginStroke(endY: Float = 290f) {
        repeat(4) { render() }
        session.state.viewport.actualSize()
        session.state.viewport.mirror()
        render()
        send(PointerEventType.Press, finger(1, Offset(350f, 290f)))
        send(PointerEventType.Move, finger(1, Offset(425f, endY)))
    }

    fun tap(count: Int) {
        hold(count)
        lift(count)
    }

    private fun point(id: Int, pressed: Boolean) = finger(id.toLong(), Offset(300f + id * 40, 290f), pressed)

    fun hold(count: Int) {
        repeat(4) { render() }
        session.state.viewport.actualSize()
        render()
        for (n in 1..count) send(PointerEventType.Press, *(1..n).map { point(it, true) }.toTypedArray())
    }

    fun lift(count: Int) {
        for (n in count downTo 1) send(PointerEventType.Release, *(1..n).map { point(it, it < n) }.toTypedArray())
    }

    fun pinchAndLift() {
        val first = finger(1, Offset(405f, 270f))
        val second = Offset(645f, 310f)
        send(PointerEventType.Press, finger(1, Offset(425f, 290f)), finger(2, Offset(625f, 290f)))
        send(PointerEventType.Move, first, finger(2, second))
        send(PointerEventType.Release, first, finger(2, second, false))
        send(PointerEventType.Move, finger(1, Offset(375f, 230f)))
        send(PointerEventType.Release, finger(1, Offset(375f, 230f), false))
    }

    fun dragAfterPinch(id: Long, start: Offset, end: Offset) {
        // The horizontal mirror precedes a pinch turning vector (100, 0) into (120, 20).
        // Project independently of the canvas transform so a broken inverse cannot cancel itself out.
        fun project(point: Offset): Offset {
            val dx = 525f - point.x
            val dy = point.y - 290f
            // The remaining finger then moves by (-30, -40) before lifting.
            return Offset(495f + 1.2f * dx - .2f * dy, 250f + .2f * dx + 1.2f * dy)
        }
        render()
        send(PointerEventType.Press, finger(id, project(start)))
        send(PointerEventType.Move, finger(id, project(end)))
        send(PointerEventType.Release, finger(id, project(end), false))
    }

    fun close() = scene.close()
}
