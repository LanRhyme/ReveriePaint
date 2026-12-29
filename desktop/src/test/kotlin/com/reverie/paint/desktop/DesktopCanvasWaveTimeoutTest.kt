// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import com.reverie.paint.studio.StudioState
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class DesktopCanvasWaveTimeoutTest {
    private val card = Rect(35f, 35f, 110f, 110f)

    @Test fun lateGallerySuccessOpensImmediatelyAndStillReturnsWithAWave() {
        val state = StudioState().apply { busy = true }
        val load = PendingCanvas(CanvasEntrance.Document, card)
        var pending by mutableStateOf<PendingCanvas?>(load)
        var visible by mutableStateOf(false)
        var homeMounts = 0
        var canvasMounts = 0
        var mounted = false
        var clicks = 0
        val scene = ImageComposeScene(400, 360) {
            RevoTheme(RevoStyle()) {
                Box(Modifier.fillMaxSize()) {
                    val expired = rememberGalleryWaveTimeout(visible, state.canvasWaveEnabled()) { pending }
                    DesktopCanvasReveal(state, visible, card, true, galleryTimedOut = expired, background = {
                        DisposableEffect(Unit) {
                            homeMounts++
                            onDispose {}
                        }
                        Box(Modifier.fillMaxSize().background(Color.Blue).clickable(
                            indication = null, interactionSource = null,
                        ) { clicks++ })
                    }) {
                        DisposableEffect(Unit) {
                            canvasMounts++
                            mounted = true
                            onDispose { mounted = false }
                        }
                        Box(Modifier.fillMaxSize().background(Color.Red))
                    }
                    CanvasLoadingHint(state, pending, galleryTimedOut = expired)
                }
            }
        }
        var time = 0L
        var lit = 0
        fun frame(stepMs: Long = 32): Color {
            Snapshot.sendApplyNotifications()
            time += stepMs * 1_000_000
            return scene.render(time).use {
                val pixels = it.toComposeImageBitmap().toPixelMap()
                lit = 0
                // Sample only the source card, away from the separate loading pill.
                for (y in 0 until 150 step 2) for (x in 0 until 150 step 2) {
                    if (pixels[x, y] != Color.Blue) lit++
                }
                pixels[220, 155]
            }
        }
        fun click() {
            for (down in listOf(true, false)) {
                scene.sendPointerEvent(
                    if (down) PointerEventType.Press else PointerEventType.Release,
                    Offset(200f, 155f), type = PointerType.Mouse, timeMillis = time / 1_000_000,
                    buttons = PointerButtons(isPrimaryPressed = down), button = PointerButton.Primary,
                )
                frame()
            }
        }
        try {
            repeat(5) { frame() }
            frame(17_500)
            frame()
            assertTrue(lit > 20)
            frame(600)
            repeat(3) { frame() }
            assertEquals(0, lit)
            assertEquals(1, homeMounts)
            assertFalse(mounted)
            assertSame(load, pending)
            assertTrue(state.busy)
            click()
            assertEquals(0, clicks)

            pending = null
            state.busy = false
            visible = true
            assertEquals(Color.Red, frame())
            assertTrue(mounted)
            repeat(8) { assertEquals(Color.Red, frame()) }
            assertEquals(1, canvasMounts)
            visible = false
            assertEquals(Color.Red, frame())
            for (i in 0 until 130) {
                if (frame() == Color.Blue && !mounted) break
                Thread.sleep(4) // RevoUI builds the blur pyramid asynchronously.
            }
            repeat(35) { frame() }
            assertFalse(mounted)
            assertEquals(Color.Blue, frame())
            click()
            assertEquals(1, clicks)
        } finally {
            scene.close()
        }
    }

    @Test fun onlyAnUninterruptedGalleryRequestExpiresAndFailureClearsIt() {
        var pending by mutableStateOf<PendingCanvas?>(null)
        var expired = false
        val scene = ImageComposeScene(24, 24) {
            val timedOut = rememberGalleryWaveTimeout(false, true) { pending }
            SideEffect { expired = timedOut }
        }
        var time = 0L
        fun frame(stepMs: Long = 32) {
            Snapshot.sendApplyNotifications()
            time += stepMs * 1_000_000
            scene.render(time).close()
        }
        fun start(request: PendingCanvas?) {
            pending = request
            repeat(4) { frame() }
            assertFalse(expired)
        }
        try {
            for (entrance in CanvasEntrance.entries.filter { it != CanvasEntrance.Document }) {
                start(PendingCanvas(entrance))
                frame(19_000)
                frame()
                assertFalse(expired, entrance.name)
            }
            start(PendingCanvas(CanvasEntrance.Document, Rect.Zero))
            frame(12_000)
            val load = PendingCanvas(CanvasEntrance.Document, card)
            start(load)
            frame(7_000)
            frame()
            assertFalse(expired)
            frame(11_000)
            frame()
            assertTrue(expired)
            start(null)
            start(load)
        } finally {
            scene.close()
        }
    }
}
