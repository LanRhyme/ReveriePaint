/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostDocument.kt - 多文档操作 (document.list)
 *
 * 方法表在 PluginHostMethods 里汇总; 本文件只负责自己这一域的权限门控/主线程往返/错误信封。
 *
 * 只实现只读的 document.list: 单窗口 + 进程级单实例引擎 (g_core) 假设下, 任何切换/新建文档都会
 * 丢弃当前文档的未保存改动, 且会经 resetPluginRuntimeState() 递增 pluginDocGeneration 把本次
 * 脚本运行判为过期; 未保存确认又只存在于绘画页 UI (ExitSaveDialog / DiscardConfirmDialog),
 * 插件侧无法在不改动 UI 文件的前提下弹确认, 因此 document.new / document.open / document.close
 * 一律不实现 (静默丢弃用户改动是硬性禁止项)。
 *
 * document.list 读的是画廊缓存的工程列表 (vm.projects, 由 refreshProjects 在 IO 线程刷新),
 * 本方法不触发任何磁盘 IO、不刷新列表、不改任何状态。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.Project
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

/** 单次返回的文档条数上限 (列表是缓存快照, 不做分页) */
private const val DOCUMENT_LIST_MAX = 50

internal val pluginDocumentMethods: Map<String, PluginHostHandler> = mapOf(
    "document.list" to ::documentList,
)

/**
 * document.list — 当前文档 + 画廊缓存里的文档列表 (只读)。
 *
 * 参数: 无
 * 返回: {current: {name, width, height, dpi, modified, hasPath},
 *        documents: [{name, width, height, dpi, lastModified, fileSize, layerCount,
 *                     hasRecording, isAnimation, isAutoSaved, isCollab, current}],
 *        truncated: boolean}
 *       刻意不返回绝对路径 (不泄露应用私有存储布局)。
 * 权限: document_meta
 *
 * 已有 document.info 提供当前文档的宽高/图层数/选区状态, 本方法不重复它, 只补"有哪些文档"。
 */
private fun documentList(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return ctx.denied(PluginPermission.DOCUMENT_META)
    val payload = ctx.vm.mainRead { buildDocumentList(ctx.vm) }
        ?: return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(payload)
}

/** 只能在主线程调用 */
private fun buildDocumentList(vm: PaintViewModel): JSONObject {
    val files = ArrayList<Project>()
    fun collect(list: List<Project>) {
        for (p in list) {
            if (p.isFolder) collect(p.items) else files.add(p)
        }
    }
    collect(vm.projects)

    val sorted = files.sortedByDescending { it.lastModified }
    val currentPath = vm.currentProjectFile
    val docs = JSONArray()
    for (p in sorted.take(DOCUMENT_LIST_MAX)) {
        docs.put(
            JSONObject()
                .put("name", p.name)
                .put("width", p.width)
                .put("height", p.height)
                .put("dpi", p.dpi)
                .put("lastModified", p.lastModified)
                .put("fileSize", p.fileSize)
                .put("layerCount", p.layerCount)
                .put("hasRecording", p.hasRecording)
                .put("isAnimation", p.isAnimation)
                .put("isAutoSaved", p.isAutoSaved)
                .put("isCollab", p.isCollab)
                .put("current", !currentPath.isNullOrBlank() && p.filePath == currentPath),
        )
    }
    val current = JSONObject()
        .put("name", vm.docName)
        .put("width", vm.docWidth)
        .put("height", vm.docHeight)
        .put("dpi", vm.docDpi)
        .put("modified", vm.isModified)
        .put("hasPath", !currentPath.isNullOrBlank())
    return JSONObject()
        .put("current", current)
        .put("documents", docs)
        .put("truncated", sorted.size > DOCUMENT_LIST_MAX)
}
