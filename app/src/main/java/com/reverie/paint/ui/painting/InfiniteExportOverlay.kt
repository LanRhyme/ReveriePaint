// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.model.ExportRectDraft
import com.reverie.paint.model.InfiniteExportArea
import com.reverie.paint.model.draggedExportArea
import com.reverie.paint.ui.painting.canvas.activeTouchView
import com.reverie.paint.ui.painting.canvas.docToScreen
import com.reverie.paint.ui.painting.canvas.screenToDoc
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

/** 在原设置层接收触摸，文档和绘画工具全程保持原状。松手后可重新框选，确认才替换输入框。 */
@Composable
internal fun InfiniteExportOverlay(vm: PaintViewModel, settings: InfiniteExportSettings, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    TextInputGuard(vm)
    val view = vm.activeTouchView
    val colors = RevoTheme.colors
    var bounds by remember(view) { mutableStateOf(Rect.Zero) }
    var area by remember(view) { mutableStateOf<InfiniteExportArea?>(null) }
    val location = remember { IntArray(2) }
    val border = remember { Path() }
    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier.fillMaxSize()
                .onGloballyPositioned { coordinates ->
                    // In Studio the Android canvas may start below or beside a dock.
                    if (view != null) {
                        view.getLocationInWindow(location)
                        val origin = coordinates.positionInWindow()
                        val x = location[0] - origin.x
                        val y = location[1] - origin.y
                        bounds = Rect(x, y, x + view.width, y + view.height)
                    }
                }
                .pointerInput(view) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val frame = bounds
                        if (view == null || !frame.contains(down.position)) return@awaitEachGesture
                        val start = view.screenToDoc(down.position - frame.topLeft)
                        val previous = area
                        var dragging = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val pointer = event.changes.singleOrNull()
                            event.changes.forEach { it.consume() }
                            if (pointer == null || pointer.id != down.id || bounds != frame) {
                                area = previous
                                break
                            }
                            val distance = (pointer.position - down.position).getDistance()
                            if (!dragging && distance > viewConfiguration.touchSlop) {
                                dragging = true
                            }
                            if (dragging) {
                                val local = pointer.position - frame.topLeft
                                val end = view.screenToDoc(
                                    Offset(local.x.coerceIn(0f, frame.width), local.y.coerceIn(0f, frame.height)),
                                )
                                area = draggedExportArea(start.x, start.y, end.x, end.y)
                            }
                            if (!pointer.pressed) break
                        }
                    }
                },
        ) {
            val rect = area
            val frame = bounds
            if (view == null || frame.isEmpty) return@Canvas
            clipRect(frame.left, frame.top, frame.right, frame.bottom) {
                if (rect == null) {
                    drawRect(colors.accent, frame.topLeft, frame.size, style = Stroke(3.dp.toPx()))
                    return@clipRect
                }
                // Project all four document corners so a rotated export still follows the painted axes.
                val l = rect.x.toFloat()
                val t = rect.y.toFloat()
                val r = l + rect.width
                val b = t + rect.height
                val tl = view.docToScreen(Offset(l, t)) + frame.topLeft
                val tr = view.docToScreen(Offset(r, t)) + frame.topLeft
                val br = view.docToScreen(Offset(r, b)) + frame.topLeft
                val bl = view.docToScreen(Offset(l, b)) + frame.topLeft
                border.reset()
                border.moveTo(tl.x, tl.y)
                border.lineTo(tr.x, tr.y)
                border.lineTo(br.x, br.y)
                border.lineTo(bl.x, bl.y)
                border.close()
                clipPath(border, ClipOp.Difference) { drawRect(colors.scrim.copy(alpha = 0.48f)) }
                drawPath(border, colors.onAccent, style = Stroke(3.dp.toPx()))
                drawPath(border, colors.accent, style = Stroke(1.5.dp.toPx()))
            }
        }
        Row(
            Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(8.dp)
                .widthIn(max = 440.dp).fillMaxWidth()
                .background(colors.panel, RoundedCornerShape(RevoTheme.corners.panel))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoTextButton(onClick = onClose) { Text(stringResource(R.string.common_cancel)) }
            val selected = area
            Text(
                text = when {
                    view == null -> stringResource(R.string.infinite_export_no_view)
                    selected == null -> stringResource(R.string.infinite_export_drag)
                    else -> stringResource(R.string.export_pixel_dimension, selected.width, selected.height)
                },
                modifier = Modifier.weight(1f),
                color = colors.text,
                fontSize = 12.sp,
            )
            RevoTextButton(
                onClick = {
                    if (selected != null) {
                        settings.draft = ExportRectDraft(selected)
                        onClose()
                    }
                },
                primary = true,
                enabled = selected != null,
            ) { Text(stringResource(R.string.common_confirm)) }
        }
    }
}
