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

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.reverie.paint.core.plugin.PluginDiagnostics
import com.reverie.paint.core.plugin.PluginHostBridge
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.core.plugin.PluginSurfaceSandbox
import com.reverie.paint.model.plugin.PluginParamValue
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
private const val MAX_PENDING_SURFACE_ACTIONS = 8

internal const val PENDING_SURFACE_PANEL = 0
internal const val PENDING_SURFACE_DIALOG = 1
internal const val PENDING_SURFACE_SETTINGS = 2
internal const val PENDING_SURFACE_HOME_WIDGET = 3

internal class PendingSurfaceAction(
    val kind: Int,
    val key: String,
    val actionId: String?,
    val value: Any?,
    val pluginId: String = "",
)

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
    val iconPath: String? = null,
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
    val iconPath: String? = null,
    val paramsPath: String? = null,
    val htmlPath: String? = null,
    val width: Int? = null,
    val height: Int? = null,
)

internal fun pluginDialogKey(pluginId: String, dialogId: String): String = "dialog:$pluginId:$dialogId"

internal var PaintViewModel.pluginDialogs: List<PluginDialogEntry>
    get() = pluginSurfacesState.pluginDialogs
    set(value) { pluginSurfacesState.pluginDialogs = value }
internal var PaintViewModel.pluginPanelSurfaces: Map<String, PluginSurfaceState>
    get() = pluginSurfacesState.pluginPanelSurfaces
    set(value) { pluginSurfacesState.pluginPanelSurfaces = value }
internal var PaintViewModel.pluginDialogSession: PluginDialogSession?
    get() = pluginSurfacesState.pluginDialogSession
    set(value) { pluginSurfacesState.pluginDialogSession = value }
internal var PaintViewModel.pluginDialogParams: PluginPanelParams?
    get() = pluginSurfacesState.pluginDialogParams
    set(value) { pluginSurfacesState.pluginDialogParams = value }
internal var PaintViewModel.pluginDialogIcon: Bitmap?
    get() = pluginSurfacesState.pluginDialogIcon
    set(value) { pluginSurfacesState.pluginDialogIcon = value }

/** 面板是否走沙盒 WebView HTML UI */
internal fun pluginPanelUsesHtml(entry: PluginPanelEntry): Boolean = entry.htmlPath != null

/** 面板是否由脚本渲染控件树: 非 HTML 且没声明自己的 params 就走控件树 */
internal fun pluginPanelUsesWidgets(entry: PluginPanelEntry): Boolean =
    entry.htmlPath == null && entry.paramsPath == null

private fun PaintViewModel.enqueuePendingSurfaceAction(action: PendingSurfaceAction) {
    val queue = pluginSurfacesState.pendingSurfaceActions
    if (action.key !in queue && queue.size >= MAX_PENDING_SURFACE_ACTIONS) {
        val oldest = queue.keys.firstOrNull()
        if (oldest != null) queue.remove(oldest)
    }
    queue[action.key] = action
    pluginSurfacesState.hasPendingSurfaceActions = true
}

internal fun PaintViewModel.enqueuePendingSurfaceActionByKind(
    kind: Int,
    key: String,
    actionId: String?,
    value: Any?,
    pluginId: String = "",
) {
    enqueuePendingSurfaceAction(PendingSurfaceAction(kind, key, actionId, value, pluginId))
}

internal fun PaintViewModel.clearPendingSurfaceAction(key: String) {
    pluginSurfacesState.pendingSurfaceActions.remove(key)
    pluginSurfacesState.hasPendingSurfaceActions = pluginSurfacesState.pendingSurfaceActions.isNotEmpty()
}

internal fun PaintViewModel.clearPendingSurfaceActionsByPlugin(pluginId: String) {
    val panelPrefix = "panel:$pluginId:"
    val dialogPrefix = "dialog:$pluginId:"
    val homeWidgetPrefix = "home_widget:$pluginId:"
    val settingsKey = pluginSettingsSurfaceKey(pluginId)
    val iter = pluginSurfacesState.pendingSurfaceActions.keys.iterator()
    while (iter.hasNext()) {
        val k = iter.next()
        if (k.startsWith(panelPrefix) || k.startsWith(dialogPrefix) ||
            k.startsWith(homeWidgetPrefix) || k == settingsKey
        ) {
            iter.remove()
        }
    }
    pluginSurfacesState.hasPendingSurfaceActions = pluginSurfacesState.pendingSurfaceActions.isNotEmpty()
}

internal fun PaintViewModel.clearAllPendingSurfaceActions() {
    pluginSurfacesState.pendingSurfaceActions.clear()
    pluginSurfacesState.hasPendingSurfaceActions = false
}

/** 按已安装插件重建对话框表 (安装/启停/卸载后调用) */
internal fun PaintViewModel.syncPluginDialogs() {
    val list = ArrayList<PluginDialogEntry>()
    for (p in installedPlugins) {
        if (p.isBroken || !p.enabled) continue
        val manifest = p.manifest ?: continue
        if (manifest.type != PluginType.SCRIPT_JS) continue
        val texts = pluginTexts[p.id]
        for (d in manifest.dialogs) {
            list.add(
                PluginDialogEntry(
                    key = pluginDialogKey(p.id, d.id),
                    pluginId = p.id,
                    dialogId = d.id,
                    name = texts?.dialogNames?.get(d.id) ?: d.name,
                    entry = d.entry,
                    iconPath = d.iconPath,
                    paramsPath = d.paramsPath,
                    htmlPath = d.htmlPath,
                    width = d.width,
                    height = d.height,
                ),
            )
        }
    }
    pluginDialogs = list
    // 已失效的对话框直接关掉并清理常驻沙盒与异步载入状态
    val valid = list.map { it.key }.toSet()
    val cur = pluginDialogSession
    if (cur != null && cur.key !in valid) {
        closePluginDialog()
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

internal fun PaintViewModel.isSurfaceHostBusy(): Boolean =
    pluginScriptBusy || pluginConsoleBusy || pluginWebViewCallActive

internal fun PaintViewModel.runPluginSurface(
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
    if (pluginWebViewCallActive) return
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
            // 排空队列里的下一条有效待处理刷新/交互 (双面板并发初始化 + 拖拽合流)
            drainNextPendingSurfaceAction()
        }
    }
}

/**
 * 排空排队中的面板/对话框刷新与交互。
 *
 * 除了 surface 调用自己的收尾, 脚本/控制台运行结束时也必须调用一次:
 * 脚本里 `host.invoke("dialog.open")` 时脚本自己正忙, 初始刷新只能入队,
 * 而那一刻没有任何在途 surface 调用会来排空它 —— 不补这一下对话框会永远停在"加载中"。
 */
internal fun PaintViewModel.drainNextPendingSurfaceAction() {
    if (isSurfaceHostBusy() || pluginPermissionPrompt != null) return
    try {
        while (pluginSurfacesState.pendingSurfaceActions.isNotEmpty()) {
            val iter = pluginSurfacesState.pendingSurfaceActions.entries.iterator()
            val pending = iter.next().value
            iter.remove()
            when (pending.kind) {
                PENDING_SURFACE_DIALOG -> {
                    if (pluginDialogSession?.key != pending.key) continue
                    if (pending.actionId == null) {
                        refreshPluginDialogSurface(pending.key)
                    } else {
                        dispatchPluginDialogAction(pending.actionId, pending.value)
                    }
                }
                PENDING_SURFACE_SETTINGS -> {
                    if (pluginDetailId != pending.pluginId) continue
                    if (pending.actionId == null) {
                        refreshPluginSettingsSurface(pending.pluginId)
                    } else {
                        dispatchPluginSettingsSurfaceAction(pending.pluginId, pending.actionId, pending.value)
                    }
                }
                PENDING_SURFACE_HOME_WIDGET -> {
                    if (!isPluginHomeWidgetHostActive()) continue
                    if (pluginHomeWidgets.none { it.key == pending.key }) continue
                    if (pending.actionId == null) {
                        refreshPluginHomeWidgetSurface(pending.key, force = true)
                    } else {
                        dispatchPluginHomeWidgetAction(pending.key, pending.actionId, pending.value)
                    }
                }
                else -> {
                    if (pending.key !in openPluginPanelKeys) continue
                    if (pending.actionId == null) {
                        refreshPluginPanelSurface(pending.key)
                    } else {
                        dispatchPluginPanelSurfaceAction(pending.key, pending.actionId, pending.value)
                    }
                }
            }
            if (isSurfaceHostBusy() || pluginPermissionPrompt != null) return
        }
    } finally {
        pluginSurfacesState.hasPendingSurfaceActions = pluginSurfacesState.pendingSurfaceActions.isNotEmpty()
    }
}

internal fun PaintViewModel.refreshPluginPanelSurface(key: String) {
    val entry = pluginPanels.firstOrNull { it.key == key } ?: return
    if (!pluginPanelUsesWidgets(entry)) return
    if (isSurfaceHostBusy()) {
        enqueuePendingSurfaceAction(PendingSurfaceAction(PENDING_SURFACE_PANEL, key, null, null))
        return
    }
    val prev = pluginPanelSurfaces[key]?.stateJson ?: "{}"
    runPluginSurface(key, entry.pluginId, entry.entry, SURFACE_PANEL, entry.panelId, null, null, prev) { st ->
        pluginPanelSurfaces = pluginPanelSurfaces + (key to st)
        st.tree?.collapsedStatus?.let { status ->
            setPluginPanelStatus(key, status)
        }
    }
}

internal fun PaintViewModel.dispatchPluginPanelSurfaceAction(key: String, actionId: String, value: Any?) {
    val entry = pluginPanels.firstOrNull { it.key == key } ?: return
    if (!pluginPanelUsesWidgets(entry)) return
    if (isSurfaceHostBusy()) {
        enqueuePendingSurfaceAction(PendingSurfaceAction(PENDING_SURFACE_PANEL, key, actionId, value))
        return
    }
    val prev = pluginPanelSurfaces[key]?.stateJson ?: "{}"
    runPluginSurface(key, entry.pluginId, entry.entry, SURFACE_PANEL, entry.panelId, actionId, value, prev) { st ->
        pluginPanelSurfaces = pluginPanelSurfaces + (key to st)
        st.tree?.collapsedStatus?.let { status ->
            setPluginPanelStatus(key, status)
        }
    }
}

private fun PaintViewModel.refreshPluginDialogSurface(key: String) {
    val cur = pluginDialogSession ?: return
    if (cur.key != key || cur.htmlPath != null || cur.paramsPath != null) return
    if (isSurfaceHostBusy()) {
        enqueuePendingSurfaceAction(PendingSurfaceAction(PENDING_SURFACE_DIALOG, key, null, null))
        return
    }
    runPluginSurface(cur.key, cur.pluginId, cur.entry, SURFACE_DIALOG, cur.dialogId, null, null, cur.surface.stateJson) { st ->
        val now = pluginDialogSession ?: return@runPluginSurface
        if (now.key != key) return@runPluginSurface
        pluginDialogSession = now.copy(surface = st)
    }
}

internal fun PaintViewModel.openPluginDialog(key: String) {
    val entry = pluginDialogs.firstOrNull { it.key == key } ?: return
    pluginDialogSession?.let { prev ->
        if (prev.key != key) {
            clearPendingSurfaceAction(prev.key)
            PluginSurfaceSandbox.destroy(prev.key)
        }
    }
    val loadSeq = ++pluginSurfacesState.pluginDialogLoadSeq
    pluginDialogParams = null
    pluginDialogIcon = null
    pluginDialogSession = PluginDialogSession(
        key = entry.key,
        pluginId = entry.pluginId,
        dialogId = entry.dialogId,
        name = entry.name,
        entry = entry.entry,
        surface = PluginSurfaceState(null, "{}", null),
        iconPath = entry.iconPath,
        paramsPath = entry.paramsPath,
        htmlPath = entry.htmlPath,
        width = entry.width,
        height = entry.height,
    )

    val plugin = installedPlugins.firstOrNull { it.id == entry.pluginId }
    val needsParams = entry.htmlPath == null && entry.paramsPath != null
    val needsIcon = entry.iconPath != null
    if (plugin != null && (needsParams || needsIcon)) {
        val iconPath = entry.iconPath
        val paramsPath = entry.paramsPath
        viewModelScope.launch(Dispatchers.IO) {
            val icon = if (needsIcon) decodePluginEntryIcon(plugin, iconPath, 96) else null
            val loadedParams = if (needsParams && isAppContextReady()) {
                val schema = PluginRepository.loadParamsFromPath(plugin, paramsPath)
                val values = PluginRepository.loadParamValues(prefs, entry.key, schema)
                PluginPanelParams(schema, values)
            } else {
                null
            }
            withContext(Dispatchers.Main) {
                if (loadSeq != pluginSurfacesState.pluginDialogLoadSeq || pluginDialogSession?.key != entry.key) {
                    return@withContext
                }
                pluginDialogIcon = icon
                if (needsParams) {
                    pluginDialogParams = loadedParams
                }
            }
        }
    }

    if (entry.htmlPath != null || entry.paramsPath != null) return
    refreshPluginDialogSurface(entry.key)
}

internal fun PaintViewModel.closePluginDialog() {
    pluginSurfacesState.pluginDialogLoadSeq++
    val cur = pluginDialogSession
    if (cur != null) {
        clearPendingSurfaceAction(cur.key)
        flushPluginParamPersist(cur.key)
        PluginSurfaceSandbox.destroy(cur.key)
    }
    pluginDialogSession = null
    pluginDialogParams = null
    pluginDialogIcon = null
}

internal fun PaintViewModel.updatePluginDialogValue(paramKey: String, value: PluginParamValue) {
    val session = pluginDialogSession ?: return
    val state = pluginDialogParams ?: return
    val def = state.schema.byKey[paramKey] ?: return
    val next = state.values + (paramKey to def.coerce(value))
    pluginDialogParams = state.copy(values = next)
    schedulePluginParamPersist(session.key, next)
}

internal fun PaintViewModel.resetPluginDialogValues() {
    val session = pluginDialogSession ?: return
    val state = pluginDialogParams ?: return
    val defaults = state.schema.defaultValues()
    pluginDialogParams = state.copy(values = defaults)
    cancelPluginParamPersist(session.key)
    if (isAppContextReady()) {
        PluginRepository.saveParamValues(prefs, session.key, defaults)
    }
}

internal fun PaintViewModel.dispatchPluginDialogAction(actionId: String, value: Any?) {
    val cur = pluginDialogSession ?: return
    if (isSurfaceHostBusy()) {
        enqueuePendingSurfaceAction(PendingSurfaceAction(PENDING_SURFACE_DIALOG, cur.key, actionId, value))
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

/** 每个 ViewModel 独立持有，扩展属性只转发访问。 */
internal class PluginSurfacesState {
    var pluginDialogs: List<PluginDialogEntry> by mutableStateOf(emptyList())
    var pluginPanelSurfaces: Map<String, PluginSurfaceState> by mutableStateOf(emptyMap())
    var pluginDialogSession: PluginDialogSession? by mutableStateOf(null)
    var pluginDialogParams: PluginPanelParams? by mutableStateOf(null)
    var pluginDialogIcon: Bitmap? by mutableStateOf(null)
    val pendingSurfaceActions = LinkedHashMap<String, PendingSurfaceAction>()
    @Volatile var hasPendingSurfaceActions: Boolean = false
    var pluginDialogLoadSeq = 0L
}
