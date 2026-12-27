// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.HomeShaderPreset
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun ThemeEffects(
    speed: UiAnimationSpeed,
    onSpeed: (UiAnimationSpeed) -> Unit,
    blur: Boolean,
    onBlur: (Boolean) -> Unit,
    shader: Boolean,
    onShader: (Boolean) -> Unit,
    preset: HomeShaderPreset,
    onPreset: (HomeShaderPreset) -> Unit,
    followArtwork: Boolean,
    onFollowArtwork: (Boolean) -> Unit,
    blurSummary: String = stringResource(Res.string.theme_blur_desc),
    wave: Boolean = false,
    waveSupported: Boolean = false,
    onWave: ((Boolean) -> Unit)? = null,
    holidays: Boolean = false,
    onHolidays: ((Boolean) -> Unit)? = null,
    waveSummary: String = stringResource(Res.string.theme_canvas_wave_desc),
) {
    val motion = RevoTheme.motion
    val spacing = Arrangement.spacedBy(3.dp)
    val blurSupported = RevoTheme.supportsBlur
    Spacer(Modifier.height(8.dp))
    SettingsSection(stringResource(Res.string.theme_category_effects))
    Column(Modifier.fillMaxWidth(), verticalArrangement = spacing) {
        DisplayCard(Res.string.theme_blur_title, first = true) { title ->
            RevoSettingSwitch(
                title = title, icon = { Icon(Icons.Rounded.BlurOn, null) },
                summary = if (blurSupported) blurSummary else stringResource(Res.string.theme_blur_unsupported),
                checked = blur && blurSupported, enabled = blurSupported, onCheckedChange = onBlur,
            )
        }
        if (onWave != null) DisplayCard(Res.string.theme_canvas_wave_title) { title ->
            RevoSettingSwitch(
                title = title, icon = { Icon(Icons.Rounded.AutoAwesome, null) },
                summary = if (waveSupported) waveSummary else stringResource(Res.string.theme_canvas_wave_unsupported),
                checked = wave && waveSupported, enabled = waveSupported, onCheckedChange = onWave,
            )
        }
        if (onHolidays != null) DisplayCard(Res.string.holiday_effects) { title ->
            RevoSettingSwitch(
                title = title, icon = { Icon(Icons.Rounded.AutoAwesome, null) },
                summary = stringResource(Res.string.holiday_effects_summary),
                checked = holidays, onCheckedChange = onHolidays,
            )
        }
        DisplayCard(Res.string.settings_anim_speed_title) { AnimationSpeedSetting(it, speed, onSpeed) }
        DisplayCard(Res.string.theme_home_shader_title, last = !shader) { title ->
            RevoSettingSwitch(
                title = title, icon = { Icon(Icons.Rounded.AutoAwesome, null) },
                summary = stringResource(Res.string.theme_home_shader_desc),
                checked = shader, onCheckedChange = onShader,
            )
        }
        AnimatedVisibility(shader, enter = motion.expandEnter(), exit = motion.collapseExit()) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = spacing) {
                DisplayCard(Res.string.theme_home_shader_preset_title) { title ->
                    val presets = HomeShaderPreset.entries
                    RevoSettingSegment(
                        title = title, icon = { Icon(Icons.Rounded.Palette, null) },
                        options = presets.map {
                            stringResource(when (it) {
                                HomeShaderPreset.WATERCOLOR_AURORA -> Res.string.theme_home_shader_watercolor
                                HomeShaderPreset.SILK_VEIL -> Res.string.theme_home_shader_silk
                                HomeShaderPreset.PAPER_RIPPLE -> Res.string.theme_home_shader_paper
                            })
                        },
                        selectedIndex = presets.indexOf(preset), onSelect = { onPreset(presets[it]) },
                    )
                }
                DisplayCard(Res.string.theme_home_shader_follow_artwork_title, last = true) { title ->
                    RevoSettingSwitch(
                        title = title, icon = { Icon(Icons.Rounded.ColorLens, null) },
                        summary = stringResource(Res.string.theme_home_shader_follow_artwork_desc),
                        checked = followArtwork, onCheckedChange = onFollowArtwork,
                    )
                }
            }
        }
    }
}
