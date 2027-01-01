// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme

@Stable
class PaintingAnchorPopupState internal constructor(initialExpanded: Boolean, noMotion: Boolean) {
    var mounted by mutableStateOf(initialExpanded)
        internal set
    var positioned by mutableStateOf(false)
        internal set
    var resolvedOrigin by mutableStateOf(TransformOrigin(0.5f, 0f))
        private set
    private var openBelow by mutableStateOf(true)
    private var startScaleX by mutableFloatStateOf(0.45f)
    private var startScaleY by mutableFloatStateOf(0.25f)
    val progress = Animatable(if (initialExpanded && noMotion) 1f else 0f)

    fun markPositioned(
        origin: TransformOrigin,
        isOpenBelow: Boolean,
        anchorScaleX: Float = 0.45f,
        anchorScaleY: Float = 0.25f,
    ) {
        if (resolvedOrigin != origin) resolvedOrigin = origin
        if (openBelow != isOpenBelow) openBelow = isOpenBelow
        if (startScaleX != anchorScaleX) startScaleX = anchorScaleX
        if (startScaleY != anchorScaleY) startScaleY = anchorScaleY
        if (!positioned) positioned = true
    }

    fun surfaceAlpha(expanded: Boolean): Float {
        if (!positioned) return 0f
        val p = progress.value
        return if (expanded) {
            (p / 0.30f).coerceIn(0f, 1f)
        } else {
            (p / 0.45f).coerceIn(0f, 1f)
        }
    }

    fun contentAlpha(expanded: Boolean): Float {
        if (!positioned) return 0f
        val p = progress.value
        return if (expanded) {
            ((p - 0.14f) / 0.50f).coerceIn(0f, 1f)
        } else {
            (p / 0.65f).coerceIn(0f, 1f)
        }
    }

    fun currentScaleX(): Float {
        val p = progress.value.coerceIn(0f, 1.15f)
        return lerp(startScaleX, 1f, p)
    }

    fun currentScaleY(): Float {
        val p = progress.value.coerceIn(0f, 1.15f)
        return lerp(startScaleY, 1f, p)
    }

    fun contentSlideYPx(density: Density): Float {
        val p = progress.value.coerceIn(0f, 1f)
        val offsetDp = if (openBelow) -8.dp else 8.dp
        return (1f - p) * with(density) { offsetDp.toPx() }
    }
}

@Composable
fun rememberPaintingAnchorPopupState(expanded: Boolean): PaintingAnchorPopupState {
    val motion = RevoTheme.motion
    val noMotion = motion == RevoMotion.Off
    // A focusable popup with motion off must not consume the next press while waiting for an
    // exit effect. Recreate only across a closed, motionless interval. A mounted popup keeps
    // its position provider and origin when the user toggles motion with the menu still open.
    val closed = noMotion && !expanded
    val state = remember(closed) { PaintingAnchorPopupState(expanded, noMotion) }
    if (closed) return state

    LaunchedEffect(expanded) {
        if (expanded) {
            state.mounted = true
        }
    }

    LaunchedEffect(expanded, state.mounted, state.positioned, motion) {
        if (!state.mounted) return@LaunchedEffect
        if (expanded) {
            if (!state.positioned) return@LaunchedEffect
            if (noMotion) {
                state.progress.snapTo(1f)
            } else {
                state.progress.animateTo(1f, motion.popupSpring())
            }
        } else {
            state.progress.animateTo(0f, motion.exitTween(140))
            state.mounted = false
            state.positioned = false
        }
    }

    return state
}
