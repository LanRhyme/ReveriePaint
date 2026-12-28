// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.model.OklchColor
import kotlin.test.*

class StudioOklchTest {
    @Test fun sliderCoordinatesSurviveClippingWhileTheBrushUsesSrgb() {
        val state = StudioState().apply { color = Color(0xFF344D80); opacity = .35f }
        val editor = OklchEditor(state)
        val initial = state.color
        val requested = OklchColor(.5f, .35f, 140f)
        editor.preview(requested.copy(c = .12f))
        editor.preview(requested)
        editor.sync()
        editor.finish()
        assertFalse(editor.sample.isInGamut())
        assertEquals(requested, editor.sample)
        assertEquals(requested.clipToGamut().toRgbInt(), state.color.toArgb())
        assertEquals(.35f, state.opacity)
        assertEquals(initial, state.previousColor)
        val clipped = state.color
        state.selectColor(state.previousColor)
        editor.sync()
        assertEquals(initial, state.color)
        assertEquals(clipped, state.previousColor)
        assertEquals(OklchColor.fromRgbInt(initial.toArgb()), editor.sample)
    }

    @Test fun explicitSwapReplacesTheRequestedCoordinatesEvenForGrayOrTheSameRgb() {
        val state = StudioState().apply { secondaryColor = Color.Gray }
        val editor = OklchEditor(state)
        editor.preview(OklchColor(.5f, .35f, 140f))
        editor.finish()
        val clipped = state.color
        editor.swap()
        assertEquals(OklchColor.fromRgbInt(Color.Gray.toArgb()), editor.sample)
        assertEquals(clipped, state.secondaryColor)
        editor.swap()
        assertEquals(OklchColor.fromRgbInt(clipped.toArgb()), editor.sample)
        assertEquals(Color.Gray, state.secondaryColor)

        editor.preview(OklchColor(.65f, 0f, 212f))
        state.secondaryColor = state.color
        val gray = state.color
        editor.swap()
        editor.finish(cancelled = true)
        assertEquals(gray, state.color)
        assertEquals(OklchColor.fromRgbInt(gray.toArgb()), editor.sample)
    }

    @Test fun neutralInkKeepsHueAndAChromaDragReturnsToTheSameHue() {
        val state = StudioState()
        val editor = OklchEditor(state)
        val hue = editor.sample.h
        for (color in listOf(Color.Gray, Color.White, Color.Black)) {
            state.selectColor(color)
            editor.sync()
            assertEquals(hue, editor.sample.h)
        }
        editor.slice(.8f, .5f)
        editor.finish()
        assertEquals(OklchColor(.5f, OklchColor.findMaxChromaInGamut(.5f, hue), hue), editor.sample)
        assertEquals(Color.Black, state.previousColor)
        editor.slice(2f, -1f)
        editor.finish()
        assertEquals(Color.White, state.color)
    }

    @Test fun wheelPreservesRelativeChromaThroughBlackAndWhite() {
        val editor = OklchEditor(StudioState())
        editor.wheel(0f, -.75f)
        editor.finish()
        assertEquals(270f, editor.sample.h)
        for (lightness in listOf(0f, 1f, .62f)) {
            editor.wheelLightness(lightness)
            editor.finish()
            assertEquals(.75f, editor.ratio)
            assertEquals(.75f * OklchColor.findMaxChromaInGamut(lightness, 270f), editor.sample.c)
        }
        editor.wheel(0f, 0f)
        assertEquals(270f, editor.sample.h)
        assertEquals(0f, editor.sample.c)
        editor.wheel(-4f, 0f)
        assertEquals(1f, editor.ratio)
        assertTrue(editor.sample.isInGamut())
    }

    @Test fun cancellationRestoresExactCoordinatesAndCannotUndoAnExternalSelection() {
        val state = StudioState()
        val editor = OklchEditor(state)
        val requested = OklchColor(.4f, .35f, 137f)
        editor.preview(requested)
        editor.finish()
        val previous = state.previousColor
        editor.slice(.5f, .8f)
        editor.finish(cancelled = true)
        assertEquals(requested, editor.sample)
        assertEquals(requested.toRgbInt(), state.color.toArgb())
        assertEquals(previous, state.previousColor)
        editor.wheel(.2f, .4f)
        state.selectColor(Color.Red)
        editor.finish(cancelled = true)
        assertEquals(Color.Red, state.color)
        assertEquals(OklchColor.fromRgb(255, 0, 0), editor.sample)
    }

    @Test fun nonFiniteInputsAndBusyStateLeaveInkUnchanged() {
        val state = StudioState()
        val editor = OklchEditor(state)
        val initial = state.color
        editor.slice(Float.NaN, 0f)
        editor.wheel(1f, Float.POSITIVE_INFINITY)
        editor.preview(editor.sample.copy(h = Float.NaN))
        editor.finish()
        assertEquals(initial, state.color)
        editor.slice(.5f, .6f)
        state.busy = true
        editor.finish()
        editor.slice(1f, .5f)
        assertEquals(initial, state.color)
        assertEquals(Color.White, state.previousColor)
    }
}
