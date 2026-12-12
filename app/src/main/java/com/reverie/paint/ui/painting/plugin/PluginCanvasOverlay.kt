/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginCanvasOverlay.kt - 插件画布叠加层 (矢量指令 + 像素块, 画在画布之上/浮窗之下)
 *
 * 硬性边界 (与 PluginHostOverlay.kt 一致):
 * - 只用 Compose Canvas 画矢量图元与位图: 不写引擎像素、不碰前缓冲、不触发任何引擎渲染
 * - 不挂任何 pointerInput / clickable: 叠加层对触摸完全透明, 绝不挡住画布绘画
 * - 视口变换 (zoom/rotation/pan) 与 flipX/flipY 只在 DrawScope lambda 内读取:
 *   手势写入只触发本层重绘, 不重组绘画页 (与 CanvasOverlay / RemoteCursorOverlay 同一口径)
 * - 图元 (Path / Brush / DrawStyle) 与位图都在 overlay.set 时预构建, 最小线宽样式走预建档位表
 *   (PluginMinStrokeStyles), 绘制热路径只读/查表, 不分配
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
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.plugin.PluginMinStrokeStyles
import com.reverie.paint.core.plugin.PluginOverlayFrame
import com.reverie.paint.core.plugin.PluginOverlayItem
import com.reverie.paint.core.plugin.PluginOverlayState
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.ui.painting.canvas.CanvasTouchView

/**
 * 插件叠加层。坐标系: 图元一律文档像素, 经与 CanvasTouchView.drawCanvas / imageToWidget 同一套
 * 变换 (视口中心 + 平移 → 旋转 → 缩放 → 视图翻转 → 视口位图居中 → 文档→位图) 落到屏幕。
 *
 * 多插件共存: 内容按 pluginId 各存一份, [PluginOverlayState.content] 是 install / 清空时排好序的
 * 不可变合并快照 (宿主层在下、回调层在上, 各自按 pluginId 字典序); 本层只按下标逐层读, 不分配。
 *
 * 清理挂点: 归属插件被停用/卸载/损坏/收回 LAYER_READ/覆盖升级 (installedPlugins 变化) 时立刻清掉
 * **它自己**那一层; 本层离开组合 (退出绘画页) 也清空。
 *
 * 可见性: 用户可在「全部工具」面板关掉叠加层 (PluginOverlayState.userVisible); 关闭时本层不读 content
 * (不订阅叠加层内容、不挂 Canvas)。关闭期间的停用/卸载/换文档清理由 ViewModel 侧钩子 (clearIfOwnedBy / clear)
 * 与下方 onDispose 兜底, 内容不会残留; 开关本身是用户偏好, 不被清内容连带改掉。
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
    // 用户在「全部工具 → 插件叠加层」里关掉可见性时, **不读** content:
    // 不订阅叠加层内容, 插件 overlay.set 不会白白触发本层重组, 画布也什么都不画。
    val userVisible = PluginOverlayState.userVisible
    val content = if (userVisible) PluginOverlayState.content else PluginOverlayFrame.EMPTY

    // 归属插件被停用/卸载/损坏/收回授权/覆盖升级 → 立刻清掉它那一层 (不需要改 ViewModel 侧的钩子)。
    // 逐个 pluginId 判定: 只清失效的那几个, 别的插件的层照旧留着。
    val installed = vm.installedPlugins
    val owners = content.ownerPluginIds
    val layerTokens = remember { mutableMapOf<String, String>() }
    LaunchedEffect(installed, owners) {
        // 已经没有层的 pluginId 不留旧令牌: 否则它升级后重新写层会被误判成"升级前的层"
        layerTokens.keys.retainAll(owners)
        for (id in owners) {
            val plugin = installed.firstOrNull { it.id == id }
            val valid = plugin != null && plugin.enabled && !plugin.isBroken &&
                PluginPermission.LAYER_READ in plugin.granted
            val token = if (plugin == null) "" else "${plugin.storedVersion}@${plugin.installedAt}"
            val seen = layerTokens[id]
            if (!valid || (seen != null && seen != token)) {
                layerTokens.remove(id)
                PluginOverlayState.clearIfOwnedBy(id)
            } else {
                layerTokens[id] = token
            }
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
            // 场景尺寸口径与 CanvasTouchView.drawCanvas 完全同源 (CanvasTouchViewRender.kt)。
            // 先读两个 Compose 状态建立快照读依赖: 位图 / 瓦片网格 / documentSwitchPending 都是 volatile,
            // 它们自己变化不会让 Compose 失效, 借帧修订号 (恒为非负, 只用来订阅) 让本层跟着画布帧重绘。
            val frameRev = vm.displayRevision
            val awaitingFirstFrame = vm.awaitingFirstFrameAfterLoad
            // 换文档期间 (网格已作废、新文档首帧还没上屏) 画布什么都不画: 那时候手里的整图位图装的是
            // 上一份文档, 叠加层按它的尺寸画就会跟着错位 —— 这里同样不画。
            if (frameRev < 0L || awaitingFirstFrame || vm.documentSwitchPending) return@Canvas

            // 1:1 路径下瓦片网格是画布的唯一来源; 整图位图只在整图路径 (缩放回退/动画播放/超大画布)
            // 或网格尚未建立时才用 —— 两者绝不同帧一起画。
            val tiles = vm.displayTiles.drawable()
            val bmp =
                if (tiles != null) {
                    null
                } else {
                    (vm.displayBitmap ?: CanvasTouchView.activeTouchView?.docBitmap)?.takeIf { !it.isRecycled }
                }
            // 动画播放代理帧: 位图是降采样预览, 场景尺寸仍按 renderW/renderH 算 (绘制时拉伸回文档矩形),
            // 叠加层的文档坐标语义因此保持不变。
            val proxyPlayback = vm.anim.isPlaying && bmp != null &&
                (bmp.width != vm.renderW || bmp.height != vm.renderH)
            val sceneW = tiles?.grid?.width ?: if (proxyPlayback) vm.renderW else (bmp?.width ?: 0)
            val sceneH = tiles?.grid?.height ?: if (proxyPlayback) vm.renderH else (bmp?.height ?: 0)
            if (sceneW <= 0 || sceneH <= 0) return@Canvas

            val docW = vm.docWidth.coerceAtLeast(1)
            val docH = vm.docHeight.coerceAtLeast(1)
            val docToBmpX = sceneW.toFloat() / docW
            val docToBmpY = sceneH.toFloat() / docH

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
                translate(-sceneW / 2f, -sceneH / 2f)
                scale(docToBmpX, docToBmpY, pivot = Offset.Zero)
            }) {
                // 逐层绘制: 每层先铺自己的像素块再画自己的图元 (层内顺序与单插件时一字不差),
                // 层间顺序由 install 期排好的合并快照决定 —— 绘制期只按下标读, 不分配、不排序。
                val layers = content.layers
                for (li in 0 until layers.size) {
                    val layer = layers[li]
                    val pixels = layer.pixels
                    if (pixels != null) {
                        // 像素块按 1:1 文档像素铺在文档原点; 放大时用最近邻, 不把像素块抹糊
                        drawImage(
                            image = pixels,
                            dstOffset = IntOffset.Zero,
                            dstSize = IntSize(layer.pixelWidth, layer.pixelHeight),
                            filterQuality = FilterQuality.None,
                        )
                    }

                    val items = layer.items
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
                                drawPath(
                                    path = item.path,
                                    color = item.color,
                                    style = strokeStyleOf(item, minStrokeDoc),
                                )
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
}

/**
 * 预建样式 + 可见性下限: 文档线宽在屏幕上不足 1px 时换成预建档位表里不小于 1px 的那一档
 * (查表, 绘制期零分配)
 */
private fun strokeStyleOf(item: PluginOverlayItem, minStrokeDoc: Float): DrawStyle =
    if (item.strokeDoc > 0f && item.strokeDoc < minStrokeDoc) {
        PluginMinStrokeStyles.forWidth(minStrokeDoc)
    } else {
        item.style
    }
