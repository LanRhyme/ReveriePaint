// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.SelectionShape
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
internal fun rememberSelectionMask(state: StudioState, phase: State<Float>?): SelectionMask? {
    if (!state.tool.selects) return null
    val period = with(LocalDensity.current) { SelectionStripe.PERIOD_DP.dp.toPx() }
    return remember(period, phase) { SelectionMask(period, phase) }
}

@Composable
internal fun rememberSelectionPhase(speed: UiAnimationSpeed): State<Float>? {
    return if (speed == UiAnimationSpeed.OFF) null else {
        rememberInfiniteTransition(label = "selection").animateFloat(
            0f, 1f,
            infiniteRepeatable(
                tween(if (speed == UiAnimationSpeed.FAST) 800 else SelectionContour.CYCLE_MS, easing = LinearEasing),
            ),
            label = "selection phase",
        )
    }
}

/** One shared contour for the dashed boundary and inverse mask. Panning only changes the canvas transform. */
internal class SelectionPath {
    private val path = Path()
    private var last: CanvasArea? = null

    fun update(area: CanvasArea): Path {
        if (last === area) return path
        last = area
        path.reset()
        path.fillType = PathFillType.EvenOdd
        val x = area.x.toFloat()
        val y = area.y.toFloat()
        when (val shape = area.shape) {
            SelectionShape.Rectangle -> path.addRect(Rect(x, y, x + area.width, y + area.height))
            SelectionShape.Ellipse -> path.addOval(Rect(x, y, x + area.width, y + area.height))
            is SelectionShape.Compound -> {
                var open = false
                val xy = shape.xy
                for (i in 0 until xy.lastIndex step 2) {
                    val px = xy[i]
                    val py = xy[i + 1]
                    if (px == -1 && py == -1) {
                        if (open) path.close()
                        open = false
                    } else if (!open) {
                        path.moveTo(x + px, y + py)
                        open = true
                    } else {
                        path.lineTo(x + px, y + py)
                    }
                }
                if (open) path.close()
            }
            is SelectionShape.Lasso -> {
                val xy = shape.xy
                if (xy.size >= 2) path.moveTo(x + xy[0], y + xy[1])
                for (i in 2 until xy.lastIndex step 2) path.lineTo(x + xy[i], y + xy[i + 1])
                if (xy.size >= 6) path.close()
            }
        }
        return path
    }
}

internal class SelectionMask(private val period: Float, private val phase: State<Float>?) {
    val progress get() = phase?.value ?: 0f

    private val stripes = Brush.linearGradient(
        0f to Color(SelectionStripe.DARK), .5f to Color(SelectionStripe.DARK),
        .5f to Color(SelectionStripe.LIGHT), 1f to Color(SelectionStripe.LIGHT),
        end = Offset(period / 2f, -period / 2f), tileMode = TileMode.Repeated,
    )

    fun draw(scope: DrawScope, state: StudioState, path: Path, previous: Path? = null) = with(scope) {
        val viewport = state.viewport
        val view = viewport.view
        val scale = viewport.scale
        if (scale <= 0 || !scale.isFinite()) return@with
        val width = state.document.width.toFloat()
        val height = state.document.height.toFloat()
        val offset = progress * period
        val alpha = SelectionStripe.alpha(state.appearance.selectionMaskOpacity) / 255f
        // Clip in document coordinates, then undo the viewport for screen-fixed stripe spacing.
        fun shade() {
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
        clipRect(0f, 0f, width, height) {
            if (previous == null || state.selectionMode == 0) {
                clipPath(path, ClipOp.Difference) { shade() }
            } else if (state.selectionMode == 1) {
                clipPath(previous, ClipOp.Difference) { clipPath(path, ClipOp.Difference) { shade() } }
            } else {
                // Shade disjoint regions so subtract/intersect never apply the stripe opacity twice.
                clipPath(previous, ClipOp.Difference) { shade() }
                val op = if (state.selectionMode == 2) ClipOp.Intersect else ClipOp.Difference
                clipPath(previous) { clipPath(path, op) { shade() } }
            }
        }
    }
}
