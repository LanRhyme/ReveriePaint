/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.canvas

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.PaintViewModel.CanvasCirclePreviewKind
import com.reverie.paint.core.brushSize
import com.reverie.paint.core.toolOpacity
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.parseColor
import kotlinx.coroutines.delay

/**
 * 画布居中浮动圆形预览：调节笔刷大小、不透明度或液化大小时在画布中央显示直观的圆环/透明度预览，
 * 带不透明棋盘格底衬以确保在浅色与深色画布上均清晰可辨。
 */
@Composable
internal fun CanvasCirclePreviewOverlay(
    vm: PaintViewModel,
    canvasScale: () -> Float,
    suppressed: Boolean,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(vm.canvasCirclePreviewRevision, vm.canvasCirclePreviewPinned) {
        if (vm.canvasCirclePreviewKind != null && !vm.canvasCirclePreviewPinned) {
            delay(380L)
            vm.canvasCirclePreviewKind = null
        }
    }

    val kind = vm.canvasCirclePreviewKind
    val visible = kind != null && !suppressed
    if (!visible && !Motion.enabled) return
    AnimatedVisibility(
        visible = visible,
        enter = Motion.popupEnterTransition(TransformOrigin.Center),
        exit = Motion.popupExitTransition(TransformOrigin.Center),
        modifier = modifier,
    ) {
        // 超时只关闭预览。保留本次显示的类型到退场结束，反向时立即显示新的类型。
        var previousKind by remember { mutableStateOf(kind) }
        if (kind != null && kind != previousKind) SideEffect { previousKind = kind }
        val activeKind = kind ?: previousKind ?: return@AnimatedVisibility
        val brushCol = remember(vm.brushColor) { parseColor(vm.brushColor) }
        val opacity = vm.toolOpacity.toFloat().coerceIn(0f, 1f)
        val checkerPaint = remember {
            val cellPx = 16
            val tileSize = cellPx * 2
            val bmp = android.graphics.Bitmap.createBitmap(tileSize, tileSize, android.graphics.Bitmap.Config.ARGB_8888)
            val pixels = IntArray(tileSize * tileSize)
            val light = 0xFFDCDCE0.toInt()
            val dark = 0xFFB4B4BC.toInt()
            for (y in 0 until tileSize) {
                for (x in 0 until tileSize) {
                    val isDark = ((x / cellPx) + (y / cellPx)) and 1 == 1
                    pixels[y * tileSize + x] = if (isDark) dark else light
                }
            }
            bmp.setPixels(pixels, 0, tileSize, 0, 0, tileSize, tileSize)
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                shader = android.graphics.BitmapShader(
                    bmp,
                    android.graphics.Shader.TileMode.REPEAT,
                    android.graphics.Shader.TileMode.REPEAT,
                )
            }
        }

        Box(
            modifier = Modifier.size(336.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(336.dp)) {
                val scale = canvasScale().coerceAtLeast(0.001f)
                val center = Offset(size.width / 2f, size.height / 2f)
                val minR = 4.dp.toPx()
                val maxR = 160.dp.toPx()
                val radiusPx = when (activeKind) {
                    CanvasCirclePreviewKind.BRUSH_SIZE ->
                        (vm.brushSize.toFloat() * scale * 0.5f).coerceIn(minR, maxR)
                    CanvasCirclePreviewKind.BRUSH_OPACITY -> 44.dp.toPx()
                    CanvasCirclePreviewKind.LIQUIFY_SIZE ->
                        (vm.liquifyBrushSize * scale * 0.5f).coerceIn(minR, maxR)
                }

                // 棋盘格不透明底衬，使透明笔刷/低不透明度在任意底色画布上都清晰可辨
                drawContext.canvas.nativeCanvas.drawCircle(center.x, center.y, radiusPx, checkerPaint)
                when (activeKind) {
                    CanvasCirclePreviewKind.BRUSH_SIZE,
                    CanvasCirclePreviewKind.BRUSH_OPACITY,
                    -> {
                        drawCircle(
                            color = brushCol.copy(alpha = opacity),
                            radius = radiusPx,
                            center = center,
                        )
                    }
                    CanvasCirclePreviewKind.LIQUIFY_SIZE -> {
                        drawCircle(
                            color = Morandi.accent.copy(alpha = 0.24f),
                            radius = radiusPx,
                            center = center,
                        )
                    }
                }

                // 双对比度描边环：外黑内白 (液化为内强调色)
                drawCircle(
                    color = Color.Black.copy(alpha = 0.65f),
                    radius = radiusPx + 1.dp.toPx(),
                    center = center,
                    style = Stroke(width = 2.6.dp.toPx()),
                )
                drawCircle(
                    color = if (activeKind == CanvasCirclePreviewKind.LIQUIFY_SIZE) Morandi.accent else Color.White,
                    radius = radiusPx,
                    center = center,
                    style = Stroke(width = 1.6.dp.toPx()),
                )
            }
        }
    }
}
