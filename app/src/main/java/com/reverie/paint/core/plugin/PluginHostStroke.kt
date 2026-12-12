/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostStroke.kt - 笔画事件拉取 (stroke.latest / stroke.poll)
 *
 * 事件由 PluginStrokeEvents 在笔画旁路零分配写入, 这里只在 JS 线程读出来序列化。
 * 读权限用 LAYER_READ: 笔画轨迹属于文档内容, 不应无门槛暴露。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONObject

internal val pluginStrokeMethods: Map<String, PluginHostHandler> = mapOf(

    "stroke.latest" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        PluginHostBridge.ok(JSONObject().put("seq", PluginStrokeEvents.latestSeq()))
    },

    "stroke.poll" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val since = ctx.args.optLong("since", 0L).coerceAtLeast(0L)
        val max = ctx.args.optInt("max", 64)
        val events = PluginStrokeEvents.poll(since, max)
        PluginHostBridge.ok(
            JSONObject()
                .put("events", events)
                .put("latest", PluginStrokeEvents.latestSeq()),
        )
    },
)
