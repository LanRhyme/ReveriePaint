// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.reverie.paint.model.BrushReorderLogic
import com.reverie.paint.ui.components.transition.reorderableGridMotion
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.PaintCornerShape
import kotlinx.coroutines.isActive
import top.reverienook.revo.ui.RevoTheme

/** 用网格内的绝对位置记录抓取点。下方格子让位时，原卡片在屏幕上保持跟手。 */
internal class BrushPickup(val id: String, val size: IntSize, start: IntOffset) {
    var x by mutableFloatStateOf(start.x.toFloat())
    var y by mutableFloatStateOf(start.y.toFloat())
    var left = x
    var top = y
}

internal class BrushShelfDrag<T>(
    val state: LazyGridState,
    private val original: List<T>,
    private val id: (T) -> String,
    private val pinned: Set<String>,
    private val haptic: HapticFeedback,
    private val edge: Float,
    private val maxSpeed: Float,
    private val rtl: Boolean,
) {
    var items by mutableStateOf(original)
        private set
    var pickup by mutableStateOf<BrushPickup?>(null)
        private set
    var speed = 0f
        private set

    fun start(key: String) {
        if (pickup != null || key in pinned) return
        val info = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        if (info.size.width <= 0 || info.size.height <= 0) return
        pickup = BrushPickup(key, info.size, info.offset)
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    fun move(delta: Offset) {
        val held = pickup ?: return
        val viewport = state.layoutInfo.viewportSize
        held.left += if (rtl) -delta.x else delta.x
        held.top += delta.y
        val bottom = (viewport.height - held.size.height).coerceAtLeast(0).toFloat()
        held.x = held.left.coerceIn(0f, (viewport.width - held.size.width).coerceAtLeast(0).toFloat())
        held.y = held.top.coerceIn(0f, bottom)
        speed = brushScrollFraction(held.y, bottom, edge) * maxSpeed
        reorder()
    }

    fun reorder() {
        val held = pickup ?: return
        val cx = held.x + held.size.width * .5f
        val cy = held.y + held.size.height * .5f
        val target = state.layoutInfo.visibleItemsInfo.firstOrNull {
            val origin = it.offset
            cx >= origin.x && cx < origin.x + it.size.width && cy >= origin.y && cy < origin.y + it.size.height
        } ?: return
        val key = target.key as? String ?: return
        if (key == held.id || key in pinned) return
        val from = items.indexOfFirst { id(it) == held.id }
        // 上次预览尚未重新测量时，不能按过期的索引把卡片换回去。
        if (from == target.index || items.getOrNull(target.index)?.let(id) != key) return
        items = BrushReorderLogic.moveItem(items, from, target.index) ?: return
        state.requestScrollToItem(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun finish(commit: (String, List<T>) -> Unit) {
        val held = pickup ?: return
        val order = items
        cancel()
        if (order != original) commit(held.id, order)
    }

    fun cancel() {
        pickup = null
        items = original
        speed = 0f
    }
}

@Composable
internal fun <T> rememberBrushShelfDrag(
    state: LazyGridState,
    items: List<T>,
    pinned: Set<String> = emptySet(),
    id: (T) -> String,
): BrushShelfDrag<T> {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val drag = remember(state, items, pinned, density, haptic, rtl) {
        with(density) { BrushShelfDrag(state, items, id, pinned, haptic, 40.dp.toPx(), 740.dp.toPx(), rtl) }
    }
    LaunchedEffect(drag, drag.pickup) {
        if (drag.pickup == null) return@LaunchedEffect
        var previous = withFrameNanos { it }
        while (isActive && drag.pickup != null) {
            val now = withFrameNanos { it }
            val elapsed = (now - previous).coerceIn(0L, 32_000_000L) / 1_000_000_000f
            previous = now
            if (drag.speed != 0f && state.scrollBy(drag.speed * elapsed) != 0f) drag.reorder()
        }
    }
    return drag
}

/** 原卡片提起、跟手、落回新格或取消归位。只有这一张卡片需要逐帧读取相对位移。 */
@Composable
internal fun Modifier.brushPickupMotion(scope: LazyGridItemScope, drag: BrushShelfDrag<*>, id: String): Modifier {
    val active = drag.pickup?.takeIf { it.id == id }
    var landing by remember { mutableStateOf<BrushPickup?>(null) }
    val held = active ?: landing ?: return reorderableGridMotion(scope)
    val container = LocalPinnableContainer.current
    DisposableEffect(container) {
        val pin = container?.pin()
        onDispose { pin?.release() }
    }
    val remaining = remember(held) { Animatable(1f) }
    val lift = remember(held) { Animatable(0f) }
    val motion = RevoTheme.motion
    LaunchedEffect(active, motion) {
        if (active != null) {
            landing = active
            if (Motion.enabled) lift.animateTo(1f, motion.spatial(175)) else lift.snapTo(1f)
        } else {
            if (Motion.enabled) remaining.animateTo(0f, motion.spatial(245)) else remaining.snapTo(0f)
            landing = null
        }
    }
    val color = RevoTheme.colors.panel
    val radius = RevoTheme.corners.sm
    val outline = PaintCornerShape(radius)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return zIndex(if (active != null) 2f else 1f).graphicsLayer {
        val slot = drag.state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id } ?: return@graphicsLayer
        val progress = remaining.value.coerceIn(0f, 1f)
        translationX = (held.x - slot.offset.x) * progress * if (rtl) -1f else 1f
        translationY = (held.y - slot.offset.y) * progress
        val elevation = lift.value * progress
        scaleX = 1f + .025f * elevation
        scaleY = scaleX
        shape = outline
        shadowElevation = 6.dp.toPx() * elevation
    }.drawBehind {
        drawRoundRect(color, cornerRadius = CornerRadius(radius.toPx()), alpha = remaining.value.coerceIn(0f, 1f))
    }
}
