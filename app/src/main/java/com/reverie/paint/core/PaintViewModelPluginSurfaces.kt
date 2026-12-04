/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PaintViewModelPluginSurfaces.kt - 插件控件树面板与对话框 (ViewModel partial, AGENTS.md §6)
 *
 * 无状态重入协议: 宿主只保存每个面板/对话框的 opaque state 与当前控件树; 每次打开或控件交互都以
 * {surface, id, action, value, state} 重新调用插件入口, 脚本返回 {tree, state}。
 * 好处: 不需要常驻沙盒, 直接复用既有的运行令牌/超时/忙碌位; 代价: 每次交互跑一次沙盒 (几十毫秒)。
 *
 * 面板内容形态: 声明了 params 的面板用声明式参数表单 (见 PaintViewModelPluginPanels);
 * 没声明 params 的面板由脚本渲染控件树 (本文件)。
 */
package com.reverie.paint.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.core.plugin.PluginDiagnostics
import com.reverie.paint.core.plugin.PluginHostBridge
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.core.plugin.PluginSurfaceSandbox
import com.reverie.paint.model.plugin.PluginWidgetTree
import com.reverie.paint.model.plugin.PluginWidgetTreeParser
import com.reverie.paint.model.plugin.PluginWidgetTreeResult
import com.reverie.paint.model.plugin.PluginType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val SURFACE_PANEL = "panel"
private const val SURFACE_DIALOG = "dialog"
private const val SURFACE_CALL_TIMEOUT_MS = 10_000L

private class PendingSurfaceAction(
    val isDialog: Boolean,
    val key: String,
    val actionId: String,
    val value: Any?,
)

private var pendingSurfaceAction: PendingSurfaceAction? = null

/** 对话框「确定」按钮下发给脚本的 action id */
internal const val PLUGIN_SURFACE_ACTION_CONFIRM = "__confirm__"

/** 一个面板/对话框的宿主侧状态: 当前控件树 + 脚本自己维护的 opaque state + 错误描述 */
internal data class PluginSurfaceState(
    val tree: PluginWidgetTree?,
    val stateJson: String,
    val error: String?,
)

/** 一个已注册的插件对话框 (manifest dialogs[] 的一条) */
internal data class PluginDialogEntry(
    val key: String,
    val pluginId: String,
    val dialogId: String,
    val name: String,
    val entry: String,
    val paramsPath: String?,
    val htmlPath: String? = null,
    val width: Int? = null,
    val height: Int? = null,
)

/** 当前打开的插件对话框会话 (同时只允许一个) */
internal data class PluginDialogSession(
    val key: String,
    val pluginId: String,
    val dialogId: String,
    val name: String,
    val entry: String,
    val surface: PluginSurfaceState,
    val htmlPath: String? = null,
    val width: Int? = null,
    val height: Int? = null,
)

internal fun pluginDialogKey(pluginId: String, dialogId: String): String = "dialog:$pluginId:$dialogId"

internal var PaintViewModel.pluginDialogs: List<PluginDialogEntry> by mutableStateOf(emptyList())
internal var PaintViewModel.pluginPanelSurfaces: Map<String, PluginSurfaceState> by mutableStateOf(emptyMap())
internal var PaintViewModel.pluginDialogSession: PluginDialogSession? by mutableStateOf(null)

/** 面板是否走沙盒 WebView HTML UI */
internal fun pluginPanelUsesHtml(entry: PluginPanelEntry): Boolean = entry.htmlPath != null

/** 面板是否由脚本渲染控件树: 非 HTML 且没声明自己的 params 就走控件树 */
internal fun pluginPanelUsesWidgets(entry: PluginPanelEntry): Boolean =
    entry.htmlPath == null && entry.paramsPath == null

/** 按已安装插件重建对话框表 (安装/启停/卸载后调用) */
internal fun PaintViewModel.syncPluginDialogs() {
    val list = ArrayList<PluginDialogEntry>()
    for (p in installedPlugins) {
        if (p.isBroken || !p.enabled) continue
        val manifest = p.manifest ?: continue
        if (manifest.type != PluginType.SCRIPT_JS) continue
        for (d in manifest.dialogs) {
            list.add(
                PluginDialogEntry(
                    key = pluginDialogKey(p.id, d.id),
                    pluginId = p.id,
                    dialogId = d.id,
                    name = d.name,
                    entry = d.entry,
                    paramsPath = d.paramsPath,
                    htmlPath = d.htmlPath,
                    width = d.width,
                    height = d.height,
                ),
            )
        }
    }
    pluginDialogs = list
    // 已失效的对话框直接关掉并清理常驻沙盒
    val valid = list.map { it.key }.toSet()
    val cur = pluginDialogSession
    if (cur != null && cur.key !in valid) {
        PluginSurfaceSandbox.destroy(cur.key)
        pluginDialogSession = null
    }
}

private fun parsePluginSurfaceEnvelope(envelope: String, prevState: String): PluginSurfaceState {
    val obj = runCatching { JSONObject(envelope) }.getOrNull()
        ?: return PluginSurfaceState(null, prevState, "bad envelope")
    if (!obj.optBoolean("ok", false)) {
        return PluginSurfaceState(null, prevState, obj.optString("error", "script failed"))
    }
    val value = obj.opt("value") as? JSONObject
        ?: return PluginSurfaceState(null, prevState, "surface result must be an object")
    val treeJson = value.optJSONObject("tree")?.toString()
        ?: return PluginSurfaceState(null, prevState, "missing tree")
    val nextState = (value.opt("state") as? JSONObject)?.toString() ?: prevState
    return when (val r = PluginWidgetTreeParser.parse(treeJson)) {
        is PluginWidgetTreeResult.Ok -> PluginSurfaceState(r.tree, nextState, null)
        is PluginWidgetTreeResult.Err -> PluginSurfaceState(null, nextState, "tree invalid: ${r.code}")
    }
}

private fun PaintViewModel.runPluginSurface(
    surfaceKey: String,
    pluginId: String,
    entry: String,
    surface: String,
    surfaceId: String,
    action: String?,
    value: Any?,
    stateJson: String,
    onDone: (PluginSurfaceState) -> Unit,
) {
    if (!isAppContextReady() || pluginScriptBusy || pluginConsoleBusy) return
    val plugin = installedPlugins.find { it.id == pluginId } ?: return
    val manifest = plugin.manifest ?: return
    if (manifest.type != PluginType.SCRIPT_JS || !plugin.enabled) return
    if (plugin.needsPermissionConfirm) {
        pluginPermissionPrompt = plugin
        return
    }
    val scriptPath = manifest.scriptPath ?: return

    val params = JSONObject()
        .put("surface", surface)
        .put("id", surfaceId)
        .put("action", action ?: JSONObject.NULL)
        .put("value", value ?: JSONObject.NULL)
        .put("state", runCatching { JSONObject(stateJson.ifBlank { "{}" }) }.getOrElse { JSONObject() })
    val paramsJson = params.toString()

    pluginScriptBusy = true
    val token = beginPluginRun()
    viewModelScope.launch(Dispatchers.IO) {
        val envelope = try {
            PluginSurfaceSandbox.call(
                surfaceKey = surfaceKey,
                pluginId = pluginId,
                scriptPath = scriptPath,
                sourceProvider = { PluginRepository.readEntryText(plugin, scriptPath, 256L * 1024) },
                entry = entry,
                paramsJson = paramsJson,
                runToken = token,
                timeoutMs = SURFACE_CALL_TIMEOUT_MS,
            )
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            PluginDiagnostics.log("surface.runException", "id" to pluginId, "err" to t.javaClass.simpleName)
            PluginHostBridge.error("surface run failed: ${t.javaClass.simpleName}")
        }
        withContext(Dispatchers.Main) {
            if (token != pluginScriptRunSeq) return@withContext
            pluginScriptBusy = false
            onDone(parsePluginSurfaceEnvelope(envelope, stateJson))
            // 拖拽合流: 期间若有最新待处理动作 (如松手 end), 立即补发一次
            val pending = pendingSurfaceAction
            pendingSurfaceAction = null
            if (pending != null) {
                if (pending.isDialog && pluginDialogSession?.key == pending.key) {
                    dispatchPluginDialogAction(pending.actionId, pending.value)
                } else if (!pending.isDialog && pending.key in openPluginPanelKeys) {
                    dispatchPluginPanelSurfaceAction(pending.key, pending.actionId, pending.value)
                }
            }
        }
    }
}

internal fun PaintViewModel.refreshPluginPanelSurface(key: String) {
    val entry = pluginPanels.firstOrNull { it.key == key } ?: return
    if (!pluginPanelUsesWidgets(entry)) return
    val prev = pluginPanelSurfaces[key]?.stateJson ?: "{}"
    runPluginSurface(key, entry.pluginId, entry.entry, SURFACE_PANEL, entry.panelId, null, null, prev) { st ->
        pluginPanelSurfaces = pluginPanelSurfaces + (key to st)
    }
}

internal fun PaintViewModel.dispatchPluginPanelSurfaceAction(key: String, actionId: String, value: Any?) {
    val entry = pluginPanels.firstOrNull { it.key == key } ?: return
    if (!pluginPanelUsesWidgets(entry)) return
    if (pluginScriptBusy || pluginConsoleBusy) {
        pendingSurfaceAction = PendingSurfaceAction(isDialog = false, key = key, actionId = actionId, value = value)
        return
    }
    val prev = pluginPanelSurfaces[key]?.stateJson ?: "{}"
    runPluginSurface(key, entry.pluginId, entry.entry, SURFACE_PANEL, entry.panelId, actionId, value, prev) { st ->
        pluginPanelSurfaces = pluginPanelSurfaces + (key to st)
    }
}

internal fun PaintViewModel.openPluginDialog(key: String) {
    val entry = pluginDialogs.firstOrNull { it.key == key } ?: return
    pluginDialogSession?.let { prev ->
        if (prev.key != key) PluginSurfaceSandbox.destroy(prev.key)
    }
    pluginDialogSession = PluginDialogSession(
        key = entry.key,
        pluginId = entry.pluginId,
        dialogId = entry.dialogId,
        name = entry.name,
        entry = entry.entry,
        surface = PluginSurfaceState(null, "{}", null),
        htmlPath = entry.htmlPath,
        width = entry.width,
        height = entry.height,
    )
    if (entry.htmlPath != null) return
    runPluginSurface(entry.key, entry.pluginId, entry.entry, SURFACE_DIALOG, entry.dialogId, null, null, "{}") { st ->
        val cur = pluginDialogSession ?: return@runPluginSurface
        if (cur.key != key) return@runPluginSurface
        pluginDialogSession = cur.copy(surface = st)
    }
}

internal fun PaintViewModel.closePluginDialog() {
    val cur = pluginDialogSession
    if (cur != null) {
        if (pendingSurfaceAction?.isDialog == true && pendingSurfaceAction?.key == cur.key) {
            pendingSurfaceAction = null
        }
        PluginSurfaceSandbox.destroy(cur.key)
    }
    pluginDialogSession = null
}

internal fun PaintViewModel.dispatchPluginDialogAction(actionId: String, value: Any?) {
    val cur = pluginDialogSession ?: return
    if (pluginScriptBusy || pluginConsoleBusy) {
        pendingSurfaceAction = PendingSurfaceAction(isDialog = true, key = cur.key, actionId = actionId, value = value)
        return
    }
    runPluginSurface(cur.key, cur.pluginId, cur.entry, SURFACE_DIALOG, cur.dialogId, actionId, value, cur.surface.stateJson) { st ->
        val now = pluginDialogSession ?: return@runPluginSurface
        if (now.key != cur.key) return@runPluginSurface
        pluginDialogSession = now.copy(surface = st)
    }
}

internal fun PaintViewModel.confirmPluginDialog() {
    dispatchPluginDialogAction(PLUGIN_SURFACE_ACTION_CONFIRM, null)
}
