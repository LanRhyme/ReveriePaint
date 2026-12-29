// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.FillGradientPreset
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource

internal val FillGradientPreset.label: StringResource
    get() = when (this) {
        FillGradientPreset.SUNSET_GOLD -> Res.string.gradient_preset_sunset_gold
        FillGradientPreset.CYBER_NEON -> Res.string.gradient_preset_cyber_neon
        FillGradientPreset.DEEP_SEA_BLUE -> Res.string.gradient_preset_deep_sea_blue
        FillGradientPreset.VINTAGE -> Res.string.gradient_preset_vintage
        FillGradientPreset.LAVA -> Res.string.gradient_preset_lava
        FillGradientPreset.DREAMY_PURPLE -> Res.string.gradient_preset_dreamy_purple
        FillGradientPreset.FOREST_GREEN -> Res.string.gradient_preset_forest_green
        FillGradientPreset.BW_FILM -> Res.string.gradient_preset_bw_film
    }
