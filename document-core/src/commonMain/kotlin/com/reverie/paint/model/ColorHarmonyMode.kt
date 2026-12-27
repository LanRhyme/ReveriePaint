// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

enum class ColorHarmonyMode {
    COMPLEMENTARY, SPLIT_COMPLEMENTARY, ANALOGOUS, TRIADIC, TETRADIC;

    val primaryIndex get() = if (this == ANALOGOUS) 1 else 0

    fun getHarmoniousHues(baseHue: Float): List<Float> {
        val h = (baseHue % 360f + 360f) % 360f
        return when (this) {
            COMPLEMENTARY -> listOf(h, (h + 180f) % 360f)
            SPLIT_COMPLEMENTARY -> listOf(h, (h + 150f) % 360f, (h + 210f) % 360f)
            ANALOGOUS -> listOf((h - 30f + 360f) % 360f, h, (h + 30f) % 360f)
            TRIADIC -> listOf(h, (h + 120f) % 360f, (h + 240f) % 360f)
            TETRADIC -> listOf(h, (h + 90f) % 360f, (h + 180f) % 360f, (h + 270f) % 360f)
        }
    }
}
