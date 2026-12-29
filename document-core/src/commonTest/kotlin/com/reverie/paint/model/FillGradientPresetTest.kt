// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FillGradientPresetTest {
    @Test
    fun classicFillPresetsKeepAndroidOrderIdsAndExactStops() {
        fun checkPreset(index: Int, id: String, positions: List<Float>, vararg colors: Long) {
            val preset = FillGradientPreset.entries[index]
            assertEquals(id, preset.id)
            assertEquals(id.uppercase(), preset.name)
            assertTrue(EditableGradient.validStops(preset.stops), id)
            assertEquals(positions, preset.stops.map { it.position }, id)
            assertEquals(colors.map { it.toInt() }, preset.stops.map { it.colorArgb }, id)
        }

        assertEquals(8, FillGradientPreset.entries.size)
        val standard = listOf(0f, .35f, .7f, 1f)
        checkPreset(0, "sunset_gold", standard, 0xFF2C0B38, 0xFFB82E55, 0xFFE88A35, 0xFFFFF6A5)
        checkPreset(1, "cyber_neon", listOf(0f, .4f, .8f, 1f), 0xFF0F052A, 0xFF8A148D, 0xFF00E5FF, 0xFFFFFFFF)
        checkPreset(2, "deep_sea_blue", standard, 0xFF021B38, 0xFF084B83, 0xFF429EA6, 0xFFC7EDE8)
        checkPreset(3, "vintage", listOf(0f, .4f, .75f, 1f), 0xFF2B1D0C, 0xFF8A5A36, 0xFFD4A373, 0xFFFAEDCD)
        checkPreset(
            4, "lava", listOf(0f, .3f, .6f, .85f, 1f),
            0xFF1A0000, 0xFF800000, 0xFFFF3300, 0xFFFFCC00, 0xFFFFFFFF,
        )
        checkPreset(5, "dreamy_purple", standard, 0xFF3D1635, 0xFF8E3B68, 0xFFD8829D, 0xFFF9EAE1)
        checkPreset(6, "forest_green", standard, 0xFF0A2312, 0xFF1E522E, 0xFF4E9F3D, 0xFFD8EBB5)
        checkPreset(7, "bw_film", listOf(0f, .5f, 1f), 0xFF0D0D0D, 0xFF7A7A7A, 0xFFF0F0F0)
    }
}
