/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * JobScheduler.kt - jobs.after 定时重入宿主 API (主线程定时 + 后台单线程串行派发)
 *
 * 线程模型:
 * - 定时用 mainHandler.postDelayed, 到点回调跑在主线程 (可直接读 Compose 镜像做存活复核)
 * - 真正的宿主 API 重入必须离开主线程: dispatchPluginHostApi 内部会用 mainRead/mainSync
 *   post 回主线程并阻塞等待, 在主线程上调用必然自锁超时
 * - 重入走专用入口 invokePluginHostFromJob (自带文档代际校验 + 脚本/控制台忙碌互斥 + 事件下限),
 *   它用**独立的锁与在途标志**, 不与主线程的 WebView 同步桥争 webViewBridgeLock ——
 *   排 engineSync 类方法 (5~8s) 时用户点插件面板不再被挡成 "host busy"
 *
 * 取消时机: 到点复核 (插件停用/卸载/覆盖升级/文档切换一律不派发), 以及 cancelPlugin/cancelAll/sweep 显式取消。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.invokePluginHostFromJob
import com.reverie.paint.core.pluginDocGeneration

internal object JobScheduler {

    /** 每插件最多同时存在的定时任务数 */
    const val MAX_TIMERS_PER_PLUGIN = 8

    /** delayMs 上限 (10 分钟) */
    const val MAX_DELAY_MS = 600_000L

    const val MAX_METHOD_CHARS = 64
    /** 到点时宿主忙 (脚本在跑) 的有界重试: 最多 3 次 × 300ms, 避免定时任务静默空转 */
    private const val JOBS_BUSY_RETRIES = 3
    private const val JOBS_BUSY_RETRY_MS = 300L
    const val MAX_ARGS_CHARS = 64 * 1024

    /** 禁排前缀: 定时器放大 (jobs.*) 与宿主内部通道 (__*) */
    private val UNSCHEDULABLE_PREFIXES = listOf("jobs.", "__")

    /**
     * 禁排方法: 到点派发会长时间占住单线程 job dispatch 队列 (jobDispatchLock + NetExecutors.dispatch),
     * 排一个"长时间阻塞调用线程"的方法等于让后续定时任务全部排队空转。
     *
     * model.infer 与 net.fetch 同量级: 内含 engineSync(timeoutMs=8000) + runOnMain 往返,
     * 一次就能把 dispatch 线程占住 8 秒。正确用法是在脚本里直接调 model.infer 拿 jobId,
     * 再用 jobs.after 排 **model.result** 轮询 (轮询本身不阻塞, 必须保持可排)。
     */
    private val UNSCHEDULABLE_METHODS = mapOf(
        "net.fetch" to "blocks the dispatch thread for up to 5s+2s (use net.request from jobs.after)",
        "model.infer" to "blocks the dispatch thread for up to 8s (engine round-trip); call model.infer from the script and poll model.result from jobs.after",
        "model.apply" to "writes inference output into the layer (bounded engine write), use model.infer + model.result polling instead",
    )

    private val lock = Any()
    private val timers = LinkedHashMap<String, Timer>()
    private var counter = 0L

    private class Timer(
        val jobId: String,
        val pluginId: String,
        val vm: PaintViewModel,
        val docGen: Int,
        val method: String,
        val argsJson: String,
        val eventFloor: Long,
        val fireAt: Long,
        val fingerprint: NetPluginFingerprint?,
    ) {
        lateinit var runnable: Runnable
    }

    /** 返回 null 表示可排; 否则是明确的拒绝原因 (调用方直接包错误信封) */
    fun rejectReason(method: String): String? {
        if (UNSCHEDULABLE_PREFIXES.any { method.startsWith(it) }) {
            return "method not schedulable: $method"
        }
        val why = UNSCHEDULABLE_METHODS[method] ?: return null
        return "method not schedulable: $method ($why)"
    }

    /** 登记一个定时任务; 返回 jobId, 超限返回 null */
    fun schedule(
        vm: PaintViewModel,
        pluginId: String,
        delayMs: Long,
        method: String,
        argsJson: String,
        fingerprint: NetPluginFingerprint? = null,
    ): String? {
        val docGen = vm.pluginDocGeneration
        val eventFloor = PluginEvents.latestSeq()
        val created = synchronized(lock) {
            var mine = 0
            for (t in timers.values) if (t.pluginId == pluginId) mine++
            if (mine >= MAX_TIMERS_PER_PLUGIN) {
                PluginDiagnostics.log("jobs.rejected", "plugin" to pluginId, "reason" to "limit")
                return@synchronized null
            }
            val jobId = "j" + java.lang.Long.toString(System.currentTimeMillis(), 36) + "-" + (++counter)
            val t = Timer(
                jobId = jobId,
                pluginId = pluginId,
                vm = vm,
                docGen = docGen,
                method = method,
                argsJson = argsJson,
                eventFloor = eventFloor,
                fireAt = System.currentTimeMillis() + delayMs,
                fingerprint = fingerprint,
            )
            // 到点回调跑在主线程 Looper: 任何漏网异常都必须吞掉, 否则直接崩主线程
            t.runnable = Runnable {
                try {
                    fire(t)
                } catch (e: Throwable) {
                    PluginDiagnostics.log(
                        "jobs.fireFail",
                        "plugin" to pluginId,
                        "job" to jobId,
                        "msg" to e.javaClass.simpleName,
                    )
                }
            }
            timers[jobId] = t
            // 登记与 post 必须在同一把锁里: 否则 delay=0 时主线程可能先跑 fire 而表里还没有这条
            try {
                vm.mainHandler.postDelayed(t.runnable, delayMs)
            } catch (e: Throwable) {
                timers.remove(jobId)
                PluginDiagnostics.log("jobs.postFail", "plugin" to pluginId, "msg" to e.javaClass.simpleName)
                return@synchronized null
            }
            t
        } ?: return null
        PluginDiagnostics.log(
            "jobs.scheduled",
            "plugin" to pluginId,
            "job" to created.jobId,
            "method" to method,
            "delayMs" to delayMs,
        )
        return created.jobId
    }

    /** 到点回调 (主线程): 复核通过后交给后台单线程重入宿主 API */
    private fun fire(t: Timer) {
        synchronized(lock) { timers.remove(t.jobId) }
        // 插件停用/卸载/覆盖升级 (指纹变)/文档切换一律不派发
        if (!pluginSessionAlive(t.vm, t.pluginId, t.docGen, t.fingerprint)) {
            PluginDiagnostics.log("jobs.skipped", "plugin" to t.pluginId, "job" to t.jobId, "reason" to "session ended")
            return
        }
        PluginEvents.post("jobs.fired", t.jobId)
        try {
            NetExecutors.dispatch.execute(
                Runnable {
                    try {
                        var attempt = 0
                        var envelope: String
                        while (true) {
                            envelope = t.vm.invokePluginHostFromJob(
                                pluginId = t.pluginId,
                                docGen = t.docGen,
                                method = t.method,
                                argsJson = t.argsJson,
                                eventFloor = t.eventFloor,
                            )
                            // 脚本在跑时入口直接返回 host busy: 静默空转等于这次定时任务白排, 有界重试几次
                            if (!envelope.contains("host busy") || ++attempt >= JOBS_BUSY_RETRIES) break
                            try {
                                Thread.sleep(JOBS_BUSY_RETRY_MS)
                            } catch (_: InterruptedException) {
                                Thread.currentThread().interrupt()
                                break
                            }
                        }
                        PluginDiagnostics.log(
                            "jobs.dispatch",
                            "plugin" to t.pluginId,
                            "job" to t.jobId,
                            "method" to t.method,
                            "result" to envelope.take(200),
                        )
                    } catch (e: Throwable) {
                        PluginDiagnostics.log(
                            "jobs.error",
                            "plugin" to t.pluginId,
                            "job" to t.jobId,
                            "msg" to e.javaClass.simpleName,
                        )
                    }
                },
            )
        } catch (e: Throwable) {
            PluginDiagnostics.log("jobs.execFail", "plugin" to t.pluginId, "msg" to e.javaClass.simpleName)
        }
    }

    fun cancelJob(pluginId: String, jobId: String): Boolean {
        val t = synchronized(lock) { timers[jobId] } ?: return false
        if (t.pluginId != pluginId) return false
        synchronized(lock) { timers.remove(jobId) }
        try {
            t.vm.mainHandler.removeCallbacks(t.runnable)
        } catch (_: Throwable) {
        }
        PluginDiagnostics.log("jobs.cancelled", "plugin" to pluginId, "job" to jobId)
        return true
    }

    /** 插件停用/卸载: 取消它全部定时任务 */
    fun cancelPlugin(pluginId: String, reason: String) {
        val mine = synchronized(lock) { timers.values.filter { it.pluginId == pluginId }.toList() }
        for (t in mine) {
            synchronized(lock) { timers.remove(t.jobId) }
            try {
                t.vm.mainHandler.removeCallbacks(t.runnable)
            } catch (_: Throwable) {
            }
        }
        if (mine.isNotEmpty()) {
            PluginDiagnostics.log("jobs.cancelPlugin", "plugin" to pluginId, "reason" to reason, "jobs" to mine.size)
        }
    }

    /** 文档切换/退出: 取消全部定时任务 */
    fun cancelAll(reason: String) {
        val all = synchronized(lock) { timers.values.toList() }
        for (t in all) {
            synchronized(lock) { timers.remove(t.jobId) }
            try {
                t.vm.mainHandler.removeCallbacks(t.runnable)
            } catch (_: Throwable) {
            }
        }
        if (all.isNotEmpty()) {
            PluginDiagnostics.log("jobs.cancelAll", "reason" to reason, "jobs" to all.size)
        }
    }

    /** 惰性清扫: 会话已失效的定时任务直接取消 (可在任意线程调用) */
    fun sweep(vm: PaintViewModel) {
        val snapshot = synchronized(lock) { timers.values.toList() }
        if (snapshot.isEmpty()) return
        val docGen = vm.pluginDocGeneration
        // 读不到主线程状态时本次不清扫 (到点 fire 里还有严格复核兜底)
        val alive = enabledPluginMap(vm) ?: return
        for (t in snapshot) {
            val plugin = alive[t.pluginId]
            if (t.docGen != docGen ||
                plugin == null ||
                (t.fingerprint != null && !t.fingerprint.matches(plugin))
            ) {
                synchronized(lock) { timers.remove(t.jobId) }
                try {
                    t.vm.mainHandler.removeCallbacks(t.runnable)
                } catch (_: Throwable) {
                }
                PluginDiagnostics.log("jobs.swept", "plugin" to t.pluginId, "job" to t.jobId)
            }
        }
    }
}
