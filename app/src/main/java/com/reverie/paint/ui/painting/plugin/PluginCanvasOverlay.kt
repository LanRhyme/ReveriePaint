/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginCanvasOverlay.kt - 插件画布叠加层 (矢量指令 + 像素块, 画在画布之上/浮窗之下)
 *
 * 硬性边界 (与 PluginHostOverlay.kt 一致):
 * - 只用 Compose Canvas 画矢量图元与位图: 不写引擎像素、不碰前缓冲、不触发任何引擎渲染
 * - 不挂任何 pointerInput / clickable: 叠加层对触摸完全透明, 绝不挡住画布绘画
 * - 视口变换 (zoom/rotation/pan) 与 flipX/flipY 只在 DrawScope lambda 内读取:
 *   手势写入只触发本层重绘, 不重组绘画页 (与 CanvasOverlay / RemoteCursorOverlay 同一口径)
 * - 图元 (Path / Brush / DrawStyle) 与位图都在 overlay.set 时预构建, 绘制热路径只读不分配
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.plugin.PluginOverlayItem
import com.reverie.paint.core.plugin.PluginOverlayState

/**
 * 插件叠加层。坐标系: 图元一律文档像素, 经与 CanvasTouchView.drawCanvas / imageToWidget 同一套
 * 变换 (视口中心 + 平移 → 旋转 → 缩放 → 视图翻转 → 视口位图居中 → 文档→位图) 落到屏幕。
 *
 * 清理挂点: 归属插件被停用/卸载 (installedPlugins 变化) 时立刻清空; 本层离开组合 (退出绘画页) 也清空。
 */
@Composable
internal fun PluginCanvasOverlay(
    vm: PaintViewModel,
    zoom: State<Float>,
    rotation: State<Float>,
    panX: State<Float>,
    panY: State<Float>,
    fitScale: Float,
    flipX: Boolean = false,
    flipY: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val content = PluginOverlayState.content

    // 归属插件被停用/卸载/损坏 → 立刻清空叠加层 (不需要改 ViewModel 侧的钩子)
    val installed = vm.installedPlugins
    val owner = content.ownerPluginId
    LaunchedEffect(installed, owner) {
        if (owner.isNotEmpty() && installed.none { it.id == owner && it.enabled && !it.isBroken }) {
            PluginOverlayState.clearIfOwnedBy(owner)
        }
    }
    // 离开绘画页 (文档会话结束) 时清空, 不把上一个文档的叠加层带到下一个文档
    DisposableEffect(Unit) {
        onDispose { PluginOverlayState.clear() }
    }

    if (!content.isEmpty) {
        val density = LocalDensity.current.density
        val textPaint = remember {
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                isSubpixelText = true
            }
        }

        Canvas(modifier = modifier.fillMaxSize()) {
            val docW = vm.docWidth.coerceAtLeast(1)
            val docH = vm.docHeight.coerceAtLeast(1)
            // 上游 ed32b1a8 口径 (瓦片网格 → 整图 → 文档)
            val tiles = vm.displayTiles.drawable()
            val displayBmp = if (tiles != null) null else vm.displayBitmap?.takeIf { !it.isRecycled }
            val bmpW = (tiles?.grid?.width ?: displayBmp?.width ?: docW).coerceAtLeast(1)
            val bmpH = (tiles?.grid?.height ?: displayBmp?.height ?: docH).coerceAtLeast(1)
            val docToBmpX = bmpW.toFloat() / docW
            val docToBmpY = bmpH.toFloat() / docH

            val viewScale = (zoom.value * fitScale).coerceAtLeast(0.001f)
            // 每文档像素在屏幕上占多少像素 (取短边, 非等比缩放时以保守值为准)
            val pxPerDoc = viewScale * minOf(docToBmpX, docToBmpY)
            if (!pxPerDoc.isFinite() || pxPerDoc <= 0f) return@Canvas
            // 1 屏幕像素 / 1dp 对应的文档长度: 细线与文字的可见性下限
            val minStrokeDoc = 1f / pxPerDoc
            val dpToDoc = density / pxPerDoc

            val center = Offset(size.width / 2f + panX.value, size.height / 2f + panY.value)
            val signX = if (flipX) -1f else 1f
            val signY = if (flipY) -1f else 1f

            withTransform({
                translate(center.x, center.y)
                rotate(rotation.value, pivot = Offset.Zero)
                scale(viewScale, viewScale, pivot = Offset.Zero)
                // 视图翻转: 与 CanvasTouchView.drawCanvas 同一套 (绕画布中心镜像)
                scale(signX, signY, pivot = Offset.Zero)
                // 视口位图居中于原点, 再把文档像素换算成位图像素
                translate(-bmpW / 2f, -bmpH / 2f)
                scale(docToBmpX, docToBmpY, pivot = Offset.Zero)
            }) {
                val pixels = content.pixels
                if (pixels != null) {
                    // 像素块按 1:1 文档像素铺在文档原点
                    drawImage(
                        image = pixels,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(content.pixelWidth, content.pixelHeight),
                        filterQuality = FilterQuality.Low,
                    )
                }

                val items = content.items
                for (i in 0 until items.size) {
                    when (val item = items[i]) {
                        is PluginOverlayItem.Rect -> {
                            val style = strokeStyleOf(item, minStrokeDoc)
                            val topLeft = Offset(item.x, item.y)
                            val sz = Size(item.w, item.h)
                            if (item.radius > 0f) {
                                drawRoundRect(
                                    color = item.color,
                                    topLeft = topLeft,
                                    size = sz,
                                    cornerRadius = CornerRadius(item.radius, item.radius),
                                    style = style,
                                )
                            } else {
                                drawRect(color = item.color, topLeft = topLeft, size = sz, style = style)
                            }
                        }

                        is PluginOverlayItem.Circle -> {
                            drawCircle(
                                color = item.color,
                                radius = item.r,
                                center = Offset(item.cx, item.cy),
                                style = strokeStyleOf(item, minStrokeDoc),
                            )
                        }

                        is PluginOverlayItem.Line -> {
                            drawLine(
                                color = item.color,
                                start = Offset(item.x1, item.y1),
                                end = Offset(item.x2, item.y2),
                                strokeWidth = maxOf(item.strokeDoc, minStrokeDoc),
                                cap = StrokeCap.Round,
                            )
                        }

                        is PluginOverlayItem.PathShape -> {
                            drawPath(path = item.path, color = item.color, style = strokeStyleOf(item, minStrokeDoc))
                        }

                        is PluginOverlayItem.Arc -> {
                            val r = item.r
                            drawArc(
                                color = item.color,
                                startAngle = item.startAngle,
                                sweepAngle = item.sweepAngle,
                                useCenter = item.strokeDoc <= 0f,
                                topLeft = Offset(item.cx - r, item.cy - r),
                                size = Size(r * 2f, r * 2f),
                                style = strokeStyleOf(item, minStrokeDoc),
                            )
                        }

                        is PluginOverlayItem.GradientRect -> {
                            val topLeft = Offset(item.x, item.y)
                            val sz = Size(item.w, item.h)
                            if (item.radius > 0f) {
                                drawRoundRect(
                                    brush = item.brush,
                                    topLeft = topLeft,
                                    size = sz,
                                    cornerRadius = CornerRadius(item.radius, item.radius),
                                )
                            } else {
                                drawRect(brush = item.brush, topLeft = topLeft, size = sz)
                            }
                        }

                        is PluginOverlayItem.Text -> {
                            // 字号按 dp 解释: 抵消视图缩放, 屏幕上恒定大小; 位置与朝向仍跟随视图变换
                            textPaint.color = item.color.toArgb()
                            textPaint.textSize = item.sizeDp * dpToDoc
                            textPaint.textAlign = item.align
                            drawIntoCanvas { canvas ->
                                canvas.nativeCanvas.drawText(item.text, item.x, item.y, textPaint)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 预建样式 + 可见性下限: 文档线宽在屏幕上不足 1px 时临时换成 1px 线宽 (仅在极少数"缩得很小"时分配一次 Stroke)
 */
private fun strokeStyleOf(item: PluginOverlayItem, minStrokeDoc: Float): DrawStyle =
    if (item.strokeDoc > 0f && item.strokeDoc < minStrokeDoc) {
        Stroke(width = minStrokeDoc, cap = StrokeCap.Round, join = StrokeJoin.Round)
    } else {
        item.style
    }
