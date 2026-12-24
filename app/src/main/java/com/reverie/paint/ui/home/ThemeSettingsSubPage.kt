/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Brightness4
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.HomeShaderPreset
import com.reverie.paint.model.ThemeStyle
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.painting.panels.CompactColorPickerPopup
import com.reverie.paint.ui.painting.panels.labelRes
import com.reverie.paint.ui.painting.panels.parseColorHexOrDefault
import com.reverie.paint.ui.theme.PresetAccentSwatches
import com.reverie.paint.ui.theme.monetPrimary
import com.reverie.paint.ui.theme.parseColor
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.reverienook.revo.ui.RevoButton
import top.reverienook.revo.ui.RevoChip
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoSettingColorSwatch
import top.reverienook.revo.ui.RevoSettingGroup
import top.reverienook.revo.ui.RevoSettingItem
import top.reverienook.revo.ui.RevoSettingSlider
import top.reverienook.revo.ui.RevoSettingSwitch
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun ThemeSettingsSubPage(
    vm: PaintViewModel,
    showBackButton: Boolean = true,
    compact: Boolean = false,
    onBack: () -> Unit,
) {
    PaintSettingsPage(
        title = R.string.theme_settings_title,
        subtitle = R.string.theme_settings_subtitle,
        showBackButton = showBackButton,
        compact = compact,
        onBack = onBack,
    ) {
        SettingCategoryTitle(stringResource(R.string.theme_category_color_appearance))
        AppearanceSettings(vm)
        Spacer(Modifier.height(8.dp))
        ThemeColorSettings(vm)
        Spacer(Modifier.height(8.dp))
        SettingCategoryTitle(stringResource(R.string.theme_home_bg_category))
        HomeBackgroundSettings(vm)
        Spacer(Modifier.height(8.dp))
        SettingCategoryTitle(stringResource(R.string.theme_category_effects))
        EffectSettings(vm)
    }
}

@Composable
private fun AppearanceSettings(vm: PaintViewModel) {
    val mode = stringResource(R.string.theme_color_mode_title)
    val contrast = stringResource(R.string.theme_contrast_title)
    val style = stringResource(R.string.theme_style_title)
    val monet = stringResource(R.string.theme_monet_title)
    RevoSettingGroup {
        searchItem(mode) { title ->
            PaintSettingSegment(
                title = title,
                icon = Icons.Rounded.Brightness4,
                summary = stringResource(R.string.theme_color_mode_summary),
                options = listOf(
                    "DARK" to stringResource(R.string.theme_mode_dark),
                    "LIGHT" to stringResource(R.string.theme_mode_light),
                    "SYSTEM" to stringResource(R.string.theme_mode_system),
                ),
                selected = vm.themeMode,
                onSelect = vm::updateThemeMode,
            )
        }
        searchItem(contrast) { title ->
            PaintSettingSegment(
                title = title,
                icon = R.drawable.ic_contrast,
                summary = stringResource(R.string.theme_contrast_summary),
                options = listOf(
                    "SOFT" to stringResource(R.string.theme_contrast_soft),
                    "STANDARD" to stringResource(R.string.theme_contrast_standard),
                    "HIGH" to stringResource(R.string.theme_contrast_high),
                ),
                selected = vm.themeContrast,
                onSelect = vm::updateThemeContrast,
            )
        }
        searchItem(style) { title ->
            val description = when (vm.themeStyle) {
                ThemeStyle.MORANDI_TINTED -> R.string.theme_style_morandi_tinted_desc
                ThemeStyle.NEUTRAL_STUDIO -> R.string.theme_style_neutral_studio_desc
                ThemeStyle.WARM_EARTHY -> R.string.theme_style_warm_earthy_desc
                ThemeStyle.VIBRANT_GLOW -> R.string.theme_style_vibrant_glow_desc
                else -> R.string.theme_style_summary
            }
            PaintSettingSegment(
                title = title,
                icon = Icons.Rounded.Palette,
                summary = stringResource(description),
                options = listOf(
                    ThemeStyle.MORANDI_TINTED to stringResource(R.string.theme_style_morandi_tinted),
                    ThemeStyle.NEUTRAL_STUDIO to stringResource(R.string.theme_style_neutral_studio),
                    ThemeStyle.WARM_EARTHY to stringResource(R.string.theme_style_warm_earthy),
                    ThemeStyle.VIBRANT_GLOW to stringResource(R.string.theme_style_vibrant_glow),
                ),
                selected = vm.themeStyle,
                onSelect = vm::updateThemeStyle,
            )
        }
        searchItem(monet) { title ->
            val supported = RevoTheme.supportsWallpaper
            RevoSettingSwitch(
                title = title,
                icon = { Icon(Icons.Rounded.ColorLens, null) },
                summary = stringResource(
                    if (supported) R.string.theme_monet_summary else R.string.theme_monet_unsupported,
                ),
                checked = vm.monetEnabled && supported,
                enabled = supported,
                onCheckedChange = vm::updateMonetEnabled,
            )
        }
    }
}

private val CanvasSwatches = listOf(
    "#121316", "#1E2024", "#2F3136", "#35383F", "#4E5159", "#7A7E85",
    "#B0B5BD", "#D8DCE2", "#F0F2F5", "#000000", "#FFFFFF",
)

@Composable
private fun ThemeColorSettings(vm: PaintViewModel) {
    val wallpaper = vm.monetEnabled && RevoTheme.supportsWallpaper
    PaintSettingCard(R.string.theme_accent_palette, first = true, last = true) { title ->
        RevoSettingItem(
            title = if (wallpaper) stringResource(R.string.theme_accent_palette_monet) else title,
            summary = stringResource(if (wallpaper) R.string.theme_monet_override_hint else R.string.theme_accent_desc),
            icon = { Icon(Icons.Rounded.Palette, null) },
            below = {
                ThemeSwatches(
                    vm = vm,
                    presets = PresetAccentSwatches,
                    selected = vm.accentColorHex.takeUnless { wallpaper },
                    initialHex = vm.accentColorHex,
                    customTitle = stringResource(R.string.color_custom),
                    customSelected = !wallpaper && vm.customAccent,
                    onSelect = { vm.updateAccentColor(it, custom = false) },
                    onCustomSelect = { vm.updateAccentColor(it, custom = true) },
                )
            },
        )
    }
    Spacer(Modifier.height(8.dp))
    PaintSettingCard(R.string.theme_canvas_bg_title, first = true, last = true) { title ->
        RevoSettingItem(
            title = title,
            summary = stringResource(R.string.theme_canvas_bg_desc),
            icon = { Icon(Icons.Rounded.Wallpaper, null) },
            below = {
                val canvas = vm.canvasBgColorHex.takeUnless { it == "DEFAULT" || it.isBlank() }
                ThemeSwatches(
                    vm = vm,
                    presets = CanvasSwatches,
                    selected = canvas,
                    initialHex = canvas ?: "#2F3136",
                    customTitle = stringResource(R.string.theme_custom_canvas_bg),
                    canvas = true,
                    onSelect = vm::updateCanvasBgColor,
                )
            },
        )
    }
}

@Composable
private fun ThemeSwatches(
    vm: PaintViewModel,
    presets: List<String>,
    selected: String?,
    initialHex: String,
    customTitle: String,
    canvas: Boolean = false,
    customSelected: Boolean = selected != null && presets.none { it.equals(selected, ignoreCase = true) },
    onSelect: (String) -> Unit,
    onCustomSelect: (String) -> Unit = onSelect,
) {
    var showPicker by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf<Rect?>(null) }
    val colors = RevoTheme.colors
    val dark = RevoTheme.current.dark
    Spacer(Modifier.height(4.dp))
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().selectableGroup(),
    ) {
        if (canvas) {
            item {
                RevoChip(
                    text = stringResource(R.string.theme_canvas_bg_follow),
                    selected = selected == null,
                    onClick = { onSelect("DEFAULT") },
                )
            }
        }
        items(presets, key = { it }) { hex ->
            val color = remember(hex, canvas, dark) {
                if (canvas) parseColor(hex) else monetPrimary(parseColor(hex), dark)
            }
            RevoSettingColorSwatch(
                color = color,
                description = hex,
                onClick = { onSelect(hex) },
                selected = !customSelected && hex.equals(selected, ignoreCase = true),
            )
        }
        item {
            val color = if (customSelected) parseColorHexOrDefault(initialHex, colors.panelHi) else colors.accent
            RevoSettingColorSwatch(
                color = color,
                description = customTitle,
                onClick = { showPicker = true },
                modifier = Modifier.onGloballyPositioned { anchor = it.boundsInRoot() },
                selected = customSelected,
                custom = true,
            )
        }
    }
    if (showPicker) {
        CompactColorPickerPopup(
            title = customTitle,
            initialHex = initialHex,
            anchorBounds = anchor,
            onColorConfirmed = {
                onCustomSelect(it)
                showPicker = false
            },
            onDismiss = { showPicker = false },
            vm = vm,
        )
    }
}

@Composable
private fun HomeBackgroundSettings(vm: PaintViewModel) {
    val enabled = vm.homeCustomBgEnabled
    val file = remember(vm, enabled, vm.homeCustomBgVersion) { if (enabled) vm.getHomeCustomBgFile() else null }
    val motion = RevoTheme.motion
    SettingGroup {
        PaintSettingCard(R.string.theme_home_bg_title, first = true, last = file == null) { title ->
            RevoSettingItem(
                title = title,
                summary = stringResource(R.string.theme_home_bg_desc),
                icon = { Icon(Icons.Rounded.Wallpaper, null) },
                below = {
                    BackgroundPreview(vm, file)
                    Spacer(Modifier.height(12.dp))
                    BackgroundActions(vm, hasImage = file != null)
                },
            )
        }
        AnimatedVisibility(visible = file != null, enter = motion.expandEnter(), exit = motion.collapseExit()) {
            BackgroundAdjustments(vm)
        }
    }
}

@Composable
private fun BackgroundPreview(vm: PaintViewModel, file: File?) {
    // 更换背景时路径相同，只有版本变化才需要重新解码，拖动滑块时复用预览
    val bitmap by produceState<ImageBitmap?>(null, file, vm.homeCustomBgVersion) {
        value = file?.let {
            withContext(Dispatchers.IO) { ImageImportHelper.decodeFileSafely(it, maxDimension = 1280)?.asImageBitmap() }
        }
    }
    val colors = RevoTheme.colors
    Box(
        Modifier.fillMaxWidth().height(130.dp)
            .clip(RoundedCornerShape(RevoTheme.corners.md))
            .background(colors.panelHi),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (file == null || image == null) {
            Text(stringResource(R.string.theme_home_bg_empty), color = colors.subText, fontSize = 12.sp)
        } else {
            val blur = vm.homeCustomBgBlurDp
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = if (vm.homeCustomBgScaleMode == "FIT") ContentScale.Fit else ContentScale.Crop,
                alpha = vm.homeCustomBgOpacity,
                modifier = Modifier.fillMaxSize().then(if (blur > 0f) Modifier.blur(blur.dp) else Modifier),
            )
            if (vm.homeCustomBgMaskAlpha > 0f) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = vm.homeCustomBgMaskAlpha)))
            }
        }
    }
}

@Composable
private fun BackgroundActions(vm: PaintViewModel, hasImage: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = vm.importHomeBackground(uri, context)
                val message = if (ok) R.string.theme_home_bg_import_success else R.string.theme_home_bg_import_failed
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val motion = RevoTheme.motion
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RevoButton(onClick = { picker.launch("image/*") }, modifier = Modifier.weight(1f)) {
            Text(stringResource(if (hasImage) R.string.theme_home_bg_change else R.string.theme_home_bg_import))
        }
        AnimatedVisibility(
            visible = hasImage,
            enter = if (motion == RevoMotion.Off) EnterTransition.None else {
                fadeIn(motion.exitTween(180)) + expandHorizontally(motion.enterSpring())
            },
            exit = if (motion == RevoMotion.Off) ExitTransition.None else {
                fadeOut(motion.exitTween(140)) + shrinkHorizontally(motion.exitTween(160))
            },
        ) {
            RevoButton(
                onClick = {
                    vm.clearHomeBackground()
                    Toast.makeText(context, R.string.theme_home_bg_cleared, Toast.LENGTH_SHORT).show()
                },
                primary = false,
            ) { Text(stringResource(R.string.theme_home_bg_clear)) }
        }
    }
}

@Composable
private fun BackgroundAdjustments(vm: PaintViewModel) {
    SettingGroup {
        PaintSettingCard(R.string.theme_home_bg_opacity) { title ->
            val opacity = vm.homeCustomBgOpacity
            RevoSettingSlider(
                title = title,
                icon = { Icon(Icons.Rounded.Opacity, null) },
                summary = stringResource(R.string.theme_home_bg_opacity_desc),
                value = opacity,
                valueText = stringResource(R.string.theme_value_percent, (opacity * 100).roundToInt()),
                valueRange = 0.1f..1f,
                onValueChange = vm::updateHomeBgOpacity,
            )
        }
        PaintSettingCard(R.string.theme_home_bg_blur) { title ->
            val blur = vm.homeCustomBgBlurDp
            RevoSettingSlider(
                title = title,
                icon = { Icon(Icons.Rounded.BlurOn, null) },
                summary = stringResource(R.string.theme_home_bg_blur_desc),
                value = blur,
                valueText = stringResource(R.string.theme_value_dp, blur.roundToInt()),
                valueRange = 0f..30f,
                onValueChange = vm::updateHomeBgBlurDp,
            )
        }
        PaintSettingCard(R.string.theme_home_bg_scale_mode) { title ->
            PaintSettingSegment(
                title = title,
                icon = Icons.Rounded.AspectRatio,
                options = listOf(
                    "CROP" to stringResource(R.string.theme_home_bg_scale_crop),
                    "FIT" to stringResource(R.string.theme_home_bg_scale_fit),
                ),
                selected = vm.homeCustomBgScaleMode,
                onSelect = vm::updateHomeBgScaleMode,
            )
        }
        PaintSettingCard(R.string.theme_home_bg_mask, last = true) { title ->
            val mask = vm.homeCustomBgMaskAlpha
            RevoSettingSlider(
                title = title,
                icon = { Icon(Icons.Rounded.Brightness4, null) },
                summary = stringResource(R.string.theme_home_bg_mask_desc),
                value = mask,
                valueText = stringResource(R.string.theme_value_percent, (mask * 100).roundToInt()),
                valueRange = 0f..0.8f,
                onValueChange = vm::updateHomeBgMaskAlpha,
            )
        }
    }
}

@Composable
private fun EffectSettings(vm: PaintViewModel) {
    val blurSupported = RevoTheme.supportsBlur
    val waveSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val shader = vm.homeShaderEnabled
    SettingGroup {
        PaintSettingCard(R.string.theme_blur_title, first = true) { title ->
            RevoSettingSwitch(
                title = title,
                icon = { Icon(Icons.Rounded.BlurOn, null) },
                summary = stringResource(
                    if (blurSupported) R.string.theme_blur_desc else R.string.theme_blur_unsupported,
                ),
                checked = vm.blurBackground && blurSupported,
                enabled = blurSupported,
                onCheckedChange = vm::updateBlurBackground,
            )
        }
        PaintSettingCard(R.string.theme_canvas_wave_title) { title ->
            RevoSettingSwitch(
                title = title,
                icon = { Icon(Icons.Rounded.AutoAwesome, null) },
                summary = stringResource(
                    if (waveSupported) R.string.theme_canvas_wave_desc else R.string.theme_canvas_wave_unsupported,
                ),
                checked = vm.canvasOpenWaveEnabled && waveSupported,
                enabled = waveSupported,
                onCheckedChange = vm::updateCanvasOpenWaveEnabled,
            )
        }
        PaintSettingCard(R.string.holiday_effects) { title ->
            RevoSettingSwitch(
                title = title,
                icon = { Icon(Icons.Rounded.AutoAwesome, null) },
                summary = stringResource(R.string.holiday_effects_summary),
                checked = vm.holidayEffectsEnabled,
                onCheckedChange = vm::updateHolidayEffects,
            )
        }
        PaintSettingCard(R.string.settings_anim_speed_title) { title ->
            PaintSettingSegment(
                title = title,
                icon = Icons.Rounded.Speed,
                summary = stringResource(R.string.settings_anim_speed_desc),
                options = UiAnimationSpeed.entries.map { it to stringResource(it.labelRes()) },
                selected = vm.uiAnimationSpeed,
                onSelect = vm::updateUiAnimationSpeed,
            )
        }
        PaintSettingCard(R.string.theme_home_shader_title, last = !shader) { title ->
            RevoSettingSwitch(
                title = title,
                icon = { Icon(Icons.Rounded.AutoAwesome, null) },
                summary = stringResource(R.string.theme_home_shader_desc),
                checked = shader,
                onCheckedChange = { vm.updateHomeShaderEnabled(it, fromUserSettings = true) },
            )
        }
        PaintSettingDetails(shader) {
            PaintSettingCard(R.string.theme_home_shader_preset_title) { title ->
                PaintSettingSegment(
                    title = title,
                    icon = Icons.Rounded.Palette,
                    options = listOf(
                        HomeShaderPreset.WATERCOLOR_AURORA to stringResource(R.string.theme_home_shader_watercolor),
                        HomeShaderPreset.SILK_VEIL to stringResource(R.string.theme_home_shader_silk),
                        HomeShaderPreset.PAPER_RIPPLE to stringResource(R.string.theme_home_shader_paper),
                    ),
                    selected = vm.homeShaderPreset,
                    onSelect = vm::updateHomeShaderPreset,
                )
            }
            PaintSettingCard(R.string.theme_home_shader_follow_artwork_title, last = true) { title ->
                RevoSettingSwitch(
                    title = title,
                    icon = { Icon(Icons.Rounded.ColorLens, null) },
                    summary = stringResource(R.string.theme_home_shader_follow_artwork_desc),
                    checked = vm.homeShaderFollowArtwork,
                    onCheckedChange = vm::updateHomeShaderFollowArtwork,
                )
            }
        }
    }
}
