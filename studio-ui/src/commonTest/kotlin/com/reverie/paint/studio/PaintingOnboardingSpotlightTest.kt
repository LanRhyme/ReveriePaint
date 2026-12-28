// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PaintingOnboardingSpotlightTest {
    private fun target(step: Int, measured: Rect? = null, leftHand: Boolean = false) =
        onboardingTargetRect(step, measured, leftHand, 2, 52, 1000f, 800f, 8f, 1f)

    @Test fun actualPanelBoundsReplaceTheEstimateAndArePaddedOnce() {
        val bounds = Rect(2f, 80f, 274f, 798f)
        for (step in listOf(0, 1, 2, 3, 4, 6)) {
            assertEquals(Rect(0f, 72f, 282f, 800f), target(step, bounds))
        }
        val layers = target(4)
        assertEquals(Rect(684f, 36f, 1000f, 252f), layers)
        assertEquals(layers, target(4, Rect(0f, 20f, 8f, 35f)))
    }

    @Test fun estimatesReflectHandednessAndKeepTheCanvasCentered() {
        for (step in 0 until PAINTING_ONBOARDING_STEPS) {
            val normal = target(step)
            val flipped = target(step, leftHand = true)
            assertEquals(1000f - normal.right, flipped.left, .001f)
            assertEquals(1000f - normal.left, flipped.right, .001f)
            assertEquals(normal.top, flipped.top)
            assertEquals(normal.bottom, flipped.bottom)
        }
        assertEquals(Rect(356f, 256f, 644f, 544f), target(5))
        assertEquals(target(3), target(6))
    }

    @Test fun wideCardStaysNextToTheMeasuredRailEvenAtTheBottomEdge() {
        for (left in listOf(0f, 902f)) {
            val bounds = target(1, Rect(left, 530f, left + 98f, 799f))
            val (x, y) = computeCardPosition(
                1, bounds.top, bounds.bottom, bounds.left, bounds.right, 1000f, 800f, 390f, 320f, 16f, false,
            )
            assertTrue(x >= bounds.right + 16f || x + 390f + 16f <= bounds.left)
            assertEquals(464f, y)
        }
    }
}
