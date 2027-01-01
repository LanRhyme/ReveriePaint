// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import com.reverie.paint.model.UiAnimationSpeed
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.reverienook.revo.ui.RevoMotion

class MotionTest {
    private val previousSpeed = Motion.currentSpeed

    @After
    fun restoreSpeed() {
        Motion.currentSpeed = previousSpeed
    }

    @Test
    fun `painting and Revo controls share the same spring precision and bounded easing`() {
        val speeds = listOf(UiAnimationSpeed.NORMAL to RevoMotion.Smooth, UiAnimationSpeed.FAST to RevoMotion.Fast)
        for ((speed, revo) in speeds) {
            Motion.currentSpeed = speed
            val actual = Motion.spatial(280, 0.1f, 0.001f) as SpringSpec<Float>
            val expected = revo.spatial(280, 0.1f, 0.001f) as SpringSpec<Float>
            assertEquals(expected.stiffness, actual.stiffness, 0f)
            assertEquals(expected.dampingRatio, actual.dampingRatio, 0f)
            assertEquals(expected.visibilityThreshold, actual.visibilityThreshold)
            val fade = Motion.effects<Float>(155) as TweenSpec<Float>
            val control = revo.effects<Float>(155) as TweenSpec<Float>
            assertEquals(control.durationMillis, fade.durationMillis)
            var previous = 0f
            for (sample in 0..40) {
                val fraction = sample / 40f
                val opacity = fade.easing.transform(fraction)
                assertEquals(control.easing.transform(fraction), opacity, 0f)
                assertTrue(opacity in previous..1f)
                previous = opacity
            }
        }
    }

    @Test
    fun `turning motion off snaps geometry and colors and removes panel transitions`() {
        Motion.currentSpeed = UiAnimationSpeed.OFF
        assertFalse(Motion.enabled)
        assertTrue(Motion.spatial<Float>() is SnapSpec)
        assertTrue(Motion.effects<Float>() is SnapSpec)
        assertEquals(EnterTransition.None, Motion.popupEnterTransition())
        assertEquals(ExitTransition.None, Motion.popupExitTransition())
        assertEquals(EnterTransition.None, Motion.expandEnter())
        assertEquals(ExitTransition.None, Motion.collapseExit())
    }
}
