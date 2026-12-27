// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.ThemeStyle
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.accentPresets
import com.reverie.paint.studio.Hsv
import com.reverie.paint.studio.PaintingColorWheel
import com.reverie.paint.studio.paletteColor
import com.reverie.paint.studio.paletteHex
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun ThemePreferences(
    mode: String,
    contrast: String,
    palette: String,
    accent: String,
    customAccent: Boolean,
    canvas: String?,
    onMode: (String) -> Unit,
    onContrast: (String) -> Unit,
    onPalette: (String) -> Unit,
    onAccent: (String, Boolean) -> Unit,
    onCanvas: (String?) -> Unit,
    wallpaperEnabled: Boolean = false,
    onWallpaper: ((Boolean) -> Unit)? = null,
    accentPreview: (String) -> Color = ::paletteColor,
    picker: @Composable (String, String, Rect?, (String) -> Unit, () -> Unit) -> Unit =
        { title, hex, _, change, dismiss -> CustomThemeColor(title, hex, change, dismiss) },
) {
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val modeTitle = stringResource(Res.string.theme_color_mode_title)
    val contrastTitle = stringResource(Res.string.theme_contrast_title)
    val styleTitle = stringResource(Res.string.theme_style_title)
    val monet = stringResource(Res.string.theme_monet_title)
    val wallpaper = wallpaperEnabled && RevoTheme.supportsWallpaper
    SettingsSection(stringResource(Res.string.theme_category_color_appearance))
    RevoSettingGroup {
        settingsRow(modeTitle, highlight == modeTitle) { title ->
            AppearanceModeSetting(title, mode, onChange = onMode)
        }
        settingsRow(contrastTitle, highlight == contrastTitle) { title ->
            val levels = listOf("SOFT", "STANDARD", "HIGH")
            RevoSettingSegment(
                title = title,
                icon = { Icon(painterResource(Res.drawable.ic_contrast), null) },
                summary = stringResource(Res.string.theme_contrast_summary),
                options = listOf(
                    stringResource(Res.string.theme_contrast_soft),
                    stringResource(Res.string.theme_contrast_standard),
                    stringResource(Res.string.theme_contrast_high),
                ),
                selectedIndex = levels.indexOf(contrast).takeIf { it >= 0 } ?: 1,
                onSelect = { onContrast(levels[it]) },
            )
        }
        settingsRow(styleTitle, highlight == styleTitle) { title ->
            val styles = listOf(
                ThemeStyle.MORANDI_TINTED, ThemeStyle.NEUTRAL_STUDIO, ThemeStyle.WARM_EARTHY, ThemeStyle.VIBRANT_GLOW,
            )
            val description = when (palette) {
                ThemeStyle.MORANDI_TINTED -> Res.string.theme_style_morandi_tinted_desc
                ThemeStyle.NEUTRAL_STUDIO -> Res.string.theme_style_neutral_studio_desc
                ThemeStyle.WARM_EARTHY -> Res.string.theme_style_warm_earthy_desc
                ThemeStyle.VIBRANT_GLOW -> Res.string.theme_style_vibrant_glow_desc
                else -> Res.string.theme_style_summary
            }
            RevoSettingSegment(
                title = title, icon = { Icon(Icons.Rounded.Palette, null) },
                summary = stringResource(description),
                options = listOf(
                    stringResource(Res.string.theme_style_morandi_tinted),
                    stringResource(Res.string.theme_style_neutral_studio),
                    stringResource(Res.string.theme_style_warm_earthy),
                    stringResource(Res.string.theme_style_vibrant_glow),
                ),
                selectedIndex = styles.indexOf(palette).coerceAtLeast(0),
                onSelect = { onPalette(styles[it]) },
            )
        }
        if (onWallpaper != null) {
            settingsRow(monet, highlight == monet) { title ->
                val supported = RevoTheme.supportsWallpaper
                RevoSettingSwitch(
                    title = title, icon = { Icon(Icons.Rounded.ColorLens, null) },
                    summary = stringResource(
                        if (supported) Res.string.theme_monet_summary else Res.string.theme_monet_unsupported,
                    ),
                    checked = wallpaper, enabled = supported, onCheckedChange = onWallpaper,
                )
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    val accentTitle = stringResource(Res.string.theme_accent_palette)
    RevoSettingGroup {
        settingsRow(accentTitle, highlight == accentTitle) { title ->
            RevoSettingItem(
                title = if (wallpaper) stringResource(Res.string.theme_accent_palette_monet) else title,
                summary = stringResource(
                    if (wallpaper) Res.string.theme_monet_override_hint else Res.string.theme_accent_desc,
                ),
                icon = { Icon(Icons.Rounded.Palette, null) },
                below = {
                    ThemeSwatches(
                        accentPresets, accent.takeUnless { wallpaper }, accent,
                        stringResource(Res.string.color_custom), !wallpaper && customAccent,
                        accentPreview, onAccent, picker,
                    )
                },
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    val background = stringResource(Res.string.theme_canvas_bg_title)
    RevoSettingGroup {
        settingsRow(background, highlight == background) { title ->
            RevoSettingItem(
                title = title, summary = stringResource(Res.string.theme_canvas_bg_desc),
                icon = { Icon(Icons.Rounded.Wallpaper, null) },
                below = {
                    ThemeSwatches(
                        canvasSwatches, canvas, canvas ?: "#2F3136",
                        stringResource(Res.string.theme_custom_canvas_bg),
                        canvas != null && canvasSwatches.none { it.equals(canvas, ignoreCase = true) },
                        ::paletteColor, { value, _ -> onCanvas(value) }, picker,
                    ) {
                        RevoChip(
                            text = stringResource(Res.string.theme_canvas_bg_follow),
                            selected = canvas == null, onClick = { onCanvas(null) },
                        )
                    }
                },
            )
        }
    }
}

private val canvasSwatches = listOf(
    "#121316", "#1E2024", "#2F3136", "#35383F", "#4E5159", "#7A7E85",
    "#B0B5BD", "#D8DCE2", "#F0F2F5", "#000000", "#FFFFFF",
)

@Composable
private fun ThemeSwatches(
    presets: List<String>,
    selected: String?,
    initialHex: String,
    customTitle: String,
    customSelected: Boolean,
    preview: (String) -> Color,
    change: (String, Boolean) -> Unit,
    picker: @Composable (String, String, Rect?, (String) -> Unit, () -> Unit) -> Unit,
    leading: (@Composable () -> Unit)? = null,
) {
    var showPicker by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf<Rect?>(null) }
    ThemeSwatchStrip(
        presets = presets,
        selected = selected.takeUnless { customSelected },
        onSelect = { change(it, false) },
        colorFor = preview,
        leading = leading,
        trailing = {
            val color = if (customSelected) {
                initialHex.rgbOrNull() ?: RevoTheme.colors.panelHi
            } else RevoTheme.colors.accent
            RevoSettingColorSwatch(
                color = color, description = customTitle,
                onClick = { showPicker = true },
                modifier = Modifier.onGloballyPositioned { anchor = it.boundsInRoot() },
                selected = customSelected, custom = true,
            )
        },
    )
    if (showPicker) {
        picker(customTitle, initialHex, anchor, { change(it, true); showPicker = false }, { showPicker = false })
    }
}

private fun String.rgbOrNull(): Color? {
    val raw = removePrefix("#")
    return if (raw.length == 6 && raw.all { it.digitToIntOrNull(16) != null }) paletteColor(raw) else null
}

@Composable
private fun CustomThemeColor(title: String, initial: String, confirm: (String) -> Unit, dismiss: () -> Unit) {
    var value by remember { mutableStateOf(Hsv.from(initial.rgbOrNull() ?: Color.White, 0f)) }
    var hex by remember { mutableStateOf(value.color.paletteHex()) }
    fun change(next: Hsv) {
        value = next
        hex = value.color.paletteHex()
    }
    RevoDialogSurface(dismiss, maxWidth = 340.dp) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, color = RevoTheme.colors.text)
            Box(Modifier.size(220.dp)) {
                PaintingColorWheel(
                    value.hue, value.saturation, value.value,
                    onHue = { change(value.copy(hue = it)) },
                    onSatVal = { s, v -> change(value.copy(saturation = s, value = v)) },
                    onInteractionStart = {},
                )
            }
            RevoTextInput(
                hex,
                {
                    hex = it.take(7)
                    hex.rgbOrNull()?.let { rgb -> value = Hsv.from(rgb, value.hue) }
                },
                stringResource(Res.string.color_hex),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
                RevoButton(
                    { hex.rgbOrNull()?.let { confirm(it.paletteHex()) } },
                    enabled = hex.rgbOrNull() != null,
                ) { Text(stringResource(Res.string.common_confirm)) }
            }
        }
    }
}

@Composable
fun AnimationSpeedSetting(title: String, speed: UiAnimationSpeed, change: (UiAnimationSpeed) -> Unit) {
    RevoSettingSegment(
        title = title, icon = { Icon(Icons.Rounded.Speed, null) },
        summary = stringResource(Res.string.settings_anim_speed_desc),
        options = listOf(
            stringResource(Res.string.settings_anim_speed_normal),
            stringResource(Res.string.settings_anim_speed_fast),
            stringResource(Res.string.settings_anim_speed_off),
        ),
        selectedIndex = speed.ordinal, onSelect = { change(UiAnimationSpeed.entries[it]) },
    )
}
