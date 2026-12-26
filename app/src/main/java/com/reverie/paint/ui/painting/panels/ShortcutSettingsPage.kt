/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.commitBindings
import com.reverie.paint.core.exportShortcutScheme
import com.reverie.paint.core.findShortcutConflictsFor
import com.reverie.paint.core.getShortcutKeys
import com.reverie.paint.core.getString
import com.reverie.paint.core.keyEventToString
import com.reverie.paint.core.pluginShortcutsRevision
import com.reverie.paint.core.resetShortcuts
import com.reverie.paint.core.setShortcutKeys
import com.reverie.paint.core.showActionToast
import com.reverie.paint.model.DragKey
import com.reverie.paint.model.MAX_SHORTCUT_KEYS_PER_ACTION
import com.reverie.paint.model.ShortcutCategory
import com.reverie.paint.model.ShortcutDefinition
import com.reverie.paint.model.ShortcutPreset
import com.reverie.paint.model.allShortcutDefinitions
import com.reverie.paint.model.applyShortcutPresetPreservingPlugins
import com.reverie.paint.model.decodeShortcutBindings
import com.reverie.paint.model.dynamicShortcutDefinitions
import com.reverie.paint.model.findConflictingShortcutIds
import com.reverie.paint.model.findShortcutDefinition
import com.reverie.paint.model.isPluginShortcutId
import com.reverie.paint.model.isShortcutCustomized
import com.reverie.paint.model.mergeShortcutScheme
import com.reverie.paint.model.normalizeShortcut
import com.reverie.paint.model.resolveShortcutKeys
import com.reverie.paint.model.shortcutKeysOverlap
import com.reverie.paint.model.shortcutMatchesQuery
import com.reverie.paint.model.shortcutPresetOverrides
import com.reverie.paint.ui.home.settingsInputGuard
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.paintShape
import top.reverienook.revo.ui.RevoChip
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoRadioRow
import top.reverienook.revo.ui.RevoSearchBar
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoSettingCard
import top.reverienook.revo.ui.RevoSettingSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTextInput
import top.reverienook.revo.ui.RevoTheme

/** 待确认的冲突：动作、期望按键、被占用的其他动作。 */
private data class ShortcutConflictRequest(
    val defId: String,
    val keys: List<String>,
    val conflicts: List<ShortcutDefinition>,
)

private enum class CapsuleState { BOUND, EMPTY, CONFLICT }

/**
 * Bindings and modifier gestures share the same conflict and lookup rules.
 */
@Composable
internal fun ShortcutSettingsPage(
    vm: PaintViewModel,
    onBack: () -> Unit,
) {
    val colors = RevoTheme.colors
    var query by remember { mutableStateOf("") }
    var activeCategory by remember { mutableStateOf<ShortcutCategory?>(null) }
    var modifiers by remember { mutableStateOf(false) }
    var lookup by remember { mutableStateOf(false) }
    var exact by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(ShortcutStatus.ALL) }
    var group by remember { mutableStateOf(FilterGroup.ALL) }
    var preview by remember { mutableStateOf<Map<String, List<String>>?>(null) }
    var recordingId by remember { mutableStateOf<String?>(null) }
    var conflictRequest by remember { mutableStateOf<ShortcutConflictRequest?>(null) }
    var showPresetPicker by remember { mutableStateOf(false) }
    var showSchemeDialog by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }


    val bindings = vm.shortcutBindings
    val pluginRev = vm.pluginShortcutsRevision
    val allDefs = remember(pluginRev) { allShortcutDefinitions() }
    val hasPluginShortcuts = remember(pluginRev) { dynamicShortcutDefinitions().isNotEmpty() }
    val conflictIds = remember(bindings, pluginRev) { findConflictingShortcutIds(bindings) }
    val conflictCategories = remember(conflictIds, allDefs) {
        allDefs.filter { it.id in conflictIds }.map { it.category }.toSet()
    }
    val customizedCount = remember(bindings, allDefs) {
        allDefs.count { isShortcutCustomized(bindings, it) }
    }
    val builtInBindings = remember(bindings) {
        bindings.filterKeys { !isPluginShortcutId(it) }
    }
    val activePreset = remember(builtInBindings) {
        ShortcutPreset.entries.firstOrNull { shortcutPresetOverrides(it) == builtInBindings }
    }

    val visibleDefs = remember(query, exact, activeCategory, bindings, allDefs, status, group) {
        allDefs.filter { def ->
            val keys = resolveShortcutKeys(bindings, def)
            (activeCategory == null || def.category == activeCategory) &&
                (activeCategory != ShortcutCategory.FILTERS || group.accepts(def)) &&
                status.accepts(def, keys, conflictIds, bindings) &&
                if (exact) keys.any { shortcutKeysOverlap(query, it) }
                else shortcutMatchesQuery(def, def.dynamicLabel ?: vm.getString(def.nameRes), keys, query) ||
                    vm.getString(def.category.titleRes).contains(query, ignoreCase = true)
        }.groupBy { it.section }
    }
    fun save(def: ShortcutDefinition, keys: List<String>) {
        val conflicts = vm.findShortcutConflictsFor(def.id, keys)
        if (conflicts.isEmpty()) vm.setShortcutKeys(def.id, keys)
        else conflictRequest = ShortcutConflictRequest(def.id, keys, conflicts)
    }
    fun search(value: String, strict: Boolean = false) {
        query = value
        exact = strict
        activeCategory = null
        status = ShortcutStatus.ALL
        group = FilterGroup.ALL
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ShortcutPageHeader(
            title = stringResource(R.string.settings_shortcuts_title),
            onBack = onBack,
            onReset = { showResetConfirm = true },
        )
        ShortcutTabs(modifiers) { modifiers = it }
        if (modifiers) {
            ShortcutModifierPage(vm)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) {
                    RevoSearchBar(
                        query = query,
                        onQueryChange = { search(it) },
                        placeholder = stringResource(R.string.shortcut_search_hint),
                        clearDescription = stringResource(R.string.common_clear),
                        modifier = Modifier.settingsInputGuard(vm),
                    )
                }
                RevoChip(stringResource(R.string.shortcut_reverse_key), { lookup = true }, selected = exact)
            }
            ShortcutCategoryBar(
                activeCategory = activeCategory,
                conflictCategories = conflictCategories,
                showPluginsCategory = hasPluginShortcuts || activeCategory == ShortcutCategory.PLUGINS,
                onSelect = { search(""); activeCategory = it },
            )
            val list = rememberLazyListState()
            LaunchedEffect(query, exact, activeCategory, status, group) { list.scrollToItem(0) }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                state = list,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item {
                    ShortcutSchemeRow(
                        presetLabel = activePreset?.let { stringResource(it.labelRes) }
                            ?: stringResource(R.string.shortcut_preset_custom),
                        onOpenPresets = { showPresetPicker = true },
                        onOpenScheme = { showSchemeDialog = true },
                    )
                    ShortcutFilters(vm, status, { status = it }, group, { group = it },
                        activeCategory == ShortcutCategory.FILTERS)
                    Text(
                        stringResource(R.string.shortcut_total_count, visibleDefs.values.sumOf { it.size }) +
                            " · " + stringResource(R.string.shortcut_custom_count, customizedCount) +
                            if (conflictIds.isEmpty()) "" else " · " + pluralStringResource(
                                R.plurals.shortcut_conflict_count, conflictIds.size, conflictIds.size,
                            ),
                        color = if (conflictIds.isEmpty()) colors.subText else colors.error,
                        fontSize = 11.sp, modifier = Modifier.padding(6.dp),
                    )
                    if (exact) ShortcutSource(vm, query) { modifiers = true }
                }
                if (visibleDefs.isEmpty() && !(exact && DragKey.forKey(query) != null)) {
                    item {
                        Text(stringResource(R.string.shortcut_search_empty), color = colors.subText, fontSize = 12.sp)
                    }
                }
                visibleDefs.forEach { (section, defs) ->
                    item("section:" + section.id) {
                        val prefix = if (activeCategory == null) stringResource(section.category.titleRes) + " / " else ""
                        Text(prefix + stringResource(section.titleRes), color = colors.accent,
                            fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(6.dp))
                    }
                    items(defs.size, key = { defs[it].id }) { index ->
                        val def = defs[index]
                        ShortcutRow(
                            title = def.dynamicLabel ?: stringResource(def.nameRes),
                            keys = resolveShortcutKeys(bindings, def),
                            customized = isShortcutCustomized(bindings, def),
                            hasConflict = def.id in conflictIds,
                            onRecord = { recordingId = def.id },
                            onReset = { save(def, def.defaultKeys) },
                        )
                        if (def.id == "zoom_in" || def.id == "zoom_out") {
                            Text(stringResource(R.string.shortcut_zoom_hint), color = colors.subText,
                                fontSize = 10.sp, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        }
    }
    if (lookup) ShortcutLookup(vm, { lookup = false }) { key ->
        lookup = false
        search(key, true)
    }
    preview?.let { next ->
        val changes = (bindings.keys + next.keys).count { bindings[it] != next[it] }
        val conflicts = findConflictingShortcutIds(next)
        val unknown = next.keys.count { findShortcutDefinition(it) == null }
        val message = buildList {
            add(stringResource(R.string.shortcut_changed_count, changes))
            if (unknown > 0) add(stringResource(R.string.shortcut_unknown_count, unknown))
            if (conflicts.isNotEmpty()) {
                add(pluralStringResource(R.plurals.shortcut_conflict_count, conflicts.size, conflicts.size))
                allDefs.filter { it.id in conflicts }.take(5).forEach {
                    add(it.dynamicLabel ?: stringResource(it.nameRes))
                }
            }
        }
        RevoConfirmDialog(
            title = stringResource(R.string.shortcut_scheme_title),
            message = message.joinToString("\n"),
            onConfirm = { vm.commitBindings(next); preview = null },
            onDismissRequest = { preview = null },
            confirmText = stringResource(R.string.common_confirm),
            cancelText = stringResource(R.string.common_cancel),
        )
    }

    // ---- 按键录制 ----
    recordingId?.let { id ->
        findShortcutDefinition(id)?.let { def ->
            ShortcutRecordDialog(
                vm = vm,
                def = def,
                onDismiss = { recordingId = null },
                onSave = { keys ->
                    save(def, keys)
                    recordingId = null
                },
            )
        }
    }

    // ---- 冲突确认 ----
    conflictRequest?.let { request ->
        ShortcutConflictDialog(
            request = request,
            bindings = bindings,
            onCancel = { conflictRequest = null },
            onReplace = {
                vm.setShortcutKeys(request.defId, request.keys)
                conflictRequest = null
            },
        )
    }

    // ---- 方案选择 ----
    if (showPresetPicker) {
        ShortcutPresetDialog(
            activePreset = activePreset,
            onDismiss = { showPresetPicker = false },
            onPick = { preset ->
                preview = applyShortcutPresetPreservingPlugins(bindings, preset)
                showPresetPicker = false
            },
        )
    }

    // ---- 导入导出 ----
    if (showSchemeDialog) {
        ShortcutSchemeDialog(
            vm = vm,
            exported = remember { vm.exportShortcutScheme() },
            onImport = { preview = it },
            onDismiss = { showSchemeDialog = false },
        )
    }

    // ---- 重置确认 ----
    if (showResetConfirm) {
        RevoConfirmDialog(
            title = stringResource(R.string.shortcut_reset_confirm_title),
            message = stringResource(R.string.shortcut_reset_confirm_desc),
            confirmText = stringResource(R.string.settings_shortcut_reset),
            cancelText = stringResource(R.string.common_cancel),
            onConfirm = {
                vm.resetShortcuts()
                showResetConfirm = false
            },
            onDismissRequest = { showResetConfirm = false },
            isDestructive = true,
        )
    }
}

// ---------------------------------------------------------------------------
// 页面骨架
// ---------------------------------------------------------------------------

@Composable
private fun ShortcutPageHeader(
    title: String,
    onBack: () -> Unit,
    onReset: () -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RevoTheme.corners.paintShape(8.dp))
                .clickable { onBack() }
                .padding(vertical = 4.dp, horizontal = 2.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_arrow_left),
                contentDescription = stringResource(R.string.common_back),
                tint = colors.text,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(title, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Text(
            stringResource(R.string.settings_shortcut_reset),
            color = colors.accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clip(RevoTheme.corners.paintShape(8.dp))
                .background(colors.accent.copy(alpha = 0.12f))
                .clickable { onReset() }
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun ShortcutCategoryBar(
    activeCategory: ShortcutCategory?,
    conflictCategories: Set<ShortcutCategory>,
    showPluginsCategory: Boolean,
    onSelect: (ShortcutCategory?) -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RevoTheme.corners.paintShape(11.dp))
            .background(colors.panelHi.copy(alpha = 0.4f))
            .horizontalScroll(rememberScrollState())
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        ShortcutChip(
            label = stringResource(R.string.shortcut_cat_all),
            selected = activeCategory == null,
            hasConflict = conflictCategories.isNotEmpty(),
            onClick = { onSelect(null) },
        )
        ShortcutCategory.entries.forEach { category ->
            if (category == ShortcutCategory.PLUGINS && !showPluginsCategory) return@forEach
            ShortcutChip(
                label = stringResource(category.titleRes),
                selected = activeCategory == category,
                hasConflict = category in conflictCategories,
                onClick = { onSelect(category) },
            )
        }
    }
}

@Composable
private fun ShortcutChip(
    label: String,
    selected: Boolean,
    hasConflict: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier
            .clip(RevoTheme.corners.paintShape(8.dp))
            .background(if (selected) colors.panel else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            label,
            color = if (selected) colors.accent else colors.subText,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
        if (hasConflict) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(colors.error),
            )
        }
    }
}

@Composable
private fun ShortcutSchemeRow(
    presetLabel: String,
    onOpenPresets: () -> Unit,
    onOpenScheme: () -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(PaintCornerShape(RevoTheme.corners.sm))
                .background(colors.panelHi.copy(alpha = 0.5f))
                .clickable { onOpenPresets() }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.shortcut_preset_label),
                color = colors.subText,
                fontSize = 11.sp,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                presetLabel,
                color = colors.text,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painter = painterResource(R.drawable.ic_chevron),
                contentDescription = null,
                tint = colors.subText.copy(alpha = 0.5f),
                modifier = Modifier.size(13.dp),
            )
        }
        Row(
            modifier = Modifier
                .clip(PaintCornerShape(RevoTheme.corners.sm))
                .background(colors.panelHi.copy(alpha = 0.5f))
                .clickable { onOpenScheme() }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_copy),
                contentDescription = null,
                tint = colors.icon,
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                stringResource(R.string.shortcut_scheme_title),
                color = colors.text,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun ShortcutRow(
    title: String,
    keys: List<String>,
    customized: Boolean,
    hasConflict: Boolean,
    onRecord: () -> Unit,
    onReset: () -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RevoTheme.corners.paintShape(8.dp))
            .background(if (hasConflict) colors.error.copy(alpha = 0.09f) else Color.Transparent)
            .clickable { onRecord() }
            .padding(start = 8.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasConflict) {
            Icon(
                painter = painterResource(R.drawable.ic_alert_triangle),
                contentDescription = stringResource(R.string.shortcut_conflict_title),
                tint = colors.error,
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            title,
            color = if (hasConflict) colors.error else colors.text,
            fontSize = 12.sp,
            fontWeight = if (hasConflict) FontWeight.Medium else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (customized) {
            Icon(
                painter = painterResource(R.drawable.ic_refresh),
                contentDescription = stringResource(R.string.shortcut_reset_row),
                tint = colors.accent.copy(alpha = 0.75f),
                modifier = Modifier
                    .size(18.dp)
                    .clip(RevoTheme.corners.paintShape(9.dp))
                    .clickable { onReset() }
                    .padding(3.dp),
            )
            Spacer(Modifier.width(2.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (keys.isEmpty()) {
                ShortcutKeyCapsule(text = "—", state = CapsuleState.EMPTY)
            } else {
                keys.take(MAX_SHORTCUT_KEYS_PER_ACTION).forEach { key ->
                    ShortcutKeyCapsule(
                        text = key,
                        state = if (hasConflict) CapsuleState.CONFLICT else CapsuleState.BOUND,
                    )
                }
                if (keys.size > MAX_SHORTCUT_KEYS_PER_ACTION) {
                    ShortcutKeyCapsule(
                        text = "+${keys.size - MAX_SHORTCUT_KEYS_PER_ACTION}",
                        state = CapsuleState.EMPTY,
                    )
                }
            }
        }
    }
}

@Composable
private fun ShortcutKeyCapsule(
    text: String,
    state: CapsuleState,
) {
    val colors = RevoTheme.colors
    val background = when (state) {
        CapsuleState.BOUND -> colors.accent.copy(alpha = 0.14f)
        CapsuleState.EMPTY -> colors.panelHi.copy(alpha = 0.35f)
        CapsuleState.CONFLICT -> colors.error.copy(alpha = 0.16f)
    }
    val content = when (state) {
        CapsuleState.BOUND -> colors.accent
        CapsuleState.EMPTY -> colors.subText.copy(alpha = 0.55f)
        CapsuleState.CONFLICT -> colors.error
    }
    Box(
        modifier = Modifier
            .clip(RevoTheme.corners.paintShape(6.dp))
            .background(background)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(
            text,
            color = content,
            fontSize = 10.sp,
            fontWeight = if (state == CapsuleState.BOUND) FontWeight.Medium else FontWeight.Normal,
        )
    }
}

@Composable
internal fun ShortcutGlobalOptions(
    autoRepeat: Boolean,
    onAutoRepeatChange: (Boolean) -> Unit,
    holdTemporary: Boolean,
    onHoldTemporaryChange: (Boolean) -> Unit,
) {
    val colors = RevoTheme.colors
    RevoSettingCard {
        RevoSettingSwitch(
            title = stringResource(R.string.shortcut_hold_temporary),
            summary = stringResource(R.string.shortcut_hold_temporary_desc),
            checked = holdTemporary,
            onCheckedChange = onHoldTemporaryChange,
        )
        RevoSettingSwitch(
            title = stringResource(R.string.shortcut_auto_repeat),
            summary = stringResource(R.string.shortcut_auto_repeat_desc),
            checked = autoRepeat,
            onCheckedChange = onAutoRepeatChange,
        )
        Text(
            stringResource(R.string.shortcut_space_hint),
            color = colors.subText,
            fontSize = 10.sp,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
    }
}

// ---------------------------------------------------------------------------
// 按键录制
// ---------------------------------------------------------------------------

@Composable
private fun ShortcutRecordDialog(
    vm: PaintViewModel,
    def: ShortcutDefinition,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit,
) {
    val colors = RevoTheme.colors
    // 录制期间让全局快捷键与手写笔按键全部让路
    DisposableEffect(Unit) {
        vm.isShortcutRecordingActive = true
        onDispose { vm.isShortcutRecordingActive = false }
    }
    val existing = vm.getShortcutKeys(def.id)
    var primary by remember { mutableStateOf(existing.getOrNull(0).orEmpty()) }
    var secondary by remember { mutableStateOf(existing.getOrNull(1).orEmpty()) }
    var activeSlot by remember { mutableIntStateOf(0) }
    val focusRequester = remember { FocusRequester() }

    val reserved = listOf(primary, secondary).any { value ->
        val key = DragKey.forKey(value)
        key != null && existing.none { shortcutKeysOverlap(it, value) } &&
            listOf("global", "brush", "eraser").any {
                key.resolve(vm.shortcutInput.overrides, it) != com.reverie.paint.model.DragAction.OFF
            }
    }
    val pulse = if (RevoTheme.motion == RevoMotion.Off) null else {
        rememberInfiniteTransition(label = "listening_pulse").animateFloat(
            initialValue = 0.35f,
            targetValue = 0.95f,
            animationSpec = infiniteRepeatable(
                animation = tween(800, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "pulse_alpha",
        )
    }
    val pulseAlpha = pulse?.value ?: 1f

    RevoDialogSurface(onDismissRequest = onDismiss, maxWidth = 420.dp) {
        Box(
            modifier = Modifier
                .focusRequester(focusRequester)
                .focusable()
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    // 裸 Esc 关闭对话框；带修饰键的 Esc 仍然可以被录成绑定
                    if (event.key == Key.Escape &&
                        !event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed
                    ) {
                        onDismiss()
                        return@onKeyEvent true
                    }
                    val keyStr = keyEventToString(event)
                    if (keyStr.isBlank()) return@onKeyEvent false
                    if (activeSlot == 0) primary = keyStr else secondary = keyStr
                    true
                }
                .verticalScroll(rememberScrollState()),
        ) {
            LaunchedEffect(Unit) {
                try {
                    focusRequester.requestFocus()
                } catch (_: Exception) {
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(R.string.settings_shortcut_dialog_title),
                    color = colors.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    def.dynamicLabel ?: stringResource(def.nameRes),
                    color = colors.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )

                ShortcutSlotField(
                    label = stringResource(R.string.shortcut_slot_primary),
                    value = primary,
                    active = activeSlot == 0,
                    pulseAlpha = pulseAlpha,
                    onClick = { activeSlot = 0 },
                    onClear = if (primary.isNotBlank()) { { primary = ""; activeSlot = 0 } } else null,
                )
                ShortcutSlotField(
                    label = stringResource(R.string.shortcut_slot_secondary),
                    value = secondary,
                    active = activeSlot == 1,
                    pulseAlpha = pulseAlpha,
                    onClick = { activeSlot = 1 },
                    onClear = if (secondary.isNotBlank()) { { secondary = ""; activeSlot = 1 } } else null,
                )

                if (reserved) Text(stringResource(R.string.shortcut_modifier_reserved),
                    color = colors.error, fontSize = 11.sp)
                if (def.holdTemporary && vm.shortcutHoldTemporaryTools) {
                    Text(
                        stringResource(R.string.shortcut_hold_temporary_hint),
                        color = colors.accent.copy(alpha = 0.8f),
                        fontSize = 10.sp,
                    )
                }
                Text(
                    stringResource(R.string.shortcut_record_hint),
                    color = colors.subText,
                    fontSize = 10.sp,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    RevoTextButton(onClick = {
                        if (activeSlot == 0) primary = "" else secondary = ""
                    }) { Text(stringResource(R.string.shortcut_record_clear), fontSize = 12.sp) }
                    RevoTextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.common_cancel), fontSize = 12.sp)
                    }
                    RevoTextButton(
                        primary = true,
                        enabled = !reserved,
                        onClick = {
                            val keys = listOf(primary, secondary)
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .distinctBy { normalizeShortcut(it) }
                            onSave(keys)
                        },
                    ) { Text(stringResource(R.string.common_save), fontSize = 12.sp) }
                }
            }
        }
    }
}

@Composable
private fun ShortcutSlotField(
    label: String,
    value: String,
    active: Boolean,
    pulseAlpha: Float = 1f,
    onClick: () -> Unit,
    onClear: (() -> Unit)? = null,
) {
    val colors = RevoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = colors.subText, fontSize = 10.sp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RevoTheme.corners.paintShape(10.dp))
                .background(
                    if (active) colors.accent.copy(alpha = 0.12f + 0.08f * pulseAlpha)
                    else colors.panelHi.copy(alpha = 0.45f)
                )
                .clickable { onClick() }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                value.ifBlank { stringResource(R.string.shortcut_slot_empty) },
                color = if (value.isBlank()) colors.subText else colors.text,
                fontSize = 13.sp,
                fontWeight = if (value.isBlank()) FontWeight.Normal else FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            if (active) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = pulseAlpha)),
                    )
                    Text(
                        stringResource(R.string.settings_shortcut_press_key),
                        color = colors.accent.copy(alpha = pulseAlpha),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            if (value.isNotBlank() && onClear != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RevoTheme.corners.paintShape(12.dp))
                        .clickable { onClear() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_x),
                        contentDescription = stringResource(R.string.common_clear),
                        tint = colors.subText,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 冲突确认 / 方案选择 / 导入导出
// ---------------------------------------------------------------------------

@Composable
private fun ShortcutConflictDialog(
    request: ShortcutConflictRequest,
    bindings: Map<String, List<String>>,
    onCancel: () -> Unit,
    onReplace: () -> Unit,
) {
    val colors = RevoTheme.colors
    RevoDialogSurface(onDismissRequest = onCancel) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.shortcut_conflict_title),
                color = colors.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(
                        R.string.shortcut_conflict_message,
                        request.keys.joinToString(", "),
                    ),
                    color = colors.subText,
                    fontSize = 12.sp,
                )
                request.conflicts.forEach { conflicting ->
                    val kept = resolveShortcutKeys(bindings, conflicting).filterNot { key ->
                        request.keys.any { shortcutKeysOverlap(it, key) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = painterResource(R.drawable.ic_alert_triangle),
                            contentDescription = null,
                            tint = colors.error,
                            modifier = Modifier.size(12.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            (conflicting.dynamicLabel ?: stringResource(conflicting.nameRes)) + " · " +
                                if (kept.isEmpty()) stringResource(R.string.shortcut_none)
                                else stringResource(R.string.shortcut_preserved, kept.joinToString()),
                            color = colors.text,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(onClick = onCancel) { Text(stringResource(R.string.shortcut_conflict_keep)) }
                RevoTextButton(onClick = onReplace, primary = true) { Text(stringResource(R.string.shortcut_transfer)) }
            }
        }
    }
}

@Composable
private fun ShortcutPresetDialog(
    activePreset: ShortcutPreset?,
    onDismiss: () -> Unit,
    onPick: (ShortcutPreset) -> Unit,
) {
    val colors = RevoTheme.colors
    RevoDialogSurface(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.shortcut_preset_dialog_title), fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.shortcut_preset_hint), color = colors.subText, fontSize = 11.sp)
            ShortcutPreset.entries.forEach { preset ->
                RevoRadioRow(
                    title = stringResource(preset.labelRes),
                    selected = preset == activePreset,
                    onClick = { onPick(preset) },
                )
            }
            RevoTextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.common_close))
            }
        }
    }
}

@Composable
private fun ShortcutSchemeDialog(
    vm: PaintViewModel,
    exported: String,
    onImport: (Map<String, List<String>>) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = RevoTheme.colors
    val context = LocalContext.current
    var mode by remember { mutableIntStateOf(0) } // 0 = 导出, 1 = 导入
    var importText by remember { mutableStateOf("") }

    fun clipboard(): android.content.ClipboardManager? =
        context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager

    RevoDialogSurface(onDismissRequest = onDismiss, maxWidth = 360.dp) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.shortcut_scheme_title), fontWeight = FontWeight.Bold, fontSize = 15.sp)
            RevoSegmentedBar(
                labels = listOf(
                    stringResource(R.string.shortcut_scheme_export),
                    stringResource(R.string.shortcut_scheme_import),
                ),
                selectedIndex = mode,
                onSelect = { mode = it },
            )
            Text(
                stringResource(
                    if (mode == 0) R.string.shortcut_scheme_export_hint else R.string.shortcut_scheme_import_hint
                ),
                color = colors.subText.copy(alpha = 0.85f),
                fontSize = 10.sp,
            )

            if (mode == 0) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 160.dp)
                        .clip(RevoTheme.corners.paintShape(10.dp))
                        .background(colors.panelHi.copy(alpha = 0.32f))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                ) {
                    Text(
                        exported.ifBlank { stringResource(R.string.shortcut_none) },
                        color = colors.text,
                        fontSize = 10.sp,
                    )
                }
            } else {
                RevoTextInput(
                    value = importText,
                    onValueChange = { importText = it },
                    placeholder = stringResource(R.string.shortcut_scheme_import_hint),
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().height(120.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (mode == 0) {
                    SchemeActionButton(
                        label = stringResource(R.string.shortcut_scheme_copy),
                        primary = false,
                        modifier = Modifier.weight(1f),
                    ) {
                        clipboard()?.setPrimaryClip(
                            android.content.ClipData.newPlainText("ReveriePaint Shortcuts", exported)
                        )
                        vm.showActionToast(R.string.shortcut_scheme_copied, R.drawable.ic_copy)
                    }
                } else {
                    SchemeActionButton(
                        label = stringResource(R.string.shortcut_scheme_paste),
                        primary = false,
                        modifier = Modifier.weight(1f),
                    ) {
                        val text = clipboard()?.primaryClip?.takeIf { it.itemCount > 0 }
                            ?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        if (text.isBlank()) {
                            vm.showActionToast(R.string.shortcut_scheme_clipboard_empty, R.drawable.ic_copy)
                        } else {
                            importText = text
                        }
                    }
                    SchemeActionButton(
                        label = stringResource(R.string.common_confirm),
                        primary = true,
                        modifier = Modifier.weight(1f),
                    ) {
                        val imported = decodeShortcutBindings(importText)
                        if (imported.isEmpty()) {
                            vm.showActionToast(R.string.shortcut_import_invalid, R.drawable.ic_alert_triangle)
                        } else {
                            onImport(mergeShortcutScheme(vm.shortcutBindings, imported))
                            onDismiss()
                        }
                    }
                }
            }

            RevoTextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.common_close))
            }
        }
    }
}

@Composable
private fun SchemeActionButton(
    label: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    RevoTextButton(onClick = onClick, modifier = modifier, primary = primary) {
        Text(label, fontSize = 12.sp)
    }
}
