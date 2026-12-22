// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.workspace

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.pinnedPluginEntries
import com.reverie.paint.model.MAX_WORKSPACE_CLIPS
import com.reverie.paint.model.UiClipSnapshot
import com.reverie.paint.model.workspace.*
import kotlin.math.roundToInt

/** One fixed AndroidView call site. Only the bounds of its rectangular viewport change on commit. */
internal class StudioFrame(
    val geometry: DockGeometry,
    val scale: Float,
    val inset: Offset,
    val root: Offset,
    temporaryColor: PaletteAnchor?,
) {
    val layout = geometry.workspace
    var moving by mutableStateOf<DockNode?>(null)
    var source = DockRect(0f, 0f, 0f, 0f)
    var travel by mutableStateOf(source)
    val viewport = geometry.cells.single { DockItem.CANVAS in it.node.items }
    val canvasVisible = layout.visible(DockItem.CANVAS)
    val body = viewport.bounds.run {
        copy(y = y + HANDLE_HEIGHT, h = (h - HANDLE_HEIGHT).coerceAtLeast(1f))
    }

    val paletteBounds = temporaryColor?.bounds(body, geometry.floatingArea, scale)

    fun level(window: DockWindow?): Float =
        if (window == null) 0f else (layout.windows.indexOf(window) + 1).toFloat()

    fun origin(rect: DockRect) = IntOffset(
        (inset.x + rect.x * scale).roundToInt(),
        (inset.y + rect.y * scale).roundToInt(),
    )

    val canvasOrigin = origin(body)
    val canvasLevel = level(viewport.window)

    fun toCanvas(point: Offset): Offset = point - root - Offset(canvasOrigin.x.toFloat(), canvasOrigin.y.toFloat())

    fun acceptsDrop(p: Offset): Boolean {
        val local = toCanvas(p)
        if (!canvasVisible || local.x !in 0f..(body.w * scale) || local.y !in 0f..(body.h * scale)) return false
        if (paletteBounds?.contains(local.x / scale + body.x, local.y / scale + body.y) == true) return false
        return geometry.floating.none {
            level(it.window) > canvasLevel && it.bounds.contains(local.x / scale + body.x, local.y / scale + body.y)
        }
    }

    // Only windows in front of the canvas can cut holes in the real-ink surface.
    fun clips(): UiClipSnapshot {
        val clips = FloatArray(MAX_WORKSPACE_CLIPS * 4)
        var i = 0
        fun add(rect: DockRect, pad: Float) {
            clips[i++] = root.x + inset.x + (rect.x - pad) * scale
            clips[i++] = root.y + inset.y + (rect.y - pad) * scale
            clips[i++] = root.x + inset.x + (rect.x + rect.w + pad) * scale
            clips[i++] = root.y + inset.y + (rect.y + rect.h + pad) * scale
        }
        // Docked siblings and our own title bar are outside the viewport, including when floated.
        geometry.floating.forEach { if (level(it.window) > canvasLevel) add(it.bounds, 8f) }
        paletteBounds?.let { add(it, 8f) }
        return UiClipSnapshot.copyOf(clips, i / 4, MAX_WORKSPACE_CLIPS)
    }
}

internal class StudioHost {
    var size by mutableStateOf(IntSize.Zero)
    var root by mutableStateOf(Offset.Zero)
    var dragging by mutableStateOf(false)
    private var shiftMask = 0
    val shiftHeld get() = shiftMask != 0
    var onShiftChanged: ((Boolean) -> Unit)? = null

    fun shift(key: Key, pressed: Boolean) {
        val bit = when (key) {
            Key.ShiftLeft -> 1
            Key.ShiftRight -> 2
            else -> return
        }
        val previous = shiftHeld
        shiftMask = if (pressed) shiftMask or bit else shiftMask and bit.inv()
        if (previous != shiftHeld) onShiftChanged?.invoke(shiftHeld)
    }

    fun clearModifiers() {
        shiftMask = 0
        onShiftChanged = null
    }
}

internal fun Modifier.measureStudio(host: StudioHost) = onGloballyPositioned {
    host.size = it.size
    host.root = it.positionInRoot()
}.onPreviewKeyEvent {
    // Some keyboards report Shift separately from touch/pen events. Keep shortcuts available to children.
    host.shift(it.key, it.type == KeyEventType.KeyDown)
    false
}

internal fun Modifier.studioAt(frame: StudioFrame, rect: DockRect, z: Float): Modifier {
    val pos = frame.origin(rect)
    return absoluteOffset { pos }.size(rect.w.dp, rect.h.dp).zIndex(z)
}

@Composable
internal fun studioFrame(vm: PaintViewModel, host: StudioHost, density: Density): StudioFrame? {
    val insets = WindowInsets.safeDrawing
    val d = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val inset = Offset(insets.getLeft(d, direction).toFloat(), insets.getTop(d).toFloat())
    val width = (host.size.width - inset.x - insets.getRight(d, direction)) / density.density
    val height = (host.size.height - inset.y - insets.getBottom(d)) / density.density
    if (width <= 0 || height <= 0) return null
    val layout = vm.studioLayout
    val palette = vm.workspaceWindows.temporaryColor
    val root = host.root
    // Immersive mode can report zero navigation bar height while the taskbar still intercepts swipes.
    // Reserve space only for floating grips. Docked content continues to fill the painting surface.
    val gestures = WindowInsets.systemGestures
    val left = ((gestures.getLeft(d, direction) - inset.x) / density.density).coerceIn(0f, width / 4)
    val right = ((gestures.getRight(d, direction) - insets.getRight(d, direction)) / density.density)
        .coerceIn(0f, width / 4)
    val bottom = ((maxOf(gestures.getBottom(d).toFloat(), 24f * d.density) - insets.getBottom(d)) / density.density)
        .coerceIn(0f, height / 4)
    val rails = RailMetrics(vm.pinnedTools.size + vm.pinnedPluginEntries.size + 1, vm.quickSliderHeightDp)
    val frame = remember(layout, width, height, density, inset, root, left, right, bottom, rails, palette) {
        val area = DockRect(left, 0f, width - left - right, height - bottom)
        StudioFrame(DockGeometry(layout, width, height, area, rails), density.density, inset, root, palette)
    }
    val tracker = vm.panelOcclusion
    val owner = remember(tracker) { tracker.nextToken() }
    DisposableEffect(tracker, owner) {
        onDispose {
            tracker.clearWorkspace(owner)
            host.dragging = false
        }
    }
    val clips = remember(frame) { frame.clips() }
    SideEffect {
        tracker.updateWorkspace(owner, clips, root.x + frame.canvasOrigin.x, root.y + frame.canvasOrigin.y)
    }
    return frame
}

/** Move the display list only. The drag handle keeps its input coordinates until the drop commits. */
internal fun Modifier.followDrag(frame: StudioFrame, node: DockNode, window: DockWindow?, rect: DockRect) =
    composed {
        val moving = frame.moving
        val follows = moving != null && (moving == node || moving == window?.root)
        Modifier.zIndex(if (follows) 40f else 0f).drawWithContent {
            if (!follows) {
                drawContent()
            } else {
                val from = frame.source
                val to = frame.travel
                val sx = to.w / from.w.coerceAtLeast(1f)
                val sy = to.h / from.h.coerceAtLeast(1f)
                val px = (to.x - from.x + (rect.x - from.x) * (sx - 1f)) * frame.scale
                val py = (to.y - from.y + (rect.y - from.y) * (sy - 1f)) * frame.scale
                withTransform({
                    translate(px, py)
                    scale(sx, sy, Offset.Zero)
                }) { this@drawWithContent.drawContent() }
            }
        }
    }

/** Canvas is measured with the normal painting density, independent of the scaled toolbars. */
@Composable
internal fun Modifier.studioCanvas(frame: StudioFrame?): Modifier {
    if (frame == null) return fillMaxSize()
    val density = LocalDensity.current
    val pos = if (frame.canvasVisible) frame.canvasOrigin else IntOffset(
        -(frame.body.w * frame.scale).roundToInt() - 2, 0,
    )
    return absoluteOffset { pos }
        .size(
            with(density) { (frame.body.w * frame.scale).toDp().coerceAtLeast(1f.toDp()) },
            with(density) { (frame.body.h * frame.scale).toDp().coerceAtLeast(1f.toDp()) },
        )
        .then(
            if (frame.canvasVisible) Modifier.followDrag(frame, frame.viewport.node, frame.viewport.window, frame.body)
            else Modifier,
        )
        .clipToBounds()
}
