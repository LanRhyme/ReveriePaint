// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.ColorHarmonyMode
import com.reverie.paint.model.PaintingColorDefaults
import com.reverie.paint.model.hsvModelToRgb
import com.reverie.paint.model.rgbToHsvModel
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

internal data class Hsv(val hue: Float, val saturation: Float, val value: Float, val model: String) {
    val color get() = Color(hsvModelToRgb(hue, saturation, value, model))

    companion object {
        fun from(color: Color, fallback: Float, model: String = "hsv"): Hsv {
            val (h, s, v) = rgbToHsvModel(color.toArgb(), model)
            return Hsv(if (s == 0f) fallback else h, s, v, model)
        }
    }
}

internal val palette = listOf(
    0x152031, 0x42526B, 0x778BAA, 0xB4C3D2, 0xDCE3EC, 0xF9F2E8, 0xFFFFFF, 0x000000,
    0xC94257, 0xE67743, 0xF5BB54, 0xA1BF68, 0x49AD98, 0x548ADD, 0x7564BB, 0xC970AA,
    0xF3A3A1, 0xF7BE8F, 0xFAE7A1, 0xD2E3B8, 0xA3DCD7, 0xA0C3F4, 0xBFB6E9, 0xF3BDDB,
).map { Color(it or 0xFF000000.toInt()) }

@Composable
fun StudioColorPanel(state: StudioState, popup: Boolean = false) {
    val cursor = rememberStudioHsv(state.brushColors, state.colorModel)
    val swap = { state.swapPickerColors(cursor) }
    StudioColorEditor(state, state.brushColors, cursor) { _, page ->
        // In the rail popup the wheel and square use the same intrinsic height as on Android.
        // Short viewports still need a weighted, scrollable picker to keep the tabs reachable.
        if (popup) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(12.dp)) {
                val field = state.colorTab == StudioColorTab.Wheel || state.colorTab == StudioColorTab.Square
                ColorPanelContent(state, !field || maxHeight < 420.dp, swap, page)
            }
        } else {
            ColorPanelContent(state, embedded = true, swap, page)
        }
    }
}

@Composable
private fun ColorPanelContent(
    state: StudioState,
    embedded: Boolean,
    onSwap: () -> Unit,
    page: @Composable (Int, Boolean) -> Unit,
) {
    PaintingColorPanel(
        modifier = Modifier,
        embedded = embedded,
        selectedTab = state.colorTab.ordinal,
        header = {
            val swap = stringResource(Res.string.palette_swap)
            PaintingColorHeader(
                stringResource(state.colorTab.title), state.color, state.secondaryColor,
                Modifier.semantics { contentDescription = swap }.clickable(onClickLabel = swap, onClick = onSwap),
            )
        },
        tabs = {
            PaintingColorTabs(state.colorTab.ordinal, { state.colorTab = StudioColorTab.entries[it] })
        },
    ) { page(it, embedded) }
}

// Explicitly swapping to gray resets this panel's hue. An external picker change preserves it.
internal fun StudioState.swapPickerColors(cursor: MutableState<Hsv>) {
    cursor.value = Hsv.from(secondaryColor, 0f, colorModel)
    swapColors()
}

@Composable
internal fun rememberStudioHsv(selection: StudioColorSelection, model: String): MutableState<Hsv> {
    val cursor = remember(selection, model) { mutableStateOf(Hsv.from(selection.color, 0f, model)) }
    LaunchedEffect(selection.color) {
        if (selection.color.toArgb() != cursor.value.color.toArgb()) {
            cursor.value = Hsv.from(selection.color, cursor.value.hue, model)
        }
    }
    return cursor
}

/** Keep the same HSV cursor across page changes, including the hue of an achromatic selection. */
@Composable
internal fun StudioColorEditor(
    state: StudioState,
    selection: StudioColorSelection,
    cursor: MutableState<Hsv> = rememberStudioHsv(selection, state.colorModel),
    content: @Composable (editHex: () -> Unit, page: @Composable (Int, Boolean) -> Unit) -> Unit,
) {
    var hsv by cursor
    fun select(next: Hsv) {
        hsv = next
        selection.color = next.color
    }
    val hex = selection.color.paletteHex()
    var edit by remember(selection) { mutableStateOf(false) }
    val editHex = { edit = true }
    val start = { selection.previousColor = selection.color }
    val gradient = selection === state.brushColors && state.tool.gradient
    content(editHex) { index, embedded ->
        val tab = StudioColorTab.entries[index]
        if (tab == StudioColorTab.Wheel || tab == StudioColorTab.Square) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (gradient) GradientMode(state)
                val square = tab == StudioColorTab.Square
                val onHue = { hue: Float -> select(hsv.copy(hue = hue)) }
                val onSatVal = { s: Float, v: Float -> select(hsv.copy(saturation = s, value = v)) }
                PaintingColorFieldPage(
                    embedded, square, hsv.hue, hsv.saturation, hsv.value, state.colorModel,
                    onHue, { select(hsv.copy(saturation = it)) }, { select(hsv.copy(value = it)) }, start, {},
                    numberInput = { label, value, max, suffix, commit, dismiss ->
                        ChannelInput(state, selection, label, value, max, suffix, commit, dismiss)
                    },
                    picker = {
                        PaintingColorFieldPicker(
                            square, state.wheelShape, state.colorModel, hsv.hue, hsv.saturation, hsv.value,
                            state.appearance.colorWheelCompareEnabled, selection.previousColor,
                            onHue, onSatVal, start,
                        )
                        if (!square) {
                            PaintingWheelOptions(
                                state.wheelShape, state.colorModel,
                                onShape = {
                                    state.wheelShape = it
                                    if (it != "SQUARE") state.colorModel = "hsv"
                                },
                                onModel = { state.colorModel = it },
                            )
                        }
                    },
                    swatches = { StudioQuickSwatches(state, selection) },
                )
            }
        } else if (tab == StudioColorTab.Palette) {
            Column(Modifier.fillMaxSize()) {
                if (gradient) GradientMode(state)
                StudioPalettePage(state, selection)
            }
        } else BoxWithConstraints(Modifier.fillMaxSize()) {
            val space = maxHeight - if (gradient) 46.dp else 0.dp
            val harmony = tab == StudioColorTab.Harmony
            val sphere = harmony && selection.shadingSphere
            val swatches = harmony && space >= 342.dp
            val reserved = if (swatches) 166.dp else 76.dp
            val fieldHeight = (space - reserved).coerceIn(100.dp, 270.dp)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (gradient) GradientMode(state)
                when (tab) {
                    StudioColorTab.Harmony -> {
                        PaintingHarmonyTabs(
                            stringResource(Res.string.color_harmony_subtab_wheel),
                            stringResource(Res.string.color_harmony_subtab_sphere), sphere,
                        ) {
                            if (it && !sphere) selection.sphereBase = selection.color
                            selection.shadingSphere = it
                        }
                        if (sphere) {
                            StudioShadingSphere(
                                state, selection, Modifier.height((fieldHeight - 52.dp).coerceIn(100.dp, 200.dp)),
                            )
                        } else {
                            StudioHarmony(
                                state, selection, hsv, hex,
                                Modifier.height((fieldHeight - 88.dp).coerceAtLeast(96.dp)), start,
                            ) { select(hsv.copy(hue = it)) }
                        }
                    }
                    else -> Unit
                }
                if ((harmony && !sphere) || tab == StudioColorTab.Sliders) {
                    PaintingHsvSliders(
                        hsv.hue, hsv.saturation, hsv.value,
                        onHue = { select(hsv.copy(hue = it)) },
                        onSaturation = { select(hsv.copy(saturation = it)) },
                        onValue = { select(hsv.copy(value = it)) },
                        onStart = start, onEnd = {}, showHue = !harmony,
                        resolve = { s, v -> Color(hsvModelToRgb(hsv.hue, s, v, state.colorModel)) },
                    ) { label, value, max, suffix, commit, dismiss ->
                        ChannelInput(state, selection, label, value, max, suffix, commit, dismiss)
                    }
                    if (tab == StudioColorTab.Sliders) {
                        PaintingColorChannels(
                            selection.color.toArgb(),
                            { select(Hsv.from(Color(it), hsv.hue, state.colorModel)) }, start, {},
                            numberInput = { name, value, max, suffix, change, dismiss ->
                                ChannelInput(state, selection, name, value, max, suffix, change, dismiss)
                            },
                        ) {
                            RevoTextButton(editHex, Modifier.height(30.dp)) { Text(hex) }
                        }
                    }
                }
                if (swatches) StudioQuickSwatches(state, selection)
            }
        }
    }
    if (edit) {
        val label = stringResource(Res.string.color_hex)
        NameDialog(state, label, hex, { edit = false }, { it.removePrefix("#").matches(Regex("[a-fA-F0-9]{6}")) }) {
            selection.selectColor(paletteColor(it))
            edit = false
        }
    }
}

@Composable
private fun GradientMode(state: StudioState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (state.gradient.stops.isEmpty()) {
            RevoSegmentedBar(
                listOf(
                    stringResource(Res.string.gradient_dynamic_fg_trans),
                    stringResource(Res.string.gradient_dynamic_fg_bg),
                ),
                if (state.fadeToTransparent) 0 else 1, { state.fadeToTransparent = it == 0 },
                Modifier.weight(1f),
            )
        } else {
            Text(stringResource(Res.string.gradient_custom_presets), Modifier.weight(1f), fontSize = 12.sp)
        }
        ActionIcon(Icons.Rounded.Tune, stringResource(Res.string.gradients_title), !state.busy) {
            state.editingGradient = true
        }
    }
}

@Composable
private fun StudioQuickSwatches(state: StudioState, selection: StudioColorSelection) {
    val library = state.palettes
    val canAdd = library.current != null && library.colors.size < StudioPalettes.MAX_COLORS
    PaintingQuickSwatches(
        recentLabel = stringResource(Res.string.style_recent),
        paletteLabel = library.current?.name ?: stringResource(Res.string.palettes_default),
        clearLabel = stringResource(Res.string.style_clear),
        saveLabel = stringResource(Res.string.style_add_color),
        recent = remember(library.recent, library.showDefaultRecent) { library.quickRecent },
        colors = library.current?.colors ?: PaintingColorDefaults.basic,
        selected = selection.color.paletteHex(), resolve = ::paletteColor,
        onSelect = { selection.selectColor(paletteColor(it)) }, onClear = library::clearRecent,
        onAdd = if (canAdd) ({ library.add(selection.color) }) else null,
    )
}

@Composable
internal fun ChannelInput(
    state: StudioState, selection: StudioColorSelection,
    label: String, value: Float, max: Float, suffix: String,
    commit: (Float) -> Unit, dismiss: () -> Unit,
) {
    val title = when (label) {
        "H" -> stringResource(Res.string.style_hue)
        "S" -> stringResource(Res.string.style_saturation)
        "V" -> stringResource(Res.string.style_value)
        else -> label
    }
    NameDialog(
        state, "$title (0–${max.toInt()}$suffix)", value.roundToInt().toString(), dismiss,
        valid = { it.toFloatOrNull()?.let { v -> v in 0f..max } == true },
    ) {
        selection.previousColor = selection.color
        commit(it.toFloat())
        dismiss()
    }
}

@Composable
private fun StudioHarmony(
    state: StudioState, selection: StudioColorSelection, hsv: Hsv, hex: String,
    wheel: Modifier, start: () -> Unit, changeHue: (Float) -> Unit,
) {
    LaunchedEffect(Unit) {
        if (selection.harmonyHue < 0f) selection.harmonyHue = hsv.hue
    }
    val base = selection.harmonyHue.takeIf { it >= 0f } ?: hsv.hue
    val hues = state.harmonyMode.getHarmoniousHues(base)
    val chord = hues.map { hsv.copy(hue = it).color.paletteHex() }
    PaintingHarmonyWheel(
        state.harmonyMode, hues, chord, hex, wheel,
        label = {
            stringResource(
                when (it) {
                    ColorHarmonyMode.COMPLEMENTARY -> Res.string.color_harmony_complementary
                    ColorHarmonyMode.SPLIT_COMPLEMENTARY -> Res.string.color_harmony_split
                    ColorHarmonyMode.ANALOGOUS -> Res.string.color_harmony_analogous
                    ColorHarmonyMode.TRIADIC -> Res.string.color_harmony_triadic
                    ColorHarmonyMode.TETRADIC -> Res.string.color_harmony_tetradic
                },
            )
        },
        onMode = { state.harmonyMode = it }, onHue = { selection.harmonyHue = it; changeHue(it) },
        onSelect = { selection.selectColor(paletteColor(it)) },
        onStart = start, onEnd = {},
    ) {
        SaveStudioColors(state, chord)
    }
}

@Composable
private fun SaveStudioColors(state: StudioState, colors: List<String>, sphere: Boolean = false) {
    val library = state.palettes
    val editable = library.current != null
    val title = stringResource(Res.string.harmony_save)
    val paletteName = stringResource(
        if (sphere) Res.string.color_harmony_subtab_sphere else Res.string.color_harmony_subtab_wheel,
    )
    val available = if (editable) library.colors.size + colors.size <= StudioPalettes.MAX_COLORS
        else library.users.size < StudioPalettes.MAX_PALETTES
    PaintingSaveColors(title, iconOnly = sphere, enabled = available && !state.busy) {
        if (editable) library.addChord(colors) else library.create(paletteName, colors)
    }
}

@Composable
private fun StudioShadingSphere(state: StudioState, selection: StudioColorSelection, sphere: Modifier) {
    val base = selection.sphereBase ?: selection.color
    PaintingShadingSphere(
        baseHex = base.paletteHex(), updateBase = { selection.sphereBase = selection.color },
        onColorSelected = { selection.color = paletteColor(it) },
        onInteractionStart = {
            if (selection.sphereBase == null) selection.sphereBase = base
            selection.previousColor = selection.color
        },
        onInteractionEnd = {}, sphere = sphere,
        label = {
            stringResource(when (it) {
                LightingPin.Shadow -> Res.string.color_sphere_edit_shadow
                LightingPin.Light -> Res.string.color_sphere_edit_light
                LightingPin.Base -> Res.string.color_sphere_base
            })
        },
        save = { SaveStudioColors(state, it, sphere = true) },
    ) { label, hex, dismiss, change, reset ->
        var hsv by remember(hex) { mutableStateOf(Hsv.from(paletteColor(hex), 0f)) }
        RevoDialogSurface(dismiss) {
            Column(
                Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(label, color = RevoTheme.colors.text)
                Box(Modifier.fillMaxWidth().height(210.dp)) {
                    PaintingColorWheel(
                        hsv.hue, hsv.saturation, hsv.value, { hsv = hsv.copy(hue = it) },
                        { s, v -> hsv = hsv.copy(saturation = s, value = v) }, {},
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    RevoTextButton(reset) { Text(stringResource(Res.string.color_sphere_auto)) }
                    RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
                    RevoButton({ change(hsv.color.paletteHex()) }) { Text(stringResource(Res.string.confirm)) }
                }
            }
        }
    }
}
