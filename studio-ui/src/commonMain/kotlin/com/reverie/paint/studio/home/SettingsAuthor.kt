/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.studio.home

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
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.AuthorProfiles
import com.reverie.paint.studio.resources.*
import top.reverienook.revo.ui.RevoSmoothCornerShape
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
fun AuthorSettingsContent(
    profiles: AuthorProfiles,
    onChange: (AuthorProfiles) -> Unit,
    inputGuard: @Composable () -> Modifier = { Modifier },
    notify: (String) -> Unit = {},
) {
    val colors = RevoTheme.colors
    val profile = profiles.active.profile
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val cleared = stringResource(Res.string.author_cleared_toast)
    val nextName = stringResource(Res.string.author_profile_preset_name, (profiles.presets.size + 1).toString())
    fun update(value: AuthorProfile) = onChange(profiles.update(value))

    var showClearConfirmDialog by remember { mutableStateOf(false) }
    var showCreatePresetDialog by remember { mutableStateOf(false) }
    var showManagePresetsDialog by remember { mutableStateOf(false) }

    val quickLicenses = listOf(
        "All rights reserved",
        "CC BY-NC-SA 4.0",
        "CC BY 4.0",
        "CC0 1.0 Universal",
    )

    // 顶部名片预览卡片与预设切换
    AuthorProfileCard(
        profiles = profiles,
        onChange = onChange,
        notify = notify,
        onOpenCreatePreset = { showCreatePresetDialog = true },
        onOpenManagePresets = { showManagePresetsDialog = true },
    )

    Spacer(Modifier.height(8.dp))

    // Section 1: 总开关
    SettingsSection(stringResource(Res.string.author_category_enable))
    val enabled = stringResource(Res.string.author_switch_title)
    RevoSettingGroup {
        settingsRow(enabled, highlight == enabled) { title ->
            RevoSettingSwitch(
                icon = {
                    Icon(Icons.Rounded.AccountCircle, null, Modifier.size(22.dp), LocalContentColor.current)
                },
                title = title,
                summary = stringResource(Res.string.author_switch_summary),
                checked = profile.enabled,
                onCheckedChange = { update(profile.copy(enabled = it)) },
            )
        }
    }

    Spacer(Modifier.height(8.dp))

    SettingsSection(stringResource(Res.string.author_category_info))
    val fullName = stringResource(Res.string.author_field_full_name)
    val nickname = stringResource(Res.string.author_field_nickname)
    val organization = stringResource(Res.string.author_field_organization)
    RevoSettingGroup {
        settingsRow(fullName, highlight == fullName) { title ->
            SettingsTextInput(
                inputGuard = inputGuard,
                label = title,
                value = profile.name,
                clearable = true,
                onValueChange = { update(profile.copy(name = it)) },
            )
        }
        settingsRow(nickname, highlight == nickname) { title ->
            SettingsTextInput(
                inputGuard = inputGuard,
                label = title,
                value = profile.nickname,
                clearable = true,
                onValueChange = { update(profile.copy(nickname = it)) },
            )
        }
        settingsRow(organization, highlight == organization) { title ->
            SettingsTextInput(
                inputGuard = inputGuard,
                label = title,
                value = profile.organization,
                clearable = true,
                onValueChange = { update(profile.copy(organization = it)) },
            )
        }
    }

    SettingsSection(stringResource(Res.string.author_category_contact))
    val email = stringResource(Res.string.author_field_email)
    val website = stringResource(Res.string.author_field_website)
    RevoSettingGroup {
        settingsRow(email, highlight == email) { title ->
            SettingsTextInput(
                inputGuard = inputGuard,
                label = title,
                value = profile.email,
                clearable = true,
                keyboardType = KeyboardType.Email,
                onValueChange = { update(profile.copy(email = it)) },
            )
        }
        settingsRow(website, highlight == website) { title ->
            SettingsTextInput(
                inputGuard = inputGuard,
                label = title,
                value = profile.website,
                clearable = true,
                keyboardType = KeyboardType.Uri,
                onValueChange = { update(profile.copy(website = it)) },
            )
        }
    }

    SettingsSection(stringResource(Res.string.author_category_copyright))
    val copyright = stringResource(Res.string.author_field_copyright)
    RevoSettingCard(modifier = Modifier.settingsAnchor(copyright), highlighted = highlight == copyright) {
        SettingsTextInput(
            inputGuard = inputGuard,
            label = copyright,
            value = profile.copyright,
            clearable = true,
            imeAction = ImeAction.Done,
            onValueChange = { update(profile.copy(copyright = it)) },
        )
        Text(
            text = stringResource(Res.string.author_templates_label),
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
                    onClick = { update(profile.copy(copyright = license)) },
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
            Text(stringResource(Res.string.author_clear_fields))
        }
    }

    // 二次确认清空对话框
    if (showClearConfirmDialog) {
        RevoConfirmDialog(
            title = stringResource(Res.string.author_clear_confirm_title),
            message = stringResource(Res.string.author_clear_confirm_msg),
            confirmText = stringResource(Res.string.clear),
            cancelText = stringResource(Res.string.cancel),
            isDestructive = true,
            onConfirm = {
                update(AuthorProfile(enabled = profile.enabled))
                showClearConfirmDialog = false
                notify(cleared)
            },
            onDismissRequest = { showClearConfirmDialog = false },
        )
    }

    // 新建预设对话框
    if (showCreatePresetDialog) {
        var newPresetName by remember { mutableStateOf("") }
        RevoDialogSurface(
            onDismissRequest = { showCreatePresetDialog = false },
            modifier = Modifier.widthIn(max = 360.dp),
        ) {
            Text(
                text = stringResource(Res.string.author_preset_create_dialog_title),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(14.dp))
            RevoTextInput(
                value = newPresetName,
                onValueChange = { newPresetName = it },
                placeholder = stringResource(Res.string.author_preset_default_name),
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
                ) { Text(stringResource(Res.string.cancel)) }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    primary = true,
                    onClick = {
                        onChange(profiles.create(newPresetName.ifBlank { nextName }))
                        showCreatePresetDialog = false
                    },
                ) { Text(stringResource(Res.string.confirm)) }
            }
        }
    }

    // 预设管理对话框
    if (showManagePresetsDialog) {
        AuthorPresetManageDialog(
            profiles = profiles,
            onChange = onChange,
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
    profiles: AuthorProfiles,
    onChange: (AuthorProfiles) -> Unit,
    notify: (String) -> Unit,
    onOpenCreatePreset: () -> Unit,
    onOpenManagePresets: () -> Unit,
) {
    val colors = RevoTheme.colors
    val profile = profiles.active.profile
    var showDropdown by remember { mutableStateOf(false) }

    val defaultName = stringResource(Res.string.author_preset_default_name)
    val presetName = profiles.active.name.ifBlank { defaultName }

    val displayName = if (profile.nickname.isNotBlank()) {
        profile.nickname
    } else if (profile.name.isNotBlank()) {
        profile.name
    } else {
        stringResource(Res.string.author_card_anonymous)
    }

    val subtitle = if (profile.organization.isNotBlank()) {
        profile.organization
    } else if (profile.email.isNotBlank()) {
        profile.email
    } else {
        stringResource(Res.string.author_card_anonymous_desc)
    }

    val initials = (profile.nickname.ifBlank { profile.name }).trim()
    val initialChar = initials.take(if (initials.firstOrNull()?.isHighSurrogate() == true) 2 else 1).uppercase()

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
                            painter = painterResource(Res.drawable.ic_author),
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
                        profiles.presets.forEach { preset ->
                            val title = preset.name.ifBlank { defaultName }
                            val switched = stringResource(Res.string.author_preset_switched_toast, title)
                            val isActive = preset.id == profiles.activeId
                            RevoDropdownMenuItem(
                                text = title,
                                selected = isActive,
                                onClick = {
                                    showDropdown = false
                                    onChange(profiles.select(preset.id))
                                    notify(switched)
                                },
                            )
                        }

                        HorizontalDivider(
                            color = colors.hairline,
                            thickness = 0.6.dp,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )

                        RevoDropdownMenuItem(
                            text = stringResource(Res.string.author_preset_create_action),
                            textColor = colors.accent,
                            onClick = {
                                showDropdown = false
                                onOpenCreatePreset()
                            },
                        )

                        RevoDropdownMenuItem(
                            text = stringResource(Res.string.author_preset_manage_action),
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
                        if (isEnabled) Res.string.author_tag_enabled else Res.string.author_tag_disabled,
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
    profiles: AuthorProfiles,
    onChange: (AuthorProfiles) -> Unit,
    onDismiss: () -> Unit,
    onCreateNew: () -> Unit,
) {
    val colors = RevoTheme.colors
    var presetToRename by remember { mutableStateOf<AuthorProfilePreset?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var presetToDelete by remember { mutableStateOf<AuthorProfilePreset?>(null) }

    RevoDialogSurface(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 420.dp),
    ) {
        Text(
            text = stringResource(Res.string.author_preset_manage_title),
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
            val presetRowShape = RevoSmoothCornerShape(RevoTheme.corners.md)
            val fallback = stringResource(Res.string.author_preset_default_name)
            profiles.presets.forEach { preset ->
                val title = preset.name.ifBlank { fallback }
                val duplicate = stringResource(Res.string.common_copy_suffix, title)
                val isActive = preset.id == profiles.activeId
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
                                onChange(profiles.select(preset.id))
                            },
                    ) {
                        Text(
                            text = title,
                            color = if (isActive) colors.accent else colors.text,
                            fontSize = 13.sp,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }

                    // 复制预设
                    RevoIconButton(
                        description = stringResource(Res.string.author_preset_duplicate),
                        onClick = { onChange(profiles.duplicate(preset.id, duplicate)) },
                        size = 32.dp,
                        iconSize = 16.dp,
                        tint = colors.subText,
                    ) { tint, size ->
                        Icon(painterResource(Res.drawable.ic_copy), null, Modifier.size(size), tint)
                    }

                    // 重命名预设
                    RevoIconButton(
                        description = stringResource(Res.string.author_preset_rename_dialog_title),
                        onClick = {
                            presetToRename = preset
                            renameDraft = title
                        },
                        size = 32.dp,
                        iconSize = 16.dp,
                        tint = colors.subText,
                    ) { tint, size ->
                        Icon(Icons.Rounded.Edit, null, Modifier.size(size), tint)
                    }

                    // 删除预设 (保留至少 1 项)
                    if (profiles.presets.size > 1) {
                        RevoIconButton(
                            description = stringResource(Res.string.common_delete),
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
            ) { Text(stringResource(Res.string.author_preset_create_action)) }
            Spacer(Modifier.width(8.dp))
            RevoTextButton(
                primary = true,
                onClick = onDismiss,
            ) { Text(stringResource(Res.string.common_done)) }
        }
    }

    // 重命名子对话框
    if (presetToRename != null) {
        val target = presetToRename!!
        RevoDialogSurface(
            onDismissRequest = { presetToRename = null },
            modifier = Modifier.widthIn(max = 360.dp),
        ) {
            Text(
                text = stringResource(Res.string.author_preset_rename_dialog_title),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(14.dp))
            RevoTextInput(
                value = renameDraft,
                onValueChange = { renameDraft = it },
                placeholder = stringResource(Res.string.author_preset_default_name),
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
                ) { Text(stringResource(Res.string.cancel)) }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    primary = true,
                    onClick = {
                        onChange(profiles.rename(target.id, renameDraft))
                        presetToRename = null
                    },
                ) { Text(stringResource(Res.string.confirm)) }
            }
        }
    }

    // 删除确认子对话框
    if (presetToDelete != null) {
        val target = presetToDelete!!
        RevoConfirmDialog(
            title = stringResource(Res.string.author_preset_delete_confirm_title),
            message = stringResource(Res.string.author_preset_delete_confirm_msg),
            confirmText = stringResource(Res.string.common_delete),
            cancelText = stringResource(Res.string.cancel),
            isDestructive = true,
            onConfirm = {
                onChange(profiles.delete(target.id))
                presetToDelete = null
            },
            onDismissRequest = { presetToDelete = null },
        )
    }
}
