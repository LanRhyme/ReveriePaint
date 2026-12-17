/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.canvas

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import com.reverie.paint.model.DisplayTileGrid

/**
 * 过滤时用整张位图作为着色器, 只绘制逻辑瓦片。内部边界能采样到相邻像素,
 * 仅文档最外沿需要 CLAMP。矩形关闭抗锯齿, 防止相邻矩形覆盖不完整。
 * 后备位图可能换回同一格, 因此着色器缓存还要检查 generationId。
 */
internal class ClampedTileDrawer {
    private val shaderPaint = Paint().apply {
        isFilterBitmap = true
        isAntiAlias = false
        isDither = false
    }
    private val src = Rect()
    private val dst = RectF()
    private val rawPaint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
        isDither = false
    }
    private val matrix = Matrix()
    private var shaders = arrayOfNulls<BitmapShader>(0)
    private var bound = arrayOfNulls<Bitmap>(0)
    private var genIds = IntArray(0)

    fun draw(
        canvas: Canvas,
        grid: DisplayTileGrid,
        tx: Int,
        ty: Int,
        bitmap: Bitmap,
        left: Float,
        top: Float,
        filter: Boolean,
    ) {
        if (!grid.contains(tx, ty) || bitmap.isRecycled) return
        val index = grid.tileIndex(tx, ty)
        val tileCount = grid.tileCount
        val dx = grid.tileLeft(tx) - grid.bufferLeft(tx)
        val dy = grid.tileTop(ty) - grid.bufferTop(ty)
        val w = grid.tileWidth(tx)
        val h = grid.tileHeight(ty)
        dst.set(left, top, left + w, top + h)
        if (!filter) {
            src.set(dx, dy, dx + w, dy + h)
            canvas.drawBitmap(bitmap, src, dst, rawPaint)
            return
        }
        if (shaders.size != tileCount) {
            shaders = arrayOfNulls(tileCount)
            bound = arrayOfNulls(tileCount)
            genIds = IntArray(tileCount) { -1 }
        }
        val curGen = bitmap.generationId
        var shader = shaders[index]
        if (shader == null || bound[index] !== bitmap || genIds[index] != curGen) {
            shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            shaders[index] = shader
            bound[index] = bitmap
            genIds[index] = curGen
        }
        matrix.setTranslate(left - dx, top - dy)
        shader.setLocalMatrix(matrix)
        shaderPaint.shader = shader
        canvas.drawRect(dst, shaderPaint)
    }

    fun clear() {
        if (shaders.isEmpty()) return
        shaders = arrayOfNulls(0)
        bound = arrayOfNulls(0)
        genIds = IntArray(0)
    }
}
