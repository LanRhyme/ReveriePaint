/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * BrushAnimationTransformExportMainGuard.kt - 笔刷 / 动画 / 变换 / 导出 四域共用的主线程闭包护栏
 *
 * 背景: core 的 mainRead / engineSync(afterMain = …) 只是把闭包 post 到主线程, **既不捕获异常也不保证
 * latch 一定会 countDown**:
 *  - mainRead 的 `mainHandler.post { out = op(); ran = true; latch.countDown() }` 里 op() 抛异常 → 主线程
 *    未捕获异常 (直接崩应用) + 工作线程白等到超时 (1.5s) 才返回;
 *  - engineSync 的 after 块同理 (afterMain 抛异常会跳过 latch.countDown()).
 * 而笔刷 / 动画 / 导出 / 文档这几域的主线程闭包里全是磁盘 IO 与 Compose 状态写入 (materialize、
 * reloadBrushPresets、purgeBrushPresets、discardTransientTransformSelection…), 抛异常并非理论风险。
 *
 * 因此本域所有主线程闭包一律经由下面两个护栏:
 *  - [guardedMainRead]: 结果写进调用方捕获的局部变量 (主线程写 / 工作线程读, 由 mainRead 的 latch 提供
 *    happens-before), 返回 null = 同步桥失败, 返回非空 = 完整错误信封;
 *  - [guardedAfterMain]: 包住 engineSync 的 afterMain, 异常只记诊断日志, 绝不逃出主线程。
 *
 * 与 PluginHostStylus.kt 的 applyStylusWrite 同源写法 (那边是单域内联, 这里抽成四域共用)。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.mainRead
import com.reverie.paint.core.pluginSyncFailure

/**
 * 在主线程执行 [op] 并吞掉异常。
 *
 * @return null = 同步桥失败 (超时 / 运行令牌过期), 调用方按 [PluginHostContext.vm].pluginSyncFailure 处理;
 *         非空 = 完整错误信封 (闭包抛异常), 调用方直接 return。
 */
internal fun PluginHostContext.guardedMainRead(what: String, op: () -> Unit): String? {
    var failure: String? = null
    val ran = vm.mainRead {
        try {
            op()
        } catch (t: Throwable) {
            val msg = t.message ?: t.javaClass.simpleName
            PluginDiagnostics.log("plugin.mainOpFailed", "what" to what, "msg" to msg)
            failure = msg
        }
        true
    } ?: return vm.pluginSyncFailure("main thread timeout")
    if (!ran) return vm.pluginSyncFailure("main thread timeout")
    return failure?.let { PluginHostBridge.error("$what failed: $it") }
}

/**
 * 包住 engineSync 的 afterMain: 异常只记日志。
 *
 * afterMain 在 engineSync 的 after 块里执行, 抛异常既会崩主线程也会让 latch 永远不 countDown
 * (工作线程白等到超时), 必须拦住。
 */
internal fun PluginHostContext.guardedAfterMain(what: String, op: () -> Unit): () -> Unit = {
    try {
        op()
    } catch (t: Throwable) {
        PluginDiagnostics.log(
            "plugin.afterMainFailed",
            "what" to what,
            "msg" to (t.message ?: t.javaClass.simpleName),
        )
    }
}
