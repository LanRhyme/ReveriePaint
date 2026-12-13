/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostCollab.kt - 协同只读视图 (collab.state / collab.layers / collab.cursors / collab.events)
 *
 * 只读边界 (任何写操作都不暴露):
 * 本域只调用引擎的**只读**查询: collabIsActive / isCollabProject / collabProjectRoomCode /
 * collabLayersMetaJson / collabPollCursorsJson / collabNetStatusJson。
 * collabStartSession / collabStopSession / setLayerCollabPermission / collabSendLocalCursor /
 * collabOn* / collabSyncOnReconnect / collabRetryPeer / collabPruneNonOwnLayersForExit /
 * setProjectCollabMeta / collabDrainInbound 一律不调用 —— 插件不能开房、关房、改图层归属、发本地光标、
 * 注入远端信令, 也不能替宿主消费入站队列。
 *
 * 为什么**不**暴露 collabPollEventsJson:
 * 引擎侧 pollEventsJson 是 `list.swap(m_uiEvents)` —— **排空式**读取, 取走的就是宿主自己的出站信令队列
 * (signal_out 带 SDP/ICE payload、local_endpoints 带本机 endpoint URI、host_mesh_port 等),
 * 宿主轮询循环 (PaintViewModelCollab.startCollabPollingLoop → handleCollabPolledData) 靠它把信令发出去。
 * 插件读一次就会**偷走**这些事件, 让协同会话握手/重连直接断掉, 同时把网络 payload 泄露给低风险权限。
 * 因此 collab.events 改为在宿主侧自建一条**非破坏性**的派生变更流 (见 CollabEventFeed):
 * 每次调用都对引擎做一次只读采样, 与上一次采样求差后入环形缓冲, 游标语义与 PluginEvents 一致 (seq 单调递增)。
 *
 * 隐私口径:
 * - 房间码按任务要求下发 (collab.state / collab.session.* 事件);
 * - 远端光标按引擎既有返回原样下发 (peerId / name / 文档坐标 / 笔刷大小 / 颜色 / 是否在画 / updatedAtMs),
 *   与画布上已经显示的远端光标同源, 不额外拼装任何字段;
 * - 图层归属按引擎 collabLayersMetaJson 原样下发 (index / uuid / ownerPeerId / collabPermission);
 * - 网络状态**裁剪**为 ready / easytierRunning / forceRelay / autoRelayEscalated 与每个 peer 的
 *   peerId / routeMode / latencyMs; 本机公网 IP、虚拟 IP、NAT 类型、中继主机名、隧道协议、收发字节数一律不下发
 *   (collab_read 是 LOW 风险权限, 不应把用户网络拓扑摊给任何只拿到它的插件);
 * - 派生事件只带 peerId / uuid / 房间码, 不带昵称与任何网络字段。
 *
 * 未处于协同时一律返回显式状态 (active=false + 空集合), 不返回"看起来像空数据"的成功结果。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

private const val COLLAB_OP_TIMEOUT_MS = 5_000L

/** 派生事件缓冲容量 (环形, 溢出丢最旧并置 truncated) */
private const val COLLAB_EVENT_CAP = 256

/** collab.events 单次拉取条数: 缺省与上限 */
private const val COLLAB_EVENT_DEFAULT_MAX = 64
private const val COLLAB_EVENT_MAX_PER_POLL = 256

/** 一次只读采样 (全部走引擎线程, 四个方法共用同一次往返) */
private class CollabSample(
    val active: Boolean,
    val project: Boolean,
    val roomCode: String,
    val layersJson: String,
    val cursorsJson: String,
    val netJson: String,
)

private fun sampleCollab(ctx: PluginHostContext): CollabSample? = ctx.vm.engineSync(timeoutMs = COLLAB_OP_TIMEOUT_MS) {
    CollabSample(
        active = ReverieCoreBridge.collabIsActive(),
        project = ReverieCoreBridge.isCollabProject(),
        roomCode = ReverieCoreBridge.collabProjectRoomCode(),
        layersJson = ReverieCoreBridge.collabLayersMetaJson(),
        cursorsJson = ReverieCoreBridge.collabPollCursorsJson(),
        netJson = ReverieCoreBridge.collabNetStatusJson(),
    )
}

/**
 * 网络状态裁剪: 只保留连通性结论, 不下发本机公网 IP / 虚拟 IP / NAT 类型 / 中继主机 / 隧道协议 / 流量计数。
 */
private fun trimmedNet(raw: String): JSONObject {
    val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return JSONObject()
    val out = JSONObject()
    for (key in listOf("ready", "easytierRunning", "forceRelay", "autoRelayEscalated")) {
        if (obj.has(key)) out.put(key, obj.optBoolean(key, false))
    }
    val peers = obj.optJSONArray("peers")
    if (peers != null) {
        val arr = JSONArray()
        for (i in 0 until peers.length()) {
            val p = peers.optJSONObject(i) ?: continue
            arr.put(
                JSONObject()
                    .put("peerId", p.optString("peerId", ""))
                    .put("routeMode", p.optString("routeMode", ""))
                    .put("latencyMs", p.optInt("latencyMs", -1)),
            )
        }
        out.put("peers", arr)
    }
    return out
}

private fun parseArray(raw: String): JSONArray? = runCatching { JSONArray(raw) }.getOrNull()

/** 派生事件: seq 单调递增 (全进程唯一, 换会话也不回退), 游标语义与 PluginEvents 一致 */
private class CollabEvent(val seq: Long, val type: String, val data: JSONObject)

private class CollabPoll(val seq: Long, val truncated: Boolean, val events: List<CollabEvent>)

/**
 * 宿主侧派生变更流 (非破坏性, 只读引擎状态求差)。
 *
 * 语义: 每次任一 collab.* 方法被调用时采样一次; 与上一次采样相比的变化入缓冲。
 * 因此它是**合并式**变更流 (两次采样之间的多次变化会被折叠成一条), 不是逐事件日志 —— 插件按 since 游标
 * 轮询即可拿到"自上次以来变了什么"。会话身份 (active + 房间码) 变化时重置基线并补发 session 事件,
 * seq 不回退, 旧游标仍然有效 (只会读到更新的事件)。
 */
private object CollabEventFeed {

    private val lock = Any()
    private val buf = ArrayDeque<CollabEvent>()
    private var seq = 0L
    private var droppedThrough = 0L
    private var sessionKey: String? = null
    private var seeded = false
    private var layers: Map<String, Pair<String, Int>> = emptyMap()
    private var cursorPeers: Set<String> = emptySet()

    private fun emit(type: String, data: JSONObject) {
        seq++
        buf.addLast(CollabEvent(seq, type, data))
        while (buf.size > COLLAB_EVENT_CAP) {
            val dropped = buf.removeFirst()
            if (dropped.seq > droppedThrough) droppedThrough = dropped.seq
        }
    }

    fun sample(s: CollabSample) {
        synchronized(lock) {
            val key = if (s.active) "on:${s.roomCode}" else "off"
            if (key != sessionKey) {
                sessionKey = key
                seeded = false
                layers = emptyMap()
                cursorPeers = emptySet()
                emit(
                    if (s.active) "collab.session.started" else "collab.session.ended",
                    JSONObject().put("roomCode", s.roomCode),
                )
            }
            if (!s.active) {
                layers = emptyMap()
                cursorPeers = emptySet()
                return@synchronized
            }

            // 图层归属 / 权限变化 (按 uuid 键, 下标漂移不算变化)
            val next = LinkedHashMap<String, Pair<String, Int>>()
            val layerArr = parseArray(s.layersJson)
            if (layerArr != null) {
                for (i in 0 until layerArr.length()) {
                    val o = layerArr.optJSONObject(i) ?: continue
                    val uuid = o.optString("uuid", "")
                    if (uuid.isEmpty()) continue
                    val owner = o.optString("ownerPeerId", "")
                    val permission = o.optInt("collabPermission", 0)
                    next[uuid] = owner to permission
                    if (!seeded) continue
                    val prev = layers[uuid]
                    if (prev == null) {
                        emit(
                            "collab.layer.added",
                            JSONObject()
                                .put("uuid", uuid)
                                .put("ownerPeerId", owner)
                                .put("collabPermission", permission),
                        )
                    } else if (prev.first != owner || prev.second != permission) {
                        emit(
                            "collab.layer.changed",
                            JSONObject()
                                .put("uuid", uuid)
                                .put("ownerPeerId", owner)
                                .put("collabPermission", permission),
                        )
                    }
                }
                if (seeded) {
                    for (uuid in layers.keys) {
                        if (!next.containsKey(uuid)) emit("collab.layer.removed", JSONObject().put("uuid", uuid))
                    }
                }
            }
            layers = next

            // 远端光标**在/不在** (只发出现与消失, 不发移动 —— 光标每 33ms 动一次, 发移动会淹没缓冲)
            val peers = LinkedHashSet<String>()
            val cursorArr = parseArray(s.cursorsJson)
            if (cursorArr != null) {
                for (i in 0 until cursorArr.length()) {
                    val o = cursorArr.optJSONObject(i) ?: continue
                    val peerId = o.optString("peerId", "")
                    if (peerId.isNotEmpty()) peers.add(peerId)
                }
            }
            if (seeded) {
                for (peerId in peers) {
                    if (peerId !in cursorPeers) emit("collab.cursor.appeared", JSONObject().put("peerId", peerId))
                }
                for (peerId in cursorPeers) {
                    if (peerId !in peers) emit("collab.cursor.gone", JSONObject().put("peerId", peerId))
                }
            }
            cursorPeers = peers
            seeded = true
        }
    }

    fun poll(since: Long, max: Int): CollabPoll = synchronized(lock) {
        val out = ArrayList<CollabEvent>()
        for (e in buf) {
            if (e.seq <= since) continue
            if (out.size >= max) break
            out.add(e)
        }
        // 游标只推进到**已交付**的最后一条: 被 max 截断时剩余事件留给下一轮, 不会因为返回最新 seq 而被跳过
        val cursor = if (out.isEmpty()) seq else out[out.size - 1].seq
        CollabPoll(cursor, droppedThrough > since, out)
    }
}

internal val pluginCollabMethods: Map<String, PluginHostHandler> = mapOf(

    // 协同总览: 是否协同中 / 是否协同工程 / 房间码 / 裁剪后的网络状态
    "collab.state" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.COLLAB_READ)) return@to ctx.denied(PluginPermission.COLLAB_READ)
        val s = sampleCollab(ctx) ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        CollabEventFeed.sample(s)
        PluginHostBridge.ok(
            JSONObject()
                .put("active", s.active)
                .put("project", s.project)
                .put("roomCode", s.roomCode)
                .put("net", trimmedNet(s.netJson)),
        )
    },

    // 图层归属 / 权限元数据: 引擎 collabLayersMetaJson 原样下发
    "collab.layers" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.COLLAB_READ)) return@to ctx.denied(PluginPermission.COLLAB_READ)
        val s = sampleCollab(ctx) ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        CollabEventFeed.sample(s)
        val arr = parseArray(s.layersJson)
            ?: return@to PluginHostBridge.error("cannot read layer ownership")
        PluginHostBridge.ok(JSONObject().put("active", s.active).put("layers", arr))
    },

    // 远端光标快照: 引擎 collabPollCursorsJson 原样下发 (不额外拼装字段)
    "collab.cursors" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.COLLAB_READ)) return@to ctx.denied(PluginPermission.COLLAB_READ)
        val s = sampleCollab(ctx) ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        CollabEventFeed.sample(s)
        val arr = parseArray(s.cursorsJson)
            ?: return@to PluginHostBridge.error("cannot read remote cursors")
        PluginHostBridge.ok(JSONObject().put("active", s.active).put("cursors", arr))
    },

    // 派生变更流: since 游标 + 条数上限 (缺省 64, 上限 256)
    "collab.events" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.COLLAB_READ)) return@to ctx.denied(PluginPermission.COLLAB_READ)
        val since = ctx.args.optLong("since", 0L).coerceAtLeast(0L)
        val max = ctx.args.optInt("max", COLLAB_EVENT_DEFAULT_MAX).coerceIn(1, COLLAB_EVENT_MAX_PER_POLL)
        val s = sampleCollab(ctx) ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        CollabEventFeed.sample(s)
        val polled = CollabEventFeed.poll(since, max)
        val arr = JSONArray()
        for (e in polled.events) {
            arr.put(JSONObject().put("seq", e.seq).put("type", e.type).put("data", e.data))
        }
        PluginHostBridge.ok(
            JSONObject()
                .put("active", s.active)
                .put("seq", polled.seq)
                .put("truncated", polled.truncated)
                .put("events", arr),
        )
    },
)
