/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.core.plugin.PluginOverlayState
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import com.reverie.paint.ui.theme.Glass
import androidx.compose.foundation.shape.RoundedCornerShape
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.glassBorder
import com.reverie.paint.model.Tool
import com.reverie.paint.model.ToolGroup
import com.reverie.paint.model.GuideMode
import com.reverie.paint.ui.components.noRippleClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.reverie.paint.ui.components.liquidHighlight
import com.reverie.paint.ui.components.pressScale
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.systemHoverIcon
import com.reverie.paint.ui.painting.ToolbarCustomizeDialog
import com.reverie.paint.core.BrushGroupIds

private sealed interface AllToolItem {
    data class Regular(val tool: Tool) : AllToolItem
    data class PluginTool(val entry: com.reverie.paint.core.PluginToolEntry) : AllToolItem
    data class PluginPanel(val entry: com.reverie.paint.core.PluginPanelEntry) : AllToolItem
    object PluginOverlay : AllToolItem
    object GuideLines : AllToolItem
    object FilterLibrary : AllToolItem
}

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
    var showCustomizeDialog by remember { mutableStateOf(false) }

    val groupedTools = remember(vm.pinnedTools) {
        val customSet = vm.pinnedTools.toSet()
        // Tool.PLUGIN 不再作为统一入口出现: 每个插件工具在下面的「插件工具」分区里单独列出
        val moreTools = Tool.entries.filter {
            it !in customSet && it != Tool.SYMMETRY && it != Tool.PERSPECTIVE && it != Tool.PLUGIN
        }
        ToolGroup.entries.map { g -> g to moreTools.filter { it.group == g } }
            .filter { it.first == ToolGroup.OTHER || it.second.isNotEmpty() }
    }
    val pinnedPlugins = remember(vm.pinnedPluginEntries) { vm.pinnedPluginEntries.toSet() }
    val pluginTools = remember(vm.pluginTools, pinnedPlugins) {
        vm.pluginTools.filter { it.key !in pinnedPlugins }
    }
    val pluginPanels = remember(vm.pluginPanels, pinnedPlugins) {
        vm.pluginPanels.filter { it.key !in pinnedPlugins }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val panelShape = Theme.cornerShape(14.dp)

    DisposableEffect(Unit) {
        onDispose {
            vm.allToolsPanelMeasuredBounds = null
            vm.viewToolsMeasuredBounds = null
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .systemHoverIcon(context)
            .noRippleClickable(onClose),
    ) {
        val (baseAlign, basePaddingModifier) = if (vm.floatingUiConfig.enabled) {
            val hostPos = vm.floatingUiConfig.toolRailPosition
            val mDp = vm.floatingUiConfig.popupInwardMarginDp(hostPos).dp
            when (hostPos.edge) {
                com.reverie.paint.model.PanelEdge.LEFT -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.TopStart to Modifier.padding(start = mDp, top = 24.dp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.CenterStart to Modifier.padding(start = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomStart to Modifier.padding(start = mDp, bottom = 24.dp)
                    }
                }
                com.reverie.paint.model.PanelEdge.RIGHT -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.TopEnd to Modifier.padding(end = mDp, top = 24.dp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.CenterEnd to Modifier.padding(end = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomEnd to Modifier.padding(end = mDp, bottom = 24.dp)
                    }
                }
                com.reverie.paint.model.PanelEdge.TOP -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.TopStart to Modifier.padding(start = 24.dp, top = mDp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.TopCenter to Modifier.padding(top = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.TopEnd to Modifier.padding(end = 24.dp, top = mDp)
                    }
                }
                com.reverie.paint.model.PanelEdge.BOTTOM -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.BottomStart to Modifier.padding(start = 24.dp, bottom = mDp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.BottomCenter to Modifier.padding(bottom = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomEnd to Modifier.padding(end = 24.dp, bottom = mDp)
                    }
                }
            }
        } else {
            (if (vm.leftHandMode) Alignment.CenterEnd else Alignment.CenterStart) to Modifier.padding(
                start = if (vm.leftHandMode) 0.dp else 52.dp,
                end = if (vm.leftHandMode) 52.dp else 0.dp,
                top = 48.dp,
                bottom = 48.dp,
            )
        }

        Box(
            modifier = Modifier
                .systemHoverIcon(context)
                .align(baseAlign)
                .then(basePaddingModifier)
                .noRippleClickable { /* consume clicks inside panel */ }
                .width(236.dp)
                .clip(panelShape)
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                        vm.allToolsPanelMeasuredBounds = coords.boundsInRoot()
                    }
                }
                .then(
                    if (vm.blurBackground && hazeState != null) {
                        Modifier.hazeEffect(
                            state = hazeState,
                            style = Glass.barStyle(if (opacity >= 0.99f) 0.92f else opacity),
                        )
                    } else {
                        Modifier.background(Morandi.panel.copy(alpha = opacity))
                    }
                )
                .glassBorder(panelShape)
                .padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxHeight(0.82f)
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp, start = 2.dp, end = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.tool_all_tools_title),
                        color = Morandi.text,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(Theme.cornerShape(8.dp))
                            .clickable { showCustomizeDialog = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_sliders),
                            contentDescription = stringResource(R.string.tool_customize_bar),
                            tint = Morandi.icon,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                val initialScrollIndex = remember(vm.pinnedTools, vm.onboardingActive, vm.onboardingStep) {
                    if (vm.onboardingActive && vm.onboardingStep == 2) {
                        val viewGroupIndex = groupedTools.indexOfFirst { it.first == ToolGroup.VIEW }
                        if (viewGroupIndex != -1) {
                            var itemIndex = 0
                            for (i in 0 until viewGroupIndex) {
                                val count = groupedTools[i].second.size
                                itemIndex += 1 + (count + 1) / 2
                            }
                            itemIndex
                        } else 0
                    } else 0
                }
                val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialScrollIndex)

                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    groupedTools.forEach { (group, tools) ->
                        val isViewGroup = group == ToolGroup.VIEW
                        val itemsList = buildList<AllToolItem> {
                            tools.forEach { add(AllToolItem.Regular(it)) }
                            if (group == ToolGroup.OTHER && onOpenFilters != null) {
                                add(AllToolItem.FilterLibrary)
                            }
                        }
                        val chunked = itemsList.chunked(2)

                        if (isViewGroup) {
                            item(key = group.name) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onGloballyPositioned { coords ->
                                            if (coords.isAttached) {
                                                vm.viewToolsMeasuredBounds = coords.boundsInRoot()
                                            }
                                        },
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        group.displayName,
                                        color = Morandi.subText,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
                                    )
                                    chunked.forEach { rowTools ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            rowTools.forEach { item ->
                                                AllToolCell(
                                                    item = item,
                                                    tool = tool,
                                                    vm = vm,
                                                    onTool = onTool,
                                                    onOpenBrush = onOpenBrush,
                                                    onOpenFilters = onOpenFilters,
                                                    onClose = onClose,
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            if (rowTools.size == 1) {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            item(key = group.name) {
                                Text(
                                    group.displayName,
                                    color = Morandi.subText,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
                                )
                            }
                            items(chunked) { rowTools ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    rowTools.forEach { item ->
                                        AllToolCell(
                                            item = item,
                                            tool = tool,
                                            vm = vm,
                                            onTool = onTool,
                                            onOpenBrush = onOpenBrush,
                                            onOpenFilters = onOpenFilters,
                                            onClose = onClose,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (rowTools.size == 1) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                    // ---- 插件面板: 工具式开关 (点一下开小窗, 再点关), 与快捷颜色/参考面板同一交互 ----
                    if (pluginPanels.isNotEmpty()) {
                        item(key = "plugin_panels_header") {
                            Text(
                                stringResource(R.string.plugin_panels_section),
                                color = Morandi.subText,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
                            )
                        }
                        items(pluginPanels.map { AllToolItem.PluginPanel(it) }.chunked(2)) { rowTools ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                rowTools.forEach { item ->
                                    AllToolCell(
                                        item = item,
                                        tool = tool,
                                        vm = vm,
                                        onTool = onTool,
                                        onOpenBrush = onOpenBrush,
                                        onClose = onClose,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (rowTools.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    // ---- 插件叠加层可见性: 工具式开关 (点一下显示, 再点隐藏), 与参考线开关同一交互 (不关面板) ----
                    // 条目常驻: 叠加层当前没有内容时仍然可见可点 (开关是用户偏好), 只是图标/副文案变淡表示"现在没东西可看"
                    item(key = "plugin_overlay_toggle") {
                        AllToolCell(
                            item = AllToolItem.PluginOverlay,
                            tool = tool,
                            vm = vm,
                            onTool = onTool,
                            onOpenBrush = onOpenBrush,
                            onClose = onClose,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    // ---- 插件工具: 每个插件声明的工具单独成条 (不再是统一的 Tool.PLUGIN 入口) ----
                    if (pluginTools.isNotEmpty()) {
                        item(key = "plugin_tools_header") {
                            Text(
                                stringResource(R.string.plugin_tools_section),
                                color = Morandi.subText,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
                            )
                        }
                        items(pluginTools.map { AllToolItem.PluginTool(it) }.chunked(2)) { rowTools ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                rowTools.forEach { item ->
                                    AllToolCell(
                                        item = item,
                                        tool = tool,
                                        vm = vm,
                                        onTool = onTool,
                                        onOpenBrush = onOpenBrush,
                                        onClose = onClose,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (rowTools.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCustomizeDialog) {
        ToolbarCustomizeDialog(
            vm = vm,
            onClose = { showCustomizeDialog = false }
        )
    }
}

@Composable
private fun AllToolCell(
    item: AllToolItem,
    tool: Tool,
    vm: PaintViewModel,
    onTool: (Tool) -> Unit,
    onOpenBrush: () -> Unit,
    onOpenFilters: ((List<Int>) -> Unit)? = null,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (item) {
        is AllToolItem.Regular -> {
            val t = item.tool
            val isSelected = when (t) {
                Tool.MIXING_PALETTE -> vm.mixingPaletteOpen
                Tool.REFERENCE -> vm.referenceWindowOpen
                Tool.SHORTCUT -> vm.quickActionWindowOpen
                Tool.QUICK_BRUSH -> vm.quickBrushWindowOpen
                Tool.QUICK_COLOR -> vm.quickColorWindowOpen
                Tool.QUICK_OKLCH -> vm.quickOklchWindowOpen
                Tool.QUICK_LAYER -> vm.quickLayerWindowOpen
                Tool.DRAWING_GUIDE -> vm.drawingGuide.mode != GuideMode.OFF
                Tool.SYMMETRY -> vm.drawingGuide.mode == GuideMode.SYMMETRY
                Tool.PERSPECTIVE -> vm.drawingGuide.mode == GuideMode.PERSPECTIVE
                else -> tool == t
            }
            val cellSource = remember { MutableInteractionSource() }
            val toolLabel = t.annotatedName(vm)
            val isLockedOut = vm.isCurrentLayerText && !t.isWindowOrGuideToggle && t != Tool.TEXT

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = modifier
                    .height(34.dp)
                    .pressScale(cellSource, pressedScale = 0.95f)
                    .clip(RoundedCornerShape(Theme.corners.sm))
                    .background(
                        if (isSelected) Morandi.accent.copy(alpha = 0.22f)
                        else Morandi.panelHi.copy(alpha = 0.35f)
                    )
                    .then(
                        if (isSelected) Modifier.border(0.8.dp, Morandi.accent.copy(alpha = 0.55f), RoundedCornerShape(Theme.corners.sm))
                        else Modifier
                    )
                    .liquidHighlight(cellSource, if (isSelected) Morandi.accent else Color.Unspecified, radius = 24.dp)
                    .clickable(interactionSource = cellSource, indication = null) {
                        if (isLockedOut) {
                            onTool(t)
                        } else if (t == tool && t.group == ToolGroup.BRUSH) {
                            vm.updateBrushPanelCategory(
                                when (t) {
                                    Tool.ERASER -> BrushGroupIds.ERASER
                                    Tool.SMUDGE -> BrushGroupIds.BLEND
                                    else -> vm.brushPanelSelectedCategory
                                }
                            )
                            onOpenBrush()
                            onClose()
                        } else {
                            onTool(t)
                            onClose()
                        }
                    }
                    .padding(horizontal = 7.dp)
            ) {
                ToolIconGlyph(
                    tool = t,
                    customIcon = vm.customToolIcons[t.id],
                    tint = when {
                        isSelected -> Morandi.accentHi
                        isLockedOut -> Morandi.icon.copy(alpha = 0.35f)
                        else -> Morandi.icon
                    },
                    size = 17.dp,
                    contentDescription = toolLabel,
                    resolveFile = { vm.resolveCustomToolIconFile(it) },
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = toolLabel,
                    color = when {
                        isSelected -> Morandi.accentHi
                        isLockedOut -> Morandi.text.copy(alpha = 0.35f)
                        else -> Morandi.text
                    },
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        is AllToolItem.PluginTool -> {
            val e = item.entry
            val isSelected = vm.currentToolId == Tool.PLUGIN.id && vm.activePluginToolKey == e.key
            val cellSource = remember { MutableInteractionSource() }
            val toolLabel = e.name
            val icon = vm.pluginToolIcons[e.key]

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = modifier
                    .height(34.dp)
                    .pressScale(cellSource, pressedScale = 0.95f)
                    .clip(RoundedCornerShape(Theme.corners.sm))
                    .background(
                        if (isSelected) Morandi.accent.copy(alpha = 0.22f)
                        else Morandi.panelHi.copy(alpha = 0.35f)
                    )
                    .then(
                        if (isSelected) Modifier.border(0.8.dp, Morandi.accent.copy(alpha = 0.55f), RoundedCornerShape(Theme.corners.sm))
                        else Modifier
                    )
                    .liquidHighlight(cellSource, if (isSelected) Morandi.accent else Color.Unspecified, radius = 24.dp)
                    .clickable(interactionSource = cellSource, indication = null) {
                        vm.selectPluginToolKey(e.key)
                        onClose()
                    }
                    .padding(horizontal = 7.dp)
            ) {
                if (icon != null) {
                    com.reverie.paint.ui.painting.plugin.PluginBitmapIcon(
                        bitmap = icon,
                        contentDescription = toolLabel,
                        tint = if (isSelected) Morandi.accentHi else Morandi.icon,
                        modifier = Modifier.size(17.dp),
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_plugin),
                        contentDescription = toolLabel,
                        tint = if (isSelected) Morandi.accentHi else Morandi.icon,
                        modifier = Modifier.size(17.dp)
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = toolLabel,
                    color = if (isSelected) Morandi.accentHi else Morandi.text,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        is AllToolItem.PluginPanel -> {
            val e = item.entry
            // 选中态 = 小窗是否打开 (与快捷颜色/参考面板一致的工具式开关)
            val isSelected = e.key in vm.openPluginPanelKeys
            val cellSource = remember { MutableInteractionSource() }
            val toolLabel = e.name
            val icon = vm.pluginPanelIcons[e.key]

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = modifier
                    .height(34.dp)
                    .pressScale(cellSource, pressedScale = 0.95f)
                    .clip(RoundedCornerShape(Theme.corners.sm))
                    .background(
                        if (isSelected) Morandi.accent.copy(alpha = 0.22f)
                        else Morandi.panelHi.copy(alpha = 0.35f)
                    )
                    .then(
                        if (isSelected) Modifier.border(0.8.dp, Morandi.accent.copy(alpha = 0.55f), RoundedCornerShape(Theme.corners.sm))
                        else Modifier
                    )
                    .liquidHighlight(cellSource, if (isSelected) Morandi.accent else Color.Unspecified, radius = 24.dp)
                    .clickable(interactionSource = cellSource, indication = null) {
                        vm.togglePluginPanel(e.key)
                        onClose()
                    }
                    .padding(horizontal = 7.dp)
            ) {
                if (icon != null) {
                    com.reverie.paint.ui.painting.plugin.PluginBitmapIcon(
                        bitmap = icon,
                        contentDescription = toolLabel,
                        tint = if (isSelected) Morandi.accentHi else Morandi.icon,
                        modifier = Modifier.size(17.dp),
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_plugin),
                        contentDescription = toolLabel,
                        tint = if (isSelected) Morandi.accentHi else Morandi.icon,
                        modifier = Modifier.size(17.dp)
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = toolLabel,
                    color = if (isSelected) Morandi.accentHi else Morandi.text,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        AllToolItem.PluginOverlay -> {
            // 选中态 = 叠加层当前可见 (与本面板其它工具式开关同一口径); 无内容时仍可点, 只是没有东西可看
            val isSelected = PluginOverlayState.userVisible
            val hasContent = !PluginOverlayState.content.isEmpty
            val cellSource = remember { MutableInteractionSource() }
            val toolLabel = stringResource(R.string.plugin_overlay_toggle)
            val desc = stringResource(R.string.plugin_overlay_toggle_desc)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = modifier
                    .heightIn(min = 34.dp)
                    .pressScale(cellSource, pressedScale = 0.95f)
                    .clip(RoundedCornerShape(Theme.corners.sm))
                    .background(
                        if (isSelected) Morandi.accent.copy(alpha = 0.22f)
                        else Morandi.panelHi.copy(alpha = 0.35f)
                    )
                    .then(
                        if (isSelected) Modifier.border(0.8.dp, Morandi.accent.copy(alpha = 0.55f), RoundedCornerShape(Theme.corners.sm))
                        else Modifier
                    )
                    .liquidHighlight(cellSource, if (isSelected) Morandi.accent else Color.Unspecified, radius = 24.dp)
                    .clickable(interactionSource = cellSource, indication = null) {
                        PluginOverlayState.toggleUserVisible()
                    }
                    .padding(horizontal = 7.dp, vertical = 4.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_plugin),
                    contentDescription = toolLabel,
                    tint = when {
                        isSelected -> Morandi.accentHi
                        !hasContent -> Morandi.icon.copy(alpha = 0.35f)
                        else -> Morandi.icon
                    },
                    modifier = Modifier.size(17.dp)
                )
                Spacer(Modifier.width(6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = toolLabel,
                        color = if (isSelected) Morandi.accentHi else Morandi.text,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = desc,
                        color = if (hasContent) Morandi.subText else Morandi.subText.copy(alpha = 0.5f),
                        fontSize = 9.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        AllToolItem.GuideLines -> {
            val isSelected = vm.drawingGuideLinesVisible
            val cellSource = remember { MutableInteractionSource() }
            val toolLabel = stringResource(R.string.tool_guide_lines)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = modifier
                    .height(34.dp)
                    .pressScale(cellSource, pressedScale = 0.95f)
                    .clip(RoundedCornerShape(Theme.corners.sm))
                    .background(
                        if (isSelected) Morandi.accent.copy(alpha = 0.22f)
                        else Morandi.panelHi.copy(alpha = 0.35f)
                    )
                    .then(
                        if (isSelected) Modifier.border(0.8.dp, Morandi.accent.copy(alpha = 0.55f), RoundedCornerShape(Theme.corners.sm))
                        else Modifier
                    )
                    .liquidHighlight(cellSource, if (isSelected) Morandi.accent else Color.Unspecified, radius = 24.dp)
                    .clickable(interactionSource = cellSource, indication = null) {
                        vm.toggleDrawingGuideLines()
                    }
                    .padding(horizontal = 7.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_guide_lines),
                    contentDescription = toolLabel,
                    tint = if (isSelected) Morandi.accentHi else Morandi.icon,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = toolLabel,
                    color = if (isSelected) Morandi.accentHi else Morandi.text,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        AllToolItem.FilterLibrary -> {
            val cellSource = remember { MutableInteractionSource() }
            val toolLabel = stringResource(R.string.filter_library_title)
            val isDisabled = vm.isCurrentLayerText && vm.selectedLayerIndices.isEmpty()

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = modifier
                    .height(34.dp)
                    .pressScale(cellSource, pressedScale = 0.95f)
                    .clip(RoundedCornerShape(Theme.corners.sm))
                    .background(Morandi.panelHi.copy(alpha = 0.35f))
                    .liquidHighlight(cellSource, Color.Unspecified, radius = 24.dp)
                    .clickable(interactionSource = cellSource, indication = null) {
                        val targets = vm.editTargetLayers().filter { idx ->
                            idx >= 0 && vm.layers.getOrNull(idx)?.let { !vm.activeTextLayers.containsKey(it.id) } != false
                        }
                        if (targets.isEmpty() && vm.isCurrentLayerText) {
                            vm.showActionToast(R.string.toast_text_layer_unsupported_op, R.drawable.ic_text)
                        } else {
                            onClose()
                            onOpenFilters?.invoke(targets)
                        }
                    }
                    .padding(horizontal = 7.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_image_adjust),
                    contentDescription = toolLabel,
                    tint = if (isDisabled) Morandi.icon.copy(alpha = 0.35f) else Morandi.icon,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = toolLabel,
                    color = if (isDisabled) Morandi.text.copy(alpha = 0.35f) else Morandi.text,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
