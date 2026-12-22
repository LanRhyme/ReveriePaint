/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.create

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.PsdMetadataReader
import com.reverie.paint.core.TemplateManager
import com.reverie.paint.core.loadProject
import com.reverie.paint.model.CanvasTemplate
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoEmptyState
import top.reverienook.revo.ui.RevoSearchBar
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTextInput
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTopRightScrollIndicator
import top.reverienook.revo.ui.pressScale

/**
 * 模板工程浏览与管理主视图 (支持左侧标签分类、右侧网格浏览、批量管理、卡片快捷操作与外部导入)。
 */
@Composable
fun TemplateStudioSection(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
    isWide: Boolean = true,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var categories by remember { mutableStateOf(emptyList<String>()) }
    var templates by remember { mutableStateOf(emptyList<CanvasTemplate>()) }
    var selectedCategory by remember { mutableStateOf(TemplateManager.CATEGORY_ALL) }
    var searchQuery by remember { mutableStateOf("") }

    var isBatchMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }

    // 对话框状态
    var showNewCategoryDialog by remember { mutableStateOf(false) }
    var categoryToRename by remember { mutableStateOf<String?>(null) }
    var categoryToDelete by remember { mutableStateOf<String?>(null) }

    var templateToRename by remember { mutableStateOf<CanvasTemplate?>(null) }
    var templateToMove by remember { mutableStateOf<CanvasTemplate?>(null) }
    var templateToDelete by remember { mutableStateOf<CanvasTemplate?>(null) }

    var showBatchMoveDialog by remember { mutableStateOf(false) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }

    // 重新从持久化元数据刷新
    fun refreshData() {
        val (cats, tmpls) = TemplateManager.loadTemplateData(context)
        categories = cats
        templates = tmpls
    }

    LaunchedEffect(Unit) {
        refreshData()
    }

    // 外部模板导入文件选择器 (.revp, .kra, .psd)
    val templateImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            coroutineScope.launch {
                val targetCat = if (selectedCategory == TemplateManager.CATEGORY_ALL) TemplateManager.CATEGORY_UNCATEGORIZED else selectedCategory
                val imported = TemplateManager.importExternalTemplate(context, uri, targetCat, vm = vm)
                if (imported != null) {
                    Toast.makeText(context, context.resources.getString(R.string.template_import_success, imported.name), Toast.LENGTH_SHORT).show()
                    refreshData()
                } else {
                    Toast.makeText(context, context.resources.getString(R.string.template_import_failed), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // 过滤后的模板列表
    val filteredTemplates = remember(templates, selectedCategory, searchQuery) {
        templates.filter { t ->
            val matchCat = (selectedCategory == TemplateManager.CATEGORY_ALL) || (t.category == selectedCategory)
            val matchQuery = searchQuery.isBlank() || t.name.contains(searchQuery.trim(), ignoreCase = true)
            matchCat && matchQuery
        }
    }

    val colors = RevoTheme.colors
    val categoryItem: @Composable (String) -> Unit = { cat ->
        val all = cat == TemplateManager.CATEGORY_ALL
        val editable = !all && cat != TemplateManager.CATEGORY_UNCATEGORIZED
        CategoryTagItem(
            name = if (all) stringResource(R.string.template_category_all) else cat,
            count = if (all) templates.size else templates.count { it.category == cat },
            isSelected = selectedCategory == cat,
            onClick = { selectedCategory = cat },
            onRename = if (editable) ({ categoryToRename = cat }) else null,
            onDelete = if (editable) ({ categoryToDelete = cat }) else null,
            modifier = if (isWide) Modifier.fillMaxWidth() else Modifier.widthIn(max = 180.dp),
        )
    }
    val importTemplate = {
        templateImportLauncher.launch(
            arrayOf("application/octet-stream", "application/x-krita", "image/vnd.adobe.photoshop", "*/*"),
        )
    }
    Row(modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (isWide) {
            Column(
                modifier = Modifier.width(180.dp).fillMaxHeight()
                    .background(colors.panel, RoundedCornerShape(RevoTheme.corners.card)).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                categoryItem(TemplateManager.CATEGORY_ALL)
                val state = rememberLazyListState()
                Box(Modifier.weight(1f)) {
                    LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(categories, key = { it }) { categoryItem(it) }
                    }
                    RevoTopRightScrollIndicator(listState = state, endPadding = 0.dp)
                }
                RevoTextButton(onClick = { showNewCategoryDialog = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(16.dp))
                    Text(stringResource(R.string.template_category_new), fontSize = 13.sp)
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
                    placeholder = stringResource(R.string.template_search_hint),
                    clearDescription = stringResource(R.string.clear),
                    modifier = Modifier.weight(1f).height(40.dp),
                )
                if (isWide) {
                    RevoTextButton(onClick = importTemplate) {
                        Icon(painterResource(R.drawable.ic_import), null, Modifier.size(16.dp))
                        Text(stringResource(R.string.template_import), fontSize = 13.sp)
                    }
                } else {
                    CreateIconAction(R.drawable.ic_import, R.string.template_import, importTemplate)
                }
                RevoTextButton(
                    onClick = {
                        isBatchMode = !isBatchMode
                        if (!isBatchMode) selectedIds = emptySet()
                    },
                    primary = isBatchMode,
                    contentColor = if (isBatchMode) colors.onAccent else colors.text,
                ) {
                    val label = if (isBatchMode) R.string.template_batch_done else R.string.template_batch_mode
                    Text(stringResource(label), fontSize = 13.sp)
                }
            }
            if (!isWide) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        item { categoryItem(TemplateManager.CATEGORY_ALL) }
                        items(categories, key = { it }) { categoryItem(it) }
                    }
                    CreateIconAction(
                        R.drawable.ic_plus, R.string.template_category_new, { showNewCategoryDialog = true },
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
                        title = stringResource(R.string.template_empty_title),
                        description = stringResource(R.string.template_empty_desc),
                        icon = { Icon(painterResource(R.drawable.ic_layers), null, Modifier.size(28.dp)) },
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
                            TemplateCardItem(
                                template = template,
                                isBatchMode = isBatchMode,
                                isSelected = isSelected,
                                onClick = {
                                    if (isBatchMode) {
                                        selectedIds = if (isSelected) selectedIds - template.id else selectedIds + template.id
                                    } else {
                                        // 一键基于此模板创建全新工程并进入绘画页
                                        coroutineScope.launch {
                                            val newProject = TemplateManager.createProjectFromTemplate(context, vm, template)
                                            if (newProject != null) {
                                                vm.loadProject(newProject)
                                            } else {
                                                Toast.makeText(context, context.resources.getString(R.string.template_save_failed), Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                },
                                onRename = { templateToRename = template },
                                onMoveCategory = { templateToMove = template },
                                onExport = {
                                    val f = File(template.filePath)
                                    if (f.exists()) {
                                        shareTemplateFile(context, f)
                                    }
                                },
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
                enter = RevoTheme.motion.expandEnter(),
                exit = RevoTheme.motion.collapseExit(),
            ) {
                BatchActionsBar(
                    selectedCount = selectedIds.size,
                    totalCount = filteredTemplates.size,
                    onSelectAll = {
                        selectedIds = if (selectedIds.size == filteredTemplates.size) {
                            emptySet()
                        } else {
                            filteredTemplates.map { it.id }.toSet()
                        }
                    },
                    onMoveCategory = { showBatchMoveDialog = true },
                    onShare = {
                        val files = filteredTemplates.filter { selectedIds.contains(it.id) }.map { File(it.filePath) }
                        shareTemplateFilesBatch(context, files)
                    },
                    onDelete = { showBatchDeleteConfirm = true },
                )
            }
        }
    }

    // --- 对话框组件们 ---

    // 1. 新建分类标签对话框
    if (showNewCategoryDialog) {
        InputTextDialog(
            title = stringResource(R.string.template_category_new_title),
            hint = stringResource(R.string.template_category_input_hint),
            onDismiss = { showNewCategoryDialog = false },
            onConfirm = { name ->
                TemplateManager.addCategory(context, name)
                refreshData()
                showNewCategoryDialog = false
            },
        )
    }

    // 2. 重命名分类标签对话框
    categoryToRename?.let { cat ->
        InputTextDialog(
            title = stringResource(R.string.template_category_rename_title),
            hint = cat,
            initialText = cat,
            onDismiss = { categoryToRename = null },
            onConfirm = { newName ->
                TemplateManager.renameCategory(context, cat, newName)
                if (selectedCategory == cat) selectedCategory = newName
                refreshData()
                categoryToRename = null
            },
        )
    }

    // 3. 删除分类标签确认对话框
    categoryToDelete?.let { cat ->
        TemplateConfirmDialog(
            title = stringResource(R.string.template_category_delete_title),
            message = stringResource(R.string.template_category_delete_message),
            confirmText = stringResource(R.string.common_delete),
            onDismiss = { categoryToDelete = null },
            onConfirm = {
                TemplateManager.deleteCategory(context, cat)
                if (selectedCategory == cat) selectedCategory = TemplateManager.CATEGORY_ALL
                refreshData()
                categoryToDelete = null
            },
        )
    }

    // 4. 重命名模板对话框
    templateToRename?.let { t ->
        InputTextDialog(
            title = stringResource(R.string.template_action_rename),
            hint = t.name,
            initialText = t.name,
            onDismiss = { templateToRename = null },
            onConfirm = { newName ->
                TemplateManager.renameTemplate(context, t.id, newName)
                refreshData()
                templateToRename = null
            },
        )
    }

    // 5. 修改模板分类标签对话框
    templateToMove?.let { t ->
        CategoryPickerRadioDialog(
            title = stringResource(R.string.template_action_move),
            categories = categories,
            currentCategory = t.category,
            onDismiss = { templateToMove = null },
            onSelect = { newCat ->
                TemplateManager.moveTemplateCategory(context, t.id, newCat)
                refreshData()
                templateToMove = null
            },
        )
    }

    // 6. 删除模板确认对话框
    templateToDelete?.let { t ->
        TemplateConfirmDialog(
            title = stringResource(R.string.template_delete_title),
            message = stringResource(R.string.template_delete_confirm, t.name),
            confirmText = stringResource(R.string.common_delete),
            onDismiss = { templateToDelete = null },
            onConfirm = {
                TemplateManager.deleteTemplate(context, t.id)
                refreshData()
                templateToDelete = null
            },
        )
    }

    // 7. 批量移动分类对话框
    if (showBatchMoveDialog) {
        CategoryPickerRadioDialog(
            title = stringResource(R.string.template_batch_move_category),
            categories = categories,
            currentCategory = "",
            onDismiss = { showBatchMoveDialog = false },
            onSelect = { newCat ->
                TemplateManager.batchMoveTemplates(context, selectedIds, newCat)
                refreshData()
                showBatchMoveDialog = false
                selectedIds = emptySet()
                isBatchMode = false
            },
        )
    }

    // 8. 批量删除确认对话框
    if (showBatchDeleteConfirm) {
        TemplateConfirmDialog(
            title = stringResource(R.string.template_batch_delete),
            message = pluralStringResource(R.plurals.template_batch_delete_confirm, selectedIds.size, selectedIds.size),
            confirmText = stringResource(R.string.common_delete),
            onDismiss = { showBatchDeleteConfirm = false },
            onConfirm = {
                TemplateManager.batchDeleteTemplates(context, selectedIds)
                refreshData()
                showBatchDeleteConfirm = false
                selectedIds = emptySet()
                isBatchMode = false
            },
        )
    }
}

private fun shareTemplateFile(context: Context, file: File) {
    try {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, context.getString(R.string.template_share_title)))
    } catch (e: Exception) {
        Toast.makeText(
            context,
            context.getString(R.string.template_share_failed, e.message ?: ""),
            Toast.LENGTH_SHORT,
        ).show()
    }
}

private fun shareTemplateFilesBatch(context: Context, files: List<File>) {
    try {
        val uris = ArrayList<Uri>()
        for (f in files) {
            uris.add(
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    f
                )
            )
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(intent, context.resources.getQuantityString(R.plurals.template_batch_share_title, uris.size, uris.size))
        )
    } catch (e: Exception) {
        Toast.makeText(
            context,
            context.getString(R.string.template_batch_share_failed, e.message ?: ""),
            Toast.LENGTH_SHORT,
        ).show()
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
            animationSpec = RevoTheme.motion.exitTween(160),
            label = "TemplateCatBg",
        )
        Row(
            modifier = modifier
                .clip(RoundedCornerShape(RevoTheme.corners.sm))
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
        }

        // 长按呼出的下拉操作菜单
        RevoDropdownMenu(
            expanded = showMenu,
            onDismissRequest = { showMenu = false },
        ) {
            if (onRename != null) {
                RevoDropdownMenuItem(
                    text = stringResource(R.string.template_action_rename),
                    leadingIcon = {
                        Icon(painterResource(R.drawable.ic_rename), null, Modifier.size(18.dp))
                    },
                    onClick = {
                        showMenu = false
                        onRename()
                    },
                )
            }
            if (onDelete != null) {
                RevoDropdownMenuItem(
                    text = stringResource(R.string.common_delete),
                    leadingIcon = {
                        Icon(painterResource(R.drawable.ic_trash), null, Modifier.size(18.dp))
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

private object TemplateThumbCache {
    private val lruCache = object : android.util.LruCache<String, Bitmap>(32) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun peek(key: String): Bitmap? = lruCache.get(key)?.takeIf { !it.isRecycled }

    fun put(key: String, bitmap: Bitmap) {
        lruCache.put(key, bitmap)
    }
}

@Composable
private fun rememberTemplateThumbnail(template: CanvasTemplate): Bitmap? {
    val file = File(template.filePath)
    val key = "${template.id}:${template.previewPath}:${if (file.exists()) file.lastModified() else 0L}"
    val cached = remember(key) { TemplateThumbCache.peek(key) }
    if (cached != null) return cached

    var bmp by remember(key) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(key) {
        val loaded = withContext(Dispatchers.IO) {
            var path = template.previewPath
            if (path.isEmpty() || !File(path).exists()) {
                if (file.exists()) {
                    val cand = File(file.parentFile, "${file.nameWithoutExtension}_thumb.png")
                    if (cand.exists() && cand.length() > 0) {
                        path = cand.absolutePath
                    } else if (file.extension.lowercase() == "revp" || file.extension.lowercase() == "kra") {
                        try {
                            ZipFile(file).use { zf ->
                                val entry = zf.getEntry("thumbnail.png")
                                    ?: zf.getEntry("preview.png")
                                    ?: zf.getEntry("mergedimage.png")
                                if (entry != null) {
                                    zf.getInputStream(entry).use { input ->
                                        FileOutputStream(cand).use { output -> input.copyTo(output) }
                                    }
                                    if (cand.exists() && cand.length() > 0) {
                                        path = cand.absolutePath
                                    }
                                }
                            }
                        } catch (_: Exception) {}
                    } else if (file.extension.lowercase() == "psd") {
                        if (PsdMetadataReader.extractThumbnail(file, cand)) {
                            path = cand.absolutePath
                        }
                    }
                }
            }
            if (path.isNotEmpty() && File(path).exists()) {
                try {
                    val b = BitmapFactory.decodeFile(path)
                    if (b != null) TemplateThumbCache.put(key, b)
                    b
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
        }
        bmp = loaded
    }
    return bmp
}

/** 单个模板卡片 */
@Composable
private fun TemplateCardItem(
    template: CanvasTemplate,
    isBatchMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onMoveCategory: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    var showMenu by remember { mutableStateOf(false) }
    val thumbBitmap = rememberTemplateThumbnail(template)

    val cardShape = RoundedCornerShape(RevoTheme.corners.md)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(RevoTheme.colors.panelHi)
            .border(
                width = if (isSelected) 1.5.dp else 0.8.dp,
                color = if (isSelected) RevoTheme.colors.accent else RevoTheme.colors.hairline,
                shape = cardShape
            )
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
                    .clip(RoundedCornerShape(RevoTheme.corners.sm))
                    .background(Color(0xFF141518)),
                contentAlignment = Alignment.Center,
            ) {
                if (thumbBitmap != null) {
                    androidx.compose.foundation.Image(
                        bitmap = thumbBitmap.asImageBitmap(),
                        contentDescription = template.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_layers),
                        contentDescription = null,
                        tint = RevoTheme.colors.subText.copy(alpha = 0.35f),
                        modifier = Modifier.size(36.dp),
                    )
                }

                // 批量选择勾选框
                if (isBatchMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(if (isSelected) RevoTheme.colors.accent else Color.Black.copy(alpha = 0.5f))
                            .border(1.dp, Color.White, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                tint = RevoTheme.colors.onAccent,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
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
                        .clip(RoundedCornerShape(RevoTheme.corners.xs))
                        .background(RevoTheme.colors.panel)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = template.category,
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
                Text(
                    text = "${template.width}×${template.height} • ${pluralStringResource(R.plurals.template_layer_count_format, template.layerCount, template.layerCount)}",
                    color = RevoTheme.colors.subText,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                if (!isBatchMode) {
                    val menuInteraction = remember { MutableInteractionSource() }
                    val menuBg by animateColorAsState(
                        targetValue = if (showMenu) RevoTheme.colors.accent.copy(alpha = 0.14f) else Color.Transparent,
                        animationSpec = RevoTheme.motion.exitTween(160),
                        label = "TemplateMenuBg",
                    )
                    val menuTint by animateColorAsState(
                        targetValue = if (showMenu) RevoTheme.colors.accent else RevoTheme.colors.subText,
                        animationSpec = RevoTheme.motion.exitTween(160),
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
                                    indication = LocalIndication.current,
                                ) { showMenu = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_dots_vertical),
                                contentDescription = null,
                                tint = menuTint,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        RevoDropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false },
                        ) {
                            RevoDropdownMenuItem(
                                text = stringResource(R.string.template_action_create),
                                leadingIcon = { Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(18.dp)) },
                                textColor = RevoTheme.colors.accent,
                                iconColor = RevoTheme.colors.accent,
                                onClick = {
                                    showMenu = false
                                    onClick()
                                },
                            )
                            RevoDropdownMenuItem(
                                text = stringResource(R.string.template_action_rename),
                                leadingIcon = {
                                    Icon(painterResource(R.drawable.ic_rename), null, Modifier.size(18.dp))
                                },
                                onClick = {
                                    showMenu = false
                                    onRename()
                                },
                            )
                            RevoDropdownMenuItem(
                                text = stringResource(R.string.template_action_move),
                                leadingIcon = {
                                    Icon(painterResource(R.drawable.ic_folder), null, Modifier.size(18.dp))
                                },
                                onClick = {
                                    showMenu = false
                                    onMoveCategory()
                                },
                            )
                            RevoDropdownMenuItem(
                                text = stringResource(R.string.template_action_export),
                                leadingIcon = {
                                    Icon(painterResource(R.drawable.ic_share), null, Modifier.size(18.dp))
                                },
                                onClick = {
                                    showMenu = false
                                    onExport()
                                },
                            )
                            RevoDropdownMenuItem(
                                text = stringResource(R.string.template_action_delete),
                                leadingIcon = {
                                    Icon(painterResource(R.drawable.ic_trash), null, Modifier.size(18.dp))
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
    onSelectAll: () -> Unit,
    onMoveCategory: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = RevoTheme.colors
    BoxWithConstraints(
        Modifier.fillMaxWidth().background(colors.panel, RoundedCornerShape(RevoTheme.corners.lg))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        val compact = maxWidth < 580.dp
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                stringResource(R.string.template_batch_selected_count, selectedCount),
                modifier = Modifier.weight(1f),
                color = colors.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            val all = selectedCount == totalCount && totalCount > 0
            val label = if (all) R.string.template_batch_deselect_all else R.string.template_batch_select_all
            Text(
                stringResource(label), color = colors.accent, fontSize = 13.sp,
                modifier = Modifier.clickable(enabled = totalCount > 0, onClick = onSelectAll).padding(4.dp),
            )
            val enabled = selectedCount > 0
            if (compact) {
                CreateIconAction(
                    R.drawable.ic_folder, R.string.template_batch_move_category, onMoveCategory, enabled = enabled,
                )
                CreateIconAction(R.drawable.ic_share, R.string.template_batch_share, onShare, enabled = enabled)
                CreateIconAction(R.drawable.ic_trash, R.string.template_batch_delete, onDelete, enabled = enabled)
            } else {
                RevoTextButton(enabled = enabled, onClick = onMoveCategory) {
                    Text(stringResource(R.string.template_batch_move_category))
                }
                RevoTextButton(enabled = enabled, onClick = onShare) {
                    Text(stringResource(R.string.template_batch_share))
                }
                RevoTextButton(enabled = enabled, onClick = onDelete, contentColor = colors.error) {
                    Text(stringResource(R.string.template_batch_delete))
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
    confirmText: String = stringResource(R.string.common_delete),
    isDestructive: Boolean = true,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    RevoConfirmDialog(
        title = title,
        message = message,
        confirmText = confirmText,
        isDestructive = isDestructive,
        cancelText = stringResource(R.string.common_cancel),
        icon = if (isDestructive) {
            { Icon(painterResource(R.drawable.ic_alert_triangle), null, Modifier.size(20.dp)) }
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
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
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
                    Text(stringResource(R.string.common_cancel))
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    onClick = { onConfirm(text.trim()) },
                    enabled = text.isNotBlank(),
                    primary = true,
                ) {
                    Text(stringResource(R.string.common_confirm), fontWeight = FontWeight.Bold)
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
    var selected by remember { mutableStateOf(currentCategory.ifEmpty { categories.firstOrNull() ?: TemplateManager.CATEGORY_UNCATEGORIZED }) }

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
                            .clip(RoundedCornerShape(RevoTheme.corners.sm))
                            .background(
                                if (selected == cat) RevoTheme.colors.accent.copy(alpha = 0.16f) else Color.Transparent,
                            )
                            .clickable { selected = cat }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = cat,
                            color = if (selected == cat) RevoTheme.colors.accent else RevoTheme.colors.text,
                            fontSize = 13.sp,
                            fontWeight = if (selected == cat) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        if (selected == cat) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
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
                    Text(stringResource(R.string.common_cancel))
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(onClick = { onSelect(selected) }, primary = true) {
                    Text(stringResource(R.string.common_confirm), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
