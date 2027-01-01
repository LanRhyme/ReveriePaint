// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

val brushTextureModes: List<String> = listOf(
    "multiply", "subtract", "lightness", "gradient", "darken", "overlay",
    "color_dodge", "color_burn", "linear_dodge", "linear_burn",
    "hard_mix_photoshop", "hard_mix_softer_photoshop",
    "height", "linear_height", "height_photoshop", "linear_height_photoshop",
)

/** Match the numeric values written by earlier Android versions, including their historical aliases. */
fun brushTextureModeCode(name: String?, onLegacy: ((String, Int) -> Unit)? = null): Int {
    val normalized = name?.trim()?.lowercase().orEmpty()
    val index = brushTextureModes.indexOf(normalized)
    if (index >= 0) return index
    normalized.toIntOrNull()?.let { if (it in brushTextureModes.indices) return it }
    val legacy = when (normalized) {
        "dodge" -> 6
        "burn" -> 7
        "hard_light" -> 10
        "soft_light" -> 11
        "screen" -> 0
        else -> return 0
    }
    onLegacy?.invoke(normalized, legacy)
    return legacy
}

fun brushTextureModeName(code: Int) = brushTextureModes.getOrElse(code) { brushTextureModes.first() }
