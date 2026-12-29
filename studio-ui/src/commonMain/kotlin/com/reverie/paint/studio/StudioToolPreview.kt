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
        OpacityTarget.BRUSH -> opacity = next.toFloat()
    }
}

internal class StudioToolPreview {
    private enum class Kind { ToolSize, BrushSize, Opacity, Flow }

    private var kind by mutableStateOf<Kind?>(null)
    val visible get() = kind != null
    val brushSize get() = kind == Kind.BrushSize
    val size get() = brushSize || kind == Kind.ToolSize
    val flow get() = kind == Kind.Flow
    var pinned by mutableStateOf(false)
        private set
    var revision by mutableLongStateOf(0L)
        private set

    /** A canvas size drag adjusts the brush even while shape or liquify is selected. */
    fun showBrushSize(pinned: Boolean = false) = show(Kind.BrushSize, pinned)

    fun show(size: Boolean, pinned: Boolean = false, flow: Boolean = false) {
        val kind = when {
            size -> Kind.ToolSize
            flow -> Kind.Flow
            else -> Kind.Opacity
        }
        show(kind, pinned)
    }

    private fun show(kind: Kind, pinned: Boolean) {
        // Even another pinned preview of the same kind transfers ownership.
        revision++
        this.kind = kind
        this.pinned = pinned
    }

    fun release() {
        pinned = false
    }

    fun clear() {
        kind = null
        pinned = false
    }
}

@Composable
internal fun StudioToolPreviewOverlay(state: StudioState, modifier: Modifier = Modifier) {
    val preview = state.toolPreview
    if (!preview.visible) return
    if (!preview.pinned) {
        val revision = preview.revision
        LaunchedEffect(preview, revision) {
            delay(CIRCLE_PREVIEW_MILLIS)
            if (!preview.pinned && preview.revision == revision) preview.clear()
        }
    }
    val liquify = preview.size && !preview.brushSize && state.tool == StudioTool.Liquify
    val accent = RevoTheme.colors.accent
    PaintingCirclePreview(
        visible = !state.busy,
        color = when {
            liquify -> accent.copy(alpha = .24f)
            preview.flow -> state.color.copy(alpha = state.brushFlow)
            else -> state.color.copy(alpha = state.toolOpacity.toFloat())
        },
        diameterPx = if (preview.size) ({
            val width = when {
                preview.brushSize -> state.diameter
                state.tool.shapeType != null -> state.shapeOptions.strokeWidth
                else -> state.cursorDiameter
            }
            width * state.viewport.scale.coerceAtLeast(.001f)
        }) else null,
        speed = state.appearance.speed,
        modifier = modifier,
        rim = if (liquify) accent else Color.White,
    )
}
