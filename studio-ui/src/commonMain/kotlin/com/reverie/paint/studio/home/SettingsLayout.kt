// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewSidebar
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.RoundedCorner
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.AppScaleConfig
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

@Composable
fun InterfaceScaleSettings(
    uiScale: Float,
    fontScale: Float,
    cornerScale: Float,
    onUiScale: (Float) -> Unit,
    onFontScale: (Float) -> Unit,
    onCornerScale: (Float) -> Unit,
    panelControls: RevoSettingGroupScope.() -> Unit = {},
) {
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val ui = stringResource(Res.string.layout_app_ui_scale_title)
    val font = stringResource(Res.string.layout_app_font_scale_title)
    val corner = stringResource(Res.string.theme_corner_scale_title)
    SettingsSection(stringResource(Res.string.theme_category_panels_scale))
    RevoSettingGroup {
        // Applying global density changes while dragging moves the slider away from the pointer.
        settingsRow(ui, highlight == ui) {
            var pending by remember(uiScale) { mutableFloatStateOf(uiScale) }
            ScaleSlider(
                it, Icons.Rounded.ZoomOutMap, stringResource(Res.string.layout_app_ui_scale_desc),
                pending, AppScaleConfig.UI_MIN..AppScaleConfig.UI_MAX,
                { value -> pending = AppScaleConfig.sanitizeUiScale(value) }, { onUiScale(pending) },
            )
        }
        settingsRow(font, highlight == font) {
            var pending by remember(fontScale) { mutableFloatStateOf(fontScale) }
            ScaleSlider(
                it, Icons.Rounded.FormatSize, stringResource(Res.string.layout_app_font_scale_desc),
                pending, AppScaleConfig.FONT_MIN..AppScaleConfig.FONT_MAX,
                { value -> pending = AppScaleConfig.sanitizeFontScale(value) }, { onFontScale(pending) },
            )
        }
        panelControls()
        settingsRow(corner, highlight == corner) {
            ScaleSlider(
                it, Icons.Rounded.RoundedCorner, stringResource(Res.string.theme_corner_scale_desc),
                cornerScale, 0f..1.5f, { value -> onCornerScale((value * 20f).roundToInt() / 20f) },
            )
        }
    }
}

@Composable
internal fun ScaleSlider(
    title: String,
    icon: ImageVector,
    summary: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    change: (Float) -> Unit,
    finish: (() -> Unit)? = null,
) {
    RevoSettingSlider(
        title = title, icon = { Icon(icon, null) }, summary = summary,
        value = value, valueText = stringResource(Res.string.theme_value_percent, (value * 100).roundToInt()),
        valueRange = range, onValueChange = change, onValueChangeFinished = finish,
    )
}

@Composable
fun WorkspacePreferences(
    mode: WorkspaceMode,
    scale: Float,
    smallScreen: Boolean,
    onSelect: (WorkspaceMode) -> Unit,
    onConfigure: () -> Unit,
    onScale: (Float) -> Unit,
    onReset: () -> Unit,
    configureHint: String = stringResource(Res.string.panel_dock_dialog_tip),
) {
    val floating = mode == WorkspaceMode.FLOATING
    var warn by remember { mutableStateOf(false) }
    val motion = RevoTheme.motion
    val highlight = LocalSettingsSelection.current?.highlightTitle
    SettingsSection(stringResource(Res.string.theme_category_workspace_layout))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        WorkspaceModeSettings(mode, extendFloating = floating) {
            when {
                it == mode -> Unit
                it == WorkspaceMode.FLOATING && smallScreen -> warn = true
                else -> onSelect(it)
            }
        }
        AnimatedVisibility(floating, enter = motion.expandEnter(), exit = motion.collapseExit()) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val edit = stringResource(Res.string.panel_dock_dialog_title)
                val size = stringResource(Res.string.panel_dock_scale_title)
                val reset = stringResource(Res.string.panel_dock_reset)
                RevoSettingCard(
                    modifier = Modifier.settingsAnchor(edit), highlighted = highlight == edit,
                    first = false, last = false,
                ) {
                    RevoSettingNavigation(
                        title = edit, icon = { Icon(Icons.AutoMirrored.Rounded.ViewSidebar, null) },
                        summary = configureHint, onClick = onConfigure,
                    )
                }
                RevoSettingCard(
                    modifier = Modifier.settingsAnchor(size), highlighted = highlight == size,
                    first = false, last = false,
                ) {
                    ScaleSlider(
                        size, Icons.Rounded.AspectRatio, stringResource(Res.string.panel_dock_scale_desc),
                        scale, .7f..1.4f, onScale,
                    )
                }
                RevoSettingCard(
                    modifier = Modifier.settingsAnchor(reset), highlighted = highlight == reset,
                    first = false, last = true,
                ) {
                    RevoSettingNavigation(
                        title = reset, icon = { Icon(painterResource(Res.drawable.ic_undo), null) }, onClick = onReset,
                    )
                }
            }
        }
    }
    if (warn) {
        RevoConfirmDialog(
            title = stringResource(Res.string.theme_floating_small_screen_title),
            message = stringResource(Res.string.theme_floating_small_screen_msg),
            confirmText = stringResource(Res.string.common_confirm_enable),
            cancelText = stringResource(Res.string.cancel),
            onConfirm = { warn = false; onSelect(WorkspaceMode.FLOATING) },
            onDismissRequest = { warn = false },
        )
    }
}
