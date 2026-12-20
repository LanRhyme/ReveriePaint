/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PaintViewModelPluginListeners.kt - manifest.listeners 后台粗粒度事件脚本派发器 (ViewModel partial)
 *
 * 仅响应在 manifest.listeners[] 显式声明且已获 document_meta 授权的脚本插件,
 * 每个 (pluginId, event, entry) 按各自 throttleMs 在主线程节流后异步唤起, 沙盒忙碌时静默跳过,
 * 不弹打扰提示、不长驻 JS 线程、不接入落笔/悬停热路径。
 */
package com.reverie.paint.core

import android.os.SystemClock
import com.reverie.paint.core.plugin.PluginEvents
import com.reverie.paint.core.plugin.PluginPointerTracker
import com.reverie.paint.model.plugin.PluginEventListenerDef
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginType
import org.json.JSONObject

internal data class RegisteredPluginListener(
    val pluginId: String,
    val def: PluginEventListenerDef,
)

internal fun PaintViewModel.syncPluginEventListeners() {
    val byEvent = HashMap<String, MutableList<RegisteredPluginListener>>()
    val activePlugins = HashSet<String>()
    var canReadAxes = false
    for (p in installedPlugins) {
        if (p.isBroken || !p.enabled || p.needsPermissionConfirm) continue
        val m = p.manifest ?: continue
        if (m.type != PluginType.SCRIPT_JS) continue
        if (PluginPermission.DOCUMENT_META !in p.granted) continue
        canReadAxes = true
        if (m.listeners.isEmpty()) continue
        activePlugins.add(p.id)
        for (l in m.listeners) {
            byEvent.getOrPut(l.event) { ArrayList() }.add(RegisteredPluginListener(p.id, l))
        }
    }
    pluginInput.setEnabled(canReadAxes)
    pluginListenersState.registeredPluginListeners.clear()
    pluginListenersState.registeredPluginListeners.putAll(byEvent)
    pluginListenersState.listenerLastDispatchedMs.keys.removeAll { key ->
        val pid = key.substringBefore('|')
        pid !in activePlugins
    }

    if (pluginListenersState.registeredPluginListeners.isEmpty()) {
        pluginListenersState.pluginEventsListenerHandle?.invoke()
        pluginListenersState.pluginEventsListenerHandle = null
    } else if (pluginListenersState.pluginEventsListenerHandle == null) {
        pluginListenersState.pluginEventsListenerHandle = PluginEvents.addListener { event ->
            val generation = pluginDocGeneration
            mainHandler.post {
                if (generation == pluginDocGeneration) dispatchPluginEventListeners(event)
            }
        }
    }
}

private fun PaintViewModel.dispatchPluginEventListeners(event: PluginEvents.Event) {
    if (!isAppContextReady() || currentPage != Page.PAINTING) return
    val targets = pluginListenersState.registeredPluginListeners[event.type] ?: return
    val now = SystemClock.uptimeMillis()
    val density = appContext.resources.displayMetrics.density.coerceAtLeast(0.5f)
    val pointerJson = PluginPointerTracker.snapshot(density, floatingHostWidthPx, floatingHostHeightPx)
    for (target in targets) {
        val throttleKey = "${target.pluginId}|${target.def.event}|${target.def.entry}"
        val last = pluginListenersState.listenerLastDispatchedMs[throttleKey] ?: 0L
        if (now - last < target.def.throttleMs.toLong()) continue
        if (isPluginScriptHostBusy()) {
            continue
        }
        pluginListenersState.listenerLastDispatchedMs[throttleKey] = now
        val payload = JSONObject()
            .put("event", event.type)
            .put("detail", event.detail)
            .put("seq", event.seq)
            .put("pointer", pointerJson)
            .toString()
        runPluginScript(
            id = target.pluginId,
            entry = target.def.entry,
            paramsJsonProvider = { payload },
            onEnvelope = { _, _ -> },
            silentBusy = true,
        )
    }
}

/** 每个 ViewModel 独立持有，扩展属性只转发访问。 */
internal class PluginListenersState {
    val registeredPluginListeners = HashMap<String, List<RegisteredPluginListener>>()
    val listenerLastDispatchedMs = HashMap<String, Long>()
    var pluginEventsListenerHandle: (() -> Unit)? = null
}
