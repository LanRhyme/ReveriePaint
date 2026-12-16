/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PaintViewModelPluginShortcuts.kt - 插件动态快捷键同步与分发 (ViewModel partial, AGENTS.md §6)
 *
 * 将已启用插件的动作/工具/面板/对话框/滤镜登记进 ShortcutCatalog 动态注册表,
 * 由键盘/数位板全局快捷键管线统一匹配与触发, 并在卸载时清理持久化的用户绑定。
 */
package com.reverie.paint.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.reverie.paint.R
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.core.plugin.PluginEvents
import com.reverie.paint.core.plugin.PluginPointerTracker
import com.reverie.paint.model.ALL_SHORTCUT_DEFINITIONS
import com.reverie.paint.model.PLUGIN_SHORTCUT_ID_PREFIX
import com.reverie.paint.model.PLUGIN_SHORTCUT_KIND_ACTION
import com.reverie.paint.model.PLUGIN_SHORTCUT_KIND_DIALOG
import com.reverie.paint.model.PLUGIN_SHORTCUT_KIND_FILTER
import com.reverie.paint.model.PLUGIN_SHORTCUT_KIND_PANEL
import com.reverie.paint.model.PLUGIN_SHORTCUT_KIND_TOOL
import com.reverie.paint.model.ShortcutCategory
import com.reverie.paint.model.ShortcutDefinition
import com.reverie.paint.model.ShortcutSection
import com.reverie.paint.model.dynamicShortcutDefinitions
import com.reverie.paint.model.parsePluginShortcutId
import com.reverie.paint.model.pluginShortcutBelongsToPlugin
import com.reverie.paint.model.pluginShortcutId
import com.reverie.paint.model.resolvePluginDefaultKeys
import com.reverie.paint.model.resolvePluginPanelAnchorOrigin
import com.reverie.paint.model.resolveShortcutKeys
import com.reverie.paint.model.setDynamicShortcutDefinitions
import com.reverie.paint.model.plugin.PluginAction
import com.reverie.paint.model.plugin.PluginDialogDef
import com.reverie.paint.model.plugin.PluginManifest
import com.reverie.paint.model.plugin.PluginPanelDef
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginToolDef
import com.reverie.paint.model.plugin.PluginType
import org.json.JSONObject

/** 动态插件快捷键修订号: 每次 [syncPluginShortcuts] 更新后递增, 驱动设置页重组 */
internal var PaintViewModel.pluginShortcutsRevision: Int
    get() = pluginShortcutsState.pluginShortcutsRevision
    set(value) { pluginShortcutsState.pluginShortcutsRevision = value }

// 接通 manifest 推荐快捷键与 i18n 条目本地化名称
private fun pluginSuggestedShortcut(action: PluginAction): String? = action.shortcut
private fun pluginSuggestedShortcut(tool: PluginToolDef): String? = tool.shortcut
private fun pluginSuggestedShortcut(panel: PluginPanelDef): String? = panel.shortcut
private fun pluginSuggestedShortcut(dialog: PluginDialogDef): String? = dialog.shortcut

private fun PaintViewModel.localizedPluginActionName(pluginId: String, action: PluginAction): String =
    pluginTexts[pluginId]?.actionNames?.get(action.id) ?: action.name

private fun PaintViewModel.localizedPluginToolName(pluginId: String, tool: PluginToolDef): String =
    pluginTexts[pluginId]?.toolNames?.get(tool.id) ?: tool.name

private fun PaintViewModel.localizedPluginPanelName(pluginId: String, panel: PluginPanelDef): String =
    pluginTexts[pluginId]?.panelNames?.get(panel.id) ?: panel.name

private fun PaintViewModel.localizedPluginDialogName(pluginId: String, dialog: PluginDialogDef): String =
    pluginTexts[pluginId]?.dialogNames?.get(dialog.id) ?: dialog.name

/**
 * 按当前已启用且未损坏的插件列表重建动态快捷键表。
 *
 * 按小节聚合输出 (动作/工具/面板/对话框/滤镜), 确保设置页小节标题只渲染一次;
 * 内置默认键与用户已保存的所有绑定均视为已占用键, 插件推荐默认键不得与之冲突。
 */
internal fun PaintViewModel.syncPluginShortcuts() {
    val occupiedKeys = LinkedHashSet<String>()
    for (builtIn in ALL_SHORTCUT_DEFINITIONS) {
        occupiedKeys.addAll(resolveShortcutKeys(shortcutBindings, builtIn))
    }
    for (keys in shortcutBindings.values) {
        occupiedKeys.addAll(keys)
    }

    fun acceptSuggested(suggested: String?): List<String> {
        val accepted = resolvePluginDefaultKeys(suggested, occupiedKeys)
        if (accepted.isNotEmpty()) occupiedKeys.addAll(accepted)
        return accepted
    }

    val actionDefs = ArrayList<ShortcutDefinition>()
    val toolDefs = ArrayList<ShortcutDefinition>()
    val panelDefs = ArrayList<ShortcutDefinition>()
    val dialogDefs = ArrayList<ShortcutDefinition>()
    val filterDefs = ArrayList<ShortcutDefinition>()

    for (plugin in installedPlugins) {
        if (plugin.isBroken || !plugin.enabled) continue
        val manifest = plugin.manifest ?: continue
        val pluginTitle = pluginTexts[plugin.id]?.name ?: plugin.displayName

        when (manifest.type) {
            PluginType.SCRIPT_JS -> {
                actionDefs.add(
                    ShortcutDefinition(
                        id = pluginShortcutId(PLUGIN_SHORTCUT_KIND_ACTION, plugin.id),
                        category = ShortcutCategory.PLUGINS,
                        section = ShortcutSection.PLUGIN_ACTIONS,
                        nameRes = R.string.shortcut_section_plugin_actions,
                        dynamicLabel = pluginTitle,
                    ),
                )
                for (action in manifest.actions) {
                    val actionTitle = localizedPluginActionName(plugin.id, action)
                    actionDefs.add(
                        ShortcutDefinition(
                            id = pluginShortcutId(PLUGIN_SHORTCUT_KIND_ACTION, plugin.id, action.id),
                            category = ShortcutCategory.PLUGINS,
                            section = ShortcutSection.PLUGIN_ACTIONS,
                            nameRes = R.string.shortcut_section_plugin_actions,
                            defaultKeys = acceptSuggested(pluginSuggestedShortcut(action)),
                            holdAction = action.mode == PluginManifest.ACTION_MODE_HOLD,
                            stylusBindable = action.stylus,
                            dynamicLabel = "$pluginTitle · $actionTitle",
                        ),
                    )
                }
                if (PluginPermission.LAYER_WRITE in plugin.granted) {
                    for (tool in manifest.tools) {
                        val toolTitle = localizedPluginToolName(plugin.id, tool)
                        toolDefs.add(
                            ShortcutDefinition(
                                id = pluginShortcutId(PLUGIN_SHORTCUT_KIND_TOOL, plugin.id, tool.id),
                                category = ShortcutCategory.PLUGINS,
                                section = ShortcutSection.PLUGIN_TOOLS,
                                nameRes = R.string.shortcut_section_plugin_tools,
                                defaultKeys = acceptSuggested(pluginSuggestedShortcut(tool)),
                                holdTemporary = tool.holdTemporary,
                                stylusBindable = tool.stylus,
                                dynamicLabel = "$pluginTitle · $toolTitle",
                            ),
                        )
                    }
                }
                for (panel in manifest.panels) {
                    val panelTitle = localizedPluginPanelName(plugin.id, panel)
                    panelDefs.add(
                        ShortcutDefinition(
                            id = pluginShortcutId(PLUGIN_SHORTCUT_KIND_PANEL, plugin.id, panel.id),
                            category = ShortcutCategory.PLUGINS,
                            section = ShortcutSection.PLUGIN_PANELS,
                            nameRes = R.string.shortcut_section_plugin_panels,
                            defaultKeys = acceptSuggested(pluginSuggestedShortcut(panel)),
                            holdAction = panel.holdMode,
                            stylusBindable = panel.stylus,
                            dynamicLabel = "$pluginTitle · $panelTitle",
                        ),
                    )
                }
                for (dialog in manifest.dialogs) {
                    val dialogTitle = localizedPluginDialogName(plugin.id, dialog)
                    dialogDefs.add(
                        ShortcutDefinition(
                            id = pluginShortcutId(PLUGIN_SHORTCUT_KIND_DIALOG, plugin.id, dialog.id),
                            category = ShortcutCategory.PLUGINS,
                            section = ShortcutSection.PLUGIN_DIALOGS,
                            nameRes = R.string.shortcut_section_plugin_dialogs,
                            defaultKeys = acceptSuggested(pluginSuggestedShortcut(dialog)),
                            stylusBindable = dialog.stylus,
                            dynamicLabel = "$pluginTitle · $dialogTitle",
                        ),
                    )
                }
            }

            PluginType.FILTER_SHADER, PluginType.PIXEL_WASM -> {
                if (PluginPermission.LAYER_WRITE in plugin.granted) {
                    filterDefs.add(
                        ShortcutDefinition(
                            id = pluginShortcutId(PLUGIN_SHORTCUT_KIND_FILTER, plugin.id),
                            category = ShortcutCategory.PLUGINS,
                            section = ShortcutSection.PLUGIN_FILTERS,
                            nameRes = R.string.shortcut_section_plugin_filters,
                            dynamicLabel = pluginTitle,
                        ),
                    )
                }
            }

            PluginType.RESOURCE_PACK -> Unit
        }
    }

    val all = ArrayList<ShortcutDefinition>(
        actionDefs.size + toolDefs.size + panelDefs.size + dialogDefs.size + filterDefs.size,
    )
    all.addAll(actionDefs)
    all.addAll(toolDefs)
    all.addAll(panelDefs)
    all.addAll(dialogDefs)
    all.addAll(filterDefs)
    setDynamicShortcutDefinitions(all)
    pluginShortcutsRevision++
}

/**
 * 分发 `plugin_sc:` 动态插件快捷键动作。
 *
 * @return 是否消费了该动作 id
 */
internal fun PaintViewModel.executePluginShortcutAction(id: String): Boolean {
    if (!id.startsWith(PLUGIN_SHORTCUT_ID_PREFIX)) return false
    val ref = parsePluginShortcutId(id) ?: return false
    val plugin = installedPlugins.find { it.id == ref.pluginId } ?: return false
    if (plugin.isBroken || !plugin.enabled) return false
    val manifest = plugin.manifest ?: return false

    return when (ref.kind) {
        PLUGIN_SHORTCUT_KIND_ACTION -> {
            if (manifest.type != PluginType.SCRIPT_JS) return false
            if (ref.itemId == null) {
                executePluginScript(ref.pluginId, null)
                true
            } else {
                val action = manifest.actions.firstOrNull { it.id == ref.itemId } ?: return false
                executePluginScript(ref.pluginId, action.entry)
                true
            }
        }

        PLUGIN_SHORTCUT_KIND_TOOL -> {
            val toolId = ref.itemId ?: return false
            if (manifest.type != PluginType.SCRIPT_JS || PluginPermission.LAYER_WRITE !in plugin.granted) {
                return false
            }
            if (manifest.tools.none { it.id == toolId }) return false
            selectPluginToolKey(pluginToolKey(ref.pluginId, toolId))
            true
        }

        PLUGIN_SHORTCUT_KIND_PANEL -> {
            val panelId = ref.itemId ?: return false
            if (manifest.type != PluginType.SCRIPT_JS) return false
            if (manifest.panels.none { it.id == panelId }) return false
            togglePluginPanel(pluginPanelKey(ref.pluginId, panelId))
            true
        }

        PLUGIN_SHORTCUT_KIND_DIALOG -> {
            val dialogId = ref.itemId ?: return false
            if (manifest.type != PluginType.SCRIPT_JS) return false
            if (manifest.dialogs.none { it.id == dialogId }) return false
            openPluginDialog(pluginDialogKey(ref.pluginId, dialogId))
            true
        }

        PLUGIN_SHORTCUT_KIND_FILTER -> {
            if (ref.itemId != null) return false
            val isPixelFilter = manifest.type == PluginType.FILTER_SHADER ||
                manifest.type == PluginType.PIXEL_WASM
            if (!isPixelFilter || PluginPermission.LAYER_WRITE !in plugin.granted) return false
            if (currentLayerIndex < 0) return false
            beginPluginFilter(ref.pluginId, intArrayOf(currentLayerIndex))
            true
        }

        else -> false
    }
}

/** 卸载插件时移除该插件所有 `plugin_sc:*:<pluginId>` 持久化快捷键绑定与笔身按键绑定 */
internal fun PaintViewModel.cleanupUninstalledPluginShortcuts(pluginId: String) {
    if (pluginId.isBlank()) return
    val remaining = shortcutBindings.filterKeys { !pluginShortcutBelongsToPlugin(it, pluginId) }
    if (remaining.size != shortcutBindings.size) {
        shortcutBindings = remaining
        saveShortcuts()
    }
    cleanupStylusPluginBindings(pluginId)
}

// ---------------------------------------------------------------- 插件快捷键 Press-and-Hold 状态机

internal data class ActivePluginHold(
    val shortcutId: String,
    val sourceKey: String,
    val startMs: Long,
    val kind: String,
    val pluginId: String,
    val itemId: String,
    val releaseEntry: String? = null,
    val panelKey: String? = null,
    val priorPanelOpen: Boolean = false,
    val priorPanelCollapsed: Boolean = false,
)

private fun PaintViewModel.buildHoldPointerPayload(): JSONObject {
    val density = if (isAppContextReady()) {
        appContext.resources.displayMetrics.density.coerceAtLeast(0.5f)
    } else {
        1f
    }
    return PluginPointerTracker.snapshot(density, floatingHostWidthPx, floatingHostHeightPx)
}

internal fun PaintViewModel.isPluginHoldShortcut(id: String): Boolean {
    if (!id.startsWith(PLUGIN_SHORTCUT_ID_PREFIX)) return false
    val ref = parsePluginShortcutId(id) ?: return false
    val plugin = installedPlugins.find { it.id == ref.pluginId } ?: return false
    if (plugin.isBroken || !plugin.enabled) return false
    val manifest = plugin.manifest ?: return false
    return when (ref.kind) {
        PLUGIN_SHORTCUT_KIND_ACTION -> {
            val action = manifest.actions.firstOrNull { it.id == ref.itemId } ?: return false
            action.mode == PluginManifest.ACTION_MODE_HOLD
        }
        PLUGIN_SHORTCUT_KIND_PANEL -> {
            val panel = manifest.panels.firstOrNull { it.id == ref.itemId } ?: return false
            panel.holdMode
        }
        else -> false
    }
}

internal fun PaintViewModel.beginPluginHoldShortcut(id: String, sourceKey: String): Boolean {
    if (pluginShortcutsState.activePluginHolds.containsKey(sourceKey)) return true
    val ref = parsePluginShortcutId(id) ?: return false
    val plugin = installedPlugins.find { it.id == ref.pluginId } ?: return false
    if (plugin.isBroken || !plugin.enabled) return false
    val manifest = plugin.manifest ?: return false
    val itemId = ref.itemId ?: return false
    val now = android.os.SystemClock.uptimeMillis()

    return when (ref.kind) {
        PLUGIN_SHORTCUT_KIND_ACTION -> {
            if (manifest.type != PluginType.SCRIPT_JS) return false
            val action = manifest.actions.firstOrNull { it.id == itemId } ?: return false
            if (action.mode != PluginManifest.ACTION_MODE_HOLD) return false
            pluginShortcutsState.activePluginHolds[sourceKey] = ActivePluginHold(
                shortcutId = id,
                sourceKey = sourceKey,
                startMs = now,
                kind = PLUGIN_SHORTCUT_KIND_ACTION,
                pluginId = ref.pluginId,
                itemId = itemId,
                releaseEntry = action.onRelease ?: action.entry,
            )
            PluginEvents.post("shortcut.down", id)
            val payload = JSONObject()
                .put("phase", "down")
                .put("actionId", itemId)
                .put("shortcutId", id)
                .put("source", sourceKey)
                .put("pointer", buildHoldPointerPayload())
                .toString()
            runPluginScript(
                id = ref.pluginId,
                entry = action.entry,
                paramsJsonProvider = { payload },
                onEnvelope = { _, _ -> },
                silentBusy = true,
            )
            true
        }

        PLUGIN_SHORTCUT_KIND_PANEL -> {
            if (manifest.type != PluginType.SCRIPT_JS) return false
            val panel = manifest.panels.firstOrNull { it.id == itemId } ?: return false
            if (!panel.holdMode) return false
            val key = pluginPanelKey(ref.pluginId, itemId)
            ensurePluginPanelStateLoaded()
            val wasOpen = key in openPluginPanelKeys
            val wasCollapsed = key in pluginPanelCollapsed
            pluginShortcutsState.activePluginHolds[sourceKey] = ActivePluginHold(
                shortcutId = id,
                sourceKey = sourceKey,
                startMs = now,
                kind = PLUGIN_SHORTCUT_KIND_PANEL,
                pluginId = ref.pluginId,
                itemId = itemId,
                panelKey = key,
                priorPanelOpen = wasOpen,
                priorPanelCollapsed = wasCollapsed,
            )
            PluginEvents.post("shortcut.down", id)
            val anchor = panel.holdAnchor ?: "cursor"
            if (anchor == "cursor" || anchor == "center") {
                val density = if (isAppContextReady()) {
                    appContext.resources.displayMetrics.density.coerceAtLeast(0.5f)
                } else {
                    1f
                }
                val hostW = floatingHostWidthPx.takeIf { it > 0f } ?: 1280f
                val hostH = floatingHostHeightPx.takeIf { it > 0f } ?: 800f
                val wDp = (pluginPanelSizes[key]?.first?.takeIf { it > 0 } ?: panel.width ?: 212)
                val hDp = (pluginPanelSizes[key]?.second?.takeIf { it > 0 } ?: panel.height ?: 240)
                val origin = resolvePluginPanelAnchorOrigin(
                    anchor = anchor,
                    x = null,
                    y = null,
                    unit = "dp",
                    offsetXDp = 0f,
                    offsetYDp = 0f,
                    cursorPx = PluginPointerTracker.latestScreenPos(),
                    panelWidthPx = wDp * density,
                    panelHeightPx = (hDp + 24) * density,
                    hostWidthPx = hostW,
                    hostHeightPx = hostH,
                    density = density,
                )
                setPluginPanelPosition(key, origin.first, origin.second)
            }
            if (wasCollapsed) setPluginPanelCollapsed(key, false)
            openPluginPanel(key)
            true
        }

        else -> false
    }
}

internal fun PaintViewModel.endPluginHoldShortcut(sourceKey: String): Boolean {
    val hold = pluginShortcutsState.activePluginHolds.remove(sourceKey) ?: return false
    val heldMs = (android.os.SystemClock.uptimeMillis() - hold.startMs).coerceAtLeast(0L)
    PluginEvents.post("shortcut.up", hold.shortcutId)

    when (hold.kind) {
        PLUGIN_SHORTCUT_KIND_PANEL -> {
            val key = hold.panelKey ?: return true
            if (!hold.priorPanelOpen) {
                closePluginPanel(key)
            } else if (hold.priorPanelCollapsed) {
                setPluginPanelCollapsed(key, true)
            }
        }

        PLUGIN_SHORTCUT_KIND_ACTION -> {
            val entry = hold.releaseEntry ?: return true
            val dispatchRelease = {
                val payload = JSONObject()
                    .put("phase", "up")
                    .put("actionId", hold.itemId)
                    .put("shortcutId", hold.shortcutId)
                    .put("source", hold.sourceKey)
                    .put("heldMs", heldMs)
                    .put("pointer", buildHoldPointerPayload())
                    .toString()
                runPluginScript(
                    id = hold.pluginId,
                    entry = entry,
                    paramsJsonProvider = { payload },
                    onEnvelope = { _, _ -> },
                    silentBusy = true,
                )
            }
            if (pluginScriptBusy) {
                pluginShortcutsState.pendingHoldReleaseTask = dispatchRelease
            } else {
                dispatchRelease()
            }
        }
    }
    return true
}

internal fun PaintViewModel.drainPendingPluginHoldReleases() {
    val task = pluginShortcutsState.pendingHoldReleaseTask ?: return
    if (pluginScriptBusy) return
    pluginShortcutsState.pendingHoldReleaseTask = null
    task()
}

internal fun PaintViewModel.releaseAllPluginHoldShortcuts() {
    if (pluginShortcutsState.activePluginHolds.isEmpty()) return
    val keys = pluginShortcutsState.activePluginHolds.keys.toList()
    for (k in keys) {
        endPluginHoldShortcut(k)
    }
}

/** 按新清单声明集计算该插件应保留的动态快捷键 id (停用/待授权期间升级用, 避免误删仍存在的绑定) */
private fun declaredPluginShortcutIds(plugin: InstalledPlugin): Set<String> {
    if (plugin.isBroken) return emptySet()
    val manifest = plugin.manifest ?: return emptySet()
    val ids = LinkedHashSet<String>()
    when (manifest.type) {
        PluginType.SCRIPT_JS -> {
            ids.add(pluginShortcutId(PLUGIN_SHORTCUT_KIND_ACTION, plugin.id))
            for (action in manifest.actions) {
                ids.add(pluginShortcutId(PLUGIN_SHORTCUT_KIND_ACTION, plugin.id, action.id))
            }
            if (PluginPermission.LAYER_WRITE in manifest.permissions) {
                for (tool in manifest.tools) {
                    ids.add(pluginShortcutId(PLUGIN_SHORTCUT_KIND_TOOL, plugin.id, tool.id))
                }
            }
            for (panel in manifest.panels) {
                ids.add(pluginShortcutId(PLUGIN_SHORTCUT_KIND_PANEL, plugin.id, panel.id))
            }
            for (dialog in manifest.dialogs) {
                ids.add(pluginShortcutId(PLUGIN_SHORTCUT_KIND_DIALOG, plugin.id, dialog.id))
            }
        }

        PluginType.FILTER_SHADER, PluginType.PIXEL_WASM -> {
            if (PluginPermission.LAYER_WRITE in manifest.permissions) {
                ids.add(pluginShortcutId(PLUGIN_SHORTCUT_KIND_FILTER, plugin.id))
            }
        }

        PluginType.RESOURCE_PACK -> Unit
    }
    return ids
}

/**
 * 覆盖升级后清理该插件已移除/改名条目的快捷键绑定 (`plugin_sc:*:<pluginId>[:<itemId>]`)。
 * 其他插件及升级后仍存在的条目全部保留; 返回是否有绑定被移除。
 */
internal fun PaintViewModel.pruneUpgradedPluginShortcuts(plugin: InstalledPlugin): Boolean {
    val pluginId = plugin.id
    if (pluginId.isBlank()) return false
    val validIds: Set<String> = if (plugin.enabled && !plugin.isBroken) {
        dynamicShortcutDefinitions()
            .asSequence()
            .map { it.id }
            .filter { pluginShortcutBelongsToPlugin(it, pluginId) }
            .toSet()
    } else {
        declaredPluginShortcutIds(plugin)
    }
    val remaining = shortcutBindings.filterKeys { key ->
        !pluginShortcutBelongsToPlugin(key, pluginId) || key in validIds
    }
    if (remaining.size != shortcutBindings.size) {
        shortcutBindings = remaining
        saveShortcuts()
        return true
    }
    return false
}

/** 每个 ViewModel 独立持有，扩展属性只转发访问。 */
internal class PluginShortcutsState {
    var pluginShortcutsRevision: Int by mutableIntStateOf(0)
    val activePluginHolds = LinkedHashMap<String, ActivePluginHold>()
    var pendingHoldReleaseTask: (() -> Unit)? = null
}
