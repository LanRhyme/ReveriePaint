// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.LocalCanvasChromeRevealed
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.rememberPaintingChromeEntrance
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class DesktopCanvasChromeTest {
    private class Host(
        var entrance: CanvasEntrance = CanvasEntrance.Document,
        initial: Boolean = false,
        motion: RevoMotion = RevoMotion.Smooth,
        retainBackground: Boolean = false,
    ) : AutoCloseable {
        val state = StudioState()
        var visible by mutableStateOf(initial)
        var motion by mutableStateOf(motion)
        var gate: Boolean? = null
        var galleryMounts = 0
        var canvasMounts = 0
        var width by mutableIntStateOf(240)
        var top = 0f
        var tools = 0f
        var time = 0L
        val scene = ImageComposeScene(240, 180) {
            Box(Modifier.width(width.dp)) {
                RevoTheme(RevoStyle(motion = this@Host.motion)) {
                    DesktopCanvasReveal(
                        state, visible, Rect(16f, 23f, 105f, 115f), entrance = entrance,
                        retainBackground = retainBackground,
                        background = {
                            DisposableEffect(Unit) {
                                galleryMounts++
                                onDispose {}
                            }
                            Box(Modifier.fillMaxSize().background(Color.Blue))
                        },
                    ) {
                        val cleared = LocalCanvasChromeRevealed.current
                        val bars = rememberPaintingChromeEntrance(cleared)
                        SideEffect { gate = cleared }
                        DisposableEffect(Unit) {
                            canvasMounts++
                            onDispose { gate = null }
                        }
                        Box(Modifier.fillMaxSize().background(Color.Red).drawWithContent {
                            top = bars.topBar.value
                            tools = bars.toolRail.value
                            drawContent()
                        })
                    }
                }
            }
        }

        fun frame() {
            Snapshot.sendApplyNotifications()
            time += 16_000_000L
            scene.render(time).close()
            if (gate == false) Thread.sleep(4)
        }

        fun until(condition: () -> Boolean) {
            repeat(150) {
                frame()
                if (condition()) return
            }
            error("Frame timeout, gate=$gate top=$top tools=$tools")
        }

        override fun close() = scene.close()
    }

    @Test fun galleryAndCreateKeepRailsOutOfTheWaveThenStaggerTheirEntrance() {
        for (entry in listOf(CanvasEntrance.Document, CanvasEntrance.CreationPage)) {
            Host(entry).use { host ->
                host.frame()
                host.visible = true
                host.until { host.gate != null }
                assertEquals(false, host.gate, entry.name)
                val mounted = host.time
                host.until {
                    if (host.gate == false) {
                        assertEquals(0f, host.top)
                        assertEquals(0f, host.tools)
                    }
                    host.gate == true
                }
                assertTrue(host.time - mounted > 220_000_000L)
                host.until { host.top > 0f }
                assertEquals(0f, host.tools)
                host.until { host.tools > 0f }
            }
        }
    }

    @Test fun startupFadeAndReducedMotionNeverWaitForAnAbsentWave() {
        Host(initial = true).use { host ->
            host.frame()
            assertEquals(true, host.gate)
        }
        for (entry in listOf(CanvasEntrance.DirectOpen, CanvasEntrance.QuickCreate, CanvasEntrance.Import)) {
            Host(entry).use { host ->
                host.frame()
                host.visible = true
                host.until { host.gate != null }
                assertEquals(true, host.gate, entry.name)
            }
        }
        Host(motion = RevoMotion.Off).use { host ->
            host.state.appearance.speed = UiAnimationSpeed.OFF
            host.frame()
            host.visible = true
            host.until { host.gate != null }
            assertEquals(true, host.gate)
        }
    }

    @Test fun resizingDuringTheWaveReleasesControlsAndDoesNotReplayWhenRestored() {
        Host(retainBackground = true).use { host ->
            host.frame()
            host.visible = true
            host.until { host.gate != null }
            assertEquals(false, host.gate)
            host.width = 186
            repeat(6) { host.frame() }
            assertEquals(true, host.gate)
            host.width = 240
            repeat(8) { host.frame() }
            assertEquals(true, host.gate)
            assertTrue(host.top > 0f)
            assertEquals(1, host.canvasMounts)
            assertEquals(1, host.galleryMounts)
        }
    }

    @Test fun interruptingTheWaveKeepsTheSameCanvasAndRetainedGallery() {
        Host(retainBackground = true).use { host ->
            host.frame()
            host.visible = true
            host.until { host.gate != null }
            assertEquals(false, host.gate)
            host.motion = RevoMotion.Off
            repeat(4) { host.frame() }
            assertEquals(true, host.gate)
            host.motion = RevoMotion.Smooth
            for (width in listOf(200, 160, 240)) {
                host.width = width
                repeat(4) { host.frame() }
                assertEquals(true, host.gate)
            }
            assertEquals(1, host.canvasMounts)
            assertEquals(1, host.galleryMounts)
            host.visible = false
            host.until { host.gate == null }
            host.motion = RevoMotion.Off
            repeat(4) { host.frame() }
            assertEquals(1, host.galleryMounts)
            assertEquals(1, host.canvasMounts)
            host.visible = true
            host.until { host.gate == true }
            assertEquals(2, host.canvasMounts)
            assertEquals(1, host.galleryMounts)
        }
    }

    @Test fun interruptingTheSweepRestoresTheRailsWithoutAnotherEntrance() {
        Host(motion = RevoMotion.Fast).use { host ->
            host.state.appearance.speed = UiAnimationSpeed.FAST
            host.frame()
            host.visible = true
            host.until { host.gate != null }
            assertEquals(false, host.gate)
            host.motion = RevoMotion.Off
            repeat(5) { host.frame() }
            assertEquals(true, host.gate)
            assertEquals(1f, host.top)
            assertEquals(1f, host.tools)
            host.motion = RevoMotion.Smooth
            repeat(6) { host.frame() }
            assertEquals(true, host.gate)
        }
    }
}
