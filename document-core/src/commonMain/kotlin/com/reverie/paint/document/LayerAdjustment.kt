// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

/** Android editor ranges. Keep the requested values in ORA even when the rendering kernel limits them. */
enum class LayerAdjustment(val id: Int, val ranges: List<IntRange>, val defaults: List<Int>) {
    Hsv(0, listOf(-180..180, 0..100, 0..100, 0..100), listOf(0, 50, 50, 50)),
    Hsl(35, Hsv.ranges, Hsv.defaults),
    Balance(1, List(3) { -100..100 }, listOf(0, 0, 0)),
    Gaussian(2, listOf(1..100), listOf(8)),
    MotionBlur(3, listOf(0..360, 1..100), listOf(0, 12)),
    Sharpen(4, listOf(1..50), listOf(10)),
    Mosaic(5, listOf(2..80), listOf(10)),
    Invert(6, listOf(0..100), listOf(100)),
    Lineart(7, listOf(0..255, 0..1), listOf(240, 0)),
    Edges(8, listOf(5..50, 0..2), listOf(20, 0)),
    Emboss(9, listOf(5..100, 0..360, 0..1), listOf(20, 45, 1)),
    Noise(10, listOf(1..100), listOf(20)),
    Glitch(11, listOf(1..50), listOf(8)),
    Desaturate(12, listOf(0..100), listOf(100)),
    Curves(13, emptyList(), emptyList()),
    Levels(14, listOf(0..254, 1..255, 1_000..30_000), listOf(0, 255, 10_000)),
    Temperature(15, List(2) { -100..100 }, listOf(0, 0)),
    Threshold(16, listOf(1..255), listOf(128)),
    Posterize(17, listOf(2..32), listOf(4)),
    Bloom(18, listOf(1..30, 1..60, 0..255), listOf(15, 16, 40)),
    DropShadow(19, listOf(1..40, 0..50, 0..360, 0..100), listOf(10, 12, 45, 60)),
    Luminosity(20, listOf(0..1), listOf(0)),
    OilPaint(21, listOf(1..8), listOf(3)),
    RadialBlur(22, listOf(1..50), listOf(15)),
    Halftone(23, listOf(4..24), listOf(10)),
    Exposure(24, listOf(-30..30, 2_000..30_000), listOf(0, 10_000)),
    EdgeGlow(25, listOf(5..50, 1..30, 0..3), listOf(25, 8, 0)),
    Defocus(26, listOf(1..50), listOf(8)),
    Shadows(27, List(2) { 0..100 }, listOf(30, 30)),
    Vibrance(28, listOf(-100..100), listOf(40)),
    ColorToAlpha(29, listOf(0..100, 0..50, 0..3), listOf(20, 15, 0)),
    GradientMap(30, emptyList(), emptyList()),
    Ripple(31, listOf(1..30, 1..50), listOf(10, 12)),
    Twirl(32, listOf(-360..360, 20..400), listOf(90, 150)),
    SurfaceBlur(33, listOf(1..15, 5..80), listOf(6, 25)),
    Scanlines(34, listOf(2..12, 0..100), listOf(4, 40));

    val needsMapping get() = this == Curves || this == GradientMap

    /** Gamma uses ten-thousandths in the editor and exposure uses tenths of a stop. */
    fun stepsPerUnit(index: Int): Int = when {
        (this == Hsv || this == Hsl) && index > 0 -> 50
        index == 0 && (this == Exposure || this == Sharpen || this == Edges ||
            this == Emboss || this == Bloom || this == EdgeGlow) -> 10
        (this == Exposure && index == 1) || (this == Levels && index == 2) -> 10_000
        else -> 1
    }

    /** Keep black strictly below white, including when dragging past the other end. */
    fun change(values: List<Int>, index: Int, value: Int): List<Int> = values.toMutableList().apply {
        this[index] = value.coerceIn(ranges[index])
        if (this@LayerAdjustment == Levels && this[0] >= this[1]) {
            if (index == 0) this[1] = this[0] + 1 else this[0] = this[1] - 1
        }
    }

    private fun valid(values: List<Int>): Boolean =
        values.size == ranges.size && values.indices.all { values[it] in ranges[it] } &&
            (this != Levels || values[0] < values[1])

    /** One canonical representation in ORA, native requests and the UI mirror. */
    fun encode(values: List<Int> = defaults): Int {
        require(valid(values))
        if (this == Levels || this == Exposure) {
            val gamma = values.last()
            if (gamma % LEGACY_GAMMA_STEP == 0) {
                // Keep all existing ORA codes byte-for-byte, including both defaults.
                val old = gamma / LEGACY_GAMMA_STEP
                return if (this == Levels) {
                    (id shl 24) or (values[0] shl 16) or (values[1] shl 8) or old
                } else {
                    (id shl 24) or ((values[0] + 30) shl 16) or (old shl 8)
                }
            }
            // Bit 31 marks a 15-bit gamma. Black cannot be 255, so ff distinguishes exposure.
            val controls = if (this == Levels) {
                (values[0] shl 8) or values[1]
            } else {
                0xff00 or (values[0] + 30)
            }
            return Int.MIN_VALUE or (gamma shl 16) or controls
        }
        if (compact) {
            // Preserve HSV/HSL codes. Larger angles and four-field controls need mixed radix.
            var packed = 0
            for (i in ranges.indices) {
                val range = ranges[i]
                packed = packed * (range.last - range.first + 1) + values[i] - range.first
            }
            return prefix or packed
        }
        var result = id shl 24
        for (i in ranges.indices) {
            result = result or ((values[i] - minOf(0, ranges[i].first)) shl (16 - 8 * i))
        }
        return result
    }

    fun values(code: Int): List<Int> {
        if (this == Levels || this == Exposure) {
            val first = (code ushr 16) and 255
            val second = (code ushr 8) and 255
            val last = code and 255
            if (code < 0) {
                val gamma = (code ushr 16) and 0x7fff
                return if (this == Levels) listOf(second, last, gamma) else listOf(last - 30, gamma)
            }
            return if (this == Levels) {
                listOf(first, second, last * LEGACY_GAMMA_STEP)
            } else {
                listOf(first - 30, second * LEGACY_GAMMA_STEP)
            }
        }
        if (compact) {
            var n = code xor prefix
            val decoded = MutableList(ranges.size) { 0 }
            for (i in ranges.indices.reversed()) {
                val range = ranges[i]
                val radix = range.last - range.first + 1
                decoded[i] = range.first + if (i == 0) n else n % radix
                n /= radix
            }
            return decoded
        }
        return ranges.indices.map { i ->
            ((code ushr (16 - i * 8)) and 255) + minOf(0, ranges[i].first)
        }
    }

    private val compact get() = ranges.size > 3 || ranges.any { it.last - it.first > 255 }
    private val prefix: Int get() = when (this) {
        Hsv -> HSV
        Hsl -> HSL
        DropShadow -> SHADOW
        else -> id shl 24
    }

    companion object {
        private const val LEGACY_GAMMA_STEP = 10_000 / 50
        private const val SHADOW = 0x30000000
        private const val HSV = 0x40000000
        private const val HSL = 0x60000000
        private const val PAYLOAD = 0x1fffffff

        fun decode(code: Int): LayerAdjustment? {
            val type = when {
                code < 0 -> if ((code and 0xff00) == 0xff00) Exposure else Levels
                code and PAYLOAD.inv() == HSV -> Hsv
                code and PAYLOAD.inv() == HSL -> Hsl
                code ushr 27 == SHADOW ushr 27 -> DropShadow
                else -> entries.firstOrNull { it.prefix == (code and -0x1000000) } ?: return null
            }
            val values = type.values(code)
            if (!type.valid(values)) return null
            return type.takeIf { it.encode(values) == code }
        }
    }
}
