// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** The fill tool has its own colors even when a gradient-map swatch shares the same name. */
enum class FillGradientPreset(val id: String, val stops: List<GradientColorStop>) {
    SUNSET_GOLD(
        "sunset_gold",
        listOf(
            GradientColorStop(0.0f, 0xFF2C0B38.toInt()),
            GradientColorStop(0.35f, 0xFFB82E55.toInt()),
            GradientColorStop(0.7f, 0xFFE88A35.toInt()),
            GradientColorStop(1.0f, 0xFFFFF6A5.toInt()),
        ),
    ),
    CYBER_NEON(
        "cyber_neon",
        listOf(
            GradientColorStop(0.0f, 0xFF0F052A.toInt()),
            GradientColorStop(0.4f, 0xFF8A148D.toInt()),
            GradientColorStop(0.8f, 0xFF00E5FF.toInt()),
            GradientColorStop(1.0f, 0xFFFFFFFF.toInt()),
        ),
    ),
    DEEP_SEA_BLUE(
        "deep_sea_blue",
        listOf(
            GradientColorStop(0.0f, 0xFF021B38.toInt()),
            GradientColorStop(0.35f, 0xFF084B83.toInt()),
            GradientColorStop(0.7f, 0xFF429EA6.toInt()),
            GradientColorStop(1.0f, 0xFFC7EDE8.toInt()),
        ),
    ),
    VINTAGE(
        "vintage",
        listOf(
            GradientColorStop(0.0f, 0xFF2B1D0C.toInt()),
            GradientColorStop(0.4f, 0xFF8A5A36.toInt()),
            GradientColorStop(0.75f, 0xFFD4A373.toInt()),
            GradientColorStop(1.0f, 0xFFFAEDCD.toInt()),
        ),
    ),
    LAVA(
        "lava",
        listOf(
            GradientColorStop(0.0f, 0xFF1A0000.toInt()),
            GradientColorStop(0.3f, 0xFF800000.toInt()),
            GradientColorStop(0.6f, 0xFFFF3300.toInt()),
            GradientColorStop(0.85f, 0xFFFFCC00.toInt()),
            GradientColorStop(1.0f, 0xFFFFFFFF.toInt()),
        ),
    ),
    DREAMY_PURPLE(
        "dreamy_purple",
        listOf(
            GradientColorStop(0.0f, 0xFF3D1635.toInt()),
            GradientColorStop(0.35f, 0xFF8E3B68.toInt()),
            GradientColorStop(0.7f, 0xFFD8829D.toInt()),
            GradientColorStop(1.0f, 0xFFF9EAE1.toInt()),
        ),
    ),
    FOREST_GREEN(
        "forest_green",
        listOf(
            GradientColorStop(0.0f, 0xFF0A2312.toInt()),
            GradientColorStop(0.35f, 0xFF1E522E.toInt()),
            GradientColorStop(0.7f, 0xFF4E9F3D.toInt()),
            GradientColorStop(1.0f, 0xFFD8EBB5.toInt()),
        ),
    ),
    BW_FILM(
        "bw_film",
        listOf(
            GradientColorStop(0.0f, 0xFF0D0D0D.toInt()),
            GradientColorStop(0.5f, 0xFF7A7A7A.toInt()),
            GradientColorStop(1.0f, 0xFFF0F0F0.toInt()),
        ),
    ),
}
