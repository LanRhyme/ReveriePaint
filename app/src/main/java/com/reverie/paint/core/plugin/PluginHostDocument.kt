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
 *
 * 隐私口径 (审查修复): document_meta 是**最低**一档权限, 而画廊工程名 / 修改时间 / 文件大小 / 是否协同
 * 等于把用户的整个作品目录摊给任何只拿到 document_meta 的插件, 与 events.poll 刻意抹掉文档名的口径相反。
 * 因此这里收敛为"只返回当前文档 + 画廊文档数量": 当前文档的元数据 document.info 本来就以同权限暴露,
 * 数量不构成识别信息, 逐条画廊元数据不再下发 (需要完整列表时应另立更高权限, 不在本方法里扩权)。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.Project
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONObject

internal val pluginDocumentMethods: Map<String, PluginHostHandler> = mapOf(
    "document.list" to ::documentList,
)

/**
 * document.list — 当前文档 + 画廊缓存里的文档数量 (只读)。
 *
 * 参数: 无
 * 返回: {current: {name, width, height, dpi, modified, hasPath}, count: number}
 *       刻意不返回绝对路径 (不泄露应用私有存储布局), 也不返回逐条画廊元数据 (见文件头隐私口径)。
 * 权限: document_meta
 *
 * 已有 document.info 提供当前文档的宽高/图层数/选区状态, 本方法不重复它, 只补"画廊里有多少个文档"。
 */
private fun documentList(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return ctx.denied(PluginPermission.DOCUMENT_META)
    var payload: JSONObject? = null
    ctx.guardedMainRead("document.list") { payload = buildDocumentList(ctx.vm) }
        ?.let { return it }
    val out = payload ?: return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(out)
}

/** 只能在主线程调用 */
private fun buildDocumentList(vm: PaintViewModel): JSONObject {
    var count = 0
    fun collect(list: List<Project>) {
        for (p in list) {
            if (p.isFolder) collect(p.items) else count++
        }
    }
    collect(vm.projects)

    val currentPath = vm.currentProjectFile
    val current = JSONObject()
        .put("name", vm.docName)
        .put("width", vm.docWidth)
        .put("height", vm.docHeight)
        .put("dpi", vm.docDpi)
        .put("modified", vm.isModified)
        .put("hasPath", !currentPath.isNullOrBlank())
    return JSONObject()
        .put("current", current)
        .put("count", count)
}
