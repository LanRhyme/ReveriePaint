// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Density
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnchorPopupStateTest {
    private val previousSpeed = Motion.currentSpeed

    @After
    fun restoreSpeed() {
        Motion.currentSpeed = previousSpeed
    }

    @Test
    fun `first positioned frame is fully open with motion off even before the coroutine runs`() {
        Motion.currentSpeed = UiAnimationSpeed.OFF
        val state = AnchorPopupState(initialExpanded = false)
        assertEquals(0f, state.surfaceAlpha(true), 0f)
        state.markPositioned(TransformOrigin.Center, isOpenBelow = false)
        assertEquals(1f, state.expansion, 0f)
        assertEquals(1f, state.currentScaleX(), 0f)
        assertEquals(1f, state.currentScaleY(), 0f)
        assertEquals(0f, state.contentSlideYPx(Density(2f)), 0f)
        assertEquals(1f, state.contentAlpha(true), 0f)
        assertEquals(0f, state.contentAlpha(false), 0f)
        assertEquals(0f, state.surfaceAlpha(false), 0f)
    }

    @Test
    fun `reversing a popup does not change its visual state at the same progress`() = runBlocking {
        Motion.currentSpeed = UiAnimationSpeed.NORMAL
        val state = AnchorPopupState(initialExpanded = true)
        state.markPositioned(TransformOrigin.Center, isOpenBelow = true)
        var lastAlpha = 0f
        for (i in 0..20) {
            state.progress.snapTo(i / 20f)
            val alpha = state.contentAlpha(true)
            assertEquals(alpha, state.contentAlpha(false), 0f)
            assertEquals(state.surfaceAlpha(true), state.surfaceAlpha(false), 0f)
            assertTrue(alpha in lastAlpha..state.surfaceAlpha(true))
            lastAlpha = alpha
        }
        assertEquals(1f, lastAlpha, 0f)
    }
}
