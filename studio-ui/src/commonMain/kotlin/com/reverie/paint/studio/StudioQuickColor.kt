// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.launch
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
    val index = state.quickColorTab.coerceIn(0, 3)
    Column(
        Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, top = 5.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        QuickColorHeader(state)
        Spacer(Modifier.height(4.dp))
        // Keep one picker session for every page so the hue survives a switch while the ink is gray.
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            StudioQuickColorPage(state, index)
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
private fun QuickColorHeader(state: StudioState) {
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
            QuickColorSwap(state.color, state.previousColor) { state.selectColor(state.previousColor) }
            QuickColorSettings(state)
            if (state.windows.temporaryColor != null) {
                RevoIconButton(
                    stringResource(Res.string.common_close), { state.windows = state.windows.dismissTemporaryColor() },
                    size = 22.dp, tint = colors.subText,
                ) { tint, _ ->
                    Text("✕", color = tint, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun QuickColorSwap(current: Color, previous: Color, swap: () -> Unit) {
    val motion = RevoTheme.motion
    val source = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    val label = stringResource(Res.string.palette_swap)
    var target by remember { mutableFloatStateOf(0f) }
    val angle by animateFloatAsState(
        target, motion.springSpec(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow),
        label = "swapColorRotation",
    )
    val pulse = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(
        Modifier.size(32.dp, 22.dp).pressScale(source).semantics { contentDescription = label }
            .clickable(interactionSource = source, indication = null) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                target += 180f
                if (motion != RevoMotion.Off) {
                    scope.launch {
                        pulse.snapTo(1f)
                        pulse.animateTo(0f, motion.exitTween(260))
                    }
                }
                swap()
            },
        contentAlignment = Alignment.Center,
    ) {
        val p = pulse.value
        if (p > .001f) {
            Box(
                Modifier.matchParentSize().graphicsLayer {
                    scaleX = 1f + .45f * (1f - p)
                    scaleY = scaleX
                    alpha = p * .7f
                }.background(current.copy(alpha = .45f * p), RevoTheme.corners.smoothShape(6.dp)),
            )
        }
        val shape = RevoTheme.corners.smoothShape(3.5.dp)
        val swatch = Modifier.size(16.dp).clip(shape).border(.5.dp, RevoTheme.colors.hairline, shape)
        Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = angle }) {
            Box(swatch.align(Alignment.BottomEnd).background(previous))
            Box(swatch.align(Alignment.TopStart).background(current))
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
