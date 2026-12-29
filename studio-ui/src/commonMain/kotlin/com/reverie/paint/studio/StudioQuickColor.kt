// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

internal fun quickColorModelLabel(model: String): String = when (model) {
    "v-hsv" -> "v-HSV"
    "hsl" -> "HSL"
    "hsy" -> "HSY'"
    else -> "HSV"
}

@Composable
fun StudioQuickColor(state: StudioState) {
    StudioQuickColorContent(state, rememberStudioHsv(state.brushColors, state.colorModel))
}

@Composable
internal fun StudioQuickColorContent(state: StudioState, cursor: MutableState<Hsv>) {
    val index = state.quickColorTab.coerceIn(0, 3)
    Column(
        Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, top = 5.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        QuickColorHeader(state) { state.swapPickerColors(cursor) }
        Spacer(Modifier.height(4.dp))
        // Keep one picker session for every page so the hue survives a switch while the ink is gray.
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            StudioQuickColorPage(state, index, cursor)
        }
        Spacer(Modifier.height(5.dp))
        PaintingColorTabs(index, { state.quickColorTab = it }, compact = true) { tab ->
            stringResource(
                when (tab) {
                    StudioColorTab.Wheel -> Res.string.color_tab_wheel
                    StudioColorTab.Square -> Res.string.color_tab_square
                    StudioColorTab.Palette -> Res.string.color_tab_palette
                    StudioColorTab.Sliders -> Res.string.color_tab_slider
                    StudioColorTab.Harmony -> tab.title
                },
            )
        }
    }
}

@Composable
private fun QuickColorHeader(state: StudioState, onSwap: () -> Unit) {
    val colors = RevoTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val openEditor = stringResource(Res.string.quick_open_color)
        QuickEditor(state, DockItem.COLOR, openEditor, trigger = { open ->
            Row(
                Modifier.weight(1f).semantics { contentDescription = openEditor }.clickable(onClick = open),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    stringResource(Res.string.color_window_title), Modifier.weight(1f, fill = false),
                    color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    quickColorModelLabel(state.colorModel),
                    Modifier.background(colors.panelHi, RevoTheme.corners.smoothShape(3.dp))
                        .padding(horizontal = 3.dp, vertical = 1.dp),
                    color = colors.subText, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                )
            }
        }) { StudioColorPanel(state) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PaintingQuickColorSwap(
                state.color, state.secondaryColor, stringResource(Res.string.palette_swap), onSwap = onSwap,
            )
            QuickColorSettings(state)
            val temporary = state.windows.temporaryColor != null
            if (temporary || (!state.studio && state.overlay == DockItem.QUICK_COLOR)) {
                RevoIconButton(
                    stringResource(Res.string.common_close), {
                        if (temporary) state.windows = state.windows.dismissTemporaryColor()
                        else state.showPanel(DockItem.QUICK_COLOR, false)
                    },
                    size = 22.dp, iconSize = 14.dp, tint = colors.subText,
                ) { tint, size ->
                    Icon(painterResource(Res.drawable.ic_x), null, Modifier.size(size), tint)
                }
            }
        }
    }
}

@Composable
private fun QuickColorSettings(state: StudioState) {
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            Modifier.size(24.dp).clip(CircleShape).clickable { open = true },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(Res.drawable.ic_dots_vertical), stringResource(Res.string.common_settings),
                Modifier.size(16.dp), tint = RevoTheme.colors.subText,
            )
        }
        RevoDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            RevoDropdownMenuItem(
                text = stringResource(Res.string.quick_color_follow_stylus), selected = state.quickColorFollowsStylus,
                onClick = { state.quickColorFollowsStylus = !state.quickColorFollowsStylus },
            )
            RevoDropdownMenuItem(
                text = stringResource(Res.string.quick_color_auto_hide_on_stroke),
                selected = state.quickColorAutoHideOnStroke,
                onClick = { state.quickColorAutoHideOnStroke = !state.quickColorAutoHideOnStroke },
            )
            val picker = StudioTool.Picker
            RevoDropdownMenuItem(
                text = stringResource(picker.title), enabled = !state.busy, selected = state.tool == picker,
                leadingIcon = { Icon(picker.icon, null, Modifier.size(16.dp)) },
                trailingIcon = { Text(state.color.paletteHex(), fontSize = 11.sp, color = RevoTheme.colors.subText) },
                onClick = { open = false; state.tool = picker },
            )
        }
    }
}
