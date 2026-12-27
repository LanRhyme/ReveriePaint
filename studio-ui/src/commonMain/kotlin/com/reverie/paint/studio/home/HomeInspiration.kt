// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.model.rgbToHsvModel
import com.reverie.paint.studio.paletteHex
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

internal enum class HarmonyRule(val labelRes: StringResource) {
    MORANDI(Res.string.home_palette_rule_morandi),
    ANALOGOUS(Res.string.home_palette_rule_analogous),
    COMPLEMENTARY(Res.string.home_palette_rule_complementary),
    SPLIT_COMP(Res.string.home_palette_rule_split_comp),
    TRIADIC(Res.string.home_palette_rule_triadic),
    MONOCHROME(Res.string.home_palette_rule_monochrome),
}

internal data class GeneratedPalette(
    val rule: HarmonyRule,
    val hexes: List<String>,
)

/**
 * 基于真实色彩和谐理论与明度阶梯的随机配色引擎：
 * 每次刷新随机生成色相、饱和度分布、冷暖偏移与暗部-亮部明度跨度，绝不重复固定循环。
 */
internal fun generateHarmonyPalette(nonce: Long): GeneratedPalette {
    val rng = Random(nonce)
    val rule = HarmonyRule.entries[rng.nextInt(HarmonyRule.entries.size)]
    val baseHue = rng.nextFloat() * 360f
    val warmBias = if (rng.nextBoolean()) 1f else -1f

    val hslList = when (rule) {
        HarmonyRule.MORANDI -> {
            val h2 = (baseHue + warmBias * rng.nextInt(18, 42) + 360f) % 360f
            val h3 = (baseHue + 180f + rng.nextInt(-25, 26) + 360f) % 360f
            listOf(
                floatArrayOf(baseHue, rng.nextFloat() * 0.14f + 0.16f, rng.nextFloat() * 0.12f + 0.20f),
                floatArrayOf(h2, rng.nextFloat() * 0.16f + 0.22f, rng.nextFloat() * 0.12f + 0.38f),
                floatArrayOf(baseHue, rng.nextFloat() * 0.14f + 0.20f, rng.nextFloat() * 0.10f + 0.56f),
                floatArrayOf(h3, rng.nextFloat() * 0.14f + 0.18f, rng.nextFloat() * 0.10f + 0.68f),
                floatArrayOf(h2, rng.nextFloat() * 0.10f + 0.10f, rng.nextFloat() * 0.08f + 0.84f),
            )
        }

        HarmonyRule.ANALOGOUS -> {
            val step = rng.nextInt(18, 32) * warmBias
            List(5) { idx ->
                val h = (baseHue + (idx - 2) * step + 360f) % 360f
                val s = (0.34f + rng.nextFloat() * 0.34f).coerceIn(0.18f, 0.78f)
                val l = (0.22f + idx * 0.15f + rng.nextFloat() * 0.05f).coerceIn(0.18f, 0.88f)
                floatArrayOf(h, s, l)
            }
        }

        HarmonyRule.COMPLEMENTARY -> {
            val comp = (baseHue + 180f + rng.nextInt(-10, 11) + 360f) % 360f
            listOf(
                floatArrayOf(baseHue, 0.42f + rng.nextFloat() * 0.22f, 0.22f + rng.nextFloat() * 0.08f),
                floatArrayOf(baseHue, 0.48f + rng.nextFloat() * 0.26f, 0.44f + rng.nextFloat() * 0.10f),
                floatArrayOf(baseHue, 0.30f + rng.nextFloat() * 0.20f, 0.72f + rng.nextFloat() * 0.10f),
                floatArrayOf(comp, 0.50f + rng.nextFloat() * 0.25f, 0.54f + rng.nextFloat() * 0.12f),
                floatArrayOf(comp, 0.32f + rng.nextFloat() * 0.20f, 0.80f + rng.nextFloat() * 0.08f),
            )
        }

        HarmonyRule.SPLIT_COMP -> {
            val s1 = (baseHue + 150f + rng.nextInt(-8, 9) + 360f) % 360f
            val s2 = (baseHue + 210f + rng.nextInt(-8, 9) + 360f) % 360f
            listOf(
                floatArrayOf(baseHue, 0.45f + rng.nextFloat() * 0.22f, 0.22f + rng.nextFloat() * 0.08f),
                floatArrayOf(baseHue, 0.52f + rng.nextFloat() * 0.22f, 0.48f + rng.nextFloat() * 0.10f),
                floatArrayOf(s1, 0.46f + rng.nextFloat() * 0.24f, 0.58f + rng.nextFloat() * 0.10f),
                floatArrayOf(s2, 0.44f + rng.nextFloat() * 0.24f, 0.66f + rng.nextFloat() * 0.10f),
                floatArrayOf(s1, 0.24f + rng.nextFloat() * 0.14f, 0.84f + rng.nextFloat() * 0.07f),
            )
        }

        HarmonyRule.TRIADIC -> {
            val h2 = (baseHue + 120f + rng.nextInt(-12, 13) + 360f) % 360f
            val h3 = (baseHue + 240f + rng.nextInt(-12, 13) + 360f) % 360f
            listOf(
                floatArrayOf(baseHue, 0.42f + rng.nextFloat() * 0.20f, 0.24f + rng.nextFloat() * 0.08f),
                floatArrayOf(baseHue, 0.50f + rng.nextFloat() * 0.24f, 0.48f + rng.nextFloat() * 0.10f),
                floatArrayOf(h2, 0.44f + rng.nextFloat() * 0.24f, 0.56f + rng.nextFloat() * 0.10f),
                floatArrayOf(h3, 0.42f + rng.nextFloat() * 0.22f, 0.68f + rng.nextFloat() * 0.10f),
                floatArrayOf(h2, 0.22f + rng.nextFloat() * 0.12f, 0.85f + rng.nextFloat() * 0.07f),
            )
        }

        HarmonyRule.MONOCHROME -> {
            val satBase = 0.28f + rng.nextFloat() * 0.36f
            List(5) { idx ->
                val hShift = (baseHue + (idx - 2) * 5f * warmBias + 360f) % 360f
                val l = (0.18f + idx * 0.17f).coerceIn(0.16f, 0.90f)
                val s = (satBase - abs(idx - 2) * 0.04f).coerceIn(0.12f, 0.72f)
                floatArrayOf(hShift, s, l)
            }
        }
    }

    val hexes = hslList
        .sortedBy { it[2] }
        .map { (h, s, l) -> Color.hsl(h.mod(360f), s, l).paletteHex() }

    return GeneratedPalette(rule = rule, hexes = hexes)
}

/**
 * 从作品图像中提取 5 色阶调色板：
 * - 自动过滤大面积纯白画布底色，优先捕获实际笔触与主体色块
 * - 按明度从深到浅排序，方便画手直接评估色阶关系
 */
fun extractArtworkPalette(w: Int, h: Int, pixel: (Int, Int) -> Int): List<String>? {
    if (w <= 0 || h <= 0) return null

    val allPixels = ArrayList<Int>(256)
    val nonPaperPixels = ArrayList<Int>(256)
    val stepX = max(1, w / 20)
    val stepY = max(1, h / 20)

    var y = 0
    while (y < h) {
        var x = 0
        while (x < w) {
            val px = pixel(x, y)
            if (px ushr 24 >= 160) {
                allPixels.add(px)
                val hsv = rgbToHsvModel(px, "hsv")
                val isNearPureWhite = hsv[1] < 0.08f && hsv[2] > 0.94f
                if (!isNearPureWhite) {
                    nonPaperPixels.add(px)
                }
            }
            x += stepX
        }
        y += stepY
    }

    val pool = if (nonPaperPixels.size >= 10) nonPaperPixels else allPixels
    if (pool.isEmpty()) return null

    // 按色相/明度桶聚类挑出 5 个有视觉区分度的代表色
    data class ColorCluster(
        var sumR: Long = 0,
        var sumG: Long = 0,
        var sumB: Long = 0,
        var count: Int = 0,
    ) {
        fun avgColor(): Int = Color(
            (sumR / count).toInt(),
            (sumG / count).toInt(),
            (sumB / count).toInt(),
        ).toArgb()
    }

    val buckets = HashMap<Int, ColorCluster>()
    for (px in pool) {
        val hsv = rgbToHsvModel(px, "hsv")
        val hBin = if (hsv[1] < 0.10f) 12 else ((hsv[0] / 30f).toInt().coerceIn(0, 11))
        val vBin = (hsv[2] * 3f).toInt().coerceIn(0, 2)
        val key = hBin * 4 + vBin
        val c = buckets.getOrPut(key) { ColorCluster() }
        c.sumR += (px ushr 16 and 255)
        c.sumG += (px ushr 8 and 255)
        c.sumB += (px and 255)
        c.count++
    }

    val candidates = buckets.values
        .sortedByDescending { it.count }
        .map { it.avgColor() }

    val chosen = ArrayList<Int>(5)
    for (cand in candidates) {
        if (chosen.size >= 5) break
        val tooClose = chosen.any { existing -> colorDistanceSq(existing, cand) < 1800 }
        if (!tooClose) chosen.add(cand)
    }
    // 不足 5 色时从候选与明度变体补齐
    for (cand in candidates) {
        if (chosen.size >= 5) break
        if (cand !in chosen) chosen.add(cand)
    }
    // A mostly white or black drawing still needs five distinct, usable swatches.
    val (hue, saturation, value) = rgbToHsvModel(chosen.first(), "hsv")
    for (offset in 1..5) {
        if (chosen.size == 5) break
        val level = (value + offset * 0.16f).mod(1f)
        val variant = Color.hsv(hue, saturation, level).toArgb()
        if (variant !in chosen) chosen.add(variant)
    }

    return chosen
        .sortedBy { Color(it).luminance() }
        .map { Color(it).paletteHex() }
}

private fun colorDistanceSq(c1: Int, c2: Int): Int {
    val dr = (c1 ushr 16 and 255) - (c2 ushr 16 and 255)
    val dg = (c1 ushr 8 and 255) - (c2 ushr 8 and 255)
    val db = (c1 and 255) - (c2 and 255)
    return dr * dr + dg * dg + db * db
}
