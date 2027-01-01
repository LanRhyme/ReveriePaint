// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.components.transition

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.unit.LayoutDirection
import com.reverie.paint.core.Page
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class AppPageMotionTest {
    private val previousSpeed = Motion.currentSpeed

    @After
    fun restoreSpeed() {
        Motion.currentSpeed = previousSpeed
    }

    private fun transition(from: Page, to: Page, wave: Boolean = false) =
        appPageTransition(from, to, wave, LayoutDirection.Ltr, 80)

    private fun assertImmediate(from: Page, to: Page, wave: Boolean) {
        val transform = transition(from, to, wave)
        assertEquals(EnterTransition.None, transform.targetContentEnter)
        assertEquals(ExitTransition.None, transform.initialContentExit)
    }

    @Test
    fun `front buffered painting content only fades in either direction`() {
        for (speed in listOf(UiAnimationSpeed.NORMAL, UiAnimationSpeed.FAST)) {
            Motion.currentSpeed = speed
            val enter = transition(Page.CREATE, Page.PAINTING)
            val exit = transition(Page.PAINTING, Page.HOME)
            assertEquals(fadeIn(Motion.effects(165)), enter.targetContentEnter)
            assertEquals(fadeOut(Motion.effects(135)), exit.initialContentExit)
        }
    }

    @Test
    fun `a managed wave runs without an extra page animation`() {
        Motion.currentSpeed = UiAnimationSpeed.NORMAL
        assertImmediate(Page.HOME, Page.PAINTING, wave = true)
        assertImmediate(Page.CREATE, Page.PAINTING, wave = true)
        assertImmediate(Page.PAINTING, Page.HOME, wave = true)
    }

    @Test
    fun `off removes every route transition`() {
        Motion.currentSpeed = UiAnimationSpeed.OFF
        for (from in Page.entries) for (to in Page.entries) assertImmediate(from, to, wave = false)
    }
}
