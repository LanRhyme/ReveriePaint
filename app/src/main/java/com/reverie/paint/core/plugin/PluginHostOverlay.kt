/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostOverlay.kt - 画布叠加层 (overlay.set / overlay.clear / overlay.get)
 *
 * 方法表在 PluginHostMethods 里汇总; 本文件只负责自己这一域的权限门控/状态写入/错误信封。
 *
 * 叠加层只在画布上方绘制矢量指令与像素块: 不写引擎像素、不碰前缓冲、不触发任何引擎渲染,
 * 因此只读权限 LAYER_READ 即可 (它不写文档, 但会显示在画布上)。
 *
 * 指令协议与控件树 canvas 节点**完全同一套** (PluginWidgetTreeParser: rect / circle / line / path /
 * arc / gradientRect / text + pixelWidth / pixelHeight / pixelsBase64): 这里把入参原样包成一个
 * canvas 节点丢给同一个解析器, 上限与校验口径 (≤128 条指令、像素块 ≤256×256 且 ≤65536 像素、
 * 颜色/线宽/点数/字号范围) 因此天然一致, 不另发明一套。
 *
 * 坐标系约定 (插件侧):
 * - 所有几何量 (x/y/w/h/r/cx/cy/points/strokeWidth/radius/angle) 一律是**文档像素**;
 * - 像素块按 1:1 文档像素铺在文档原点 (0,0), 即 pixelWidth×pixelHeight 的文档矩形;
 * - text.size 仍按 dp 解释 (屏幕上恒定字号, 位置跟随视图变换)。
 *
 * 归属: 叠加层按**插件命名空间**各存一份 (pluginId → 一层), 写入只替换调用方自己那一份,
 * 别的插件的层一个字不动; overlay.clear 只能清自己写的那份 (没有层不是错误), overlay.get 只回自己那份。
 *
 * overlay.set 的 clear:true = **先清空再写本次内容**: 命名空间化后与"整份替换自己那一层"等价
 * (同一个主线程任务里原子完成, 不会残留上一批图元, 也不需要再问归属)。
 *
 * 频率: overlay.set 每次都要重序列化 JSON + base64 解码 + 位图分配, 因此有最小间隔限制
 * (见 OVERLAY_SET_MIN_INTERVAL_MS), 超频直接回错误信封, 不做任何解析与主线程投递。
 * 限频**按插件**计时: 一个高频脚本不会挤掉其它插件的叠加层更新。
 *
 * 上限: 单插件口径一字未改 (解析器 ≤128 条指令 / 像素块 ≤256×256 且 ≤65536 像素 / 整包 ≤512 KiB);
 * 命名空间化后另加两道**跨插件**闸门 —— 最多 8 个插件各占一层、所有插件合计像素块 ≤2 MiB,
 * 超限回错误信封且状态一个字不动 (见 PluginOverlayState)。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.mainRead
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginWidgetCanvas
import com.reverie.paint.model.plugin.PluginWidgetTreeParser
import com.reverie.paint.model.plugin.PluginWidgetTreeResult
import org.json.JSONArray
import org.json.JSONObject

/**
 * 整包 JSON 上限 (含 base64 像素缓冲)。
 *
 * 解析器允许的最大像素块是 256×256 RGBA = 262144 字节, base64 后约 350 KB; 旧的 256 KiB 上限让
 * 满规格像素块永远发不进来 (实际只到约 220×220)。512 KiB 覆盖满规格像素块 + ≤128 条指令的开销,
 * 真正的尺寸/像素数上限仍由解析器把关。
 */
private const val OVERLAY_MAX_JSON_BYTES = 512 * 1024

/**
 * overlay.set 最小间隔 (~30Hz): 每次调用都要重序列化 JSON + base64 解码 + 位图分配再投递主线程,
 * 不限频的话脚本在 10s deadline 内可以把主线程刷爆。
 */
private const val OVERLAY_SET_MIN_INTERVAL_MS = 33L

/**
 * overlay.set 节流锁: 限频**按插件** (每个 pluginId 一份独立时间戳), 避免一个高频脚本把其它插件的
 * 叠加层更新挤掉; 叠加层内容本身也按 pluginId 各存一份 (见 PluginOverlayState)。
 */
private val overlaySetLock = Any()

/** pluginId → 该插件上一次成功进入 overlay.set 的时刻 (uptimeMillis) */
private val lastOverlaySetByPlugin = HashMap<String, Long>()

/** 时间戳表上限: 条目只按已安装插件累积, 超过上限时整体清空 (最坏只是让所有插件各多放行一次) */
private const val OVERLAY_RATE_TABLE_MAX = 256

/**
 * 按插件限频: 距该插件上次进入不足 [OVERLAY_SET_MIN_INTERVAL_MS] 时返回 true (调用方回错误信封,
 * 不做任何解析与主线程投递); 放行时顺手记时间戳。
 */
private fun overlaySetThrottled(pluginId: String, now: Long): Boolean = synchronized(overlaySetLock) {
    val last = lastOverlaySetByPlugin[pluginId]
    if (last != null && now - last < OVERLAY_SET_MIN_INTERVAL_MS) {
        true
    } else {
        if (lastOverlaySetByPlugin.size >= OVERLAY_RATE_TABLE_MAX) lastOverlaySetByPlugin.clear()
        lastOverlaySetByPlugin[pluginId] = now
        false
    }
}

/** 仅为满足控件树 canvas 节点必填的 height 字段 (叠加层没有布局尺寸, 解析后丢弃) */
private const val OVERLAY_NODE_HEIGHT = 24

/** 透传给控件树 canvas 节点的字段 (其余入参一律忽略, 不做隐式修正) */
private val OVERLAY_FORWARDED_FIELDS = arrayOf("commands", "pixelWidth", "pixelHeight", "pixelsBase64")

/** UTF-8 字节长度 (不分配 byte[]); 代理对按 2 字符 4 字节计 */
private fun utf8Length(s: String): Int {
    var n = 0
    for (ch in s) {
        n += when {
            ch.code < 0x80 -> 1
            ch.code < 0x800 -> 2
            ch.code in 0xD800..0xDFFF -> 2
            else -> 3
        }
    }
    return n
}

internal val pluginOverlayMethods: Map<String, PluginHostHandler> = mapOf(

    // 写入叠加层: 矢量指令 + 可选像素块; clear:true = 先清空再写本次内容 (与 overlay.clear 同语义)
    "overlay.set" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        // 限频放在最前面: 超频的调用不做任何解析/解码/主线程投递 (按插件各自计时, 互不挤占)
        val now = android.os.SystemClock.uptimeMillis()
        if (overlaySetThrottled(ctx.pluginId, now)) {
            return@to PluginHostBridge.error("overlay.set rate limited (min ${OVERLAY_SET_MIN_INTERVAL_MS}ms)")
        }
        val clearRaw = if (ctx.args.has("clear")) ctx.args.opt("clear") else null
        if (clearRaw != null && clearRaw !== JSONObject.NULL && clearRaw !is Boolean) {
            return@to PluginHostBridge.error("clear must be a boolean")
        }
        val wantsClear = clearRaw == true

        // 原样包成控件树 canvas 节点, 交同一个解析器校验 (上限/格式口径与面板自绘画布一致)
        val node = JSONObject()
            .put("type", "canvas")
            .put("height", OVERLAY_NODE_HEIGHT)
        for (name in OVERLAY_FORWARDED_FIELDS) {
            if (ctx.args.has(name)) node.put(name, ctx.args.opt(name))
        }
        val json = JSONObject().put("items", JSONArray().put(node)).toString()
        if (utf8Length(json) > OVERLAY_MAX_JSON_BYTES) {
            return@to PluginHostBridge.error("overlay payload exceeds $OVERLAY_MAX_JSON_BYTES bytes")
        }
        val canvas = when (val parsed = PluginWidgetTreeParser.parse(json)) {
            is PluginWidgetTreeResult.Err ->
                return@to PluginHostBridge.error("invalid overlay (${parsed.code.name}): ${parsed.detail}")
            is PluginWidgetTreeResult.Ok ->
                parsed.tree.items.firstOrNull() as? PluginWidgetCanvas
                    ?: return@to PluginHostBridge.error("invalid overlay payload")
        }

        val hasContent = canvas.commands.isNotEmpty() || canvas.pixelsBase64 != null
        if (!hasContent && !wantsClear) {
            return@to PluginHostBridge.error("overlay requires commands or a pixel buffer (or clear:true)")
        }

        if (!hasContent) {
            // 纯清空: 只清自己那份宿主层 (没有层不是错误)
            val cleared = ctx.vm.mainRead { PluginOverlayState.clearHostLayer(ctx.pluginId) }
                ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
            if (!cleared) return@to PluginHostBridge.error("overlay clear failed")
            return@to PluginHostBridge.ok(true)
        }

        // 图元与位图都在工作线程预构建 (绘制热路径只读不分配), 主线程只做状态赋值
        val items = buildOverlayItems(canvas.commands)
        val image = PluginOverlayState.pixelsFor(
            pluginId = ctx.pluginId,
            base64 = canvas.pixelsBase64,
            width = canvas.pixelWidth,
            height = canvas.pixelHeight,
        )
        if (canvas.pixelsBase64 != null && image == null) {
            return@to PluginHostBridge.error("cannot decode overlay pixel buffer")
        }
        // 整份替换**自己**那一层 (clear:true 已被替换覆盖, 同一个主线程任务里原子完成)。
        // 返回 null = 主线程超时; 非 null 时 error 非空 = 层数 / 合计像素字节超限, 本次调用不生效。
        val outcome = ctx.vm.mainRead {
            PluginOverlayState.install(
                ownerPluginId = ctx.pluginId,
                items = items,
                commandCount = canvas.commands.size,
                pixels = image,
                pixelWidth = canvas.pixelWidth ?: 0,
                pixelHeight = canvas.pixelHeight ?: 0,
            )
        }
        if (outcome == null) return@to ctx.vm.pluginSyncFailure("main thread timeout")
        outcome.error?.let { return@to PluginHostBridge.error(it) }
        PluginHostBridge.ok(true)
    },

    // 清空叠加层 (只能清自己写的那份; 没有层不是错误)
    "overlay.clear" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val cleared = ctx.vm.mainRead { PluginOverlayState.clearHostLayer(ctx.pluginId) }
            ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        if (!cleared) return@to PluginHostBridge.error("overlay clear failed")
        PluginHostBridge.ok(true)
    },

    // 当前叠加层摘要 (指令数 / 是否带像素块) —— 只回自己那份
    "overlay.get" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val summary = ctx.vm.mainRead { PluginOverlayState.summary(ctx.pluginId) }
            ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        PluginHostBridge.ok(summary)
    },
)
