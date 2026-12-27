// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

/** Android adjustment IDs. The wire format is shared with DesktopAdjustment.h and the ORA extension. */
enum class LayerAdjustment(val id: Int, val ranges: List<IntRange>, val defaults: List<Int>) {
    Hsv(0, listOf(-180..180, 0..100, 0..100, 0..100), listOf(0, 50, 50, 50)),
    Hsl(35, Hsv.ranges, Hsv.defaults),
    Balance(1, List(3) { -100..100 }, listOf(0, 0, 0)),
    Invert(6, listOf(1..100), listOf(100)),
    Lineart(7, listOf(0..255, 0..1), listOf(240, 0)),
    Noise(10, listOf(1..100), listOf(20)),
    Desaturate(12, listOf(1..100), listOf(100)),
    Levels(14, listOf(0..254, 1..255, 5..150), listOf(0, 255, 50)),
    Temperature(15, List(2) { -100..100 }, listOf(0, 0)),
    Threshold(16, listOf(1..255), listOf(128)),
    Posterize(17, listOf(2..32), listOf(4)),
    Luminosity(20, listOf(0..1), listOf(0)),
    Exposure(24, listOf(-30..30, 10..150), listOf(0, 50)),
    Shadows(27, List(2) { 0..100 }, listOf(30, 30)),
    Vibrance(28, listOf(-100..100), listOf(40)),
    Scanlines(34, listOf(2..12, 0..100), listOf(4, 40));

    /** Gamma is stored in fiftieths and exposure in tenths of a stop. */
    fun stepsPerUnit(index: Int): Int = when {
        (this == Hsv || this == Hsl) && index > 0 -> 50
        this == Exposure && index == 0 -> 10
        (this == Exposure && index == 1) || (this == Levels && index == 2) -> 50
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
        if (this == Hsv || this == Hsl) {
            // Four controls fit in 29 bits using radix 101 (a 0.02 step on each multiplier).
            // Prefixes 010 / 011 leave existing one-byte-per-control records untouched.
            var packed = values[0] + 180
            for (i in 1..3) packed = packed * 101 + values[i]
            return (if (this == Hsv) HSV else HSL) or packed
        }
        var result = id shl 24
        for (i in ranges.indices) {
            result = result or ((values[i] - minOf(0, ranges[i].first)) shl (16 - 8 * i))
        }
        return result
    }

    fun values(code: Int): List<Int> {
        if (this == Hsv || this == Hsl) {
            val n = code and PAYLOAD
            return listOf(n / (101 * 101 * 101) - 180, n / (101 * 101) % 101, n / 101 % 101, n % 101)
        }
        return ranges.indices.map { i ->
            ((code ushr (16 - i * 8)) and 255) + minOf(0, ranges[i].first)
        }
    }

    companion object {
        private const val HSV = 0x40000000
        private const val HSL = 0x60000000
        private const val PAYLOAD = 0x1fffffff

        fun decode(code: Int): LayerAdjustment? {
            val type = when (code and PAYLOAD.inv()) {
                HSV -> Hsv
                HSL -> Hsl
                else -> entries.firstOrNull { it.id == code ushr 24 && it != Hsv && it != Hsl } ?: return null
            }
            val values = type.values(code)
            if (!type.valid(values)) return null
            return type.takeIf { it.encode(values) == code }
        }
    }
}
