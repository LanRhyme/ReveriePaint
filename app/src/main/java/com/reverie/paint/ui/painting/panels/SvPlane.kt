/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs

/** 取色区和触控坐标共用完整矩形。每个取色器独立缓存，移动准星时无需重建渐变。 */
internal class SvPlane {
    private val shade = Brush.verticalGradient(listOf(Color.Transparent, Color.Black))
    private var lastHue = Float.NaN
    private lateinit var saturation: Brush
    private val alternate by lazy(LazyThreadSafetyMode.NONE) { ModelBitmap() }

    fun draw(scope: DrawScope, hue: Float, model: String = "hsv") = with(scope) {
        if (size.isEmpty()) return@with
        if (model == "hsv") {
            if (lastHue != hue) {
                saturation = Brush.horizontalGradient(listOf(Color.White, hueToPureColor(hue)))
                lastHue = hue
            }
            drawRect(saturation)
            drawRect(shade)
        } else {
            alternate.draw(this, hue, model)
        }
    }

    // 方形面板和快捷窗中的非线性模型沿用原来的采样分辨率和色相更新阈值。
    private class ModelBitmap {
        private val resolution = 80
        private val pixels = IntArray(resolution * resolution)
        private val bitmap = Bitmap.createBitmap(resolution, resolution, Bitmap.Config.ARGB_8888)
        private val image = bitmap.asImageBitmap()
        private var lastHue = -1f
        private var lastModel: String? = null

        fun draw(scope: DrawScope, hue: Float, model: String) = with(scope) {
            if (model != lastModel || abs(lastHue - hue) > 0.8f) {
                for (y in 0 until resolution) {
                    val v = 1f - y / (resolution - 1f)
                    for (x in 0 until resolution) {
                        val s = x / (resolution - 1f)
                        pixels[y * resolution + x] = hsvModelToRgb(hue, s, v, model)
                    }
                }
                bitmap.setPixels(pixels, 0, resolution, 0, 0, resolution, resolution)
                lastHue = hue
                lastModel = model
            }
            drawImage(image, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
        }
    }
}
