/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.quickaction

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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
import com.reverie.paint.ui.components.ReSlider
import com.reverie.paint.ui.components.ReSwitch
import com.reverie.paint.ui.painting.CustomIconEditorDialog
import com.reverie.paint.ui.painting.panels.CustomIconGlyph
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.glassBorder
import androidx.compose.ui.res.pluralStringResource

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
    val haptic = LocalHapticFeedback.current
    val config = LocalConfiguration.current
    val isWideScreen = config.screenWidthDp >= 640

    var currentActionIds by remember { mutableStateOf(vm.quickActionsConfig.actionIds) }
    var layoutMode by remember { mutableStateOf(vm.quickActionsConfig.layoutMode) }
    var showLabels by remember { mutableStateOf(vm.quickActionsConfig.showLabels) }
    var uiScale by remember { mutableFloatStateOf(vm.quickActionsConfig.uiScale.coerceIn(0.7f, 1.35f)) }
    var maxVisibleCount by remember {
        mutableIntStateOf(QuickActionScrollSpec.clampVisibleCount(vm.quickActionsConfig.maxVisibleCount))
    }
    var selectedTab by remember { mutableIntStateOf(0) }
    var wideActionPoolTab by remember { mutableIntStateOf(0) } // 0 = 基础快捷, 1 = 高级动作
    var editingIconActionId by remember { mutableStateOf<String?>(null) }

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
                .background(Color.Black.copy(alpha = 0.52f))
                .clickable { saveAndDismiss() },
            contentAlignment = Alignment.Center,
        ) {
            val dialogShape = Theme.cornerShape(20.dp)
            Column(
                modifier = Modifier
                    .widthIn(max = if (isWideScreen) 660.dp else 460.dp)
                    .fillMaxWidth(0.92f)
                    .heightIn(max = if (isWideScreen) 560.dp else 620.dp)
                    .clip(dialogShape)
                    .background(Morandi.panel)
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
                                .clip(Theme.cornerShape(10.dp))
                                .background(Morandi.accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_shortcut),
                                contentDescription = null,
                                tint = Morandi.accent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column {
                            Text(
                                text = stringResource(R.string.quick_action_edit),
                                color = Morandi.text,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.quick_action_edit_desc),
                                color = Morandi.subText,
                                fontSize = 12.sp,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Morandi.panelHi)
                            .clickable { saveAndDismiss() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_x),
                            contentDescription = "Close",
                            tint = Morandi.text,
                            modifier = Modifier.size(16.dp),
                        )
                    }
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
                                color = Morandi.text,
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
                                Row(
                                    modifier = Modifier
                                        .clip(Theme.cornerShape(8.dp))
                                        .background(Morandi.panelHi)
                                        .padding(2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    listOf(
                                        "${stringResource(R.string.quick_action_active_list)} (${currentActionIds.size})",
                                        stringResource(R.string.quick_action_tab_advanced),
                                    ).forEachIndexed { tabIdx, label ->
                                        Box(
                                            modifier = Modifier
                                                .clip(Theme.cornerShape(6.dp))
                                                .background(if (wideActionPoolTab == tabIdx) Morandi.accent else Color.Transparent)
                                                .clickable { wideActionPoolTab = tabIdx }
                                                .padding(horizontal = 10.dp, vertical = 4.dp),
                                        ) {
                                            Text(
                                                text = label,
                                                color = if (wideActionPoolTab == tabIdx) Morandi.onAccent else Morandi.subText,
                                                fontSize = 11.5.sp,
                                                fontWeight = if (wideActionPoolTab == tabIdx) FontWeight.SemiBold else FontWeight.Normal,
                                            )
                                        }
                                    }
                                }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.quick_action_reset_default),
                                        color = Morandi.subText,
                                        fontSize = 11.sp,
                                        modifier = Modifier
                                            .clip(Theme.cornerShape(6.dp))
                                            .background(Morandi.panelHi)
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                resetDefaults()
                                            }
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    )

                                    if (wideActionPoolTab == 0 && availableBasicActions.isNotEmpty()) {
                                        Text(
                                            text = stringResource(R.string.quick_action_add_all),
                                            color = Morandi.accent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier
                                                .clip(Theme.cornerShape(6.dp))
                                                .background(Morandi.accent.copy(alpha = 0.12f))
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
                                            onEditIcon = { editingIconActionId = actionId },
                                            onRemove = { removeAction(actionId) },
                                            modifier = Modifier.animateItem(),
                                        )
                                    }

                                    if (availableBasicActions.isNotEmpty()) {
                                        item {
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = "${stringResource(R.string.quick_action_available_list)} (${availableBasicActions.size})",
                                                color = Morandi.subText,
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
                    // ---- 手机/窄屏分段 Tab 布局 ----
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clip(Theme.cornerShape(9.dp))
                            .background(Morandi.panelHi)
                            .padding(2.dp),
                    ) {
                        listOf(
                            "${stringResource(R.string.quick_action_tab_actions)} (${currentActionIds.size})",
                            stringResource(R.string.quick_action_tab_advanced),
                            stringResource(R.string.quick_action_tab_style),
                        ).forEachIndexed { tabIdx, label ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(Theme.cornerShape(7.dp))
                                    .background(if (selectedTab == tabIdx) Morandi.accent else Color.Transparent)
                                    .clickable { selectedTab = tabIdx },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    color = if (selectedTab == tabIdx) Morandi.onAccent else Morandi.subText,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selectedTab == tabIdx) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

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
                                        color = Morandi.text,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    )

                                    Text(
                                        text = stringResource(R.string.quick_action_reset_default),
                                        color = Morandi.subText,
                                        fontSize = 11.sp,
                                        modifier = Modifier
                                            .clip(Theme.cornerShape(6.dp))
                                            .background(Morandi.panelHi)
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
                                            onEditIcon = { editingIconActionId = actionId },
                                            onRemove = { removeAction(actionId) },
                                            modifier = Modifier.animateItem(),
                                        )
                                    }

                                    if (availableBasicActions.isNotEmpty()) {
                                        item {
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = "${stringResource(R.string.quick_action_available_list)} (${availableBasicActions.size})",
                                                color = Morandi.subText,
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
                                    color = Morandi.text,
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
                        color = Morandi.subText,
                        fontSize = 12.sp,
                    )

                    Box(
                        modifier = Modifier
                            .clip(Theme.cornerShape(10.dp))
                            .background(Morandi.accent)
                            .clickable { saveAndDismiss() }
                            .padding(horizontal = 24.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.quick_action_done),
                            color = Morandi.onAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }

    val targetEditId = editingIconActionId
    if (targetEditId != null) {
        val titleRes = QuickActionCatalog.resolveTitleRes(targetEditId)
        val label = if (titleRes != null) stringResource(titleRes) else (QuickActionCatalog.dynamicAction(targetEditId)?.title ?: targetEditId)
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
internal fun AdvancedActionsBrowser(
    currentActionIds: List<String>,
    onAddActionId: (String) -> Unit,
    modifier: Modifier = Modifier,
    additionalActionIds: List<String> = emptyList(),
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<ShortcutCategory?>(null) }
    val query = searchQuery.trim().lowercase()

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clip(Theme.cornerShape(9.dp))
                .background(Morandi.panelHi)
                .border(1.dp, Morandi.hairline, Theme.cornerShape(9.dp))
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (searchQuery.isEmpty()) {
                Text(
                    text = stringResource(R.string.quick_action_search_hint),
                    color = Morandi.subText,
                    fontSize = 12.sp,
                )
            }
            BasicTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = Morandi.text, fontSize = 12.5.sp),
                cursorBrush = SolidColor(Morandi.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val allSelected = selectedCategory == null
            Box(
                modifier = Modifier
                    .clip(Theme.cornerShape(8.dp))
                    .background(if (allSelected) Morandi.accent else Morandi.panelHi)
                    .clickable { selectedCategory = null }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    text = stringResource(R.string.quick_action_all_categories),
                    color = if (allSelected) Morandi.onAccent else Morandi.subText,
                    fontSize = 11.sp,
                    fontWeight = if (allSelected) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
            QuickActionCatalog.advancedCategories.forEach { cat ->
                val catSelected = selectedCategory == cat
                Box(
                    modifier = Modifier
                        .clip(Theme.cornerShape(8.dp))
                        .background(if (catSelected) Morandi.accent else Morandi.panelHi)
                        .clickable { selectedCategory = cat }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = stringResource(cat.titleRes),
                        color = if (catSelected) Morandi.onAccent else Morandi.subText,
                        fontSize = 11.sp,
                        fontWeight = if (catSelected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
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
                    Text(stringResource(R.string.shortcut_search_empty), color = Morandi.subText, fontSize = 12.sp)
                }
            }
            items(available.size, key = { idx -> available[idx].first }) { idx ->
                val (id, title) = available[idx]
                val def = QuickActionCatalog.resolveShortcut(id)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Theme.cornerShape(10.dp))
                        .background(Morandi.panelHi)
                        .border(1.dp, Morandi.hairline, Theme.cornerShape(10.dp))
                        .clickable { onAddActionId(id) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            color = Morandi.text,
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
                            color = Morandi.subText,
                            fontSize = 10.5.sp,
                        )
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_plus),
                        contentDescription = null,
                        tint = Morandi.accent,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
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
    val corners = Theme.corners
    val windowShape = remember(layoutMode, corners) {
        when (layoutMode) {
            QuickActionLayoutMode.ROW, QuickActionLayoutMode.COLUMN -> corners.shape(16.dp)
            QuickActionLayoutMode.GRID_2, QuickActionLayoutMode.GRID_3 -> corners.shape(14.dp)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(Theme.cornerShape(14.dp))
            .background(Morandi.panelHi)
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(windowShape)
                .background(Morandi.panel)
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
                                color = Morandi.subText,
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
                                color = Morandi.subText,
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
    val titleRes = QuickActionCatalog.resolveTitleRes(actionId)
    val label = if (titleRes != null) stringResource(titleRes) else (QuickActionCatalog.dynamicAction(actionId)?.title ?: actionId)
    val defaultIconRes = QuickActionCatalog.resolveDefaultIconRes(actionId)
    val customIcon = vm.customToolIcons[QuickActionCatalog.customIconKey(actionId)]
    if (showLabel) {
        Row(
            modifier = Modifier
                .clip(Theme.cornerShape((5f * uiScale).dp))
                .background(Morandi.panelHi)
                .padding(horizontal = (4f * uiScale).dp, vertical = (2f * uiScale).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((3f * uiScale).dp),
        ) {
            CustomIconGlyph(
                defaultIconRes = defaultIconRes,
                fallbackLabel = label,
                customIcon = customIcon,
                tint = Morandi.text,
                size = (11f * uiScale).dp,
                contentDescription = label,
                resolveFile = { vm.resolveCustomToolIconFile(it) },
            )
            Text(
                text = label,
                color = Morandi.text,
                fontSize = (8f * uiScale).sp,
                maxLines = 1,
            )
        }
    } else {
        Box(
            modifier = Modifier
                .size((24f * uiScale).dp)
                .clip(Theme.cornerShape((6f * uiScale).dp))
                .background(Morandi.panelHi),
            contentAlignment = Alignment.Center,
        ) {
            CustomIconGlyph(
                defaultIconRes = defaultIconRes,
                fallbackLabel = label,
                customIcon = customIcon,
                tint = Morandi.text,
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
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.quick_action_layout_title),
            color = Morandi.text,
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
                                .clip(Theme.cornerShape(8.dp))
                                .background(if (isSelected) Morandi.accent else Morandi.panelHi)
                                .border(
                                    1.dp,
                                    if (isSelected) Morandi.accent else Morandi.hairline,
                                    Theme.cornerShape(8.dp),
                                )
                                .clickable { onLayoutModeChange(mode) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(mode.labelRes),
                                color = if (isSelected) Morandi.onAccent else Morandi.subText,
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
                    .clip(Theme.cornerShape(10.dp))
                    .background(Morandi.bg.copy(alpha = 0.45f))
                    .border(1.dp, Morandi.hairline, Theme.cornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.quick_action_max_length),
                    color = Morandi.text,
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
                        color = Morandi.subText,
                        fontSize = 10.5.sp,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .clip(Theme.cornerShape(8.dp))
                            .background(Morandi.panelHi)
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(Theme.cornerShape(6.dp))
                                .clickable(enabled = maxVisibleCount > QuickActionScrollSpec.MIN_VISIBLE) {
                                    onMaxVisibleCountChange(maxVisibleCount - 1)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Remove,
                                contentDescription = "Decrease",
                                tint = if (maxVisibleCount > QuickActionScrollSpec.MIN_VISIBLE) {
                                    Morandi.text
                                } else {
                                    Morandi.subText.copy(alpha = 0.35f)
                                },
                                modifier = Modifier.size(14.dp),
                            )
                        }

                        Text(
                            text = pluralStringResource(R.plurals.quick_action_count_format, maxVisibleCount, maxVisibleCount),
                            color = Morandi.accent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )

                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(Theme.cornerShape(6.dp))
                                .clickable(enabled = maxVisibleCount < QuickActionScrollSpec.MAX_VISIBLE) {
                                    onMaxVisibleCountChange(maxVisibleCount + 1)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Increase",
                                tint = if (maxVisibleCount < QuickActionScrollSpec.MAX_VISIBLE) {
                                    Morandi.text
                                } else {
                                    Morandi.subText.copy(alpha = 0.35f)
                                },
                                modifier = Modifier.size(14.dp),
                            )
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
                                .clip(Theme.cornerShape(7.dp))
                                .background(if (isSel) Morandi.accent else Morandi.panelHi)
                                .clickable { onMaxVisibleCountChange(limit) }
                                .padding(vertical = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "$limit",
                                color = if (isSel) Morandi.onAccent else Morandi.subText,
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
                .clip(Theme.cornerShape(10.dp))
                .background(Morandi.bg.copy(alpha = 0.45f))
                .border(1.dp, Morandi.hairline, Theme.cornerShape(10.dp))
                .clickable { onShowLabelsChange(!showLabels) }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.quick_action_show_labels),
                color = Morandi.text,
                fontSize = 12.sp,
            )
            ReSwitch(
                checked = showLabels,
                onChecked = onShowLabelsChange,
            )
        }

        // 快捷操作面板独立 UI 缩放滑块
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Theme.cornerShape(10.dp))
                .background(Morandi.bg.copy(alpha = 0.45f))
                .border(1.dp, Morandi.hairline, Theme.cornerShape(10.dp))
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
                    color = Morandi.text,
                    fontSize = 12.sp,
                )
                Text(
                    text = "${(uiScale * 100).toInt()}%",
                    color = Morandi.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            ReSlider(
                value = uiScale,
                onValue = { onUiScaleChange(it.coerceIn(0.7f, 1.35f)) },
                valueRange = 0.7f..1.35f,
                modifier = Modifier.fillMaxWidth(),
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
    val haptic = LocalHapticFeedback.current
    val titleRes = QuickActionCatalog.resolveTitleRes(actionId)
    val label = if (titleRes != null) stringResource(titleRes) else (QuickActionCatalog.dynamicAction(actionId)?.title ?: actionId)
    val defaultIconRes = QuickActionCatalog.resolveDefaultIconRes(actionId)
    val customIcon = vm.customToolIcons[QuickActionCatalog.customIconKey(actionId)]

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(Theme.cornerShape(10.dp))
            .background(Morandi.panelHi)
            .border(1.dp, Morandi.hairline, Theme.cornerShape(10.dp))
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
                    .background(Morandi.panel),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${index + 1}",
                    color = Morandi.subText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(Theme.cornerShape(7.dp))
                    .background(Morandi.panel)
                    .clickable { onEditIcon() },
                contentAlignment = Alignment.Center,
            ) {
                CustomIconGlyph(
                    defaultIconRes = defaultIconRes,
                    fallbackLabel = label,
                    customIcon = customIcon,
                    tint = Morandi.accent,
                    size = 16.dp,
                    contentDescription = label,
                    resolveFile = { vm.resolveCustomToolIconFile(it) },
                )
            }

            Text(
                text = label,
                color = Morandi.text,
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
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(Theme.cornerShape(6.dp))
                    .background(Morandi.panel)
                    .clickable { onEditIcon() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_palette),
                    contentDescription = stringResource(R.string.quick_action_edit_icon),
                    tint = Morandi.subText,
                    modifier = Modifier.size(13.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(Theme.cornerShape(6.dp))
                    .background(if (!isFirst) Morandi.panel else Color.Transparent)
                    .clickable(enabled = !isFirst) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onMoveUp()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_up),
                    contentDescription = "Move Up",
                    tint = if (!isFirst) Morandi.text else Morandi.subText.copy(alpha = 0.25f),
                    modifier = Modifier.size(14.dp),
                )
            }

            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(Theme.cornerShape(6.dp))
                    .background(if (!isLast) Morandi.panel else Color.Transparent)
                    .clickable(enabled = !isLast) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onMoveDown()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_down),
                    contentDescription = "Move Down",
                    tint = if (!isLast) Morandi.text else Morandi.subText.copy(alpha = 0.25f),
                    modifier = Modifier.size(14.dp),
                )
            }

            Spacer(Modifier.width(3.dp))

            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(Theme.cornerShape(6.dp))
                    .background(if (canRemove) Morandi.panel else Color.Transparent)
                    .clickable(enabled = canRemove) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onRemove()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_trash),
                    contentDescription = "Remove",
                    tint = if (canRemove) Color(0xFFE57373) else Morandi.subText.copy(alpha = 0.25f),
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
internal fun AvailableActionChip(
    actionId: String,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val titleRes = QuickActionCatalog.resolveTitleRes(actionId)
    val label = if (titleRes != null) stringResource(titleRes) else (QuickActionCatalog.dynamicAction(actionId)?.title ?: actionId)
    val iconRes = QuickActionCatalog.resolveDefaultIconRes(actionId) ?: R.drawable.ic_shortcut

    Row(
        modifier = modifier
            .clip(Theme.cornerShape(8.dp))
            .background(Morandi.panelHi)
            .border(1.dp, Morandi.hairline, Theme.cornerShape(8.dp))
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
            tint = Morandi.subText,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            color = Morandi.text,
            fontSize = 11.sp,
        )
        Icon(
            painter = painterResource(R.drawable.ic_plus),
            contentDescription = "Add",
            tint = Morandi.accent,
            modifier = Modifier.size(12.dp),
        )
    }
}
