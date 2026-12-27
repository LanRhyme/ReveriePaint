// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import com.reverie.paint.model.RenderScheduleMode
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.StudioState
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class DesktopCanvasWaveTest {
    @Test fun animationAndPowerSettingsGateTheEffectWithoutChangingThePreference() {
        val state = StudioState()
        val normal = assertNotNull(CanvasOpeningWave.start(state))
        state.renderScheduleMode = RenderScheduleMode.BALANCED
        val balanced = assertNotNull(CanvasOpeningWave.start(state))
        assertTrue(balanced.style.particleCount < normal.style.particleCount)
        state.appearance.speed = UiAnimationSpeed.FAST
        val fast = assertNotNull(CanvasOpeningWave.start(state))
        assertTrue(fast.style.postLaunchDuration < normal.style.postLaunchDuration)
        state.renderScheduleMode = RenderScheduleMode.POWER_SAVER
        assertNull(CanvasOpeningWave.start(state))
        state.renderScheduleMode = RenderScheduleMode.PERFORMANCE
        state.appearance.speed = UiAnimationSpeed.OFF
        assertNull(CanvasOpeningWave.start(state))
        assertTrue(state.appearance.canvasOpenWaveEnabled)
        state.appearance.speed = UiAnimationSpeed.NORMAL
        state.appearance.canvasOpenWaveEnabled = false
        assertNull(CanvasOpeningWave.start(state))
    }

    @Test fun theWaveLetsPressesThroughAndRestoresAnUnchangedCanvasAfterOnePass() {
        var pending by mutableStateOf<CanvasOpeningWave?>(null)
        var presses = 0
        val scene = ImageComposeScene(400, 240) {
            RevoTheme(RevoStyle()) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().background(Color.DarkGray).pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown()
                            presses++
                        }
                    })
                    pending?.let { wave ->
                        DesktopCanvasWave(wave, dark = true) { if (it === pending) pending = null }
                    }
                }
            }
        }
        fun frame(ms: Long): ByteArray {
            Snapshot.sendApplyNotifications()
            return scene.render(ms * 1_000_000L).use { image -> image.encodeToData()!!.use { it.bytes } }
        }
        try {
            val original = frame(0)
            pending = assertNotNull(CanvasOpeningWave.start(StudioState()))
            frame(16)
            frame(32)
            assertFalse(original.contentEquals(frame(180)))
            for (type in listOf(PointerEventType.Press, PointerEventType.Release)) {
                scene.sendPointerEvent(
                    type, Offset(200f, 120f), type = PointerType.Mouse, timeMillis = 200L,
                    buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press),
                    button = PointerButton.Primary,
                )
            }
            assertEquals(1, presses)
            frame(2000)
            frame(2016)
            assertNull(pending)
            assertContentEquals(original, frame(2100))
        } finally {
            scene.close()
        }
    }
}
