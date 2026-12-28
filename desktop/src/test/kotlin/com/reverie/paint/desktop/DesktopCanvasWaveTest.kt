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
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.RenderScheduleMode
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.StudioState
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class DesktopCanvasWaveTest {
    @Test fun animationAndWavePreferencesApplyIndependentlyOfStrokeScheduling() {
        val state = StudioState()
        assertTrue(state.canvasWaveEnabled())
        state.renderScheduleMode = RenderScheduleMode.BALANCED
        assertTrue(state.canvasWaveEnabled())
        state.appearance.speed = UiAnimationSpeed.FAST
        assertTrue(state.canvasWaveEnabled())
        state.renderScheduleMode = RenderScheduleMode.POWER_SAVER
        assertTrue(state.canvasWaveEnabled())
        state.appearance.speed = UiAnimationSpeed.NORMAL
        assertTrue(state.canvasWaveEnabled())
        state.renderScheduleMode = RenderScheduleMode.PERFORMANCE
        state.appearance.speed = UiAnimationSpeed.OFF
        assertFalse(state.canvasWaveEnabled())
        assertTrue(state.appearance.canvasOpenWaveEnabled)
        state.appearance.speed = UiAnimationSpeed.NORMAL
        state.appearance.canvasOpenWaveEnabled = false
        assertFalse(state.canvasWaveEnabled())
    }

    @Test fun aCardOutsideTheResizedWindowFallsBackToTheDefaultOrigin() {
        val card = Rect(440f, 120f, 680f, 320f)
        assertTrue(card.inViewport(IntSize(800, 480)))
        assertFalse(card.inViewport(IntSize(400, 240)))
        assertFalse(Rect.Zero.inViewport(IntSize(800, 480)))
    }

    @Test fun creationWaveUsesButtonDimensionsAtTheCurrentWindowScale() {
        assertNull(IntSize.Zero.creationWaveBounds(1f))
        assertEquals(Rect(340f, 316f, 460f, 364f), IntSize(800, 400).creationWaveBounds(1f))
        assertEquals(Rect(510f, 474f, 690f, 546f), IntSize(1200, 600).creationWaveBounds(1.5f))
    }

    @Test fun creationPageRevealsTheLowerCanvasBeforeTheCenterButQuickCreateSkipsTheWave() {
        val state = StudioState()
        var painting by mutableStateOf(false)
        var entrance by mutableStateOf(CanvasEntrance.CreationPage)
        val scene = ImageComposeScene(360, 400) {
            RevoTheme(RevoStyle()) {
                DesktopCanvasReveal(state, painting, null, entrance = entrance, background = {
                    Box(Modifier.fillMaxSize().background(Color.Blue))
                }) {
                    Box(Modifier.fillMaxSize().background(Color.Red))
                }
            }
        }
        var time = 0L
        fun sample(): Pair<Color, Color> {
            Snapshot.sendApplyNotifications()
            time += 16_000_000L
            return scene.render(time).use {
                val pixels = it.toComposeImageBitmap().toPixelMap()
                pixels[180, 340] to pixels[180, 200]
            }
        }
        try {
            val home = Color.Blue to Color.Blue
            val canvas = Color.Red to Color.Red
            assertEquals(home, sample())
            painting = true
            assertEquals(home, sample())
            var lowerFirst = false
            for (frame in 1..160) {
                val (bottom, center) = sample()
                if (bottom.red > bottom.blue && center.blue > center.red) lowerFirst = true
                if (bottom == Color.Red && center == Color.Red) break
                Thread.sleep(3)
            }
            assertTrue(lowerFirst)
            state.appearance.canvasOpenWaveEnabled = false
            painting = false
            assertEquals(home, sample())
            state.appearance.canvasOpenWaveEnabled = true
            entrance = CanvasEntrance.QuickCreate
            painting = true
            assertEquals(home, sample())
            repeat(18) { sample() }
            assertEquals(canvas, sample())
            assertTrue(state.canvasWaveEnabled())
        } finally {
            scene.close()
        }
    }

    @Test fun directEntryFadesTheCanvasUniformlyAndDoesNotReplayTheGalleryWave() {
        for (entrance in listOf(CanvasEntrance.Import, CanvasEntrance.QuickCreate, CanvasEntrance.Document)) {
            val state = StudioState()
            state.appearance.canvasOpenWaveEnabled = entrance != CanvasEntrance.Document
            if (entrance == CanvasEntrance.QuickCreate) state.appearance.speed = UiAnimationSpeed.FAST
            var painting by mutableStateOf(false)
            var mounted = 0
            val scene = ImageComposeScene(320, 240) {
                RevoTheme(RevoStyle()) {
                    DesktopCanvasReveal(state, painting, null, entrance = entrance, background = {
                        Box(Modifier.fillMaxSize().background(Color.Blue))
                    }) {
                        DisposableEffect(Unit) {
                            mounted++
                            onDispose {}
                        }
                        Box(Modifier.fillMaxSize().background(Color.Red))
                    }
                }
            }
            var time = 0L
            fun frame(): Color {
                Snapshot.sendApplyNotifications()
                time += 16_000_000L
                return scene.render(time).use {
                    val pixels = it.toComposeImageBitmap().toPixelMap()
                    val center = pixels[160, 120]
                    assertEquals(center, pixels[12, 12], entrance.name)
                    assertEquals(center, pixels[160, 202], entrance.name)
                    center
                }
            }
            try {
                assertEquals(Color.Blue, frame())
                painting = true
                assertEquals(Color.Blue, frame())
                repeat(4) { frame() }
                val middle = frame()
                assertTrue(middle.blue > 0f && middle.red > 0f, "$entrance: $middle")
                repeat(7) { frame() }
                assertEquals(Color.Red, frame())
                repeat(12) { frame() }
                assertEquals(1, mounted)
            } finally {
                scene.close()
            }
        }
    }

    @Test fun pendingLightFollowsTheSourceAndReleasesInputBeforeItsFadeEnds() {
        val state = StudioState()
        var pending by mutableStateOf<PendingCanvas?>(null)
        var capturing by mutableStateOf(false)
        var clicks = 0
        val scene = ImageComposeScene(400, 360) {
            RevoTheme(RevoStyle()) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().background(Color.Black).clickable(indication = null, interactionSource = null) {
                        clicks++
                    })
                    CanvasLoadingHint(state, pending, capturing)
                }
            }
        }
        var time = 0L
        fun frame(): Pair<Int, Int> {
            Snapshot.sendApplyNotifications()
            time += 32_000_000L
            return scene.render(time).use {
                val pixels = it.toComposeImageBitmap().toPixelMap()
                fun lit(left: Int, top: Int, right: Int, bottom: Int): Int {
                    var count = 0
                    for (y in top until bottom step 2) for (x in left until right step 2) {
                        if (pixels[x, y] != Color.Black) count++
                    }
                    return count
                }
                lit(0, 0, 150, 150) to lit(110, 250, 290, 360)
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
        fun settle() { repeat(12) { frame() } }
        val dark = 0 to 0
        try {
            assertEquals(dark, frame())
            pending = PendingCanvas(CanvasEntrance.CreationPage)
            assertEquals(dark, frame())
            pending = null
            repeat(10) { assertEquals(dark, frame()) }
            pending = PendingCanvas(CanvasEntrance.Import)
            settle()
            assertEquals(dark, frame())
            click()
            assertEquals(0, clicks)
            pending = PendingCanvas(CanvasEntrance.Document, Rect(35f, 35f, 110f, 110f))
            settle()
            val card = frame()
            assertTrue(card.first > 20 && card.second == 0, card.toString())
            click()
            assertEquals(0, clicks)
            pending = null
            capturing = true
            // A slow gallery capture cannot leave a dark frame between the two stages.
            settle()
            assertTrue(frame().first > 20)
            capturing = false
            frame()
            click()
            assertEquals(1, clicks)
            settle()
            assertEquals(dark, frame())

            pending = PendingCanvas(CanvasEntrance.CreationPage)
            settle()
            val creation = frame()
            assertTrue(creation.first == 0 && creation.second > 20, creation.toString())
            state.renderScheduleMode = RenderScheduleMode.POWER_SAVER
            assertTrue(frame().second > 20)
            state.appearance.canvasOpenWaveEnabled = false
            assertEquals(dark, frame())
            click()
            assertEquals(1, clicks)
            state.appearance.speed = UiAnimationSpeed.OFF
            state.appearance.canvasOpenWaveEnabled = true
            state.renderScheduleMode = RenderScheduleMode.BALANCED
            assertEquals(dark, frame())
            pending = null
            frame()
            click()
            assertEquals(2, clicks)
        } finally {
            scene.close()
        }
    }

    @Test fun revealCapturesEachOutgoingSceneAndFinishesInBothDirections() = verifyReveal(retain = false)

    @Test fun retainedGalleryKeepsItsGridThroughBothTransitions() = verifyReveal(retain = true)

    private fun verifyReveal(retain: Boolean) {
        val state = StudioState()
        var painting by mutableStateOf(false)
        var mounted = false
        var mounts = 0
        val scene = ImageComposeScene(300, 200) {
            RevoTheme(RevoStyle()) {
                DesktopCanvasReveal(state, painting, Rect(20f, 30f, 100f, 120f), retain, background = {
                    DisposableEffect(Unit) {
                        mounts++
                        onDispose {}
                    }
                    Box(Modifier.fillMaxSize().background(Color.Blue))
                }) {
                    DisposableEffect(Unit) {
                        mounted = true
                        onDispose { mounted = false }
                    }
                    Box(Modifier.fillMaxSize().background(Color.Red))
                }
            }
        }
        var time = 0L
        fun frame(): Color {
            Snapshot.sendApplyNotifications()
            time += 35_000_000L
            return scene.render(time).use { it.toComposeImageBitmap().toPixelMap()[180, 120] }
        }
        fun settle(expected: Color) {
            repeat(130) {
                if (frame() == expected && mounted == painting) return
                // RevoUI prepares the blur pyramid on a worker while this scene advances its frame clock.
                Thread.sleep(4)
            }
            assertEquals(expected, frame())
            assertEquals(painting, mounted)
        }
        try {
            assertEquals(Color.Blue, frame())
            painting = true
            assertEquals(Color.Blue, frame())
            settle(Color.Red)
            repeat(60) { frame() }
            painting = false
            assertEquals(Color.Red, frame())
            settle(Color.Blue)
            repeat(35) { frame() }
            assertEquals(if (retain) 1 else 2, mounts)
            state.appearance.canvasOpenWaveEnabled = false
            frame()
            assertEquals(if (retain) 1 else 2, mounts)
            // The wave toggle alone leaves Android's ordinary page fade enabled.
            painting = true
            assertEquals(Color.Blue, frame())
            repeat(8) { frame() }
            assertEquals(Color.Red, frame())
            painting = false
            assertEquals(Color.Blue, frame())
            state.appearance.speed = UiAnimationSpeed.OFF
            state.appearance.canvasOpenWaveEnabled = true
            painting = true
            assertEquals(Color.Red, frame())
            painting = false
            assertEquals(Color.Blue, frame())
        } finally {
            scene.close()
        }
    }
}
