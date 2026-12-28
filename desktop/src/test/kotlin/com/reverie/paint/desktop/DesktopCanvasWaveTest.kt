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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.RenderScheduleMode
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.WaveRect
import com.reverie.paint.model.WaveSize
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.project_loading_progress
import kotlin.test.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme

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

    @Test fun cardBoundsFollowTheMatchingProjectAndRespectScaleAndResize() {
        val initial = Rect(100f, 60f, 300f, 200f)
        val wave = assertNotNull(
            CanvasOpeningWave.start(StudioState(), initial, returning = true, project = "wanted"),
        )
        val size = WaveSize(400f, 240f)
        assertEquals(WaveRect(50f, 30f, 150f, 100f), wave.source(size, 2f))
        wave.track("unrelated", Rect(20f, 20f, 60f, 80f))
        wave.track("wanted", Rect.Zero)
        assertEquals(initial, wave.card)
        wave.track("wanted", Rect(440f, 120f, 680f, 320f))
        assertEquals(WaveRect(220f, 60f, 340f, 160f), wave.source(size, 2f))
        assertNull(wave.source(size, 1f))
    }

    @Test fun waitingForTheFirstFrameShowsProgressAndBlocksUnderlyingCardClicks() {
        val wave = assertNotNull(CanvasOpeningWave.start(StudioState(), Rect(12f, 40f, 190f, 210f)))
        var presses = 0
        var label = ""
        val scene = ImageComposeScene(480, 340) {
            label = stringResource(Res.string.project_loading_progress)
            RevoTheme(RevoStyle()) {
                Box(Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown()
                        presses++
                    }
                })
                DesktopCanvasWave(wave, false, gathering = true) { fail("Still loading") }
            }
        }
        fun frame(ms: Long) {
            Snapshot.sendApplyNotifications()
            scene.render(ms * 1_000_000L).close()
        }
        fun containsLabel(node: SemanticsNode): Boolean =
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
                node.children.any(::containsLabel)
        try {
            frame(0)
            frame(16)
            frame(300)
            assertFalse(scene.semanticsOwners.any { containsLabel(it.rootSemanticsNode) })
            for (type in listOf(PointerEventType.Press, PointerEventType.Release)) {
                scene.sendPointerEvent(
                    type, Offset(180f, 120f), type = PointerType.Mouse, timeMillis = 310L,
                    buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press),
                    button = PointerButton.Primary,
                )
            }
            assertEquals(0, presses)
            repeat(8) { frame(800L + it * 55L) }
            assertTrue(scene.semanticsOwners.any { containsLabel(it.rootSemanticsNode) })
        } finally {
            scene.close()
        }
    }

    @Test fun returningShowsTheOutgoingFrameBeforeRevealingTheGallery() {
        val outgoing = ImageBitmap(400, 240)
        androidx.compose.ui.graphics.Canvas(outgoing).drawRect(
            Rect(0f, 0f, 400f, 240f), Paint().apply { color = Color.Red },
        )
        var wave by mutableStateOf(CanvasOpeningWave.start(
            StudioState(), Rect(12f, 28f, 98f, 112f), outgoing, returning = true,
        ))
        val scene = ImageComposeScene(400, 240) {
            RevoTheme(RevoStyle()) {
                Box(Modifier.fillMaxSize().background(Color.Blue)) {
                    wave?.let { DesktopCanvasWave(it, false) { wave = null } }
                }
            }
        }
        fun center(ms: Long): Color {
            Snapshot.sendApplyNotifications()
            return scene.render(ms * 1_000_000L).use { it.toComposeImageBitmap().toPixelMap()[200, 120] }
        }
        try {
            assertEquals(Color.Red, center(0))
            center(16)
            center(2000)
            assertEquals(Color.Blue, center(2016))
            assertNull(wave)
        } finally {
            scene.close()
        }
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
