/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostPointer.kt - 插件指针与手写笔悬停/压感坐标桥 (pointer.current / pointer.poll)
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONObject

private const val POINTER_POLL_MAX = 128

internal val pluginPointerMethods: Map<String, PluginHostHandler> = mapOf(
    "pointer.current" to ::handlePointerCurrent,
    "pointer.poll" to ::handlePointerPoll,
)

private fun resolvePointerMetrics(ctx: PluginHostContext): Triple<Float, Float, Float> {
    val vm = ctx.vm
    val density = if (vm.isAppContextReady()) {
        vm.appContext.resources.displayMetrics.density.coerceAtLeast(0.5f)
    } else {
        1f
    }
    return Triple(density, vm.floatingHostWidthPx, vm.floatingHostHeightPx)
}

private fun handlePointerCurrent(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return ctx.denied(PluginPermission.DOCUMENT_META)
    val (density, hostW, hostH) = resolvePointerMetrics(ctx)
    return PluginHostBridge.ok(PluginPointerTracker.snapshot(density, hostW, hostH))
}

private fun handlePointerPoll(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return ctx.denied(PluginPermission.DOCUMENT_META)
    val since = ctx.args.optLong("since", 0L)
    val max = ctx.args.optInt("max", 64).coerceIn(1, POINTER_POLL_MAX)
    val (density, hostW, hostH) = resolvePointerMetrics(ctx)
    val events = PluginPointerTracker.poll(since, max, density, hostW, hostH)
    val latest = maxOf(PluginPointerTracker.latestSeq(), events.optJSONObject(events.length() - 1)?.optLong("seq", 0L) ?: 0L)
    return PluginHostBridge.ok(
        JSONObject()
            .put("events", events)
            .put("seq", latest),
    )
}
