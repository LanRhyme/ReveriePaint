// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.SYMMETRY_RAY_COUNT_MAX
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme

internal enum class PanelFade(val alpha: Float) { Reset(1f), Near(.5f), Away(1f) }

internal class StrokePanel {
    var bounds = Rect.Zero
    var fade by mutableStateOf(PanelFade.Reset)

    fun evaluate(left: Float, top: Float, right: Float, bottom: Float, radius: Float, density: Float) {
        val box = bounds
        if (box.isEmpty) return
        val dx = maxOf(0f, box.left - right, left - box.right)
        val dy = maxOf(0f, box.top - bottom, top - box.bottom)
        val faded = fade == PanelFade.Near
        val reach = radius + (if (faded) 40f else 32f) * density
        val close = dx * dx + dy * dy <= reach * reach
        if (close != faded) fade = if (close) PanelFade.Near else PanelFade.Away
    }
}

/** UI-thread only. The canvas and visible panel surfaces share physical root coordinates. */
class StudioPanelEvasion internal constructor(private val state: StudioState) {
    internal val panels = mutableListOf<StrokePanel>()
    internal var origin = Offset.Zero
    internal var scope: CoroutineScope? = null
    private val point = FloatArray(2)
    private val mirrorX = FloatArray(2 * SYMMETRY_RAY_COUNT_MAX)
    private val mirrorY = FloatArray(mirrorX.size)
    private var restore: Job? = null
    internal var active = false
        private set
    private var lastX = 0f
    private var lastY = 0f
    private var density = 1f
    private var diameter = 0f
    private var preset: StudioPreset? = null
    private var stamp: StampPreset? = null
    private var symmetry: DrawingGuideConfig? = null

    fun begin(
        x: Float, y: Float, pressure: Float, density: Float, diameter: Float,
        preset: StudioPreset?, guide: DrawingGuideConfig, stamp: StampPreset? = null,
        tilt: PenTilt = PenTilt.Upright,
    ) {
        if (panels.isEmpty() || !state.appearance.autoHidePanelsOnStroke) return
        restore?.cancel()
        restore = null
        this.density = density
        this.diameter = diameter
        this.preset = preset
        this.stamp = stamp
        symmetry = guide.takeIf { it.assistedDrawing && it.mode == GuideMode.SYMMETRY }
        active = true
        state.viewport.docToScreen(x, y, point)
        lastX = point[0]
        lastY = point[1]
        move(x, y, pressure, x, y, tilt)
    }

    /** Include the swept tip, smoothed/assisted sample and any mirror copies without allocating per sample. */
    fun move(x: Float, y: Float, pressure: Float, inkX: Float, inkY: Float, tilt: PenTilt = PenTilt.Upright) {
        if (!active || panels.isEmpty()) return
        val view = state.viewport
        view.docToScreen(x, y, point)
        val px = point[0]
        val py = point[1]
        if (!px.isFinite() || !py.isFinite()) return
        view.docToScreen(inkX, inkY, point)
        var left = minOf(lastX, px, point[0])
        var top = minOf(lastY, py, point[1])
        var right = maxOf(lastX, px, point[0])
        var bottom = maxOf(lastY, py, point[1])
        lastX = px
        lastY = py
        val guide = symmetry
        if (guide != null) {
            val count = guide.writeSymmetricPoints(x, y, state.document.width, state.document.height, mirrorX, mirrorY)
            for (i in 0 until count) {
                view.docToScreen(mirrorX[i], mirrorY[i], point)
                left = minOf(left, point[0])
                top = minOf(top, point[1])
                right = maxOf(right, point[0])
                bottom = maxOf(bottom, point[1])
            }
        }
        val fraction = cursorSizeFraction(pressure, preset, stamp, tilt)
        val radius = (diameter * view.scale * .5f * fraction).coerceAtLeast(.75f)
        for (i in panels.indices) {
            panels[i].evaluate(left + origin.x, top + origin.y, right + origin.x, bottom + origin.y, radius, density)
        }
    }

    fun up() {
        if (!active) return
        active = false
        preset = null
        stamp = null
        symmetry = null
        if (panels.none { it.fade == PanelFade.Near }) return
        val host = scope ?: return cancel()
        restore = host.launch {
            delay(80)
            restore = null
            this@StudioPanelEvasion.cancel()
        }
    }

    fun cancel() {
        restore?.cancel()
        restore = null
        active = false
        preset = null
        stamp = null
        symmetry = null
        for (i in panels.indices) panels[i].fade = PanelFade.Reset
    }
}

/** One owner per layout keeps the short post-stroke delay alive across floating panel changes. */
@Composable
internal fun rememberPanelEvasion(state: StudioState): StudioPanelEvasion {
    val tracker = state.panelEvasion
    val scope = rememberCoroutineScope()
    DisposableEffect(tracker, state.style.mode, state.tool, state.appearance.autoHidePanelsOnStroke) {
        tracker.scope = scope
        onDispose {
            tracker.cancel()
            tracker.scope = null
        }
    }
    return tracker
}

/** Register inside placement and rail padding. Opacity never changes hit testing or panel geometry. */
@Composable
internal fun Modifier.fadeDuringStroke(
    state: StudioState, eligible: Boolean, allowStudio: Boolean = false,
): Modifier {
    // The guide overlay floats over every layout. Docked studio panels never register.
    if (!eligible || (state.studio && !allowStudio) || !state.appearance.autoHidePanelsOnStroke) return this
    val tracker = state.panelEvasion
    val panel = remember(tracker) { StrokePanel() }
    DisposableEffect(panel) {
        tracker.panels.add(panel)
        onDispose { tracker.panels.remove(panel) }
    }
    val opacity = remember(panel) { Animatable(1f) }
    val animate = RevoTheme.motion != RevoMotion.Off
    LaunchedEffect(panel, animate) {
        snapshotFlow { panel.fade }.collectLatest { fade ->
            if (!animate || fade == PanelFade.Reset) opacity.snapTo(fade.alpha)
            else opacity.animateTo(
                fade.alpha,
                tween(70, easing = if (fade == PanelFade.Near) FastOutSlowInEasing else FastOutLinearInEasing),
            )
        }
    }
    return onGloballyPositioned {
        panel.bounds = it.boundsInRoot()
        if (panel.bounds.isEmpty) panel.fade = PanelFade.Reset
    }.graphicsLayer {
        alpha = if (animate && panel.fade != PanelFade.Reset) opacity.value else panel.fade.alpha
    }
}
