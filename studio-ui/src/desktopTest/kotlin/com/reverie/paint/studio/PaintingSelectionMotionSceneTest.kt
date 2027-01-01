// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.StudioTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PaintingSelectionMotionSceneTest {
    @Test fun idlePaintingReleasesThePhaseAndAnExistingOutlineDoesNotFlashAgainWhenMotionResumes() {
        var outline by mutableStateOf<Any?>(null)
        var speed by mutableStateOf(UiAnimationSpeed.NORMAL)
        var phase: State<Float>? = null
        var flash: State<Float>? = null
        Panel(100, 100) {
            phase = rememberSelectionPhase(speed, outline != null)
            flash = rememberSelectionFlash(outline, speed)
        }.use { panel ->
            fun advance() = panel.hover(Offset.Zero)
            assertNull(phase)
            assertNull(flash)
            outline = Any()
            advance()
            val first = assertNotNull(phase).value
            advance()
            assertTrue(assertNotNull(phase).value > first)
            assertTrue(assertNotNull(flash).value < 1f)
            speed = UiAnimationSpeed.OFF
            advance()
            assertNull(phase)
            assertNull(flash)
            speed = UiAnimationSpeed.FAST
            advance()
            assertNotNull(phase)
            assertEquals(1f, assertNotNull(flash).value)
            outline = Any()
            advance()
            assertTrue(assertNotNull(flash).value < 1f)
            outline = null
            advance()
            assertNull(phase)
            assertNull(flash)
        }
    }

    @Test fun disablingMotionClearsAnActiveLayerPulseOnlyOnce() {
        val state = StudioState().apply { appearance.speed = UiAnimationSpeed.NORMAL }
        var clears = 0
        lateinit var flash: PaintingLayerFlash
        Panel(100, 100) {
            StudioTheme(state, painting = true) {
                flash = rememberPaintingLayerFlash(1, Color.Blue, { clears == 0 }) { clears++ }
            }
        }.use { panel ->
            assertTrue(flash.visible)
            state.appearance.speed = UiAnimationSpeed.OFF
            panel.hover(Offset.Zero)
            assertFalse(flash.visible)
            assertEquals(1, clears)
            state.appearance.speed = UiAnimationSpeed.FAST
            panel.settleDialog()
            assertFalse(flash.visible)
            assertEquals(1, clears)
        }
    }
}
