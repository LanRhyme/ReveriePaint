// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.UiAnimationSpeed

/** Selection mask palette and opacity mapping shared with Android's cached bitmap shader. */
object SelectionStripe {
    const val DARK = 0x2E141416
    const val LIGHT = 0x14141416
    const val PERIOD_DP = 18
    const val DEFAULT_OPACITY = .47f

    fun alpha(opacity: Float): Int {
        val fraction = (opacity / DEFAULT_OPACITY).coerceIn(.2f, 2f)
        return (fraction * 255).toInt().coerceIn(20, 255)
    }
}

@Composable
internal fun rememberSelectionMask(state: StudioState): SelectionMask? {
    val selected by remember(state) {
        derivedStateOf { state.selectionPreview != null || state.document.selection != null }
    }
    if (state.tool != StudioTool.Select || !selected) return null
    val speed = state.appearance.speed
    val phase = if (speed == UiAnimationSpeed.OFF) null else {
        rememberInfiniteTransition(label = "selection").animateFloat(
            0f, 1f,
            infiniteRepeatable(tween(if (speed == UiAnimationSpeed.FAST) 800 else 1200, easing = LinearEasing)),
            label = "selection phase",
        )
    }
    val period = with(LocalDensity.current) { SelectionStripe.PERIOD_DP.dp.toPx() }
    return remember(period, phase) { SelectionMask(period, phase) }
}

internal class SelectionMask(private val period: Float, private val phase: State<Float>?) {
    private val stripes = Brush.linearGradient(
        0f to Color(SelectionStripe.DARK), .5f to Color(SelectionStripe.DARK),
        .5f to Color(SelectionStripe.LIGHT), 1f to Color(SelectionStripe.LIGHT),
        end = Offset(period / 2f, -period / 2f), tileMode = TileMode.Repeated,
    )

    fun draw(scope: DrawScope, state: StudioState, selected: Offset, extent: Size) = with(scope) {
        val viewport = state.viewport
        val view = viewport.view
        val scale = viewport.scale
        if (scale <= 0 || !scale.isFinite()) return@with
        val width = state.document.width.toFloat()
        val height = state.document.height.toFloat()
        val offset = (phase?.value ?: 0f) * period
        val alpha = SelectionStripe.alpha(state.appearance.selectionMaskOpacity) / 255f
        // Clip in document coordinates, then undo the viewport for screen-fixed stripe spacing.
        clipRect(0f, 0f, width, height) {
            clipRect(selected.x, selected.y, selected.x + extent.width, selected.y + extent.height, ClipOp.Difference) {
                withTransform({
                    translate(width / 2f, height / 2f)
                    scale(
                        if (viewport.mirrored) -1f / scale else 1f / scale,
                        if (viewport.flippedY) -1f / scale else 1f / scale, Offset.Zero,
                    )
                    rotate(-view.rotation, Offset.Zero)
                    translate(-center.x - view.panX + offset, -center.y - view.panY)
                }) {
                    drawRect(stripes, Offset(-period, 0f), Size(size.width + period, size.height), alpha = alpha)
                }
            }
        }
    }
}
