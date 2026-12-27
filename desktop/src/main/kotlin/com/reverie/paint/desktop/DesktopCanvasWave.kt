// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import com.reverie.paint.model.DistortionWavePalette
import com.reverie.paint.model.DistortionWaveStyle
import com.reverie.paint.model.RenderScheduleMode
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.WaveFront
import com.reverie.paint.model.WaveParticle
import com.reverie.paint.model.WaveRgb
import com.reverie.paint.model.WaveSize
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.drawWaveHighlights
import com.reverie.paint.studio.drawWaveParticles
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

/** Each successful document replacement gets a distinct identity, even at the same animation speed. */
internal class CanvasOpeningWave private constructor(val style: DistortionWaveStyle) {
    companion object {
        fun start(state: StudioState): CanvasOpeningWave? {
            val appearance = state.appearance
            val schedule = state.renderScheduleMode
            if (!appearance.canvasOpenWaveEnabled || appearance.speed == UiAnimationSpeed.OFF ||
                schedule == RenderScheduleMode.POWER_SAVER
            ) return null
            val style = DistortionWaveStyle.forSpeed(appearance.speed, 36f * appearance.cornerScale)
            return CanvasOpeningWave(
                if (schedule == RenderScheduleMode.BALANCED) style.copy(particleCount = style.particleCount / 2)
                else style,
            )
        }
    }
}

/** Draw only on the canvas overlay. Keep pointer routing, tools, and the document render target untouched. */
@Composable
internal fun DesktopCanvasWave(wave: CanvasOpeningWave, dark: Boolean, finish: (CanvasOpeningWave) -> Unit) {
    val style = wave.style
    val accent = RevoTheme.colors.accent
    val palette = remember(accent, dark) {
        DistortionWavePalette.fromMorandiAccent(WaveRgb(accent.red, accent.green, accent.blue), dark)
    }
    val particles = remember(style) { List(style.particleCount) { WaveParticle(it, style) } }
    val position = remember { FloatArray(2) }
    val elapsed = remember(wave) { Animatable(0f) }
    LaunchedEffect(wave) {
        try {
            val seconds = style.postLaunchDuration
            elapsed.animateTo(seconds, tween((seconds * 1000f).roundToInt(), easing = LinearEasing))
        } finally {
            finish(wave)
        }
    }
    Canvas(Modifier.fillMaxSize().clipToBounds()) {
        if (size.isEmpty()) return@Canvas
        val viewport = WaveSize(size.width / density, size.height / density)
        val front = WaveFront.sweeping(elapsed.value, 0f, null, viewport, style)
        drawWaveHighlights(front, style, palette, density)
        drawWaveParticles(particles, front, density, position)
    }
}
