// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import top.reverienook.revo.ui.RevoTheme

@Immutable
data class HomeArtwork(
    val key: String,
    val name: String,
    val modified: Long,
    val width: Int = 0,
    val height: Int = 0,
    val layers: Int = 0,
    val seconds: Long = 0,
    val folder: String = "",
    val strokes: Int = 0,
    val fileSize: Long = 0,
    val created: Long = 0,
    val dpi: Int? = null,
)

@Immutable
data class HomePalette(
    val bg: Color,
    val panel: Color,
    val panelHi: Color,
    val text: Color,
    val subText: Color,
    val icon: Color,
    val accent: Color,
    val accentHi: Color,
    val onAccent: Color,
    val hairline: Color,
)

@Composable
fun homePalette(): HomePalette = with(RevoTheme.colors) {
    HomePalette(bg, panel, panelHi, text, subText, icon, accent, lerp(accent, text, .25f), onAccent, hairline)
}
