// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewSidebar
import androidx.compose.material.icons.rounded.Brightness4
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun SettingsBackButton(onBack: () -> Unit) {
    RevoIconButton(stringResource(Res.string.common_back), onBack, size = 36.dp) { tint, size ->
        Icon(painterResource(Res.drawable.ic_arrow_left), null, Modifier.size(size), tint)
    }
}

@Composable
fun SettingsDetailPage(
    title: String,
    subtitle: String,
    showBackButton: Boolean,
    compact: Boolean,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    SettingsScrollContainer {
        Column(
            Modifier.widthIn(max = LocalSettingsContentMaxWidth.current)
                .fillMaxWidth()
                .padding(if (compact) 12.dp else 20.dp),
        ) {
            RevoSettingHeader(
                title = title, subtitle = subtitle,
                modifier = Modifier.settingsAnchor(title).padding(bottom = if (showBackButton) 16.dp else 12.dp),
                navigationIcon = if (showBackButton) {
                    { SettingsBackButton(onBack) }
                } else null,
            )
            content()
            Spacer(Modifier.height(80.dp))
        }
    }
}

@Composable
fun SettingsSection(title: String) {
    val colors = RevoTheme.colors
    val anchors = LocalSettingsAnchors.current
    val titleColor by animateColorAsState(
        targetValue = if (LocalSettingsSelection.current?.highlightTitle == title) colors.text else colors.accent,
        animationSpec = RevoTheme.motion.colorSpec(),
        label = "settingCategoryHighlight",
    )
    Text(
        text = title,
        color = titleColor,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        modifier = Modifier
            .onGloballyPositioned { anchors?.register(title, it) }
            .padding(start = 6.dp, top = 18.dp, bottom = 8.dp),
    )
}


fun RevoSettingGroupScope.settingsRow(title: String, highlighted: Boolean, content: @Composable (String) -> Unit) {
    item(key = title, highlighted = highlighted) {
        Box(Modifier.settingsAnchor(title)) { content(title) }
    }
}

@Composable
fun LandingTabSetting(title: String, selected: Int, onChange: (Int) -> Unit) {
    RevoSettingSegment(
        title = title, icon = { Icon(painterResource(Res.drawable.ic_home), null) },
        summary = stringResource(Res.string.layout_home_default_tab_desc),
        options = listOf(
            stringResource(Res.string.layout_home_default_studio),
            stringResource(Res.string.layout_home_default_gallery),
            stringResource(Res.string.layout_home_default_hidden),
        ),
        selectedIndex = selected.coerceIn(0, 2), onSelect = onChange,
    )
}

@Composable
internal fun AppearanceModeSetting(title: String, mode: String, onChange: (String) -> Unit) {
    val options = listOf("DARK", "LIGHT", "SYSTEM")
    RevoSettingSegment(
        title = title, icon = { Icon(Icons.Rounded.Brightness4, null) },
        summary = stringResource(Res.string.theme_color_mode_summary),
        options = buildList {
            add(stringResource(Res.string.theme_mode_dark))
            add(stringResource(Res.string.theme_mode_light))
            add(stringResource(Res.string.theme_mode_system))
        },
        selectedIndex = options.indexOf(mode).coerceAtLeast(0),
        onSelect = { onChange(options[it]) },
    )
}

val autoSaveMinutes = listOf(1, 3, 5, 10, 15, 30)

@Composable
fun AutoSaveSetting(title: String, enabled: Boolean, onChange: (Boolean) -> Unit) {
    RevoSettingSwitch(
        title = title, icon = { Icon(Icons.Rounded.Save, null) },
        summary = stringResource(Res.string.settings_auto_save_enable_sub),
        checked = enabled, onCheckedChange = onChange,
    )
}

@Composable
fun AutoSaveIntervalSetting(title: String, minutes: Int, onChange: (Int) -> Unit) {
    RevoSettingSegment(
        title = title, icon = { Icon(Icons.Rounded.Schedule, null) },
        summary = stringResource(Res.string.settings_auto_save_interval_sub),
        options = autoSaveMinutes.map { stringResource(Res.string.settings_minute_unit, it) },
        selectedIndex = autoSaveMinutes.indexOf(minutes).coerceAtLeast(0),
        onSelect = { onChange(autoSaveMinutes[it]) },
    )
}

@Composable
fun RecoverySetting(title: String, onClick: () -> Unit) {
    RevoSettingNavigation(
        title = title, icon = { Icon(Icons.Rounded.History, null) },
        summary = stringResource(Res.string.settings_auto_save_history_sub),
        onClick = onClick,
    )
}

@Composable
fun HandednessSetting(title: String, enabled: Boolean, change: (Boolean) -> Unit) {
    RevoSettingSwitch(
        title = title, icon = { Icon(Icons.AutoMirrored.Rounded.ViewSidebar, null) },
        summary = stringResource(Res.string.theme_left_hand_mode_desc),
        checked = enabled, onCheckedChange = change,
    )
}

@Composable
fun WorkspaceModeSettings(
    selected: WorkspaceMode,
    extendFloating: Boolean = false,
    onSelect: (WorkspaceMode) -> Unit,
) {
    val options = listOf(
        Triple(WorkspaceMode.ATTACHED, Res.string.theme_layout_docked, Res.string.theme_layout_docked_desc),
        Triple(WorkspaceMode.FLOATING, Res.string.theme_layout_floating, Res.string.theme_layout_floating_desc),
        Triple(WorkspaceMode.STUDIO, Res.string.theme_layout_studio, Res.string.theme_layout_studio_desc),
    )
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        for ((mode, label, summary) in options) {
            val title = stringResource(label)
            val guide = mode == WorkspaceMode.FLOATING && selected != mode &&
                LocalSettingsRequest.current?.section == title
            RevoSettingCard(
                modifier = Modifier.settingsAnchor(title),
                first = mode == WorkspaceMode.ATTACHED,
                last = mode == WorkspaceMode.STUDIO && !extendFloating,
                highlighted = LocalSettingsSelection.current?.highlightTitle == title,
            ) {
                RevoRadioRow(
                    title = title, selected = mode == selected,
                    summary = stringResource(if (guide) Res.string.settings_enable_floating_hint else summary),
                    onClick = { onSelect(mode) },
                )
            }
        }
    }
}

@Composable
fun ThemeSwatchStrip(
    presets: List<String>,
    selected: String?,
    onSelect: (String) -> Unit,
    colorFor: (String) -> Color,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Spacer(Modifier.height(4.dp))
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().selectableGroup(),
    ) {
        if (leading != null) item { leading() }
        items(presets, key = { it }) { hex ->
            val color = remember(hex, colorFor) { colorFor(hex) }
            RevoSettingColorSwatch(
                color = color, description = hex, onClick = { onSelect(hex) },
                selected = hex.equals(selected, ignoreCase = true),
            )
        }
        if (trailing != null) item { trailing() }
    }
}
