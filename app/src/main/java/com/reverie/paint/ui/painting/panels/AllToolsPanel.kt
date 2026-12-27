// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.core.plugin.PluginOverlayState
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.Tool
import com.reverie.paint.model.ToolGroup
import com.reverie.paint.studio.PaintingAllToolsPanel
import com.reverie.paint.studio.PaintingToolCell
import com.reverie.paint.studio.paintingToolGroups
import com.reverie.paint.studio.paintingToolSection
import com.reverie.paint.ui.painting.ToolbarCustomizeDialog
import com.reverie.paint.ui.painting.plugin.PluginBitmapIcon
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.systemHoverIcon
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect

@Composable
fun AllToolsPanel(
    vm: PaintViewModel,
    tool: Tool,
    onTool: (Tool) -> Unit,
    onOpenBrush: () -> Unit,
    onClose: () -> Unit,
    onOpenFilters: ((List<Int>) -> Unit)? = null,
    opacity: Float = 0.94f,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
) {
    var customize by remember { mutableStateOf(false) }
    // A null cell is the optional filter library, always last in Other.
    val groups = remember(vm.pinnedTools, onOpenFilters != null) {
        val tools = buildList<Tool?> {
            Tool.entries.filterTo(this) { it != Tool.SYMMETRY && it != Tool.PERSPECTIVE && it != Tool.PLUGIN }
            if (onOpenFilters != null) add(null)
        }
        paintingToolGroups(tools, vm.pinnedTools) { it?.group ?: ToolGroup.OTHER }
    }
    val pinned = remember(vm.pinnedPluginEntries) { vm.pinnedPluginEntries.toSet() }
    val pluginTools = remember(vm.pluginTools, pinned) { vm.pluginTools.filter { it.key !in pinned } }
    val pluginPanels = remember(vm.pluginPanels, pinned) { vm.pluginPanels.filter { it.key !in pinned } }
    val context = LocalContext.current
    DisposableEffect(vm) {
        onDispose {
            vm.allToolsPanelMeasuredBounds = null
            vm.viewToolsMeasuredBounds = null
        }
    }

    val surface = if (vm.blurBackground && hazeState != null) {
        Modifier.hazeEffect(state = hazeState, style = Glass.barStyle(if (opacity >= .99f) .92f else opacity))
    } else Modifier.background(Morandi.panel.copy(alpha = opacity))
    PaintingAllToolsPanel(
        groups, vm.floatingUiConfig.takeIf { it.enabled }, vm.leftHandMode, onClose, { customize = true },
        surface = Modifier.systemHoverIcon(context).onGloballyPositioned {
            if (it.isAttached) vm.allToolsPanelMeasuredBounds = it.boundsInRoot()
        }.then(surface),
        modifier = modifier.systemHoverIcon(context),
        viewGroup = Modifier.onGloballyPositioned {
            if (it.isAttached) vm.viewToolsMeasuredBounds = it.boundsInRoot()
        },
        startAtView = vm.onboardingActive && vm.onboardingStep == 2,
        extras = {
            paintingToolSection("plugin_panels", { stringResource(R.string.plugin_panels_section) }, pluginPanels) {
                    entry, cell ->
                PluginCell(entry.name, vm.pluginPanelIcons[entry.key], entry.key in vm.openPluginPanelKeys, cell) {
                    vm.togglePluginPanel(entry.key)
                    onClose()
                }
            }
            item(key = "plugin_overlay_toggle") {
                val label = stringResource(R.string.plugin_overlay_toggle)
                PaintingToolCell(
                    label, PluginOverlayState.userVisible, { PluginOverlayState.toggleUserVisible() },
                    Modifier.fillMaxWidth(), dimmed = PluginOverlayState.content.isEmpty,
                    description = stringResource(R.string.plugin_overlay_toggle_desc),
                ) { Icon(painterResource(R.drawable.ic_plugin), label, Modifier.size(17.dp), it) }
            }
            paintingToolSection("plugin_tools", { stringResource(R.string.plugin_tools_section) }, pluginTools) {
                    entry, cell ->
                val selected = vm.currentToolId == Tool.PLUGIN.id && vm.activePluginToolKey == entry.key
                PluginCell(entry.name, vm.pluginToolIcons[entry.key], selected, cell) {
                    vm.selectPluginToolKey(entry.key)
                    onClose()
                }
            }
        },
    ) { entry, cell ->
        if (entry != null) {
            val locked = vm.isCurrentLayerText && !entry.isWindowOrGuideToggle && entry != Tool.TEXT
            val label = entry.annotatedName(vm)
            val selected = when (entry) {
                Tool.MIXING_PALETTE -> vm.mixingPaletteOpen
                Tool.REFERENCE -> vm.referenceWindowOpen
                Tool.SHORTCUT -> vm.quickActionWindowOpen
                Tool.QUICK_BRUSH -> vm.quickBrushWindowOpen
                Tool.QUICK_COLOR -> vm.quickColorWindowOpen
                Tool.QUICK_OKLCH -> vm.quickOklchWindowOpen
                Tool.QUICK_LAYER -> vm.quickLayerWindowOpen
                Tool.DRAWING_GUIDE -> vm.drawingGuide.mode != GuideMode.OFF
                else -> tool == entry
            }
            PaintingToolCell(label, selected, onClick = {
                if (!locked && entry == tool && entry.group == ToolGroup.BRUSH) {
                    vm.updateBrushPanelCategory(
                        when (entry) {
                            Tool.ERASER -> BrushGroupIds.ERASER
                            Tool.SMUDGE -> BrushGroupIds.BLEND
                            else -> vm.brushPanelSelectedCategory
                        },
                    )
                    onOpenBrush()
                } else onTool(entry)
                if (!locked) onClose()
            }, modifier = cell, dimmed = locked) { tint ->
                ToolIconGlyph(
                    tool = entry, customIcon = vm.customToolIcons[entry.id], tint = tint, size = 17.dp,
                    contentDescription = label, resolveFile = { vm.resolveCustomToolIconFile(it) },
                )
            }
        } else if (onOpenFilters != null) {
            val label = stringResource(R.string.filter_library_title)
            PaintingToolCell(label, false, onClick = {
                val targets = vm.editTargetLayers().filter { index ->
                    index >= 0 && vm.layers.getOrNull(index)?.let { it.id !in vm.activeTextLayers } != false
                }
                if (targets.isEmpty() && vm.isCurrentLayerText) {
                    vm.showActionToast(R.string.toast_text_layer_unsupported_op, R.drawable.ic_text)
                } else {
                    onClose()
                    onOpenFilters(targets)
                }
            }, modifier = cell, dimmed = vm.isCurrentLayerText && vm.selectedLayerIndices.isEmpty()) {
                Icon(painterResource(R.drawable.ic_image_adjust), label, Modifier.size(17.dp), it)
            }
        }
    }

    if (customize) ToolbarCustomizeDialog(vm) { customize = false }
}

@Composable
private fun PluginCell(
    label: String, bitmap: android.graphics.Bitmap?, selected: Boolean, modifier: Modifier, click: () -> Unit,
) {
    PaintingToolCell(label, selected, click, modifier) { tint ->
        if (bitmap != null) PluginBitmapIcon(bitmap, label, tint, Modifier.size(17.dp))
        else Icon(painterResource(R.drawable.ic_plugin), label, Modifier.size(17.dp), tint)
    }
}
