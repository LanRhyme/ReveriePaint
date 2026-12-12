/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginSurfaceSandbox.kt - 插件悬浮面板/对话框级常驻 QuickJS 沙盒管理
 *
 * 打开面板/对话框期间保留轻量 QuickJS 实例 (16MiB 内存 / 1MiB 栈), 交互时直接 callBlocking,
 * 避免每次按钮/拖拽都冷启动虚拟机并允许脚本在闭包内缓存中间数据。
 *
 * 生命周期:
 *  - 面板**关闭**走宽限期 ([scheduleDestroy], 默认 [DESTROY_GRACE_MS]): 期间同一 surfaceKey 重新打开
 *    (或该 surface 再次交互) 即取消销毁, 重开不必重跑脚本;
 *  - 插件停用 / 卸载 / 覆盖升级 / 换文档走**立即销毁** (destroy / destroyByPlugin / destroyAll),
 *    并同时作废该 key 仍在排队的宽限任务 —— 宽限只延后"面板关闭", 绝不延后这三条路径;
 *  - 宽限任务发现沙盒正在交互 ([LiveSandbox.inUse]) 时让路并重排, 不会销毁在途运行时。
 *
 * 延迟任务不成队列: 每个 surfaceKey 至多一个 ScheduledFuture (重排即覆盖), 超上限时立刻销毁最早的
 * 那份 ([MAX_GRACE_SANDBOXES]), 且调度器开启 removeOnCancelPolicy, 取消的任务不滞留。
 */
package com.reverie.paint.core.plugin

import org.json.JSONObject
import java.util.HashMap
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal object PluginSurfaceSandbox {

    private const val SURFACE_MEMORY_LIMIT = 16L * 1024 * 1024
    private const val SURFACE_STACK_LIMIT = 1L * 1024 * 1024
    private const val SURFACE_EVAL_TIMEOUT_MS = 5_000L

    /** 面板关闭后的常驻沙盒宽限期: 期间同 key 重开则取消销毁 */
    const val DESTROY_GRACE_MS = 30_000L

    /** 宽限任务撞上"正在交互"时的重排间隔 (单次交互有 10s 上限, 重排足以收敛) */
    private const val DESTROY_RETRY_MS = 2_000L

    /** 同时处于宽限期的沙盒上限 (每份 = 16MiB JS 堆 + 一条 HandlerThread); 超出立刻销毁最早那份 */
    private const val MAX_GRACE_SANDBOXES = 4

    private class LiveSandbox(
        val pluginId: String,
        val scriptPath: String,
        val runtime: PluginScriptRuntime,
    ) {
        /** 正在执行 callBlocking: 宽限销毁必须让路 (销毁在用运行时会打断在途调用) */
        var inUse: Boolean = false
    }

    private val lock = Any()
    private val sandboxes = HashMap<String, LiveSandbox>()

    /** surfaceKey → 宽限销毁任务 (每个 key 至多一个, 重排即覆盖; 插入序 = 进入宽限的先后) */
    private val pendingDestroy = LinkedHashMap<String, ScheduledFuture<*>>()

    /** 宽限期调度器: 单条守护线程, 取消的任务立即从队列移除 (不累积已取消任务) */
    private val graceScheduler: ScheduledExecutorService =
        ScheduledThreadPoolExecutor(1) { r ->
            Thread(r, "reverie-plugin-surface-grace").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }

    fun call(
        surfaceKey: String,
        pluginId: String,
        scriptPath: String,
        sourceProvider: () -> String?,
        entry: String,
        paramsJson: String,
        runToken: Long,
        timeoutMs: Long,
    ): String {
        val existing: LiveSandbox? = synchronized(lock) {
            // 有交互就说明这个 surface 又活了: 宽限期内的延迟销毁作废
            pendingDestroy.remove(surfaceKey)?.cancel(false)
            val cur = sandboxes[surfaceKey]
            if (cur != null && cur.pluginId == pluginId && cur.scriptPath == scriptPath && cur.runtime.isAlive) {
                cur.inUse = true
                cur
            } else {
                if (cur != null) {
                    sandboxes.remove(surfaceKey)
                    cur.runtime.destroy()
                }
                null
            }
        }

        val live = if (existing != null) {
            existing
        } else {
            val source = sourceProvider() ?: return PluginHostBridge.error("cannot read script source")
            val rt = PluginScriptRuntime(pluginId).apply { this.runToken = runToken }
            if (!rt.start(SURFACE_MEMORY_LIMIT, SURFACE_STACK_LIMIT)) {
                rt.destroy()
                return PluginHostBridge.error("cannot create script sandbox")
            }
            val evalError = rt.evalBlocking(source, scriptPath, SURFACE_EVAL_TIMEOUT_MS)
            if (evalError != null) {
                rt.destroy()
                return PluginHostBridge.error(evalError)
            }
            val created = LiveSandbox(pluginId, scriptPath, rt)
            synchronized(lock) {
                pendingDestroy.remove(surfaceKey)?.cancel(false)
                val prev = sandboxes.put(surfaceKey, created)
                if (prev != null && prev !== created) {
                    prev.runtime.destroy()
                }
                created.inUse = true
            }
            created
        }

        live.runtime.runToken = runToken
        val envelope = try {
            live.runtime.callBlocking(entry, paramsJson, timeoutMs)
        } finally {
            synchronized(lock) { live.inUse = false }
        }
        // 超时或运行时异常不可恢复时清理常驻实例, 下次交互自动重建 (按 JSON 信封判定, 避免误伤正常文本)
        if (!live.runtime.isAlive || isFatalSandboxEnvelope(envelope)) {
            destroy(surfaceKey)
        }
        return envelope
    }

    private fun isFatalSandboxEnvelope(envelope: String): Boolean {
        val obj = try {
            JSONObject(envelope)
        } catch (_: Exception) {
            return true
        }
        if (obj.optBoolean("ok", false)) return false
        val err = obj.optString("error", "").lowercase(Locale.US)
        return err.contains("timed out") ||
            err.contains("invalid sandbox") ||
            err.contains("runtime ") ||
            err.contains("out of memory")
    }

    /**
     * 宽限销毁: [delayMs] 后销毁 [surfaceKey] 的常驻沙盒, 期间同 key 重开 ([cancelPendingDestroy] /
     * 再次 [call]) 即作废。没有常驻沙盒可销毁时不排任务 (不制造空转任务)。
     */
    fun scheduleDestroy(surfaceKey: String, delayMs: Long = DESTROY_GRACE_MS) {
        val evicted = ArrayList<String>()
        synchronized(lock) {
            pendingDestroy.remove(surfaceKey)?.cancel(false)
            if (sandboxes[surfaceKey] == null) return
            pendingDestroy[surfaceKey] = graceScheduler.schedule(
                Runnable { destroyWhenIdle(surfaceKey) },
                delayMs,
                TimeUnit.MILLISECONDS,
            )
            while (pendingDestroy.size > MAX_GRACE_SANDBOXES) {
                val oldest = pendingDestroy.keys.first()
                pendingDestroy.remove(oldest)?.cancel(false)
                evicted.add(oldest)
            }
        }
        evicted.forEach { destroy(it) }
    }

    /** 取消 [surfaceKey] 仍在排队的宽限销毁 (面板重新打开时调用) */
    fun cancelPendingDestroy(surfaceKey: String) {
        synchronized(lock) { pendingDestroy.remove(surfaceKey) }?.cancel(false)
    }

    /** 宽限任务体: 沙盒正在交互时让路并重排, 空闲才真正销毁 (销毁动作放在锁外, 与 destroy 同策略) */
    private fun destroyWhenIdle(surfaceKey: String) {
        var victim: LiveSandbox? = null
        synchronized(lock) {
            val cur = sandboxes[surfaceKey]
            when {
                cur == null -> pendingDestroy.remove(surfaceKey)?.cancel(false)
                cur.inUse -> {
                    pendingDestroy[surfaceKey] = graceScheduler.schedule(
                        Runnable { destroyWhenIdle(surfaceKey) },
                        DESTROY_RETRY_MS,
                        TimeUnit.MILLISECONDS,
                    )
                }
                else -> {
                    pendingDestroy.remove(surfaceKey)?.cancel(false)
                    sandboxes.remove(surfaceKey)
                    victim = cur
                }
            }
        }
        victim?.runtime?.destroy()
    }

    /** 立即销毁 (插件停用 / 卸载 / 覆盖升级 / 换文档): 同时作废该 key 仍在排队的宽限任务 */
    fun destroy(surfaceKey: String) {
        val removed = synchronized(lock) {
            pendingDestroy.remove(surfaceKey)?.cancel(false)
            sandboxes.remove(surfaceKey)
        }
        removed?.runtime?.destroy()
    }

    fun destroyByPlugin(pluginId: String) {
        val victims = synchronized(lock) {
            val keys = sandboxes.entries.filter { it.value.pluginId == pluginId }.map { it.key }
            keys.mapNotNull { key ->
                pendingDestroy.remove(key)?.cancel(false)
                sandboxes.remove(key)
            }
        }
        victims.forEach { it.runtime.destroy() }
    }

    fun destroyAll() {
        val victims = synchronized(lock) {
            pendingDestroy.values.forEach { it.cancel(false) }
            pendingDestroy.clear()
            val list = sandboxes.values.toList()
            sandboxes.clear()
            list
        }
        victims.forEach { it.runtime.destroy() }
    }
}
