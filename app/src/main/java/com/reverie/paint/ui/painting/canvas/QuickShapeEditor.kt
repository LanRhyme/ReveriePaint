/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.canvas

import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.QuickShapeStage
import com.reverie.paint.core.cancelQuickShape
import com.reverie.paint.core.commitQuickShape
import com.reverie.paint.core.finishQuickShapeDrag
import com.reverie.paint.core.requestQuickShapePreview
import com.reverie.paint.core.previewQuickShapeFrame
import com.reverie.paint.ui.painting.PaintingIconButton
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.model.CanvasFit
import com.reverie.paint.model.CanvasViewTransform
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.QuickShapeGeometry
import com.reverie.paint.model.QuickShapeViewportGesture
import com.reverie.paint.ui.painting.panels.QuickShapeTopBar
import com.reverie.paint.ui.painting.panels.labelRes
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.glassBorder

/** Modal editor prevents document/tool changes under an unfinished brush stroke. */
@Composable
internal fun QuickShapeEditor(
    vm: PaintViewModel,
    zoom: State<Float>, rotation: State<Float>, panX: State<Float>, panY: State<Float>,
    fitScale: Float,
    onViewTransform: (zoom: Float, rotation: Float, panX: Float, panY: Float) -> Unit = { _, _, _, _ -> },
    topPadding: androidx.compose.ui.unit.Dp = 48.dp,
    modifier: Modifier = Modifier,
) {
    val type = remember(vm) { derivedStateOf { vm.activeQuickShape?.type } }.value ?: return
    val draft = vm.quickShapeDraft ?: return
    val motion = draft.motion
    LaunchedEffect(draft, motion) {
        if (motion == null) return@LaunchedEffect
        animate(0f, 1f, animationSpec = Motion.exitTween(180)) { progress, _ ->
            if (progress > 0f) vm.previewQuickShapeFrame(draft, motion, progress)
        }
    }
    if (draft.stage != QuickShapeStage.EDITING) {
        val corners = RoundedCornerShape(Theme.corners.panel)
        Box(modifier) {
            Row(
                Modifier.align(Alignment.TopCenter).padding(top = topPadding)
                    .background(Morandi.panel, corners).glassBorder(corners).padding(5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (draft.stage == QuickShapeStage.HOLDING) {
                    Text(
                        stringResource(R.string.quick_shape_drag_hint, stringResource(type.labelRes())),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        color = Morandi.text, fontSize = 12.sp,
                    )
                } else {
                    val enabled = !vm.quickShapeCommitting
                    PaintingIconButton(
                        icon = R.drawable.ic_undo,
                        description = stringResource(R.string.quick_shape_keep_freehand),
                        onClick = { vm.cancelQuickShape() },
                        enabled = enabled,
                    )
                    RevoTextButton(enabled = enabled, onClick = { draft.stage = QuickShapeStage.EDITING }) {
                        Icon(painterResource(R.drawable.ic_pencil), null, Modifier.size(16.dp))
                        Text(
                            stringResource(R.string.quick_shape_edit_action, stringResource(type.labelRes())),
                            fontSize = 13.sp,
                        )
                    }
                    PaintingIconButton(
                        icon = R.drawable.ic_check,
                        description = stringResource(R.string.confirm),
                        onClick = { vm.commitQuickShape() },
                        enabled = enabled,
                        tint = Morandi.accent,
                    )
                }
            }
        }
        return
    }
    var reshapePointer by remember { mutableStateOf<PointerId?>(null) }
    val transform = remember { CanvasViewTransform() }
    val viewportGesture = remember { QuickShapeViewportGesture() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val scale by rememberUpdatedState(fitScale)
    val density = LocalDensity.current.density
    val point = remember { FloatArray(2) }
    fun updateTransform() = transform.update(size.width, size.height, panX.value, panY.value,
        zoom.value, scale, rotation.value, vm.renderW, vm.renderH, vm.docWidth, vm.docHeight,
        vm.viewFlipX, vm.viewFlipY)
    Box(modifier) {
        Canvas(Modifier.fillMaxSize().onSizeChanged { size = it }.pointerInput(vm) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                updateTransform()
                val original = vm.activeQuickShape ?: return@awaitEachGesture
                transform.screenToDoc(down.position.x, down.position.y, point)
                val from = Point2D(point[0], point[1])
                var handle = -1
                var nearest = 24f * density
                QuickShapeGeometry.handles(original, vm.quickShapeBoxHandlesEnabled).forEachIndexed { i, p ->
                    transform.docToScreen(p.x, p.y, point)
                    val distance = (Offset(point[0], point[1]) - down.position).getDistance()
                    if (distance < nearest) { nearest = distance; handle = i }
                }
                val reshape = reshapePointer != null
                var cancelled = vm.quickShapeCommitting
                // 编辑器是 zIndex 最高的全屏 overlay, 双指事件到不了 CanvasTouchView。
                // 单指仍然抓手柄/拖形状; 双指改为驱动画布平移/缩放, 避免控制点被
                // 顶部胶囊盖住时连画布都无法移动 (编辑期间画布不再被锁死)。
                var dragged = false
                var twoFinger = false
                viewportGesture.reset()
                do {
                    val event = awaitPointerEvent()
                    var first: PointerInputChange? = null
                    var second: PointerInputChange? = null
                    // The held contour modifier is not a viewport finger; avoid a per-event List.
                    for (index in event.changes.indices) {
                        val pointer = event.changes[index]
                        if (!pointer.pressed || pointer.id == reshapePointer) continue
                        if (first == null) first = pointer else { second = pointer; break }
                    }
                    if (first != null && second != null) {
                        if (!twoFinger) vm.finishQuickShapeDrag()
                        twoFinger = true
                        cancelled = true
                        if (viewportGesture.update(
                                first.id.value, first.position.x, first.position.y,
                                second.id.value, second.position.x, second.position.y,
                                size.width, size.height, zoom.value, panX.value, panY.value,
                                vm.isViewTransformLocked,
                                minimumZoom = CanvasFit.minimumZoom(vm.isInfiniteCanvas, scale),
                            )) {
                            onViewTransform(
                                viewportGesture.zoom, rotation.value, viewportGesture.panX, viewportGesture.panY,
                            )
                            updateTransform()
                        }
                    } else {
                        viewportGesture.reset()
                    }
                    if (!twoFinger) {
                        if (event.changes.count { it.pressed && it.id != reshapePointer } > 1 ||
                            (reshape && reshapePointer == null)) cancelled = true
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (!cancelled && !vm.quickShapeCommitting && change != null &&
                            (change.pressed || change.previousPressed)) {
                            if ((change.position - down.position).getDistance() > 2f * density) dragged = true
                            if (!dragged) {
                                if (!change.pressed && handle < 0 && !reshape) vm.commitQuickShape()
                                event.changes.forEach { it.consume() }
                                continue
                            }
                            transform.screenToDoc(change.position.x, change.position.y, point)
                            val updated = QuickShapeGeometry.drag(original, handle, from, Point2D(point[0], point[1]),
                                vm.quickShapeAngleSnapEnabled, reshape, vm.quickShapeBoxHandlesEnabled,
                                vm.quickShapeCurvedContourEnabled)
                            vm.activeQuickShape = updated
                            vm.requestQuickShapePreview(
                                updated, dragging = change.pressed,
                                translationBase = if (handle < 0 && change.pressed) original else null,
                            )
                        }
                    }
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
                vm.finishQuickShapeDrag()
            }
        }) {
            updateTransform()
            val shape = vm.activeQuickShape ?: return@Canvas
            val handles = QuickShapeGeometry.handles(shape, vm.quickShapeBoxHandlesEnabled)
            handles.forEachIndexed { i, p ->
                transform.docToScreen(p.x, p.y, point)
                val pos = Offset(point[0], point[1])
                drawCircle(Morandi.panel.copy(alpha = 0.75f), 7f * density, pos)
                drawCircle(Morandi.accent.copy(alpha = 0.85f), 7f * density, pos, style = Stroke(1.5f * density))
                if (i == QuickShapeGeometry.rotationHandle(shape, vm.quickShapeBoxHandlesEnabled)) {
                    drawCircle(Morandi.accent, 3f * density, pos)
                }
            }
        }
        QuickShapeTopBar(vm, Modifier.align(Alignment.TopCenter).padding(top = topPadding, start = 12.dp, end = 12.dp),
            reshapeHeld = reshapePointer != null, onReshapePointer = { reshapePointer = it })
    }
}
