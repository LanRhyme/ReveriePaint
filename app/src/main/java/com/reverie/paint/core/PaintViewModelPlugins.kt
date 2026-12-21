/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PaintViewModelPlugins.kt - 插件域 ViewModel partial (AGENTS.md §6)
 *
 * 连接 PaintViewModel 与插件系统: SAF 导入/扫描/启停/权限确认/卸载/参数表单/日志
 * 所有阻塞 IO 走 Dispatchers.IO, 状态镜像在主线程更新; 引擎写操作 (Phase 2+) 一律 runCore
 */
package com.reverie.paint.core

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.reverie.paint.BuildConfig
import com.reverie.paint.R
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.core.plugin.PluginDiagnostics
import com.reverie.paint.core.plugin.JobScheduler
import com.reverie.paint.core.plugin.ModelJobRegistry
import com.reverie.paint.core.plugin.NetJobRegistry
import com.reverie.paint.core.plugin.PluginFileJobs
import com.reverie.paint.core.plugin.PluginHostModel
import com.reverie.paint.core.plugin.PluginWorkspace
import com.reverie.paint.core.plugin.resetPluginBus
import com.reverie.paint.core.plugin.resetPluginGestureSuppressions
import com.reverie.paint.core.plugin.PluginOverlayState
import com.reverie.paint.core.plugin.PluginPointerTracker
import com.reverie.paint.core.plugin.PluginStrokeEvents
import com.reverie.paint.core.plugin.PluginStrokeParamApply
import com.reverie.paint.core.plugin.PluginStrokeSession
import com.reverie.paint.core.plugin.PluginInstallErrorCode
import com.reverie.paint.core.plugin.PluginInstallResult
import com.reverie.paint.core.plugin.PluginLocalization
import com.reverie.paint.core.plugin.PluginEvents
import com.reverie.paint.core.plugin.PluginLocalizedText
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.core.plugin.PluginScriptRuntime
import com.reverie.paint.core.plugin.PluginSurfaceSandbox
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientPreset
import com.reverie.paint.model.PLUGIN_SHORTCUT_KIND_DIALOG
import com.reverie.paint.model.PLUGIN_SHORTCUT_KIND_PANEL
import com.reverie.paint.model.PLUGIN_SHORTCUT_KIND_TOOL
import com.reverie.paint.model.QuickActionCatalog
import com.reverie.paint.model.plugin.PluginGradientPack
import com.reverie.paint.model.plugin.PluginPackageLimits
import com.reverie.paint.model.plugin.PluginPalettePack
import com.reverie.paint.model.plugin.PluginParamSchema
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.model.plugin.PluginPatternPack
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** 安装失败镜像 (UI 按 code 映射本地化文案) */
data class PluginInstallFailure(val code: PluginInstallErrorCode, val detail: String?)

// ---------------------------------------------------------------- 状态镜像

internal var PaintViewModel.pluginManagerOpen: Boolean
    get() = pluginManagerState.pluginManagerOpen
    set(value) { pluginManagerState.pluginManagerOpen = value }
internal var PaintViewModel.installedPlugins: List<InstalledPlugin>
    get() = pluginManagerState.installedPlugins
    set(value) { pluginManagerState.installedPlugins = value }
internal var PaintViewModel.pluginIcons: Map<String, Bitmap>
    get() = pluginManagerState.pluginIcons
    set(value) { pluginManagerState.pluginIcons = value }
internal var PaintViewModel.pluginTexts: Map<String, PluginLocalizedText>
    get() = pluginManagerState.pluginTexts
    set(value) { pluginManagerState.pluginTexts = value }
internal var PaintViewModel.pluginImportBusy: Boolean
    get() = pluginManagerState.pluginImportBusy
    set(value) { pluginManagerState.pluginImportBusy = value }
internal var PaintViewModel.pluginInstallError: PluginInstallFailure?
    get() = pluginManagerState.pluginInstallError
    set(value) { pluginManagerState.pluginInstallError = value }
internal var PaintViewModel.pluginPermissionPrompt: InstalledPlugin?
    get() = pluginManagerState.pluginPermissionPrompt
    set(value) { pluginManagerState.pluginPermissionPrompt = value }
internal var PaintViewModel.pluginUninstallPrompt: InstalledPlugin?
    get() = pluginManagerState.pluginUninstallPrompt
    set(value) { pluginManagerState.pluginUninstallPrompt = value }
internal var PaintViewModel.pluginDetailId: String?
    get() = pluginManagerState.pluginDetailId
    set(value) { pluginManagerState.pluginDetailId = value }
internal var PaintViewModel.pluginDetailReadme: String?
    get() = pluginManagerState.pluginDetailReadme
    set(value) { pluginManagerState.pluginDetailReadme = value }
internal var PaintViewModel.pluginDetailReadmeLoading: Boolean
    get() = pluginManagerState.pluginDetailReadmeLoading
    set(value) { pluginManagerState.pluginDetailReadmeLoading = value }
internal var PaintViewModel.pluginLogOpen: Boolean
    get() = pluginManagerState.pluginLogOpen
    set(value) { pluginManagerState.pluginLogOpen = value }
internal var PaintViewModel.pluginLogText: String
    get() = pluginManagerState.pluginLogText
    set(value) { pluginManagerState.pluginLogText = value }

/** 资源包笔刷导入进行中 (管理页按钮禁用, 防重复导入) */
internal var PaintViewModel.pluginBrushImportBusy: Boolean
    get() = pluginManagerState.pluginBrushImportBusy
    set(value) { pluginManagerState.pluginBrushImportBusy = value }

/** 插件覆盖升级修订号 (同 id 同 htmlPath 覆盖升级时触发 WebView 热重载) */
internal var PaintViewModel.pluginUpgradeRevision: Int
    get() = pluginManagerState.pluginUpgradeRevision
    set(value) { pluginManagerState.pluginUpgradeRevision = value }

/** 单调递增刷新代际, 防止启动并发扫描覆盖最新安装/启停/卸载状态 */

// ---------------------------------------------------------------- 脚本控制台状态镜像

internal var PaintViewModel.pluginConsoleOpen: Boolean
    get() = pluginManagerState.pluginConsoleOpen
    set(value) { pluginManagerState.pluginConsoleOpen = value }
internal var PaintViewModel.pluginConsoleInput: String
    get() = pluginManagerState.pluginConsoleInput
    set(value) { pluginManagerState.pluginConsoleInput = value }
internal var PaintViewModel.pluginConsoleOutput: String
    get() = pluginManagerState.pluginConsoleOutput
    set(value) { pluginManagerState.pluginConsoleOutput = value }
internal var PaintViewModel.pluginConsoleBusy: Boolean
    get() = pluginManagerState.pluginConsoleBusy
    set(value) { pluginManagerState.pluginConsoleBusy = value }

/** 控制台沙盒绑定的脚本插件 id (host API 权限沿用该插件授权集); null = 尚未选择 */
internal var PaintViewModel.pluginConsolePluginId: String?
    get() = pluginManagerState.pluginConsolePluginId
    set(value) { pluginManagerState.pluginConsolePluginId = value }

/** 用户显式选了「不绑定」: 与「尚未选择」区分, 否则运行时会静默回落成首个插件并继承其写权限 */
internal var PaintViewModel.pluginConsoleUnbound: Boolean
    get() = pluginManagerState.pluginConsoleUnbound
    set(value) { pluginManagerState.pluginConsoleUnbound = value }

/** 当前打开的声明式参数表单 (插件 id + 存储键 + schema + 用户值) */
internal var PaintViewModel.pluginFormPluginId: String?
    get() = pluginManagerState.pluginFormPluginId
    set(value) { pluginManagerState.pluginFormPluginId = value }
internal var PaintViewModel.pluginFormStoreId: String?
    get() = pluginManagerState.pluginFormStoreId
    set(value) { pluginManagerState.pluginFormStoreId = value }

/** 显式请求弹出的参数对话框 (管理页/悬浮窗「调整参数」); 工具面板内联表单不置此位 */
internal var PaintViewModel.pluginFormDialogId: String?
    get() = pluginManagerState.pluginFormDialogId
    set(value) { pluginManagerState.pluginFormDialogId = value }
internal var PaintViewModel.pluginFormSchema: PluginParamSchema
    get() = pluginManagerState.pluginFormSchema
    set(value) { pluginManagerState.pluginFormSchema = value }
internal var PaintViewModel.pluginFormValues: Map<String, PluginParamValue>
    get() = pluginManagerState.pluginFormValues
    set(value) { pluginManagerState.pluginFormValues = value }

private fun PaintViewModel.syncAllPluginRegistries() {
    syncPluginQuickActions()
    syncPluginActionQuickActions()
    syncPluginTools()
    syncPluginPanels()
    syncPluginDialogs()
    syncPluginHomeWidgets()
    syncPluginShortcuts()
    syncPluginEventListeners()
}

// ---------------------------------------------------------------- 扫描与导入

private fun InstalledPlugin.authKey(): List<Any?> =
    listOf(id, enabled, granted, isBroken, storedVersion, installedAt)

private fun List<InstalledPlugin>.sameAuthState(other: List<InstalledPlugin>): Boolean {
    if (size != other.size) return false
    for (i in indices) {
        if (this[i].authKey() != other[i].authKey()) return false
    }
    return true
}

internal fun PaintViewModel.refreshInstalledPlugins() {
    if (!isAppContextReady()) return
    val seq = ++pluginManagerState.pluginRefreshSeq
    viewModelScope.launch(Dispatchers.IO) {
        PluginDiagnostics.init(appContext.filesDir)
        val list = PluginRepository.scan(appContext, prefs)
        val icons = loadPluginIcons(list)
        val texts = loadPluginTexts(list)
        withContext(Dispatchers.Main) {
            if (seq != pluginManagerState.pluginRefreshSeq) return@withContext
            val authChanged = !installedPlugins.sameAuthState(list)
            installedPlugins = list
            // 仅在启停/授权/安装版本实际变化时递增纪元, 避免打开插件窗触发无谓的总线与定时器清空
            if (authChanged) bumpPluginAuthEpoch()
            pluginIcons = icons
            pluginTexts = texts
            syncAllPluginRegistries()
        }
    }
}

internal fun PaintViewModel.loadPluginIcons(list: List<InstalledPlugin>): Map<String, Bitmap> {
    val result = HashMap<String, Bitmap>()
    for (p in list) {
        if (p.isBroken) continue
        PluginRepository.loadIcon(p, 96)?.let { result[p.id] = it }
    }
    return result
}

/** IO 线程解码插件工具/面板/对话框自定义图标 (带大小上限 + inSampleSize 降采样, 禁止在主线程调用) */
internal fun decodePluginEntryIcon(plugin: InstalledPlugin, relativePath: String?, sizePx: Int = 96): Bitmap? =
    PluginRepository.loadIconFromPath(plugin, relativePath, sizePx)

internal fun PaintViewModel.loadPluginTexts(list: List<InstalledPlugin>): Map<String, PluginLocalizedText> {
    val result = HashMap<String, PluginLocalizedText>()
    for (p in list) {
        if (p.isBroken) continue
        PluginLocalization.load(appContext, p)?.let { result[p.id] = it }
    }
    return result
}

/** SAF 导入入口 (OpenDocument 回调调用); 同 id 覆盖升级 */
internal fun PaintViewModel.importPluginFromUri(uri: Uri) {
    if (!isAppContextReady() || pluginImportBusy) return
    pluginImportBusy = true
    viewModelScope.launch(Dispatchers.IO) {
        PluginDiagnostics.init(appContext.filesDir)
        // 测试分发包 (-test 后缀) 按稳定版本号做兼容比较
        val appVersion = BuildConfig.VERSION_NAME.substringBefore('-')
        val result = PluginRepository.install(appContext, prefs, uri, appVersion)
        val list = PluginRepository.scan(appContext, prefs)
        val icons = loadPluginIcons(list)
        val texts = loadPluginTexts(list)
        withContext(Dispatchers.Main) {
            pluginManagerState.pluginRefreshSeq++
            pluginImportBusy = false
            applyInstalledPluginResult(result, list, icons, texts)
        }
    }
}

/** 在主线程同步安装/升级产物并清理被覆盖插件的常驻沙盒与缓存态 (SAF 与插件市场共用) */
internal fun PaintViewModel.applyInstalledPluginResult(
    result: PluginInstallResult,
    list: List<InstalledPlugin>,
    icons: Map<String, Bitmap>,
    texts: Map<String, PluginLocalizedText>,
) {
    // 覆盖升级时立刻销毁该插件常驻沙盒并清空缓存的面板参数/控件树/打开中的对话框, 使新脚本与新 schema 即刻生效
    if (result is PluginInstallResult.Success) {
        pluginUpgradeRevision++
        val upgradedId = result.plugin.id
        PluginSurfaceSandbox.destroyByPlugin(upgradedId)
        ModelJobRegistry.cancelPlugin(this, upgradedId, "plugin upgraded")
        clearPendingSurfaceActionsByPlugin(upgradedId)
        invalidatePluginPanelParams(upgradedId)
        invalidatePluginHomeWidgets(upgradedId)
        invalidatePluginSettingsState(upgradedId)
        val panelPrefix = "panel:$upgradedId:"
        pluginPanelSurfaces = pluginPanelSurfaces.filterKeys { !it.startsWith(panelPrefix) }
        if (pluginDialogSession?.pluginId == upgradedId) {
            closePluginDialog()
        }
        if (pluginFormPluginId == upgradedId ||
            pluginManagerState.pluginFormLoadingStoreId == upgradedId ||
            pluginManagerState.pluginFormLoadingStoreId?.startsWith("tool:$upgradedId:") == true
        ) {
            pluginManagerState.pluginFormLoadSeq++
            pluginManagerState.pluginFormLoadingStoreId = null
            flushAllPluginParamPersist()
            pluginFormPluginId = null
            pluginFormStoreId = null
            if (pluginFormDialogId == upgradedId) pluginFormDialogId = null
            pluginFormSchema = PluginParamSchema.EMPTY
            pluginFormValues = emptyMap()
        }
    }
    installedPlugins = list
    // 覆盖升级后旧作业不得继续写回: 只取消被升级插件自身的网络/文件/定时/总线/手势状态, 不波及其他插件
    if (result is PluginInstallResult.Success) {
        val upgradedId = result.plugin.id
        bumpPluginAuthEpoch()
        // 覆盖升级后旧版本登记的手势屏蔽不得继续生效 (新版本可能改主意)
        resetPluginGestureSuppressions(upgradedId)
        resetPluginBus(upgradedId)
        NetJobRegistry.cancelPlugin(this, upgradedId, "plugin upgraded")
        PluginWorkspace.clearPlugin(this, upgradedId, "plugin upgraded")
        PluginFileJobs.cancelPlugin(this, upgradedId, "plugin upgraded")
        JobScheduler.cancelPlugin(upgradedId, "plugin upgraded")
    }
    pluginIcons = icons
    pluginTexts = texts
    syncAllPluginRegistries()
    if (result is PluginInstallResult.Success) {
        pruneUpgradedPluginEntries(result.plugin)
        val upgradedId = result.plugin.id
        val panelPrefix = "panel:$upgradedId:"
        openPluginPanelKeys.filter { it.startsWith(panelPrefix) }.forEach { key ->
            ensurePluginPanelParams(key)
            refreshPluginPanelSurface(key)
        }
        val activeTool = activePluginTool()
        if (activeTool != null && activeTool.pluginId == upgradedId) {
            openPluginFormForTool(activeTool)
        } else if (activePluginToolId == upgradedId) {
            openPluginForm(upgradedId)
        }
        if (pluginDetailId == upgradedId) {
            openPluginDetail(upgradedId)
        }
    }
    when (result) {
        is PluginInstallResult.Success -> {
            if (result.needsPermissionConfirm) {
                pluginPermissionPrompt = result.plugin
            } else {
                showActionToast(R.string.plugin_install_success, null, result.plugin.displayName)
            }
        }
        is PluginInstallResult.Failure -> {
            pluginInstallError = PluginInstallFailure(result.code, result.detail)
        }
    }
}

// ---------------------------------------------------------------- 启停/授权/卸载

internal fun PaintViewModel.setPluginEnabled(id: String, enabled: Boolean) {
    if (!isAppContextReady()) return
    val plugin = installedPlugins.find { it.id == id } ?: return
    if (enabled && plugin.needsPermissionConfirm) {
        pluginPermissionPrompt = plugin
        return
    }
    pluginManagerState.pluginRefreshSeq++
    PluginRepository.setEnabled(prefs, id, enabled)
    installedPlugins = installedPlugins.map { if (it.id == id) it.copy(enabled = enabled) else it }
    bumpPluginAuthEpoch()
    if (!enabled) {
        if (pluginFilterSession?.pluginId == id) cancelPluginFilter()
        if (activePluginToolId == id) activePluginToolId = null
        PluginSurfaceSandbox.destroyByPlugin(id)
        clearPendingSurfaceActionsByPlugin(id)
        // 停用即收回网络与定时能力: 在途请求/定时任务不得继续写回
        NetJobRegistry.cancelPlugin(this, id, "plugin disabled")
        ModelJobRegistry.cancelPlugin(this, id, "plugin disabled")
        PluginWorkspace.clearPlugin(this, id, "plugin disabled")
        PluginFileJobs.cancelPlugin(this, id, "plugin disabled")
        JobScheduler.cancelPlugin(id, "plugin disabled")
        PluginOverlayState.clearIfOwnedBy(id)
        // 停用后该插件登记的手势屏蔽不得继续替用户吞掉长按吸色 (只清它自己的)
        resetPluginGestureSuppressions(id)
        resetPluginBus(id)
    }
    syncAllPluginRegistries()
    onPluginEnabledChanged(id, enabled)
}

/** 批量启用插件: 无需确认高危权限的立即启用, 需确认的按顺序逐一弹窗而不互相覆盖 */
internal fun PaintViewModel.enablePlugins(ids: List<String>) {
    if (!isAppContextReady()) return
    for (id in ids) {
        val plugin = installedPlugins.find { it.id == id } ?: continue
        if (plugin.isBroken || plugin.enabled) continue
        if (!plugin.needsPermissionConfirm) {
            setPluginEnabled(id, true)
        } else if (pluginPermissionPrompt == null) {
            pluginPermissionPrompt = plugin
        } else if (pluginPermissionPrompt?.id != id && id !in pluginManagerState.pendingPermissionPromptIds) {
            pluginManagerState.pendingPermissionPromptIds.addLast(id)
        }
    }
}

private fun PaintViewModel.showNextPendingPermissionPrompt() {
    while (pluginManagerState.pendingPermissionPromptIds.isNotEmpty()) {
        val nextId = pluginManagerState.pendingPermissionPromptIds.removeFirst()
        val next = installedPlugins.find { it.id == nextId } ?: continue
        if (!next.isBroken && !next.enabled && next.needsPermissionConfirm) {
            pluginPermissionPrompt = next
            return
        }
    }
}

/** 拒绝/关闭当前高危权限确认弹窗, 如有排队的下一项则继续弹出 */
internal fun PaintViewModel.dismissPluginPermissionPrompt() {
    pluginPermissionPrompt = null
    showNextPendingPermissionPrompt()
}

/** 用户在权限确认对话框点「同意并启用」 */
internal fun PaintViewModel.confirmPluginPermissions(id: String) {
    if (!isAppContextReady()) return
    val plugin = installedPlugins.find { it.id == id } ?: return
    val manifest = plugin.manifest ?: return
    pluginManagerState.pluginRefreshSeq++
    PluginRepository.grantPermissions(prefs, id, manifest.permissions)
    PluginRepository.setEnabled(prefs, id, true)
    installedPlugins = installedPlugins.map {
        if (it.id == id) it.copy(enabled = true, granted = manifest.permissions) else it
    }
    bumpPluginAuthEpoch()
    pluginPermissionPrompt = null
    showNextPendingPermissionPrompt()
    syncAllPluginRegistries()
    onPluginEnabledChanged(id, true)
    showActionToast(R.string.plugin_enabled_toast, null, plugin.displayName)
}

internal fun PaintViewModel.requestUninstallPlugin(id: String) {
    pluginUninstallPrompt = installedPlugins.find { it.id == id }
}

internal fun PaintViewModel.confirmUninstallPlugin(id: String) {
    pluginUninstallPrompt = null
    pluginManagerState.pendingPermissionPromptIds.removeAll { it == id }
    if (pluginPermissionPrompt?.id == id) {
        dismissPluginPermissionPrompt()
    }
    if (!isAppContextReady()) return
    if (pluginFilterSession?.pluginId == id) cancelPluginFilter()
    if (activePluginToolId == id) activePluginToolId = null
    PluginSurfaceSandbox.destroyByPlugin(id)
    ModelJobRegistry.cancelPlugin(this, id, "plugin uninstalled")
    PluginWorkspace.clearPlugin(this, id, "plugin uninstalled")
    PluginFileJobs.cancelPlugin(this, id, "plugin uninstalled")
    resetPluginGestureSuppressions(id)
    clearPendingSurfaceActionsByPlugin(id)
    invalidatePluginPanelParams(id)
    invalidatePluginHomeWidgets(id)
    invalidatePluginSettingsState(id)
    val panelPrefix = "panel:$id:"
    pluginPanelSurfaces = pluginPanelSurfaces.filterKeys { !it.startsWith(panelPrefix) }
    if (pluginDialogSession?.pluginId == id) {
        closePluginDialog()
    }
    if (pluginDetailId == id) {
        closePluginDetail()
    }
    onPluginUninstalled(id)
    viewModelScope.launch(Dispatchers.IO) {
        PluginRepository.uninstall(appContext, prefs, id)
        val list = PluginRepository.scan(appContext, prefs)
        val icons = loadPluginIcons(list)
        val texts = loadPluginTexts(list)
        withContext(Dispatchers.Main) {
            pluginManagerState.pluginRefreshSeq++
            installedPlugins = list
            bumpPluginAuthEpoch()
            pluginIcons = icons
            pluginTexts = texts
            val toolPrefix = "plugin:$id:"
            val mainActionId = QuickActionCatalog.pluginQuickActionId(id)
            val cleanedPinned = pinnedPluginEntries.filterNot {
                it == mainActionId || it.startsWith(toolPrefix) || it.startsWith(panelPrefix)
            }
            if (cleanedPinned.size != pinnedPluginEntries.size) {
                savePinnedPluginEntries(cleanedPinned)
            }
            val cleanedPositions = pluginPanelPositions.filterKeys { !it.startsWith(panelPrefix) }
            val cleanedCollapsed = pluginPanelCollapsed.filterNotTo(HashSet()) { it.startsWith(panelPrefix) }
            if (cleanedPositions.size != pluginPanelPositions.size || cleanedCollapsed.size != pluginPanelCollapsed.size) {
                pluginPanelPositions = cleanedPositions
                pluginPanelCollapsed = cleanedCollapsed
                persistPluginPanelState()
            }
            cleanupUninstalledPluginShortcuts(id)
            syncAllPluginRegistries()
            prunePluginHomeWidgetCards(id)
            if (pluginFormPluginId == id) closePluginForm()
            if (pluginDetailId == id) closePluginDetail()
            if (pluginConsolePluginId == id) {
                pluginConsolePluginId = null
                // 绑定对象没了就明确落到「不绑定」, 免得下次打开控制台静默绑到另一个插件上
                pluginConsoleUnbound = true
            }
        }
    }
}

// ---------------------------------------------------------------- 多动作快捷动作

/**
 * 多动作脚本插件的动态快捷动作同步 (≈Krita Extension.createAction)
 *
 * 无 actions 声明 → 仅 `plugin:<id>` (既有行为); 有声明 → 追加 `plugin:<id>:<actionId>`,
 * 标题为「插件名 · 动作名」。retainDynamic 集合在此包含两种格式, 因此必须在
 * [syncPluginQuickActions] 之后调用 (基础同步只 retain 整插件 id, 先跑会清掉动作条目);
 * 停用/卸载后 enabled 列表不再含该插件, 两种格式一并被回收
 */
internal fun PaintViewModel.syncPluginActionQuickActions() {
    val enabled = installedPlugins.filter { !it.isBroken && it.enabled && it.manifest != null }
    val ids = LinkedHashSet<String>()
    val entries = ArrayList<Pair<String, String>>()
    for (p in enabled) {
        val manifest = p.manifest ?: continue
        val texts = pluginTexts[p.id]
        val title = texts?.name ?: p.displayName
        when (manifest.type) {
            PluginType.SCRIPT_JS -> {
                val mainId = QuickActionCatalog.pluginQuickActionId(p.id)
                ids.add(mainId)
                entries.add(mainId to title)
                manifest.actions.forEach { action ->
                    val actionId = QuickActionCatalog.pluginQuickActionId(p.id, action.id)
                    val actionName = texts?.actionNames?.get(action.id) ?: action.name
                    ids.add(actionId)
                    entries.add(actionId to "$title · $actionName")
                }
                if (PluginPermission.LAYER_WRITE in p.granted) {
                    manifest.tools.forEach { tool ->
                        val toolId = QuickActionCatalog.pluginQuickActionId(p.id, "$PLUGIN_SHORTCUT_KIND_TOOL:${tool.id}")
                        val toolName = texts?.toolNames?.get(tool.id) ?: tool.name
                        ids.add(toolId)
                        entries.add(toolId to "$title · $toolName")
                    }
                }
                manifest.panels.forEach { panel ->
                    val panelId = QuickActionCatalog.pluginQuickActionId(p.id, "$PLUGIN_SHORTCUT_KIND_PANEL:${panel.id}")
                    val panelName = texts?.panelNames?.get(panel.id) ?: panel.name
                    ids.add(panelId)
                    entries.add(panelId to "$title · $panelName")
                }
                manifest.dialogs.forEach { dialog ->
                    val dialogId = QuickActionCatalog.pluginQuickActionId(p.id, "$PLUGIN_SHORTCUT_KIND_DIALOG:${dialog.id}")
                    val dialogName = texts?.dialogNames?.get(dialog.id) ?: dialog.name
                    ids.add(dialogId)
                    entries.add(dialogId to "$title · $dialogName")
                }
            }
            PluginType.FILTER_SHADER, PluginType.PIXEL_WASM -> {
                if (PluginPermission.LAYER_WRITE in p.granted) {
                    val filterId = QuickActionCatalog.pluginQuickActionId(p.id)
                    ids.add(filterId)
                    entries.add(filterId to title)
                }
            }
            PluginType.RESOURCE_PACK -> Unit
        }
    }
    QuickActionCatalog.retainDynamic(ids)
    for ((actionId, label) in entries) {
        QuickActionCatalog.registerDynamic(actionId, label, R.drawable.ic_plugin)
    }
}

// ---------------------------------------------------------------- 声明式参数表单

internal fun PaintViewModel.openPluginForm(
    id: String,
    paramsPathOverride: String? = null,
    storeIdOverride: String? = null,
) {
    if (!isAppContextReady()) return
    val storeId = storeIdOverride?.takeIf { it.isNotBlank() } ?: id
    val prevStoreId = pluginFormStoreId ?: pluginFormPluginId
    if (prevStoreId != null && prevStoreId != storeId) {
        cancelPluginParamPersist(prevStoreId)
        PluginRepository.saveParamValues(prefs, prevStoreId, pluginFormValues)
        pluginFormPluginId = null
        pluginFormStoreId = null
        pluginFormSchema = PluginParamSchema.EMPTY
        pluginFormValues = emptyMap()
    } else if (prevStoreId == storeId && hasPendingPluginParamPersist(prevStoreId)) {
        cancelPluginParamPersist(prevStoreId)
        PluginRepository.saveParamValues(prefs, prevStoreId, pluginFormValues)
    }
    val plugin = installedPlugins.find { it.id == id } ?: return
    val seq = ++pluginManagerState.pluginFormLoadSeq
    pluginManagerState.pluginFormLoadingStoreId = storeId
    viewModelScope.launch(Dispatchers.IO) {
        val schema = if (paramsPathOverride != null) {
            PluginRepository.loadParamsFromPath(plugin, paramsPathOverride)
        } else {
            PluginRepository.loadParams(plugin)
        }
        val values = PluginRepository.loadParamValues(prefs, storeId, schema)
        withContext(Dispatchers.Main) {
            if (seq != pluginManagerState.pluginFormLoadSeq) return@withContext
            pluginManagerState.pluginFormLoadingStoreId = null
            pluginFormPluginId = id
            pluginFormStoreId = storeId
            pluginFormSchema = schema
            pluginFormValues = values
        }
    }
}

/** 打开参数对话框 (与工具面板的内联表单共用同一份表单态, 但只有这里会弹窗) */
internal fun PaintViewModel.openPluginFormDialog(id: String) {
    pluginFormDialogId = id
    openPluginForm(id)
}

internal fun PaintViewModel.updatePluginFormValue(key: String, value: PluginParamValue) {
    val id = pluginFormPluginId ?: return
    val storeId = pluginFormStoreId ?: id
    val def = pluginFormSchema.byKey[key] ?: return
    val next = pluginFormValues + (key to def.coerce(value))
    pluginFormValues = next
    schedulePluginParamPersist(storeId, next)
}

/** 滑块拖动期高频改值, 落盘做 400ms 防抖; 按 storeId 分别计时, 不同面板/对话框互不冲掉 */

internal fun PaintViewModel.schedulePluginParamPersist(storeId: String, values: Map<String, PluginParamValue>) {
    if (!isAppContextReady()) return
    pluginManagerState.pluginParamPersistRunnables.remove(storeId)?.let { mainHandler.removeCallbacks(it) }
    val r = Runnable {
        pluginManagerState.pluginParamPersistRunnables.remove(storeId)
        if (isAppContextReady()) PluginRepository.saveParamValues(prefs, storeId, values)
    }
    pluginManagerState.pluginParamPersistRunnables[storeId] = r
    mainHandler.postDelayed(r, 400)
}

/** 立即落盘某个 store 的待写值 (关闭表单/面板/对话框时调用, 防丢最后一次拖动) */
internal fun PaintViewModel.flushPluginParamPersist(storeId: String) {
    pluginManagerState.pluginParamPersistRunnables.remove(storeId)?.let {
        mainHandler.removeCallbacks(it)
        it.run()
    }
}

/** 丢弃某个 store 的待写值 (随后由调用方直接写入新值) */
internal fun PaintViewModel.cancelPluginParamPersist(storeId: String) {
    pluginManagerState.pluginParamPersistRunnables.remove(storeId)?.let { mainHandler.removeCallbacks(it) }
}

internal fun PaintViewModel.hasPendingPluginParamPersist(storeId: String): Boolean =
    pluginManagerState.pluginParamPersistRunnables.containsKey(storeId)

/** 立即落盘所有待写值 (插件升级/卸载等要清空表单的场景) */
internal fun PaintViewModel.flushAllPluginParamPersist() {
    val pending = pluginManagerState.pluginParamPersistRunnables.values.toList()
    pluginManagerState.pluginParamPersistRunnables.clear()
    pending.forEach {
        mainHandler.removeCallbacks(it)
        it.run()
    }
}

internal fun PaintViewModel.resetPluginFormValues() {
    val id = pluginFormPluginId ?: return
    val storeId = pluginFormStoreId ?: id
    val defaults = pluginFormSchema.defaultValues()
    pluginFormValues = defaults
    cancelPluginParamPersist(storeId)
    if (isAppContextReady()) {
        PluginRepository.saveParamValues(prefs, storeId, defaults)
    }
}

internal fun PaintViewModel.closePluginForm() {
    pluginManagerState.pluginFormLoadSeq++
    pluginManagerState.pluginFormLoadingStoreId = null
    val id = pluginFormPluginId
    val storeId = pluginFormStoreId ?: id
    if (storeId != null) {
        cancelPluginParamPersist(storeId)
        if (isAppContextReady()) {
            PluginRepository.saveParamValues(prefs, storeId, pluginFormValues)
        }
    }
    pluginFormPluginId = null
    pluginFormStoreId = null
    pluginFormDialogId = null
    pluginFormSchema = PluginParamSchema.EMPTY
    pluginFormValues = emptyMap()
}

// ---------------------------------------------------------------- 资源包导入 (色板/渐变/图案)

/**
 * RESOURCE_PACK 插件: 解析包内色板文件并写入用户色板 (需 PALETTE_WRITE 已授权)
 */
internal fun PaintViewModel.importPluginPalette(id: String) {
    // 与渐变/图案/笔刷同一道门: 停用的资源包不得写用户色板
    val plugin = pluginResourceImportGate(id) ?: return
    val manifest = plugin.manifest ?: return
    val path = manifest.palettePath ?: return
    viewModelScope.launch(Dispatchers.IO) {
        val text = PluginRepository.readEntryText(plugin, path)
        val palettes = text?.let { PluginPalettePack.parse(it) }
        withContext(Dispatchers.Main) {
            if (palettes.isNullOrEmpty()) {
                showActionToast(R.string.plugin_palette_import_failed)
                return@withContext
            }
            for (p in palettes) {
                createNewPalette(p.name, p.colors)
            }
            PluginDiagnostics.log("palette.import", "id" to id, "count" to palettes.size)
            showPluralToast(R.plurals.plugin_palette_imported, null, palettes.size, palettes.size)
        }
    }
}

/**
 * 渐变/图案导入公共门控: RESOURCE_PACK 已启用且授予 PALETTE_WRITE
 * (复用现有权限枚举, 不新增权限; 语义见 docs/plugin/README.md §2.5)
 * 未授权时弹权限确认对话框, 其余情况静默拒绝
 */
private fun PaintViewModel.pluginResourceImportGate(id: String): InstalledPlugin? {
    if (!isAppContextReady()) return null
    val plugin = installedPlugins.find { it.id == id } ?: return null
    val manifest = plugin.manifest ?: return null
    if (manifest.type != PluginType.RESOURCE_PACK || !plugin.enabled) return null
    if (PluginPermission.PALETTE_WRITE !in plugin.granted) {
        pluginPermissionPrompt = plugin
        return null
    }
    return plugin
}

/**
 * RESOURCE_PACK 插件: 解析包内渐变文件并写入用户渐变预设
 * IO 读包 → 主线程经 GradientPresetManager 现有保存 API 落盘 (渐变选择器下次打开可见)
 */
internal fun PaintViewModel.importPluginGradients(id: String) {
    val plugin = pluginResourceImportGate(id) ?: return
    val path = plugin.manifest?.gradientPath ?: return
    viewModelScope.launch(Dispatchers.IO) {
        val text = PluginRepository.readEntryText(plugin, path)
        val gradients = text?.let { PluginGradientPack.parse(it) }
        withContext(Dispatchers.Main) {
            if (gradients.isNullOrEmpty()) {
                showActionToast(R.string.plugin_gradient_import_failed)
                return@withContext
            }
            val existing = GradientPresetManager.loadUserPresetsStrict(appContext)
            if (existing == null) {
                // 现有预设里有损坏条目: 整表回写会把它之后的用户渐变删掉, 宁可导入失败
                PluginDiagnostics.log("gradient.importAborted", "id" to id, "reason" to "corrupt user presets")
                showActionToast(R.string.plugin_gradient_import_failed)
                return@withContext
            }
            val existingKeys = existing.map { it.nameStr to it.stops }.toSet()
            val added = gradients.map { g ->
                GradientPreset(
                    id = UUID.randomUUID().toString(),
                    nameStr = g.name,
                    stops = g.stops.map { GradientColorStop(it.position, it.colorArgb) },
                    isBuiltIn = false,
                )
            }.filter { (it.nameStr to it.stops) !in existingKeys }
            if (added.isEmpty()) {
                showPluralToast(R.plurals.plugin_gradient_imported, null, 0, 0)
                return@withContext
            }
            GradientPresetManager.saveUserPresets(appContext, existing + added)
            PluginDiagnostics.log("gradient.import", "id" to id, "count" to added.size)
            showPluralToast(R.plurals.plugin_gradient_imported, null, added.size, added.size)
        }
    }
}

/**
 * RESOURCE_PACK 插件: 解析包内图案清单并经既有 PatternLibrary 落盘管线注册进图案库
 * PNG 解码/规范化/登记全部在 IO 线程 (PatternLibrary 契约), 结果 toast 回主线程
 */
internal fun PaintViewModel.importPluginPatterns(id: String) {
    val plugin = pluginResourceImportGate(id) ?: return
    val path = plugin.manifest?.patternPath ?: return
    viewModelScope.launch(Dispatchers.IO) {
        val text = PluginRepository.readEntryText(plugin, path)
        val entries = text?.let { PluginPatternPack.parse(it) }
        var imported = 0
        if (!entries.isNullOrEmpty()) {
            for (entry in entries) {
                val file = File(plugin.dir, entry.file)
                if (!file.isFile) continue
                // 清单名来自插件包 (不可信): 剔除路径分隔符/控制字符后作首选落盘名, 重名冲突由 ResourceStore 处理
                val base = entry.name
                    .filter { it.code >= 0x20 && it.code != 0x7f && it != '/' && it != '\\' }
                    .trim().take(64).trimEnd('.').ifEmpty { "pattern" }
                val ok = runCatching {
                    PatternLibrary.import(appContext, Uri.fromFile(file), "$base.png")
                }.isSuccess
                if (ok) imported++
            }
        }
        withContext(Dispatchers.Main) {
            if (imported == 0) {
                showActionToast(R.string.plugin_pattern_import_failed)
            } else {
                PluginDiagnostics.log("pattern.import", "id" to id, "count" to imported)
                showPluralToast(R.plurals.plugin_pattern_imported, null, imported, imported)
            }
        }
    }
}

/**
 * RESOURCE_PACK 插件: 导入包内声明的笔刷资源 (.kpp / .abr)
 *
 * IO 读包内字节 → cache 暂存文件 (保留原文件名, 既有导入链路按文件名分派 kpp/abr) →
 * 复用 [importBrushesFromUris] (内部即 BrushImportPipeline / ABR 转换那套撞名改名与快照规则),
 * 分组名取插件名; 完成后主线程提示导入数量并清理暂存目录。
 * 权限复用 PALETTE_WRITE (不新增权限枚举, 见 docs/plugin/README.md §2.5)
 */
internal fun PaintViewModel.importPluginBrushes(id: String) {
    if (pluginBrushImportBusy) return
    val plugin = pluginResourceImportGate(id) ?: return
    val paths = plugin.manifest?.brushes.orEmpty()
    if (paths.isEmpty()) return
    pluginBrushImportBusy = true
    viewModelScope.launch(Dispatchers.IO) {
        // 清理上次进程被杀留下的陈旧暂存目录 (1 小时以上), 避免 cache 无界增长
        val now = System.currentTimeMillis()
        appContext.cacheDir.listFiles()?.forEach { f ->
            if (f.isDirectory && f.name.startsWith("plugin-brush-import-") && now - f.lastModified() > 3600_000L) {
                f.deleteRecursively()
            }
        }
        val staging = File(appContext.cacheDir, "plugin-brush-import-${System.nanoTime()}")
        val uris = ArrayList<Uri>(paths.size)
        if (staging.mkdirs()) {
            paths.forEachIndexed { index, path ->
                val bytes = PluginRepository.readEntryBytes(plugin, path, PluginPackageLimits.MAX_ENTRY_BYTES)
                    ?: return@forEachIndexed
                // 同名不同目录的条目各自隔离子目录, 避免暂存期互相覆盖
                val slot = File(staging, index.toString())
                val target = File(slot, path.substringAfterLast('/'))
                val ok = slot.mkdirs() && runCatching { target.writeBytes(bytes) }.isSuccess
                if (ok) uris.add(Uri.fromFile(target))
            }
        }
        if (uris.isEmpty()) {
            staging.deleteRecursively()
            withContext(Dispatchers.Main) {
                pluginBrushImportBusy = false
                showActionToast(R.string.plugin_brush_import_failed)
            }
            return@launch
        }
        withContext(Dispatchers.Main) {
            fun finishImport() {
                pluginBrushImportBusy = false
                viewModelScope.launch(Dispatchers.IO) { staging.deleteRecursively() }
            }
            importBrushesFromUris(uris, targetGroup = plugin.displayName, onCancel = ::finishImport) { _, count ->
                finishImport()
                if (count > 0) {
                    PluginDiagnostics.log("brush.import", "id" to id, "count" to count)
                    showActionToast(R.string.plugin_brush_imported, null, count)
                } else {
                    showActionToast(R.string.plugin_brush_import_failed)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 插件详情与文档

internal fun PaintViewModel.openPluginDetail(id: String) {
    pluginDetailId = id
    pluginDetailReadme = null
    val seq = ++pluginManagerState.pluginDetailLoadSeq
    val plugin = installedPlugins.find { it.id == id }
    val localized = pluginTexts[id]
    val hasReadme = plugin != null && !plugin.isBroken &&
        (localized?.readmePath != null || plugin.manifest?.readmePath != null)
    if (!hasReadme || !isAppContextReady()) {
        pluginDetailReadmeLoading = false
        return
    }
    pluginDetailReadmeLoading = true
    viewModelScope.launch(Dispatchers.IO) {
        val text = PluginRepository.loadReadme(plugin!!, localized)
        withContext(Dispatchers.Main) {
            if (seq != pluginManagerState.pluginDetailLoadSeq || pluginDetailId != id) return@withContext
            pluginDetailReadme = text
            pluginDetailReadmeLoading = false
        }
    }
}

internal fun PaintViewModel.closePluginDetail() {
    pluginManagerState.pluginDetailLoadSeq++
    pluginDetailId = null
    pluginDetailReadme = null
    pluginDetailReadmeLoading = false
}

// ---------------------------------------------------------------- 日志

internal fun PaintViewModel.openPluginLog() {
    // 读盘 (含 flush 等后台写盘排空) 必须在 IO 线程: 入口是 UI onClick, 同步读会卡主线程
    pluginLogOpen = true
    viewModelScope.launch(Dispatchers.IO) {
        val text = PluginDiagnostics.tail()
        withContext(Dispatchers.Main) { pluginLogText = text }
    }
}

internal fun PaintViewModel.clearPluginLog() {
    pluginLogText = ""
    viewModelScope.launch(Dispatchers.IO) { PluginDiagnostics.clear() }
}

// ---------------------------------------------------------------- 脚本控制台 (≈Krita Scripter 子集)

// 与脚本插件同一套沙盒预算 (对应 PaintViewModelPluginScript 的 SCRIPT_* 上限)
private const val CONSOLE_MEMORY_LIMIT = 32L * 1024 * 1024
private const val CONSOLE_STACK_LIMIT = 1L * 1024 * 1024
private const val CONSOLE_EVAL_TIMEOUT_MS = 5_000L
private const val CONSOLE_CALL_TIMEOUT_MS = 10_000L
private const val CONSOLE_INPUT_CAP = 64 * 1024
private const val CONSOLE_OUTPUT_CAP = 64 * 1024
private const val CONSOLE_ENTRY_FN = "__reverieConsoleEntry"

/**
 * 未绑定任何脚本插件时的沙盒标识: 纯 JS 可跑, host.invoke 一律 fail-closed 拒绝。
 * 必须是不可能通过 isValidPluginId 的形态, 否则装一个同名插件就能让「不绑定」控制台继承它的全部权限
 */
private const val CONSOLE_SANDBOX_ID = "__console_sandbox__"

/** 可绑定控制台沙盒的脚本插件 (启用且未损坏); host API 权限沿用该插件的授权集 */
internal fun PaintViewModel.pluginConsoleCandidates(): List<InstalledPlugin> =
    installedPlugins.filter { !it.isBroken && it.enabled && it.manifest?.type == PluginType.SCRIPT_JS }

internal fun PaintViewModel.openPluginConsole() {
    if (pluginConsolePluginId == null && !pluginConsoleUnbound) {
        pluginConsolePluginId = pluginConsoleCandidates().firstOrNull()?.id
    }
    pluginConsoleOpen = true
}

internal fun PaintViewModel.closePluginConsole() {
    pluginConsoleOpen = false
}

internal fun PaintViewModel.selectPluginConsolePlugin(id: String?) {
    pluginConsoleUnbound = id == null
    pluginConsolePluginId = id
}

internal fun PaintViewModel.clearPluginConsoleOutput() {
    pluginConsoleOutput = ""
}

/**
 * 在插件同一白名单沙盒里执行控制台输入 (IO 线程发起, JS 工作线程执行)
 *
 * 绑定插件决定 host.invoke 的权限集与文档代际守卫 (不新增任何绕过通道);
 * 未绑定时仅纯 JS 可用。结果/错误追加进输出镜像, 显示上限 64KB
 */
internal fun PaintViewModel.runPluginConsole() {
    // 与脚本运行互斥: 两者共用同一份代际守卫与引擎线程, 并发会互相覆盖授权
    if (!isAppContextReady()) return
    if (pluginConsoleBusy || pluginScriptBusy || pluginWebViewCallActive) {
        showActionToast(R.string.plugin_host_busy)
        return
    }
    val code = pluginConsoleInput
    if (code.isBlank()) return
    if (code.length > CONSOLE_INPUT_CAP) {
        appendPluginConsoleOutput(getString(R.string.plugin_console_too_large))
        return
    }
    val candidates = pluginConsoleCandidates()
    // 显式「不绑定」必须真的不绑定; 绑定插件被停用/卸载时同样按未绑定处理 (fail-closed),
    // 绝不静默改绑到另一个插件 —— 那会让手写 JS 拿到用户没选过的插件的写权限
    val bindId = if (pluginConsoleUnbound) {
        null
    } else {
        pluginConsolePluginId?.takeIf { id -> candidates.any { it.id == id } }
    }
    // 令牌自增: 让任何仍在跑的旧运行立刻失效, 同时对齐代际守卫与事件下限
    val token = beginPluginRun()
    pluginConsoleBusy = true
    viewModelScope.launch(Dispatchers.IO) {
        val runtime = PluginScriptRuntime(bindId ?: CONSOLE_SANDBOX_ID)
        runtime.runToken = token
        val text = try {
            if (!runtime.start(CONSOLE_MEMORY_LIMIT, CONSOLE_STACK_LIMIT)) {
                "cannot create script sandbox"
            } else {
                val evalError = runtime.evalBlocking(consoleWrapperSource(code), "console.js", CONSOLE_EVAL_TIMEOUT_MS)
                evalError ?: formatConsoleEnvelope(runtime.callBlocking(CONSOLE_ENTRY_FN, "{}", CONSOLE_CALL_TIMEOUT_MS))
            }
        } catch (t: Throwable) {
            // 异常不得让控制台忙碌位永久置位 (协程取消由 onCleared 的会话重置兜底, 照常上抛)
            if (t is kotlinx.coroutines.CancellationException) throw t
            PluginDiagnostics.log("console.runException", "err" to t.javaClass.simpleName)
            "console run failed: ${t.javaClass.simpleName}"
        } finally {
            runtime.destroy()
        }
        PluginDiagnostics.log("console.run", "bind" to (bindId ?: "-"), "result" to text.take(200))
        withContext(Dispatchers.Main) {
            // 已被文档重置或新运行取代: 不得清掉新运行的忙碌位
            if (token != pluginScriptRunSeq) return@withContext
            pluginConsoleBusy = false
            appendPluginConsoleOutput(text)
            drainNextPendingSurfaceAction()
        }
    }
}

/**
 * 包装用户代码: 全局作用域直接 eval (函数声明落全局) 并捕获完成值,
 * 再由入口函数决定输出 —— 定义了 main 就 call main({}), 否则 JSON.stringify 完成值
 */
private fun consoleWrapperSource(code: String): String =
    "var __reverieConsoleValue = eval(${JSONObject.quote(code)});\n" +
        "function $CONSOLE_ENTRY_FN() {\n" +
        "    var v = (typeof main === \"function\") ? main({}) : __reverieConsoleValue;\n" +
        "    try { return JSON.stringify(v === undefined ? null : v); }\n" +
        "    catch (e) { return String(v); }\n" +
        "}\n"

/** 沙盒返回的 JSON 信封 → 控制台展示文本 (value 已是 stringify 结果) */
private fun formatConsoleEnvelope(envelope: String): String = try {
    val obj = JSONObject(envelope)
    if (obj.optBoolean("ok", false)) {
        when (val v = obj.opt("value")) {
            null, JSONObject.NULL -> "null"
            is String -> v
            else -> v.toString()
        }
    } else {
        "error: ${obj.optString("error", "unknown")}"
    }
} catch (_: Exception) {
    envelope
}

internal fun PaintViewModel.appendPluginConsoleOutput(text: String) {
    val next = if (pluginConsoleOutput.isEmpty()) text else pluginConsoleOutput + "\n" + text
    pluginConsoleOutput = if (next.length > CONSOLE_OUTPUT_CAP) next.takeLast(CONSOLE_OUTPUT_CAP) else next
}

// ---------------------------------------------------------------- 生命周期

/**
 * 文档切换/新建/返回主页时重置插件会话态 (安装列表是应用级, 不清空)
 * 挂接点: loadProject after / performGoHomeNow / startPainting / onCleared
 */
internal fun PaintViewModel.resetPluginRuntimeState() {
    pluginShortcutsState.pendingHoldReleaseTask = null
    pluginShortcutsState.activePluginHolds.clear()
    pluginListenersState.listenerLastDispatchedMs.clear()
    closePluginForm()
    pluginManagerState.pendingPermissionPromptIds.clear()
    pluginPermissionPrompt = null
    pluginUninstallPrompt = null
    pluginInstallError = null
    pluginDocGeneration++
    NetJobRegistry.cancelAll(this, "document changed")
    JobScheduler.cancelAll("document changed")
    PluginOverlayState.clear()
    PluginPointerTracker.clear()
    pluginInput.reset()
    // 笔画事件缓冲同样跨文档: 不清会让新文档的插件读到上一份文档的笔迹坐标, 且 seq 不复位会让插件保存的 since 静默丢事件
    PluginStrokeEvents.clear()
    // 事件缓冲是应用级: 换文档即清空, 避免上一个文档的事件 (含文件名) 被下一个文档里的插件读到
    PluginEvents.clear()
    // 面板/对话框属于上一个文档的会话, 不带到下一个文档
    pluginManagerOpen = false
    pluginConsoleOpen = false
    closePluginDetail()
    pluginBrushImportBusy = false
    pluginPanelSurfaces = emptyMap()
    releasePluginHomeWidgetSurfaces()
    closePluginDialog()
    clearAllPendingSurfaceActions()
    PluginSurfaceSandbox.destroyAll()
    // 落笔回调 (A1) 的常驻会话同样跨文档: 不作废会让新文档的笔画继续喂上一个文档的脚本与回调名,
    // 且 spec.isStillValid 之外的沙盒内存 (16MiB) 会一直挂着
    PluginStrokeSession.destroy()
    // 落笔前快照的笔刷参数不得跨文档残留 (插件调制的值不能落进新文档的用户笔刷)
    PluginStrokeParamApply.endStroke(this)
    // 协同门控镜像随文档重置刷新 (工具表/选中态在换文档后可能已失效)
    refreshPluginStrokeCapability()
    ModelJobRegistry.cancelAll(this, "plugin runtime reset")
    PluginFileJobs.cancelAll(this, "plugin runtime reset")
    resetPluginScriptState()
    teardownPluginRuntimes()
}

/** Phase 2+ 运行时挂接点: 启停变化时由 PluginRuntimeManager 接管 */
internal fun PaintViewModel.onPluginEnabledChanged(id: String, enabled: Boolean) {
    PluginDiagnostics.log("vm.enabledChanged", "id" to id, "enabled" to enabled)
}

internal fun PaintViewModel.onPluginUninstalled(id: String) {
    PluginDiagnostics.log("vm.uninstalled", "id" to id)
    // 卸载即作废该插件的落笔回调常驻会话 (脚本与回调名已随包消失, 继续派发只会失败到断开)
    PluginStrokeSession.destroyByPlugin(id)
    NetJobRegistry.cancelPlugin(this, id, "plugin uninstalled")
    JobScheduler.cancelPlugin(id, "plugin uninstalled")
    PluginOverlayState.clearIfOwnedBy(id)
    // 响应体落在 filesDir/plugin_net/<id>/, 注册表清理不会删它; 下载的 ONNX 模型落在 filesDir/plugin_models/<id>/
    if (isAppContextReady()) {
        runCatching { java.io.File(appContext.filesDir, "plugin_net/$id").deleteRecursively() }
        PluginHostModel.clearPlugin(appContext, id)
    }
}

/** 覆盖升级后清理被移除/改名条目的置顶、面板位置/折叠态及快捷键绑定 (保留仍存在的条目与其他插件数据) */
private fun PaintViewModel.pruneUpgradedPluginEntries(plugin: InstalledPlugin) {
    val upgradedId = plugin.id
    val manifest = plugin.manifest
    val mainId = QuickActionCatalog.pluginQuickActionId(upgradedId)
    val pluginPrefix = "plugin:$upgradedId:"
    val panelPrefix = "panel:$upgradedId:"

    val validPinned = HashSet<String>()
    val validPanelKeys = HashSet<String>()
    if (manifest != null && !plugin.isBroken) {
        when (manifest.type) {
            PluginType.SCRIPT_JS -> {
                validPinned.add(mainId)
                manifest.actions.forEach { action ->
                    validPinned.add(QuickActionCatalog.pluginQuickActionId(upgradedId, action.id))
                }
                if (PluginPermission.LAYER_WRITE in manifest.permissions) {
                    manifest.tools.forEach { tool ->
                        validPinned.add(pluginToolKey(upgradedId, tool.id))
                        validPinned.add(
                            QuickActionCatalog.pluginQuickActionId(
                                upgradedId,
                                "$PLUGIN_SHORTCUT_KIND_TOOL:${tool.id}",
                            ),
                        )
                    }
                }
                manifest.panels.forEach { panel ->
                    val panelKey = pluginPanelKey(upgradedId, panel.id)
                    validPanelKeys.add(panelKey)
                    validPinned.add(panelKey)
                    validPinned.add(
                        QuickActionCatalog.pluginQuickActionId(
                            upgradedId,
                            "$PLUGIN_SHORTCUT_KIND_PANEL:${panel.id}",
                        ),
                    )
                }
                manifest.dialogs.forEach { dialog ->
                    validPinned.add(
                        QuickActionCatalog.pluginQuickActionId(
                            upgradedId,
                            "$PLUGIN_SHORTCUT_KIND_DIALOG:${dialog.id}",
                        ),
                    )
                }
            }

            PluginType.FILTER_SHADER, PluginType.PIXEL_WASM -> {
                if (PluginPermission.LAYER_WRITE in manifest.permissions) {
                    validPinned.add(mainId)
                }
            }

            PluginType.RESOURCE_PACK -> Unit
        }
    }
    val cleanedPinned = pinnedPluginEntries.filter { key ->
        val belongs = key == mainId || key.startsWith(pluginPrefix) || key.startsWith(panelPrefix)
        !belongs || key in validPinned
    }
    if (cleanedPinned.size != pinnedPluginEntries.size) {
        savePinnedPluginEntries(cleanedPinned)
    }

    if (pluginPanelPositions.isEmpty() && pluginPanelCollapsed.isEmpty()) {
        loadPluginPanelState()
    }
    val activePanelKeys = if (plugin.enabled && !plugin.isBroken) {
        pluginPanels.asSequence().filter { it.pluginId == upgradedId }.map { it.key }.toSet()
    } else {
        validPanelKeys
    }
    val cleanedPositions = pluginPanelPositions.filterKeys { k ->
        !k.startsWith(panelPrefix) || k in activePanelKeys
    }
    val cleanedCollapsed = pluginPanelCollapsed.filterTo(HashSet()) { k ->
        !k.startsWith(panelPrefix) || k in activePanelKeys
    }
    if (cleanedPositions.size != pluginPanelPositions.size || cleanedCollapsed.size != pluginPanelCollapsed.size) {
        pluginPanelPositions = cleanedPositions
        pluginPanelCollapsed = cleanedCollapsed
        persistPluginPanelState()
    }

    if (pruneUpgradedPluginShortcuts(plugin)) {
        syncPluginShortcuts()
    }
}

internal fun PaintViewModel.teardownPluginRuntimes() {
    teardownPluginFilterSession()
}

/** 每个 ViewModel 独立持有，扩展属性只转发访问。 */
internal class PluginManagerState {
    var pluginManagerOpen: Boolean by mutableStateOf(false)
    var installedPlugins: List<InstalledPlugin> by mutableStateOf(emptyList())
    var pluginIcons: Map<String, Bitmap> by mutableStateOf(emptyMap())
    var pluginTexts: Map<String, PluginLocalizedText> by mutableStateOf(emptyMap())
    var pluginImportBusy: Boolean by mutableStateOf(false)
    var pluginInstallError: PluginInstallFailure? by mutableStateOf(null)
    var pluginPermissionPrompt: InstalledPlugin? by mutableStateOf(null)
    var pluginUninstallPrompt: InstalledPlugin? by mutableStateOf(null)
    var pluginDetailId: String? by mutableStateOf(null)
    var pluginDetailReadme: String? by mutableStateOf(null)
    var pluginDetailReadmeLoading: Boolean by mutableStateOf(false)
    var pluginLogOpen: Boolean by mutableStateOf(false)
    var pluginLogText: String by mutableStateOf("")
    var pluginBrushImportBusy: Boolean by mutableStateOf(false)
    var pluginUpgradeRevision: Int by mutableIntStateOf(0)
    var pluginConsoleOpen: Boolean by mutableStateOf(false)
    var pluginConsoleInput: String by mutableStateOf("")
    var pluginConsoleOutput: String by mutableStateOf("")
    var pluginConsoleBusy: Boolean by mutableStateOf(false)
    var pluginConsolePluginId: String? by mutableStateOf(null)
    var pluginConsoleUnbound: Boolean by mutableStateOf(false)
    var pluginFormPluginId: String? by mutableStateOf(null)
    var pluginFormStoreId: String? by mutableStateOf(null)
    var pluginFormDialogId: String? by mutableStateOf(null)
    var pluginFormSchema: PluginParamSchema by mutableStateOf(PluginParamSchema.EMPTY)
    var pluginFormValues: Map<String, PluginParamValue> by mutableStateOf(emptyMap())
    val pendingPermissionPromptIds = ArrayDeque<String>()
    var pluginDetailLoadSeq = 0L
    var pluginRefreshSeq = 0L
    var pluginFormLoadingStoreId: String? = null
    var pluginFormLoadSeq = 0L
    val pluginParamPersistRunnables = HashMap<String, Runnable>()
}
