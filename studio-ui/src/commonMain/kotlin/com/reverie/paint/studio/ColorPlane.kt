// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.*
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Only uploading ARGB samples is platform specific. These are picker gradients, never document pixels. */
internal expect fun planeImage(side: Int, argb: IntArray, transparent: Boolean = false): ImageBitmap

/** Cache the shape mapping separately from the colors. Moving the reticle needs neither recomputed. */
internal class ColorPlane(private val side: Int) {
    private val s = FloatArray(side * side)
    private val v = FloatArray(side * side)
    private val pixels = IntArray(side * side)
    private val path = Path()
    private lateinit var image: ImageBitmap
    private var lastShape = ""
    private var lastHue = Float.NaN
    private var lastModel = ""

    private fun map(shape: String) {
        val radius = side / 2f
        for (y in 0 until side) {
            for (x in 0 until side) {
                val i = y * side + x
                val dx = (x + .5f - radius) / radius
                val dy = (y + .5f - radius) / radius
                when (shape) {
                    "TRIANGLE" -> {
                        val c = (dx + .5f) / 1.5f
                        val h = dy * 2f / sqrt(3f)
                        val sv = triangleBarycentricToSv(c, (1 - c - h) / 2, (1 - c + h) / 2)
                        s[i] = sv.first
                        v[i] = sv.second
                    }
                    "CIRCLE" -> {
                        val sv = squircularInverse(dx, dy)
                        s[i] = sv.first
                        v[i] = sv.second
                    }
                    else -> {
                        s[i] = x / (side - 1f)
                        v[i] = 1f - y / (side - 1f)
                    }
                }
            }
        }
    }

    private fun update(shape: String, hue: Float, model: String) {
        if (lastShape == shape && lastModel == model && abs(hue - lastHue) <= .8f) return
        if (lastShape != shape) map(shape)
        for (i in pixels.indices) pixels[i] = hsvModelToRgb(hue, s[i], v[i], model)
        image = planeImage(side, pixels)
        lastShape = shape
        lastHue = hue
        lastModel = model
    }

    fun square(scope: DrawScope, hue: Float, model: String) = with(scope) {
        if (size.isEmpty()) return@with
        update("SQUARE", hue, model)
        drawImage(image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
    }

    fun wheel(
        scope: DrawScope, radius: Float, shape: String, model: String, hue: Float, sat: Float, value: Float,
    ): Offset = with(scope) {
        val square = shape == "SQUARE"
        update(shape, hue, if (square) model else "hsv")
        val r = if (square) radius / sqrt(2f) else radius
        val extent = (2 * r).roundToInt().coerceAtLeast(1)
        val origin = IntOffset((center.x - r).roundToInt(), (center.y - r).roundToInt())
        val bounds = IntSize(extent, extent)
        path.reset()
        val position = when (shape) {
            "TRIANGLE" -> {
                val halfHeight = r * sqrt(3f) / 2
                val left = center.x - r / 2
                path.moveTo(left, center.y - halfHeight)
                path.lineTo(left, center.y + halfHeight)
                path.lineTo(center.x + r, center.y)
                path.close()
                val (c, a, b) = triangleSvToBarycentric(sat, value)
                Offset(left + c * r * 1.5f, center.y + (b - a) * halfHeight)
            }
            "CIRCLE" -> {
                path.addOval(Rect(center, r))
                val (x, y) = squircularForward(sat, value)
                center + Offset(x * r, y * r)
            }
            else -> center + Offset((2 * sat - 1) * r, (1 - 2 * value) * r)
        }
        if (square) drawImage(image, dstOffset = origin, dstSize = bounds)
        else clipPath(path) { drawImage(image, dstOffset = origin, dstSize = bounds) }
        position
    }
}

/** Also used in the Android quick color window. */
class SvPlane {
    private val shade = Brush.verticalGradient(listOf(Color.Transparent, Color.Black))
    private var lastHue = Float.NaN
    private lateinit var saturation: Brush
    private val alternate by lazy(LazyThreadSafetyMode.NONE) { ColorPlane(80) }

    fun draw(scope: DrawScope, hue: Float, model: String = "hsv") = with(scope) {
        if (size.isEmpty()) return@with
        if (model == "hsv") {
            if (lastHue != hue) {
                saturation = Brush.horizontalGradient(listOf(Color.White, Color.hsv(hue, 1f, 1f)))
                lastHue = hue
            }
            drawRect(saturation)
            drawRect(shade)
        } else {
            alternate.square(this, hue, model)
        }
    }
}
