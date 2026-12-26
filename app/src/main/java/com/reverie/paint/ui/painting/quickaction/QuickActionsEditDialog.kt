/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.quickaction

import com.reverie.paint.ui.components.SliderReadout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.resolveCustomToolIconFile
import com.reverie.paint.model.QuickAction
import com.reverie.paint.model.QuickActionCatalog
import com.reverie.paint.model.QuickActionLayoutMode
import com.reverie.paint.model.QuickActionScrollSpec
import com.reverie.paint.model.ShortcutCategory
import com.reverie.paint.ui.painting.CustomIconEditorDialog
import com.reverie.paint.ui.painting.PaintingIconButton
import com.reverie.paint.ui.painting.PaintingRevoTheme
import com.reverie.paint.ui.painting.panels.CustomIconGlyph
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.paintShape
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoSearchBar
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder
import top.reverienook.revo.ui.revoHover

/**
 * 快捷操作自定义配置弹窗：
 * 1. 自由调整各快捷操作顺序、增删常用/高级动作、自定义图标
 * 2. 切换横向/纵向单排胶囊及 2/3 列网格、文字标签显隐、面板大小
 * 3. 单排/单列模式支持配置最大显示数量（超出启用滚动）与实时效果预览
 */
@Composable
internal fun QuickActionsEditDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    var editingIconActionId by remember { mutableStateOf<String?>(null) }
    PaintingRevoTheme(vm) {
        QuickActionsEditor(vm, onDismiss, onEditIcon = { editingIconActionId = it })
    }

    val targetEditId = editingIconActionId
    if (targetEditId != null) {
        val titleRes = QuickActionCatalog.resolveTitleRes(targetEditId)
        val label = titleRes?.let { stringResource(it) }
            ?: QuickActionCatalog.dynamicAction(targetEditId)?.title ?: targetEditId
        CustomIconEditorDialog(
            targetKey = QuickActionCatalog.customIconKey(targetEditId),
            targetLabel = label,
            defaultIconRes = QuickActionCatalog.resolveDefaultIconRes(targetEditId),
            vm = vm,
            onDismiss = { editingIconActionId = null },
        )
    }
}

@Composable
private fun QuickActionsEditor(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
    onEditIcon: (String) -> Unit,
) {
    val colors = RevoTheme.colors
    val haptic = LocalHapticFeedback.current
    val config = LocalConfiguration.current
    val isWideScreen = config.screenWidthDp >= 640
    val animateItems = RevoTheme.motion != RevoMotion.Off

    var currentActionIds by remember { mutableStateOf(vm.quickActionsConfig.actionIds) }
    var layoutMode by remember { mutableStateOf(vm.quickActionsConfig.layoutMode) }
    var showLabels by remember { mutableStateOf(vm.quickActionsConfig.showLabels) }
    var uiScale by remember { mutableFloatStateOf(vm.quickActionsConfig.uiScale.coerceIn(0.7f, 1.35f)) }
    var maxVisibleCount by remember {
        mutableIntStateOf(QuickActionScrollSpec.clampVisibleCount(vm.quickActionsConfig.maxVisibleCount))
    }
    var selectedTab by remember { mutableIntStateOf(0) }
    var wideActionPoolTab by remember { mutableIntStateOf(0) } // 0 = 基础快捷, 1 = 高级动作

    val availableBasicActions = remember(currentActionIds) {
        QuickAction.entries.filter { it.id !in currentActionIds }
    }

    fun saveAndDismiss() {
        vm.quickActionsConfig = vm.quickActionsConfig.copy(
            actionIds = currentActionIds,
            layoutMode = layoutMode,
            showLabels = showLabels,
            uiScale = uiScale.coerceIn(0.7f, 1.35f),
            maxVisibleCount = QuickActionScrollSpec.clampVisibleCount(maxVisibleCount),
        )
        onDismiss()
    }

    fun moveUp(index: Int) {
        if (index > 0) {
            val list = currentActionIds.toMutableList()
            val item = list.removeAt(index)
            list.add(index - 1, item)
            currentActionIds = list
        }
    }

    fun moveDown(index: Int) {
        if (index < currentActionIds.size - 1) {
            val list = currentActionIds.toMutableList()
            val item = list.removeAt(index)
            list.add(index + 1, item)
            currentActionIds = list
        }
    }

    fun removeAction(actionId: String) {
        if (currentActionIds.size > 1) {
            currentActionIds = currentActionIds.filter { it != actionId }
        }
    }

    fun addActionId(actionId: String) {
        if (actionId !in currentActionIds) {
            currentActionIds = currentActionIds + actionId
        }
    }

    fun resetDefaults() {
        currentActionIds = QuickAction.DEFAULT_ACTIONS.map { it.id }
        layoutMode = QuickActionLayoutMode.COLUMN
        showLabels = false
        uiScale = 1.0f
        maxVisibleCount = QuickActionScrollSpec.DEFAULT_MAX_VISIBLE
    }

    fun addAllBasicActions() {
        val merged = currentActionIds.toMutableList()
        QuickAction.entries.forEach { if (it.id !in merged) merged.add(it.id) }
        currentActionIds = merged
    }

    Dialog(
        onDismissRequest = { saveAndDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.scrim.copy(alpha = 0.52f))
                .clickable { saveAndDismiss() },
            contentAlignment = Alignment.Center,
        ) {
            val dialogShape = PaintCornerShape(RevoTheme.corners.panel)
            Column(
                modifier = Modifier
                    .widthIn(max = if (isWideScreen) 660.dp else 460.dp)
                    .fillMaxWidth(0.92f)
                    .heightIn(max = if (isWideScreen) 560.dp else 620.dp)
                    .clip(dialogShape)
                    .background(colors.panel)
                    .glassBorder(dialogShape)
                    .clickable(enabled = false) {}
                    .padding(20.dp),
            ) {
                // ---- 1. 顶部标题栏 ----
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RevoTheme.corners.paintShape(10.dp))
                                .background(colors.accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_shortcut),
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column {
                            Text(
                                text = stringResource(R.string.quick_action_edit),
                                color = colors.text,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.quick_action_edit_desc),
                                color = colors.subText,
                                fontSize = 12.sp,
                            )
                        }
                    }

                    PaintingIconButton(
                        R.drawable.ic_x,
                        stringResource(R.string.common_close),
                        onClick = ::saveAndDismiss,
                        modifier = Modifier.background(colors.panelHi, CircleShape),
                        size = 30.dp,
                        iconSize = 16.dp,
                        tint = colors.text,
                    )
                }

                Spacer(Modifier.height(16.dp))

                // ---- 2. 主体内容区 ----
                if (isWideScreen) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        // 左侧栏：样式设置与实时效果预览
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            QuickActionsStyleSection(
                                layoutMode = layoutMode,
                                onLayoutModeChange = { layoutMode = it },
                                showLabels = showLabels,
                                onShowLabelsChange = { showLabels = it },
                                uiScale = uiScale,
                                onUiScaleChange = { uiScale = it },
                                maxVisibleCount = maxVisibleCount,
                                onMaxVisibleCountChange = {
                                    maxVisibleCount = QuickActionScrollSpec.clampVisibleCount(it)
                                },
                            )

                            Text(
                                text = stringResource(R.string.quick_action_preview),
                                color = colors.text,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )

                            QuickActionsPreviewCard(
                                vm = vm,
                                actionIds = currentActionIds,
                                layoutMode = layoutMode,
                                showLabels = showLabels,
                                uiScale = uiScale,
                                maxVisibleCount = maxVisibleCount,
                                modifier = Modifier.heightIn(min = 120.dp),
                            )
                        }

                        // 右侧栏：已启用快捷操作列表与添加更多操作池
                        Column(
                            modifier = Modifier
                                .weight(1.35f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ActionTabs(
                                    labels = listOf(
                                        "${stringResource(R.string.quick_action_active_list)} (${currentActionIds.size})",
                                        stringResource(R.string.quick_action_tab_advanced),
                                    ),
                                    selected = wideActionPoolTab,
                                    onSelect = { wideActionPoolTab = it },
                                    modifier = Modifier.weight(1f).padding(end = 8.dp).height(28.dp),
                                )

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.quick_action_reset_default),
                                        color = colors.subText,
                                        fontSize = 11.sp,
                                        modifier = Modifier
                                            .clip(RevoTheme.corners.paintShape(6.dp))
                                            .background(colors.panelHi)
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                resetDefaults()
                                            }
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    )

                                    if (wideActionPoolTab == 0 && availableBasicActions.isNotEmpty()) {
                                        Text(
                                            text = stringResource(R.string.quick_action_add_all),
                                            color = colors.accent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier
                                                .clip(RevoTheme.corners.paintShape(6.dp))
                                                .background(colors.accent.copy(alpha = 0.12f))
                                                .clickable {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    addAllBasicActions()
                                                }
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }

                            if (wideActionPoolTab == 0) {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    itemsIndexed(currentActionIds, key = { _, id -> id }) { index, actionId ->
                                        ActiveActionRow(
                                            vm = vm,
                                            index = index,
                                            actionId = actionId,
                                            isFirst = index == 0,
                                            isLast = index == currentActionIds.size - 1,
                                            canRemove = currentActionIds.size > 1,
                                            onMoveUp = { moveUp(index) },
                                            onMoveDown = { moveDown(index) },
                                            onEditIcon = { onEditIcon(actionId) },
                                            onRemove = { removeAction(actionId) },
                                            modifier = if (animateItems) Modifier.animateItem() else Modifier,
                                        )
                                    }

                                    if (availableBasicActions.isNotEmpty()) {
                                        item {
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = "${stringResource(R.string.quick_action_available_list)} (${availableBasicActions.size})",
                                                color = colors.subText,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.padding(vertical = 4.dp),
                                            )
                                        }

                                        item {
                                            FlowRow(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                availableBasicActions.forEach { action ->
                                                    AvailableActionChip(
                                                        actionId = action.id,
                                                        onAdd = { addActionId(action.id) },
                                                    )
                                                }
                                                QuickActionCatalog.dynamicActions()
                                                    .filter { it.id !in currentActionIds }
                                                    .forEach { dyn ->
                                                        AvailableActionChip(
                                                            actionId = dyn.id,
                                                            onAdd = { addActionId(dyn.id) },
                                                        )
                                                    }
                                            }
                                        }
                                    }
                                }
                            } else {
                                AdvancedActionsBrowser(
                                    currentActionIds = currentActionIds,
                                    onAddActionId = ::addActionId,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                )
                            }
                        }
                    }
                } else {
                    ActionTabs(
                        labels = listOf(
                            "${stringResource(R.string.quick_action_tab_actions)} (${currentActionIds.size})",
                            stringResource(R.string.quick_action_tab_advanced),
                            stringResource(R.string.quick_action_tab_style),
                        ),
                        selected = selectedTab,
                        onSelect = { selectedTab = it },
                        modifier = Modifier.fillMaxWidth().height(34.dp),
                    )

                    Spacer(Modifier.height(12.dp))

                    when (selectedTab) {
                        0 -> {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${stringResource(R.string.quick_action_active_list)} (${currentActionIds.size})",
                                        color = colors.text,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    )

                                    Text(
                                        text = stringResource(R.string.quick_action_reset_default),
                                        color = colors.subText,
                                        fontSize = 11.sp,
                                        modifier = Modifier
                                            .clip(RevoTheme.corners.paintShape(6.dp))
                                            .background(colors.panelHi)
                                            .clickable { resetDefaults() }
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }

                                Spacer(Modifier.height(8.dp))

                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    itemsIndexed(currentActionIds, key = { _, id -> id }) { index, actionId ->
                                        ActiveActionRow(
                                            vm = vm,
                                            index = index,
                                            actionId = actionId,
                                            isFirst = index == 0,
                                            isLast = index == currentActionIds.size - 1,
                                            canRemove = currentActionIds.size > 1,
                                            onMoveUp = { moveUp(index) },
                                            onMoveDown = { moveDown(index) },
                                            onEditIcon = { onEditIcon(actionId) },
                                            onRemove = { removeAction(actionId) },
                                            modifier = if (animateItems) Modifier.animateItem() else Modifier,
                                        )
                                    }

                                    if (availableBasicActions.isNotEmpty()) {
                                        item {
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = "${stringResource(R.string.quick_action_available_list)} (${availableBasicActions.size})",
                                                color = colors.subText,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.padding(vertical = 4.dp),
                                            )
                                        }

                                        item {
                                            FlowRow(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                availableBasicActions.forEach { action ->
                                                    AvailableActionChip(
                                                        actionId = action.id,
                                                        onAdd = { addActionId(action.id) },
                                                    )
                                                }
                                                QuickActionCatalog.dynamicActions()
                                                    .filter { it.id !in currentActionIds }
                                                    .forEach { dyn ->
                                                        AvailableActionChip(
                                                            actionId = dyn.id,
                                                            onAdd = { addActionId(dyn.id) },
                                                        )
                                                    }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        1 -> {
                            AdvancedActionsBrowser(
                                currentActionIds = currentActionIds,
                                onAddActionId = ::addActionId,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            )
                        }
                        else -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                QuickActionsStyleSection(
                                    layoutMode = layoutMode,
                                    onLayoutModeChange = { layoutMode = it },
                                    showLabels = showLabels,
                                    onShowLabelsChange = { showLabels = it },
                                    uiScale = uiScale,
                                    onUiScaleChange = { uiScale = it },
                                    maxVisibleCount = maxVisibleCount,
                                    onMaxVisibleCountChange = {
                                        maxVisibleCount = QuickActionScrollSpec.clampVisibleCount(it)
                                    },
                                )

                                Text(
                                    text = stringResource(R.string.quick_action_preview),
                                    color = colors.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                )

                                QuickActionsPreviewCard(
                                    vm = vm,
                                    actionIds = currentActionIds,
                                    layoutMode = layoutMode,
                                    showLabels = showLabels,
                                    uiScale = uiScale,
                                    maxVisibleCount = maxVisibleCount,
                                    modifier = Modifier.heightIn(min = 120.dp),
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // ---- 3. 底部完成栏 ----
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.quick_action_enabled_count, currentActionIds.size),
                        color = colors.subText,
                        fontSize = 12.sp,
                    )

                    RevoTextButton(onClick = ::saveAndDismiss, primary = true) {
                        Text(
                            text = stringResource(R.string.quick_action_done),
                            modifier = Modifier.padding(horizontal = 8.dp),
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionTabs(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    RevoSegmentedBar(
        count = labels.size,
        selectedIndex = selected,
        onSelect = onSelect,
        modifier = modifier,
        trackCornerRadius = RevoTheme.corners.sm,
        pillCornerRadius = 6.dp * RevoTheme.corners.scale,
        trackPadding = 2.dp,
    ) { index, active ->
        Text(
            text = labels[index],
            color = if (active) colors.onAccent else colors.subText,
            fontSize = 11.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun AdvancedActionsBrowser(
    currentActionIds: List<String>,
    onAddActionId: (String) -> Unit,
    modifier: Modifier = Modifier,
    additionalActionIds: List<String> = emptyList(),
) {
    val colors = RevoTheme.colors
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<ShortcutCategory?>(null) }
    val query = searchQuery.trim().lowercase()

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RevoSearchBar(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = stringResource(R.string.quick_action_search_hint),
            clearDescription = stringResource(R.string.clear),
            modifier = Modifier.height(34.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ActionCategory(
                title = stringResource(R.string.quick_action_all_categories),
                selected = selectedCategory == null,
                onClick = { selectedCategory = null },
            )
            QuickActionCatalog.advancedCategories.forEach { category ->
                ActionCategory(
                    title = stringResource(category.titleRes),
                    selected = selectedCategory == category,
                    onClick = { selectedCategory = category },
                )
            }
        }

        val ids = remember(selectedCategory, additionalActionIds, currentActionIds) {
            QuickActionCatalog.availableActionIds(selectedCategory, currentActionIds, additionalActionIds)
        }
        val available = ids.mapNotNull { id ->
            val titleRes = QuickActionCatalog.resolveShortcut(id)?.nameRes ?: QuickActionCatalog.resolveTitleRes(id)
            val title = titleRes?.let { stringResource(it) } ?: QuickActionCatalog.dynamicAction(id)?.title ?: id
            if (query.isEmpty() || title.contains(query, true) || id.contains(query, true)) id to title else null
        }

        val resultsState = rememberLazyListState()
        LaunchedEffect(query, selectedCategory) { resultsState.scrollToItem(0) }
        LazyColumn(
            state = resultsState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (available.isEmpty()) {
                item {
                    Text(stringResource(R.string.shortcut_search_empty), color = colors.subText, fontSize = 12.sp)
                }
            }
            items(available.size, key = { idx -> available[idx].first }) { idx ->
                val (id, title) = available[idx]
                val def = QuickActionCatalog.resolveShortcut(id)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RevoTheme.corners.paintShape(10.dp))
                        .background(colors.panelHi)
                        .glassBorder(RevoTheme.corners.paintShape(10.dp))
                        .revoHover()
                        .clickable { onAddActionId(id) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            color = colors.text,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = when {
                                def != null -> "${stringResource(def.category.titleRes)} · " +
                                    stringResource(def.section.titleRes)
                                QuickActionCatalog.dynamicAction(id) != null ->
                                    stringResource(R.string.shortcut_cat_plugins)
                                else -> stringResource(R.string.quick_action_available_list)
                            },
                            color = colors.subText,
                            fontSize = 10.5.sp,
                        )
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_plus),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionCategory(title: String, selected: Boolean, onClick: () -> Unit) {
    val colors = RevoTheme.colors
    val shape = PaintCornerShape(RevoTheme.corners.sm)
    Text(
        text = title,
        color = if (selected) colors.onAccent else colors.subText,
        fontSize = 11.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .clip(shape)
            .background(if (selected) colors.accent else colors.panelHi)
            .revoHover(enabled = !selected)
            .selectable(selected = selected, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

/**
 * 实时效果缩略预览卡片
 */
@Composable
private fun QuickActionsPreviewCard(
    vm: PaintViewModel,
    actionIds: List<String>,
    layoutMode: QuickActionLayoutMode,
    showLabels: Boolean,
    uiScale: Float = 1.0f,
    maxVisibleCount: Int = QuickActionScrollSpec.DEFAULT_MAX_VISIBLE,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    val corners = RevoTheme.corners
    val windowShape = remember(layoutMode, corners) {
        when (layoutMode) {
            QuickActionLayoutMode.ROW, QuickActionLayoutMode.COLUMN -> corners.paintShape(16.dp)
            QuickActionLayoutMode.GRID_2, QuickActionLayoutMode.GRID_3 -> corners.paintShape(14.dp)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RevoTheme.corners.paintShape(14.dp))
            .background(colors.panelHi)
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(windowShape)
                .background(colors.panel)
                .padding((4f * uiScale).dp),
        ) {
            val previewGap = (3f * uiScale).dp
            when (layoutMode) {
                QuickActionLayoutMode.ROW -> {
                    val cap = minOf(
                        QuickActionScrollSpec.clampVisibleCount(maxVisibleCount),
                        if (showLabels) 4 else 8,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(previewGap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        actionIds.take(cap).forEach { actionId ->
                            MiniActionItem(vm, actionId, showLabels, uiScale)
                        }
                        if (actionIds.size > cap) {
                            Text(
                                text = "+${actionIds.size - cap}",
                                color = colors.subText,
                                fontSize = (9f * uiScale).sp,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                    }
                }
                QuickActionLayoutMode.COLUMN -> {
                    val cap = minOf(
                        QuickActionScrollSpec.clampVisibleCount(maxVisibleCount),
                        6,
                    )
                    Column(
                        verticalArrangement = Arrangement.spacedBy(previewGap),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        actionIds.take(cap).forEach { actionId ->
                            MiniActionItem(vm, actionId, showLabels, uiScale)
                        }
                        if (actionIds.size > cap) {
                            Text(
                                text = "+${actionIds.size - cap}",
                                color = colors.subText,
                                fontSize = (9f * uiScale).sp,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                    }
                }
                QuickActionLayoutMode.GRID_2 -> {
                    val chunks = actionIds.take(6).chunked(2)
                    Column(verticalArrangement = Arrangement.spacedBy(previewGap)) {
                        chunks.forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(previewGap)) {
                                row.forEach { actionId ->
                                    MiniActionItem(vm, actionId, showLabels, uiScale)
                                }
                            }
                        }
                    }
                }
                QuickActionLayoutMode.GRID_3 -> {
                    val chunks = actionIds.take(6).chunked(3)
                    Column(verticalArrangement = Arrangement.spacedBy(previewGap)) {
                        chunks.forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(previewGap)) {
                                row.forEach { actionId ->
                                    MiniActionItem(vm, actionId, showLabels, uiScale)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniActionItem(
    vm: PaintViewModel,
    actionId: String,
    showLabel: Boolean,
    uiScale: Float = 1.0f,
) {
    val colors = RevoTheme.colors
    val titleRes = QuickActionCatalog.resolveTitleRes(actionId)
    val label = titleRes?.let { stringResource(it) }
        ?: QuickActionCatalog.dynamicAction(actionId)?.title ?: actionId
    val defaultIconRes = QuickActionCatalog.resolveDefaultIconRes(actionId)
    val customIcon = vm.customToolIcons[QuickActionCatalog.customIconKey(actionId)]
    if (showLabel) {
        Row(
            modifier = Modifier
                .clip(RevoTheme.corners.paintShape((5f * uiScale).dp))
                .background(colors.panelHi)
                .padding(horizontal = (4f * uiScale).dp, vertical = (2f * uiScale).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((3f * uiScale).dp),
        ) {
            CustomIconGlyph(
                defaultIconRes = defaultIconRes,
                fallbackLabel = label,
                customIcon = customIcon,
                tint = colors.text,
                size = (11f * uiScale).dp,
                contentDescription = label,
                resolveFile = { vm.resolveCustomToolIconFile(it) },
            )
            Text(
                text = label,
                color = colors.text,
                fontSize = (8f * uiScale).sp,
                maxLines = 1,
            )
        }
    } else {
        Box(
            modifier = Modifier
                .size((24f * uiScale).dp)
                .clip(RevoTheme.corners.paintShape((6f * uiScale).dp))
                .background(colors.panelHi),
            contentAlignment = Alignment.Center,
        ) {
            CustomIconGlyph(
                defaultIconRes = defaultIconRes,
                fallbackLabel = label,
                customIcon = customIcon,
                tint = colors.text,
                size = (13f * uiScale).dp,
                contentDescription = label,
                resolveFile = { vm.resolveCustomToolIconFile(it) },
            )
        }
    }
}

/**
 * 样式设置卡片 (排布模式选择器 + 单排/单列最大显示数量 + 标签开关 + 面板缩放)
 */
@Composable
private fun QuickActionsStyleSection(
    layoutMode: QuickActionLayoutMode,
    onLayoutModeChange: (QuickActionLayoutMode) -> Unit,
    showLabels: Boolean,
    onShowLabelsChange: (Boolean) -> Unit,
    uiScale: Float,
    onUiScaleChange: (Float) -> Unit,
    maxVisibleCount: Int,
    onMaxVisibleCountChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.quick_action_layout_title),
            color = colors.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )

        // 4 档排布模式：两列并排，整齐紧凑
        val chunks = QuickActionLayoutMode.entries.chunked(2)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            chunks.forEach { rowModes ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    rowModes.forEach { mode ->
                        val isSelected = layoutMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                                .clip(PaintCornerShape(RevoTheme.corners.sm))
                                .background(if (isSelected) colors.accent else colors.panelHi)
                                .glassBorder(PaintCornerShape(RevoTheme.corners.sm))
                                .revoHover(enabled = !isSelected)
                                .clickable { onLayoutModeChange(mode) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(mode.labelRes),
                                color = if (isSelected) colors.onAccent else colors.subText,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
        }

        // 仅在横向单排或纵向单列模式下显示“面板最大长度（显示数量）”卡片
        if (layoutMode == QuickActionLayoutMode.ROW || layoutMode == QuickActionLayoutMode.COLUMN) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RevoTheme.corners.paintShape(10.dp))
                    .background(colors.bg.copy(alpha = 0.45f))
                    .glassBorder(RevoTheme.corners.paintShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.quick_action_max_length),
                    color = colors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.quick_action_max_length_desc),
                        color = colors.subText,
                        fontSize = 10.5.sp,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .clip(PaintCornerShape(RevoTheme.corners.sm))
                            .background(colors.panelHi)
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    ) {
                        RevoIconButton(
                            description = stringResource(R.string.common_decrease),
                            onClick = { onMaxVisibleCountChange(maxVisibleCount - 1) },
                            enabled = maxVisibleCount > QuickActionScrollSpec.MIN_VISIBLE,
                            size = 24.dp,
                            iconSize = 14.dp,
                            tint = colors.text,
                        ) { tint, size ->
                            Icon(Icons.Rounded.Remove, null, Modifier.size(size), tint = tint)
                        }

                        Text(
                            text = pluralStringResource(R.plurals.quick_action_count_format, maxVisibleCount, maxVisibleCount),
                            color = colors.accent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )

                        RevoIconButton(
                            description = stringResource(R.string.common_increase),
                            onClick = { onMaxVisibleCountChange(maxVisibleCount + 1) },
                            enabled = maxVisibleCount < QuickActionScrollSpec.MAX_VISIBLE,
                            size = 24.dp,
                            iconSize = 14.dp,
                            tint = colors.text,
                        ) { tint, size ->
                            Icon(Icons.Rounded.Add, null, Modifier.size(size), tint = tint)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    QuickActionScrollSpec.PRESET_LIMITS.forEach { limit ->
                        val isSel = maxVisibleCount == limit
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RevoTheme.corners.paintShape(7.dp))
                                .background(if (isSel) colors.accent else colors.panelHi)
                                .clickable { onMaxVisibleCountChange(limit) }
                                .padding(vertical = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "$limit",
                                color = if (isSel) colors.onAccent else colors.subText,
                                fontSize = 11.sp,
                                fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
        }

        // 显示文字标签切换
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RevoTheme.corners.paintShape(10.dp))
                .background(colors.bg.copy(alpha = 0.45f))
                .glassBorder(RevoTheme.corners.paintShape(10.dp))
                .toggleable(showLabels, role = Role.Switch, onValueChange = onShowLabelsChange)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.quick_action_show_labels),
                color = colors.text,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
            RevoSwitch(
                checked = showLabels,
                onCheckedChange = onShowLabelsChange,
                modifier = Modifier.focusProperties { canFocus = false }.clearAndSetSemantics {},
            )
        }

        // 快捷操作面板独立 UI 缩放滑块
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RevoTheme.corners.paintShape(10.dp))
                .background(colors.bg.copy(alpha = 0.45f))
                .glassBorder(RevoTheme.corners.paintShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.quick_action_ui_scale),
                    color = colors.text,
                    fontSize = 12.sp,
                )
                SliderReadout("${(uiScale * 100).toInt()}%", uiScale * 100f, 70f..135f, "%", 0) {
                    onUiScaleChange(it / 100f)
                }
            }
            RevoSlider(
                value = uiScale,
                onValueChange = onUiScaleChange,
                valueRange = 0.7f..1.35f,
                modifier = Modifier.fillMaxWidth().height(20.dp),
            )
        }
    }
}

@Composable
private fun ActiveActionRow(
    vm: PaintViewModel,
    index: Int,
    actionId: String,
    isFirst: Boolean,
    isLast: Boolean,
    canRemove: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onEditIcon: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    val haptic = LocalHapticFeedback.current
    val titleRes = QuickActionCatalog.resolveTitleRes(actionId)
    val label = titleRes?.let { stringResource(it) }
        ?: QuickActionCatalog.dynamicAction(actionId)?.title ?: actionId
    val defaultIconRes = QuickActionCatalog.resolveDefaultIconRes(actionId)
    val customIcon = vm.customToolIcons[QuickActionCatalog.customIconKey(actionId)]

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RevoTheme.corners.paintShape(10.dp))
            .background(colors.panelHi)
            .glassBorder(RevoTheme.corners.paintShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // 左侧：序号角标 + 图标 + 操作名称
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(colors.panel),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${index + 1}",
                    color = colors.subText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RevoTheme.corners.paintShape(7.dp))
                    .background(colors.panel)
                    .clickable { onEditIcon() },
                contentAlignment = Alignment.Center,
            ) {
                CustomIconGlyph(
                    defaultIconRes = defaultIconRes,
                    fallbackLabel = label,
                    customIcon = customIcon,
                    tint = colors.accent,
                    size = 16.dp,
                    contentDescription = label,
                    resolveFile = { vm.resolveCustomToolIconFile(it) },
                )
            }

            Text(
                text = label,
                color = colors.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }

        // 右侧：编辑图标、上移、下移与移除按钮
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            val face = Modifier.background(colors.panel, RevoTheme.corners.paintShape(6.dp))
            PaintingIconButton(
                R.drawable.ic_palette,
                stringResource(R.string.quick_action_edit_icon),
                onClick = onEditIcon,
                modifier = face,
                size = 26.dp,
                iconSize = 13.dp,
                tint = colors.subText,
            )
            PaintingIconButton(
                R.drawable.ic_arrow_up,
                stringResource(R.string.canvas_edit_move_up, label),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onMoveUp()
                },
                enabled = !isFirst,
                modifier = if (isFirst) Modifier else face,
                size = 26.dp,
                iconSize = 14.dp,
                tint = if (isFirst) colors.subText else colors.text,
            )
            PaintingIconButton(
                R.drawable.ic_arrow_down,
                stringResource(R.string.canvas_edit_move_down, label),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onMoveDown()
                },
                enabled = !isLast,
                modifier = if (isLast) Modifier else face,
                size = 26.dp,
                iconSize = 14.dp,
                tint = if (isLast) colors.subText else colors.text,
            )
            Spacer(Modifier.width(3.dp))
            PaintingIconButton(
                R.drawable.ic_trash,
                stringResource(R.string.canvas_edit_remove, label),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onRemove()
                },
                enabled = canRemove,
                modifier = if (canRemove) face else Modifier,
                size = 26.dp,
                iconSize = 14.dp,
                tint = if (canRemove) colors.error else colors.subText,
            )
        }
    }
}

@Composable
internal fun AvailableActionChip(
    actionId: String,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    val haptic = LocalHapticFeedback.current
    val titleRes = QuickActionCatalog.resolveTitleRes(actionId)
    val label = titleRes?.let { stringResource(it) }
        ?: QuickActionCatalog.dynamicAction(actionId)?.title ?: actionId
    val iconRes = QuickActionCatalog.resolveDefaultIconRes(actionId) ?: R.drawable.ic_shortcut

    Row(
        modifier = modifier
            .clip(PaintCornerShape(RevoTheme.corners.sm))
            .background(colors.panelHi)
            .glassBorder(PaintCornerShape(RevoTheme.corners.sm))
            .revoHover()
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onAdd()
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = colors.subText,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            color = colors.text,
            fontSize = 11.sp,
        )
        Icon(
            painter = painterResource(R.drawable.ic_plus),
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(12.dp),
        )
    }
}
