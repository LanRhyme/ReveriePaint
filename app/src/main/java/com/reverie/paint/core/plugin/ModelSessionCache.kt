/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * ModelSessionCache.kt - ONNX 会话 LRU 缓存 (插件 model.infer 用; 智能阴影辅助走 noCache 用完即弃)
 *
 * 为什么要有缓存: 旧实现每次推理都 `env.createSession(...).use { }` —— 35MB 级模型的会话创建
 * 在真机上要几百毫秒到秒级, 且 ORT 会把权重再拷一份到 native 堆, 反复创建既慢又抬高峰值。
 *
 * 约束:
 * - 权重按 [sessionWeightBytes] 估算 (模型文件字节 × ORT native 膨胀系数), 全局预算 256MB /
 *   低内存设备 64MB; 系数不是 1:1 —— ORT 会把权重再拷一份进 native 堆并保留图结构与中间缓冲,
 *   实测占用为文件字节的 1~3×, 按 1:1 估会严重低估而把设备推上 OOM
 * - 引用计数: 在用的会话 (refs > 0) 绝不淘汰, 淘汰只发生在空闲条目上, 按 lastUsed LRU
 * - 单个模型本身就超预算 / 调用方声明 [acquire] 的 noCache: 不进缓存, 租约结束时直接 close
 *   (调用方仍能正常推理一次)
 * - **不启用 NNAPI / GPU / XNNPACK 等任何 delegate**: 移动端 delegate 在缺驱动/缺算子时
 *   会直接 abort 进程 (Kotlin 侧 try/catch 拦不住), 只用 CPU + 分级 intra-op 线程数
 * - **创建与关闭都不在锁内**: `createSession` (整份 protobuf 扫描 + native 权重拷贝) 是秒级,
 *   旧实现把它放在 `synchronized(lock)` 里, 主线程 onTrimMemory 进来排队等锁就是一次 ANR。
 *   现在锁内只登记 per-key 占位 (PendingToken), 真正的创建在锁外; 同 key 的并发请求
 *   等待占位完成后复用同一个会话, 不会重复创建。
 * - **淘汰只摘条目, 实际 close() 交后台单线程**: 主线程 trim 绝不同步关会话。
 */
package com.reverie.paint.core.plugin

import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 一次会话租约: 用完必须 close (重复 close 无副作用)。
 *
 * [key] 为 null 表示该会话没有进缓存 (单个模型超预算 / 调用方要求用完即弃), close 时直接关掉底层会话。
 */
internal class ModelSessionLease internal constructor(
    val session: OrtSession,
    private val key: String?,
) : Closeable {

    private val closed = AtomicBoolean(false)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val cacheKey = key
        if (cacheKey != null) {
            ModelSessionCache.release(cacheKey)
        } else {
            try {
                session.close()
            } catch (_: Throwable) {
            }
        }
    }
}

internal object ModelSessionCache {

    /** 全局会话权重预算 (按 [sessionWeightBytes] 估算, 已含 ORT native 膨胀系数) */
    const val BUDGET_BYTES = 256L * 1024 * 1024

    /** 低内存设备 (ActivityManager.isLowRamDevice) 的会话权重预算 */
    const val BUDGET_BYTES_LOW_RAM = 64L * 1024 * 1024

    /** 同 key 等待他人创建的最长时间 (创建方卡死时不让等待方无限期占住推理线程) */
    private const val PENDING_WAIT_SECONDS = 180L

    private class Entry(val key: String, val session: OrtSession, val weight: Long) {
        var refs: Int = 0
        var lastUsed: Long = 0L
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()

    /** 正在锁外创建中的 key → 完成信号 (锁内只登记占位, 创建在锁外) */
    private val pending = HashMap<String, PendingToken>()
    private var totalWeight = 0L
    private var clock = 0L

    /** 会话关闭专用单线程 (daemon): 主线程 trim / 淘汰一律不同步 close */
    private val closer: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "reverie-model-session-close").apply { isDaemon = true }
    }

    fun budgetBytes(lowRam: Boolean): Long = if (lowRam) BUDGET_BYTES_LOW_RAM else BUDGET_BYTES

    /**
     * 取一个会话租约; 同 key 复用已有会话, 否则**在锁外**创建 (并发同 key 由 per-key 占位去重)。
     *
     * [noCache] 为 true 时不登记进缓存 (用完即弃): 智能阴影辅助用它避免常驻 native 权重
     * 把 isMemoryTight() 顶上去、进而把插件 model.infer 永久拒掉。
     *
     * [create] 抛异常时缓存状态保持不变 (条目只在创建成功后才登记), 并唤醒同 key 的等待方。
     */
    fun acquire(
        key: String,
        weightBytes: Long,
        lowRam: Boolean,
        noCache: Boolean = false,
        create: () -> OrtSession,
    ): ModelSessionLease {
        val budget = budgetBytes(lowRam)
        val weight = sessionWeightBytes(weightBytes, lowRam)
        val cacheable = !noCache && weight <= budget
        while (true) {
            var waiter: PendingToken? = null
            var mine: PendingToken? = null
            var detached: List<OrtSession> = emptyList()
            synchronized(lock) {
                val hit = entries[key]
                if (hit != null) {
                    hit.refs++
                    hit.lastUsed = ++clock
                    return ModelSessionLease(hit.session, key)
                }
                if (cacheable) {
                    val existing = pending[key]
                    if (existing != null) {
                        waiter = existing
                    } else {
                        detached = evictToBudgetLocked(budget - weight)
                        val token = PendingToken()
                        pending[key] = token
                        mine = token
                    }
                }
            }
            closeAsync(detached)

            val waiting = waiter
            if (waiting != null) {
                // 别人正在创建同一个模型: 等它的占位完成再回到顶部重取 (可能已被淘汰, 那就自己建)
                waiting.awaitOrThrow(PENDING_WAIT_SECONDS)
                continue
            }

            val token = mine
            val session = try {
                create()
            } catch (t: Throwable) {
                if (token != null) {
                    synchronized(lock) { if (pending[key] === token) pending.remove(key) }
                    token.fail(t)
                }
                throw t
            }
            if (token == null) {
                // 超预算 / 用完即弃: 不进缓存, 租约结束时直接关
                return ModelSessionLease(session, null)
            }
            val more: List<OrtSession> = synchronized(lock) {
                if (pending[key] === token) pending.remove(key)
                val entry = Entry(key, session, weight)
                entry.refs = 1
                entry.lastUsed = ++clock
                entries[key] = entry
                totalWeight += weight
                token.complete()
                // 并发插入可能把总权重顶超预算: 再收一次 (本条目 refs > 0, 不会被淘汰)
                evictToBudgetLocked(budget)
            }
            closeAsync(more)
            return ModelSessionLease(session, key)
        }
    }

    fun release(key: String) {
        synchronized(lock) {
            val entry = entries[key] ?: return
            if (entry.refs > 0) entry.refs--
            entry.lastUsed = ++clock
        }
    }

    /** 按 lastUsed 从旧到新摘掉空闲条目直到总权重 ≤ target; 在用条目一律跳过; 只摘不关 */
    private fun evictToBudgetLocked(target: Long): List<OrtSession> {
        if (totalWeight <= target) return emptyList()
        val victims = entries.values.filter { it.refs == 0 }.sortedBy { it.lastUsed }
        val detached = ArrayList<OrtSession>()
        for (victim in victims) {
            if (totalWeight <= target) break
            entries.remove(victim.key)
            totalWeight -= victim.weight
            detached.add(victim.session)
        }
        return detached
    }

    /** 内存压力钩子: RUNNING_LOW 及以上丢光空闲会话 (在用的会话等租约结束自然释放) */
    fun trim(level: Int) {
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) return
        evictIdle()
    }

    /** 摘掉全部空闲条目并交后台线程关闭 (主线程安全: 锁内只摘条目, 不做任何 close) */
    fun evictIdle() {
        val detached: List<OrtSession> = synchronized(lock) {
            val victims = entries.values.filter { it.refs == 0 }.toList()
            for (victim in victims) {
                entries.remove(victim.key)
                totalWeight -= victim.weight
            }
            victims.map { it.session }
        }
        closeAsync(detached)
    }

    /** 仅供诊断: 当前缓存的会话数与估算权重 */
    fun stats(): Pair<Int, Long> = synchronized(lock) { entries.size to totalWeight }

    private fun closeAsync(sessions: List<OrtSession>) {
        if (sessions.isEmpty()) return
        val body = Runnable { for (s in sessions) closeQuietly(s) }
        try {
            closer.execute(body)
        } catch (_: Throwable) {
            // 线程池不可用时退化为同步关闭 —— 宁可调用线程短卡一次, 也不要泄漏 native 权重
            body.run()
        }
    }

    private fun closeQuietly(session: OrtSession) {
        try {
            session.close()
        } catch (_: Throwable) {
        }
    }

    /**
     * per-key 创建占位 (API 23 安全: 不用 CompletableFuture, 它要 API 24)。
     * 锁内只登记, 真正的 create() 在锁外跑; 同 key 的并发请求等这个占位。
     */
    private class PendingToken {
        private val latch = CountDownLatch(1)

        @Volatile
        private var failure: Throwable? = null

        fun complete() {
            latch.countDown()
        }

        fun fail(t: Throwable) {
            failure = t
            latch.countDown()
        }

        fun awaitOrThrow(seconds: Long) {
            val ok = try {
                latch.await(seconds, TimeUnit.SECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw e
            }
            if (!ok) throw IllegalStateException("model session creation timed out")
            failure?.let { throw it }
        }
    }
}

/**
 * 会话权重估算: 模型文件字节 × ORT native 膨胀系数 (普通设备 2× / 低内存设备 3×)。
 *
 * ORT 会把权重再拷一份进 native 堆, 外加图结构与中间缓冲, 实测占用为文件字节的 1~3×;
 * 按 1:1 估会让预算形同虚设 (35MB 模型实际可能吃掉 70~105MB native)。
 */
internal fun sessionWeightBytes(fileBytes: Long, lowRam: Boolean): Long {
    if (fileBytes <= 0L) return 0L
    val factor = if (lowRam) WEIGHT_FACTOR_LOW_RAM else WEIGHT_FACTOR
    val kib = (fileBytes + 1023L) / 1024L
    return kib * 1024L * factor
}

private const val WEIGHT_FACTOR = 2L
private const val WEIGHT_FACTOR_LOW_RAM = 3L

/** 设备是否为 Android Go 级低内存设备 (读不到系统服务时按"不是"处理, 预算由堆上限兜底) */
internal fun modelLowRam(context: Context): Boolean = try {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    am?.isLowRamDevice == true
} catch (_: Throwable) {
    false
}

/**
 * intra-op 线程数分级: 低内存 1 线程; 堆上限 < 384MB 用 2 线程; 否则 4 线程;
 * 任何情况下都不超过 CPU 核数 (最多 4)。
 */
internal fun modelIntraOpThreads(lowRam: Boolean, maxHeapBytes: Long): Int {
    if (lowRam) return 1
    val byHeap = if (maxHeapBytes in 1L until 384L * 1024 * 1024) 2 else 4
    val cores = try {
        Runtime.getRuntime().availableProcessors()
    } catch (_: Throwable) {
        4
    }
    return byHeap.coerceIn(1, cores.coerceIn(1, 4))
}
