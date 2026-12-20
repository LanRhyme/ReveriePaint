/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.mainRead
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.GamepadAxes
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

internal val pluginGamepadMethods: Map<String, PluginHostHandler> = mapOf(
    "gamepad.axes.get" to ::gamepadAxesGet,
    "gamepad.axes.poll" to ::gamepadAxesPoll,
)

private fun GamepadAxes.toJson() = JSONObject()
    .put("seq", seq)
    .put("timeMs", timeMs)
    .put("deviceId", deviceId)
    .put("neutral", neutral)
    .put("leftX", leftX.toDouble())
    .put("leftY", leftY.toDouble())
    .put("rightX", rightX.toDouble())
    .put("rightY", rightY.toDouble())
    .put("leftTrigger", leftTrigger.toDouble())
    .put("rightTrigger", rightTrigger.toDouble())

private fun gamepadAxesGet(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return ctx.denied(PluginPermission.DOCUMENT_META)
    val axes = ctx.vm.mainRead { ctx.vm.pluginInput.axes.snapshot() }
        ?: return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(axes.toJson())
}

private fun gamepadAxesPoll(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return ctx.denied(PluginPermission.DOCUMENT_META)
    val since = ctx.args.optLong("since", 0)
    val max = ctx.args.optInt("max", 64)
    if (since < 0L) return PluginHostBridge.error("invalid cursor")
    val batch = ctx.vm.mainRead { ctx.vm.pluginInput.axes.poll(since, max) }
        ?: return ctx.vm.pluginSyncFailure("main thread timeout")
    val events = JSONArray()
    for (event in batch.events) events.put(event.toJson())
    return PluginHostBridge.ok(
        JSONObject()
            .put("events", events)
            .put("seq", batch.seq)
            .put("current", batch.current.toJson())
            .put("dropped", batch.dropped),
    )
}
