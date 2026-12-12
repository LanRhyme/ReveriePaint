/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * ModelSessionCache.kt - ONNX 会话 LRU 缓存 (插件 model.infer 与智能阴影辅助共用)
 *
 * 为什么要有缓存: 旧实现每次推理都 `env.createSession(...).use { }` —— 35MB 级模型的会话创建
 * 在真机上要几百毫秒到秒级, 且 ORT 会把权重再拷一份到 native 堆, 反复创建既慢又抬高峰值。
 *
 * 约束:
 * - 权重按 1:1 估算 (模型文件字节数), 全局预算 256MB / 低内存设备 64MB
 * - 引用计数: 在用的会话 (refs > 0) 绝不淘汰, 淘汰只发生在空闲条目上, 按 lastUsed LRU
 * - 单个模型本身就超预算: 不进缓存, 租约结束时直接 close (调用方仍能正常推理一次)
 * - **不启用 NNAPI / GPU / XNNPACK 等任何 delegate**: 移动端 delegate 在缺驱动/缺算子时
 *   会直接 abort 进程 (Kotlin 侧 try/catch 拦不住), 只用 CPU + 分级 intra-op 线程数
 * - 内存压力 (onTrimMemory) 时由宿主调 [trim] 丢空闲会话
 */
package com.reverie.paint.core.plugin

import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 一次会话租约: 用完必须 close (重复 close 无副作用)。
 *
 * [key] 为 null 表示该会话没有进缓存 (单个模型超预算), close 时直接关掉底层会话。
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

    /** 全局会话权重预算 (按模型文件字节 1:1 估算) */
    const val BUDGET_BYTES = 256L * 1024 * 1024

    /** 低内存设备 (ActivityManager.isLowRamDevice) 的会话权重预算 */
    const val BUDGET_BYTES_LOW_RAM = 64L * 1024 * 1024

    private class Entry(val key: String, val session: OrtSession, val weight: Long) {
        var refs: Int = 0
        var lastUsed: Long = 0L
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    private var totalWeight = 0L
    private var clock = 0L

    fun budgetBytes(lowRam: Boolean): Long = if (lowRam) BUDGET_BYTES_LOW_RAM else BUDGET_BYTES

    /**
     * 取一个会话租约; 同 key 复用已有会话, 否则在锁内创建 (防止并发重复创建同一模型)。
     *
     * [create] 抛异常时缓存状态保持不变 (条目只在创建成功后才登记)。
     */
    fun acquire(key: String, weightBytes: Long, lowRam: Boolean, create: () -> OrtSession): ModelSessionLease {
        val budget = budgetBytes(lowRam)
        synchronized(lock) {
            val hit = entries[key]
            if (hit != null) {
                hit.refs++
                hit.lastUsed = ++clock
                return ModelSessionLease(hit.session, key)
            }
            if (weightBytes > budget) {
                // 单个模型就吃满预算: 不进缓存, 免得把其它会话全挤掉
                return ModelSessionLease(create(), null)
            }
            evictToBudgetLocked(budget - weightBytes)
            val session = create()
            val entry = Entry(key, session, weightBytes)
            entry.refs = 1
            entry.lastUsed = ++clock
            entries[key] = entry
            totalWeight += weightBytes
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

    /** 按 lastUsed 从旧到新淘汰空闲条目, 直到总权重 ≤ target; 在用条目一律跳过 */
    private fun evictToBudgetLocked(target: Long) {
        if (totalWeight <= target) return
        val victims = entries.values.filter { it.refs == 0 }.sortedBy { it.lastUsed }
        for (victim in victims) {
            if (totalWeight <= target) break
            entries.remove(victim.key)
            totalWeight -= victim.weight
            closeQuietly(victim.session)
        }
    }

    /** 内存压力钩子: RUNNING_LOW 及以上丢光空闲会话 (在用的会话等租约结束自然释放) */
    fun trim(level: Int) {
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) return
        evictIdle()
    }

    fun evictIdle() {
        synchronized(lock) {
            val victims = entries.values.filter { it.refs == 0 }.toList()
            for (victim in victims) {
                entries.remove(victim.key)
                totalWeight -= victim.weight
                closeQuietly(victim.session)
            }
        }
    }

    /** 仅供诊断: 当前缓存的会话数与估算权重 */
    fun stats(): Pair<Int, Long> = synchronized(lock) { entries.size to totalWeight }

    private fun closeQuietly(session: OrtSession) {
        try {
            session.close()
        } catch (_: Throwable) {
        }
    }
}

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
