// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.Tool
import com.reverie.paint.studio.PaintingToolbarCustomizer
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.painting.panels.ToolIconGlyph
import com.reverie.paint.ui.painting.panels.displayName
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.systemHoverIcon
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTheme

private data class CustomizePluginEntry(
    val key: String,
    val name: String,
    val isPanel: Boolean,
    val icon: android.graphics.Bitmap?,
)

@Composable
fun ToolbarCustomizeDialog(vm: PaintViewModel, onClose: () -> Unit) {
    var importPack by remember { mutableStateOf(false) }
    val plugins = remember(vm.pluginTools, vm.pluginPanels, vm.pluginToolIcons, vm.pluginPanelIcons) {
        vm.pluginTools.map {
            CustomizePluginEntry(it.key, it.name, isPanel = false, icon = vm.pluginToolIcons[it.key])
        } + vm.pluginPanels.map {
            CustomizePluginEntry(it.key, it.name, isPanel = true, icon = vm.pluginPanelIcons[it.key])
        }
    }
    var enabledPlugins by remember(vm.pinnedPluginEntries) { mutableStateOf(vm.pinnedPluginEntries.toSet()) }
    var editing by remember { mutableStateOf<Tool?>(null) }
    PaintingToolbarCustomizer(
        catalog = Tool.toolbarEntries,
        pinned = vm.pinnedTools, defaults = PaintViewModel.DEFAULT_PINNED_TOOLS,
        key = { it.id }, label = { it.displayName },
        icon = { tool, tint ->
            ToolIconGlyph(
                tool, vm.customToolIcons[tool.id], tint, 20.dp,
                stringResource(R.string.tool_customize_edit_icon),
                resolveFile = { vm.resolveCustomToolIconFile(it) },
            )
        },
        onSave = { pinned ->
            vm.savePinnedTools(pinned)
            val ordered = vm.pinnedPluginEntries.filter { it in enabledPlugins } +
                plugins.map { it.key }.filter { it in enabledPlugins && it !in vm.pinnedPluginEntries }
            vm.savePinnedPluginEntries(ordered)
            onClose()
        },
        modifier = Modifier.systemHoverIcon(LocalContext.current),
        custom = { vm.customToolIcons[it.id] != null },
        onEditIcon = { editing = it },
        onImportIcons = { importPack = true },
        onResetIcons = if (vm.customToolIcons.isEmpty()) null else ({ vm.clearAllCustomToolIcons() }),
        extrasCount = plugins.size, enabledExtras = plugins.count { it.key in enabledPlugins },
        selectExtras = { all -> enabledPlugins = if (all) plugins.map { it.key }.toSet() else emptySet() },
        extras = {
            if (plugins.isNotEmpty()) {
                item(key = "plugin_entries_header") {
                    Text(
                        stringResource(R.string.plugin_tools_section),
                        Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp),
                        Morandi.subText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
                items(plugins, key = { it.key }) { entry ->
                    PluginEntryRow(entry, entry.key in enabledPlugins) { checked ->
                        enabledPlugins = if (checked) enabledPlugins + entry.key else enabledPlugins - entry.key
                    }
                }
            }
        },
    )
    if (importPack) ToolIconPackDialog(vm) { importPack = false }
    editing?.let { ToolIconEditorDialog(tool = it, vm = vm, onDismiss = { editing = null }) }
}

@Composable
private fun PluginEntryRow(
    entry: CustomizePluginEntry,
    isEnabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val badgeShape = RevoSmoothCornerShape(RevoTheme.corners.sm)
    val rowBg by animateColorAsState(
        targetValue = if (isEnabled) Morandi.panel.copy(alpha = 0.35f) else Color.Transparent,
        animationSpec = RevoTheme.motion.colorSpec(),
        label = "plugin_row_bg",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(rowBg)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Spacer(Modifier.width(36.dp))
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(badgeShape)
                .background(Morandi.panelHi.copy(alpha = 0.7f)),
            contentAlignment = Alignment.Center,
        ) {
            if (entry.icon != null) {
                com.reverie.paint.ui.painting.plugin.PluginBitmapIcon(
                    bitmap = entry.icon,
                    contentDescription = entry.name,
                    tint = if (isEnabled) Morandi.accent else Morandi.icon,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_plugin),
                    contentDescription = entry.name,
                    tint = if (isEnabled) Morandi.accent else Morandi.icon,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .noRippleClickable { onToggle(!isEnabled) },
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = entry.name,
                color = if (isEnabled) Morandi.text else Morandi.subText,
                fontSize = 14.sp,
                fontWeight = if (isEnabled) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(
                    if (entry.isPanel) R.string.plugin_panels_section else R.string.plugin_tools_section,
                ),
                color = Morandi.subText.copy(alpha = 0.75f),
                fontSize = 10.5.sp,
                maxLines = 1,
            )
        }
        RevoSwitch(
            checked = isEnabled,
            onCheckedChange = onToggle,
            modifier = Modifier.scale(0.85f),
        )
    }
}
