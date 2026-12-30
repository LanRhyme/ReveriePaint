/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Shared GIF palette and pixel mapping. Callers own delay, disposal and LZW stream handling. */
object AnimationGifPalette {
    /** A 256-entry RGB palette and one unsigned index per input pixel. */
    class Frame internal constructor(val palette: ByteArray, val indices: ByteArray)

    /** When [hasAlpha] is true, reserve index zero even for an entirely opaque exposure. */
    fun quantize(
        pixels: IntArray, width: Int, height: Int, hasAlpha: Boolean, dither: Boolean,
        isCancelled: () -> Boolean = { false },
    ): Frame? {
        require(width > 0 && height > 0 && width.toLong() * height == pixels.size.toLong())
        val quantizer = NeuQuant(pixels, pixels.size)
        val palette = quantizer.process(hasAlpha, isCancelled)
        if (isCancelled()) return null

        val indexed = ByteArray(pixels.size)
        if (dither) {
            if (!mapPixelsWithDither(pixels, indexed, width, height, quantizer, palette, hasAlpha, isCancelled)) {
                return null
            }
        } else {
            for (i in pixels.indices) {
                if (i % 32768 == 0 && isCancelled()) return null
                val p = pixels[i]
                if (hasAlpha && (p ushr 24) < 128) continue
                indexed[i] = quantizer.lookup((p shr 16) and 255, (p shr 8) and 255, p and 255, hasAlpha).toByte()
            }
        }
        return if (isCancelled()) null else Frame(palette, indexed)
    }

    /**
     * Floyd–Steinberg 抖动将量化误差按 7/16、3/16、5/16、1/16 扩散至右、左下、下、右下邻域。
     * 两行滚动误差缓冲避免整图浮点分配。透明像素直接映射透明索引且不参与误差扩散。
     */
    private fun mapPixelsWithDither(
        pixels: IntArray,
        indexed: ByteArray,
        w: Int,
        h: Int,
        quantizer: NeuQuant,
        palette: ByteArray,
        hasAlpha: Boolean,
        isCancelled: () -> Boolean,
    ): Boolean {
        var curErr = FloatArray(w * 3)
        var nextErr = FloatArray(w * 3)
        for (y in 0 until h) {
            if (y % 64 == 0 && isCancelled()) return false
            val rowBase = y * w
            for (x in 0 until w) {
                val i = rowBase + x
                val p = pixels[i]
                if (hasAlpha && (p ushr 24) < 128) {
                    indexed[i] = 0
                    continue
                }
                val e = x * 3
                val r = (((p shr 16) and 0xFF) + curErr[e]).roundToInt().coerceIn(0, 255)
                val g = (((p shr 8) and 0xFF) + curErr[e + 1]).roundToInt().coerceIn(0, 255)
                val b = ((p and 0xFF) + curErr[e + 2]).roundToInt().coerceIn(0, 255)
                val idx = quantizer.lookup(r, g, b, hasAlpha)
                indexed[i] = idx.toByte()
                val pi = idx * 3
                val er = (r - (palette[pi].toInt() and 0xFF)).toFloat()
                val eg = (g - (palette[pi + 1].toInt() and 0xFF)).toFloat()
                val eb = (b - (palette[pi + 2].toInt() and 0xFF)).toFloat()
                if (x + 1 < w) {
                    curErr[e + 3] += er * (7f / 16f)
                    curErr[e + 4] += eg * (7f / 16f)
                    curErr[e + 5] += eb * (7f / 16f)
                }
                if (y + 1 < h) {
                    if (x > 0) {
                        nextErr[e - 3] += er * (3f / 16f)
                        nextErr[e - 2] += eg * (3f / 16f)
                        nextErr[e - 1] += eb * (3f / 16f)
                    }
                    nextErr[e] += er * (5f / 16f)
                    nextErr[e + 1] += eg * (5f / 16f)
                    nextErr[e + 2] += eb * (5f / 16f)
                    if (x + 1 < w) {
                        nextErr[e + 3] += er * (1f / 16f)
                        nextErr[e + 4] += eg * (1f / 16f)
                        nextErr[e + 5] += eb * (1f / 16f)
                    }
                }
            }
            // 交换缓冲并清零新的误差累积行
            val tmp = curErr
            curErr = nextErr
            nextErr = tmp
            nextErr.fill(0f)
        }
        return true
    }
}

/**
 * 神经网络颜色量化算法 (NeuQuant) 带快速查找缓存。
 */
private class NeuQuant(
    private val pixels: IntArray,
    private val length: Int,
) {
    private val network = Array(256) { DoubleArray(4) }
    private val bias = DoubleArray(256)
    private val freq = DoubleArray(256)

    // 15-bit RGB 颜色索引高速缓存 (32768 项)
    private val colorCache = ShortArray(32768) { -1 }

    init {
        for (i in 0 until 256) {
            val v = i.toDouble()
            network[i][0] = v
            network[i][1] = v
            network[i][2] = v
            network[i][3] = 0.0
            freq[i] = 1.0 / 256.0
            bias[i] = 0.0
        }
    }

    fun process(hasAlpha: Boolean = false, isCancelled: () -> Boolean = { false }): ByteArray {
        learn(isCancelled)
        val palette = ByteArray(768)
        val startIdx = if (hasAlpha) 1 else 0
        if (hasAlpha) {
            palette[0] = 0
            palette[1] = 0
            palette[2] = 0
        }
        for (i in startIdx until 256) {
            palette[i * 3 + 0] = network[i][0].roundToInt().coerceIn(0, 255).toByte()
            palette[i * 3 + 1] = network[i][1].roundToInt().coerceIn(0, 255).toByte()
            palette[i * 3 + 2] = network[i][2].roundToInt().coerceIn(0, 255).toByte()
        }
        return palette
    }

    fun lookup(r: Int, g: Int, b: Int, hasAlpha: Boolean = false): Int {
        val cacheKey = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
        val cached = colorCache[cacheKey].toInt()
        if (cached >= 0) return cached

        var bestD = 1000000000.0
        val startIdx = if (hasAlpha) 1 else 0
        var best = startIdx
        for (i in startIdx until 256) {
            val dr = r - network[i][0]
            val dg = g - network[i][1]
            val db = b - network[i][2]
            val d = dr * dr + dg * dg + db * db
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        colorCache[cacheKey] = best.toShort()
        return best
    }

    private fun learn(isCancelled: () -> Boolean) {
        val totalSamples = kotlin.math.min(length, 10000)
        if (totalSamples <= 0) return
        val step = kotlin.math.max(1, length / totalSamples)
        var alpha = 1.0
        val alphaDecay = 1.0 / totalSamples

        var sampleIdx = 0
        for (i in 0 until totalSamples) {
            if (i % 1024 == 0 && isCancelled()) return
            val p = pixels[sampleIdx]
            val r = ((p shr 16) and 0xFF).toDouble()
            val g = ((p shr 8) and 0xFF).toDouble()
            val b = (p and 0xFF).toDouble()

            val best = contest(r, g, b)
            alterNeighbour(best, alpha, r, g, b)
            sampleIdx = (sampleIdx + step) % length
            alpha -= alphaDecay
        }
    }

    private fun contest(r: Double, g: Double, b: Double): Int {
        var bestD = Double.MAX_VALUE
        var bestBiasD = Double.MAX_VALUE
        var best = 0
        var bestBias = -1

        for (i in 0 until 256) {
            val dist = abs(network[i][0] - r) + abs(network[i][1] - g) + abs(network[i][2] - b)
            if (dist < bestD) {
                bestD = dist
                best = i
            }
            val biasDist = dist - bias[i]
            if (biasDist < bestBiasD) {
                bestBiasD = biasDist
                bestBias = i
            }
            val beta = 1.0 / 1024.0
            freq[i] -= beta * freq[i]
            bias[i] += beta * (1.0 / 256.0 - freq[i])
        }
        freq[best] += 1.0 / 1024.0
        bias[best] -= 1.0 / 1024.0
        return if (bestBias != -1) bestBias else best
    }

    private fun alterNeighbour(best: Int, alpha: Double, r: Double, g: Double, b: Double) {
        val lo = max(0, best - 8)
        val hi = min(255, best + 8)
        for (j in lo..hi) {
            val dist = abs(j - best)
            val a = alpha / (dist * dist + 1)
            network[j][0] += a * (r - network[j][0])
            network[j][1] += a * (g - network[j][1])
            network[j][2] += a * (b - network[j][2])
        }
    }
}
