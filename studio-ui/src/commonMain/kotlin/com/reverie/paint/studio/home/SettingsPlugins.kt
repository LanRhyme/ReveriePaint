// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.plugin.ResourcePack
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

class ResourcePackImport(val pack: ResourcePack, val install: ((ResourcePack) -> Unit) -> Unit)

class ResourcePackActions(
    val loadError: Boolean,
    val inspect: (String, (ResourcePackImport) -> Unit) -> Unit,
    val setEnabled: (ids: Set<String>, enabled: Boolean, confirmPermission: Boolean) -> Unit,
    val uninstall: (String) -> Unit,
    val copyPalettes: (ResourcePack, () -> Unit) -> Unit,
)

@Composable
internal fun ResourcePackSettings(state: StudioState, actions: ResourcePackActions, notify: (String) -> Unit) {
    val colors = RevoTheme.colors
    val motion = RevoTheme.motion
    val packs = state.resourcePacks
    val importTitle = stringResource(Res.string.plugin_import)
    val support = stringResource(Res.string.plugin_pack_support)
    val copied = stringResource(Res.string.plugin_pack_loaded)
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<ResourcePackImport?>(null) }
    var detail by remember { mutableStateOf<String?>(null) }
    var remove by remember { mutableStateOf<ResourcePack?>(null) }
    var prompts by remember { mutableStateOf<List<ResourcePack>>(emptyList()) }
    val visible = remember(packs, query) {
        val keyword = query.trim()
        packs.filter { pack ->
            listOf(pack.name, pack.id, pack.author).any { it.contains(keyword, ignoreCase = true) }
        }
    }
    fun toggle(items: List<ResourcePack>, enabled: Boolean) {
        if (state.busy) return
        val (prompt, ready) = items.partition { enabled && it.needsPermission }
        prompts = prompt
        val changing = ready.filter { it.enabled != enabled }
        if (changing.isNotEmpty()) actions.setEnabled(changing.map { it.id }.toSet(), enabled, false)
    }

    Spacer(Modifier.height(14.dp))
    PluginActionHeaderCard(
        totalCount = packs.size, enabledCount = packs.count { it.enabled },
        attentionCount = packs.count { it.needsPermission }, showStats = true,
        cardColor = colors.panel, innerChipColor = colors.panelHi, importBusy = state.busy,
        updateCount = 0, hasVisiblePlugins = visible.isNotEmpty(), sandboxInfoExpanded = expanded,
        canImport = !actions.loadError,
        onImportClick = { actions.inspect(importTitle) { pending = it } },
        onEnableAll = { toggle(visible, true) }, onDisableAll = { toggle(visible, false) },
        onToggleSandboxInfo = { expanded = !expanded }, modifier = Modifier.settingsAnchor(importTitle),
    )
    AnimatedVisibility(expanded, enter = motion.expandEnter(), exit = motion.collapseExit()) {
        Text(support, Modifier.padding(12.dp), color = colors.subText, fontSize = 12.sp)
    }
    if (actions.loadError) {
        Text(
            stringResource(Res.string.plugin_pack_store_error), color = colors.error,
            fontSize = 13.sp, modifier = Modifier.padding(12.dp),
        )
    } else if (packs.isEmpty()) {
        Spacer(Modifier.height(14.dp))
        PluginEmptyState(colors.panel, Modifier.heightIn(min = 148.dp), support)
    } else {
        Spacer(Modifier.height(8.dp))
        RevoSearchBar(
            query = query, onQueryChange = { query = it },
            placeholder = stringResource(Res.string.plugin_manager_search_hint),
            clearDescription = stringResource(Res.string.clear), modifier = Modifier.fillMaxWidth(),
        )
        if (visible.isEmpty()) {
            Text(stringResource(Res.string.plugin_manager_no_match), Modifier.padding(14.dp), color = colors.subText)
        }
        val groups = listOf(
            Res.string.plugin_manager_group_enabled to visible.filter { it.enabled },
            Res.string.plugin_manager_group_pending to visible.filter { it.needsPermission },
            Res.string.plugin_manager_group_disabled to visible.filter { !it.needsPermission && !it.enabled },
        )
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((label, items) in groups) {
                if (items.isEmpty()) continue
                PluginGroupTitle(stringResource(label))
                for (pack in items) key(pack.id) {
                    val version = stringResource(Res.string.plugin_version, pack.version)
                    val subtitle = if (pack.author.isBlank()) version
                    else version + " · " + stringResource(Res.string.plugin_author, pack.author)
                    PluginEntryCard(
                        name = pack.name, subtitle = subtitle, description = pack.description,
                        enabled = pack.enabled, onToggle = { toggle(listOf(pack), it) },
                        onDetails = { detail = pack.id },
                        icon = {
                            Box(
                                Modifier.size(38.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                                    .background(colors.subText.copy(alpha = .14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painterResource(Res.drawable.ic_plugin), null, Modifier.size(18.dp), colors.subText,
                                )
                            }
                        },
                        badges = {
                            val status = if (pack.needsPermission) Res.string.plugin_detail_status_pending
                            else Res.string.plugin_type_resource_pack
                            PluginStatusPill(
                                stringResource(status), if (pack.needsPermission) colors.warning else colors.subText,
                            )
                        },
                    )
                }
            }
        }
    }

    pending?.let { plan ->
        val pack = plan.pack
        val replace = packs.any { it.id == pack.id }
        val message = if (replace) stringResource(Res.string.plugin_pack_replace) else support
        RevoConfirmDialog(
            title = stringResource(Res.string.plugin_market_confirm_install_title, pack.name, pack.version),
            message = "${pack.id}\n\n$message", isDestructive = replace,
            confirmText = stringResource(Res.string.plugin_market_install),
            cancelText = stringResource(Res.string.common_cancel),
            onConfirm = {
                pending = null
                plan.install { if (it.needsPermission) prompts = listOf(it) }
            },
            onDismissRequest = { pending = null },
        )
    }
    packs.find { it.id == detail }?.let { pack ->
        PackDetails(
            pack, onDismiss = { detail = null }, onRemove = { remove = pack },
            onEnable = { toggle(listOf(pack), true) },
            onCopy = {
                detail = null
                actions.copyPalettes(pack) { notify(copied) }
            },
            onGradient = { index ->
                state.gradient = state.gradient.copy(stops = pack.gradients[index].stops)
                detail = null
            },
        )
    }
    if (!state.busy) prompts.firstOrNull()?.let { pack ->
        PluginPermissionPrompt(
            pack.name, pack.auth.declared, body = stringResource(Res.string.plugin_pack_grant),
            onAllow = {
                prompts = prompts.drop(1)
                actions.setEnabled(setOf(pack.id), true, true)
            },
            onDeny = { prompts = prompts.drop(1) },
        )
    }
    remove?.let { pack ->
        PluginRemovalPrompt(
            pack.name, message = stringResource(Res.string.plugin_pack_remove),
            onConfirm = {
                detail = null
                remove = null
                actions.uninstall(pack.id)
            },
            onDismiss = { remove = null },
        )
    }
}

@Composable
private fun PackDetails(
    pack: ResourcePack, onDismiss: () -> Unit, onRemove: () -> Unit, onEnable: () -> Unit,
    onCopy: () -> Unit, onGradient: (Int) -> Unit,
) {
    val colors = RevoTheme.colors
    RevoDialogSurface(onDismiss, maxWidth = 480.dp, containerColor = colors.panel) {
        Text(pack.name, fontSize = 17.sp, color = colors.text, fontWeight = FontWeight.Bold)
        Text(pack.id, fontSize = 12.sp, color = colors.subText)
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (pack.description.isNotBlank()) Text(pack.description, fontSize = 13.sp, color = colors.subText)
            PluginGroupTitle(stringResource(Res.string.plugin_permissions_title))
            for (permission in pack.auth.declared) PermissionRow(permission, permission in pack.auth.granted)
            if (!pack.enabled) {
                RevoTextButton(onEnable, primary = true) {
                    Text(stringResource(Res.string.plugin_detail_enable_now))
                }
            } else {
                if (pack.palettes.isNotEmpty()) {
                    Text(pack.palettes.joinToString(" · ") { it.name }, fontSize = 12.sp, color = colors.text)
                    RevoTextButton(onCopy, primary = true) { Text(stringResource(Res.string.plugin_palette_import)) }
                }
                if (pack.gradients.isNotEmpty()) PluginGroupTitle(stringResource(Res.string.plugin_pack_gradient))
                pack.gradients.forEachIndexed { index, gradient ->
                    RevoTextButton({ onGradient(index) }) {
                        val ramp = gradient.stops.map { it.position to Color(it.colorArgb) }.toTypedArray()
                        Spacer(Modifier.size(64.dp, 16.dp).background(Brush.horizontalGradient(*ramp)))
                        Spacer(Modifier.width(8.dp))
                        Text(gradient.name, fontSize = 13.sp)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            RevoTextButton(onRemove, contentColor = colors.error) { Text(stringResource(Res.string.plugin_uninstall)) }
            RevoTextButton(onDismiss) { Text(stringResource(Res.string.common_close)) }
        }
    }
}
