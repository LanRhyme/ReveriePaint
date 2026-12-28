// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.reverie.paint.model.OpacityTarget
import kotlinx.coroutines.delay
import top.reverienook.revo.ui.RevoTheme

internal val StudioTool.opacityTarget: OpacityTarget
    get() = when {
        gradient -> OpacityTarget.GRADIENT
        this == StudioTool.Fill -> OpacityTarget.FILL
        else -> OpacityTarget.BRUSH
    }

/** Tools with a separate strength, fill, or stroke width keep their own secondary control. */
internal val StudioState.flowSecondary: Boolean
    get() = quickSliderMode == 1 && tool.opacityTarget == OpacityTarget.BRUSH && tool.shapeType == null &&
        tool != StudioTool.Liquify && tool != StudioTool.EncloseFill

internal val StudioState.toolOpacity: Double
    get() = when (tool.opacityTarget) {
        OpacityTarget.FILL -> sampling.fill.opacity
        OpacityTarget.GRADIENT -> gradient.opacity.toDouble()
        OpacityTarget.BRUSH -> opacity.toDouble()
    }

/** A slider may deliver a final change after a tool shortcut. Never write it to the next tool. */
internal fun StudioState.updateToolOpacity(owner: StudioTool, value: Double) {
    if (owner != tool || !value.isFinite()) return
    val target = owner.opacityTarget
    val next = target.clamp(value)
    when (target) {
        OpacityTarget.FILL -> sampling.fill = sampling.fill.copy(opacity = next)
        OpacityTarget.GRADIENT -> gradient = gradient.copy(opacity = next.toFloat())
        OpacityTarget.BRUSH -> opacity = next.toFloat().coerceAtLeast(.01f)
    }
}

internal class StudioToolPreview {
    var visible by mutableStateOf(false)
        private set
    var size by mutableStateOf(false)
        private set
    var flow by mutableStateOf(false)
        private set
    var pinned by mutableStateOf(false)
        private set
    var revision by mutableLongStateOf(0L)
        private set

    fun show(size: Boolean, pinned: Boolean = false, flow: Boolean = false) {
        if (!pinned || !this.pinned) revision++
        this.size = size
        this.flow = flow && !size
        this.pinned = pinned
        visible = true
    }

    fun release() {
        pinned = false
    }

    fun clear() {
        visible = false
        pinned = false
        flow = false
    }
}

@Composable
internal fun StudioToolPreviewOverlay(state: StudioState, modifier: Modifier = Modifier) {
    val preview = state.toolPreview
    if (!preview.visible) return
    val revision = preview.revision
    LaunchedEffect(preview, revision, preview.pinned) {
        if (!preview.pinned) {
            delay(CIRCLE_PREVIEW_MILLIS)
            if (!preview.pinned && preview.revision == revision) preview.clear()
        }
    }
    val liquify = preview.size && state.tool == StudioTool.Liquify
    val accent = RevoTheme.colors.accent
    PaintingCirclePreview(
        visible = !state.busy,
        color = when {
            liquify -> accent.copy(alpha = .24f)
            preview.flow -> state.color.copy(alpha = state.brushFlow)
            else -> state.color.copy(alpha = state.toolOpacity.toFloat())
        },
        diameterPx = if (preview.size) ({
            val width = if (state.tool.shapeType != null) state.shapeOptions.strokeWidth else state.cursorDiameter
            width * state.viewport.scale
        }) else null,
        speed = state.appearance.speed,
        modifier = modifier,
        rim = if (liquify) accent else Color.White,
    )
}
