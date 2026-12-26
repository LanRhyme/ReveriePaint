/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.MemoryPressureLevel
import com.reverie.paint.model.ProjectRenameError
import com.reverie.paint.model.RuntimeMemoryPolicy
import com.reverie.paint.model.RuntimeMemorySnapshot
import com.reverie.paint.ui.painting.panels.settingsPanelContainerColor
import com.reverie.paint.ui.theme.blendColors
import com.reverie.paint.ui.theme.paintShape
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.liquidHighlight
import top.reverienook.revo.ui.pressScale
import top.reverienook.revo.ui.verticalFeatherEdge

@Composable
internal fun CanvasTabPage(
    vm: PaintViewModel,
    onClose: () -> Unit,
    onOpenFilters: ((List<Int>) -> Unit)? = null,
) {
    val colors = RevoTheme.colors
    var showSaveAsDialog by remember { mutableStateOf(false) }
    var saveAsName by remember { mutableStateOf(vm.docName) }
    var memSnapshot by remember { mutableStateOf(RuntimeMemorySnapshot()) }
    var showMemoryDialog by remember { mutableStateOf(false) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    var isReleasingMem by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current

    // Await each sample before scheduling another. A busy render thread should
    // never accumulate polls, and a stale result must not overwrite a manual trim.
    LaunchedEffect(vm, showMemoryDialog, isReleasingMem) {
        if (isReleasingMem) return@LaunchedEffect
        while (true) {
            memSnapshot = suspendCancellableCoroutine { continuation ->
                vm.refreshRuntimeMemorySnapshot { continuation.resume(it) }
            }
            delay(2000L)
        }
    }

    if (showMemoryDialog) {
        RuntimeMemoryDialog(
            snapshot = memSnapshot,
            isBusy = isReleasingMem,
            canClearHistory = memSnapshot.canClearHistory && !vm.isHistoryBlockedByTransform,
            onDismiss = { if (!isReleasingMem) showMemoryDialog = false },
            onReleaseCache = {
                if (isReleasingMem) return@RuntimeMemoryDialog
                isReleasingMem = true
                vm.manualReleaseCaches { before, after ->
                    memSnapshot = after
                    isReleasingMem = false
                    val freed = (before.appRssBytes - after.appRssBytes).coerceAtLeast(0L)
                    val nowStr = RuntimeMemoryPolicy.formatBytes(after.appRssBytes)
                    val msg = if (freed >= 1024L * 1024L) {
                        resources.getString(
                            R.string.canvas_memory_toast_released,
                            nowStr,
                            RuntimeMemoryPolicy.formatBytes(freed),
                        )
                    } else {
                        resources.getString(R.string.canvas_memory_toast_released_simple, nowStr)
                    }
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                }
            },
            onRequestClearHistory = {
                showClearHistoryConfirm = true
            },
        )
    }

    if (showClearHistoryConfirm) {
        RevoConfirmDialog(
            title = stringResource(R.string.canvas_memory_clear_history_title),
            message = stringResource(R.string.canvas_memory_clear_history_desc),
            confirmText = stringResource(R.string.canvas_memory_btn_clear_history),
            isDestructive = true,
            confirmEnabled = !isReleasingMem && memSnapshot.canClearHistory && !vm.isHistoryBlockedByTransform,
            cancelText = stringResource(R.string.common_cancel),
            icon = { Icon(painterResource(R.drawable.ic_alert_triangle), null, Modifier.size(20.dp)) },
            onDismissRequest = { showClearHistoryConfirm = false },
            onConfirm = {
                if (isReleasingMem || vm.isHistoryBlockedByTransform) return@RevoConfirmDialog
                showClearHistoryConfirm = false
                isReleasingMem = true
                vm.manualClearUndoHistory { after ->
                    isReleasingMem = false
                    val message = if (after == null) {
                        resources.getString(R.string.common_failed)
                    } else {
                        memSnapshot = after
                        resources.getString(
                            R.string.canvas_memory_toast_history_cleared,
                            RuntimeMemoryPolicy.formatBytes(after.appRssBytes),
                        )
                    }
                    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    // 解码与导入交给 vm.viewModelScope: 立即关闭设置面板会卸载 CanvasTabPage 并取消本地
    // rememberCoroutineScope(), 若绑定在组件作用域上会导致大图/慢速 provider 导入被静默取消。
    val imagePickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri: android.net.Uri? ->
        if (uri != null) {
            onClose()
            vm.importImageUriToNewLayer(uri, context, activateTransform = true)
        }
    }

    // 保留错误态与校验文案，输入框由独立 Dialog 接管键盘事件。
    if (showSaveAsDialog) {
        val saveAsError = remember(saveAsName, vm.docName, vm.currentProjectFile) {
            vm.validateSaveAsName(saveAsName)
        }
        val saveAsErrorText = when (saveAsError) {
            ProjectRenameError.ALREADY_EXISTS -> stringResource(R.string.home_rename_error_project_exists)
            ProjectRenameError.INVALID_CHARS -> stringResource(R.string.home_rename_error_invalid_chars)
            else -> null
        }
        val fieldColor = settingsPanelContainerColor(darkAlpha = 1f)
        androidx.compose.ui.window.Dialog(onDismissRequest = { showSaveAsDialog = false }) {
            Box(
                modifier = Modifier
                    .width(320.dp)
                    .clip(RevoTheme.corners.paintShape(16.dp))
                    .background(colors.panel)
                    .padding(20.dp)
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.canvas_dialog_save_as_title),
                        color = colors.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(14.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = saveAsName,
                        onValueChange = { saveAsName = it },
                        singleLine = true,
                        isError = saveAsErrorText != null,
                        placeholder = {
                            Text(stringResource(R.string.canvas_dialog_save_as_placeholder), color = colors.subText)
                        },
                        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                            focusedTextColor = colors.text,
                            unfocusedTextColor = colors.text,
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.hairline,
                            errorBorderColor = colors.error,
                            focusedContainerColor = fieldColor,
                            unfocusedContainerColor = fieldColor,
                            errorContainerColor = fieldColor,
                            cursorColor = colors.accent,
                            errorCursorColor = colors.error,
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (saveAsErrorText != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = saveAsErrorText,
                            color = colors.error,
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        RevoTextButton(
                            onClick = { showSaveAsDialog = false },
                            contentColor = colors.subText,
                        ) {
                            Text(stringResource(R.string.common_cancel))
                        }
                        Spacer(Modifier.width(8.dp))
                        RevoTextButton(
                            onClick = {
                                val name = saveAsName.trim()
                                if (saveAsError == null && name.isNotBlank()) {
                                    showSaveAsDialog = false
                                    onClose()
                                    vm.saveProject(name) {
                                        android.widget.Toast.makeText(
                                            context,
                                            resources.getString(R.string.canvas_toast_saved_as, name),
                                            android.widget.Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            },
                            enabled = saveAsError == null && saveAsName.isNotBlank(),
                        ) {
                            Text(stringResource(R.string.common_save), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    val scrollState = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalFeatherEdge(scrollState)
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 画布信息
        val sdf = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()) }
        val createdStr = remember(vm.canvasCreatedTime) { sdf.format(Date(vm.canvasCreatedTime)) }
        val hours = vm.elapsedSeconds / 3600
        val mins = (vm.elapsedSeconds % 3600) / 60
        val secs = vm.elapsedSeconds % 60
        val durationStr = if (hours > 0) {
            resources.getString(R.string.duration_hours_mins, hours, mins.toString().padStart(2, '0'))
        } else if (mins > 0) {
            resources.getString(R.string.duration_mins_secs, mins, secs.toString().padStart(2, '0'))
        } else {
            resources.getString(R.string.duration_secs, secs)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RevoTheme.corners.paintShape(14.dp))
                .background(settingsPanelContainerColor())
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(R.drawable.ic_canvas_tab),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.canvas_group_specs),
                        color = colors.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = createdStr,
                    color = colors.subText,
                    fontSize = 11.sp,
                )
            }

            Spacer(Modifier.height(10.dp))

            // 2-Column Specs Grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1.1f)) {
                    Text(stringResource(R.string.canvas_info_canvas_size), color = colors.subText, fontSize = 11.sp)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${vm.docWidth} × ${vm.docHeight} (${vm.docDpi} PPI)",
                        color = colors.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(0.9f)
                        .clip(RevoTheme.corners.paintShape(8.dp))
                        .clickable { showMemoryDialog = true }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.canvas_info_runtime_memory),
                            color = colors.subText,
                            fontSize = 11.sp,
                        )
                        Spacer(Modifier.width(2.dp))
                        Icon(
                            painter = painterResource(R.drawable.ic_chevron),
                            contentDescription = null,
                            tint = colors.subText,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    val pressureColor = when (memSnapshot.pressureLevel) {
                        MemoryPressureLevel.NORMAL -> colors.text
                        MemoryPressureLevel.ELEVATED -> blendColors(colors.accent, colors.error, 0.55f)
                        MemoryPressureLevel.CRITICAL -> colors.error
                    }
                    val summaryText = if (memSnapshot.sysTotalBytes > 0L) {
                        stringResource(
                            R.string.canvas_memory_summary_fmt,
                            RuntimeMemoryPolicy.formatBytes(memSnapshot.appRssBytes),
                            RuntimeMemoryPolicy.formatBytes(memSnapshot.sysAvailBytes),
                        )
                    } else {
                        "..."
                    }
                    Text(
                        text = summaryText,
                        color = pressureColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1.1f)) {
                    Text(stringResource(R.string.canvas_info_total_drawn), color = colors.subText, fontSize = 11.sp)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(R.string.canvas_info_strokes_layers, vm.totalStrokes, vm.layerCount),
                        color = colors.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Column(modifier = Modifier.weight(0.9f)) {
                    Text(stringResource(R.string.canvas_info_drawing_time), color = colors.subText, fontSize = 11.sp)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        durationStr,
                        color = colors.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // 2. 工程与图层卡片 (Project & Layers Group - Zero Border Tiles)
        val saveRestricted = vm.isCollabFullSaveRestricted()
        val restrictedMsg = stringResource(R.string.collab_own_only_in_room_blocked)
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.canvas_group_project),
                color = colors.subText,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
            )
            if (saveRestricted) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                        .clip(RevoTheme.corners.paintShape(8.dp))
                        .background(colors.accent.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lock),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = restrictedMsg,
                        color = colors.text,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                CanvasActionTile(
                    icon = R.drawable.ic_save,
                    label = stringResource(R.string.common_save),
                    dimmed = saveRestricted,
                    onClick = {
                        if (saveRestricted) {
                            vm.showActionToast(restrictedMsg, R.drawable.ic_lock)
                            return@CanvasActionTile
                        }
                        onClose()
                        vm.saveProject(vm.docName) {
                            android.widget.Toast.makeText(
                                context,
                                resources.getString(R.string.canvas_toast_project_saved, vm.docName),
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                CanvasActionTile(
                    icon = R.drawable.ic_save_as,
                    label = stringResource(R.string.canvas_action_save_as),
                    dimmed = saveRestricted,
                    onClick = {
                        if (saveRestricted) {
                            vm.showActionToast(restrictedMsg, R.drawable.ic_lock)
                            return@CanvasActionTile
                        }
                        saveAsName = vm.docName + "_copy"
                        showSaveAsDialog = true
                    },
                    modifier = Modifier.weight(1f),
                )
                CanvasActionTile(
                    icon = R.drawable.ic_image,
                    label = stringResource(R.string.canvas_action_import_image),
                    onClick = { imagePickerLauncher.launch("image/*") },
                    modifier = Modifier.weight(1f),
                )
                CanvasActionTile(
                    icon = R.drawable.ic_stamp,
                    label = stringResource(R.string.canvas_action_stamp),
                    onClick = {
                        vm.stampVisibleLayers()
                        android.widget.Toast.makeText(
                            context,
                            resources.getString(R.string.canvas_toast_stamp_success),
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                        onClose()
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // 3. 变换与调整卡片 (Transform & Adjust Group - Zero Border Tiles)
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.canvas_group_transform),
                color = colors.subText,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                CanvasActionTile(
                    icon = R.drawable.ic_canvas_resize,
                    label = stringResource(R.string.canvas_action_resize),
                    onClick = {
                        onClose()
                        vm.enterCanvasAdjustMode(com.reverie.paint.model.CanvasAdjustMode.CROP_EXPAND)
                    },
                    modifier = Modifier.weight(1f),
                )
                // 画布翻转: 单击 = 视图翻转 (只镜像显示, 零开销, 可反复切),
                // 长按 = 完全翻转 (真的镜像每一层像素, 图层多时较慢), 且会把
                // 该轴的视图翻转复位, 免得看起来"翻了两次像没生效"。
                CanvasActionTile(
                    icon = R.drawable.ic_flip_horizontal,
                    label = stringResource(R.string.canvas_action_flip_h),
                    active = vm.viewFlipX,
                    onClick = {
                        vm.toggleViewFlipHorizontal()
                        onClose()
                    },
                    onLongClick = {
                        vm.flipCanvasHorizontalFull()
                        onClose()
                    },
                    modifier = Modifier.weight(1f),
                )
                CanvasActionTile(
                    icon = R.drawable.ic_flip_vertical,
                    label = stringResource(R.string.canvas_action_flip_v),
                    active = vm.viewFlipY,
                    onClick = {
                        vm.toggleViewFlipVertical()
                        onClose()
                    },
                    onLongClick = {
                        vm.flipCanvasVerticalFull()
                        onClose()
                    },
                    modifier = Modifier.weight(1f),
                )
                CanvasActionTile(
                    icon = R.drawable.ic_image_adjust,
                    label = stringResource(R.string.canvas_action_filters),
                    dimmed = vm.isCurrentLayerText && vm.selectedLayerIndices.isEmpty(),
                    onClick = {
                        val targets = vm.editTargetLayers().filter { idx ->
                            idx >= 0 &&
                                vm.layers.getOrNull(idx)?.let { !vm.activeTextLayers.containsKey(it.id) } != false
                        }
                        if (targets.isEmpty() && vm.isCurrentLayerText) {
                            vm.showActionToast(R.string.toast_text_layer_unsupported_op, R.drawable.ic_text)
                        } else {
                            onClose()
                            onOpenFilters?.invoke(targets)
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun CanvasActionTile(
    icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** 开关类动作的"已开启"态 (如视图翻转), 开启时整体高亮, 一眼能看出当前状态 */
    active: Boolean = false,
    dimmed: Boolean = false,
    /** 长按回调: 给了就启用长按 (画布翻转用长按 = 完全翻转) */
    onLongClick: (() -> Unit)? = null,
) {
    val colors = RevoTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val shape = RevoTheme.corners.paintShape(10.dp)
    val contentAlpha = if (dimmed) 0.45f else 1f
    val iconTint = (if (active) colors.accent else colors.icon).copy(alpha = contentAlpha)
    val labelColor = (if (active) colors.accent else colors.text).copy(alpha = contentAlpha)

    Column(
        modifier = modifier
            .pressScale(interaction, pressedScale = 0.94f)
            .clip(shape)
            .liquidHighlight(interaction, Color.Unspecified, radius = 24.dp)
            .background(
                if (active) colors.accent.copy(alpha = 0.16f)
                else settingsPanelContainerColor(darkAlpha = 0.55f),
            )
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                } else {
                    Modifier.clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
                },
            )
            .padding(vertical = 7.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            color = labelColor,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}
