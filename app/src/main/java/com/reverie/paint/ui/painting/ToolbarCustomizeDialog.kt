/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.scale
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.Tool
import com.reverie.paint.ui.theme.systemHoverIcon
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.components.transition.reorderableRowMotion
import com.reverie.paint.ui.theme.Morandi
import kotlin.math.roundToInt
import androidx.compose.ui.text.style.TextOverflow
import com.reverie.paint.ui.painting.panels.ToolIconGlyph
import com.reverie.paint.ui.painting.panels.displayName
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.glassBorder

private val rowHeight = 48.dp

private data class CustomizePluginEntry(
    val key: String,
    val name: String,
    val isPanel: Boolean,
    val icon: android.graphics.Bitmap?,
)

@Composable
fun ToolbarCustomizeDialog(
    vm: PaintViewModel,
    onClose: () -> Unit
) {
    val initialPinned = remember(vm.pinnedTools) {
        vm.pinnedTools.distinct().filter { it in Tool.toolbarEntries }
    }
    val initialRest = remember(initialPinned) {
        Tool.toolbarEntries.filterNot { it in initialPinned }
    }
    val orderedTools = remember { mutableStateListOf(*(initialPinned + initialRest).distinctBy { it.id }.toTypedArray()) }
    var enabledTools by remember { mutableStateOf(initialPinned.toSet()) }

    val pluginEntries = remember(vm.pluginTools, vm.pluginPanels, vm.pluginToolIcons, vm.pluginPanelIcons) {
        vm.pluginTools.map {
            CustomizePluginEntry(it.key, it.name, isPanel = false, icon = vm.pluginToolIcons[it.key])
        } + vm.pluginPanels.map {
            CustomizePluginEntry(it.key, it.name, isPanel = true, icon = vm.pluginPanelIcons[it.key])
        }
    }
    var enabledPluginKeys by remember(vm.pinnedPluginEntries) {
        mutableStateOf(vm.pinnedPluginEntries.toSet())
    }

    fun saveAndClose() {
        val newPinned = orderedTools.filter { it in enabledTools }
        vm.savePinnedTools(newPinned)
        val catalogKeys = pluginEntries.map { it.key }
        val orderedPlugins = vm.pinnedPluginEntries.filter { it in enabledPluginKeys } +
            catalogKeys.filter { it in enabledPluginKeys && it !in vm.pinnedPluginEntries }
        vm.savePinnedPluginEntries(orderedPlugins)
        onClose()
    }

    var draggingToolId by remember { mutableStateOf<String?>(null) }
    var floatingItemTop by remember { mutableFloatStateOf(0f) }
    var fingerYInViewport by remember { mutableFloatStateOf(0f) }
    var dragYOffsetInItem by remember { mutableFloatStateOf(0f) }
    var snapshotBeforeDrag by remember { mutableStateOf<List<Tool>?>(null) }
    var autoScrollSpeed by remember { mutableFloatStateOf(0f) }
    var viewportHeightPx by remember { mutableFloatStateOf(0f) }
    var editingIconTool by remember { mutableStateOf<Tool?>(null) }
    var showIconPack by remember { mutableStateOf(false) }

    val density = LocalDensity.current
    val rowPx = with(density) { rowHeight.roundToPx() }
    val haptic = LocalHapticFeedback.current
    val maxScrollSpeed = with(density) { 12.dp.toPx() }
    val autoScrollThreshold = with(density) { 48.dp.toPx() }

    val listState = rememberLazyListState()

    fun checkAndPerformReorder() {
        val draggedId = draggingToolId ?: return
        val fromIndex = orderedTools.indexOfFirst { it.id == draggedId }
        if (fromIndex < 0) return

        val visibleItems = listState.layoutInfo.visibleItemsInfo
        if (visibleItems.isEmpty()) return

        val centerY = floatingItemTop + rowPx / 2f
        val targetItem = visibleItems.firstOrNull { item ->
            centerY >= item.offset && centerY < item.offset + item.size
        }

        val targetIndex = when {
            targetItem != null -> targetItem.index
            centerY < visibleItems.first().offset -> visibleItems.first().index
            centerY >= visibleItems.last().let { it.offset + it.size } -> visibleItems.last().index
            else -> fromIndex
        }.coerceIn(0, orderedTools.size - 1)

        if (targetIndex != fromIndex) {
            val item = orderedTools.removeAt(fromIndex)
            orderedTools.add(targetIndex.coerceIn(0, orderedTools.size), item)
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    LaunchedEffect(draggingToolId) {
        if (draggingToolId == null) return@LaunchedEffect
        while (isActive && draggingToolId != null) {
            val speed = autoScrollSpeed
            if (speed != 0f) {
                val scrolled = listState.scrollBy(speed)
                if (scrolled != 0f) {
                    checkAndPerformReorder()
                }
            }
            delay(16)
        }
    }

    Dialog(
        onDismissRequest = { saveAndClose() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false
        )
    ) {
        val context = androidx.compose.ui.platform.LocalContext.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .systemHoverIcon(context)
                .clickable { saveAndClose() },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .systemHoverIcon(context)
                    .widthIn(max = 420.dp)
                    .heightIn(max = 560.dp)
                    .fillMaxWidth(0.90f)
                    .fillMaxHeight(0.75f)
                    .clip(Theme.cornerShape(16.dp))
                    .background(Morandi.panel)
                    .glassBorder(Theme.cornerShape(16.dp))
                    .clickable(enabled = false) {}
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.tool_customize_title),
                            color = Morandi.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(Theme.cornerShape(8.dp))
                                .noRippleClickable { saveAndClose() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_x),
                                contentDescription = stringResource(R.string.common_close),
                                tint = Morandi.icon,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // Quick Actions
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        QuickActionPill(stringResource(R.string.tool_customize_reset_default)) {
                            val defaultList = PaintViewModel.DEFAULT_PINNED_TOOLS.filter { it in Tool.toolbarEntries }
                            val rest = Tool.toolbarEntries.filterNot { it in defaultList }
                            orderedTools.clear()
                            orderedTools.addAll(defaultList + rest)
                            enabledTools = defaultList.toSet()
                            enabledPluginKeys = emptySet()
                        }
                        if (vm.customToolIcons.isNotEmpty()) {
                            QuickActionPill(stringResource(R.string.tool_customize_reset_icons)) {
                                vm.clearAllCustomToolIcons()
                            }
                        }
                        QuickActionPill(stringResource(R.string.tool_customize_enable_all)) {
                            enabledTools = orderedTools.toSet()
                            enabledPluginKeys = pluginEntries.map { it.key }.toSet()
                        }
                        QuickActionPill(stringResource(R.string.tool_customize_disable_all)) {
                            enabledTools = emptySet()
                            enabledPluginKeys = emptySet()
                        }
                        Spacer(Modifier.weight(1f))
                        val enabledPluginCount = pluginEntries.count { it.key in enabledPluginKeys }
                        Text(
                            text = "${enabledTools.size + enabledPluginCount}/${orderedTools.size + pluginEntries.size}",
                            color = Morandi.subText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    // List Container
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .onGloballyPositioned { coordinates ->
                                viewportHeightPx = coordinates.size.height.toFloat()
                            }
                    ) {
                        LazyColumn(
                            state = listState,
                            userScrollEnabled = draggingToolId == null,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(orderedTools, key = { it.id }) { tool ->
                                val isBeingDragged = draggingToolId == tool.id
                                val isEnabled = tool in enabledTools

                                val rowBg by animateColorAsState(
                                    targetValue = when {
                                        isBeingDragged -> Morandi.accent.copy(alpha = 0.12f)
                                        isEnabled -> Morandi.panel.copy(alpha = 0.35f)
                                        else -> Color.Transparent
                                    },
                                    animationSpec = Motion.colorSpec(),
                                    label = "row_bg"
                                )

                                ToolRowContent(
                                    tool = tool,
                                    vm = vm,
                                    isEnabled = isEnabled,
                                    onToggle = { checked ->
                                        enabledTools = if (checked) enabledTools + tool else enabledTools - tool
                                    },
                                    onEditIcon = { editingIconTool = tool },
                                    isPlaceholder = isBeingDragged,
                                    dragHandleModifier = Modifier.pointerInput(tool.id) {
                                        detectDragGestures(
                                            onDragStart = { offset ->
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                val itemInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == tool.id }
                                                val itemTop = itemInfo?.offset?.toFloat()
                                                    ?: (orderedTools.indexOfFirst { it.id == tool.id } * rowPx).toFloat()
                                                dragYOffsetInItem = offset.y
                                                floatingItemTop = itemTop
                                                fingerYInViewport = itemTop + offset.y
                                                snapshotBeforeDrag = orderedTools.toList()
                                                draggingToolId = tool.id
                                            },
                                            onDragEnd = {
                                                draggingToolId = null
                                                snapshotBeforeDrag = null
                                                autoScrollSpeed = 0f
                                            },
                                            onDragCancel = {
                                                snapshotBeforeDrag?.let { original ->
                                                    orderedTools.clear()
                                                    orderedTools.addAll(original)
                                                }
                                                draggingToolId = null
                                                snapshotBeforeDrag = null
                                                autoScrollSpeed = 0f
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                fingerYInViewport += dragAmount.y
                                                val minY = 0f
                                                val maxY = (viewportHeightPx - rowPx).coerceAtLeast(0f)
                                                floatingItemTop = (fingerYInViewport - dragYOffsetInItem).coerceIn(minY, maxY)

                                                val topDist = autoScrollThreshold - floatingItemTop
                                                val bottomDist = if (viewportHeightPx > 0f) {
                                                    (floatingItemTop + rowPx) - (viewportHeightPx - autoScrollThreshold)
                                                } else 0f
                                                autoScrollSpeed = when {
                                                    topDist > 0 -> -((topDist / autoScrollThreshold).coerceIn(0f, 1f) * maxScrollSpeed)
                                                    bottomDist > 0 -> ((bottomDist / autoScrollThreshold).coerceIn(0f, 1f) * maxScrollSpeed)
                                                    else -> 0f
                                                }

                                                checkAndPerformReorder()
                                            }
                                        )
                                    },
                                    modifier = Modifier.reorderableRowMotion(
                                        scope = this,
                                        dragging = isBeingDragged,
                                        fade = false,
                                    )
                                        .fillMaxWidth()
                                        .height(rowHeight)
                                        .background(rowBg)
                                        .padding(horizontal = 14.dp)
                                )
                            }
                            if (pluginEntries.isNotEmpty()) {
                                item(key = "plugin_entries_header") {
                                    Text(
                                        text = stringResource(R.string.plugin_tools_section),
                                        color = Morandi.subText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp),
                                    )
                                }
                                items(pluginEntries, key = { it.key }) { entry ->
                                    val isEnabled = entry.key in enabledPluginKeys
                                    PluginEntryRow(
                                        entry = entry,
                                        isEnabled = isEnabled,
                                        onToggle = { checked ->
                                            enabledPluginKeys = if (checked) {
                                                enabledPluginKeys + entry.key
                                            } else {
                                                enabledPluginKeys - entry.key
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        // Floating overlay row following the finger directly
                        if (draggingToolId != null) {
                            val draggedTool = orderedTools.firstOrNull { it.id == draggingToolId }
                            if (draggedTool != null) {
                                Box(
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(0, floatingItemTop.roundToInt())
                                        }
                                        .fillMaxWidth()
                                        .height(rowHeight)
                                        .graphicsLayer {
                                            scaleX = 1.02f
                                            scaleY = 1.02f
                                        }
                                        .clip(Theme.cornerShape(8.dp))
                                        .background(Morandi.panelHi)
                                        .border(1.dp, Morandi.accent.copy(alpha = 0.6f), Theme.cornerShape(8.dp))
                                        .padding(horizontal = 14.dp)
                                ) {
                                    ToolRowContent(
                                        tool = draggedTool,
                                        vm = vm,
                                        isEnabled = draggedTool in enabledTools,
                                        onToggle = {},
                                        onEditIcon = {},
                                        isPlaceholder = false,
                                        dragHandleModifier = Modifier,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }

                    // Bottom Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RevoTextButton(
                            onClick = { showIconPack = true },
                            modifier = Modifier.weight(1f, fill = false),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(painterResource(R.drawable.ic_import), null, Modifier.size(16.dp))
                                Text(stringResource(R.string.tool_icon_pack_import), fontSize = 13.sp)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(Theme.cornerShape(8.dp))
                                .background(Morandi.accent)
                                .clickable { saveAndClose() }
                                .padding(horizontal = 24.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.common_done),
                                color = Morandi.onAccent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }

    if (showIconPack) {
        ToolIconPackDialog(vm, onDismiss = { showIconPack = false })
    }
    editingIconTool?.let { targetTool ->
        ToolIconEditorDialog(
            tool = targetTool,
            vm = vm,
            onDismiss = { editingIconTool = null },
        )
    }
}

@Composable
private fun ToolRowContent(
    tool: Tool,
    vm: PaintViewModel,
    isEnabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onEditIcon: () -> Unit,
    modifier: Modifier = Modifier,
    isPlaceholder: Boolean = false,
    dragHandleModifier: Modifier = Modifier
) {
    val customIcon = vm.customToolIcons[tool.id]
    Row(
        modifier = modifier
            .graphicsLayer {
                if (isPlaceholder) alpha = 0.25f
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Drag handle (dedicated hit target for instant drag)
        Box(
            modifier = Modifier
                .size(width = 36.dp, height = rowHeight)
                .pointerHoverIcon(PointerIcon.Hand)
                .then(dragHandleModifier)
                .clickable(enabled = false) {},
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_menu),
                contentDescription = stringResource(R.string.tool_customize_drag_reorder),
                tint = Morandi.subText.copy(alpha = 0.6f),
                modifier = Modifier.size(16.dp)
            )
        }

        // Clickable Icon Badge: opens 3-tab icon editor
        val badgeShape = Theme.cornerShape(9.dp)
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(badgeShape)
                .background(
                    if (customIcon != null) Morandi.accent.copy(alpha = 0.14f)
                    else Morandi.panelHi.copy(alpha = 0.7f),
                )
                .border(
                    width = if (customIcon != null) 1.dp else 0.5.dp,
                    color = if (customIcon != null) Morandi.accent.copy(alpha = 0.6f) else Morandi.subText.copy(alpha = 0.2f),
                    shape = badgeShape,
                )
                .clickable(onClick = onEditIcon),
            contentAlignment = Alignment.Center,
        ) {
            ToolIconGlyph(
                tool = tool,
                customIcon = customIcon,
                tint = if (isEnabled) Morandi.accent else Morandi.icon,
                size = 20.dp,
                contentDescription = stringResource(R.string.tool_customize_edit_icon),
                resolveFile = { vm.resolveCustomToolIconFile(it) },
            )
        }

        // Tool Label: clicking here toggles pin visibility
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .noRippleClickable { onToggle(!isEnabled) },
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = tool.displayName,
                color = if (isEnabled) Morandi.text else Morandi.subText,
                fontSize = 14.sp,
                fontWeight = if (isEnabled) FontWeight.Medium else FontWeight.Normal,
            )
        }

        // Switch
        RevoSwitch(
            checked = isEnabled,
            onCheckedChange = onToggle,
            modifier = Modifier.scale(0.85f),
        )
    }
}

@Composable
private fun PluginEntryRow(
    entry: CustomizePluginEntry,
    isEnabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val badgeShape = Theme.cornerShape(9.dp)
    val rowBg by animateColorAsState(
        targetValue = if (isEnabled) Morandi.panel.copy(alpha = 0.35f) else Color.Transparent,
        animationSpec = Motion.colorSpec(),
        label = "plugin_row_bg",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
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

@Composable
private fun QuickActionPill(
    text: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(Theme.cornerShape(6.dp))
            .background(Morandi.panel)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = Morandi.subText,
            fontSize = 11.sp,
            fontWeight = FontWeight.Normal
        )
    }
}
