// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.DistortionWaveStyle
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.WaveFront
import com.reverie.paint.model.WaveRect
import com.reverie.paint.model.WaveSize
import com.reverie.paint.studio.LocalCanvasChromeRevealed
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoWaveReveal

internal const val resumesWaveGathering = false

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun CanvasSceneTransition(
    visible: Boolean, retainBackground: Boolean, modifier: Modifier, sourceBounds: Rect?,
    focus: Offset?, gatheringStart: Long?, creating: Boolean,
    background: @Composable () -> Unit, content: @Composable () -> Unit,
) {
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    // In 0.1.2 cancellation closes the native pipeline while the old draw node can
    // still see its overlay. Retire the node with the effect, keeping both scenes alive.
    val home = remember { movableContentOf<@Composable () -> Unit> { it() } }
    val canvas = remember { movableContentOf<@Composable () -> Unit> { it() } }
    val transition = remember(visible) { Any() }
    var resized by remember { mutableStateOf<Any?>(null) }
    key(RevoTheme.motion, LocalDensity.current.density, resized) {
        RevoWaveReveal(
            visible = visible, retainBackground = retainBackground, sourceBounds = sourceBounds,
            modifier = modifier.onSizeChanged {
                // Only the first resize can interrupt this transition. Ignore initial measurement.
                if (viewport != IntSize.Zero && viewport != it) resized = transition
                viewport = it
            },
            background = { home(background) },
        ) {
            canvas {
                val cleared = rememberChromeRelease(viewport, sourceBounds)
                CompositionLocalProvider(LocalCanvasChromeRevealed provides cleared, content = content)
            }
        }
    }
}

// RevoUI 0.1.2 mounts the incoming scene after capturing the outgoing one, but only its
// newer overload signals clearance. Use the shared wave geometry for the rails until then.
// An initial canvas or a plain fade mounts before the first layout and has no wave to wait for.
@Composable
private fun rememberChromeRelease(viewport: IntSize, sourceBounds: Rect?): Boolean {
    val density = LocalDensity.current.density
    val motion = RevoTheme.motion
    val initialViewport = remember { viewport }
    val initialMotion = remember { motion }
    val initialDensity = remember { density }
    var cleared by remember {
        mutableStateOf(viewport.width < 16 || viewport.height < 16 || motion == RevoMotion.Off)
    }
    if (!cleared) LaunchedEffect(viewport, density, motion) {
        val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        // RevoUI cancels its overlay on resize, density or motion changes.
        if (scale > 0f && viewport == initialViewport && motion == initialMotion && density == initialDensity) {
            val speed = if (motion == RevoMotion.Fast) UiAnimationSpeed.FAST else UiAnimationSpeed.NORMAL
            val style = DistortionWaveStyle.forSpeed(speed, cornerRadiusDp = 32f)
            val size = WaveSize(viewport.width / density, viewport.height / density)
            val source = sourceBounds?.let { WaveRect(it.left, it.top, it.right, it.bottom).scaleBy(1f / density) }
            val start = withFrameNanos { it }
            fun elapsed(now: Long, since: Long) = (now - since) / 1_000_000_000f / scale
            var launch = start
            // Never count a stalled gathering frame as time already spent sweeping.
            while (elapsed(launch, start) < style.anticipation) launch = withFrameNanos { it }
            do {
                val time = withFrameNanos { elapsed(it, launch) }
                val front = WaveFront.sweeping(time, elapsed(launch, start), source, size, style)
            } while (!front.hasCleared && time < style.postLaunchDuration)
        }
        cleared = true
    }
    return cleared
}
