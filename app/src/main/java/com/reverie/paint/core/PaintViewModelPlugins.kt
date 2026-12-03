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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.reverie.paint.BuildConfig
import com.reverie.paint.R
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.core.plugin.PluginDiagnostics
import com.reverie.paint.core.plugin.PluginInstallErrorCode
import com.reverie.paint.core.plugin.PluginInstallResult
import com.reverie.paint.core.plugin.PluginLocalization
import com.reverie.paint.core.plugin.PluginLocalizedText
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.model.plugin.PluginPalettePack
import com.reverie.paint.model.plugin.PluginParamSchema
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 安装失败镜像 (UI 按 code 映射本地化文案) */
data class PluginInstallFailure(val code: PluginInstallErrorCode, val detail: String?)

// ---------------------------------------------------------------- 状态镜像

internal var PaintViewModel.pluginManagerOpen: Boolean by mutableStateOf(false)
internal var PaintViewModel.installedPlugins: List<InstalledPlugin> by mutableStateOf(emptyList())
internal var PaintViewModel.pluginIcons: Map<String, Bitmap> by mutableStateOf(emptyMap())
internal var PaintViewModel.pluginTexts: Map<String, PluginLocalizedText> by mutableStateOf(emptyMap())
internal var PaintViewModel.pluginImportBusy: Boolean by mutableStateOf(false)
internal var PaintViewModel.pluginInstallError: PluginInstallFailure? by mutableStateOf(null)
internal var PaintViewModel.pluginPermissionPrompt: InstalledPlugin? by mutableStateOf(null)
internal var PaintViewModel.pluginUninstallPrompt: InstalledPlugin? by mutableStateOf(null)
internal var PaintViewModel.pluginDetailId: String? by mutableStateOf(null)
internal var PaintViewModel.pluginLogOpen: Boolean by mutableStateOf(false)
internal var PaintViewModel.pluginLogText: String by mutableStateOf("")

/** 当前打开的声明式参数表单 (插件 id + schema + 用户值) */
internal var PaintViewModel.pluginFormPluginId: String? by mutableStateOf(null)
internal var PaintViewModel.pluginFormSchema: PluginParamSchema by mutableStateOf(PluginParamSchema.EMPTY)
internal var PaintViewModel.pluginFormValues: Map<String, PluginParamValue> by mutableStateOf(emptyMap())

// ---------------------------------------------------------------- 扫描与导入

internal fun PaintViewModel.refreshInstalledPlugins() {
    if (!isAppContextReady()) return
    viewModelScope.launch(Dispatchers.IO) {
        PluginDiagnostics.init(appContext.filesDir)
        val list = PluginRepository.scan(appContext, prefs)
        val icons = loadPluginIcons(list)
        val texts = loadPluginTexts(list)
        withContext(Dispatchers.Main) {
            installedPlugins = list
            pluginIcons = icons
            pluginTexts = texts
            syncPluginQuickActions()
        }
    }
}

private fun PaintViewModel.loadPluginIcons(list: List<InstalledPlugin>): Map<String, Bitmap> {
    val result = HashMap<String, Bitmap>()
    for (p in list) {
        if (p.isBroken) continue
        PluginRepository.loadIcon(p, 96)?.let { result[p.id] = it }
    }
    return result
}

private fun PaintViewModel.loadPluginTexts(list: List<InstalledPlugin>): Map<String, PluginLocalizedText> {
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
            pluginImportBusy = false
            installedPlugins = list
            pluginIcons = icons
            pluginTexts = texts
            syncPluginQuickActions()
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
    PluginRepository.setEnabled(prefs, id, enabled)
    installedPlugins = installedPlugins.map { if (it.id == id) it.copy(enabled = enabled) else it }
    if (!enabled) {
        if (pluginFilterSession?.pluginId == id) cancelPluginFilter()
        if (activePluginToolId == id) activePluginToolId = null
    }
    syncPluginQuickActions()
    onPluginEnabledChanged(id, enabled)
}

/** 用户在权限确认对话框点「同意并启用」 */
internal fun PaintViewModel.confirmPluginPermissions(id: String) {
    if (!isAppContextReady()) return
    val plugin = installedPlugins.find { it.id == id } ?: return
    val manifest = plugin.manifest ?: return
    PluginRepository.grantPermissions(prefs, id, manifest.permissions)
    PluginRepository.setEnabled(prefs, id, true)
    installedPlugins = installedPlugins.map {
        if (it.id == id) it.copy(enabled = true, granted = manifest.permissions) else it
    }
    pluginPermissionPrompt = null
    syncPluginQuickActions()
    onPluginEnabledChanged(id, true)
    showActionToast(R.string.plugin_enabled_toast, null, plugin.displayName)
}

internal fun PaintViewModel.requestUninstallPlugin(id: String) {
    pluginUninstallPrompt = installedPlugins.find { it.id == id }
}

internal fun PaintViewModel.confirmUninstallPlugin(id: String) {
    pluginUninstallPrompt = null
    if (!isAppContextReady()) return
    if (pluginFilterSession?.pluginId == id) cancelPluginFilter()
    if (activePluginToolId == id) activePluginToolId = null
    onPluginUninstalled(id)
    viewModelScope.launch(Dispatchers.IO) {
        PluginRepository.uninstall(appContext, prefs, id)
        val list = PluginRepository.scan(appContext, prefs)
        val icons = loadPluginIcons(list)
        val texts = loadPluginTexts(list)
        withContext(Dispatchers.Main) {
            installedPlugins = list
            pluginIcons = icons
            pluginTexts = texts
            syncPluginQuickActions()
            if (pluginFormPluginId == id) closePluginForm()
            if (pluginDetailId == id) pluginDetailId = null
        }
    }
}

// ---------------------------------------------------------------- 声明式参数表单

internal fun PaintViewModel.openPluginForm(id: String) {
    if (!isAppContextReady()) return
    val plugin = installedPlugins.find { it.id == id } ?: return
    viewModelScope.launch(Dispatchers.IO) {
        val schema = PluginRepository.loadParams(plugin)
        val values = PluginRepository.loadParamValues(prefs, plugin, schema)
        withContext(Dispatchers.Main) {
            pluginFormPluginId = id
            pluginFormSchema = schema
            pluginFormValues = values
        }
    }
}

internal fun PaintViewModel.updatePluginFormValue(key: String, value: PluginParamValue) {
    val id = pluginFormPluginId ?: return
    val def = pluginFormSchema.byKey[key] ?: return
    val next = pluginFormValues + (key to def.coerce(value))
    pluginFormValues = next
    schedulePluginParamPersist(id, next)
}

/** 滑块拖动期高频改值, 落盘做 400ms 防抖, 关闭表单时立即冲刷 */
private var pluginParamPersistRunnable: Runnable? = null

private fun PaintViewModel.schedulePluginParamPersist(id: String, values: Map<String, PluginParamValue>) {
    if (!isAppContextReady()) return
    pluginParamPersistRunnable?.let { mainHandler.removeCallbacks(it) }
    val r = Runnable {
        pluginParamPersistRunnable = null
        if (isAppContextReady()) PluginRepository.saveParamValues(prefs, id, values)
    }
    pluginParamPersistRunnable = r
    mainHandler.postDelayed(r, 400)
}

internal fun PaintViewModel.resetPluginFormValues() {
    val id = pluginFormPluginId ?: return
    val defaults = pluginFormSchema.defaultValues()
    pluginFormValues = defaults
    pluginParamPersistRunnable?.let { mainHandler.removeCallbacks(it) }
    pluginParamPersistRunnable = null
    if (isAppContextReady()) {
        PluginRepository.saveParamValues(prefs, id, defaults)
    }
}

internal fun PaintViewModel.closePluginForm() {
    val id = pluginFormPluginId
    if (id != null) {
        pluginParamPersistRunnable?.let { mainHandler.removeCallbacks(it) }
        pluginParamPersistRunnable = null
        if (isAppContextReady()) {
            PluginRepository.saveParamValues(prefs, id, pluginFormValues)
        }
    }
    pluginFormPluginId = null
    pluginFormSchema = PluginParamSchema.EMPTY
    pluginFormValues = emptyMap()
}

// ---------------------------------------------------------------- 资源包色板导入

/**
 * RESOURCE_PACK 插件: 解析包内色板文件并写入用户色板 (需 PALETTE_WRITE 已授权)
 */
internal fun PaintViewModel.importPluginPalette(id: String) {
    if (!isAppContextReady()) return
    val plugin = installedPlugins.find { it.id == id } ?: return
    val manifest = plugin.manifest ?: return
    if (manifest.type != PluginType.RESOURCE_PACK) return
    if (PluginPermission.PALETTE_WRITE !in plugin.granted) {
        pluginPermissionPrompt = plugin
        return
    }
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
            showActionToast(R.string.plugin_palette_imported, null, palettes.size)
        }
    }
}

// ---------------------------------------------------------------- 日志

internal fun PaintViewModel.openPluginLog() {
    pluginLogText = PluginDiagnostics.tail()
    pluginLogOpen = true
}

internal fun PaintViewModel.clearPluginLog() {
    PluginDiagnostics.clear()
    pluginLogText = ""
}

// ---------------------------------------------------------------- 生命周期

/**
 * 文档切换/新建/返回主页时重置插件会话态 (安装列表是应用级, 不清空)
 * 挂接点: loadProject after / performGoHomeNow / startPainting / onCleared
 */
internal fun PaintViewModel.resetPluginRuntimeState() {
    closePluginForm()
    pluginPermissionPrompt = null
    pluginUninstallPrompt = null
    pluginInstallError = null
    pluginDocGeneration++
    resetPluginScriptState()
    teardownPluginRuntimes()
}

/** Phase 2+ 运行时挂接点: 启停变化时由 PluginRuntimeManager 接管 */
internal fun PaintViewModel.onPluginEnabledChanged(id: String, enabled: Boolean) {
    PluginDiagnostics.log("vm.enabledChanged", "id" to id, "enabled" to enabled)
}

internal fun PaintViewModel.onPluginUninstalled(id: String) {
    PluginDiagnostics.log("vm.uninstalled", "id" to id)
}

internal fun PaintViewModel.teardownPluginRuntimes() {
    teardownPluginFilterSession()
}