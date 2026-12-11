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
 * 归属: 叠加层是全局单份, 记录写入者 pluginId; overlay.clear 只能清自己写的那份。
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

/** 整包 JSON 上限 (含 base64 像素缓冲) */
private const val OVERLAY_MAX_JSON_BYTES = 256 * 1024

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

    // 写入叠加层: 矢量指令 + 可选像素块; clear:true = 清空 (与 overlay.clear 同语义)
    "overlay.set" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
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
            val cleared = ctx.vm.mainRead { PluginOverlayState.clearIfOwnedBy(ctx.pluginId) }
                ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
            if (!cleared) return@to PluginHostBridge.error("overlay is owned by another plugin")
            return@to PluginHostBridge.ok(true)
        }

        // 图元与位图都在工作线程预构建 (绘制热路径只读不分配), 主线程只做状态赋值
        val items = buildOverlayItems(canvas.commands)
        val image = PluginOverlayState.pixelsFor(
            base64 = canvas.pixelsBase64,
            width = canvas.pixelWidth,
            height = canvas.pixelHeight,
        )
        if (canvas.pixelsBase64 != null && image == null) {
            return@to PluginHostBridge.error("cannot decode overlay pixel buffer")
        }
        val done = ctx.vm.mainRead {
            PluginOverlayState.install(
                ownerPluginId = ctx.pluginId,
                items = items,
                commandCount = canvas.commands.size,
                pixels = image,
                pixelWidth = canvas.pixelWidth ?: 0,
                pixelHeight = canvas.pixelHeight ?: 0,
                pixelsBase64 = canvas.pixelsBase64,
            )
            true
        }
        if (done != true) return@to ctx.vm.pluginSyncFailure("main thread timeout")
        PluginHostBridge.ok(true)
    },

    // 清空叠加层 (只能清自己写的那份)
    "overlay.clear" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val cleared = ctx.vm.mainRead { PluginOverlayState.clearIfOwnedBy(ctx.pluginId) }
            ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        if (!cleared) return@to PluginHostBridge.error("overlay is owned by another plugin")
        PluginHostBridge.ok(true)
    },

    // 当前叠加层摘要 (指令数 / 是否带像素块)
    "overlay.get" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val summary = ctx.vm.mainRead { PluginOverlayState.summary() }
            ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        PluginHostBridge.ok(summary)
    },
)
