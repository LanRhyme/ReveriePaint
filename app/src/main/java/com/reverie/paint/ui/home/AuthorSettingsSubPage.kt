/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.createAuthorProfilePreset
import com.reverie.paint.core.deleteAuthorProfilePreset
import com.reverie.paint.core.duplicateAuthorProfilePreset
import com.reverie.paint.core.renameAuthorProfilePreset
import com.reverie.paint.core.switchAuthorProfile
import com.reverie.paint.core.updateAuthorProfile
import com.reverie.paint.model.AuthorProfile
import com.reverie.paint.model.AuthorProfilePreset
import top.reverienook.revo.ui.RevoBadge
import top.reverienook.revo.ui.RevoButton
import top.reverienook.revo.ui.RevoChevronIcon
import top.reverienook.revo.ui.RevoChip
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoSettingCard
import top.reverienook.revo.ui.RevoSettingGroup
import top.reverienook.revo.ui.RevoSettingSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTextInput
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun AuthorSettingsSubPage(
    vm: PaintViewModel,
    showBackButton: Boolean = true,
    compact: Boolean = false,
    onBack: () -> Unit,
) {
    val colors = RevoTheme.colors
    val context = LocalContext.current
    val profile = vm.authorProfile

    var showClearConfirmDialog by remember { mutableStateOf(false) }
    var showCreatePresetDialog by remember { mutableStateOf(false) }
    var showManagePresetsDialog by remember { mutableStateOf(false) }

    val quickLicenses = listOf(
        "All rights reserved",
        "CC BY-NC-SA 4.0",
        "CC BY 4.0",
        "CC0 1.0 Universal",
    )

    PaintSettingsPage(
        title = R.string.author_settings_title,
        subtitle = R.string.author_settings_subtitle,
        showBackButton = showBackButton,
        compact = compact,
        onBack = onBack,
    ) {
        // 顶部名片预览卡片与预设切换
        AuthorProfileCard(
            vm = vm,
            profile = profile,
            onOpenCreatePreset = { showCreatePresetDialog = true },
            onOpenManagePresets = { showManagePresetsDialog = true },
        )

        Spacer(Modifier.height(8.dp))

        // Section 1: 总开关
        SettingCategoryTitle(stringResource(R.string.author_category_enable))
        val enabled = stringResource(R.string.author_switch_title)
        RevoSettingGroup {
            searchItem(enabled) { title ->
                RevoSettingSwitch(
                    icon = { SettingIcon(Icons.Rounded.AccountCircle, tint = LocalContentColor.current) },
                    title = title,
                    summary = stringResource(R.string.author_switch_summary),
                    checked = profile.enabled,
                    onCheckedChange = { vm.updateAuthorProfile(profile.copy(enabled = it)) },
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        SettingCategoryTitle(stringResource(R.string.author_category_info))
        RevoSettingGroup {
            item {
                PaintSettingInput(
                    vm = vm,
                    label = stringResource(R.string.author_field_full_name),
                    value = profile.name,
                    clearable = true,
                    onValueChange = { vm.updateAuthorProfile(profile.copy(name = it)) },
                )
            }
            item {
                PaintSettingInput(
                    vm = vm,
                    label = stringResource(R.string.author_field_nickname),
                    value = profile.nickname,
                    clearable = true,
                    onValueChange = { vm.updateAuthorProfile(profile.copy(nickname = it)) },
                )
            }
            item {
                PaintSettingInput(
                    vm = vm,
                    label = stringResource(R.string.author_field_organization),
                    value = profile.organization,
                    clearable = true,
                    onValueChange = { vm.updateAuthorProfile(profile.copy(organization = it)) },
                )
            }
        }

        SettingCategoryTitle(stringResource(R.string.author_category_contact))
        RevoSettingGroup {
            item {
                PaintSettingInput(
                    vm = vm,
                    label = stringResource(R.string.author_field_email),
                    value = profile.email,
                    clearable = true,
                    keyboardType = KeyboardType.Email,
                    onValueChange = { vm.updateAuthorProfile(profile.copy(email = it)) },
                )
            }
            item {
                PaintSettingInput(
                    vm = vm,
                    label = stringResource(R.string.author_field_website),
                    value = profile.website,
                    clearable = true,
                    keyboardType = KeyboardType.Uri,
                    onValueChange = { vm.updateAuthorProfile(profile.copy(website = it)) },
                )
            }
        }

        SettingCategoryTitle(stringResource(R.string.author_category_copyright))
        RevoSettingCard {
            PaintSettingInput(
                vm = vm,
                label = stringResource(R.string.author_field_copyright),
                value = profile.copyright,
                clearable = true,
                imeAction = ImeAction.Done,
                onValueChange = { vm.updateAuthorProfile(profile.copy(copyright = it)) },
            )
            Text(
                text = stringResource(R.string.author_templates_label),
                modifier = Modifier.padding(horizontal = 16.dp),
                color = colors.subText,
                fontSize = 12.sp,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                quickLicenses.forEach { license ->
                    RevoChip(
                        text = license,
                        selected = profile.copyright.trim().equals(license, ignoreCase = true),
                        onClick = { vm.updateAuthorProfile(profile.copy(copyright = license)) },
                    )
                }
            }
        }

        if (profile.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            RevoButton(
                onClick = { showClearConfirmDialog = true },
                modifier = Modifier.fillMaxWidth(),
                containerColor = colors.error.copy(alpha = 0.10f),
                contentColor = colors.error,
            ) {
                Icon(Icons.Rounded.DeleteOutline, null, Modifier.size(18.dp))
                Text(stringResource(R.string.author_clear_fields))
            }
        }
    }

    // 二次确认清空对话框
    if (showClearConfirmDialog) {
        RevoConfirmDialog(
            title = stringResource(R.string.author_clear_confirm_title),
            message = stringResource(R.string.author_clear_confirm_msg),
            confirmText = stringResource(R.string.clear),
            cancelText = stringResource(R.string.cancel),
            isDestructive = true,
            onConfirm = {
                vm.updateAuthorProfile(AuthorProfile(enabled = profile.enabled))
                showClearConfirmDialog = false
                Toast.makeText(context, R.string.author_cleared_toast, Toast.LENGTH_SHORT).show()
            },
            onDismissRequest = { showClearConfirmDialog = false },
        )
    }

    // 新建预设对话框
    if (showCreatePresetDialog) {
        var newPresetName by remember { mutableStateOf("") }
        RevoDialogSurface(
            onDismissRequest = { showCreatePresetDialog = false },
            shape = RoundedCornerShape(RevoTheme.corners.dialog),
            modifier = Modifier.widthIn(max = 360.dp),
        ) {
            Text(
                text = stringResource(R.string.author_preset_create_dialog_title),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(14.dp))
            RevoTextInput(
                value = newPresetName,
                onValueChange = { newPresetName = it },
                placeholder = stringResource(R.string.author_preset_default_name),
            )
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RevoTextButton(
                    contentColor = colors.subText,
                    onClick = { showCreatePresetDialog = false },
                ) { Text(stringResource(R.string.cancel)) }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    primary = true,
                    onClick = {
                        vm.createAuthorProfilePreset(newPresetName)
                        showCreatePresetDialog = false
                    },
                ) { Text(stringResource(R.string.confirm)) }
            }
        }
    }

    // 预设管理对话框
    if (showManagePresetsDialog) {
        AuthorPresetManageDialog(
            vm = vm,
            onDismiss = { showManagePresetsDialog = false },
            onCreateNew = {
                showManagePresetsDialog = false
                showCreatePresetDialog = true
            },
        )
    }
}

/** 顶部名片预览卡片 */
@Composable
private fun AuthorProfileCard(
    vm: PaintViewModel,
    profile: AuthorProfile,
    onOpenCreatePreset: () -> Unit,
    onOpenManagePresets: () -> Unit,
) {
    val colors = RevoTheme.colors
    val context = LocalContext.current
    var showDropdown by remember { mutableStateOf(false) }

    val activePreset = vm.authorProfilePresets.firstOrNull { it.id == vm.activeAuthorProfileId }
    val presetName = activePreset?.name ?: stringResource(R.string.author_preset_default_name)

    val displayName = if (profile.nickname.isNotBlank()) {
        profile.nickname
    } else if (profile.name.isNotBlank()) {
        profile.name
    } else {
        stringResource(R.string.author_card_anonymous)
    }

    val subtitle = if (profile.organization.isNotBlank()) {
        profile.organization
    } else if (profile.email.isNotBlank()) {
        profile.email
    } else {
        stringResource(R.string.author_card_anonymous_desc)
    }

    val initialChar = (profile.nickname.ifBlank { profile.name }).trim().take(1).uppercase()
    val switchToastFormat = stringResource(R.string.author_preset_switched_toast)

    RevoSettingCard {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 莫兰迪色调头像徽章
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(CircleShape)
                        .background(colors.accent.copy(alpha = 0.16f))
                        .border(1.5.dp, colors.accent.copy(alpha = 0.40f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (initialChar.isNotEmpty()) {
                        Text(
                            text = initialChar,
                            color = colors.accent,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_author),
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))

                // 创作者姓名与机构预览
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName,
                        color = colors.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        color = colors.subText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.width(8.dp))

                Box(Modifier.widthIn(max = 150.dp)) {
                    RevoTextButton(onClick = { showDropdown = true }) {
                        Text(presetName, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        RevoChevronIcon(expanded = showDropdown, size = 12.dp)
                    }
                    RevoDropdownMenu(
                        expanded = showDropdown,
                        onDismissRequest = { showDropdown = false },
                    ) {
                        vm.authorProfilePresets.forEach { preset ->
                            val isActive = preset.id == vm.activeAuthorProfileId
                            RevoDropdownMenuItem(
                                text = preset.name,
                                selected = isActive,
                                onClick = {
                                    showDropdown = false
                                    vm.switchAuthorProfile(preset.id)
                                    Toast.makeText(
                                        context,
                                        String.format(switchToastFormat, preset.name),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                },
                            )
                        }

                        HorizontalDivider(
                            color = colors.hairline,
                            thickness = 0.6.dp,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )

                        RevoDropdownMenuItem(
                            text = stringResource(R.string.author_preset_create_action),
                            textColor = colors.accent,
                            onClick = {
                                showDropdown = false
                                onOpenCreatePreset()
                            },
                        )

                        RevoDropdownMenuItem(
                            text = stringResource(R.string.author_preset_manage_action),
                            textColor = colors.subText,
                            onClick = {
                                showDropdown = false
                                onOpenManagePresets()
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // 状态标签与版权标识
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val isEnabled = profile.enabled
                RevoBadge(
                    text = stringResource(
                        if (isEnabled) R.string.author_tag_enabled else R.string.author_tag_disabled,
                    ),
                    contentColor = if (isEnabled) colors.accent else colors.subText,
                    containerColor = (if (isEnabled) colors.accent else colors.subText).copy(alpha = 0.12f),
                )
                if (profile.copyright.isNotBlank()) {
                    RevoBadge(profile.copyright, containerColor = colors.panelHi, contentColor = colors.subText)
                }
            }
        }
    }
}

@Composable
private fun AuthorPresetManageDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
    onCreateNew: () -> Unit,
) {
    val colors = RevoTheme.colors
    var presetToRename by remember { mutableStateOf<AuthorProfilePreset?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var presetToDelete by remember { mutableStateOf<AuthorProfilePreset?>(null) }

    RevoDialogSurface(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(RevoTheme.corners.dialog),
        modifier = Modifier.widthIn(max = 420.dp),
    ) {
        Text(
            text = stringResource(R.string.author_preset_manage_title),
            color = colors.text,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(14.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 340.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val presetRowShape = RoundedCornerShape(RevoTheme.corners.md)
            vm.authorProfilePresets.forEach { preset ->
                val isActive = preset.id == vm.activeAuthorProfileId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(presetRowShape)
                        .background(if (isActive) colors.accent.copy(alpha = 0.12f) else colors.panel)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                vm.switchAuthorProfile(preset.id)
                            },
                    ) {
                        Text(
                            text = preset.name,
                            color = if (isActive) colors.accent else colors.text,
                            fontSize = 13.sp,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }

                    // 复制预设
                    RevoIconButton(
                        description = stringResource(R.string.author_preset_duplicate),
                        onClick = { vm.duplicateAuthorProfilePreset(preset.id) },
                        size = 32.dp,
                        iconSize = 16.dp,
                        tint = colors.subText,
                    ) { tint, size ->
                        Icon(painterResource(R.drawable.ic_copy), null, Modifier.size(size), tint)
                    }

                    // 重命名预设
                    RevoIconButton(
                        description = stringResource(R.string.author_preset_rename_dialog_title),
                        onClick = {
                                presetToRename = preset
                                renameDraft = preset.name
                            },
                        size = 32.dp,
                        iconSize = 16.dp,
                        tint = colors.subText,
                    ) { tint, size ->
                        Icon(Icons.Rounded.Edit, null, Modifier.size(size), tint)
                    }

                    // 删除预设 (保留至少 1 项)
                    if (vm.authorProfilePresets.size > 1) {
                        RevoIconButton(
                            description = stringResource(R.string.common_delete),
                            onClick = { presetToDelete = preset },
                            size = 32.dp,
                            iconSize = 16.dp,
                            tint = colors.error,
                        ) { tint, size ->
                            Icon(Icons.Rounded.DeleteOutline, null, Modifier.size(size), tint)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoTextButton(
                contentColor = colors.accent,
                onClick = onCreateNew,
            ) { Text(stringResource(R.string.author_preset_create_action)) }
            Spacer(Modifier.width(8.dp))
            RevoTextButton(
                primary = true,
                onClick = onDismiss,
            ) { Text(stringResource(R.string.common_done)) }
        }
    }

    // 重命名子对话框
    if (presetToRename != null) {
        val target = presetToRename!!
        RevoDialogSurface(
            onDismissRequest = { presetToRename = null },
            shape = RoundedCornerShape(RevoTheme.corners.dialog),
            modifier = Modifier.widthIn(max = 360.dp),
        ) {
            Text(
                text = stringResource(R.string.author_preset_rename_dialog_title),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(14.dp))
            RevoTextInput(
                value = renameDraft,
                onValueChange = { renameDraft = it },
                placeholder = stringResource(R.string.author_preset_default_name),
            )
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RevoTextButton(
                    contentColor = colors.subText,
                    onClick = { presetToRename = null },
                ) { Text(stringResource(R.string.cancel)) }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    primary = true,
                    onClick = {
                        vm.renameAuthorProfilePreset(target.id, renameDraft)
                        presetToRename = null
                    },
                ) { Text(stringResource(R.string.confirm)) }
            }
        }
    }

    // 删除确认子对话框
    if (presetToDelete != null) {
        val target = presetToDelete!!
        RevoConfirmDialog(
            title = stringResource(R.string.author_preset_delete_confirm_title),
            message = stringResource(R.string.author_preset_delete_confirm_msg),
            confirmText = stringResource(R.string.common_delete),
            cancelText = stringResource(R.string.cancel),
            isDestructive = true,
            onConfirm = {
                vm.deleteAuthorProfilePreset(target.id)
                presetToDelete = null
            },
            onDismissRequest = { presetToDelete = null },
        )
    }
}
