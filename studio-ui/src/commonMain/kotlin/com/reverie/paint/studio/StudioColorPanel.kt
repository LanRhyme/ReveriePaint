// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

internal data class Hsv(val hue: Float, val saturation: Float, val value: Float) {
    val color get() = Color.hsv(hue, saturation, value)

    companion object {
        fun from(color: Color, fallback: Float): Hsv {
            val r = color.red
            val g = color.green
            val b = color.blue
            val max = maxOf(r, g, b)
            val delta = max - minOf(r, g, b)
            if (delta == 0f) return Hsv(fallback, 0f, max)
            val h = when (max) {
                r -> (g - b) / delta
                g -> (b - r) / delta + 2f
                else -> (r - g) / delta + 4f
            }
            return Hsv((h * 60f + 360f) % 360f, delta / max, max)
        }
    }
}

internal val palette = listOf(
    0x152031, 0x42526B, 0x778BAA, 0xB4C3D2, 0xDCE3EC, 0xF9F2E8, 0xFFFFFF, 0x000000,
    0xC94257, 0xE67743, 0xF5BB54, 0xA1BF68, 0x49AD98, 0x548ADD, 0x7564BB, 0xC970AA,
    0xF3A3A1, 0xF7BE8F, 0xFAE7A1, 0xD2E3B8, 0xA3DCD7, 0xA0C3F4, 0xBFB6E9, 0xF3BDDB,
).map { Color(it or 0xFF000000.toInt()) }

@Composable
fun StudioColorPanel(state: StudioState) {
    var hsv by remember { mutableStateOf(Hsv.from(state.color, 0f)) }
    LaunchedEffect(state.color) {
        if (state.color.toArgb() != hsv.color.toArgb()) hsv = Hsv.from(state.color, hsv.hue)
    }
    fun select(next: Hsv) {
        hsv = next
        state.color = next.color
    }
    val hex = state.color.paletteHex()
    var edit by remember { mutableStateOf(false) }
    if (edit) {
        val label = stringResource(Res.string.color_hex)
        NameDialog(state, label, hex, { edit = false }, { it.removePrefix("#").matches(Regex("[a-fA-F0-9]{6}")) }) {
            state.selectColor(Color(it.removePrefix("#").toInt(16) or 0xFF000000.toInt()))
            edit = false
        }
    }
    val tabs = StudioColorTab.entries
    PaintingColorPanel(
        modifier = Modifier.fillMaxSize().padding(8.dp),
        embedded = true,
        header = {
            val swap = stringResource(Res.string.palette_swap)
            PaintingColorHeader(
                stringResource(state.colorTab.title), state.color, state.previousColor,
                Modifier.clickable(onClickLabel = swap) { state.selectColor(state.previousColor) },
            ) {
                RevoTextButton(onClick = { edit = true }, modifier = Modifier.height(30.dp)) {
                    Text(hex, fontSize = 12.sp)
                }
                Spacer(Modifier.width(6.dp))
            }
        },
        tabs = {
            PaintingColorTabs(state.colorTab.ordinal, { state.colorTab = tabs[it] })
        },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val space = maxHeight - if (state.tool.gradient) 46.dp else 0.dp
            val field = state.colorTab == StudioColorTab.Wheel || state.colorTab == StudioColorTab.Square
            val swatches = field && space >= 310.dp
            val reserved = if (swatches) 166.dp else 76.dp
            val fieldHeight = (space - reserved).coerceIn(100.dp, 270.dp)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.tool.gradient) GradientMode(state)
                when (state.colorTab) {
                    StudioColorTab.Square -> Box(Modifier.fillMaxWidth().height(fieldHeight)) {
                        PaintingColorSquare(
                            hsv.hue, hsv.saturation, hsv.value,
                            onSatVal = { s, v -> select(hsv.copy(saturation = s, value = v)) },
                            onInteractionStart = { state.previousColor = state.color },
                        )
                    }
                    StudioColorTab.Wheel, StudioColorTab.Harmony -> {
                        val harmony = state.colorTab == StudioColorTab.Harmony
                        Box(Modifier.fillMaxWidth().height(if (harmony) fieldHeight * .85f else fieldHeight)) {
                            PaintingColorWheel(
                                hsv.hue, hsv.saturation, hsv.value,
                                onHue = { select(hsv.copy(hue = it)) },
                                onSatVal = { s, v -> select(hsv.copy(saturation = s, value = v)) },
                                onInteractionStart = { state.previousColor = state.color },
                            )
                        }
                        if (harmony) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (angle in listOf(-30f, 30f, 120f, 180f, 240f)) {
                                val sample = hsv.copy(hue = (hsv.hue + angle + 360f) % 360f).color
                                RevoColorDot(sample, sample.paletteHex(), { state.selectColor(sample) }, size = 30.dp)
                            }
                        }
                    }
                    StudioColorTab.Palette -> StudioPaletteSwatches(state)
                    StudioColorTab.Sliders -> Unit
                }
                if (field || state.colorTab == StudioColorTab.Sliders) {
                    PaintingHsvSliders(
                        hsv.hue, hsv.saturation, hsv.value,
                        onHue = { select(hsv.copy(hue = it)) },
                        onSaturation = { select(hsv.copy(saturation = it)) },
                        onValue = { select(hsv.copy(value = it)) },
                        onStart = { state.previousColor = state.color }, onEnd = {},
                        resolve = { s, v -> Color.hsv(hsv.hue, s, v) },
                    ) { label, value, max, suffix, commit, dismiss ->
                        val name = when (label) {
                            "H" -> Res.string.style_hue
                            "S" -> Res.string.style_saturation
                            else -> Res.string.style_value
                        }
                        NameDialog(
                            state, stringResource(name) + " (0–" + max.toInt() + suffix + ")",
                            value.roundToInt().toString(), dismiss,
                            valid = { it.toFloatOrNull()?.let { v -> v in 0f..max } == true },
                        ) {
                            state.previousColor = state.color
                            commit(it.toFloat())
                            dismiss()
                        }
                    }
                    if (swatches) {
                        StudioQuickSwatches(state, hex)
                    }
                }
            }
        }
    }
}

@Composable
private fun GradientMode(state: StudioState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (state.gradient.stops.isEmpty()) {
            RevoSegmentedBar(
                listOf(
                    stringResource(Res.string.gradient_to_color),
                    stringResource(Res.string.gradient_to_alpha),
                ),
                if (state.fadeToTransparent) 1 else 0, { state.fadeToTransparent = it == 1 },
                Modifier.weight(1f),
            )
        } else {
            Text(stringResource(Res.string.gradients_custom), Modifier.weight(1f), fontSize = 12.sp)
        }
        ActionIcon(Icons.Rounded.Tune, stringResource(Res.string.gradients_title), !state.busy) {
            state.editingGradient = true
        }
    }
}

@Composable
private fun StudioQuickSwatches(state: StudioState, hex: String) {
    val library = state.palettes
    val canAdd = library.current != null && library.colors.size < StudioPalettes.MAX_COLORS
    fun resolve(value: String) = Color(value.removePrefix("#").toInt(16) or 0xFF000000.toInt())
    PaintingQuickSwatches(
        recentLabel = stringResource(Res.string.style_recent),
        paletteLabel = library.current?.name ?: stringResource(Res.string.palettes_default),
        clearLabel = stringResource(Res.string.style_clear),
        saveLabel = stringResource(Res.string.style_add_color),
        recent = library.recent, colors = library.colors, selected = hex, resolve = ::resolve,
        onSelect = { state.selectColor(resolve(it)) }, onClear = library::clearRecent,
        onAdd = if (canAdd) ({ library.add(state.color) }) else null,
        startWithPalette = library.recent.isEmpty(),
    )
}
