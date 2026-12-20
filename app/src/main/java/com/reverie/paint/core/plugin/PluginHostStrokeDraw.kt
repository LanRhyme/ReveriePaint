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
 * - cancel 无残留像素; 零 dab 会话不留空撤销步; pluginStrokeDab 返回负数时引擎**多数路径**已干净回滚整个会话
 *   (validate / ensureSession / op 为空这三条会自己调 pluginStrokeCancel; -9 早退路径不会, 所以宿主仍补一次幂等回滚)。
 * - pluginStrokeBegin 开头若发现上一个会话没关干净会先自己 pluginStrokeCancel —— 宿主侧的孤儿引擎会话
 *   最迟在下一次 begin 被清掉, 但期间它持有瓦片快照, 所以任何超时/丢弃路径都要当场 best-effort 回滚。
 * - pluginStrokeCancel 在引擎侧无会话时返回 -8 (kPluginStrokeErrNotOpen), 且**只回滚插件事务**, 绝不碰用户笔画。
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
 * - end / cancel / path 走 engineSync; end 先把环里剩余的点**跨多个 op** 分批排空完再 pluginStrokeEnd()
 *   (绝不把最多 20000 点 / 313 次 dab 挤进一个渲染 op —— 那会必超 8s 预算并长占渲染线程)。
 * - **取消路径 (会话超时 / 授权纪元变化 / 文档代际变化) 禁止 mainRead / mainSync** —— 主线程自锁是已记录的
 *   缺陷类; 看门狗只跑在泵线程上, 只用 engineSync + @Volatile 守卫值。
 *
 * 本域**不写** PluginStrokeEvents: 那是其它插件 stroke.poll 的观察流, 写进去会污染它们。
 */
package com.reverie.paint.core.plugin

import android.os.SystemClock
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

/** end / path 的引擎往返预算 (分批排空 + 抬笔, 最坏 20000 点) */
private const val STROKE_DRAW_END_TIMEOUT_MS = 8_000L

/** 泵线程 / 分批排空单次 op 的等待预算 (超时即放弃本次, 下一轮再投) */
private const val STROKE_DRAW_DRAIN_TIMEOUT_MS = 2_000L

/** best-effort 引擎回滚 (pluginStrokeCancel, 无像素) 的等待预算 */
private const val STROKE_DRAW_ROLLBACK_TIMEOUT_MS = 2_000L

/** 落笔门主线程往返预算 */
private const val STROKE_DRAW_GATE_TIMEOUT_MS = 500L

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

/** kPluginStrokeErrNotOpen: 引擎侧本来就没有插件会话 (回滚幂等, 按成功处理) */
private const val STROKE_RC_NOT_OPEN = -8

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
 *
 * [decodeBuf] / [addReply] 是 add 热路径的会话级复用对象 (零分配铁律):
 * - base64 解码直接写进 [decodeBuf], 不再每次 add 新建最大 24KB 的 ByteArray;
 * - add 的返回信封复用 [addReply], 并**在持锁期间**完成序列化 (否则两条并发 add 会抢同一份字段)。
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
    decodeCapBytes: Int,
) {
    val ring = FloatArray(capacity * STROKE_DRAW_STRIDE)

    /** base64 解码复用缓冲 (字节数上界由调用方给; 0 = 本会话只走 JSON 数组) */
    val decodeBuf = ByteArray(decodeCapBytes)

    /** add 返回信封复用对象: 只在持锁期间改字段 + 序列化 */
    val addReply = JSONObject()

    /** 下一个写入槽 / 下一个读取槽 (单位: 点) */
    var head = 0
    var tail = 0

    /** 环内未排空的点数 */
    var count = 0

    /** 本会话累计入环点数 / 已交给引擎的点数 / 引擎回报的 dab 数 */
    var accepted = 0
    var fed = 0
    var dabs = 0

    /** 最近一次成功入环的点数 (add 的 accepted 字段) */
    var lastPush = 0

    @Volatile
    var state = STROKE_OPEN

    @Volatile
    var failure: String? = null

    /** 引擎侧会话确认已关 (抬笔 / 回滚成功); false 时 end / cancel 仍会补一次幂等回滚 */
    @Volatile
    var engineSettled = false

    /** 引擎在 dab 失败时已自行 pluginStrokeCancel (只有 -9 早退路径不会) */
    @Volatile
    var engineSelfRolledBack = false
}

internal fun pluginStrokeDrawActive(): Boolean = StrokeDrawHost.starting.get() || StrokeDrawHost.session != null

private object StrokeDrawHost {

    val lock = ReentrantLock()

    /** 环非空 / 会话状态变化时唤醒泵线程 */
    val wake = lock.newCondition()

    @Volatile
    var session: StrokeDrawSession? = null

    /**
     * 最近一次被清掉的宿主会话。泵线程落墨失败 / 看门狗 / 收尾超时把会话判死并清槽之后,
     * 没有它 end / cancel 就只会看到 "no active stroke session", 引擎侧的残留会话也没人收。
     */
    var lastClosed: StrokeDrawSession? = null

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
    session.lastPush = count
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

// ---------------------------------------------------------------- base64 零分配解码

private const val B64_WHITESPACE = -1
private const val B64_PADDING = -2
private const val B64_ILLEGAL = -3

private const val B64_DECODE_INVALID = -1
private const val B64_DECODE_OVERFLOW = -2

private fun b64Value(c: Char): Int {
    if (c in 'A'..'Z') return c.code - 'A'.code
    if (c in 'a'..'z') return c.code - 'a'.code + 26
    if (c in '0'..'9') return c.code - '0'.code + 52
    if (c == '+') return 62
    if (c == '/') return 63
    if (c == '=') return B64_PADDING
    if (c == '\n' || c == '\r' || c == ' ' || c == '\t') return B64_WHITESPACE
    return B64_ILLEGAL
}

/** base64 字符数 → 解码后字节数上界 (含填充与尾部空白的一格余量) */
private fun base64DecodeCap(encodedLen: Int): Int = (encodedLen / 4 + 1) * 3

/**
 * base64 → [dst] 零分配解码 (替代 `Base64.decode`, 那每次 add 都会新建最大 24KB 的 ByteArray)。
 *
 * 语义与 `Base64.DEFAULT` 对齐的部分: 标准字母表、允许 `=` 填充、允许换行/空格/制表符。
 * 更严格的部分: 非法字符直接判失败 (Base64 的宽松跳过会让坐标静默错位, 画错比报错更糟)。
 *
 * @return 解码后的字节数; [B64_DECODE_INVALID] = 非法 base64, [B64_DECODE_OVERFLOW] = 超出 [dst] 容量
 */
private fun decodeBase64Into(dst: ByteArray, src: String): Int {
    val cap = dst.size
    val n = src.length
    var written = 0
    var acc = 0
    var bits = 0
    var padded = false
    var i = 0
    while (i < n) {
        val v = b64Value(src[i])
        i++
        if (v == B64_WHITESPACE) continue
        if (v == B64_ILLEGAL) return B64_DECODE_INVALID
        if (v == B64_PADDING) {
            padded = true
            continue
        }
        if (padded) return B64_DECODE_INVALID
        acc = (acc shl 6) or v
        bits += 6
        if (bits >= 8) {
            bits -= 8
            if (written >= cap) return B64_DECODE_OVERFLOW
            dst[written++] = ((acc shr bits) and 0xFF).toByte()
        }
    }
    // 末尾只剩 1 个 base64 字符 (6 bit, 凑不出任何字节) 视为非法
    if (bits >= 6) return B64_DECODE_INVALID
    return written
}

// ---------------------------------------------------------------- 点来源解析与入环

private class PointSource(
    val arr: JSONArray?,
    val encoded: String?,
    val stride: Int,
    /** JSON 数组: 精确点数; base64: 解码前的点数上界 (解码后以精确值复核) */
    val countHint: Int,
    val error: String?,
)

/** 解出本次 add / path 的点来源 (不做引擎往返, **不解码**: 解码要写会话级复用缓冲, 必须在持锁后做) */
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
        val hint = base64DecodeCap(encoded.length) / (stride * 4)
        if (hint > STROKE_DRAW_MAX_ADD_POINTS) {
            return PointSource(
                null, null, stride, 0,
                "at most $STROKE_DRAW_MAX_ADD_POINTS points per call (got $hint)",
            )
        }
        return PointSource(null, encoded, stride, hint, null)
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

/**
 * 解码 (base64 → 会话级复用缓冲) 并把点写进环; 全有或全无。**调用方必须已持锁**。
 * 成功时点数写进 session.lastPush, 返回 null = 成功。
 */
private fun pushSourceInto(session: StrokeDrawSession, source: PointSource): String? {
    val room = session.capacity - session.accepted
    if (source.encoded != null) {
        val n = decodeBase64Into(session.decodeBuf, source.encoded)
        // 解码缓冲按 capacity*stride6*4 分配, 溢出即意味着点数已超本会话剩余容量
        if (n == B64_DECODE_OVERFLOW) return "stroke session buffer full (remaining $room)"
        if (n < 0) return "data is not valid base64"
        val per = source.stride * 4
        if (n == 0 || n % per != 0) {
            return "data length must be a non-zero multiple of stride * 4"
        }
        val count = n / per
        if (count > STROKE_DRAW_MAX_ADD_POINTS) {
            return "at most $STROKE_DRAW_MAX_ADD_POINTS points per call (got $count)"
        }
        if (count > room) return "stroke session buffer full (remaining $room)"
        return pushBase64Points(session, session.decodeBuf, source.stride, count)
    }
    val arr = source.arr ?: return "points (flat array) or data (base64 float32 LE) required"
    if (source.countHint > room) return "stroke session buffer full (remaining $room)"
    return pushJsonPoints(session, arr, source.stride, source.countHint)
}

// ---------------------------------------------------------------- 排空 (渲染线程)

/**
 * 在渲染线程把环里的点分批交给 pluginStrokeDab。
 *
 * [requireHost] / [requireOpen] 控制会话守卫: 泵线程要求"仍是当前会话且 OPEN";
 * end / path 的 op 自己负责收尾, 只要求会话对象匹配 (但 CLOSED 一律收手, 让中止路径的回滚不被迟到 op 搅黄)。
 * 返回 false = 引擎返回失败码 (会话已被引擎回滚), 失败串写进 session.failure。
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
            if (session.state == STROKE_CLOSED) return@withLock -1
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
                // 置 CLOSED = 判死: add 立刻拒绝, end / cancel / 泵线程据此走幂等回滚 + 清宿主。
                // **这里不能直接清宿主槽**: 清早了泵线程的回滚就可能打到下一个刚开的会话上。
                session.state = STROKE_CLOSED
                session.engineSettled = false
                session.engineSelfRolledBack = true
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

/**
 * 跨多个渲染 op 把环排空: 每个 op 最多 [STROKE_DRAW_DRAIN_BATCH] 点 / [STROKE_DRAW_DRAIN_BUDGET_NS] 墙钟。
 *
 * 绝不把最多 20000 点 (313 次 pluginStrokeDab) 塞进一个 op —— 那在低端机必超 8s 预算, 既长占渲染线程
 * (UI 卡顿) 又让插件拿到错误而墨已落下。每个 op 之间重新投 FIFO, 渲染线程有机会处理别的活。
 *
 * @return null = 环已排空; 非空 = 失败原因 (调用方必须中止并回滚引擎会话)
 */
private fun drainAcrossOps(
    session: StrokeDrawSession,
    deadlineMs: Long,
    requireHost: Boolean,
): String? {
    val lock = StrokeDrawHost.lock
    while (true) {
        val pending = lock.withLock {
            if (session.state == STROKE_CLOSED) return@withLock -1
            if (requireHost && StrokeDrawHost.session !== session) return@withLock -1
            session.count
        }
        if (pending < 0) return session.failure ?: "stroke session is no longer active"
        if (pending == 0) return null
        val drained = try {
            session.vm.engineSync(timeoutMs = STROKE_DRAW_DRAIN_TIMEOUT_MS) {
                drainIntoEngine(
                    session = session,
                    maxPoints = STROKE_DRAW_DRAIN_BATCH,
                    budgetNs = STROKE_DRAW_DRAIN_BUDGET_NS,
                    requireHost = requireHost,
                    requireOpen = false,
                )
            }
        } catch (_: Throwable) {
            null
        }
        if (drained == null) return "engine timeout while draining $pending points"
        if (drained == false) return session.failure ?: "stroke dab failed"
        if (SystemClock.uptimeMillis() >= deadlineMs) {
            return "draining $pending more points exceeded the ${STROKE_DRAW_END_TIMEOUT_MS}ms budget"
        }
    }
}

// ---------------------------------------------------------------- 引擎回滚 (幂等)

private const val ROLLBACK_UNCONFIRMED = 0
private const val ROLLBACK_REVERTED = 1
private const val ROLLBACK_NOTHING_OPEN = 2
private const val ROLLBACK_FAILED = 3

/**
 * 引擎会话的 best-effort 回滚: 只经 engineSync (绝不用 mainRead / mainSync)。
 *
 * 调用前提: 宿主侧已经认为会话不可用 (超时 / 被守卫丢弃 / 泵线程判死), **并且仍占着宿主会话槽或
 * `starting` 闸** —— 否则回滚可能打到另一个刚开的会话上。pluginStrokeCancel 在引擎侧无会话时返回 -8,
 * 且只回滚插件事务, 所以重复调用是幂等且安全的。
 */
private fun rollbackEngineSession(
    vm: PaintViewModel,
    pluginId: String,
    sessionId: Long,
    why: String,
): Int {
    val rc = try {
        vm.engineSync(timeoutMs = STROKE_DRAW_ROLLBACK_TIMEOUT_MS) {
            ReverieCoreBridge.pluginStrokeCancel()
        }
    } catch (_: Throwable) {
        null
    }
    return when {
        rc == null -> {
            PluginDiagnostics.log(
                "stroke.draw.orphan",
                "plugin" to pluginId,
                "session" to sessionId,
                "why" to why,
                "note" to "engine rollback not confirmed (timeout or dropped by run guards)",
            )
            ROLLBACK_UNCONFIRMED
        }
        rc == 0 -> {
            PluginDiagnostics.log("stroke.draw.rollback", "plugin" to pluginId, "session" to sessionId, "why" to why)
            ROLLBACK_REVERTED
        }
        rc == STROKE_RC_NOT_OPEN -> {
            PluginDiagnostics.log(
                "stroke.draw.rollback",
                "plugin" to pluginId,
                "session" to sessionId,
                "why" to why,
                "note" to "engine session already closed",
            )
            ROLLBACK_NOTHING_OPEN
        }
        else -> {
            PluginDiagnostics.log(
                "stroke.draw.rollbackFailed",
                "plugin" to pluginId,
                "session" to sessionId,
                "why" to why,
                "rc" to rc,
                "msg" to pluginStrokeError(rc),
            )
            ROLLBACK_FAILED
        }
    }
}

private fun rollbackSettled(status: Int): Boolean =
    status == ROLLBACK_REVERTED || status == ROLLBACK_NOTHING_OPEN

/** 回滚结论的人读后缀: 必须让插件分得清"墨没留下"和"墨可能已经落下" */
private fun rollbackNote(status: Int): String = when (status) {
    ROLLBACK_REVERTED -> "the stroke was rolled back, no ink was kept"
    ROLLBACK_NOTHING_OPEN -> "the engine session was already closed, the stroke may already be committed"
    ROLLBACK_FAILED -> "engine rollback failed, the stroke may already be committed"
    else -> "engine rollback was not confirmed, the stroke may already be committed"
}

// ---------------------------------------------------------------- 看门狗 / 泵线程

/** 只读 @Volatile 守卫值, 不碰主线程: 会话是否已过期 / 文档已切 / 授权已变 */
private fun staleReason(session: StrokeDrawSession, nowMs: Long): String? = when {
    nowMs - session.startedAtMs > STROKE_DRAW_SESSION_MAX_MS -> "stroke session timed out"
    session.docGen != session.vm.pluginDocGeneration -> "document changed during stroke session"
    session.authEpoch != currentPluginAuthEpoch() -> "plugin authorization changed during stroke session"
    else -> null
}

/**
 * 清宿主会话 (调用方必须已持锁)。幂等: 重复调用无副作用。
 * 只有宿主会话才会写 [StrokeDrawHost.lastClosed]; path 的局部会话不进宿主槽, 不能被 end / cancel 认领。
 * 统一把状态归一成 CLOSED (包括 CLOSING 收尾走完的), 这样 lastClosed 残骸才能被 end / cancel 幂等认领。
 */
private fun clearSessionLocked(session: StrokeDrawSession) {
    if (StrokeDrawHost.session === session) {
        StrokeDrawHost.session = null
        StrokeDrawHost.lastClosed = session
    }
    session.state = STROKE_CLOSED
    StrokeDrawHost.wake.signalAll()
}

/**
 * 强制收尾: 只经 engineSync, 绝不用 mainRead / mainSync。
 *
 * 认领 OPEN (看门狗判定过期) 与 CLOSED (泵线程落墨失败 / 收尾超时遗留) 两种宿主会话; CLOSING 说明
 * end / cancel / 另一条收尾在途, 让给它们。回滚必须在清宿主槽**之前**做完: 槽还占着, 别人就开不了新会话,
 * 回滚不可能打到别人的引擎会话上。
 */
private fun forceCloseSession(session: StrokeDrawSession, reason: String) {
    val claimed = StrokeDrawHost.lock.withLock {
        val cur = StrokeDrawHost.session
        if (cur !== session || session.state == STROKE_CLOSING) {
            false
        } else {
            if (session.state == STROKE_OPEN) session.state = STROKE_CLOSING
            if (session.failure == null) session.failure = reason
            true
        }
    }
    if (!claimed) return
    PluginDiagnostics.log(
        "stroke.draw.forceClose",
        "plugin" to session.pluginId,
        "session" to session.id,
        "reason" to reason,
    )
    val rc = try {
        session.vm.engineSync(
            notify = true,
            timeoutMs = STROKE_DRAW_DRAIN_TIMEOUT_MS,
            afterMain = { runCatching { session.vm.scheduleRender(immediate = true) } },
        ) {
            ReverieCoreBridge.pluginStrokeCancel()
        }
    } catch (_: Throwable) {
        // 引擎桥异常不得让泵线程死掉
        null
    }
    // 超时 / 被守卫丢弃 (触发原因恰恰就是代际或授权变化, 回滚本身也可能被同一个守卫丢掉):
    // 再补一次并如实记 orphan —— 宿主会话照样必须清, 否则 API 永久不可用。
    val status = when {
        rc == 0 -> ROLLBACK_REVERTED
        rc == STROKE_RC_NOT_OPEN -> ROLLBACK_NOTHING_OPEN
        rc != null -> ROLLBACK_FAILED
        else -> rollbackEngineSession(session.vm, session.pluginId, session.id, "forceClose: $reason")
    }
    StrokeDrawHost.lock.withLock {
        session.engineSettled = rollbackSettled(status)
        clearSessionLocked(session)
    }
}

private const val PUMP_DRAIN = 0
private const val PUMP_FORCE_CLOSE = 1

private fun pumpLoop() {
    val lock = StrokeDrawHost.lock
    try {
        while (true) {
            var target: StrokeDrawSession? = null
            var action = PUMP_DRAIN
            var reason: String? = null
            lock.withLock {
                while (true) {
                    val cur = StrokeDrawHost.session
                    if (cur == null) {
                        StrokeDrawHost.pump = null
                        return
                    }
                    val stale = staleReason(cur, SystemClock.uptimeMillis())
                    if (stale != null) {
                        target = cur
                        action = PUMP_FORCE_CLOSE
                        reason = stale
                        return@withLock
                    }
                    if (cur.state == STROKE_CLOSED) {
                        // 泵线程自己落墨失败 / 收尾 op 超时后判死的会话: 必须由泵线程回滚 + 清槽,
                        // 没人收的话 stroke.draw.* 会在进程内永久不可用
                        target = cur
                        action = PUMP_FORCE_CLOSE
                        reason = cur.failure ?: "stroke session is no longer open"
                        return@withLock
                    }
                    if (cur.state != STROKE_OPEN) {
                        // CLOSING: end / cancel / 看门狗自己收尾, 泵线程退出, 下次 begin 再起
                        StrokeDrawHost.pump = null
                        return
                    }
                    if (cur.count > 0) {
                        target = cur
                        return@withLock
                    }
                    StrokeDrawHost.wake.await(STROKE_DRAW_PUMP_IDLE_MS, TimeUnit.MILLISECONDS)
                }
            }
            val session = target ?: continue
            if (action == PUMP_FORCE_CLOSE) {
                forceCloseSession(session, reason ?: "stroke session is no longer usable")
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
                // 超时 / 桥异常: 下一轮重投即可 (若 op 其实已把会话判死, 下一轮走 PUMP_FORCE_CLOSE)
            }
        }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    } catch (t: Throwable) {
        // 泵线程意外死掉: 会话就没人排空也没人看门狗了, 当场强制收尾, 否则 stroke.draw.* 永久不可用
        PluginDiagnostics.log(
            "stroke.draw.pumpCrashed",
            "msg" to (t.message ?: t.javaClass.simpleName),
        )
        val cur = lock.withLock { StrokeDrawHost.session }
        if (cur != null) runCatching { forceCloseSession(cur, "stroke drain thread crashed") }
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

// ---------------------------------------------------------------- end / cancel 的会话认领

private class CloseClaim(val session: StrokeDrawSession?, val error: String?, val alreadyClosed: Boolean)

/**
 * end / cancel 的会话认领 (幂等, 调用方必须已持锁语义之外只读宿主槽):
 * - OPEN → 置 CLOSING, 调用方负责收尾;
 * - CLOSED (泵线程落墨失败 / 看门狗 / 超时已判死) → 仍然返回会话, 调用方补一次幂等回滚并清宿主。
 *   **不能早退**: 早退就是"宿主会话永不为 null + 引擎会话没人收"那类永久卡死的来源;
 * - CLOSING → 另一个收尾者 (看门狗 / 另一条 end) 在途, 早退等它清;
 * - 宿主槽已空但 [StrokeDrawHost.lastClosed] 是本插件未收尾的残骸 → 同样走幂等清理。
 */
private fun claimSessionForClose(ctx: PluginHostContext, wanted: Long?): CloseClaim =
    StrokeDrawHost.lock.withLock {
        val cur = StrokeDrawHost.session
        val target = when {
            cur != null -> if (cur.pluginId == ctx.pluginId) cur else null
            else -> StrokeDrawHost.lastClosed?.takeIf {
                it.pluginId == ctx.pluginId && it.state == STROKE_CLOSED && !it.engineSettled
            }
        }
        if (target == null) return@withLock CloseClaim(null, "no active stroke session", false)
        if (wanted != null && wanted != target.id) return@withLock CloseClaim(null, "stroke session mismatch", false)
        when (target.state) {
            STROKE_CLOSING -> CloseClaim(null, target.failure ?: "stroke session is closing", false)
            STROKE_CLOSED -> CloseClaim(target, null, true)
            else -> {
                target.state = STROKE_CLOSING
                CloseClaim(target, null, false)
            }
        }
    }

// ---------------------------------------------------------------- 方法实现

/**
 * 宿主槽里躺着一条已判死 (CLOSED) 却还没人收的会话时, 先回滚 + 清槽再让 begin / path 进。
 * 兜底"泵线程恰好不在 / 收尾 op 一直超时"这类没人收尾的情况, 保证 stroke.draw.* 不会永久不可用。
 */
private fun reclaimDeadSlot(ctx: PluginHostContext) {
    val dead = StrokeDrawHost.lock.withLock {
        val cur = StrokeDrawHost.session ?: return@withLock null
        if (cur.state != STROKE_CLOSED) return@withLock null
        cur.state = STROKE_CLOSING
        cur
    } ?: return
    val status = rollbackEngineSession(ctx.vm, dead.pluginId, dead.id, "reclaim dead session slot")
    StrokeDrawHost.lock.withLock {
        dead.engineSettled = rollbackSettled(status)
        clearSessionLocked(dead)
    }
}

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
        reclaimDeadSlot(ctx)
        if (StrokeDrawHost.lock.withLock { StrokeDrawHost.session != null }) {
            return PluginHostBridge.error("another plugin stroke session is already open")
        }
        var failure: String? = null
        var undoBefore = 0
        var boundsCheck = true
        val opened = try {
            ctx.vm.engineSync(timeoutMs = STROKE_DRAW_OP_TIMEOUT_MS) {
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
            }
        } catch (_: Throwable) {
            null
        }
        if (opened == null) {
            // 超时 / 被守卫丢弃: op 可能已经在渲染线程跑完 pluginStrokeBegin, 引擎会话成孤儿 →
            // 趁 starting 闸还握在手里补一次幂等回滚 (不会打到别人的会话上)
            rollbackEngineSession(ctx.vm, ctx.pluginId, 0L, "begin engine timeout")
            return ctx.vm.pluginSyncFailure("engine timeout")
        }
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
                    // add 的 base64 解码缓冲: 会话级一次分配, 之后每次 add 零分配
                    decodeCapBytes = minOf(maxPoints, STROKE_DRAW_MAX_ADD_POINTS) * STROKE_DRAW_STRIDE * 4,
                )
                ensurePumpLocked()
                StrokeDrawHost.wake.signalAll()
            }
        }
        if (conflict) {
            val rc = try {
                ctx.vm.engineSync(timeoutMs = STROKE_DRAW_OP_TIMEOUT_MS) {
                    ReverieCoreBridge.pluginStrokeCancel()
                }
            } catch (_: Throwable) {
                null
            }
            if (rc != 0 && rc != STROKE_RC_NOT_OPEN) {
                PluginDiagnostics.log(
                    "stroke.draw.rollbackFailed",
                    "plugin" to ctx.pluginId,
                    "why" to "begin conflict",
                    "rc" to (rc ?: "timeout"),
                )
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

    // 零等待抢锁: 泵线程在 popInto 内紧凑持锁, ReentrantLock 非公平时 50ms 等待可能连续抢不到,
    // 把 JS 线程拖在 host.invoke 里 (QuickJS deadline 期间不生效) → 宁可报 busy 让插件自减速
    if (!StrokeDrawHost.lock.tryLock()) return PluginHostBridge.error("stroke session busy")
    var failure: String? = null
    var reply: String? = null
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
            else -> {
                val pushError = pushSourceInto(session, source)
                if (pushError != null) {
                    failure = pushError
                } else {
                    StrokeDrawHost.wake.signalAll()
                    // 信封对象复用, 且**在锁内**完成序列化: 两条并发 add 不能抢同一份字段
                    val value = session.addReply
                    value.put("accepted", session.lastPush)
                    value.put("remaining", session.capacity - session.accepted)
                    reply = PluginHostBridge.ok(value)
                }
            }
        }
    } finally {
        StrokeDrawHost.lock.unlock()
    }
    failure?.let { return PluginHostBridge.error(it) }
    return reply ?: PluginHostBridge.error("stroke session busy")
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

    val claim = claimSessionForClose(ctx, wanted)
    claim.error?.let { return PluginHostBridge.error(it) }
    val session = claim.session!!
    val lock = StrokeDrawHost.lock

    if (claim.alreadyClosed) {
        // 会话已被判死 (泵线程落墨失败 / 看门狗 / 上一条 end 超时): 绝不再抬笔,
        // 只补一次幂等回滚 + 清宿主, 然后把死因如实报给插件
        val status = rollbackEngineSession(ctx.vm, ctx.pluginId, session.id, "end on an already closed session")
        lock.withLock {
            session.engineSettled = rollbackSettled(status)
            clearSessionLocked(session)
        }
        return PluginHostBridge.error(session.failure ?: "stroke session is closing")
    }

    // 环里剩余的点必须先全部排空再抬笔 —— 分批跨 op, 每 op 最多 64 点 / 8ms
    val deadlineMs = SystemClock.uptimeMillis() + STROKE_DRAW_END_TIMEOUT_MS
    val drainError = drainAcrossOps(session, deadlineMs, requireHost = true)
    if (drainError != null) {
        val fed = lock.withLock {
            session.state = STROKE_CLOSED
            session.failure = session.failure ?: drainError
            session.fed
        }
        // 回滚必须在清宿主之前做: 宿主槽还占着, 别人开不了新会话, 回滚打不到别人的引擎会话上
        val status = rollbackEngineSession(ctx.vm, ctx.pluginId, session.id, "end drain: $drainError")
        lock.withLock {
            session.engineSettled = rollbackSettled(status)
            clearSessionLocked(session)
        }
        val note = if (session.engineSelfRolledBack) {
            "the engine rolled back the stroke, no ink was kept"
        } else {
            rollbackNote(status)
        }
        return PluginHostBridge.error("stroke.draw.end failed after $fed points: $drainError; $note")
    }

    var failure: String? = null
    var points = 0
    var dabs = 0
    var undoDelta = 0
    val committed = try {
        ctx.vm.engineSync(
            notify = true,
            timeoutMs = STROKE_DRAW_END_TIMEOUT_MS,
            afterMain = ctx.guardedAfterMain("stroke.draw.end") { refreshAfterStroke(ctx.vm) },
        ) {
            if (session.failure != null) {
                failure = session.failure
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
    } catch (_: Throwable) {
        null
    }
    val rollbackStatus = if (committed == true) null else rollbackEngineSession(
        ctx.vm,
        ctx.pluginId,
        session.id,
        if (committed == null) "end timed out" else "end rejected: $failure",
    )
    lock.withLock {
        session.engineSettled = committed != null || rollbackSettled(rollbackStatus ?: ROLLBACK_UNCONFIRMED)
        clearSessionLocked(session)
    }
    if (committed == null) {
        val fed = lock.withLock { session.fed }
        return PluginHostBridge.error(
            "stroke.draw.end timed out after $fed points: " +
                rollbackNote(rollbackStatus ?: ROLLBACK_UNCONFIRMED),
        )
    }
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

    val claim = claimSessionForClose(ctx, wanted)
    claim.error?.let { return PluginHostBridge.error(it) }
    val session = claim.session!!

    // alreadyClosed 也照走一遍: pluginStrokeCancel 在引擎无会话时返回 -8, 幂等, 顺带兜住"宿主已死但引擎还开着"
    val rc = try {
        ctx.vm.engineSync(
            notify = true,
            timeoutMs = STROKE_DRAW_OP_TIMEOUT_MS,
            afterMain = ctx.guardedAfterMain("stroke.draw.cancel") {
                ctx.vm.scheduleRender(immediate = true)
                ctx.vm.refreshLayerThumbs()
            },
        ) {
            ReverieCoreBridge.pluginStrokeCancel()
        }
    } catch (_: Throwable) {
        null
    }
    val status = if (rc == null) {
        rollbackEngineSession(ctx.vm, ctx.pluginId, session.id, "cancel timed out")
    } else {
        null
    }
    StrokeDrawHost.lock.withLock {
        session.engineSettled = rc != null || rollbackSettled(status ?: ROLLBACK_UNCONFIRMED)
        clearSessionLocked(session)
    }
    if (rc == null) return ctx.vm.pluginSyncFailure("engine timeout")
    // -8 = 引擎侧会话已被用户落笔顶掉 / 本来就没有可回滚的东西: 按成功处理
    if (rc != 0 && rc != STROKE_RC_NOT_OPEN) {
        return PluginHostBridge.error(pluginStrokeError(rc))
    }
    PluginDiagnostics.log("stroke.draw.cancel", "plugin" to ctx.pluginId, "session" to session.id)
    return PluginHostBridge.ok(JSONObject())
}

/**
 * stroke.draw.path — begin + add + end 一次调用 (覆盖 80% 场景)。
 *
 * 拆成 "开会话 op → 分批排空 op → 抬笔 op": 绝不把全部点塞进一个渲染 op, 也绝不在超时后
 * 悄悄留下已落的墨 —— 中止时一律先回滚再如实告知插件墨是否已经留下。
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
    if (source.countHint > maxPoints) {
        return PluginHostBridge.error("points exceed maxPoints ($maxPoints)")
    }
    val index = ctx.snap.currentLayerIndex
    val targetId = ctx.snap.layers.firstOrNull { it.index == index }?.id ?: 0L
    if (!StrokeDrawHost.starting.compareAndSet(false, true)) {
        return PluginHostBridge.error("another stroke session is starting")
    }
    try {
        reclaimDeadSlot(ctx)
        if (StrokeDrawHost.lock.withLock { StrokeDrawHost.session != null }) {
            return PluginHostBridge.error("another plugin stroke session is already open")
        }
        // 会话对象只用于承载环形缓冲与统计, 不发布到宿主 (path 不需要看门狗与泵线程)
        val session = StrokeDrawSession(
            id = 0L,
            pluginId = ctx.pluginId,
            vm = ctx.vm,
            capacity = maxOf(1, minOf(maxPoints, source.countHint)),
            docGen = ctx.vm.pluginDocGeneration,
            authEpoch = currentPluginAuthEpoch(),
            docWidth = ctx.snap.docWidth,
            docHeight = ctx.snap.docHeight,
            boundsCheck = true,
            undoBefore = 0,
            startedAtMs = SystemClock.uptimeMillis(),
            decodeCapBytes = source.encoded?.let { base64DecodeCap(it.length) } ?: 0,
        )
        var failure: String? = null
        val opened = try {
            ctx.vm.engineSync(timeoutMs = STROKE_DRAW_OP_TIMEOUT_MS) {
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
                true
            }
        } catch (_: Throwable) {
            null
        }
        if (opened == null) {
            val status = rollbackEngineSession(ctx.vm, ctx.pluginId, 0L, "path begin engine timeout")
            return PluginHostBridge.error("stroke.draw.path timed out before any ink: ${rollbackNote(status)}")
        }
        if (!opened) return PluginHostBridge.error(failure ?: "cannot draw stroke path")

        // 入环是纯宿主内存操作, 不占渲染线程
        var pushError: String? = null
        StrokeDrawHost.lock.withLock { pushError = pushSourceInto(session, source) }
        if (pushError != null) {
            StrokeDrawHost.lock.withLock { session.state = STROKE_CLOSED }
            val status = rollbackEngineSession(ctx.vm, ctx.pluginId, 0L, "path push: $pushError")
            return PluginHostBridge.error("$pushError; ${rollbackNote(status)}")
        }

        val deadlineMs = SystemClock.uptimeMillis() + STROKE_DRAW_END_TIMEOUT_MS
        val drainError = drainAcrossOps(session, deadlineMs, requireHost = false)
        if (drainError != null) {
            val fed = StrokeDrawHost.lock.withLock {
                // 置 CLOSED: 排队中的排空 op 与迟到的 op 一律收手, 不再往引擎里送墨
                session.state = STROKE_CLOSED
                session.failure = session.failure ?: drainError
                session.fed
            }
            val status = rollbackEngineSession(ctx.vm, ctx.pluginId, 0L, "path drain: $drainError")
            val note = if (session.engineSelfRolledBack) {
                "the engine rolled back the stroke, no ink was kept"
            } else {
                rollbackNote(status)
            }
            return PluginHostBridge.error("stroke.draw.path aborted after $fed points: $drainError; $note")
        }

        var points = 0
        var dabs = 0
        var undoDelta = 0
        val committed = try {
            ctx.vm.engineSync(
                notify = true,
                timeoutMs = STROKE_DRAW_END_TIMEOUT_MS,
                afterMain = ctx.guardedAfterMain("stroke.draw.path") { refreshAfterStroke(ctx.vm) },
            ) {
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
        } catch (_: Throwable) {
            null
        }
        if (committed != true) {
            // 抬笔 op 超时 / 被丢弃: 墨可能已经提交, 补一次幂等回滚并如实告知
            StrokeDrawHost.lock.withLock { session.state = STROKE_CLOSED }
            val status = rollbackEngineSession(
                ctx.vm,
                ctx.pluginId,
                0L,
                if (committed == null) "path end timed out" else "path end rejected: $failure",
            )
            val fed = StrokeDrawHost.lock.withLock { session.fed }
            return if (committed == null) {
                PluginHostBridge.error(
                    "stroke.draw.path timed out after $fed points: ${rollbackNote(status)}",
                )
            } else {
                PluginHostBridge.error(failure ?: "cannot draw stroke path")
            }
        }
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
