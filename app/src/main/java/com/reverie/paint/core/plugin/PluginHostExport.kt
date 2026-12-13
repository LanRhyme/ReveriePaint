/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostExport.kt - 导出编码器直连 (export.encode)
 *
 * 目标: 让插件指定格式与参数发起导出, 但**目标位置永远由用户在 SAF 里确认** ——
 * 插件拿不到任何路径, 只把请求写进既有 pluginExportRequest, 由 ui/painting/plugin/PluginExportHost
 * 弹 CreateDocument(mime) 契约, 用户选定 Uri 后才走 exportPluginDocumentToUri 落盘。
 *
 * 当前宿主只能消费"格式字符串"这一档: PluginExportHost 的 mime 映射与 exportPluginDocumentToUri
 * 都只覆盖单帧静态格式 (png / jpg / jpeg / webp / kra / psd), 走 exportDocument 单帧合并渲染。
 * 动图编码器 (GIF / WebP 动图 / PNG 序列 ZIP / H.264 MP4) 与 quality / loop / frameRange / scale
 * 这些参数必须改 UI 宿主才能落地, 因此本方法对它们**显式报错**而不是静默丢弃 ——
 * 插件拿到 ok 就必须真的拿到了它要的编码结果, 不允许"参数被吞掉还报成功"。
 *
 * 请求生命周期 (审查修复): pluginExportRequest 只有绘画页挂载的 PluginExportHost 会消费; 页面没挂载时
 * 无人消费, 请求会永久卡在"already awaiting user confirmation", 后续导出全部被拒。这里在同一次主线程
 * 往返里复核 currentPage: 页面不在 PAINTING 就把陈旧请求作废并写入新请求。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.Page
import com.reverie.paint.core.isCollabFullSaveRestricted
import com.reverie.paint.core.pluginExportRequest
import com.reverie.paint.core.pluginExportRequestConsumed
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONObject

/** 既有 SAF 宿主端到端支持的格式 (与 PluginExportHost 的 mime 映射 + exportDocument 的 when 同源) */
private val EXPORT_ENCODE_FORMATS = setOf("png", "jpg", "jpeg", "webp", "kra", "psd")

/**
 * 宿主当前无法落地的编码参数: 出现即报错。
 *
 * 动图/参数化导出需要 PluginExportHost 与 exportPluginDocumentToUri 改造后才能消费 (见交付说明),
 * 在那之前收下这些参数只会让插件以为画质/循环/帧范围生效了。
 */
private val EXPORT_ENCODE_UNSUPPORTED_PARAMS = listOf(
    "frameRange",
    "startFrame",
    "endFrame",
    "quality",
    "loop",
    "repeat",
    "scale",
    "dither",
    "lossless",
    "transparent",
    "backgroundColor",
)

/** 与 PluginExportHost 的 when(request) 保持一致的 mime (仅用于回给插件做提示, 真正契约在宿主) */
private fun exportMimeOf(format: String): String = when (format) {
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "kra" -> "application/x-krita"
    "psd" -> "image/vnd.adobe.photoshop"
    else -> "image/png"
}

internal val pluginExportMethods: Map<String, PluginHostHandler> = mapOf(

    // 发起一次经用户 SAF 确认的导出; ok 仅表示请求已挂起等待用户确认目标
    "export.encode" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.EXPORT)) return@to ctx.denied(PluginPermission.EXPORT)
        val format = ctx.args.optString("format", "").trim().lowercase()
        if (format.isEmpty()) return@to PluginHostBridge.error("format required")
        if (format !in EXPORT_ENCODE_FORMATS) {
            return@to PluginHostBridge.error(
                "unsupported format: $format (host-confirmed export supports " +
                    "${EXPORT_ENCODE_FORMATS.joinToString(", ")}; animated encoders gif/mp4/zip " +
                    "and animated webp need a UI host change)",
            )
        }
        val rejected = EXPORT_ENCODE_UNSUPPORTED_PARAMS.filter { ctx.args.has(it) && !ctx.args.isNull(it) }
        if (rejected.isNotEmpty()) {
            return@to PluginHostBridge.error(
                "parameters not supported by the current export host: ${rejected.joinToString(", ")}",
            )
        }
        // 协同保存策略 / 是否已有请求在等用户确认 / 绘画页是否挂载都读 Compose 快照状态, 只能在主线程;
        // 三者与写请求合并成一次主线程往返, 避免"检查通过后被别人插队"的 TOCTOU
        var outcome = 0
        ctx.guardedMainRead("export.encode") {
            val vm = ctx.vm
            when {
                vm.isCollabFullSaveRestricted() -> outcome = 1
                vm.pluginExportRequest != null && vm.currentPage == Page.PAINTING -> outcome = 2
                else -> {
                    // 走到这里要么本来就没有在途请求, 要么有请求但绘画页没挂载 (无人消费, 会永久卡死后续导出):
                    // 后者直接把陈旧请求作废, 换成新的
                    vm.pluginExportRequest = format
                    vm.pluginExportRequestConsumed = false
                    outcome = 0
                }
            }
        }?.let { return@to it }
        when (outcome) {
            1 -> return@to PluginHostBridge.error("export restricted in collab")
            2 -> return@to PluginHostBridge.error("an export request is already awaiting user confirmation")
        }
        PluginHostBridge.ok(
            JSONObject()
                .put("format", format)
                .put("mime", exportMimeOf(format))
                .put("pending", true),
        )
    },
)
