/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostBus.kt - 跨插件消息总线 (bus.emit / bus.poll)
 *
 * 背景: workspace.* / store.* / asset.* 全部按 pluginId 隔离, events.poll 只有"宿主 → 插件"方向,
 * 插件之间没有任何共享通道。本文件补上这条通道, 但宿主只提供**最小通用原语**:
 * "投递字节 + 订阅主题" —— 不理解也不校验内容语义, 不为任何具体插件做工作流。
 *
 * 安全边界 (默认 fail-closed):
 * - 权限 + 主题声明**两者都要**: 方法自身要 PLUGIN_BUS (高危), 主题还必须在 manifest 的
 *   bus.publish (发布) / bus.subscribe (订阅) 里显式声明, 未声明的一律报错 (不静默忽略)
 * - 发送方恒为宿主认定的 pluginId (沙盒注入, 插件无法伪造); poll 只返回该插件声明订阅的主题
 * - 单条消息 ≤ 64 KiB (UTF-8 字节), 主题名过白名单正则且 ≤ 64 字符, 无通配符
 * - 配额: 全局环形缓冲 256 条 / 每发布方保留 64 条 / 全局保留 4 MiB; 超限丢最旧并置 truncated
 * - 过期: 消息与订阅登记均 5 分钟 TTL (墙钟); 进程被杀不落盘 —— 总线是纯内存态
 * - 生命周期: 停用 / 卸载 / 覆盖升级清掉该插件发布的消息与订阅登记 ([resetPluginBus(pluginId)]);
 *   授权纪元变化整条总线作废 ([resetPluginBus] 另由 PluginBus 内部按纪元自检, 不依赖外部挂接)
 *
 * 线程: 投递是**同步入环**, 只在 PluginBus 自己的锁内做 O(1) 追加 + 有界淘汰, 不跨进程/跨线程等待,
 * 不碰引擎线程与主线程, 因此不会阻塞落笔或 UI。JSON 组装一律在锁外。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.currentPluginAuthEpoch
import com.reverie.paint.model.plugin.PluginManifest
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

/** 单条消息上限 (UTF-8 字节) */
private const val BUS_MAX_MESSAGE_BYTES = 64 * 1024

/** 全局环形缓冲条数上限 */
private const val BUS_RING_CAP = 256

/** 每发布方保留条数上限 (一个插件不能把整条总线刷成自己的) */
private const val BUS_PER_PUBLISHER_CAP = 64

/** 全局保留载荷字节上限 */
private const val BUS_TOTAL_BYTES_CAP = 4L * 1024 * 1024

/** 消息保留时长 (墙钟; uptimeMillis 在休眠时不推进, 会让消息"长生不老") */
private const val BUS_MESSAGE_TTL_MS = 5 * 60_000L

/** 订阅登记有效期: 超过这么久没再 poll 的插件不再计入 delivered */
private const val BUS_SUBSCRIBER_TTL_MS = 5 * 60_000L

/** bus.poll 单次默认条数 / 硬上限 */
private const val BUS_POLL_DEFAULT_MAX = 32
private const val BUS_POLL_MAX = 64

/** 一条已入环的消息 (data 原样保留, 宿主不解析) */
internal class BusMessage(
    val seq: Long,
    val topic: String,
    val from: String,
    val data: String,
    val at: Long,
    val bytes: Int,
)

/** emit 回执 */
internal class BusEmitResult(val seq: Long, val delivered: Int)

/** poll 结果: messages 按 seq 升序; truncated = since 之后有消息已被丢弃或本次被 max 截断 */
internal class BusPollResult(
    val messages: List<BusMessage>,
    val nextSince: Long,
    val truncated: Boolean,
)

/**
 * 跨插件消息总线本体 (内存态, 进程内单例)。
 *
 * seq 全局单调且**永不回退/归零** (清空只丢数据, 不重置序号), 游标 nextSince 只增不减;
 * 被淘汰/过期/清理掉的最大序号记在 [evictedThrough] 里, poll 用它判断 since 之后是否有缺口。
 */
internal object PluginBus {

    private val lock = Any()
    private val ring = ArrayDeque<BusMessage>()

    /** topic -> (pluginId -> 最近一次 poll 的墙钟毫秒) */
    private val subscribers = HashMap<String, HashMap<String, Long>>()

    private var seq = 0L
    private var retainedBytes = 0L

    /** 已丢弃消息的最大 seq (溢出 / 配额 / 过期 / 清理) */
    private var evictedThrough = 0L

    /** 上次访问时看到的授权纪元; 变了就整条总线作废 */
    private var epoch = currentPluginAuthEpoch()

    /**
     * 同步入环一条消息。
     *
     * 发送方由调用方传入宿主认定的 pluginId (沙盒注入), 插件无法伪造。
     * 返回的 delivered = **已登记订阅该主题的其它插件数** (不含发送方自身; 登记 = 5 分钟内 poll 过该主题)。
     */
    fun emit(from: String, topic: String, data: String): BusEmitResult = synchronized(lock) {
        val now = System.currentTimeMillis()
        syncEpochLocked()
        sweepLocked(now)
        seq++
        val msg = BusMessage(seq, topic, from, data, now, utf8Length(data))
        ring.addLast(msg)
        retainedBytes += msg.bytes
        while (ring.size > BUS_RING_CAP) evictFirstLocked()
        evictPublisherOverflowLocked(from)
        while (retainedBytes > BUS_TOTAL_BYTES_CAP && ring.isNotEmpty()) evictFirstLocked()
        BusEmitResult(seq, liveSubscribersLocked(topic, from))
    }

    /**
     * 拉取 seq > since 且主题在 [topics] 内的消息 (最多 max 条, seq 升序)。
     *
     * [topics] 必须是该插件 manifest 声明订阅的主题集 (调用方已校验); 主题不在集合里的消息一律不可见。
     * 拉取同时把该插件登记为这些主题的订阅方 (登记即 delivered 的计数口径)。
     */
    fun poll(pluginId: String, topics: Set<String>, since: Long, max: Int): BusPollResult =
        synchronized(lock) {
            val now = System.currentTimeMillis()
            syncEpochLocked()
            sweepLocked(now)
            val cursor = since.coerceAtLeast(0L)
            val limit = max.coerceIn(1, BUS_POLL_MAX)
            val picked = ArrayList<BusMessage>(limit)
            var hitLimit = false
            for (m in ring) {
                if (m.seq <= cursor) continue
                if (m.topic !in topics) continue
                if (picked.size == limit) {
                    hitLimit = true
                    break
                }
                picked.add(m)
            }
            val nextSince = if (picked.isNotEmpty()) picked.last().seq else maxOf(cursor, seq)
            val truncated = cursor < evictedThrough || hitLimit
            for (t in topics) {
                subscribers.getOrPut(t) { HashMap() }[pluginId] = now
            }
            BusPollResult(picked, nextSince, truncated)
        }

    /** 整条总线作废 (授权纪元变化 / 需要全清时调用) */
    fun clearAll() = synchronized(lock) {
        if (ring.isNotEmpty()) evictedThrough = maxOf(evictedThrough, seq)
        ring.clear()
        retainedBytes = 0L
        subscribers.clear()
    }

    /** 只清某一个插件发布的消息与它的订阅登记 (停用 / 卸载 / 覆盖升级) */
    fun clearPlugin(pluginId: String) = synchronized(lock) {
        val mine = ring.filter { it.from == pluginId }
        for (m in mine) dropLocked(m)
        val emptied = ArrayList<String>()
        for ((topic, subs) in subscribers) {
            subs.remove(pluginId)
            if (subs.isEmpty()) emptied.add(topic)
        }
        for (t in emptied) subscribers.remove(t)
    }

    // ------------------------------------------------------------ 锁内工具

    /** 授权纪元变了就整表作废: 上一轮授权下发的消息与订阅登记不得漏到新一轮 (fail-closed) */
    private fun syncEpochLocked() {
        val now = currentPluginAuthEpoch()
        if (now == epoch) return
        epoch = now
        if (ring.isNotEmpty()) evictedThrough = maxOf(evictedThrough, seq)
        ring.clear()
        retainedBytes = 0L
        subscribers.clear()
    }

    /** 过期清扫: 消息与订阅登记都按墙钟 TTL 回收 */
    private fun sweepLocked(now: Long) {
        while (ring.isNotEmpty() && now - ring.first().at > BUS_MESSAGE_TTL_MS) evictFirstLocked()
        val emptied = ArrayList<String>()
        for ((topic, subs) in subscribers) {
            val stale = subs.entries.filter { now - it.value > BUS_SUBSCRIBER_TTL_MS }.map { it.key }
            for (id in stale) subs.remove(id)
            if (subs.isEmpty()) emptied.add(topic)
        }
        for (t in emptied) subscribers.remove(t)
    }

    private fun evictFirstLocked() {
        if (ring.isEmpty()) return
        dropLocked(ring.first())
    }

    private fun dropLocked(m: BusMessage) {
        if (!ring.remove(m)) return
        retainedBytes -= m.bytes
        if (m.seq > evictedThrough) evictedThrough = m.seq
    }

    /** 单个发布方保留条数超限时, 丢它自己最旧的那几条 (不影响别人的消息) */
    private fun evictPublisherOverflowLocked(from: String) {
        var mine = 0
        for (m in ring) if (m.from == from) mine++
        val over = mine - BUS_PER_PUBLISHER_CAP
        if (over <= 0) return
        val drop = ArrayList<BusMessage>(over)
        for (m in ring) {
            if (m.from != from) continue
            drop.add(m)
            if (drop.size == over) break
        }
        for (m in drop) dropLocked(m)
    }

    /** 已登记订阅该主题的其它插件数 (发送方自身不计) */
    private fun liveSubscribersLocked(topic: String, exclude: String): Int {
        val subs = subscribers[topic] ?: return 0
        var n = 0
        for (id in subs.keys) if (id != exclude) n++
        return n
    }
}

/** 某插件 manifest 声明的主题 (未声明 / 清单不可用 → 空集, 运行时一律拒绝) */
private class BusTopics(val publish: Set<String>, val subscribe: Set<String>)

/**
 * 读该插件 manifest 里的总线主题声明。
 *
 * 清单拿不到 (插件不存在 / manifest 损坏) 一律按"什么都没声明"处理 —— 宁可拒绝, 不可放宽。
 * 权限与主题声明两者都要: 权限在方法入口由 requirePerm 把关, 主题在这里把关。
 */
private fun declaredBusTopics(ctx: PluginHostContext): BusTopics {
    val manifest = ctx.snap.plugins.find { it.id == ctx.pluginId }?.manifest
        ?: return BusTopics(emptySet(), emptySet())
    return BusTopics(manifest.busPublish, manifest.busSubscribe)
}

/** UTF-8 字节长度 (不分配 byte[]); 代理对按 4 字节计 */
private fun utf8Length(s: String): Int {
    var n = 0
    var i = 0
    while (i < s.length) {
        val c = s[i]
        n += when {
            c.code < 0x80 -> 1
            c.code < 0x800 -> 2
            c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate() -> {
                i++
                4
            }
            else -> 3
        }
        i++
    }
    return n
}

internal val pluginBusMethods: Map<String, PluginHostHandler> = mapOf(

    // 往 manifest 声明过的主题投递一条字节 (发布方恒为宿主认定的 pluginId)
    "bus.emit" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.PLUGIN_BUS)) return@to ctx.denied(PluginPermission.PLUGIN_BUS)
        val declared = declaredBusTopics(ctx).publish
        val topic = ctx.args.opt("topic") as? String
            ?: return@to PluginHostBridge.error("topic must be a string")
        if (!PluginManifest.isValidBusTopic(topic)) {
            return@to PluginHostBridge.error("invalid topic (lowercase dotted segments, <= 64 chars)")
        }
        if (topic !in declared) {
            return@to PluginHostBridge.error("topic not declared in manifest bus.publish")
        }
        val data = ctx.args.opt("data") as? String
            ?: return@to PluginHostBridge.error("data must be a string")
        if (data.length > BUS_MAX_MESSAGE_BYTES) {
            return@to PluginHostBridge.error("data too large: over $BUS_MAX_MESSAGE_BYTES bytes")
        }
        val bytes = utf8Length(data)
        if (bytes > BUS_MAX_MESSAGE_BYTES) {
            return@to PluginHostBridge.error("data too large: $bytes > $BUS_MAX_MESSAGE_BYTES bytes")
        }
        val emitted = PluginBus.emit(ctx.pluginId, topic, data)
        PluginHostBridge.ok(
            JSONObject()
                .put("seq", emitted.seq)
                .put("topic", topic)
                .put("delivered", emitted.delivered),
        )
    },

    // 拉取本插件声明订阅的主题上的消息; 主题缺省 = 本插件声明订阅的全部主题
    "bus.poll" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.PLUGIN_BUS)) return@to ctx.denied(PluginPermission.PLUGIN_BUS)
        val declared = declaredBusTopics(ctx).subscribe
        if (declared.isEmpty()) return@to PluginHostBridge.error("no topic declared in manifest bus.subscribe")
        val rawTopic = ctx.args.opt("topic")
        val topics: Set<String> = if (rawTopic == null || rawTopic === JSONObject.NULL) {
            declared
        } else {
            val topic = rawTopic as? String
                ?: return@to PluginHostBridge.error("topic must be a string")
            if (!PluginManifest.isValidBusTopic(topic)) {
                return@to PluginHostBridge.error("invalid topic (lowercase dotted segments, <= 64 chars)")
            }
            if (topic !in declared) {
                return@to PluginHostBridge.error("topic not declared in manifest bus.subscribe")
            }
            setOf(topic)
        }
        val since = when (val raw = ctx.args.opt("since")) {
            null, JSONObject.NULL -> 0L
            is Number -> {
                val d = raw.toDouble()
                if (!d.isFinite() || d != kotlin.math.floor(d)) {
                    return@to PluginHostBridge.error("since must be an integer")
                }
                d.toLong()
            }
            else -> return@to PluginHostBridge.error("since must be a number")
        }
        val max = when (val raw = ctx.args.opt("max")) {
            null, JSONObject.NULL -> BUS_POLL_DEFAULT_MAX
            is Number -> {
                val d = raw.toDouble()
                if (!d.isFinite() || d != kotlin.math.floor(d)) {
                    return@to PluginHostBridge.error("max must be an integer")
                }
                d.toInt()
            }
            else -> return@to PluginHostBridge.error("max must be a number")
        }
        val result = PluginBus.poll(ctx.pluginId, topics, since, max)
        val messages = JSONArray()
        for (m in result.messages) {
            messages.put(
                JSONObject()
                    .put("seq", m.seq)
                    .put("topic", m.topic)
                    .put("from", m.from)
                    .put("data", m.data)
                    .put("at", m.at),
            )
        }
        PluginHostBridge.ok(
            JSONObject()
                .put("messages", messages)
                .put("nextSince", result.nextSince)
                .put("truncated", result.truncated),
        )
    },
)

// ---------------------------------------------------------------- 生命周期

/**
 * 整条总线作废 (授权纪元变化等全清场景)。
 *
 * 授权纪元变化另有自检兜底: PluginBus 每次 emit / poll 都复核 currentPluginAuthEpoch(),
 * 纪元变了就地整表作废 —— 不依赖外部是否记得挂接。
 */
internal fun resetPluginBus() {
    PluginBus.clearAll()
}

/** 只清某一个插件发布的消息与订阅登记 (停用 / 卸载 / 覆盖升级时调用) */
internal fun resetPluginBus(pluginId: String) {
    PluginBus.clearPlugin(pluginId)
}
