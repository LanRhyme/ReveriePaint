// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.core.animateIntSizeAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrain
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.DockRect
import com.reverie.paint.model.workspace.Tabs
import kotlin.math.abs
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.rememberRevoPosition
import top.reverienook.revo.ui.revoPlacement

internal const val StudioTabPeriod = 245
private const val DockPeriod = 180

/** Follow the tab strip across panel changes. Never animate the actual canvas or the hit area. */
@Composable
fun Modifier.studioTabArrival(tabs: Tabs): Modifier {
    if (tabs.items.size < 2 || RevoTheme.motion == RevoMotion.Off) return this
    val index = tabs.items.indexOf(tabs.active)
    val canvas = tabs.active == DockItem.CANVAS
    val position by rememberRevoPosition(
        targetValue = index.toFloat(), tracking = canvas, durationMillis = StudioTabPeriod, label = "studioActiveTab",
    )
    if (canvas) return this
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return graphicsLayer {
        val delta = (index - position).coerceIn(-1f, 1f)
        translationX = delta * minOf(size.width * .04f, 10.dp.toPx()) * if (rtl) -1f else 1f
        alpha = 1f - .32f * abs(delta)
    }
}

/** Animate discrete snap targets only. The host keeps its drag geometry and release coordinates. */
@Composable
fun Modifier.dockHighlight(
    rect: DockRect,
    z: Float,
    color: Color,
    origin: IntOffset? = null,
    scale: Float = LocalDensity.current.density,
): Modifier {
    val motion = RevoTheme.motion
    val at = origin ?: IntOffset((rect.x * scale).roundToInt(), (rect.y * scale).roundToInt())
    // Desktop rounds shared edges together. Android supplies the inset-aware origin of a dp-sized cell.
    val target = if (origin == null) {
        IntSize(((rect.x + rect.w) * scale).roundToInt() - at.x, ((rect.y + rect.h) * scale).roundToInt() - at.y)
    } else IntSize((rect.w * scale).roundToInt(), (rect.h * scale).roundToInt())
    val extent by animateIntSizeAsState(
        target, motion.spatial(DockPeriod, visibilityThreshold = IntSize(1, 1)), label = "studioDockExtent",
    )
    return absoluteOffset { at }.zIndex(z)
        .revoPlacement(durationMillis = DockPeriod)
        .layout { measurable, limits ->
            val (width, height) = limits.constrain(if (motion == RevoMotion.Off) target else extent)
            val child = measurable.measure(Constraints.fixed(width, height))
            layout(width, height) { child.place(0, 0) }
        }
        .clipToBounds().background(color)
}
