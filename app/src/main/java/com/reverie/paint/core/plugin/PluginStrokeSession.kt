/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginStrokeSession.kt - 插件工具「落笔期回调」(stroke callback) 的常驻 QuickJS 会话
 *
 * 形态照 PluginSurfaceSandbox 抄 (16MiB 堆 / 1MiB 栈 / 常驻实例 / 立即销毁路径), 但语义有三处硬差异:
 *
 *  1. **绝不阻塞宿主落笔线程**: 落笔线程只做「锁内拷贝一份轨迹 + 入队 + signal」就返回; 真正的
 *     JS 调用跑在会话自己的派发线程 ("reverie-plugin-stroke-dispatch") 上, 连建沙盒/求值脚本也是
 *     派发线程的事 (ensureReady 只是把 spec 交出去, 不等沙盒建好)。回调结果写进一个 @Volatile
 *     不可变补丁, 宿主下一帧取用 —— 宿主永远不等 JS。
 *
 *  2. **不碰 runSeq / eventFloor**: 常驻会话**不调** beginPluginRun() (它会推进 runSeq/eventFloor,
 *     顶掉在途宏, 反之亦然)。会话只用自己的队列与派发线程, 对宿主分发层零侵入,
 *     因此也不会被新起的脚本/控制台/面板运行顶掉。
 *
 *  3. **回调内禁止 host.invoke**: 任何写桥都会把回调拖到 1.5~2.5s, 且 QuickJS 的中断 handler 在
 *     host.invoke 阻塞期间不生效 (见 ReverieCorePluginJs.cpp jsHostInvoke), 回调预算形同虚设。
 *     这里用**哨兵运行令牌**把它落成实际限制: 会话沙盒的 PluginScriptRuntime.runToken 被设成
 *     [STROKE_CALLBACK_TOKEN] (永不等于 pluginScriptRunSeq), 于是 host.invoke 走到
 *     PluginHostBridge.invoke → dispatchPluginHostApi 的 runSeq 校验时立刻被拒
 *     (信封 `script run superseded`), 一次主线程/引擎线程往返都不会发生, 读写方法一律不可达。
 *     代价: 回调里也拿不到只读查询 (stroke.latest / layers.list 等同样被拒)。
 *
 *  4. **ctx.snapshot 由会话直接注入** (仍然不走 host.invoke, 因此既不阻塞也没有新权限): 宿主在**提交那一刻**
 *     (落笔线程, 实际是主线程) 把文档尺寸 / 视图态 / 笔刷 / 选区读进 [PluginStrokeBatch.snapshot] 这个
 *     复用实例, 会话只在派发线程把这份**基本类型副本**序列化进 ctx —— 派发线程永远不碰 Compose 快照状态,
 *     落笔线程也不会为取快照等任何人。取不到的分组**整组缺席** (键不存在 = 未知, 绝不填假值)。
 *
 *  5. **回调图形输出 overlay**: 返回值白名单的第 5 个键 (与 size/opacity/flow/secondaryColor 并列)。
 *     派发线程解析并把图元**一次编译**成 [PluginOverlayItem], 写进一个 @Volatile 单槽
 *     ([peekPendingOverlay] / [takePendingOverlay]); **主线程**由 [PluginStrokeParamApply] 按 pluginId
 *     限频 install 到**回调专用层** (与既有 overlay.set 的宿主层分属两层, 互不覆盖), 权限口径同为
 *     LAYER_READ; 抬笔 / 断开 / 工具退出由 endStroke 同一条路径清空, 不留悬空图形。
 *
 * 失败降级: 单次超时/异常/非法返回 → 丢弃本次参数、保留上一次成功补丁, 宿主无感;
 * 连续失败 ≥ [MAX_CONSECUTIVE_FAILURES] → 标记 [isDisconnected]、销毁常驻沙盒并通知宿主
 * (由 [disconnectListener] 在主线程上 exitPluginTool()), 但**绝不 touchCancel** —— 已落的墨要保留。
 *
 * 生命周期: 停用 / 卸载 / 授权变更 / 工具改选 → [destroyByPlugin] / [destroy] (立即, 无宽限期:
 * 落笔回调没有"面板关掉但还可能再打开"的宽限语义, 宽限只会白占 16MiB);
 * 文档切换由 spec.isStillValid() 复核 (文档代际 + 授权纪元) 在每次 submit / 建仓时自动作废。
 */
package com.reverie.paint.core.plugin

import android.os.SystemClock
import androidx.compose.ui.graphics.Path
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs

/** 落笔回调阶段 */
internal enum class PluginStrokePhase { START, MOVE, END }

/**
 * 回调 ctx.snapshot 的一份**主线程**只读快照 (基本类型 + 分组位掩码; 整笔复用同一个实例, 零分配)。
 *
 * 由宿主在**提交那一刻**填好 (见 CanvasTouchViewToolGesture 的 capturePluginStrokeSnapshot), 会话在
 * [PluginStrokeSession.submit] 内随轨迹一起拷走, 派发线程只把它序列化进 ctx JSON —— 派发线程
 * **永不**读 Compose 快照状态, 落笔线程也**永不**为取快照阻塞。
 *
 * 缺失语义: [known] 的每一位代表"这一帧宿主确实取到了真值"; 没取到的分组在 ctx 里**整组缺席**
 * (键不存在 = 未知), 绝不用 0 / false 之类的假值顶替。
 */
internal class PluginStrokeSnapshot {

    companion object {
        /** doc: {width, height} (文档像素) */
        const val KNOWN_DOC = 1

        /** view: {zoom, rotationDeg, docToScreenScale, viewportWidth, viewportHeight, panX, panY, flipX, flipY} */
        const val KNOWN_VIEW = 2

        /** brush: {size, opacity, flow, color} (与参数补丁同一口径) */
        const val KNOWN_BRUSH = 4

        /** selection: {active} */
        const val KNOWN_SELECTION = 8
    }

    /** 已知分组位掩码; 0 = 这一帧什么都没取到 (ctx 里整个 snapshot 缺席) */
    var known: Int = 0

    var docWidth: Int = 0
    var docHeight: Int = 0

    var zoom: Float = 0f
    var rotationDeg: Float = 0f
    var docToScreenScale: Float = 0f
    var viewportWidth: Float = 0f
    var viewportHeight: Float = 0f
    var panX: Float = 0f
    var panY: Float = 0f
    var flipX: Boolean = false
    var flipY: Boolean = false

    var snapSize: Double = 0.0
    var snapOpacity: Double = 0.0
    var snapFlow: Double = 0.0

    /** 宿主当前前景色字面量 (#RRGGBB / #AARRGGBB); 只有通过十六进制校验才会置 KNOWN_BRUSH */
    var snapColor: String = ""

    var selectionActive: Boolean = false

    /** 复用前复位: 只清"已知"位即可, 数值字段在重新置位时才写 */
    fun reset() {
        known = 0
        snapColor = ""
    }

    /** 整份拷贝 (全基本类型 + 一个 String 引用, 零对象分配) */
    fun copyFrom(src: PluginStrokeSnapshot) {
        known = src.known
        docWidth = src.docWidth
        docHeight = src.docHeight
        zoom = src.zoom
        rotationDeg = src.rotationDeg
        docToScreenScale = src.docToScreenScale
        viewportWidth = src.viewportWidth
        viewportHeight = src.viewportHeight
        panX = src.panX
        panY = src.panY
        flipX = src.flipX
        flipY = src.flipY
        snapSize = src.snapSize
        snapOpacity = src.snapOpacity
        snapFlow = src.snapFlow
        snapColor = src.snapColor
        selectionActive = src.selectionActive
    }
}

/**
 * 一次回调的轨迹批 (调用方整笔复用一个实例, 会话只读不持有)。
 *
 * 数组定长, 写满即止 ([add] 返回 false); 会话在 [PluginStrokeSession.submit] 内同步拷走一份,
 * 因此调用方提交后可以立刻复用/清空。
 */
internal class PluginStrokeBatch(capacity: Int = DEFAULT_CAPACITY) {

    companion object {
        const val DEFAULT_CAPACITY = 64
    }

    val capacity: Int = capacity

    var phase: PluginStrokePhase = PluginStrokePhase.MOVE
    var strokeSeq: Long = 0L
    var layerId: Long = 0L
    var layerIndex: Int = 0
    var isStylus: Boolean = false

    /** 提交时刻 (uptimeMillis): 回调 ctx 的顶层 t, 由会话在拷贝时写入 */
    var t: Long = 0L

    var count: Int = 0
        private set

    val x = FloatArray(capacity)
    val y = FloatArray(capacity)
    val pressure = FloatArray(capacity)
    val tiltX = FloatArray(capacity)
    val tiltY = FloatArray(capacity)
    val time = LongArray(capacity)

    /** 本批提交时刻的主线程只读快照 (调用方在 submit 前填好; 会话随轨迹一起拷走) */
    val snapshot = PluginStrokeSnapshot()

    fun clear() {
        count = 0
        snapshot.reset()
    }

    fun add(x: Float, y: Float, pressure: Float, tiltX: Float, tiltY: Float, timeMs: Long): Boolean {
        if (count >= capacity) return false
        val i = count
        this.x[i] = x
        this.y[i] = y
        this.pressure[i] = pressure
        this.tiltX[i] = tiltX
        this.tiltY[i] = tiltY
        this.time[i] = timeMs
        count = i + 1
        return true
    }

    /**
     * 显式降级: 丢掉最旧的一半点, 保留最新点 (调用方在"这一批没被会话受理"且缓冲已满时调用,
     * 保证随后还能写入新点而不必静默截断)。
     *
     * 这不是"静默截断轨迹": 只在提交被拒 (未就绪 / 已断开 / 队列满) 且缓冲写满时发生,
     * 丢弃的永远是**最旧**的点, 最新轨迹始终保真; 起笔/抬笔批从不走这里。
     */
    fun dropOldestHalf() {
        val keep = count / 2
        val drop = count - keep
        if (drop <= 0) return
        if (keep > 0) {
            System.arraycopy(x, drop, x, 0, keep)
            System.arraycopy(y, drop, y, 0, keep)
            System.arraycopy(pressure, drop, pressure, 0, keep)
            System.arraycopy(tiltX, drop, tiltX, 0, keep)
            System.arraycopy(tiltY, drop, tiltY, 0, keep)
            System.arraycopy(time, drop, time, 0, keep)
        }
        count = keep
    }

    /** 整批拷贝 (基本类型数组 arraycopy, 零对象分配) */
    fun copyFrom(src: PluginStrokeBatch, submitTimeMs: Long) {
        phase = src.phase
        strokeSeq = src.strokeSeq
        layerId = src.layerId
        layerIndex = src.layerIndex
        isStylus = src.isStylus
        val n = if (src.count < capacity) src.count else capacity
        count = n
        if (n > 0) {
            System.arraycopy(src.x, 0, x, 0, n)
            System.arraycopy(src.y, 0, y, 0, n)
            System.arraycopy(src.pressure, 0, pressure, 0, n)
            System.arraycopy(src.tiltX, 0, tiltX, 0, n)
            System.arraycopy(src.tiltY, 0, tiltY, 0, n)
            System.arraycopy(src.time, 0, time, 0, n)
        }
        snapshot.copyFrom(src.snapshot)
        t = submitTimeMs
    }
}

/**
 * 一次回调产出的图形输出 (派发线程解析并**预编译**成绘制图元; 主线程 install 到回调专用层)。
 *
 * - 图元种类只有 rect / line / path 三种, 单次回调 ≤ [PluginStrokeSession] 里的 32 条上限;
 * - [clear] = 先清空该插件的回调专用层; [items] 为空且 [clear] 为真 = 一次纯清空;
 * - 坐标系与既有 overlay.set 完全一致: 所有几何量都是**文档像素**;
 * - 未知图元类型 / 未知字段 / 非法数值一律在解析期**整体拒绝** (不静默丢弃, 也不部分生效)。
 */
internal class PluginStrokeOverlayRequest(
    val pluginId: String,
    val strokeSeq: Long,
    val clear: Boolean,
    val items: List<PluginOverlayItem>,
    val commandCount: Int,
)

/**
 * 一次成功回调产出的参数补丁 (不可变; null 字段 = 不改该项)。
 *
 * [seq] 单调递增, 宿主用它判断"这一帧的补丁是不是新的"; 失败时宿主继续沿用上一份补丁。
 * [overlay] 是与参数并列的图形输出通道 (null = 本次不改回调专用层)。
 */
internal class PluginStrokePatch(
    val seq: Long,
    val size: Float?,
    val opacity: Float?,
    val flow: Float?,
    val secondaryColor: String?,
    val overlay: PluginStrokeOverlayRequest? = null,
) {
    val isEmpty: Boolean
        get() = size == null && opacity == null && flow == null && secondaryColor == null

    /** 本补丁是否带图形输出 (图形走主线程 install, 不经过渲染线程的笔刷通道) */
    val hasOverlay: Boolean get() = overlay != null
}

/**
 * 会话规格: 由宿主 (core/PaintViewModelPluginTools.kt) 按当前选中的插件工具组装。
 *
 * [isStillValid] 在**任意线程**调用 (只读 @Volatile 的文档代际 / 授权纪元, 不碰 Compose 快照状态),
 * 返回 false 即表示文档已切换或授权已变, 会话必须立刻作废。
 */
internal class PluginStrokeSpec(
    val pluginId: String,
    val toolKey: String,
    val scriptPath: String,
    val onStart: String,
    val onMove: String,
    val onEnd: String,
    val intervalMs: Int,
    val sourceProvider: () -> String?,
    val isStillValid: () -> Boolean,
) {
    /** 除回调本身 (sourceProvider / isStillValid 是行为而非身份) 外全部一致才算同一个会话 */
    fun matches(other: PluginStrokeSpec): Boolean =
        pluginId == other.pluginId &&
            toolKey == other.toolKey &&
            scriptPath == other.scriptPath &&
            onStart == other.onStart &&
            onMove == other.onMove &&
            onEnd == other.onEnd &&
            intervalMs == other.intervalMs
}

internal object PluginStrokeSession {

    private const val SESSION_MEMORY_LIMIT = 16L * 1024 * 1024
    private const val SESSION_STACK_LIMIT = 1L * 1024 * 1024
    private const val SESSION_EVAL_TIMEOUT_MS = 5_000L

    /**
     * 单次回调预算: 远小于脚本常规 10s call 预算 (PaintViewModelPluginScript.SCRIPT_CALL_TIMEOUT_MS)。
     *
     * 落笔回调的语义是"下一帧生效", 超过一帧半还没有结果就已经没有意义了; 300ms 同时给 C++ 侧中断
     * handler 留出打断余量 (PluginScriptRuntime.callBlocking 的宿主等待上限是 timeoutMs + 2000,
     * 那是派发线程的上限, 与宿主落笔线程无关)。
     */
    const val CALLBACK_TIMEOUT_MS = 300L

    /** 连续失败上限: 达到即通知宿主断开工具 */
    const val MAX_CONSECUTIVE_FAILURES = 3

    /** 待派发队列容量 (满了先丢最旧的 move, 起笔/抬笔永不丢) */
    private const val PENDING_CAP = 8

    /**
     * 起笔/抬笔的硬上限: 队列里只剩 START/END 时**绝不因容量丢弃本次提交** (丢了 END, JS 会永远
     * 停在 start 态, 下一笔的 MOVE 挂在上一个笔画上)。它们每个笔画只有各一个且按序消费, 正常不会
     * 堆积; 只有派发线程长时间卡住时才会临时超限, 故给一个兜底上限: 到了它就丢**最旧**的一条
     * (必然是上一笔的 START —— 少一次起笔远好过丢 END 卡死状态机)。
     */
    private const val PENDING_HARD_CAP = PENDING_CAP + 8

    /** 批缓冲复用池上限 */
    private const val POOL_CAP = 4

    /**
     * 哨兵运行令牌: 永不等于 pluginScriptRunSeq, 用来把"回调内禁止 host.invoke"落成实际限制
     * (分发层的 runSeq 校验会立刻拒绝, 一次引擎/主线程往返都不发生)。
     */
    /**
     * 落笔回调会话的运行令牌: 永不等于 pluginScriptRunSeq, 因此回调里的 host.invoke 会被分发层
     * 一律拒绝 (回调绝不能阻塞落笔线程去调宿主方法)。但**诊断通道必须放行** —— 否则回调里
     * host.log 永远没有输出, 整条链路不可观测; 见 dispatchPluginHostApi 的 __log 分支。
     */
    internal const val STROKE_CALLBACK_TOKEN = Long.MIN_VALUE

    /** JS 回调没有返回值时 C++ 拼出的信封原文 (不是合法 JSON, 需单独识别 = "不改参数") */
    private const val UNDEFINED_VALUE_ENVELOPE = "{\"ok\":true,\"value\":undefined}"

    private val ALLOWED_PATCH_KEYS = setOf("size", "opacity", "flow", "secondaryColor", "overlay")
    private val HEX_COLOR = Regex("^#[0-9a-fA-F]{6}$")

    // ---------------------------------------------------------------- 回调图形输出 (overlay) 上限

    /** 单次回调最多多少条图元 (与既有 overlay.set 的 128 条不同: 回调是每帧热路径, 给更紧的上限) */
    private const val OVERLAY_MAX_COMMANDS = 32

    /** 单条 path 的点数上限 (与控件树 canvas 解析器同口径) */
    private const val OVERLAY_MAX_PATH_POINTS = 64

    /** 线宽范围 (文档像素; 与控件树 canvas 解析器同口径, 细于 1 屏幕像素由最小线宽档位表兜底) */
    private const val OVERLAY_MIN_STROKE_WIDTH = 0.25f
    private const val OVERLAY_MAX_STROKE_WIDTH = 32f
    private const val OVERLAY_DEFAULT_STROKE_WIDTH = 1.5f

    /** 坐标绝对值上限 (文档像素): 有限且不过分离谱, 防止 NaN / Infinity / 天文数字进绘制 */
    private const val OVERLAY_MAX_ABS_COORD = 1.0e7f

    /** overlay 对象自身只收这两个键 */
    private val OVERLAY_KEYS = setOf("commands", "clear")

    /** 各图元类型允许的字段 (未知字段一律拒绝, 不静默忽略) */
    private val RECT_KEYS = setOf("type", "x", "y", "w", "h", "color", "fill", "strokeWidth", "radius")
    private val LINE_KEYS = setOf("type", "x1", "y1", "x2", "y2", "color", "strokeWidth")
    private val PATH_KEYS = setOf("type", "points", "color", "closed", "fill", "strokeWidth")

    /** 颜色字面量: #RRGGBB 或 #AARRGGBB (与既有 overlay 同口径) */
    private val OVERLAY_COLOR = Regex("^#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?$")

    private class Live(val spec: PluginStrokeSpec, val runtime: PluginScriptRuntime)

    private class Parsed(val ok: Boolean, val patch: PluginStrokePatch?, val error: String?, val fatal: Boolean)

    private class OverlayParsed(val request: PluginStrokeOverlayRequest?, val error: String?)

    private val lock = ReentrantLock()
    private val workAvailable = lock.newCondition()

    /** 常驻沙盒 (null = 尚未建好 / 已销毁) */
    private var session: Live? = null

    /** 已交出但派发线程还没开始建的规格 */
    private var pendingSpec: PluginStrokeSpec? = null

    /**
     * 派发线程**正在建**的规格 (沙盒创建 + 脚本求值最长可达数秒)。
     *
     * 必须与 pendingSpec 分开: 建仓期间 session 与 pendingSpec 同时为 null, 若不认这个标记,
     * 落笔的 START 提交会被判成"无会话"直接拒收 —— 而第一笔必然落在这个窗口里。
     */
    private var buildingSpec: PluginStrokeSpec? = null

    private var worker: Thread? = null

    private val queue = ArrayDeque<PluginStrokeBatch>(PENDING_CAP)
    private val pool = ArrayDeque<PluginStrokeBatch>(POOL_CAP)

    private var lastMoveSubmitMs = 0L
    private var patchSeq = 0L
    private var failures = 0

    @Volatile
    private var latestPatch: PluginStrokePatch? = null

    /**
     * 回调图形输出的单槽 (派发线程写, 主线程取; 原子引用, 永不阻塞任何一方)。
     *
     * 主线程由 [PluginStrokeParamApply] 在每次被会话受理的提交后 pump 一次: 先 [peekPendingOverlay]
     * 判断是否要装 (限频 / 归属 / 权限), 再 [takePendingOverlay] 取走。抬笔后 [dropPendingOverlay]
     * 与 endStroke 的清空同一条路径, 迟到的图形不会留在画布上。
     */
    private val pendingOverlay = AtomicReference<PluginStrokeOverlayRequest?>(null)

    /** 主线程: 看一眼待装的图形输出 (不消费; 限频未放行时保留它等下一次 pump) */
    fun peekPendingOverlay(): PluginStrokeOverlayRequest? = pendingOverlay.get()

    /** 主线程: 取走待装的图形输出 (取走即作废, 不会重复 install) */
    fun takePendingOverlay(): PluginStrokeOverlayRequest? = pendingOverlay.getAndSet(null)

    /** 主线程 / 会话作废路径: 丢弃在途图形输出 (已 install 的内容由调用方清层) */
    fun dropPendingOverlay() {
        pendingOverlay.set(null)
    }

    @Volatile
    private var disconnected: Boolean = false

    @Volatile
    private var failureCount: Int = 0

    /**
     * 断开闩锁: 连续失败达到上限时置位, 供宿主**区分两条取消路径** ——
     * 用户主动取消 (手势层取消/撤销) 与会话断开 (工具被宿主退出)。
     * 断开路径**绝不能 touchCancel** (已落的墨要保留), 故这个标志必须活得比 [destroy] 久
     * (宿主 `exitPluginTool()` 是先 destroy 再切工具, 视图侧的工具 setter 稍后才跑)。
     * 只在 [ensureReady] 真正重新武装会话时清除, [consumeDisconnectLatch] 读后即清。
     */
    @Volatile
    private var disconnectLatched: Boolean = false

    /** 连续失败达到上限时在派发线程回调一次 (宿主负责跳主线程 exitPluginTool; 会话自己不碰 UI) */
    @Volatile
    var disconnectListener: ((String) -> Unit)? = null

    /** 最近一次成功回调产出的参数补丁 (线程安全快照; null = 还没有任何成功回调) */
    fun latestPatch(): PluginStrokePatch? = latestPatch

    /** 连续失败次数 (成功一次即归零) */
    val consecutiveFailures: Int get() = failureCount

    /** 是否已因连续失败断开 (断开后不再受理提交, 直到 [destroy] 复位) */
    val isDisconnected: Boolean get() = disconnected

    /**
     * 读并清断开闩锁: true = "这次取消是会话断开造成的", 调用方必须按**保留墨迹**收尾
     * (只发 END / 复位会话状态, 正常收笔), 不得 touchCancel。
     */
    fun consumeDisconnectLatch(): Boolean {
        if (!disconnectLatched) return false
        disconnectLatched = false
        return true
    }

    /** 当前是否挂着断开闩锁 (只读探测, 不消费) */
    fun disconnectLatched(): Boolean = disconnectLatched

    /** 会话沙盒是否已建好可用 */
    val isReady: Boolean get() = lock.withLock { session != null }

    // ---------------------------------------------------------------- 生命周期

    /**
     * 确保当前工具的常驻回调沙盒就绪 (**不阻塞**: 建沙盒 + 求值脚本都在派发线程完成)。
     *
     * 同一 [spec] 重复调用是 O(1) 空操作; 换了工具/脚本/回调名/间隔则旧会话立刻作废并重建。
     * 返回 false = 已断开 (调用方按"该工具本次不落笔回调"处理)。
     */
    fun ensureReady(spec: PluginStrokeSpec): Boolean {
        var victim: Live? = null
        lock.withLock {
            if (disconnected) return false
            // 重新武装 = 新的一笔: 之前的断开闩锁作废 (此后任何取消都按"用户主动"处理)
            disconnectLatched = false
            val cur = session
            // 复用前必须复核**旧会话自己的**有效性: matches() 只比 spec 字段, 不比闭包里捕获的
            // 文档代际 / 授权纪元; 复用已过期的会话会让下一笔的 submit 复核必然失败。
            if (cur != null && cur.spec.matches(spec) && cur.runtime.isAlive && cur.spec.isStillValid()) return true
            val pending = pendingSpec ?: buildingSpec
            if (pending != null && pending.matches(spec)) return true
            // 换工具 / 换脚本 / 旧沙盒已死: 旧会话立刻作废 (宽限期对落笔回调没有意义, 只会白占 16MiB)
            if (cur != null || pendingSpec != null || buildingSpec != null) victim = invalidateLocked(resetState = true)
            pendingSpec = spec
            if (worker == null) {
                worker = Thread({ runLoop() }, "reverie-plugin-stroke-dispatch").apply {
                    isDaemon = true
                    start()
                }
            }
            workAvailable.signalAll()
        }
        victim?.runtime?.destroy()
        return true
    }

    /** 立即销毁会话 (退出插件工具 / 工具改选 / 文档切换 / 停用 / 卸载); 同时复位补丁与失败计数 */
    fun destroy() {
        var victim: Live? = null
        lock.withLock {
            victim = invalidateLocked(resetState = true)
            workAvailable.signalAll()
        }
        victim?.runtime?.destroy()
    }

    /** 插件停用 / 卸载 / 覆盖升级 / 改授权时调用 */
    fun destroyByPlugin(pluginId: String) {
        val hit = lock.withLock {
            session?.spec?.pluginId == pluginId || pendingSpec?.pluginId == pluginId
        }
        if (hit) destroy()
    }

    /** 文档切换/退出时调用 (与 PluginSurfaceSandbox.destroyAll 同一挂接点) */
    fun destroyAll() = destroy()

    // ---------------------------------------------------------------- 提交

    /**
     * 提交一次回调 (**永不阻塞宿主落笔线程**: 锁内只做轨迹拷贝 + 入队)。
     *
     * 返回 false = 本次未受理 (未就绪 / 已断开 / 节流丢弃 / 轨迹含非有限值 / 队列满),
     * 这些都不算失败, 不计入 [consecutiveFailures]。
     */
    fun submit(source: PluginStrokeBatch): Boolean {
        var victim: Live? = null
        var accepted = false
        lock.withLock {
            if (disconnected) {
                PluginDiagnostics.log("stroke.submit.disconnected")
                return false
            }
            val spec = session?.spec ?: pendingSpec ?: buildingSpec ?: run {
                PluginDiagnostics.log("stroke.submit.noSpec", "phase" to source.phase.name)
                return false
            }
            // 文档代际 / 授权纪元复核: 换文档或改授权后旧会话立刻作废, 不再往新文档派发
            if (!spec.isStillValid()) {
                PluginDiagnostics.log("stroke.submit.stale", "phase" to source.phase.name)
                victim = invalidateLocked(resetState = true)
                workAvailable.signalAll()
            } else if (!isFiniteBatch(source)) {
                PluginDiagnostics.log("stroke.submit.nonFinite", "phase" to source.phase.name, "n" to source.count)
            } else if (acceptLocked(source, spec)) {
                accepted = true
                workAvailable.signalAll()
            } else {
                PluginDiagnostics.log("stroke.submit.throttled", "phase" to source.phase.name)
            }
        }
        victim?.runtime?.destroy()
        return accepted
    }

    /** 调用方必须已持锁: 节流 + 合法化 + 合并/溢出 + 入队 */
    private fun acceptLocked(source: PluginStrokeBatch, spec: PluginStrokeSpec): Boolean {
        val now = SystemClock.uptimeMillis()
        if (source.phase == PluginStrokePhase.MOVE && now - lastMoveSubmitMs < spec.intervalMs) return false
        // NaN / Infinity 会让 C++ 侧 JS_ParseJSON 失败: 直接丢弃本次, 不为一个坏批去烧一次回调
        if (!isFiniteBatch(source)) return false

        // 连续的 move 只保留最新一份 (派发线程忙时不必把中间轨迹全喂给 JS)
        if (queue.isNotEmpty() && queue.last().phase == PluginStrokePhase.MOVE &&
            source.phase == PluginStrokePhase.MOVE
        ) {
            recycleLocked(queue.removeLast())
        }
        while (queue.size >= PENDING_CAP) {
            val idx = queue.indexOfFirst { it.phase == PluginStrokePhase.MOVE }
            // 只剩起笔/抬笔: 这两类是会话状态机的一部分, **不得因容量丢弃本次提交**
            // (丢了 END, JS 会停在 start 态, 下一笔的 MOVE 挂在上一个笔画上)。
            // 允许队列为它们临时超限; 到了硬上限才丢最旧的一条 (必然是上一笔的 START)。
            if (idx < 0) {
                if (queue.size >= PENDING_HARD_CAP) recycleLocked(queue.removeFirst())
                break
            }
            recycleLocked(queue.removeAt(idx))
        }

        val pooled = pool.removeLastOrNull()
        // 调用方批比池里的缓冲大时按需换一块更大的, 绝不静默截断轨迹
        val batch = if (pooled != null && pooled.capacity >= source.count) {
            pooled
        } else {
            PluginStrokeBatch(maxOf(PluginStrokeBatch.DEFAULT_CAPACITY, source.count))
        }
        batch.copyFrom(source, now)
        queue.addLast(batch)
        if (source.phase == PluginStrokePhase.MOVE) lastMoveSubmitMs = now
        return true
    }

    private fun isFiniteBatch(b: PluginStrokeBatch): Boolean {
        for (i in 0 until b.count) {
            if (!b.x[i].isFinite() || !b.y[i].isFinite() || !b.pressure[i].isFinite() ||
                !b.tiltX[i].isFinite() || !b.tiltY[i].isFinite()
            ) {
                return false
            }
        }
        return true
    }

    // ---------------------------------------------------------------- 派发线程

    private fun runLoop() {
        try {
            while (true) {
                var build: PluginStrokeSpec? = null
                var live: Live? = null
                var batch: PluginStrokeBatch? = null
                lock.withLock {
                    while (true) {
                        val cur = session
                        if (cur == null) {
                            val spec = pendingSpec
                            if (spec == null) {
                                // 无会话可服务: 在同一临界区内清 worker, 之后 ensureReady 才会另起一条
                                worker = null
                                return
                            }
                            pendingSpec = null
                            buildingSpec = spec
                            build = spec
                            break
                        }
                        if (disconnected) {
                            // 已断开: 不再派发, 排队中的批直接回收, 线程退出
                            recycleAllLocked()
                            worker = null
                            return
                        }
                        val head = queue.firstOrNull()
                        if (head == null) {
                            workAvailable.await()
                            continue
                        }
                        queue.removeFirst()
                        live = cur
                        batch = head
                        break
                    }
                }
                val spec = build
                if (spec != null) {
                    buildSession(spec)
                    continue
                }
                val l = live
                val b = batch
                if (l != null && b != null) deliver(l, b)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            lock.withLock { if (worker === Thread.currentThread()) worker = null }
        }
    }

    /** 在派发线程建常驻沙盒并求值脚本 (耗时长, 必须在锁外) */
    private fun buildSession(spec: PluginStrokeSpec) {
        if (!spec.isStillValid()) {
            failOnDispatch(spec, "stroke session invalidated")
            return
        }
        val source = spec.sourceProvider()
        if (source == null) {
            failOnDispatch(spec, "cannot read script source")
            return
        }
        val rt = PluginScriptRuntime(spec.pluginId).apply { runToken = STROKE_CALLBACK_TOKEN }
        var ok = false
        var error = "cannot create script sandbox"
        try {
            if (rt.start(SESSION_MEMORY_LIMIT, SESSION_STACK_LIMIT)) {
                val evalError = rt.evalBlocking(source, spec.scriptPath, SESSION_EVAL_TIMEOUT_MS)
                if (evalError == null) {
                    ok = true
                } else {
                    error = evalError
                }
            }
        } catch (t: Throwable) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            error = "sandbox start failed: ${t.javaClass.simpleName}"
        }
        if (!ok) {
            rt.destroy()
            PluginDiagnostics.log("stroke.buildFail", "plugin" to spec.pluginId, "err" to error.take(200))
            failOnDispatch(spec, error)
            return
        }
        var discarded = false
        lock.withLock {
            if (buildingSpec !== spec || session != null || disconnected) {
                // 建仓期间工具又被改选 / 会话已被销毁: 本次产物作废
                discarded = true
            } else {
                session = Live(spec, rt)
                buildingSpec = null
                workAvailable.signalAll()
            }
        }
        if (discarded) rt.destroy()
    }

    /** 派发一次回调并把结果写回 (JS 调用全程不持锁) */
    private fun deliver(live: Live, batch: PluginStrokeBatch) {
        val spec = live.spec
        val fn = when (batch.phase) {
            PluginStrokePhase.START -> spec.onStart
            PluginStrokePhase.MOVE -> spec.onMove
            PluginStrokePhase.END -> spec.onEnd
        }
        val argsJson = buildCtxJson(batch)
        var envelope: String? = null
        try {
            envelope = live.runtime.callBlocking(fn, argsJson, CALLBACK_TIMEOUT_MS)
        } catch (t: Throwable) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            PluginDiagnostics.log(
                "stroke.callbackException",
                "plugin" to spec.pluginId,
                "phase" to batch.phase.name,
                "err" to t.javaClass.simpleName,
            )
        }
        val parsed = parseEnvelope(envelope, spec.pluginId, batch.strokeSeq)
        var victim: Live? = null
        var notify: String? = null
        lock.withLock {
            recycleLocked(batch)
            // 会话在 JS 调用期间可能已被销毁: 结果不得再写回 (也不清新会话的失败计数)
            if (session !== live) return@withLock
            if (parsed.ok) {
                failures = 0
                failureCount = 0
                parsed.patch?.let { latestPatch = it }
                // 图形输出与参数补丁同一条降级口径: 只有成功解析才发布; 失败时单槽保持上一份,
                // 宿主那边已 install 的回调层也原样保留 (这一笔照常画完)。
                parsed.patch?.overlay?.let { pendingOverlay.set(it) }
            } else {
                PluginDiagnostics.log(
                    "stroke.callbackFail",
                    "plugin" to spec.pluginId,
                    "phase" to batch.phase.name,
                    "err" to (parsed.error ?: "unknown").take(200),
                )
                failures++
                failureCount = failures
                val reachedLimit = failures >= MAX_CONSECUTIVE_FAILURES
                // 沙盒不可恢复 (超时/内存/句柄失效) 或连续失败到上限: 作废会话, 下次 ensureReady 重建;
                // 注意这里**保留** latestPatch —— 宿主继续沿用上一次成功值
                if (parsed.fatal || reachedLimit) {
                    victim = invalidateLocked(resetState = false)
                    workAvailable.signalAll()
                }
                if (reachedLimit) {
                    disconnected = true
                    disconnectLatched = true
                    notify = parsed.error ?: "stroke callback failed"
                }
            }
        }
        victim?.runtime?.destroy()
        notify?.let { reason ->
            PluginDiagnostics.log("stroke.disconnect", "plugin" to spec.pluginId, "reason" to reason.take(200))
            runCatching { disconnectListener?.invoke(reason) }
        }
    }

    /** 沙盒建不起来也是一次失败 (脚本本身跑不起来, 连续多次就该断开工具) */
    private fun failOnDispatch(spec: PluginStrokeSpec, reason: String) {
        var notify: String? = null
        // 每次失败都留痕: 之前只有连续失败到阈值才记, 于是"沙盒建不起来"在阈值前完全静默
        PluginDiagnostics.log(
            "stroke.buildFail",
            "plugin" to spec.pluginId,
            "reason" to reason.take(200),
            "stillValid" to spec.isStillValid(),
        )
        lock.withLock {
            // 建仓失败: 排队中的回调已经没有沙盒可送, 全部回收
            recycleAllLocked()
            buildingSpec = null
            failures++
            failureCount = failures
            if (failures >= MAX_CONSECUTIVE_FAILURES) {
                disconnected = true
                disconnectLatched = true
                workAvailable.signalAll()
                notify = reason
            }
        }
        notify?.let {
            PluginDiagnostics.log("stroke.disconnect", "plugin" to spec.pluginId, "reason" to it.take(200))
            runCatching { disconnectListener?.invoke(it) }
        }
    }

    // ---------------------------------------------------------------- 结果解析

    /**
     * ctx JSON:
     * `{strokeSeq, layerId, layerIndex, t, isStylus, points:[{x,y,pressure,tiltX,tiltY,t}], snapshot:{...}}`
     *
     * `snapshot` 由宿主在提交那一刻取好的 [PluginStrokeSnapshot] 直接序列化而来 (不走 host.invoke):
     * 只有 [PluginStrokeSnapshot.known] 里置位的分组才会出现, 取不到的分组**整组缺席** = 未知。
     */
    private fun buildCtxJson(b: PluginStrokeBatch): String {
        val sb = StringBuilder(320 + b.count * 96)
        sb.append("{\"strokeSeq\":").append(b.strokeSeq)
            .append(",\"layerId\":").append(b.layerId)
            .append(",\"layerIndex\":").append(b.layerIndex)
            .append(",\"t\":").append(b.t)
            .append(",\"isStylus\":").append(b.isStylus)
            .append(",\"points\":[")
        for (i in 0 until b.count) {
            if (i > 0) sb.append(',')
            sb.append("{\"x\":").append(b.x[i])
                .append(",\"y\":").append(b.y[i])
                .append(",\"pressure\":").append(b.pressure[i])
                .append(",\"tiltX\":").append(b.tiltX[i])
                .append(",\"tiltY\":").append(b.tiltY[i])
                .append(",\"t\":").append(b.time[i])
                .append('}')
        }
        sb.append(']')
        appendSnapshotJson(sb, b.snapshot)
        sb.append('}')
        return sb.toString()
    }

    /** 序列化只读快照; 已知分组才写, 全部未知时整个 snapshot 键缺席 (绝不填假值) */
    private fun appendSnapshotJson(sb: StringBuilder, s: PluginStrokeSnapshot) {
        if (s.known == 0) return
        sb.append(",\"snapshot\":{")
        var needComma = false
        if (s.known and PluginStrokeSnapshot.KNOWN_DOC != 0) {
            sb.append("\"doc\":{\"width\":").append(s.docWidth)
                .append(",\"height\":").append(s.docHeight)
                .append('}')
            needComma = true
        }
        if (s.known and PluginStrokeSnapshot.KNOWN_VIEW != 0) {
            if (needComma) sb.append(',')
            sb.append("\"view\":{\"zoom\":").append(s.zoom)
                .append(",\"rotationDeg\":").append(s.rotationDeg)
                .append(",\"docToScreenScale\":").append(s.docToScreenScale)
                .append(",\"viewportWidth\":").append(s.viewportWidth)
                .append(",\"viewportHeight\":").append(s.viewportHeight)
                .append(",\"panX\":").append(s.panX)
                .append(",\"panY\":").append(s.panY)
                .append(",\"flipX\":").append(s.flipX)
                .append(",\"flipY\":").append(s.flipY)
                .append('}')
            needComma = true
        }
        if (s.known and PluginStrokeSnapshot.KNOWN_BRUSH != 0) {
            if (needComma) sb.append(',')
            // snapColor 只在通过十六进制校验后才置位, 因此这里不需要 JSON 转义
            sb.append("\"brush\":{\"size\":").append(s.snapSize)
                .append(",\"opacity\":").append(s.snapOpacity)
                .append(",\"flow\":").append(s.snapFlow)
                .append(",\"color\":\"").append(s.snapColor)
                .append("\"}")
            needComma = true
        }
        if (s.known and PluginStrokeSnapshot.KNOWN_SELECTION != 0) {
            if (needComma) sb.append(',')
            sb.append("\"selection\":{\"active\":").append(s.selectionActive)
                .append('}')
        }
        sb.append('}')
    }

    /**
     * 信封 → 补丁。
     *
     * - 传输失败 / 非 ok 信封 / 超时 / 沙盒已死 → 失败 (失败时宿主保留上一份补丁与上一份图形)
     * - `value` 为 undefined 或 null → 成功且**不改参数** (不发布新补丁)
     * - `value` 为对象 → 逐键校验; **未知键 / 非法值一律整体拒绝** (不静默丢弃, 也不部分生效)
     */
    private fun parseEnvelope(envelope: String?, pluginId: String, strokeSeq: Long): Parsed {
        if (envelope == null) return Parsed(false, null, "callback transport failed", fatal = false)
        // JS 回调没有返回值时 C++ 拼出的 value 字面量是 undefined (不是合法 JSON), 单独识别
        if (envelope.trim() == UNDEFINED_VALUE_ENVELOPE) return Parsed(true, null, null, fatal = false)
        val obj = try {
            JSONObject(envelope)
        } catch (_: Exception) {
            return Parsed(false, null, "malformed callback envelope", fatal = false)
        }
        if (!obj.optBoolean("ok", false)) {
            val err = obj.optString("error", "callback failed")
            return Parsed(false, null, err, fatal = isFatalEnvelope(err))
        }
        if (!obj.has("value") || obj.isNull("value")) return Parsed(true, null, null, fatal = false)
        val patchObj = obj.opt("value") as? JSONObject
            ?: return Parsed(false, null, "callback must return an object or nothing", fatal = false)
        return parsePatch(patchObj, pluginId, strokeSeq)
    }

    private fun parsePatch(obj: JSONObject, pluginId: String, strokeSeq: Long): Parsed {
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key !in ALLOWED_PATCH_KEYS) {
                return Parsed(false, null, "unknown stroke patch key: $key", fatal = false)
            }
        }
        var size: Float? = null
        var opacity: Float? = null
        var flow: Float? = null
        var secondaryColor: String? = null
        if (obj.has("size") && !obj.isNull("size")) {
            val v = obj.opt("size") as? Number
                ?: return Parsed(false, null, "size must be a number", fatal = false)
            val f = v.toFloat()
            if (!f.isFinite() || f <= 0f) return Parsed(false, null, "size must be > 0", fatal = false)
            size = f
        }
        if (obj.has("opacity") && !obj.isNull("opacity")) {
            opacity = readUnitInterval(obj, "opacity")
                ?: return Parsed(false, null, "opacity must be in 0..1", fatal = false)
        }
        if (obj.has("flow") && !obj.isNull("flow")) {
            flow = readUnitInterval(obj, "flow")
                ?: return Parsed(false, null, "flow must be in 0..1", fatal = false)
        }
        if (obj.has("secondaryColor") && !obj.isNull("secondaryColor")) {
            val raw = obj.opt("secondaryColor") as? String
                ?: return Parsed(false, null, "secondaryColor must be #RRGGBB", fatal = false)
            if (!HEX_COLOR.matches(raw)) {
                return Parsed(false, null, "secondaryColor must be #RRGGBB", fatal = false)
            }
            secondaryColor = raw
        }
        // 图形输出与参数并列: 解析失败同样**整体拒绝** (宿主保留上一份补丁与上一份图形, 这一笔照常画完)
        var overlay: PluginStrokeOverlayRequest? = null
        if (obj.has("overlay") && !obj.isNull("overlay")) {
            val raw = obj.opt("overlay")
            if (raw !is JSONObject) return Parsed(false, null, "overlay must be an object", fatal = false)
            val parsed = parseOverlay(raw, pluginId, strokeSeq)
            val err = parsed.error
            if (err != null) return Parsed(false, null, "overlay: $err", fatal = false)
            overlay = parsed.request
        }
        val seq = lock.withLock { ++patchSeq }
        return Parsed(true, PluginStrokePatch(seq, size, opacity, flow, secondaryColor, overlay), null, fatal = false)
    }

    // ---------------------------------------------------------------- 回调图形输出解析

    /**
     * `overlay: { commands: [ ≤32 条 rect/line/path ], clear: Boolean }`
     *
     * 严格口径: overlay 自身只收 commands / clear 两个键; 每条图元只收白名单字段; 未知图元类型、
     * 未知字段、非法数值一律**整体拒绝** (返回 error), 绝不静默丢图元或部分生效。
     */
    private fun parseOverlay(obj: JSONObject, pluginId: String, strokeSeq: Long): OverlayParsed {
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key !in OVERLAY_KEYS) return OverlayParsed(null, "unknown key: $key")
        }
        val clear = if (obj.has("clear") && !obj.isNull("clear")) {
            obj.opt("clear") as? Boolean ?: return OverlayParsed(null, "clear must be a boolean")
        } else {
            false
        }

        var items: List<PluginOverlayItem> = emptyList()
        var count = 0
        if (obj.has("commands") && !obj.isNull("commands")) {
            val arr = obj.opt("commands")
            if (arr !is JSONArray) return OverlayParsed(null, "commands must be an array")
            if (arr.length() > OVERLAY_MAX_COMMANDS) {
                return OverlayParsed(null, "commands exceeds $OVERLAY_MAX_COMMANDS")
            }
            val out = ArrayList<PluginOverlayItem>(arr.length())
            for (i in 0 until arr.length()) {
                val raw = arr.opt(i)
                if (raw !is JSONObject) return OverlayParsed(null, "commands[$i] must be an object")
                val err = appendOverlayCommand(raw, out)
                if (err != null) return OverlayParsed(null, "commands[$i]: $err")
            }
            items = out
            count = arr.length()
        }
        if (items.isEmpty() && !clear) {
            return OverlayParsed(null, "requires commands or clear:true")
        }
        return OverlayParsed(PluginStrokeOverlayRequest(pluginId, strokeSeq, clear, items, count), null)
    }

    /** 解析一条图元并追加到 [out]; 返回 null = 成功, 否则是拒绝原因 (图元类型只有 rect / line / path) */
    private fun appendOverlayCommand(raw: JSONObject, out: MutableList<PluginOverlayItem>): String? {
        val type = raw.opt("type") as? String ?: return "type must be a string"
        val allowed = when (type) {
            "rect" -> RECT_KEYS
            "line" -> LINE_KEYS
            "path" -> PATH_KEYS
            else -> return "unknown command type: $type"
        }
        val keys = raw.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key !in allowed) return "unknown $type field: $key"
        }
        val colorHex = raw.opt("color") as? String ?: return "color must be #RRGGBB or #AARRGGBB"
        if (!OVERLAY_COLOR.matches(colorHex)) return "color must be #RRGGBB or #AARRGGBB"
        val color = overlayColor(colorHex) ?: return "color must be #RRGGBB or #AARRGGBB"
        return when (type) {
            "rect" -> {
                val x = readCoord(raw, "x") ?: return "x must be a finite number"
                val y = readCoord(raw, "y") ?: return "y must be a finite number"
                val w = readCoord(raw, "w") ?: return "w must be a finite number"
                val h = readCoord(raw, "h") ?: return "h must be a finite number"
                if (w < 0f || h < 0f) return "w/h must be >= 0"
                val fill = readBool(raw, "fill", true) ?: return "fill must be a boolean"
                val sw = readStrokeWidth(raw) ?: return strokeWidthError()
                val radius = readRadius(raw) ?: return "radius must be >= 0"
                out.add(PluginOverlayItem.Rect(x, y, w, h, color, fill, sw, radius))
                null
            }

            "line" -> {
                val x1 = readCoord(raw, "x1") ?: return "x1 must be a finite number"
                val y1 = readCoord(raw, "y1") ?: return "y1 must be a finite number"
                val x2 = readCoord(raw, "x2") ?: return "x2 must be a finite number"
                val y2 = readCoord(raw, "y2") ?: return "y2 must be a finite number"
                val sw = readStrokeWidth(raw) ?: return strokeWidthError()
                out.add(PluginOverlayItem.Line(x1, y1, x2, y2, color, sw))
                null
            }

            "path" -> {
                val ptsRaw = raw.opt("points")
                if (ptsRaw !is JSONArray) return "points must be an array of [x, y]"
                val n = ptsRaw.length()
                if (n < 2 || n > OVERLAY_MAX_PATH_POINTS) {
                    return "points must have 2..$OVERLAY_MAX_PATH_POINTS points"
                }
                val path = Path()
                for (i in 0 until n) {
                    val p = ptsRaw.opt(i)
                    if (p !is JSONArray || p.length() != 2) return "points[$i] must be [x, y]"
                    val px = (p.opt(0) as? Number)?.toFloat()
                    val py = (p.opt(1) as? Number)?.toFloat()
                    if (px == null || py == null || !px.isFinite() || !py.isFinite() ||
                        abs(px) > OVERLAY_MAX_ABS_COORD || abs(py) > OVERLAY_MAX_ABS_COORD
                    ) {
                        return "points[$i] coords must be finite numbers"
                    }
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                val fill = readBool(raw, "fill", false) ?: return "fill must be a boolean"
                val closed = readBool(raw, "closed", false) ?: return "closed must be a boolean"
                if (closed) path.close()
                val sw = readStrokeWidth(raw) ?: return strokeWidthError()
                out.add(PluginOverlayItem.PathShape(path, color, fill, sw))
                null
            }

            else -> "unknown command type: $type"
        }
    }

    private fun strokeWidthError(): String =
        "strokeWidth must be within $OVERLAY_MIN_STROKE_WIDTH..$OVERLAY_MAX_STROKE_WIDTH"

    /** 必填坐标: 有限且 |v| ≤ 上限 */
    private fun readCoord(obj: JSONObject, key: String): Float? {
        val v = obj.opt(key) as? Number ?: return null
        val f = v.toFloat()
        if (!f.isFinite() || abs(f) > OVERLAY_MAX_ABS_COORD) return null
        return f
    }

    /** 可选布尔: 缺省给 [default]; 给了但不是布尔 = null (拒绝) */
    private fun readBool(obj: JSONObject, key: String, default: Boolean): Boolean? {
        if (!obj.has(key) || obj.isNull(key)) return default
        return obj.opt(key) as? Boolean
    }

    /** 可选线宽 (文档像素); 缺省 [OVERLAY_DEFAULT_STROKE_WIDTH]; 越界 / 非数字 = null (拒绝) */
    private fun readStrokeWidth(obj: JSONObject): Float? {
        if (!obj.has("strokeWidth") || obj.isNull("strokeWidth")) return OVERLAY_DEFAULT_STROKE_WIDTH
        val v = obj.opt("strokeWidth") as? Number ?: return null
        val f = v.toFloat()
        if (!f.isFinite() || f < OVERLAY_MIN_STROKE_WIDTH || f > OVERLAY_MAX_STROKE_WIDTH) return null
        return f
    }

    /** 可选圆角; 缺省 0; 负数 / 非数字 = null (拒绝) */
    private fun readRadius(obj: JSONObject): Float? {
        if (!obj.has("radius") || obj.isNull("radius")) return 0f
        val v = obj.opt("radius") as? Number ?: return null
        val f = v.toFloat()
        if (!f.isFinite() || f < 0f || f > OVERLAY_MAX_ABS_COORD) return null
        return f
    }

    /** 读 0..1 的有限数值; 非法返回 null */
    private fun readUnitInterval(obj: JSONObject, key: String): Float? {
        val v = obj.opt(key) as? Number ?: return null
        val f = v.toFloat()
        if (!f.isFinite() || f < 0f || f > 1f) return null
        return f
    }

    /** 与 PluginSurfaceSandbox 同一口径: 这些错误说明沙盒不可恢复, 下次交互必须重建 */
    private fun isFatalEnvelope(err: String): Boolean {
        val e = err.lowercase(Locale.US)
        return e.contains("timed out") ||
            e.contains("invalid sandbox") ||
            e.contains("runtime ") ||
            e.contains("out of memory")
    }

    // ---------------------------------------------------------------- 内部状态

    /**
     * 调用方必须已持锁: 作废会话并返回待销毁的运行时 (销毁在锁外做)。
     *
     * [resetState] = true 时连补丁 / 失败计数 / 断开标记一并复位 (换文档、换工具、退出工具);
     * false 时只拆沙盒与队列, 保留上一次成功补丁与失败计数 (单次致命错误后的重建)。
     */
    private fun invalidateLocked(resetState: Boolean): Live? {
        PluginDiagnostics.log(
            "stroke.invalidate",
            "hadSession" to (session != null),
            "hadPending" to (pendingSpec != null),
            "hadBuilding" to (buildingSpec != null),
            "droppedBatches" to queue.size,
            "reset" to resetState,
        )
        val victim = session
        session = null
        pendingSpec = null
        buildingSpec = null
        recycleAllLocked()
        // 会话作废: 在途图形输出不得再 install (换工具 / 换文档 / 致命错误重建)
        pendingOverlay.set(null)
        if (resetState) {
            lastMoveSubmitMs = 0L
            latestPatch = null
            failures = 0
            failureCount = 0
            disconnected = false
        }
        return victim
    }

    private fun recycleLocked(b: PluginStrokeBatch) {
        b.clear()
        if (pool.size < POOL_CAP) pool.addLast(b)
    }

    private fun recycleAllLocked() {
        while (queue.isNotEmpty()) recycleLocked(queue.removeFirst())
    }
}
