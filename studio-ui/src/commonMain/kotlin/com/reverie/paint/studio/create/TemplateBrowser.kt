// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.create

import com.reverie.paint.studio.paintingPlural
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.CanvasTemplate
import com.reverie.paint.model.TemplateCatalog
import com.reverie.paint.model.TemplateCategories
import com.reverie.paint.model.TemplateEdit
import com.reverie.paint.studio.CardSelectionBadge
import com.reverie.paint.studio.DismissBeforeLeaving
import com.reverie.paint.studio.pageInput
import com.reverie.paint.studio.LocalPageDismiss
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun templateCategoryLabel(category: String): String = when (category) {
    TemplateCategories.ALL -> stringResource(Res.string.template_category_all)
    TemplateCategories.UNCATEGORIZED -> stringResource(Res.string.template_category_uncategorized)
    TemplateCategories.COMICS -> stringResource(Res.string.template_category_comics)
    TemplateCategories.ILLUSTRATION -> stringResource(Res.string.template_category_illustration)
    TemplateCategories.PAPER -> stringResource(Res.string.template_category_paper)
    else -> category
}

/** Identical browser and actions for both hosts. The platform owns pickers, thumbnails and index writes. */
@Composable
fun TemplateBrowser(
    catalog: TemplateCatalog,
    modifier: Modifier,
    isWide: Boolean,
    thumbnail: @Composable (CanvasTemplate) -> ImageBitmap?,
    onImport: (String) -> Unit,
    onOpen: (CanvasTemplate) -> Unit,
    onExport: (List<CanvasTemplate>) -> Unit,
    onEdit: (TemplateEdit) -> Unit,
    emptyHint: String = stringResource(Res.string.template_empty_desc),
    exportLabel: String = stringResource(Res.string.template_action_export),
    batchExportLabel: String = stringResource(Res.string.template_batch_share),
) {
    val categories = catalog.categories
    val templates = catalog.templates
    var selectedCategory by remember { mutableStateOf(TemplateCategories.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var isBatchMode by remember { mutableStateOf(false) }
    val filteredTemplates = remember(catalog, selectedCategory, searchQuery) {
        catalog.filtered(selectedCategory, searchQuery)
    }
    // Retain a selection only while the same cards are visible. Hidden items must never be deleted.
    var selectedIds by remember(filteredTemplates) { mutableStateOf(emptySet<String>()) }

    // 对话框状态
    var showNewCategoryDialog by remember { mutableStateOf(false) }
    var categoryToRename by remember { mutableStateOf<String?>(null) }
    var categoryToDelete by remember { mutableStateOf<String?>(null) }

    var templateToRename by remember { mutableStateOf<CanvasTemplate?>(null) }
    var templateToMove by remember { mutableStateOf<CanvasTemplate?>(null) }
    var templateToDelete by remember { mutableStateOf<CanvasTemplate?>(null) }

    var showBatchMoveDialog by remember { mutableStateOf(false) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }

    val searchFocus = if (LocalPageDismiss.current != null) {
        val focus = LocalFocusManager.current
        var focused by remember { mutableStateOf(false) }
        if (focused || isBatchMode) DismissBeforeLeaving {
            if (focused) focus.clearFocus()
            else {
                selectedIds = emptySet()
                isBatchMode = false
            }
        }
        Modifier.onFocusChanged { focused = it.hasFocus }.focusGroup()
    } else Modifier

    val colors = RevoTheme.colors
    val categoryItem: @Composable (String) -> Unit = { cat ->
        val all = cat == TemplateCategories.ALL
        val editable = !all && cat != TemplateCategories.UNCATEGORIZED
        CategoryTagItem(
            name = templateCategoryLabel(cat),
            count = if (all) templates.size else templates.count { it.category == cat },
            isSelected = selectedCategory == cat,
            onClick = { selectedCategory = cat },
            onRename = if (editable) ({ categoryToRename = cat }) else null,
            onDelete = if (editable) ({ categoryToDelete = cat }) else null,
            modifier = if (isWide) Modifier.fillMaxWidth() else Modifier.widthIn(max = 180.dp),
        )
    }
    val importTemplate = {
        onImport(if (selectedCategory == TemplateCategories.ALL) TemplateCategories.UNCATEGORIZED else selectedCategory)
    }
    Row(modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (isWide) {
            Column(
                modifier = Modifier.width(180.dp).fillMaxHeight()
                    .background(colors.panel, RevoSmoothCornerShape(RevoTheme.corners.card)).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                categoryItem(TemplateCategories.ALL)
                val state = rememberLazyListState()
                Box(Modifier.weight(1f)) {
                    LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(categories, key = { it }) { categoryItem(it) }
                    }
                    RevoTopRightScrollIndicator(listState = state, endPadding = 0.dp)
                }
                RevoTextButton(onClick = { showNewCategoryDialog = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(painterResource(Res.drawable.ic_plus), null, Modifier.size(16.dp))
                    Text(stringResource(Res.string.template_category_new), fontSize = 13.sp)
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RevoSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = stringResource(Res.string.template_search_hint),
                    clearDescription = stringResource(Res.string.clear),
                    modifier = Modifier.weight(1f).height(40.dp).then(searchFocus),
                )
                if (isWide) {
                    RevoTextButton(onClick = importTemplate) {
                        Icon(painterResource(Res.drawable.ic_import), null, Modifier.size(16.dp))
                        Text(stringResource(Res.string.template_import), fontSize = 13.sp)
                    }
                } else {
                    CreateIconAction(
                        painterResource(Res.drawable.ic_import), stringResource(Res.string.template_import),
                        importTemplate,
                    )
                }
                RevoTextButton(
                    onClick = {
                        isBatchMode = !isBatchMode
                        if (!isBatchMode) selectedIds = emptySet()
                    },
                    primary = isBatchMode,
                    contentColor = if (isBatchMode) colors.onAccent else colors.text,
                ) {
                    val label = if (isBatchMode) Res.string.template_batch_done else Res.string.template_batch_mode
                    Text(stringResource(label), fontSize = 13.sp)
                }
            }
            if (!isWide) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        item { categoryItem(TemplateCategories.ALL) }
                        items(categories, key = { it }) { categoryItem(it) }
                    }
                    CreateIconAction(
                        painterResource(Res.drawable.ic_plus), stringResource(Res.string.template_category_new),
                        { showNewCategoryDialog = true },
                    )
                }
            }

            // 模板网格或空状态
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (filteredTemplates.isEmpty()) {
                    RevoEmptyState(
                        title = stringResource(Res.string.template_empty_title),
                        description = emptyHint,
                        icon = { Icon(painterResource(Res.drawable.ic_layers), null, Modifier.size(28.dp)) },
                        modifier = Modifier.align(Alignment.Center).widthIn(max = 440.dp),
                    )
                } else {
                    val templateGridState = rememberLazyGridState()
                    LazyVerticalGrid(
                        state = templateGridState,
                        columns = GridCells.Adaptive(if (isWide) 210.dp else 150.dp),
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 8.dp),
                    ) {
                        items(filteredTemplates, key = { it.id }) { template ->
                            val isSelected = selectedIds.contains(template.id)
                            val motion = RevoTheme.motion
                            TemplateCardItem(
                                template = template,
                                modifier = if (motion == RevoMotion.Off) Modifier else Modifier.animateItem(
                                    fadeInSpec = motion.effects(125),
                                    placementSpec = motion.spatial(235),
                                    fadeOutSpec = motion.effects(105),
                                ),
                                thumbBitmap = thumbnail(template),
                                exportLabel = exportLabel,
                                isBatchMode = isBatchMode,
                                isSelected = isSelected,
                                onClick = {
                                    if (isBatchMode) {
                                        selectedIds = if (isSelected) selectedIds - template.id
                                        else selectedIds + template.id
                                    } else {
                                        onOpen(template)
                                    }
                                },
                                onRename = { templateToRename = template },
                                onMoveCategory = { templateToMove = template },
                                onExport = { onExport(listOf(template)) },
                                onDelete = { templateToDelete = template },
                            )
                        }
                    }
                    RevoTopRightScrollIndicator(gridState = templateGridState, topPadding = 6.dp, endPadding = 4.dp)
                }
            }

            // 操作栏独立占位，避免覆盖最后一行模板
            androidx.compose.animation.AnimatedVisibility(
                visible = isBatchMode,
                modifier = Modifier.pageInput(isBatchMode),
                enter = RevoTheme.motion.expandEnter(),
                exit = RevoTheme.motion.collapseExit(),
            ) {
                BatchActionsBar(
                    selectedCount = selectedIds.size,
                    totalCount = filteredTemplates.size,
                    exportLabel = batchExportLabel,
                    onSelectAll = {
                        selectedIds = if (selectedIds.size == filteredTemplates.size) {
                            emptySet()
                        } else {
                            filteredTemplates.map { it.id }.toSet()
                        }
                    },
                    onMoveCategory = { showBatchMoveDialog = true },
                    onShare = { onExport(filteredTemplates.filter { it.id in selectedIds }) },
                    onDelete = { showBatchDeleteConfirm = true },
                )
            }
        }
    }

    // --- 对话框组件们 ---

    // 1. 新建分类标签对话框
    if (showNewCategoryDialog) {
        InputTextDialog(
            title = stringResource(Res.string.template_category_new_title),
            hint = stringResource(Res.string.template_category_input_hint),
            valid = { TemplateCategories.valid(it) && it !in categories },
            onDismiss = { showNewCategoryDialog = false },
            onConfirm = { name ->
                onEdit(TemplateEdit.AddCategory(name))
                showNewCategoryDialog = false
            },
        )
    }

    // 2. 重命名分类标签对话框
    categoryToRename?.let { cat ->
        InputTextDialog(
            title = stringResource(Res.string.template_category_rename_title),
            hint = cat,
            initialText = cat,
            valid = { TemplateCategories.valid(it) && it !in categories },
            onDismiss = { categoryToRename = null },
            onConfirm = { newName ->
                onEdit(TemplateEdit.RenameCategory(cat, newName))
                if (selectedCategory == cat) selectedCategory = newName
                categoryToRename = null
            },
        )
    }

    // 3. 删除分类标签确认对话框
    categoryToDelete?.let { cat ->
        TemplateConfirmDialog(
            title = stringResource(Res.string.template_category_delete_title),
            message = stringResource(Res.string.template_category_delete_message),
            confirmText = stringResource(Res.string.common_delete),
            onDismiss = { categoryToDelete = null },
            onConfirm = {
                onEdit(TemplateEdit.DeleteCategory(cat))
                if (selectedCategory == cat) selectedCategory = TemplateCategories.ALL
                categoryToDelete = null
            },
        )
    }

    // 4. 重命名模板对话框
    templateToRename?.let { t ->
        InputTextDialog(
            title = stringResource(Res.string.template_action_rename),
            hint = t.name,
            initialText = t.name,
            onDismiss = { templateToRename = null },
            onConfirm = { newName ->
                onEdit(TemplateEdit.Rename(t.id, newName))
                templateToRename = null
            },
        )
    }

    // 5. 修改模板分类标签对话框
    templateToMove?.let { t ->
        CategoryPickerRadioDialog(
            title = stringResource(Res.string.template_action_move),
            categories = categories,
            currentCategory = t.category,
            onDismiss = { templateToMove = null },
            onSelect = { newCat ->
                onEdit(TemplateEdit.Move(setOf(t.id), newCat))
                templateToMove = null
            },
        )
    }

    // 6. 删除模板确认对话框
    templateToDelete?.let { t ->
        TemplateConfirmDialog(
            title = stringResource(Res.string.template_delete_title),
            message = stringResource(Res.string.template_delete_confirm, t.name),
            confirmText = stringResource(Res.string.common_delete),
            onDismiss = { templateToDelete = null },
            onConfirm = {
                onEdit(TemplateEdit.Delete(setOf(t.id)))
                templateToDelete = null
            },
        )
    }

    // 7. 批量移动分类对话框
    if (showBatchMoveDialog) {
        CategoryPickerRadioDialog(
            title = stringResource(Res.string.template_batch_move_category),
            categories = categories,
            currentCategory = "",
            onDismiss = { showBatchMoveDialog = false },
            onSelect = { newCat ->
                onEdit(TemplateEdit.Move(selectedIds, newCat))
                showBatchMoveDialog = false
                selectedIds = emptySet()
                isBatchMode = false
            },
        )
    }

    // 8. 批量删除确认对话框
    if (showBatchDeleteConfirm) {
        TemplateConfirmDialog(
            title = stringResource(Res.string.template_batch_delete),
            message = paintingPlural(
                Res.plurals.template_batch_delete_confirm, selectedIds.size, selectedIds.size,
            ),
            confirmText = stringResource(Res.string.common_delete),
            onDismiss = { showBatchDeleteConfirm = false },
            onConfirm = {
                onEdit(TemplateEdit.Delete(selectedIds))
                showBatchDeleteConfirm = false
                selectedIds = emptySet()
                isBatchMode = false
            },
        )
    }
}

/** 单个分类标签项 (支持点击选中、重命名与删除) */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CategoryTagItem(
    name: String,
    count: Int,
    isSelected: Boolean,
    onClick: () -> Unit,
    onRename: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    modifier: Modifier,
) {
    var showMenu by remember { mutableStateOf(false) }

    Box {
        val rowBg by animateColorAsState(
            targetValue = when {
                showMenu -> RevoTheme.colors.accent.copy(alpha = 0.20f)
                isSelected -> RevoTheme.colors.accent.copy(alpha = 0.18f)
                else -> Color.Transparent
            },
            animationSpec = RevoTheme.motion.effects(145),
            label = "TemplateCatBg",
        )
        Row(
            modifier = modifier
                .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                .background(rowBg)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        if (onRename != null || onDelete != null) showMenu = true
                    },
                )
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = name,
                color = if (isSelected) RevoTheme.colors.accent else RevoTheme.colors.text,
                fontSize = 13.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = count.toString(),
                color = if (isSelected) RevoTheme.colors.accent.copy(alpha = 0.8f) else RevoTheme.colors.subText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
            if (onRename != null || onDelete != null) {
                RevoIconButton(
                    stringResource(Res.string.common_more), { showMenu = true },
                    size = 24.dp, iconSize = 15.dp, tint = RevoTheme.colors.subText,
                ) { tint, size ->
                    Icon(painterResource(Res.drawable.ic_dots_vertical), null, Modifier.size(size), tint)
                }
            }
        }

        // 长按或点击更多打开菜单
        if (showMenu) DismissBeforeLeaving { showMenu = false }
        RevoDropdownMenu(
            expanded = showMenu,
            onDismissRequest = { showMenu = false },
        ) {
            if (onRename != null) {
                RevoDropdownMenuItem(
                    text = stringResource(Res.string.template_action_rename),
                    leadingIcon = {
                        Icon(painterResource(Res.drawable.ic_rename), null, Modifier.size(18.dp))
                    },
                    onClick = {
                        showMenu = false
                        onRename()
                    },
                )
            }
            if (onDelete != null) {
                RevoDropdownMenuItem(
                    text = stringResource(Res.string.common_delete),
                    leadingIcon = {
                        Icon(painterResource(Res.drawable.ic_trash), null, Modifier.size(18.dp))
                    },
                    isDestructive = true,
                    onClick = {
                        showMenu = false
                        onDelete()
                    },
                )
            }
        }
    }
}

/** 单个模板卡片 */
@Composable
private fun TemplateCardItem(
    template: CanvasTemplate,
    modifier: Modifier,
    thumbBitmap: ImageBitmap?,
    exportLabel: String,
    isBatchMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onMoveCategory: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    var showMenu by remember(isBatchMode) { mutableStateOf(false) }

    val cardShape = RevoSmoothCornerShape(RevoTheme.corners.md)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .semantics { if (isBatchMode) selected = isSelected }
            .clip(cardShape)
            .background(RevoTheme.colors.panelHi)
            .border(.8.dp, RevoTheme.colors.hairline, cardShape)
            .revoTraceBorder(visible = isSelected, shape = cardShape)
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 缩略图区域
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.35f)
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                    .background(RevoTheme.colors.bg),
                contentAlignment = Alignment.Center,
            ) {
                if (thumbBitmap != null) {
                    androidx.compose.foundation.Image(
                        bitmap = thumbBitmap,
                        contentDescription = template.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        painter = painterResource(Res.drawable.ic_layers),
                        contentDescription = null,
                        tint = RevoTheme.colors.subText.copy(alpha = 0.35f),
                        modifier = Modifier.size(36.dp),
                    )
                }

                CardSelectionBadge(
                    isBatchMode, isSelected, RevoTheme.colors.accent, RevoTheme.colors.onAccent,
                    Modifier.align(Alignment.TopEnd).padding(6.dp), size = 22.dp,
                )
            }

            // 标题与分类标签
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = template.name,
                    color = RevoTheme.colors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
                        .background(RevoTheme.colors.panel)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = templateCategoryLabel(template.category),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 92.dp),
                        color = RevoTheme.colors.subText,
                        fontSize = 10.sp,
                    )
                }
            }

            // 规格参数说明与快捷菜单按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val size = "${template.width}×${template.height}"
                val layers = template.layerCount
                val detail = if (layers > 0) {
                    val label = paintingPlural(Res.plurals.template_layer_count_format, layers, layers)
                    "$size • $label"
                } else size
                Text(
                    text = detail,
                    color = RevoTheme.colors.subText,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                androidx.compose.animation.AnimatedVisibility(
                    visible = !isBatchMode,
                    modifier = Modifier.pageInput(!isBatchMode),
                    enter = RevoTheme.motion.popupEnterTransition(TransformOrigin.Center),
                    exit = RevoTheme.motion.popupExitTransition(TransformOrigin.Center),
                ) {
                    val menuInteraction = remember { MutableInteractionSource() }
                    val menuBg by animateColorAsState(
                        targetValue = if (showMenu) RevoTheme.colors.accent.copy(alpha = 0.14f) else Color.Transparent,
                        animationSpec = RevoTheme.motion.effects(145),
                        label = "TemplateMenuBg",
                    )
                    val menuTint by animateColorAsState(
                        targetValue = if (showMenu) RevoTheme.colors.accent else RevoTheme.colors.subText,
                        animationSpec = RevoTheme.motion.effects(145),
                        label = "TemplateMenuTint",
                    )
                    Box {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .pressScale(menuInteraction, pressedScale = 0.92f)
                                .clip(CircleShape)
                                .background(menuBg)
                                .clickable(
                                    interactionSource = menuInteraction,
                                    enabled = !isBatchMode,
                                    indication = LocalIndication.current,
                                ) { showMenu = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_dots_vertical),
                                contentDescription = stringResource(Res.string.common_more),
                                tint = menuTint,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        if (showMenu) DismissBeforeLeaving { showMenu = false }
                        RevoDropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false },
                        ) {
                            RevoDropdownMenuItem(
                                text = stringResource(Res.string.template_action_create),
                                leadingIcon = {
                                    Icon(painterResource(Res.drawable.ic_plus), null, Modifier.size(18.dp))
                                },
                                textColor = RevoTheme.colors.accent,
                                iconColor = RevoTheme.colors.accent,
                                onClick = {
                                    showMenu = false
                                    onClick()
                                },
                            )
                            RevoDropdownMenuItem(
                                text = stringResource(Res.string.template_action_rename),
                                leadingIcon = {
                                    Icon(painterResource(Res.drawable.ic_rename), null, Modifier.size(18.dp))
                                },
                                onClick = {
                                    showMenu = false
                                    onRename()
                                },
                            )
                            RevoDropdownMenuItem(
                                text = stringResource(Res.string.template_action_move),
                                leadingIcon = {
                                    Icon(painterResource(Res.drawable.ic_folder), null, Modifier.size(18.dp))
                                },
                                onClick = {
                                    showMenu = false
                                    onMoveCategory()
                                },
                            )
                            RevoDropdownMenuItem(
                                text = exportLabel,
                                leadingIcon = {
                                    Icon(painterResource(Res.drawable.ic_share), null, Modifier.size(18.dp))
                                },
                                onClick = {
                                    showMenu = false
                                    onExport()
                                },
                            )
                            RevoDropdownMenuItem(
                                text = stringResource(Res.string.template_action_delete),
                                leadingIcon = {
                                    Icon(painterResource(Res.drawable.ic_trash), null, Modifier.size(18.dp))
                                },
                                isDestructive = true,
                                onClick = {
                                    showMenu = false
                                    onDelete()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 批量操作底栏 */
@Composable
private fun BatchActionsBar(
    selectedCount: Int,
    totalCount: Int,
    exportLabel: String,
    onSelectAll: () -> Unit,
    onMoveCategory: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = RevoTheme.colors
    BoxWithConstraints(
        Modifier.fillMaxWidth().background(colors.panel, RevoSmoothCornerShape(RevoTheme.corners.lg))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        val compact = maxWidth < 580.dp
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                stringResource(Res.string.template_batch_selected_count, selectedCount),
                modifier = Modifier.weight(1f),
                color = colors.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            val all = selectedCount == totalCount && totalCount > 0
            val label = if (all) Res.string.template_batch_deselect_all else Res.string.template_batch_select_all
            Text(
                stringResource(label), color = colors.accent, fontSize = 13.sp,
                modifier = Modifier.clickable(enabled = totalCount > 0, onClick = onSelectAll).padding(4.dp),
            )
            val enabled = selectedCount > 0
            if (compact) {
                CreateIconAction(
                    painterResource(Res.drawable.ic_folder), stringResource(Res.string.template_batch_move_category),
                    onMoveCategory, enabled = enabled,
                )
                CreateIconAction(painterResource(Res.drawable.ic_share), exportLabel, onShare, enabled = enabled)
                CreateIconAction(
                    painterResource(Res.drawable.ic_trash), stringResource(Res.string.template_batch_delete),
                    onDelete, enabled = enabled,
                )
            } else {
                RevoTextButton(enabled = enabled, onClick = onMoveCategory) {
                    Text(stringResource(Res.string.template_batch_move_category))
                }
                RevoTextButton(enabled = enabled, onClick = onShare) {
                    Text(exportLabel)
                }
                RevoTextButton(enabled = enabled, onClick = onDelete, contentColor = colors.error) {
                    Text(stringResource(Res.string.template_batch_delete))
                }
            }
        }
    }
}

/** 统一风格确认对话框 (样式对齐 ReveriePaint 全局规范) */
@Composable
private fun TemplateConfirmDialog(
    title: String,
    message: String,
    confirmText: String = stringResource(Res.string.common_delete),
    isDestructive: Boolean = true,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    DismissBeforeLeaving(onDismiss)
    RevoConfirmDialog(
        title = title,
        message = message,
        confirmText = confirmText,
        isDestructive = isDestructive,
        cancelText = stringResource(Res.string.common_cancel),
        icon = if (isDestructive) {
            { Icon(painterResource(Res.drawable.ic_alert_triangle), null, Modifier.size(20.dp)) }
        } else {
            null
        },
        onConfirm = onConfirm,
        onDismissRequest = onDismiss,
    )
}

/** 通用文本输入对话框 */
@Composable
private fun InputTextDialog(
    title: String,
    hint: String,
    initialText: String = "",
    valid: (String) -> Boolean = { it.isNotBlank() },
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    DismissBeforeLeaving(onDismiss)
    var text by remember { mutableStateOf(initialText) }

    RevoDialogSurface(
        onDismissRequest = onDismiss,
        containerColor = RevoTheme.colors.panel,
        maxWidth = 360.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                text = title,
                color = RevoTheme.colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )

            RevoTextInput(
                value = text,
                onValueChange = { text = it },
                placeholder = hint,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RevoTextButton(onClick = onDismiss, contentColor = RevoTheme.colors.subText) {
                    Text(stringResource(Res.string.common_cancel))
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    onClick = { onConfirm(text.trim()) },
                    enabled = valid(text.trim()),
                    primary = true,
                ) {
                    Text(stringResource(Res.string.common_confirm), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** 分类单选切换对话框 */
@Composable
private fun CategoryPickerRadioDialog(
    title: String,
    categories: List<String>,
    currentCategory: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    DismissBeforeLeaving(onDismiss)
    var selected by remember {
        mutableStateOf(currentCategory.ifEmpty { categories.firstOrNull() ?: TemplateCategories.UNCATEGORIZED })
    }

    RevoDialogSurface(
        onDismissRequest = onDismiss,
        containerColor = RevoTheme.colors.panel,
        maxWidth = 360.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                text = title,
                color = RevoTheme.colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )

            LazyColumn(
                modifier = Modifier.heightIn(max = 240.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(categories) { cat ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                            .background(
                                if (selected == cat) RevoTheme.colors.accent.copy(alpha = 0.16f) else Color.Transparent,
                            )
                            .clickable { selected = cat }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = templateCategoryLabel(cat),
                            color = if (selected == cat) RevoTheme.colors.accent else RevoTheme.colors.text,
                            fontSize = 13.sp,
                            fontWeight = if (selected == cat) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        if (selected == cat) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_check),
                                contentDescription = null,
                                tint = RevoTheme.colors.accent,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RevoTextButton(onClick = onDismiss, contentColor = RevoTheme.colors.subText) {
                    Text(stringResource(Res.string.common_cancel))
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(onClick = { onSelect(selected) }, primary = true) {
                    Text(stringResource(Res.string.common_confirm), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
