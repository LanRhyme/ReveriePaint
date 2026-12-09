/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWidgetCanvasView.kt - 插件控件树自绘与交互画布渲染器 (矢量指令 + RGBA8888 像素缓冲)
 *
 * 坐标以逻辑 dp 为单位 (与 manifest/tree width/height 同一坐标系);
 * 交互时支持点击 tap 与拖拽 (liveDrag 开启时按 ~32ms 节流回传 move, 松手必发 end, 拖动期本地十字准星跟手反馈)
 */
package com.reverie.paint.ui.painting.plugin

import android.graphics.Bitmap
import android.graphics.Paint
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.plugin.PluginDrawCommand
import com.reverie.paint.model.plugin.PluginWidgetCanvas
import com.reverie.paint.ui.theme.Theme
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun PluginWidgetCanvasView(
    node: PluginWidgetCanvas,
    enabled: Boolean,
    onAction: PluginWidgetAction,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    val density = LocalDensity.current
    val bgColor = node.background?.let { parseCanvasHexColor(it) } ?: colors.panelHi
    val shape = RoundedCornerShape(Theme.corners.md)

    val pixelBitmap = remember(node.pixelWidth, node.pixelHeight, node.pixelsBase64) {
        decodeRgbaBitmap(node.pixelWidth, node.pixelHeight, node.pixelsBase64)
    }
    var dragPosPx by remember(node.id) { mutableStateOf<Offset?>(null) }
    var lastLiveDispatchNs by remember(node.id) { mutableStateOf(0L) }
    val textPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isSubpixelText = true
        }
    }

    fun emitPointerEvent(phase: String, posPx: Offset, widthPx: Int, heightPx: Int) {
        val id = node.id ?: return
        val xDp = (posPx.x.coerceIn(0f, widthPx.toFloat().coerceAtLeast(1f)) / density.density).toDouble()
        val yDp = (posPx.y.coerceIn(0f, heightPx.toFloat().coerceAtLeast(1f)) / density.density).toDouble()
        onAction(
            id,
            JSONObject()
                .put("x", xDp)
                .put("y", yDp)
                .put("phase", phase),
        )
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        node.label?.let { label ->
            Text(text = label, color = colors.text, fontSize = 12.sp)
        }
        val boxModifier = (if (node.width != null) Modifier.width(node.width.dp) else Modifier.fillMaxWidth())
            .height(node.height.dp)
            .clip(shape)
            .background(bgColor)
            .border(0.75.dp, colors.hairline, shape)
            .then(
                if (enabled && node.id != null) {
                    Modifier
                        .pointerInput(node.id) {
                            detectTapGestures { off ->
                                emitPointerEvent("tap", off, size.width, size.height)
                            }
                        }
                        .pointerInput(node.id, node.liveDrag) {
                            detectDragGestures(
                                onDragStart = { start ->
                                    dragPosPx = start
                                    if (node.liveDrag) {
                                        lastLiveDispatchNs = System.nanoTime()
                                        emitPointerEvent("move", start, size.width, size.height)
                                    }
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val p = change.position
                                    dragPosPx = p
                                    if (node.liveDrag) {
                                        val now = System.nanoTime()
                                        if (now - lastLiveDispatchNs >= 32_000_000L) {
                                            lastLiveDispatchNs = now
                                            emitPointerEvent("move", p, size.width, size.height)
                                        }
                                    }
                                },
                                onDragEnd = {
                                    val p = dragPosPx
                                    dragPosPx = null
                                    if (p != null) {
                                        emitPointerEvent("end", p, size.width, size.height)
                                    }
                                },
                                onDragCancel = {
                                    dragPosPx = null
                                },
                            )
                        }
                } else {
                    Modifier
                },
            )

        Box(modifier = boxModifier) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val dp = density.density
                if (pixelBitmap != null) {
                    drawImage(
                        image = pixelBitmap,
                        dstSize = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
                    )
                }

                for (cmd in node.commands) {
                    when (cmd) {
                        is PluginDrawCommand.Rect -> {
                            val c = parseCanvasHexColor(cmd.color) ?: Color.Transparent
                            val style = if (cmd.fill) Fill else Stroke(width = cmd.strokeWidth.toFloat() * dp)
                            val tl = Offset(cmd.x.toFloat() * dp, cmd.y.toFloat() * dp)
                            val sz = Size(cmd.w.toFloat() * dp, cmd.h.toFloat() * dp)
                            if (cmd.radius > 0.0) {
                                val r = cmd.radius.toFloat() * dp
                                drawRoundRect(c, tl, sz, CornerRadius(r, r), style = style)
                            } else {
                                drawRect(c, tl, sz, style = style)
                            }
                        }

                        is PluginDrawCommand.Circle -> {
                            val c = parseCanvasHexColor(cmd.color) ?: Color.Transparent
                            val style = if (cmd.fill) Fill else Stroke(width = cmd.strokeWidth.toFloat() * dp)
                            drawCircle(
                                color = c,
                                radius = cmd.r.toFloat() * dp,
                                center = Offset(cmd.cx.toFloat() * dp, cmd.cy.toFloat() * dp),
                                style = style,
                            )
                        }

                        is PluginDrawCommand.Line -> {
                            val c = parseCanvasHexColor(cmd.color) ?: Color.Transparent
                            drawLine(
                                color = c,
                                start = Offset(cmd.x1.toFloat() * dp, cmd.y1.toFloat() * dp),
                                end = Offset(cmd.x2.toFloat() * dp, cmd.y2.toFloat() * dp),
                                strokeWidth = cmd.strokeWidth.toFloat() * dp,
                                cap = StrokeCap.Round,
                            )
                        }

                        is PluginDrawCommand.Path -> {
                            val c = parseCanvasHexColor(cmd.color) ?: Color.Transparent
                            val p = Path()
                            cmd.points.forEachIndexed { idx, (px, py) ->
                                val sx = px.toFloat() * dp
                                val sy = py.toFloat() * dp
                                if (idx == 0) p.moveTo(sx, sy) else p.lineTo(sx, sy)
                            }
                            if (cmd.closed) p.close()
                            val style = if (cmd.fill) {
                                Fill
                            } else {
                                Stroke(
                                    width = cmd.strokeWidth.toFloat() * dp,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                )
                            }
                            drawPath(path = p, color = c, style = style)
                        }

                        is PluginDrawCommand.Arc -> {
                            val c = parseCanvasHexColor(cmd.color) ?: Color.Transparent
                            val rPx = cmd.r.toFloat() * dp
                            val cxPx = cmd.cx.toFloat() * dp
                            val cyPx = cmd.cy.toFloat() * dp
                            val style = if (cmd.fill) {
                                Fill
                            } else {
                                Stroke(width = cmd.strokeWidth.toFloat() * dp, cap = StrokeCap.Round)
                            }
                            drawArc(
                                color = c,
                                startAngle = cmd.startAngle.toFloat(),
                                sweepAngle = cmd.sweepAngle.toFloat(),
                                useCenter = cmd.fill,
                                topLeft = Offset(cxPx - rPx, cyPx - rPx),
                                size = Size(rPx * 2f, rPx * 2f),
                                style = style,
                            )
                        }

                        is PluginDrawCommand.GradientRect -> {
                            val cols = cmd.colors.mapNotNull { parseCanvasHexColor(it) }
                            if (cols.size >= 2) {
                                val xPx = cmd.x.toFloat() * dp
                                val yPx = cmd.y.toFloat() * dp
                                val wPx = cmd.w.toFloat() * dp
                                val hPx = cmd.h.toFloat() * dp
                                val rad = cmd.angle * PI / 180.0
                                val dx = cos(rad).toFloat()
                                val dy = sin(rad).toFloat()
                                val halfW = wPx / 2f
                                val halfH = hPx / 2f
                                val center = Offset(xPx + halfW, yPx + halfH)
                                val span = kotlin.math.abs(dx) * halfW + kotlin.math.abs(dy) * halfH
                                val brush = Brush.linearGradient(
                                    colors = cols,
                                    start = Offset(center.x - dx * span, center.y - dy * span),
                                    end = Offset(center.x + dx * span, center.y + dy * span),
                                )
                                if (cmd.radius > 0.0) {
                                    val r = cmd.radius.toFloat() * dp
                                    drawRoundRect(
                                        brush = brush,
                                        topLeft = Offset(xPx, yPx),
                                        size = Size(wPx, hPx),
                                        cornerRadius = CornerRadius(r, r),
                                    )
                                } else {
                                    drawRect(
                                        brush = brush,
                                        topLeft = Offset(xPx, yPx),
                                        size = Size(wPx, hPx),
                                    )
                                }
                            }
                        }

                        is PluginDrawCommand.Text -> {
                            val c = parseCanvasHexColor(cmd.color) ?: colors.text
                            textPaint.color = c.toArgb()
                            textPaint.textSize = cmd.size.toFloat() * dp
                            textPaint.textAlign = when (cmd.align) {
                                "center" -> Paint.Align.CENTER
                                "right" -> Paint.Align.RIGHT
                                else -> Paint.Align.LEFT
                            }
                            drawIntoCanvas { canvas ->
                                canvas.nativeCanvas.drawText(
                                    cmd.text,
                                    cmd.x.toFloat() * dp,
                                    cmd.y.toFloat() * dp,
                                    textPaint,
                                )
                            }
                        }
                    }
                }

                // 拖动时绘制本地 60fps 十字准星视觉反馈
                val cur = dragPosPx
                if (cur != null) {
                    val cx = cur.x.coerceIn(0f, size.width)
                    val cy = cur.y.coerceIn(0f, size.height)
                    val rOuter = 7f * dp
                    drawCircle(
                        color = colors.onAccent,
                        radius = rOuter,
                        center = Offset(cx, cy),
                        style = Stroke(width = 2f * dp),
                    )
                    drawCircle(
                        color = colors.accent,
                        radius = rOuter - 1.5f * dp,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.5f * dp),
                    )
                }
            }
        }
    }
}

private fun parseCanvasHexColor(hex: String): Color? = runCatching {
    Color(android.graphics.Color.parseColor(hex))
}.getOrNull()

private fun decodeRgbaBitmap(w: Int?, h: Int?, b64: String?): androidx.compose.ui.graphics.ImageBitmap? {
    if (w == null || h == null || b64 == null) return null
    return runCatching {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        if (bytes.size != w * h * 4) return null
        val argb = IntArray(w * h)
        var bi = 0
        for (i in argb.indices) {
            val r = bytes[bi].toInt() and 0xFF
            val g = bytes[bi + 1].toInt() and 0xFF
            val b = bytes[bi + 2].toInt() and 0xFF
            val a = bytes[bi + 3].toInt() and 0xFF
            argb[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            bi += 4
        }
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(argb, 0, w, 0, 0, w, h)
        }.asImageBitmap()
    }.getOrNull()
}
