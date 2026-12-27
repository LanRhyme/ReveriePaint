/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import com.reverie.paint.studio.home.ThemePreferences
import com.reverie.paint.studio.home.WallpaperDisplay
import com.reverie.paint.studio.home.WallpaperSettings
import com.reverie.paint.studio.home.AnimationSpeedSetting
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.HomeShaderPreset
import com.reverie.paint.ui.painting.panels.CompactColorPickerPopup
import com.reverie.paint.ui.theme.monetPrimary
import com.reverie.paint.ui.theme.parseColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
        val dark = RevoTheme.current.dark
        ThemePreferences(
            mode = vm.themeMode,
            contrast = vm.themeContrast,
            palette = vm.themeStyle,
            accent = vm.accentColorHex,
            customAccent = vm.customAccent,
            canvas = vm.canvasBgColorHex.takeUnless { it == "DEFAULT" || it.isBlank() },
            onMode = vm::updateThemeMode,
            onContrast = vm::updateThemeContrast,
            onPalette = vm::updateThemeStyle,
            onAccent = vm::updateAccentColor,
            onCanvas = { vm.updateCanvasBgColor(it ?: "DEFAULT") },
            wallpaperEnabled = vm.monetEnabled,
            onWallpaper = vm::updateMonetEnabled,
            accentPreview = { monetPrimary(parseColor(it), dark) },
            picker = { title, hex, anchor, change, dismiss ->
                CompactColorPickerPopup(title, hex, anchor, change, dismiss, vm = vm)
            },
        )
        HomeBackgroundSettings(vm)
        Spacer(Modifier.height(8.dp))
        SettingCategoryTitle(stringResource(R.string.theme_category_effects))
        EffectSettings(vm)
    }
}

internal fun PaintViewModel.wallpaperDisplay() = WallpaperDisplay(
    homeCustomBgOpacity, homeCustomBgBlurDp, homeCustomBgScaleMode, homeCustomBgMaskAlpha,
)

@Composable
internal fun rememberHomeWallpaper(vm: PaintViewModel, maxEdge: Int = 2560): ImageBitmap? {
    if (!vm.homeCustomBgEnabled) return null
    val bitmap by produceState<ImageBitmap?>(null, vm, vm.homeCustomBgVersion, maxEdge) {
        value = withContext(Dispatchers.IO) {
            vm.getHomeCustomBgFile()?.let { ImageImportHelper.decodeFileSafely(it, maxEdge)?.asImageBitmap() }
        }
    }
    return bitmap
}

@Composable
private fun HomeBackgroundSettings(vm: PaintViewModel) {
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
    val display = vm.wallpaperDisplay()
    WallpaperSettings(
        image = rememberHomeWallpaper(vm, 1280), display = display, hasImage = vm.homeCustomBgEnabled,
        onDisplay = { next ->
            if (next.opacity != display.opacity) vm.updateHomeBgOpacity(next.opacity)
            if (next.blurDp != display.blurDp) vm.updateHomeBgBlurDp(next.blurDp)
            if (next.scaleMode != display.scaleMode) vm.updateHomeBgScaleMode(next.scaleMode)
            if (next.maskAlpha != display.maskAlpha) vm.updateHomeBgMaskAlpha(next.maskAlpha)
        },
        onChoose = { picker.launch("image/*") },
        onClear = {
            vm.clearHomeBackground()
            Toast.makeText(context, R.string.theme_home_bg_cleared, Toast.LENGTH_SHORT).show()
        },
    )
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
            AnimationSpeedSetting(title, vm.uiAnimationSpeed, vm::updateUiAnimationSpeed)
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
