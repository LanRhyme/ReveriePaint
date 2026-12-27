// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.create

import androidx.compose.runtime.Composable
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

data class CanvasAspectRatio(val label: StringResource? = null, val text: String = "")

@Composable
fun canvasRatioLabel(width: Int, height: Int): String {
    val ratio = canvasAspectRatio(width, height)
    return ratio.label?.let { stringResource(it) } ?: ratio.text
}

/** Named print formats take precedence over approximate ratios. */
fun canvasAspectRatio(w: Int, h: Int): CanvasAspectRatio {
    if (w <= 0 || h <= 0) return CanvasAspectRatio()
    // Specific standard paper / comic dimensions
    if ((w == 2150 && h == 3035) || (w == 3035 && h == 2150)) {
        return if (w <= h) CanvasAspectRatio(Res.string.create_ratio_b5_comic)
        else CanvasAspectRatio(Res.string.create_ratio_b5_landscape)
    }
    if ((w == 2480 && h == 3508) || (w == 3508 && h == 2480)) {
        return if (w <= h) CanvasAspectRatio(Res.string.create_ratio_a4_paper)
        else CanvasAspectRatio(Res.string.create_ratio_a4_landscape)
    }
    if ((w == 2550 && h == 3300) || (w == 3300 && h == 2550)) {
        return if (w <= h) CanvasAspectRatio(Res.string.create_ratio_us_letter)
        else CanvasAspectRatio(Res.string.create_ratio_us_letter_landscape)
    }
    if ((w == 2550 && h == 4200) || (w == 4200 && h == 2550)) {
        return if (w <= h) CanvasAspectRatio(Res.string.create_ratio_us_legal)
        else CanvasAspectRatio(Res.string.create_ratio_us_legal_landscape)
    }
    if ((w == 3300 && h == 5100) || (w == 5100 && h == 3300)) {
        return if (w <= h) CanvasAspectRatio(Res.string.create_ratio_us_tabloid)
        else CanvasAspectRatio(Res.string.create_ratio_us_tabloid_landscape)
    }
    if ((w == 2175 && h == 3150) || (w == 3150 && h == 2175)) {
        return if (w <= h) CanvasAspectRatio(Res.string.create_ratio_us_executive)
        else CanvasAspectRatio(Res.string.create_ratio_us_executive_landscape)
    }
    val ratio = w.toFloat() / h.toFloat()
    return when {
        abs(ratio - 1.0f) < 0.01f -> CanvasAspectRatio(Res.string.create_ratio_square)
        abs(ratio - 16f / 9f) < 0.02f -> CanvasAspectRatio(Res.string.create_ratio_widescreen)
        abs(ratio - 9f / 16f) < 0.02f -> CanvasAspectRatio(Res.string.create_ratio_portrait_9_16)
        abs(ratio - 4f / 3f) < 0.02f -> CanvasAspectRatio(Res.string.create_ratio_standard_4_3)
        abs(ratio - 3f / 4f) < 0.02f -> CanvasAspectRatio(Res.string.create_ratio_portrait_3_4)
        abs(ratio - 1080f / 2400f) < 0.02f -> CanvasAspectRatio(Res.string.create_ratio_wallpaper_20_9)
        abs(ratio - 1080f / 4000f) < 0.02f -> CanvasAspectRatio(Res.string.create_ratio_webtoon)
        else -> {
            val gcdVal = gcd(w, h)
            val rw = w / gcdVal
            val rh = h / gcdVal
            when {
                rw in 1..20 && rh in 1..20 -> CanvasAspectRatio(text = "$rw:$rh")
                w >= h -> CanvasAspectRatio(Res.string.create_ratio_landscape)
                else -> CanvasAspectRatio(Res.string.create_ratio_portrait)
            }
        }
    }
}

private fun gcd(a: Int, b: Int): Int {
    var x = a
    var y = b
    while (y != 0) {
        val t = y
        y = x % y
        x = t
    }
    return x
}
