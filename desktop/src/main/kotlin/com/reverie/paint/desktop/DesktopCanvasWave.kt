// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.DistortionWavePalette
import com.reverie.paint.model.DistortionWaveStyle
import com.reverie.paint.model.RenderScheduleMode
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.WaveFront
import com.reverie.paint.model.WaveParticle
import com.reverie.paint.model.WaveRect
import com.reverie.paint.model.WaveRgb
import com.reverie.paint.model.WaveSize
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.WaveLoadingHint
import com.reverie.paint.studio.drawWaveFrame
import com.reverie.paint.studio.drawWaveParticles
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.project_loading_progress
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

/** Bounds are window pixels. Resolve them at draw time with the current UI scale and viewport. */
internal class CanvasOpeningWave private constructor(
    val style: DistortionWaveStyle,
    val outgoing: ImageBitmap?,
    val returning: Boolean,
    private val project: String?,
    bounds: Rect?,
) {
    // StudioTheme changes composition when the first canvas frame replaces the home page.
    var gathered = 0f
    var card by mutableStateOf(bounds)
        private set

    fun track(key: String, bounds: Rect) {
        if (returning && key == project && !bounds.isEmpty) card = bounds
    }

    fun source(size: WaveSize, density: Float): WaveRect? {
        val rect = card ?: return null
        if (rect.left < -24f || rect.top < -24f || rect.right > size.width * density + 24f ||
            rect.bottom > size.height * density + 24f
        ) return null
        return WaveRect(rect.left, rect.top, rect.right, rect.bottom).scaleBy(1f / density).takeIf { it.isValid }
    }

    companion object {
        fun enabled(state: StudioState) = state.appearance.canvasOpenWaveEnabled &&
            state.appearance.speed != UiAnimationSpeed.OFF && state.renderScheduleMode != RenderScheduleMode.POWER_SAVER

        fun start(
            state: StudioState, bounds: Rect? = null, outgoing: ImageBitmap? = null,
            returning: Boolean = false, project: String? = null,
        ): CanvasOpeningWave? {
            if (!enabled(state)) return null
            val appearance = state.appearance
            val style = DistortionWaveStyle.forSpeed(appearance.speed, 36f * appearance.cornerScale)
            val count = if (state.renderScheduleMode == RenderScheduleMode.BALANCED) style.particleCount / 2
            else style.particleCount
            return CanvasOpeningWave(
                style.copy(particleCount = if (returning) minOf(count, 40) else count),
                outgoing, returning, project, bounds,
            )
        }
    }
}

@Composable
internal fun DesktopCanvasWave(
    wave: CanvasOpeningWave, dark: Boolean, gathering: Boolean = false, finish: (CanvasOpeningWave) -> Unit,
) {
    val style = wave.style
    val accent = RevoTheme.colors.accent
    val palette = remember(accent, dark) {
        DistortionWavePalette.fromMorandiAccent(WaveRgb(accent.red, accent.green, accent.blue), dark)
    }
    val particles = remember(style) { List(style.particleCount) { WaveParticle(it, style) } }
    val position = remember { FloatArray(2) }
    val path = remember { Path() }
    val elapsed = remember(wave) { Animatable(wave.gathered) }
    val duration = if (wave.returning) style.returnDuration else style.postLaunchDuration
    val hold = remember(wave, gathering) {
        if (!wave.returning && wave.outgoing != null) maxOf(wave.gathered, style.anticipation) else 0f
    }
    LaunchedEffect(wave, gathering) {
        if (gathering) {
            val start = withFrameNanos { it }
            while (true) {
                wave.gathered = (withFrameNanos { it } - start) / 1_000_000_000f
                elapsed.snapTo(wave.gathered)
            }
        }
        val remaining = (hold + duration - elapsed.value).coerceAtLeast(0f)
        elapsed.animateTo(hold + duration, tween((remaining * 1000f).roundToInt(), easing = LinearEasing))
        finish(wave)
    }
    var pixels by remember { mutableStateOf(IntSize.Zero) }
    val scale = LocalDensity.current.density
    val front by remember(wave, gathering, scale) {
        derivedStateOf {
            val viewport = WaveSize(pixels.width / scale, pixels.height / scale)
            val source = wave.source(viewport, scale)
            val time = elapsed.value
            when {
                wave.returning -> WaveFront.returning(time / duration, source, viewport, style)
                gathering || time < hold -> WaveFront.gathering(time, source, viewport, style)
                else -> WaveFront.sweeping(time - hold, hold, source, viewport, style)
            }
        }
    }
    val covered by remember(wave, gathering, scale) {
        derivedStateOf { gathering || wave.returning || (wave.outgoing != null && !front.hasCleared) }
    }
    val slow by remember(wave, gathering) { derivedStateOf { gathering && elapsed.value >= 0.6f } }
    val blocker = if (!covered) Modifier else Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent().changes.forEach { it.consume() }
        }
    }
    Box(Modifier.fillMaxSize().clipToBounds().then(blocker).onSizeChanged { pixels = it }) {
        Canvas(Modifier.fillMaxSize()) {
            if (size.isEmpty()) return@Canvas
            drawWaveFrame(size.width, size.height, density, front, style, palette, wave.outgoing, path)
            drawWaveParticles(particles, front, density, position)
        }
        val colors = RevoTheme.colors
        WaveLoadingHint(slow, colors.panelHi, colors.accent, colors.text) {
            stringResource(Res.string.project_loading_progress)
        }
    }
}
