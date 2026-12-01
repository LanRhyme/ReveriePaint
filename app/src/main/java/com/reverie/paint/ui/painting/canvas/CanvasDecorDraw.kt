/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.canvas

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp

/**
 * 画布装饰层的 Compose 绘制, CanvasOverlay 与前缓冲重放 ([FrontBufferDecorRecorder]) 共用。
 * 调用方已把 DrawScope 变换到"位图居中"坐标。
 */
internal object CanvasDecorDraw {
    private const val ANTS_TILE_SIZE = 16

    private val antsTileBitmap: Bitmap = run {
        val b = Bitmap.createBitmap(ANTS_TILE_SIZE, ANTS_TILE_SIZE, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(ANTS_TILE_SIZE * ANTS_TILE_SIZE)
        val colBlack = 0xD9000000.toInt()
        val colWhite = 0xFFFFFFFF.toInt()
        for (y in 0 until ANTS_TILE_SIZE) {
            for (x in 0 until ANTS_TILE_SIZE) {
                val d = ((x + 2 * y) % ANTS_TILE_SIZE + ANTS_TILE_SIZE) % ANTS_TILE_SIZE
                pixels[y * ANTS_TILE_SIZE + x] = if (d < ANTS_TILE_SIZE / 2) colBlack else colWhite
            }
        }
        b.setPixels(pixels, 0, ANTS_TILE_SIZE, 0, 0, ANTS_TILE_SIZE, ANTS_TILE_SIZE)
        b
    }

    private class AntsDrawState {
        val shader = BitmapShader(
            antsTileBitmap,
            Shader.TileMode.REPEAT,
            Shader.TileMode.REPEAT,
        )
        val matrix = Matrix()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.BUTT
            strokeJoin = Paint.Join.MITER
            shader = this@AntsDrawState.shader
        }
    }

    private val threadLocalAntsState = object : ThreadLocal<AntsDrawState>() {
        override fun initialValue(): AntsDrawState = AntsDrawState()
    }

    /**
     * 选区边界黑白交替蚂蚁线。[scale] = zoom * fitScale (已 coerceAtLeast(0.001f)),
     * [animFraction] 为流动相位 (前缓冲重放固定为 0)。
     * 使用屏幕空间重复 BitmapShader 替代 DashPathEffect, 避免高倍率缩放时 CPU 按比例细分路径导致卡顿。
     */
    fun DrawScope.drawSelectionAnts(outlinePath: Path, scale: Float, animFraction: Float) {
        val state = threadLocalAntsState.get()!!
        val tileScreenPx = 10.dp.toPx()
        val shaderScale = (tileScreenPx / ANTS_TILE_SIZE) / scale
        state.matrix.reset()
        state.matrix.setScale(shaderScale, shaderScale)
        state.matrix.postTranslate((animFraction * tileScreenPx) / scale, 0f)
        state.shader.setLocalMatrix(state.matrix)

        state.paint.strokeWidth = 1.35.dp.toPx() / scale
        drawContext.canvas.nativeCanvas.drawPath(outlinePath.asAndroidPath(), state.paint)
    }

    /**
     * 孔洞掩码用的蚂蚁线 (H-1): 不画虚线, 用两条线里更宽的黑线宽度画实线 —— 窗口里流动的虚线
     * 无论相位怎么变都落在这条实线之内, 掩码不必随动画重建。
     */
    fun DrawScope.drawSelectionAntsMask(outlinePath: Path, scale: Float) {
        val blackStrokeW = 1.4.dp.toPx() / scale
        drawPath(path = outlinePath, color = Color.Black, style = Stroke(width = blackStrokeW))
    }
}
