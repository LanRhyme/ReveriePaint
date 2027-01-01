// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.create

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import com.reverie.paint.model.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

data class CanvasPresetItem(
    val id: String = kotlin.uuid.Uuid.random().toString(),
    val name: String,
    val width: Int,
    val height: Int,
    val defaultPpi: Int = 300,
    val description: String = "",
    val isCustom: Boolean = false,
    val isInfinite: Boolean = false,
) {
    fun matches(width: Int, height: Int, ppi: Int, infinite: Boolean): Boolean {
        if (isInfinite != infinite) return false
        // The built-in infinite preset stays active when the initial frame is adjusted.
        if (isInfinite && !isCustom) return true
        return this.width == width && this.height == height && defaultPpi == ppi
    }
}

/** Same-size cards can coexist. Only the last chosen match owns the visible preview. */
fun List<CanvasPresetItem>.paperForPreview(
    preferredId: String?,
    width: Int,
    height: Int,
    ppi: Int,
    infinite: Boolean,
): CanvasPresetItem? {
    var first: CanvasPresetItem? = null
    for (item in this) {
        if (!item.matches(width, height, ppi, infinite)) continue
        if (item.id == preferredId) return item
        if (first == null) first = item
    }
    return first
}

@Composable
fun systemCanvasPresets(screenW: Int, screenH: Int): List<CanvasPresetItem> {
    return listOf(
        CanvasPresetItem(
            id = "sys_screen",
            name = stringResource(Res.string.create_preset_current_screen),
            width = screenW,
            height = screenH,
            defaultPpi = 300,
            description = stringResource(Res.string.create_preset_current_screen_desc)
        ),
        CanvasPresetItem(
            id = "sys_infinite",
            name = stringResource(Res.string.infinite_canvas_name),
            width = screenW.coerceIn(MIN_CANVAS_SIZE, MAX_CANVAS_SIZE),
            height = screenH.coerceIn(MIN_CANVAS_SIZE, MAX_CANVAS_SIZE),
            description = stringResource(Res.string.create_infinite_hint),
            isInfinite = true,
        ),
        CanvasPresetItem(
            id = "sys_square_2k",
            name = stringResource(Res.string.create_preset_square_2k),
            width = 2048,
            height = 2048,
            defaultPpi = 300,
            description = stringResource(Res.string.create_preset_square_2k_desc)
        ),
        CanvasPresetItem(
            id = "sys_square_4k",
            name = stringResource(Res.string.create_preset_square_4k),
            width = 4096,
            height = 4096,
            defaultPpi = 300,
            description = stringResource(Res.string.create_preset_square_4k_desc)
        ),
        CanvasPresetItem(
            id = "sys_16_9_4k",
            name = "4K UHD (16:9)",
            width = 3840,
            height = 2160,
            defaultPpi = 150,
            description = stringResource(Res.string.create_preset_4k_landscape_desc)
        ),
        CanvasPresetItem(
            id = "sys_16_9_2k",
            name = "2K QHD (16:9)",
            width = 2560,
            height = 1440,
            defaultPpi = 100,
            description = stringResource(Res.string.create_preset_2k_landscape_desc)
        ),
        CanvasPresetItem(
            id = "sys_16_9_fhd",
            name = stringResource(Res.string.create_preset_fhd),
            width = 1920,
            height = 1080,
            defaultPpi = 72,
            description = stringResource(Res.string.create_preset_fhd_desc)
        ),
        CanvasPresetItem(
            id = "sys_9_16_poster",
            name = stringResource(Res.string.create_preset_poster_9_16),
            width = 1080,
            height = 1920,
            defaultPpi = 72,
            description = stringResource(Res.string.create_preset_poster_9_16_desc)
        ),
        CanvasPresetItem(
            id = "sys_mobile_wallpaper",
            name = stringResource(Res.string.create_preset_phone_wallpaper),
            width = 1080,
            height = 2400,
            defaultPpi = 300,
            description = stringResource(Res.string.create_preset_phone_wallpaper_desc)
        ),
        CanvasPresetItem(
            id = "sys_a4_print",
            name = stringResource(Res.string.create_preset_a4_print),
            width = 2480,
            height = 3508,
            defaultPpi = 300,
            description = stringResource(Res.string.create_preset_a4_print_desc)
        ),
        CanvasPresetItem(
            id = "sys_us_letter",
            name = stringResource(Res.string.create_preset_us_letter),
            width = 2550,
            height = 3300,
            defaultPpi = 300,
            description = stringResource(Res.string.create_preset_us_letter_desc)
        ),
        CanvasPresetItem(
            id = "sys_us_legal",
            name = stringResource(Res.string.create_preset_us_legal),
            width = 2550,
            height = 4200,
            defaultPpi = 300,
            description = stringResource(Res.string.create_preset_us_legal_desc)
        ),
        CanvasPresetItem(
            id = "sys_us_tabloid",
            name = stringResource(Res.string.create_preset_us_tabloid),
            width = 3300,
            height = 5100,
            defaultPpi = 300,
            description = stringResource(Res.string.create_preset_us_tabloid_desc)
        ),
        CanvasPresetItem(
            id = "sys_us_executive",
            name = stringResource(Res.string.create_preset_us_executive),
            width = 2175,
            height = 3150,
            defaultPpi = 300,
            description = stringResource(Res.string.create_preset_us_executive_desc)
        ),
        CanvasPresetItem(
            id = "sys_b5_comic",
            name = stringResource(Res.string.create_preset_b5_comic),
            width = 2150,
            height = 3035,
            defaultPpi = 350,
            description = stringResource(Res.string.create_preset_b5_comic_desc)
        ),
        CanvasPresetItem(
            id = "sys_strip_comic",
            name = stringResource(Res.string.create_preset_webtoon),
            width = 1080,
            height = 4000,
            defaultPpi = 150,
            description = stringResource(Res.string.create_preset_webtoon_desc)
        )
    )
}
