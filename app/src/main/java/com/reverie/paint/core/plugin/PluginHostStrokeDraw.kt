/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostStrokeDraw.kt - 插件 dab 级笔迹 (stroke.draw.begin / add / end / cancel / path)
 *
 * 方法表在 PluginHostMethods 里汇总; 本文件只负责自己这一域的权限门控/引擎往返/错误信封。
 *
 * 引擎语义 (ReverieCoreStroke.cpp pluginStrokeBegin / pluginStrokeDab / pluginStrokeEnd / pluginStrokeCancel):
 * - 插件给出**每一个墨点**的文档像素坐标, 引擎用当前笔刷走 KisPaintOp::paintAt 逐点落墨
 *   (不做预设 spacing 插值), 所以宿主侧不做任何路径重采样、不夹取、不补点。
 * - 与用户笔迹互斥且**用户优先**: touchStrokeStart 会先干净回滚插件会话; begin 遇到用户笔画在途
 *   一律拒绝 (-2), 宿主绝不打断用户笔画。
 * - 一笔 = 一个 KisTransaction, **不包 beginUndoMacro/endUndoMacro** (空宏会往 KUndo2QStack 塞空撤销步)。
 * - cancel 无残留像素; 零 dab 会话不留空撤销步; pluginStrokeDab 返回负数时引擎已干净回滚整个会话。
 * - pluginStrokeDab 的 stride 由**数组长度**推导: arrayLen >= count*6 走 stride 6, 否则 stride 3。
 *   因此宿主必须传长度恰为 count*6 的缓冲 —— 本域内部环恒为 stride 6, 排空缓冲固定 64*6 个 float,
 *   count<=64 时引擎恒判 stride 6, 不会误判成 stride 3。
 *
 * 线程 (硬要求):
 * - 一切 pluginStroke* JNI 只在 ctx.vm.engineSync { } 的 op 里调用 (runCore 投到 reverie-render FIFO),
 *   绝不在 JS 工作线程直调 (引擎单实例、无重入防护)。
 * - add **不做引擎往返**: 只把点拷进预分配 FloatArray 环形缓冲就返回 (host.invoke 阻塞期间 QuickJS
 *   deadline 不生效, 所以 add 必须短); 排空由本文件自己的后台泵线程经 engineSync 投到渲染线程,
 *   每个 op 最多 64 点 / 8ms 预算, 分批调 pluginStrokeDab。
 * - end / cancel / path 走 engineSync; end 先把环里剩余的点排空完再 pluginStrokeEnd()。
 * - **取消路径 (会话超时 / 授权纪元变化 / 文档代际变化) 禁止 mainRead / mainSync** —— 主线程自锁是已记录的
 *   缺陷类; 看门狗只跑在泵线程上, 只用 engineSync + @Volatile 守卫值。
 *
 * 本域**不写** PluginStrokeEvents: 那是其它插件 stroke.poll 的观察流, 写进去会污染它们。
 */
package com.reverie.paint.core.plugin

import android.os.SystemClock
import android.util.Base64
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.currentPluginAuthEpoch
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.ensureCollabLayerEditable
import com.reverie.paint.core.findLayerAndAncestorIds
import com.reverie.paint.core.isHistoryBlockedByTransform
import com.reverie.paint.core.isLayerEffectivelyHidden
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.pluginDocGeneration
import com.reverie.paint.core.pluginFilterSession
import com.reverie.paint.core.pluginGeometryBlockReason
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.refreshLayerThumbs
import com.reverie.paint.core.refreshUndoCounts
import com.reverie.paint.core.scheduleRender
import com.reverie.paint.core.triggerTimelapseCapture
import com.reverie.paint.model.LayerNodeType
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

// ---------------------------------------------------------------- 预算与上限

/** begin / cancel 的引擎往返预算 (纯校验 + 开会话, 无像素) */
private const val STROKE_DRAW_OP_TIMEOUT_MS = 4_000L

/** end / path 的引擎往返预算 (要把环里剩余点全部排空, 最坏 20000 点) */
private const val STROKE_DRAW_END_TIMEOUT_MS = 8_000L

/** 泵线程单次排空 op 的等待预算 (超时即放弃本次, 下一轮再投) */
private const val STROKE_DRAW_DRAIN_TIMEOUT_MS = 2_000L

/** 落笔门主线程往返预算 */
private const val STROKE_DRAW_GATE_TIMEOUT_MS = 500L

/** add 抢锁预算: 抢不到直接报错, 绝不把 JS 线程拖住 */
private const val STROKE_DRAW_ADD_LOCK_TIMEOUT_MS = 50L

/** 泵线程空闲轮询间隔 (看门狗最坏延迟 = 该值) */
private const val STROKE_DRAW_PUMP_IDLE_MS = 25L

/** 内部环固定 stride: [x, y, pressure, tiltX, tiltY, rotation] */
private const val STROKE_DRAW_STRIDE = 6

/** 单次 pluginStrokeDab 的最大点数 (排空缓冲即按此预分配) */
private const val STROKE_DRAW_DRAIN_BATCH = 64

/** 单个排空 op 的墙钟预算 */
private const val STROKE_DRAW_DRAIN_BUDGET_NS = 8_000_000L

/** 单会话点数上限 */
private const val STROKE_DRAW_MAX_POINTS = 20_000

/** 单次 add 点数上限 */
private const val STROKE_DRAW_MAX_ADD_POINTS = 1_024

/** 单会话时长上限 (看门狗据此强制 cancel) */
private const val STROKE_DRAW_SESSION_MAX_MS = 10_000L

/** base64 字符数上限: 1024 点 * stride 6 * 4 字节, 先于解码拦超大输入 */
private const val STROKE_DRAW_MAX_BASE64_CHARS = (STROKE_DRAW_MAX_ADD_POINTS * STROKE_DRAW_STRIDE * 4 + 2) / 3 * 4 + 64

private const val STROKE_OPEN = 0
private const val STROKE_CLOSING = 1
private const val STROKE_CLOSED = 2

// ---------------------------------------------------------------- 失败码映射

/** 引擎失败码 → 人读英文错误串 (宿主不把裸负数甩给插件) */
private fun pluginStrokeError(rc: Int): String = when (rc) {
    0 -> "ok"
    -1 -> "engine not ready (no document or no layers)"
    -2 -> "user stroke in progress"
    -3 -> "current layer is not paintable (group / background / locked / adjustment / mask)"
    -4 -> "no brush preset loaded"
    -5 -> "brush preset not supported (masked brush or non-incremental preset)"
    -6 -> "selection is active and the brush engine bypasses selection clipping"
    -7 -> "collaboration session active: plugin stroke drawing is not supported"
    -8 -> "stroke session is not open"
    -9 -> "invalid stroke arguments"
    -10 -> "target layer changed or document closed during the stroke"
    -11 -> "internal engine error"
    else -> "stroke failed (code $rc)"
}

// ---------------------------------------------------------------- 会话与环形缓冲

/**
 * 一次插件笔迹会话 (宿主侧)。
 *
 * [ring] 预分配 capacity*6 个 float, head/tail/count 由 [StrokeDrawHost.lock] 保护:
 * - 生产者 = 调用 add 的 JS 工作线程 (只做拷贝, 不做引擎往返);
 * - 消费者 = 渲染线程 (在 engineSync op 内分批弹出 → pluginStrokeDab), 因此只有一个消费者线程。
 */
private class StrokeDrawSession(
    val id: Long,
    val pluginId: String,
    val vm: PaintViewModel,
    val capacity: Int,
    val docGen: Int,
    val authEpoch: Int,
    val docWidth: Int,
    val docHeight: Int,
    var boundsCheck: Boolean,
    var undoBefore: Int,
    val startedAtMs: Long,
) {
    val ring = FloatArray(capacity * STROKE_DRAW_STRIDE)

    /** 下一个写入槽 / 下一个读取槽 (单位: 点) */
    var head = 0
    var tail = 0

    /** 环内未排空的点数 */
    var count = 0

    /** 本会话累计入环点数 / 已交给引擎的点数 / 引擎回报的 dab 数 */
    var accepted = 0
    var fed = 0
    var dabs = 0

    var state = STROKE_OPEN
    var failure: String? = null
}

private object StrokeDrawHost {

    val lock = ReentrantLock()

    /** 环非空 / 会话状态变化时唤醒泵线程 */
    val wake = lock.newCondition()

    var session: StrokeDrawSession? = null

    var nextId = 0L

    var pump: Thread? = null

    /** begin / path 互斥: 两个入口同时开会话会让后一个把前一个的引擎会话顶掉 */
    val starting = AtomicBoolean(false)

    /** 排空暂存: 长度恰为 64*6, 引擎据长度恒判 stride 6 */
    val scratch = FloatArray(STROKE_DRAW_DRAIN_BATCH * STROKE_DRAW_STRIDE)

    /** 从环尾弹出 [take] 个点写进 [dst] (调用方必须已持锁) */
    fun popInto(session: StrokeDrawSession, dst: FloatArray, take: Int) {
        val ring = session.ring
        val cap = session.capacity
        var t = session.tail
        var remaining = take
        var written = 0
        while (remaining > 0) {
            val chunk = minOf(remaining, cap - t)
            System.arraycopy(ring, t * STROKE_DRAW_STRIDE, dst, written * STROKE_DRAW_STRIDE, chunk * STROKE_DRAW_STRIDE)
            written += chunk
            t += chunk
            if (t >= cap) t -= cap
            remaining -= chunk
        }
        session.tail = t
        session.count -= take
    }
}

// ---------------------------------------------------------------- 点校验与入环

private const val POINT_OK = 0
private const val POINT_NOT_NUMBER = 1
private const val POINT_NOT_FINITE = 2
private const val POINT_OUT_OF_BOUNDS = 3
private const val POINT_BAD_PRESSURE = 4
private const val POINT_BAD_SENSOR = 5

private fun pointErrorMessage(code: Int, index: Int, field: String): String = when (code) {
    POINT_NOT_NUMBER -> "points[$index].$field must be a number"
    POINT_NOT_FINITE -> "points[$index].$field must be a finite number"
    POINT_OUT_OF_BOUNDS -> "point $index is outside the document bounds"
    POINT_BAD_PRESSURE -> "points[$index].pressure must be a finite number in 0..1"
    POINT_BAD_SENSOR -> "points[$index].$field must be a finite number"
    else -> "invalid point $index"
}

/**
 * 校验并写一个点。**不夹取**: 越界 / NaN / 非有限值一律报错 (引擎对 NaN 是静默 continue,
 * 宿主静默丢弃会让插件以为自己画上去了)。
 */
private fun validatePoint(
    session: StrokeDrawSession,
    x: Float,
    y: Float,
    p: Float,
    tx: Float,
    ty: Float,
    rot: Float,
): Int {
    if (!x.isFinite() || !y.isFinite()) return POINT_NOT_FINITE
    if (session.boundsCheck &&
        (x < 0f || y < 0f || x > session.docWidth.toFloat() || y > session.docHeight.toFloat())
    ) {
        return POINT_OUT_OF_BOUNDS
    }
    if (!p.isFinite() || p < 0f || p > 1f) return POINT_BAD_PRESSURE
    if (!tx.isFinite() || !ty.isFinite() || !rot.isFinite()) return POINT_BAD_SENSOR
    return POINT_OK
}

private fun writePoint(
    session: StrokeDrawSession,
    slot: Int,
    x: Float,
    y: Float,
    p: Float,
    tx: Float,
    ty: Float,
    rot: Float,
) {
    val o = slot * STROKE_DRAW_STRIDE
    val ring = session.ring
    ring[o] = x
    ring[o + 1] = y
    ring[o + 2] = p
    ring[o + 3] = tx
    ring[o + 4] = ty
    ring[o + 5] = rot
}

private fun commitPush(session: StrokeDrawSession, count: Int) {
    var h = session.head + count
    while (h >= session.capacity) h -= session.capacity
    session.head = h
    session.count += count
    session.accepted += count
}

/** JSON 扁平数组 → 环 (全有或全无; 调用方必须已持锁)。返回 null = 成功 */
private fun pushJsonPoints(
    session: StrokeDrawSession,
    arr: JSONArray,
    stride: Int,
    count: Int,
): String? {
    val cap = session.capacity
    val head = session.head
    for (i in 0 until count) {
        val base = i * stride
        val rawX = arr.opt(base)
        if (rawX !is Number) return pointErrorMessage(POINT_NOT_NUMBER, base, "x")
        val rawY = arr.opt(base + 1)
        if (rawY !is Number) return pointErrorMessage(POINT_NOT_NUMBER, base + 1, "y")
        val rawP = arr.opt(base + 2)
        if (rawP !is Number) return pointErrorMessage(POINT_NOT_NUMBER, base + 2, "pressure")
        val x = rawX.toFloat()
        val y = rawY.toFloat()
        val p = rawP.toFloat()
        var tx = 0f
        var ty = 0f
        var rot = 0f
        if (stride == STROKE_DRAW_STRIDE) {
            val rawTx = arr.opt(base + 3)
            if (rawTx !is Number) return pointErrorMessage(POINT_NOT_NUMBER, base + 3, "tiltX")
            val rawTy = arr.opt(base + 4)
            if (rawTy !is Number) return pointErrorMessage(POINT_NOT_NUMBER, base + 4, "tiltY")
            val rawRot = arr.opt(base + 5)
            if (rawRot !is Number) return pointErrorMessage(POINT_NOT_NUMBER, base + 5, "rotation")
            tx = rawTx.toFloat()
            ty = rawTy.toFloat()
            rot = rawRot.toFloat()
        }
        val code = validatePoint(session, x, y, p, tx, ty, rot)
        if (code != POINT_OK) {
            val field = when (code) {
                POINT_BAD_PRESSURE -> "pressure"
                POINT_BAD_SENSOR -> "tiltX / tiltY / rotation"
                else -> "x / y"
            }
            return pointErrorMessage(code, base, field)
        }
        var slot = head + i
        while (slot >= cap) slot -= cap
        writePoint(session, slot, x, y, p, tx, ty, rot)
    }
    commitPush(session, count)
    return null
}

/** base64 little-endian float32 → 环 (全有或全无; 调用方必须已持锁)。返回 null = 成功 */
private fun pushBase64Points(
    session: StrokeDrawSession,
    bytes: ByteArray,
    stride: Int,
    count: Int,
): String? {
    val cap = session.capacity
    val head = session.head
    for (i in 0 until count) {
        val base = i * stride * 4
        val x = floatAtLe(bytes, base)
        val y = floatAtLe(bytes, base + 4)
        val p = floatAtLe(bytes, base + 8)
        var tx = 0f
        var ty = 0f
        var rot = 0f
        if (stride == STROKE_DRAW_STRIDE) {
            tx = floatAtLe(bytes, base + 12)
            ty = floatAtLe(bytes, base + 16)
            rot = floatAtLe(bytes, base + 20)
        }
        val code = validatePoint(session, x, y, p, tx, ty, rot)
        if (code != POINT_OK) {
            val field = when (code) {
                POINT_BAD_PRESSURE -> "pressure"
                POINT_BAD_SENSOR -> "tiltX / tiltY / rotation"
                else -> "x / y"
            }
            return pointErrorMessage(code, i * stride, field)
        }
        var slot = head + i
        while (slot >= cap) slot -= cap
        writePoint(session, slot, x, y, p, tx, ty, rot)
    }
    commitPush(session, count)
    return null
}

/** 手写小端 float32 解码: 零对象分配, 不经 ByteBuffer */
private fun floatAtLe(b: ByteArray, o: Int): Float {
    val bits = (b[o].toInt() and 0xFF) or
        ((b[o + 1].toInt() and 0xFF) shl 8) or
        ((b[o + 2].toInt() and 0xFF) shl 16) or
        ((b[o + 3].toInt() and 0xFF) shl 24)
    return java.lang.Float.intBitsToFloat(bits)
}

// ---------------------------------------------------------------- 排空 (渲染线程)

/**
 * 在渲染线程把环里的点分批交给 pluginStrokeDab。
 *
 * [requireHost] / [requireOpen] 控制会话守卫: 泵线程要求"仍是当前会话且 OPEN";
 * end / path 的 op 自己负责收尾, 只要求会话对象匹配。
 * 返回 false = 引擎返回失败码 (会话已被引擎干净回滚), 失败串写进 session.failure。
 */
private fun drainIntoEngine(
    session: StrokeDrawSession,
    maxPoints: Int,
    budgetNs: Long,
    requireHost: Boolean,
    requireOpen: Boolean,
): Boolean {
    val scratch = StrokeDrawHost.scratch
    val lock = StrokeDrawHost.lock
    val startNs = System.nanoTime()
    var fed = 0
    while (fed < maxPoints) {
        val take = lock.withLock {
            if (requireHost && StrokeDrawHost.session !== session) return@withLock -1
            if (requireOpen && session.state != STROKE_OPEN) return@withLock -1
            val want = minOf(STROKE_DRAW_DRAIN_BATCH, session.count, maxPoints - fed)
            if (want <= 0) {
                0
            } else {
                StrokeDrawHost.popInto(session, scratch, want)
                want
            }
        }
        // 会话已被 end / cancel 接管: 本 op 不得再碰引擎
        if (take < 0) return true
        if (take == 0) break
        val rc = ReverieCoreBridge.pluginStrokeDab(scratch, take)
        if (rc < 0) {
            lock.withLock {
                session.failure = pluginStrokeError(rc)
                session.state = STROKE_CLOSED
            }
            return false
        }
        lock.withLock {
            session.fed += take
            session.dabs += rc
        }
        fed += take
        if (System.nanoTime() - startNs >= budgetNs) break
    }
    return true
}

// ---------------------------------------------------------------- 看门狗 / 泵线程

/** 只读 @Volatile 守卫值, 不碰主线程: 会话是否已过期 / 文档已切 / 授权已变 */
private fun staleReason(session: StrokeDrawSession, nowMs: Long): String? = when {
    nowMs - session.startedAtMs > STROKE_DRAW_SESSION_MAX_MS -> "stroke session timed out"
    session.docGen != session.vm.pluginDocGeneration -> "document changed during stroke session"
    session.authEpoch != currentPluginAuthEpoch() -> "plugin authorization changed during stroke session"
    else -> null
}

private fun clearSessionLocked(session: StrokeDrawSession) {
    if (StrokeDrawHost.session === session) StrokeDrawHost.session = null
    if (session.state == STROKE_OPEN) session.state = STROKE_CLOSED
    StrokeDrawHost.wake.signalAll()
}

/** 看门狗强制取消: 只经 engineSync, 绝不用 mainRead / mainSync */
private fun cancelStaleSession(session: StrokeDrawSession, reason: String) {
    val claimed = StrokeDrawHost.lock.withLock {
        if (StrokeDrawHost.session !== session || session.state != STROKE_OPEN) {
            false
        } else {
            session.state = STROKE_CLOSING
            session.failure = reason
            true
        }
    }
    if (!claimed) return
    PluginDiagnostics.log(
        "stroke.draw.watchdog",
        "plugin" to session.pluginId,
        "session" to session.id,
        "reason" to reason,
    )
    try {
        session.vm.engineSync(
            notify = true,
            timeoutMs = STROKE_DRAW_DRAIN_TIMEOUT_MS,
            afterMain = { runCatching { session.vm.scheduleRender(immediate = true) } },
        ) {
            ReverieCoreBridge.pluginStrokeCancel()
            true
        }
    } catch (_: Throwable) {
        // 引擎桥异常不得让泵线程死掉
    }
    StrokeDrawHost.lock.withLock { clearSessionLocked(session) }
}

private fun pumpLoop() {
    val lock = StrokeDrawHost.lock
    try {
        while (true) {
            var target: StrokeDrawSession? = null
            var reason: String? = null
            lock.withLock {
                while (true) {
                    val cur = StrokeDrawHost.session
                    if (cur == null || cur.state != STROKE_OPEN) {
                        // 无会话 / 正在收尾 (end / cancel 自己排空): 泵线程退出, 下次 begin 再起
                        StrokeDrawHost.pump = null
                        return
                    }
                    val stale = staleReason(cur, SystemClock.uptimeMillis())
                    if (stale != null) {
                        target = cur
                        reason = stale
                        return@withLock
                    }
                    if (cur.count > 0) {
                        target = cur
                        return@withLock
                    }
                    StrokeDrawHost.wake.await(STROKE_DRAW_PUMP_IDLE_MS, TimeUnit.MILLISECONDS)
                }
            }
            val session = target ?: continue
            val stale = reason
            if (stale != null) {
                cancelStaleSession(session, stale)
                continue
            }
            try {
                session.vm.engineSync(timeoutMs = STROKE_DRAW_DRAIN_TIMEOUT_MS) {
                    drainIntoEngine(
                        session = session,
                        maxPoints = STROKE_DRAW_DRAIN_BATCH,
                        budgetNs = STROKE_DRAW_DRAIN_BUDGET_NS,
                        requireHost = true,
                        requireOpen = true,
                    )
                }
            } catch (_: Throwable) {
                // 超时 / 桥异常: 下一轮重投即可
            }
        }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    } finally {
        lock.withLock { if (StrokeDrawHost.pump === Thread.currentThread()) StrokeDrawHost.pump = null }
    }
}

private fun ensurePumpLocked() {
    if (StrokeDrawHost.pump != null) return
    val thread = Thread({ pumpLoop() }, "reverie-plugin-stroke-drain").apply { isDaemon = true }
    StrokeDrawHost.pump = thread
    thread.start()
}

// ---------------------------------------------------------------- 门控

private class GateResult(val reason: String?, val bridgeFailed: Boolean)

/**
 * 复刻用户落笔门 (PaintViewModelTools.touchStrokeStart 的图层判定, 只读不改) + 落笔在途门。
 * 只能在主线程执行 (Compose 镜像状态)。
 */
private fun liveStrokeGate(ctx: PluginHostContext, index: Int): GateResult {
    var reason: String? = null
    var failed = false
    val ran = ctx.vm.mainRead(timeoutMs = STROKE_DRAW_GATE_TIMEOUT_MS) {
        val vm = ctx.vm
        val cur = vm.layers.firstOrNull { it.index == vm.currentLayerIndex }
        reason = when {
            vm.isStrokeSessionActive -> "user stroke in progress"
            vm.activeStrokeToolOverride != null -> "user stroke in progress"
            vm.pluginFilterSession != null -> "plugin filter session active"
            vm.isFilterAdjustActive -> "filter session active"
            vm.isHistoryBlockedByTransform -> "transform preview active"
            vm.liveTolSessionActive -> "live tolerance fill in progress"
            vm.isPresetLoading -> "brush preset is loading"
            vm.currentLayerIndex < 0 -> "no current layer"
            cur == null -> "layer mirror out of sync"
            vm.isLayerEffectivelyHidden(vm.currentLayerIndex) -> "current layer is hidden"
            cur.nodeType == LayerNodeType.ADJUSTMENT -> "adjustment layers are not drawable"
            LayerNodeType.isMask(cur.nodeType) -> "mask layers are not drawable"
            cur.isGroup -> "group layers are not drawable"
            cur.locked -> "current layer is locked"
            ctx.snap.collabActive && !vm.ensureCollabLayerEditable(index, showToast = false) ->
                "layer not editable in collaboration"
            else -> null
        }
        true
    }
    if (ran != true) failed = true
    return GateResult(reason, failed)
}

/**
 * 引擎真值复核: 必须与 pluginStrokeBegin 在**同一个 engineSync op** 内做 (快照会过期, 见 TOCTOU 教训)。
 * 只用 JNI 谓词, 不做主线程往返。
 */
private fun engineBeginGate(index: Int, targetId: Long): String? = when {
    ReverieCoreBridge.docWidth() <= 0 || ReverieCoreBridge.docHeight() <= 0 -> "empty document"
    ReverieCoreBridge.layerCount() <= index -> "layer index out of range"
    // 引擎会话画在引擎当前层上; 本域绝不 setCurrentLayer (中途切层会让引擎判 -10)
    ReverieCoreBridge.currentLayerIndex() != index -> "current layer changed during call"
    ReverieCoreBridge.layerId(index) != targetId -> "layer order changed during call"
    ReverieCoreBridge.filterPreviewActive() -> "filter session active"
    ReverieCoreBridge.layerIsGroup(index) ||
        ReverieCoreBridge.layerBackground(index) ||
        ReverieCoreBridge.layerLocked(index) ||
        ReverieCoreBridge.getAdjustmentLayerConfig(index).isNotBlank() ->
        "current layer is not paintable (group / background / locked / adjustment)"
    else -> null
}

// ---------------------------------------------------------------- 参数解析

/** stride: 缺省 6, 只接受 3 或 6 (引擎只认这两种布局) */
private fun strideArg(args: JSONObject): Int? {
    if (!args.has("stride") || args.isNull("stride")) return STROKE_DRAW_STRIDE
    val raw = args.opt("stride") as? Number ?: return null
    val d = raw.toDouble()
    if (d != 3.0 && d != 6.0) return null
    return d.toInt()
}

/** maxPoints: 缺省上限, 必须是 1..20000 的整数 (不静默夹取) */
private fun maxPointsArg(args: JSONObject): Int? {
    if (!args.has("maxPoints") || args.isNull("maxPoints")) return STROKE_DRAW_MAX_POINTS
    val raw = args.opt("maxPoints") as? Number ?: return null
    val d = raw.toDouble()
    if (!d.isFinite() || d != Math.floor(d) || d < 1.0 || d > STROKE_DRAW_MAX_POINTS.toDouble()) return null
    return d.toInt()
}

/** 可选 sessionId: 传了就必须与当前会话一致 (防跨会话误操作) */
private fun sessionIdArg(args: JSONObject): Long? {
    if (!args.has("sessionId") || args.isNull("sessionId")) return null
    val raw = args.opt("sessionId") as? Number ?: return Long.MIN_VALUE
    val d = raw.toDouble()
    if (!d.isFinite() || d != Math.floor(d)) return Long.MIN_VALUE
    return d.toLong()
}

private class PointSource(val arr: JSONArray?, val bytes: ByteArray?, val stride: Int, val count: Int, val error: String?)

/** 解出本次 add / path 的点来源 (不做引擎往返); base64 优先于 points */
private fun readPointSource(args: JSONObject): PointSource {
    val stride = strideArg(args)
        ?: return PointSource(null, null, 0, 0, "stride must be 3 or 6")
    val hasData = args.has("data") && !args.isNull("data")
    if (hasData) {
        val encoded = args.opt("data") as? String
            ?: return PointSource(null, null, stride, 0, "data must be a base64 string")
        if (encoded.isEmpty()) return PointSource(null, null, stride, 0, "data must not be empty")
        if (encoded.length > STROKE_DRAW_MAX_BASE64_CHARS) {
            return PointSource(
                null, null, stride, 0,
                "data too large (at most $STROKE_DRAW_MAX_ADD_POINTS points per call)",
            )
        }
        val bytes = try {
            Base64.decode(encoded, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            return PointSource(null, null, stride, 0, "data is not valid base64")
        } catch (_: OutOfMemoryError) {
            return PointSource(null, null, stride, 0, "out of memory")
        }
        val per = stride * 4
        if (bytes.isEmpty() || bytes.size % per != 0) {
            return PointSource(null, null, stride, 0, "data length must be a non-zero multiple of stride * 4")
        }
        val count = bytes.size / per
        if (count > STROKE_DRAW_MAX_ADD_POINTS) {
            return PointSource(
                null, null, stride, 0,
                "at most $STROKE_DRAW_MAX_ADD_POINTS points per call (got $count)",
            )
        }
        return PointSource(null, bytes, stride, count, null)
    }
    val arr = args.optJSONArray("points")
        ?: return PointSource(null, null, stride, 0, "points (flat array) or data (base64 float32 LE) required")
    val len = arr.length()
    if (len == 0 || len % stride != 0) {
        return PointSource(null, null, stride, 0, "points length must be a non-zero multiple of stride")
    }
    val count = len / stride
    if (count > STROKE_DRAW_MAX_ADD_POINTS) {
        return PointSource(
            null, null, stride, 0,
            "at most $STROKE_DRAW_MAX_ADD_POINTS points per call (got $count)",
        )
    }
    return PointSource(arr, null, stride, count, null)
}

/** 收笔后的镜像刷新 (照用户抬笔路径: 重绘 + 当前层缩略图 + 延时摄影 + 撤销计数) */
private fun refreshAfterStroke(vm: PaintViewModel) {
    vm.scheduleRender(immediate = true)
    val targetIds = if (vm.currentLayerIndex >= 0) {
        vm.findLayerAndAncestorIds(vm.currentLayerIndex).takeIf { it.isNotEmpty() }
    } else {
        null
    }
    vm.refreshLayerThumbs(onlyLayerIds = targetIds)
    vm.triggerTimelapseCapture(isChanged = true)
    vm.refreshUndoCounts()
}

/** begin / path 共用的宿主前置门: 返回完整错误信封或 null */
private fun beginPreGate(ctx: PluginHostContext): String? {
    pluginGeometryBlockReason(ctx.snap)?.let { return PluginHostBridge.error(it) }
    if (ctx.snap.docWidth <= 0 || ctx.snap.docHeight <= 0) return PluginHostBridge.error("empty document")
    if (isMainThread()) return PluginHostBridge.error("stroke.draw must be called off the main thread")
    val index = ctx.snap.currentLayerIndex
    if (index < 0) return PluginHostBridge.error("no current layer")
    val mirror = ctx.snap.layers.firstOrNull { it.index == index }
        ?: return PluginHostBridge.error("layer mirror out of sync")
    if (mirror.id == 0L) return PluginHostBridge.error("layer mirror out of sync")
    if (!ctx.layerEditable(index)) return ctx.notEditable()
    val gate = liveStrokeGate(ctx, index)
    if (gate.bridgeFailed) return ctx.vm.pluginSyncFailure("main thread timeout")
    gate.reason?.let { return PluginHostBridge.error(it) }
    return null
}

// ---------------------------------------------------------------- 方法实现

/**
 * stroke.draw.begin — 打开一次插件 dab 级笔迹会话。
 *
 * 参数: { maxPoints? (1..20000, 缺省 20000) }
 * 返回: { sessionId, capacity }
 * 权限: layer_write
 */
private fun strokeDrawBegin(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return ctx.denied(PluginPermission.LAYER_WRITE)
    beginPreGate(ctx)?.let { return it }
    val maxPoints = maxPointsArg(ctx.args)
        ?: return PluginHostBridge.error("maxPoints must be an integer in 1..$STROKE_DRAW_MAX_POINTS")
    val index = ctx.snap.currentLayerIndex
    val targetId = ctx.snap.layers.firstOrNull { it.index == index }?.id ?: 0L
    if (!StrokeDrawHost.starting.compareAndSet(false, true)) {
        return PluginHostBridge.error("another stroke session is starting")
    }
    try {
        if (StrokeDrawHost.lock.withLock { StrokeDrawHost.session != null }) {
            return PluginHostBridge.error("another plugin stroke session is already open")
        }
        var failure: String? = null
        var undoBefore = 0
        var boundsCheck = true
        val opened = ctx.vm.engineSync(timeoutMs = STROKE_DRAW_OP_TIMEOUT_MS) {
            val reason = engineBeginGate(index, targetId)
            if (reason != null) {
                failure = reason
                return@engineSync false
            }
            undoBefore = ReverieCoreBridge.undoCount()
            boundsCheck = !ReverieCoreBridge.isInfiniteCanvas()
            val rc = ReverieCoreBridge.pluginStrokeBegin()
            if (rc != 0) {
                failure = pluginStrokeError(rc)
                return@engineSync false
            }
            true
        } ?: return ctx.vm.pluginSyncFailure("engine timeout")
        if (!opened) return PluginHostBridge.error(failure ?: "cannot open stroke session")

        var conflict = false
        var sessionId = 0L
        StrokeDrawHost.lock.withLock {
            if (StrokeDrawHost.session != null) {
                conflict = true
            } else {
                sessionId = ++StrokeDrawHost.nextId
                StrokeDrawHost.session = StrokeDrawSession(
                    id = sessionId,
                    pluginId = ctx.pluginId,
                    vm = ctx.vm,
                    capacity = maxPoints,
                    docGen = ctx.vm.pluginDocGeneration,
                    authEpoch = currentPluginAuthEpoch(),
                    docWidth = ctx.snap.docWidth,
                    docHeight = ctx.snap.docHeight,
                    boundsCheck = boundsCheck,
                    undoBefore = undoBefore,
                    startedAtMs = SystemClock.uptimeMillis(),
                )
                ensurePumpLocked()
                StrokeDrawHost.wake.signalAll()
            }
        }
        if (conflict) {
            ctx.vm.engineSync(timeoutMs = STROKE_DRAW_OP_TIMEOUT_MS) {
                ReverieCoreBridge.pluginStrokeCancel()
                true
            }
            return PluginHostBridge.error("another plugin stroke session is already open")
        }
        PluginDiagnostics.log(
            "stroke.draw.begin",
            "plugin" to ctx.pluginId,
            "session" to sessionId,
            "capacity" to maxPoints,
            "layer" to index,
        )
        return PluginHostBridge.ok(JSONObject().put("sessionId", sessionId).put("capacity", maxPoints))
    } finally {
        StrokeDrawHost.starting.set(false)
    }
}

/**
 * stroke.draw.add — 追加墨点 (只写环形缓冲, 不做引擎往返)。
 *
 * 参数: { points:[x,y,p,...] | data:<base64 float32 LE>, stride?(3|6, 缺省 6), sessionId? }
 * 返回: { accepted, remaining }
 * 权限: layer_write
 */
private fun strokeDrawAdd(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return ctx.denied(PluginPermission.LAYER_WRITE)
    if (isMainThread()) return PluginHostBridge.error("stroke.draw.add must be called off the main thread")
    val wanted = sessionIdArg(ctx.args)
    if (wanted == Long.MIN_VALUE) return PluginHostBridge.error("sessionId must be an integer")
    val source = readPointSource(ctx.args)
    source.error?.let { return PluginHostBridge.error(it) }

    val lock = StrokeDrawHost.lock
    val locked = try {
        lock.tryLock(STROKE_DRAW_ADD_LOCK_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }
    if (!locked) return PluginHostBridge.error("stroke session busy")
    var failure: String? = null
    var accepted = 0
    var remaining = 0
    try {
        val session = StrokeDrawHost.session
        when {
            session == null || session.pluginId != ctx.pluginId ->
                failure = "no active stroke session"
            wanted != null && wanted != session.id ->
                failure = "stroke session mismatch"
            session.state != STROKE_OPEN ->
                failure = session.failure ?: "stroke session is closing"
            SystemClock.uptimeMillis() - session.startedAtMs > STROKE_DRAW_SESSION_MAX_MS ->
                failure = "stroke session timed out"
            source.count > session.capacity - session.accepted ->
                failure = "stroke session buffer full (remaining ${session.capacity - session.accepted})"
            else -> {
                val pushError = if (source.bytes != null) {
                    pushBase64Points(session, source.bytes, source.stride, source.count)
                } else {
                    pushJsonPoints(session, source.arr!!, source.stride, source.count)
                }
                if (pushError != null) {
                    failure = pushError
                } else {
                    accepted = source.count
                    remaining = session.capacity - session.accepted
                    StrokeDrawHost.wake.signalAll()
                }
            }
        }
    } finally {
        lock.unlock()
    }
    failure?.let { return PluginHostBridge.error(it) }
    return PluginHostBridge.ok(JSONObject().put("accepted", accepted).put("remaining", remaining))
}

/**
 * stroke.draw.end — 排空环形缓冲并提交这一笔 (一笔 = 一个撤销步)。
 *
 * 参数: { sessionId? }
 * 返回: { points, undoDelta, dabs }
 * 权限: layer_write
 */
private fun strokeDrawEnd(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return ctx.denied(PluginPermission.LAYER_WRITE)
    if (isMainThread()) return PluginHostBridge.error("stroke.draw.end must be called off the main thread")
    val wanted = sessionIdArg(ctx.args)
    if (wanted == Long.MIN_VALUE) return PluginHostBridge.error("sessionId must be an integer")

    val session = StrokeDrawHost.lock.withLock {
        val cur = StrokeDrawHost.session
        if (cur == null || cur.pluginId != ctx.pluginId) return PluginHostBridge.error("no active stroke session")
        if (wanted != null && wanted != cur.id) return PluginHostBridge.error("stroke session mismatch")
        if (cur.state != STROKE_OPEN) {
            return PluginHostBridge.error(cur.failure ?: "stroke session is closing")
        }
        cur.state = STROKE_CLOSING
        cur
    }

    var failure: String? = null
    var points = 0
    var dabs = 0
    var undoDelta = 0
    val committed = ctx.vm.engineSync(
        notify = true,
        timeoutMs = STROKE_DRAW_END_TIMEOUT_MS,
        afterMain = ctx.guardedAfterMain("stroke.draw.end") { refreshAfterStroke(ctx.vm) },
    ) {
        if (session.failure != null) {
            failure = session.failure
            return@engineSync false
        }
        // 环里剩余的点必须先全部排空, 再抬笔
        if (!drainIntoEngine(session, Int.MAX_VALUE, Long.MAX_VALUE, requireHost = true, requireOpen = false)) {
            failure = session.failure ?: "stroke dab failed"
            return@engineSync false
        }
        val rc = ReverieCoreBridge.pluginStrokeEnd()
        if (rc != 0) {
            failure = pluginStrokeError(rc)
            return@engineSync false
        }
        undoDelta = ReverieCoreBridge.undoCount() - session.undoBefore
        points = session.fed
        dabs = session.dabs
        true
    }
    StrokeDrawHost.lock.withLock { clearSessionLocked(session) }
    if (committed == null) return ctx.vm.pluginSyncFailure("engine timeout")
    if (!committed) return PluginHostBridge.error(failure ?: "cannot commit stroke session")
    PluginDiagnostics.log(
        "stroke.draw.end",
        "plugin" to ctx.pluginId,
        "session" to session.id,
        "points" to points,
        "dabs" to dabs,
        "undoDelta" to undoDelta,
    )
    return PluginHostBridge.ok(
        JSONObject()
            .put("points", points)
            .put("undoDelta", undoDelta)
            .put("dabs", dabs),
    )
}

/**
 * stroke.draw.cancel — 干净回滚这一笔 (无残留像素, 不留撤销步)。
 *
 * 参数: { sessionId? }
 * 返回: { }
 * 权限: layer_write
 */
private fun strokeDrawCancel(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return ctx.denied(PluginPermission.LAYER_WRITE)
    if (isMainThread()) return PluginHostBridge.error("stroke.draw.cancel must be called off the main thread")
    val wanted = sessionIdArg(ctx.args)
    if (wanted == Long.MIN_VALUE) return PluginHostBridge.error("sessionId must be an integer")

    val session = StrokeDrawHost.lock.withLock {
        val cur = StrokeDrawHost.session
        if (cur == null || cur.pluginId != ctx.pluginId) return PluginHostBridge.error("no active stroke session")
        if (wanted != null && wanted != cur.id) return PluginHostBridge.error("stroke session mismatch")
        if (cur.state != STROKE_OPEN) {
            return PluginHostBridge.error(cur.failure ?: "stroke session is closing")
        }
        cur.state = STROKE_CLOSING
        cur
    }

    var failure: String? = null
    val cancelled = ctx.vm.engineSync(
        notify = true,
        timeoutMs = STROKE_DRAW_OP_TIMEOUT_MS,
        afterMain = ctx.guardedAfterMain("stroke.draw.cancel") {
            ctx.vm.scheduleRender(immediate = true)
            ctx.vm.refreshLayerThumbs()
        },
    ) {
        val rc = ReverieCoreBridge.pluginStrokeCancel()
        // -8 = 引擎侧会话已被用户落笔顶掉: 本来就没有可回滚的东西, 按成功处理
        if (rc != 0 && rc != -8) {
            failure = pluginStrokeError(rc)
            return@engineSync false
        }
        true
    }
    StrokeDrawHost.lock.withLock { clearSessionLocked(session) }
    if (cancelled == null) return ctx.vm.pluginSyncFailure("engine timeout")
    if (!cancelled) return PluginHostBridge.error(failure ?: "cannot cancel stroke session")
    PluginDiagnostics.log("stroke.draw.cancel", "plugin" to ctx.pluginId, "session" to session.id)
    return PluginHostBridge.ok(JSONObject())
}

/**
 * stroke.draw.path — begin + add + end 一次调用 (覆盖 80% 场景), 单个引擎 op 内完成。
 *
 * 参数: { points:[x,y,p,...] | data:<base64 float32 LE>, stride?(3|6, 缺省 6), maxPoints? }
 * 返回: { points, undoDelta, dabs }
 * 权限: layer_write
 */
private fun strokeDrawPath(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return ctx.denied(PluginPermission.LAYER_WRITE)
    beginPreGate(ctx)?.let { return it }
    val maxPoints = maxPointsArg(ctx.args)
        ?: return PluginHostBridge.error("maxPoints must be an integer in 1..$STROKE_DRAW_MAX_POINTS")
    val source = readPointSource(ctx.args)
    source.error?.let { return PluginHostBridge.error(it) }
    if (source.count > maxPoints) {
        return PluginHostBridge.error("points exceed maxPoints ($maxPoints)")
    }
    val index = ctx.snap.currentLayerIndex
    val targetId = ctx.snap.layers.firstOrNull { it.index == index }?.id ?: 0L
    if (!StrokeDrawHost.starting.compareAndSet(false, true)) {
        return PluginHostBridge.error("another stroke session is starting")
    }
    try {
        if (StrokeDrawHost.lock.withLock { StrokeDrawHost.session != null }) {
            return PluginHostBridge.error("another plugin stroke session is already open")
        }
        // 会话对象只用于承载环形缓冲与统计, 不发布到宿主 (path 不需要看门狗与泵线程)
        val session = StrokeDrawSession(
            id = 0L,
            pluginId = ctx.pluginId,
            vm = ctx.vm,
            capacity = source.count,
            docGen = ctx.vm.pluginDocGeneration,
            authEpoch = currentPluginAuthEpoch(),
            docWidth = ctx.snap.docWidth,
            docHeight = ctx.snap.docHeight,
            boundsCheck = true,
            undoBefore = 0,
            startedAtMs = SystemClock.uptimeMillis(),
        )
        var failure: String? = null
        var points = 0
        var dabs = 0
        var undoDelta = 0
        val committed = ctx.vm.engineSync(
            notify = true,
            timeoutMs = STROKE_DRAW_END_TIMEOUT_MS,
            afterMain = ctx.guardedAfterMain("stroke.draw.path") { refreshAfterStroke(ctx.vm) },
        ) {
            val reason = engineBeginGate(index, targetId)
            if (reason != null) {
                failure = reason
                return@engineSync false
            }
            // 无限画布没有文档边界可越界: 用引擎真值覆盖快照口径
            session.boundsCheck = !ReverieCoreBridge.isInfiniteCanvas()
            session.undoBefore = ReverieCoreBridge.undoCount()
            val rc = ReverieCoreBridge.pluginStrokeBegin()
            if (rc != 0) {
                failure = pluginStrokeError(rc)
                return@engineSync false
            }
            val pushError = StrokeDrawHost.lock.withLock {
                if (source.bytes != null) {
                    pushBase64Points(session, source.bytes, source.stride, source.count)
                } else {
                    pushJsonPoints(session, source.arr!!, source.stride, source.count)
                }
            }
            if (pushError != null) {
                failure = pushError
                ReverieCoreBridge.pluginStrokeCancel()
                return@engineSync false
            }
            if (!drainIntoEngine(session, Int.MAX_VALUE, Long.MAX_VALUE, requireHost = false, requireOpen = false)) {
                failure = session.failure ?: "stroke dab failed"
                return@engineSync false
            }
            val endRc = ReverieCoreBridge.pluginStrokeEnd()
            if (endRc != 0) {
                failure = pluginStrokeError(endRc)
                return@engineSync false
            }
            undoDelta = ReverieCoreBridge.undoCount() - session.undoBefore
            points = session.fed
            dabs = session.dabs
            true
        }
        if (committed == null) return ctx.vm.pluginSyncFailure("engine timeout")
        if (!committed) return PluginHostBridge.error(failure ?: "cannot draw stroke path")
        PluginDiagnostics.log(
            "stroke.draw.path",
            "plugin" to ctx.pluginId,
            "points" to points,
            "dabs" to dabs,
            "undoDelta" to undoDelta,
        )
        return PluginHostBridge.ok(
            JSONObject()
                .put("points", points)
                .put("undoDelta", undoDelta)
                .put("dabs", dabs),
        )
    } finally {
        StrokeDrawHost.starting.set(false)
    }
}

internal val pluginStrokeDrawMethods: Map<String, PluginHostHandler> = mapOf(
    "stroke.draw.begin" to ::strokeDrawBegin,
    "stroke.draw.add" to ::strokeDrawAdd,
    "stroke.draw.end" to ::strokeDrawEnd,
    "stroke.draw.cancel" to ::strokeDrawCancel,
    "stroke.draw.path" to ::strokeDrawPath,
)
