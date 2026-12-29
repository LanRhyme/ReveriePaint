// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.workspace.PaletteAnchor
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.quick_color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class QuickColorWindowSceneTest {
    @Test fun collapsingDoesNotCropTheOutgoingPanelToACapsule() {
        val placement = QuickColorPlacement()
        val state = StudioState()
        val scene = ImageComposeScene(320, 340, coroutineContext = Dispatchers.Unconfined) {
            RevoTheme(RevoStyle(motion = RevoMotion.Smooth)) {
                Box(Modifier.fillMaxSize().background(Color.Magenta)) {
                    QuickColorWindow(state, PaletteAnchor(0f, 0f), placement)
                }
            }
        }
        fun frame(ms: Long): Color {
            Snapshot.sendApplyNotifications()
            return scene.render(ms * 1_000_000L).use { it.toComposeImageBitmap().toPixelMap()[18, 33] }
        }
        try {
            repeat(5) { frame(it * 20L) }
            // 18 px inside each edge at 1x. The 23 dp corner includes it even on the first collapse frame.
            assertNotEquals(Color.Magenta, frame(200))
            placement.collapsed = true
            frame(216)
            assertNotEquals(Color.Magenta, frame(217))
            placement.collapsed = false
            frame(232)
            assertNotEquals(Color.Magenta, frame(600))
            placement.collapsed = true
            frame(620)
            frame(640)
            frame(1400)
            assertEquals(Color.Magenta, frame(1420))
        } finally {
            scene.close()
        }
    }

    @Test fun draggingClampsBothShapesWhileClicksToggleWithoutPainting() {
        val state = StudioState().apply {
            appearance.speed = UiAnimationSpeed.OFF
            color = Color.Red
        }
        val placement = QuickColorPlacement()
        val label = runBlocking { getString(Res.string.quick_color) }
        val width = 720
        val height = 520
        var canvasPresses = 0
        val scene = ImageComposeScene(width, height, coroutineContext = Dispatchers.Unconfined) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().background(Color.Magenta).pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) {
                                    canvasPresses++
                                }
                            }
                        }
                    })
                    QuickColorWindow(state, PaletteAnchor(0f, 0f), placement)
                }
            }
        }
        var time = 0L
        fun render() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                time += 20
                scene.render(time * 1_000_000L).close()
            }
        }
        fun grip() = scene.semanticsOwners.firstNotNullOf { owner ->
            fun find(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            find(owner.rootSemanticsNode)?.boundsInRoot
        }
        fun gesture(from: Offset, to: Offset = from) {
            fun send(type: PointerEventType, point: Offset) {
                scene.sendPointerEvent(
                    type, point, timeMillis = time, type = PointerType.Mouse,
                    buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                    button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                )
                render()
            }
            send(PointerEventType.Press, from)
            if (from != to) {
                send(PointerEventType.Move, (from + to) * .5f)
                send(PointerEventType.Move, to)
            }
            send(PointerEventType.Release, to)
        }
        fun pixels() = scene.render(++time * 1_000_000L).use { it.toComposeImageBitmap().toPixelMap() }
        try {
            render()
            gesture(grip().center, Offset(width - 1f, height - 1f))
            assertFalse(placement.collapsed)
            val handle = grip()
            assertEquals(width - 106f, handle.center.x, 1f)
            assertEquals(height - 287f, handle.top)
            assertEquals(15f, handle.height)
            val frame = pixels()
            val x = handle.center.x.toInt()
            val y = handle.bottom.toInt()
            assertNotEquals(Color.Magenta, frame[x, y - 4])
            for (i in 1..3) assertEquals(Color.Magenta, frame[x, y - i])
            assertNotEquals(Color.Magenta, frame[x, y])

            gesture(handle.center)
            assertTrue(placement.collapsed)
            val ball = grip()
            assertEquals(46f, ball.width)
            assertEquals(46f, ball.height)
            assertEquals(handle.center.x, ball.center.x, 1f)
            assertEquals(handle.top, ball.top)
            val cy = ball.center.y.toInt()
            val cx = ball.center.x.toInt()
            assertEquals(Color.Red, pixels()[cx, cy])
            state.color = Color.Blue
            render()
            val updated = pixels()
            assertEquals(Color.Blue, updated[cx, cy])
            assertEquals(Color.Blue, updated[cx + 12, cy])
            assertNotEquals(Color.Blue, updated[cx + 20, cy])

            gesture(ball.center, Offset(1f, 1f))
            assertTrue(placement.collapsed)
            assertEquals(Offset(23f, 23f), grip().center)
            gesture(grip().center)
            assertFalse(placement.collapsed)
            assertEquals(106f, grip().center.x, 1f)
            assertEquals(0f, grip().top)
            gesture(Offset(4f, 135f))
            assertEquals(0, canvasPresses)
            gesture(Offset(width - 10f, height - 10f))
            assertEquals(1, canvasPresses)
        } finally {
            scene.close()
        }
    }
}
