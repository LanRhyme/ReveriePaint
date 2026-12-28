// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.background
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
import com.reverie.paint.studio.LocalCanvasChromeRevealed
import com.reverie.paint.studio.StudioState
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class CanvasWaveLaunchTest {
    @Test fun aPreparedSceneReleasesItsToolsWithoutRepeatingTheGatheringInterval() {
        val state = StudioState()
        var visible by mutableStateOf(false)
        var started by mutableStateOf<Long?>(null)
        var controls: Boolean? = null
        var time = 1_000_000_000L
        val scene = ImageComposeScene(240, 180) {
            RevoTheme(RevoStyle()) {
                DesktopCanvasReveal(
                    state, visible, Rect(10f, 25f, 80f, 100f), focus = Offset(78f, 62f), gatheringStart = started,
                    background = { Box(Modifier.fillMaxSize().background(Color.Blue)) },
                ) {
                    val cleared = LocalCanvasChromeRevealed.current
                    SideEffect { controls = cleared }
                    DisposableEffect(Unit) { onDispose { controls = null } }
                    Box(Modifier.fillMaxSize().background(Color.Red))
                }
            }
        }
        fun frame() {
            Snapshot.sendApplyNotifications()
            time += 16_000_000L
            scene.render(time).close()
            // Allow the component to finish preparing the two background snapshots.
            if (controls == false) Thread.sleep(5)
        }
        fun reveal(prepared: Boolean): Long {
            started = if (prepared) time - 800_000_000L else null
            visible = true
            var mountedAt = 0L
            var clearedAt = 0L
            repeat(180) {
                frame()
                if (controls == false && mountedAt == 0L) mountedAt = time
                if (controls == true && clearedAt == 0L) clearedAt = time
            }
            assertTrue(mountedAt > 0L && clearedAt > mountedAt, "Mounted $mountedAt, cleared $clearedAt")
            return (clearedAt - mountedAt) / 1_000_000L
        }
        try {
            frame()
            val cold = reveal(false)
            visible = false
            repeat(100) { frame() }
            val warm = reveal(true)
            assertTrue(cold - warm > 100, "Cold $cold ms, prepared $warm ms")
        } finally {
            scene.close()
        }
    }
}
