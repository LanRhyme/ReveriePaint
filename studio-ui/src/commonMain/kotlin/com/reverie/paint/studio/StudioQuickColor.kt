// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoColorDot
import top.reverienook.revo.ui.RevoColorGrid
import top.reverienook.revo.ui.RevoTheme

/** The first row shades the active ink. The second keeps a hue choice available even for gray ink. */
internal fun quickColorVariants(ink: Color, columns: Int): List<Color> {
    val count = columns.coerceIn(3, 12)
    val center = count / 2
    val hsv = Hsv.from(ink, 0f)
    return List(count * 2) { i ->
        when {
            i < center -> lerp(Color.Black, ink, i.toFloat() / center)
            i == center -> ink
            i < count -> lerp(ink, Color.White, (i - center).toFloat() / (count - 1 - center))
            else -> Color.hsv(360f * (i - count) / count, maxOf(.7f, hsv.saturation), maxOf(.85f, hsv.value))
        }
    }
}

private fun Color.hex() = "#" + (toArgb() and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()

@Composable
fun StudioQuickColor(state: StudioState) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = ((maxWidth.value - 12f) / 28f).toInt().coerceIn(3, 12)
        val variants = remember(state.color, columns) { quickColorVariants(state.color, columns) }
        val showLabels = maxHeight >= 230.dp
        @Composable
        fun swatches(title: String, colors: List<Color>) {
            if (showLabels) Text(title, color = RevoTheme.colors.subText, fontSize = 12.sp)
            RevoColorGrid(
                colors, colors.indexOfFirst { it.toArgb() == state.color.toArgb() },
                { state.selectColor(colors[it]) }, columns = columns,
                description = { colors[it].hex() }, enabled = !state.busy,
            )
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                QuickEditor(
                    state, DockItem.COLOR, Icons.Rounded.Palette, stringResource(Res.string.quick_open_color),
                    swatch = state.color,
                ) { StudioColorPanel(state) }
                RevoColorDot(
                    state.previousColor, stringResource(Res.string.palette_swap),
                    { state.selectColor(state.previousColor) }, size = 28.dp,
                )
                val picker = StudioTool.Picker
                ActionIcon(picker.icon, stringResource(picker.title), !state.busy, state.tool == picker) {
                    state.tool = picker
                }
                Text(state.color.hex(), color = RevoTheme.colors.text, fontSize = 12.sp)
            }
            swatches(stringResource(Res.string.quick_shades), variants)
            swatches(stringResource(Res.string.quick_palette), palette)
        }
    }
}
