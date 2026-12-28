// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.model.plugin.parseHexColor
import com.reverie.paint.model.textFontId
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource

/** Custom fonts are resolved against a local catalog. A document path never grants file access. */
data class StudioTextFont(val id: String, val displayName: String)

class StudioTextFonts(
    val list: () -> List<StudioTextFont>,
    val importFont: suspend () -> StudioTextFont?,
    val delete: suspend (String) -> Boolean,
    val preview: suspend (String) -> FontFamily?,
    val placeholder: (suspend (TypographyConfig, Float) -> StudioTextPlaceholder?)? = null,
)

val LocalStudioTextFonts = staticCompositionLocalOf<StudioTextFonts?> { null }

private enum class TextPicker { Font, Color }

@Composable
internal fun StudioTextPanel(state: StudioState) {
    val editor = state.typography
    var position by remember(state) { mutableStateOf(Offset.Zero) }
    if (!editor.active) return
    val config = editor.config
    val host = LocalStudioTextFonts.current
    val catalog = host?.list().orEmpty()
    var custom by remember(host, catalog) { mutableStateOf(catalog) }
    val presets = textFontPresets()
    val selected = textFontId(config.fontFamilyName)
    val fontName = custom.firstOrNull { it.id == selected }?.displayName
        ?: (presets.firstOrNull { it.id == selected } ?: presets.first()).displayName
    var picker by remember(config.id) { mutableStateOf<TextPicker?>(null) }
    var typing by remember(state) { mutableStateOf(false) }
    if (typing || picker != null) {
        DisposableEffect(state) {
            state.editingText = true
            onDispose { state.editingText = false }
        }
    }
    CompositionLocalProvider(LocalToolPopupVisibility provides editor.pickerVisible) {
        if (picker != null) TrackToolPopup()
        StudioToolPanel(state, { position }, { position = it }) {
            StudioTypographyPanel(
                config = config,
                fontName = fontName,
                focusTrigger = editor.focusTrigger,
                onChange = editor::change,
                onFont = { picker = TextPicker.Font },
                onColor = { picker = TextPicker.Color },
                onConfirm = { editor.finish(true) },
                onCancel = { editor.finish(false) },
                onInputFocus = { typing = it },
                fontOpen = picker == TextPicker.Font,
            )
        }
    }
    when (picker) {
        TextPicker.Font -> StudioTextFontDialog(
            presets = presets,
            custom = custom,
            selected = selected,
            host = host,
            onRefresh = { custom = it },
            onSelect = { editor.change(config.copy(fontFamilyName = it, fontPath = null)) },
            dismiss = { picker = null },
        )
        // Android's CompactColorPickerPopup opens the full tabbed picker when given a painting VM.
        TextPicker.Color -> StudioColorPicker(
            state = state,
            title = stringResource(Res.string.gradient_pick_color),
            initial = Color(parseHexColor(config.textColor) ?: 0xff000000.toInt()),
            onConfirm = {
                val color = it.copy(alpha = 1f)
                state.selectColor(color)
                editor.change(config.copy(textColor = color.paletteHex()))
            },
            onDismiss = { picker = null },
        )
        null -> Unit
    }
}

@Composable
private fun textFontPresets() = listOf(
    StudioTextFont("system:default", stringResource(Res.string.typography_font_default)),
    StudioTextFont("bundled:lxgw_wenkai", stringResource(Res.string.typography_font_lxgw_wenkai)),
    StudioTextFont("system:serif", stringResource(Res.string.typography_font_serif)),
    StudioTextFont("system:monospace", stringResource(Res.string.typography_font_monospace)),
    StudioTextFont("system:cursive", stringResource(Res.string.typography_font_cursive)),
    StudioTextFont("system:sans", stringResource(Res.string.typography_font_sans)),
)
