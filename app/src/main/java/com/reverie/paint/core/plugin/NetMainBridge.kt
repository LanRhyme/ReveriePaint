/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * NetMainBridge.kt - 网络/定时能力的"主线程安全"读写桥 (net.* / jobs.* 共用)
 *
 * 背景: PaintViewModel.mainRead / mainSync 是 `mainHandler.post {}` + latch 有界等待,
 * 在主线程上调用必然自锁 —— post 出去的任务排在当前消息之后, 永远等不到, 每次白等 1500ms 超时。
 * 而取消/清理路径恰恰全在主线程上跑:
 * setPluginEnabled / onPluginUninstalled / resetPluginRuntimeState / 覆盖升级后的 cancelAll,
 * 12 个在途作业 × 1500ms ≈ 18 秒主线程冻结 (ANR)。
 *
 * 约定:
 * - runOnMain: 调用方已在主线程 → 直接同步执行; 否则才走 mainRead (有界等待)
 * - 闭包内异常一律吞掉转成 null: mainRead 的闭包跑在主线程 Looper, 抛异常会直接崩主线程
 * - runIoCleanup: 主线程调用时把删文件/删目录挪到后台单线程, 取消路径不做主线程 IO
 */
package com.reverie.paint.core.plugin

import android.os.Looper
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.mainRead

/** 调用线程是否就是主线程 (Looper 视角; JavaBridge / JS 工作线程 / 引擎线程都算非主线程) */
internal fun isMainThread(): Boolean = Looper.myLooper() == Looper.getMainLooper()

/**
 * 在主线程执行 [op] 并取回结果。
 *
 * - 调用方已在主线程: 直接同步执行 (绝不能 post 回自己再等)
 * - 否则: 走 [PaintViewModel.mainRead] (有界等待; 超时/会话已过期返回 null)
 *
 * 任何异常都转成 null (fail-closed), 绝不把异常抛进主线程 Looper。
 */
internal fun <T> runOnMain(vm: PaintViewModel, op: () -> T): T? {
    if (isMainThread()) {
        return try {
            op()
        } catch (t: Throwable) {
            PluginDiagnostics.log("net.mainOpFail", "thread" to "main", "msg" to t.javaClass.simpleName)
            null
        }
    }
    val guarded: () -> T? = {
        try {
            op()
        } catch (t: Throwable) {
            PluginDiagnostics.log("net.mainOpFail", "thread" to "bg", "msg" to t.javaClass.simpleName)
            null
        }
    }
    return try {
        vm.mainRead(op = guarded)
    } catch (t: Throwable) {
        // 取消路径会 future.cancel(true) 打断正在等主线程的作业线程: 恢复中断位, 免得吞掉取消信号
        if (t is InterruptedException) Thread.currentThread().interrupt()
        PluginDiagnostics.log("net.mainOpFail", "thread" to "bg", "msg" to t.javaClass.simpleName)
        null
    }
}

/**
 * 取消/清理路径的落盘回收 (删 .bin / 删插件目录 / 清扫残留)。
 *
 * 主线程调用时挪到后台单线程, 绝不阻塞 UI; 非主线程直接同步做 (调用方本就是工作线程)。
 * 线程池不可用时退化为同步执行 —— 宁可主线程短删一次, 也不要让落盘产物永久泄漏。
 */
internal fun runIoCleanup(op: () -> Unit) {
    val body = Runnable {
        try {
            op()
        } catch (_: Throwable) {
        }
    }
    if (!isMainThread()) {
        body.run()
        return
    }
    try {
        NetExecutors.cleanup.execute(body)
    } catch (_: Throwable) {
        body.run()
    }
}
