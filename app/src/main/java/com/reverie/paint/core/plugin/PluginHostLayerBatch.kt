/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostLayerBatch.kt - 图层批量写 (layers.setProps / layers.moveIntoGroup)
 *
 * 1) layers.setProps: 一次调用改多个图层的多个属性, **整批恰好一个撤销步**。
 *    存在的意义不只是省往返: 既有单属性写方法 (layers.setVisible / setOpacity / setAlphaLocked /
 *    setClipped / setLocked / setColorLabel) 调的引擎 setter 全是 void, 宿主无条件 ok(true) ——
 *    对背景层 / 蒙版节点 / 非组 / 非颜料层的写入引擎是**静默 no-op**, 于是"成功"了却什么都没改。
 *    这里每个属性写完都做**引擎回读复核** (照 PluginHostLayerExtras.setAlphaInherited 的既有做法),
 *    回读不符的图层进 rejected 并给明确 reason, 绝不混进 applied。
 *
 * 2) layers.moveIntoGroup: 把图层移入**已有**组。layers.group 只会新建组, layers.extras.moveOut
 *    只能出组, 宿主此前没有"移入已有组"的入口。引擎 moveLayersToGroup 自带单步宏, 这里不再外包宏。
 *
 * 撤销口径:
 * - setProps 的多个属性各自 push 自己的命令 -> 外包一个宏合并成一步; 宏**懒开**
 *   (第一次真正要写时才 beginUndoMacro): 属性本来就一致 / 全部图层都被门控挡掉时一次宏都不开,
 *   否则等于往 KUndo2QStack 塞一个什么都不做的撤销步 (beginMacro 立刻入栈, endMacro 只推进 index)。
 * - moveIntoGroup 引擎内部已 beginUndoMacro/endUndoMacro 包成一步, 外包只会多一层空宏。
 *
 * 索引漂移: 分发快照是调用开始时拍的, 排队期间协同/UI 可能增删图层。真正写入前一律在引擎 op 内
 * 按 layerId 重定位 (与 layers.group / PluginHostLayerExtras 同策略), 绝不拿快照下标硬算;
 * 定位不到就整批放弃 (此时还没写任何东西, 不存在半更新)。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.LayerSnapshotProbe
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.SnapshotLayer
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.ensureCollabInsertIntoGroup
import com.reverie.paint.core.ensureCollabLayerLockToggleAllowed
import com.reverie.paint.core.ensureCollabLayerPropsEditable
import com.reverie.paint.core.isHistoryBlockedByTransform
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.notifyLayerChanged
import com.reverie.paint.core.pluginFilterSession
import com.reverie.paint.core.pluginGeometryBlockReason
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.LayerNodeType
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.floor

/** 属性写会重组合投影, 与蒙版/滤镜同级的引擎往返预算 */
private const val LAYER_BATCH_OP_TIMEOUT_MS = 8_000L

/** op 内复核会话态的主线程往返预算: 读不到主线程状态一律按"会话在途"保守拒绝 */
private const val LAYER_BATCH_SESSION_RECHECK_TIMEOUT_MS = 250L

/** 单次调用的目标图层上限 (与分发层 PLUGIN_INDICES_MAX 同值) */
private const val LAYER_BATCH_MAX_TARGETS = 64

/** 颜色标签值域上限 (与分发层 PLUGIN_COLOR_LABEL_MAX 同值) */
private const val LAYER_BATCH_COLOR_LABEL_MAX = 8

/** 引擎把不透明度量化成 8bit (quint8(opacity * 255), 截断), 回读比较必须容忍这 1/255 的截断误差 */
private const val LAYER_BATCH_OPACITY_TOLERANCE = 1.5 / 255.0

/** 批量属性写的撤销步标题 */
private const val LAYER_BATCH_UNDO_TITLE = "Layer Properties"

/** 参数不合法: 由 handler 捕获后转错误信封 (绝不静默忽略未知键/未知取值) */
private class LayerBatchArgException(message: String) : Exception(message)

/** 一次 setProps 的属性补丁: null = 本次不改这个属性 */
private class LayerPropsPatch(
    val visible: Boolean? = null,
    val opacity: Double? = null,
    val blendMode: String? = null,
    val locked: Boolean? = null,
    val alphaLocked: Boolean? = null,
    val clipped: Boolean? = null,
    val colorLabel: Int? = null,
    val alphaInherited: Boolean? = null,
    val passThrough: Boolean? = null,
) {
    val isEmpty: Boolean
        get() = visible == null && opacity == null && blendMode == null && locked == null &&
            alphaLocked == null && clipped == null && colorLabel == null &&
            alphaInherited == null && passThrough == null

    /** 只有显隐这一项时背景层也写得动 (引擎对 index<=0 的其它属性一律静默 no-op) */
    val onlyVisible: Boolean
        get() = visible != null && opacity == null && blendMode == null && locked == null &&
            alphaLocked == null && clipped == null && colorLabel == null &&
            alphaInherited == null && passThrough == null

    val needsLockToggleGate: Boolean get() = locked != null
}

/** 单个属性的写 + 回读复核单元; previous 供回读不符时把这一层写回旧值 */
private class LayerPropOp(
    val key: String,
    val requested: Any,
    val previous: Any,
    val write: (Any) -> Unit,
    val read: () -> Any?,
    val matches: (Any?) -> Boolean,
)

/** 在同一次引擎操作内校验下标并绑定身份。节点地址可能被复用, 写入前还要比对 UUID。 */
internal class LayerPropsTarget(val index: Int, val id: Long, val uuid: String) {
    fun resolve(layers: List<SnapshotLayer>, uuidAt: (Int) -> String): Int {
        val live = resolveLiveIndex(layers, id)
        return if (live >= 0 && uuidAt(live) == uuid) live else -1
    }
}

internal fun capturePropsTargets(
    indices: List<Int>,
    count: Int,
    idAt: (Int) -> Long,
    uuidAt: (Int) -> String,
): List<LayerPropsTarget> {
    if (indices.any { it !in 0 until count }) return emptyList()
    return indices.map { LayerPropsTarget(it, idAt(it), uuidAt(it)) }
}

/** 已重定位到引擎当前下标的一个目标图层 */
private class LayerBatchPlan(val requestIndex: Int, val liveIndex: Int, val entry: SnapshotLayer)

/**
 * 懒开的撤销宏: 只有真的要写引擎时才 beginUndoMacro。
 * 全部属性本来就一致 / 全部图层都被门控挡掉时一次宏都不开 -> 不往撤销栈塞空步。
 */
private class BatchUndoMacro(private val title: String) {

    private var opened = false

    val touched: Boolean get() = opened

    fun ensureOpen() {
        if (opened) return
        ReverieCoreBridge.beginUndoMacro(title)
        opened = true
    }

    fun close() {
        if (!opened) return
        opened = false
        ReverieCoreBridge.endUndoMacro()
    }
}

// ---------------------------------------------------------------- 参数解析

private fun intArg(raw: Any?, what: String): Int {
    val v = (raw as? Number)?.toDouble() ?: throw LayerBatchArgException("$what must be an integer")
    if (!v.isFinite() || v != floor(v)) throw LayerBatchArgException("$what must be an integer")
    return v.toInt()
}

/** 目标图层: indices[] 优先, 其次单 index; 两者都缺报错 (批量写不允许"默认当前层"这种隐式目标) */
private fun parseTargetIndices(args: JSONObject): List<Int> {
    if (args.has("indices") && !args.isNull("indices")) {
        val arr = args.optJSONArray("indices") ?: throw LayerBatchArgException("indices must be an array")
        if (arr.length() == 0) throw LayerBatchArgException("indices must not be empty")
        if (arr.length() > LAYER_BATCH_MAX_TARGETS) {
            throw LayerBatchArgException("too many indices (max $LAYER_BATCH_MAX_TARGETS)")
        }
        val out = LinkedHashSet<Int>(arr.length())
        for (i in 0 until arr.length()) out += intArg(arr.opt(i), "indices[$i]")
        return out.toList()
    }
    if (args.has("index") && !args.isNull("index")) {
        return listOf(intArg(args.opt("index"), "index"))
    }
    throw LayerBatchArgException("index or indices required")
}

private val LAYER_PROPS_KEYS = setOf(
    "visible",
    "opacity",
    "blendMode",
    "locked",
    "alphaLocked",
    "clipped",
    "colorLabel",
    "alphaInherited",
    "passThrough",
)

/** props 解析: 未知键报错 (不静默忽略), 类型不符报错, 数值越界报错 (不静默夹取) */
private fun parsePropsPatch(args: JSONObject): LayerPropsPatch {
    val props = args.opt("props") as? JSONObject ?: throw LayerBatchArgException("props must be an object")
    val unknown = ArrayList<String>()
    val keys = props.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        if (key !in LAYER_PROPS_KEYS) unknown += key
    }
    if (unknown.isNotEmpty()) {
        throw LayerBatchArgException("unknown props: ${unknown.joinToString(", ")}")
    }

    fun boolProp(key: String): Boolean? {
        if (!props.has(key)) return null
        return (props.opt(key) as? Boolean) ?: throw LayerBatchArgException("props.$key must be a boolean")
    }

    fun numberProp(key: String): Double? {
        if (!props.has(key)) return null
        val v = (props.opt(key) as? Number)?.toDouble()
            ?: throw LayerBatchArgException("props.$key must be a number")
        if (!v.isFinite()) throw LayerBatchArgException("props.$key must be a finite number")
        return v
    }

    val opacity = numberProp("opacity")
    if (opacity != null && (opacity < 0.0 || opacity > 1.0)) {
        throw LayerBatchArgException("opacity must be in 0..1")
    }

    val blendMode = if (!props.has("blendMode")) {
        null
    } else {
        val s = (props.opt("blendMode") as? String)?.trim()
        if (s.isNullOrEmpty()) throw LayerBatchArgException("blendMode must be a non-empty string")
        s
    }

    val colorLabel = numberProp("colorLabel")?.let {
        if (it != floor(it)) throw LayerBatchArgException("colorLabel must be an integer")
        val v = it.toInt()
        if (v !in 0..LAYER_BATCH_COLOR_LABEL_MAX) {
            throw LayerBatchArgException("colorLabel must be 0..$LAYER_BATCH_COLOR_LABEL_MAX")
        }
        v
    }

    val patch = LayerPropsPatch(
        visible = boolProp("visible"),
        opacity = opacity,
        blendMode = blendMode,
        locked = boolProp("locked"),
        alphaLocked = boolProp("alphaLocked"),
        clipped = boolProp("clipped"),
        colorLabel = colorLabel,
        alphaInherited = boolProp("alphaInherited"),
        passThrough = boolProp("passThrough"),
    )
    if (patch.isEmpty) throw LayerBatchArgException("props must not be empty")
    return patch
}

// ---------------------------------------------------------------- 引擎侧辅助

/** 活状态复核: 写操作会重组合投影, 与在途的 UI 滤镜会话/变换预览叠加会让那一步撤销语义错乱 */
private fun layerBatchSessionBusyLive(ctx: PluginHostContext): Boolean {
    val clear = ctx.vm.mainRead(timeoutMs = LAYER_BATCH_SESSION_RECHECK_TIMEOUT_MS) {
        if (ctx.vm.pluginFilterSession != null) return@mainRead false
        if (ctx.vm.isFilterAdjustActive) return@mainRead false
        if (ctx.vm.isHistoryBlockedByTransform) return@mainRead false
        true
    }
    return clear != true
}

/** 按 layerId 在引擎当前图层表里重定位 (下标会随协同/UI 增删漂移, 快照下标不可硬算) */
private fun resolveLiveIndex(layers: List<SnapshotLayer>, id: Long): Int {
    for (i in layers.indices) if (layers[i].id == id) return i
    return -1
}

/** 所属组的 layerId (与 VM collabEnclosingGroupIndex 同口径, 但读引擎快照, 不碰 Compose 状态) */
private fun enclosingGroupId(layers: List<SnapshotLayer>, index: Int): Long {
    val target = layers.getOrNull(index) ?: return 0L
    if (target.depth <= 0) return 0L
    for (k in (index - 1) downTo 0) {
        val cand = layers[k]
        if (cand.isGroup && cand.depth == target.depth - 1) return cand.id
    }
    return 0L
}

/** ancestorIndex 是不是 index 的祖先组 (引擎对"把组移进自己的后代组"是静默跳过) */
private fun isAncestorOf(layers: List<SnapshotLayer>, ancestorIndex: Int, index: Int): Boolean {
    if (ancestorIndex >= index) return false
    val ancestor = layers.getOrNull(ancestorIndex) ?: return false
    if (!ancestor.isGroup) return false
    var depth = layers.getOrNull(index)?.depth ?: return false
    if (depth <= ancestor.depth) return false
    for (k in (index - 1) downTo 0) {
        val cand = layers[k]
        if (cand.depth < depth) {
            if (k == ancestorIndex) return true
            if (cand.depth <= ancestor.depth) return false
            depth = cand.depth
        }
    }
    return false
}

/** 组穿透只读: 引擎快照里取的是活节点状态 (native 侧走 groupPassThrough), 拿不到就返回 null */
private fun readPassThrough(index: Int): Boolean? =
    LayerSnapshotProbe.read()?.layers?.getOrNull(index)?.passThrough

/**
 * 预检 (不写引擎): 引擎对背景层 / 蒙版节点 / 非组 / 非颜料层的若干属性是静默 no-op,
 * 先挡掉才不给撤销栈留垃圾命令, 也能给出比 "engine rejected" 更准的 reason。
 * 预检挡不住的仍由写后回读兜底 (回读才是"没假成功"的最终保证)。
 */
private fun precheckPropsRejection(index: Int, patch: LayerPropsPatch, entry: SnapshotLayer): String? {
    // 引擎对 index<=0 一律静默 no-op (背景层固定不透明度/混合模式/锁定/剪切/继承/色标)
    if (index <= 0 && !patch.onlyVisible) return "not editable"
    if (LayerNodeType.isMask(entry.nodeType) &&
        (patch.colorLabel != null || patch.alphaLocked != null ||
            patch.clipped != null || patch.alphaInherited != null)
    ) {
        return "not editable"
    }
    // 锁定透明度只对 KisPaintLayer 生效, 组与蒙版节点都是静默 no-op
    if (patch.alphaLocked != null && entry.isGroup) return "not editable"
    // 穿透混合只对图层组有效
    if (patch.passThrough != null && !entry.isGroup) return "not editable"
    return null
}

/** 按固定顺序展开属性补丁; 顺序只影响"互斥属性谁赢", 冲突由 applyLayerOps 的终轮复核兜住 */
private fun buildPropOps(index: Int, patch: LayerPropsPatch, entry: SnapshotLayer): List<LayerPropOp> {
    val ops = ArrayList<LayerPropOp>(9)
    patch.alphaInherited?.let { v ->
        ops += LayerPropOp(
            key = "alphaInherited",
            requested = v,
            previous = ReverieCoreBridge.layerAlphaInherited(index),
            write = { ReverieCoreBridge.setLayerAlphaInherited(index, it as Boolean) },
            read = { ReverieCoreBridge.layerAlphaInherited(index) },
            matches = { it == v },
        )
    }
    patch.clipped?.let { v ->
        ops += LayerPropOp(
            key = "clipped",
            requested = v,
            previous = ReverieCoreBridge.layerClipped(index),
            write = { ReverieCoreBridge.setLayerClipped(index, it as Boolean) },
            read = { ReverieCoreBridge.layerClipped(index) },
            matches = { it == v },
        )
    }
    patch.visible?.let { v ->
        ops += LayerPropOp(
            key = "visible",
            requested = v,
            previous = ReverieCoreBridge.layerVisible(index),
            write = { ReverieCoreBridge.setLayerVisible(index, it as Boolean) },
            read = { ReverieCoreBridge.layerVisible(index) },
            matches = { it == v },
        )
    }
    patch.opacity?.let { v ->
        ops += LayerPropOp(
            key = "opacity",
            requested = v,
            previous = ReverieCoreBridge.layerOpacity(index),
            write = { ReverieCoreBridge.setLayerOpacity(index, it as Double) },
            read = { ReverieCoreBridge.layerOpacity(index) },
            matches = { read ->
                val r = read as? Double
                r != null && abs(r - v) <= LAYER_BATCH_OPACITY_TOLERANCE
            },
        )
    }
    patch.blendMode?.let { v ->
        ops += LayerPropOp(
            key = "blendMode",
            requested = v,
            previous = ReverieCoreBridge.layerBlendMode(index),
            write = { ReverieCoreBridge.setLayerBlendMode(index, it as String) },
            read = { ReverieCoreBridge.layerBlendMode(index) },
            // 引擎把 "difference" 归一成 COMPOSITE_DIFF ("diff"), 回读值是归一后的 id
            matches = { read ->
                val r = read as? String
                r != null && (r == v || (v == "difference" && r == "diff"))
            },
        )
    }
    patch.locked?.let { v ->
        ops += LayerPropOp(
            key = "locked",
            requested = v,
            previous = ReverieCoreBridge.layerLocked(index),
            write = { ReverieCoreBridge.setLayerLocked(index, it as Boolean) },
            read = { ReverieCoreBridge.layerLocked(index) },
            matches = { it == v },
        )
    }
    patch.alphaLocked?.let { v ->
        ops += LayerPropOp(
            key = "alphaLocked",
            requested = v,
            previous = ReverieCoreBridge.layerAlphaLocked(index),
            write = { ReverieCoreBridge.setLayerAlphaLocked(index, it as Boolean) },
            read = { ReverieCoreBridge.layerAlphaLocked(index) },
            matches = { it == v },
        )
    }
    patch.colorLabel?.let { v ->
        ops += LayerPropOp(
            key = "colorLabel",
            requested = v,
            previous = ReverieCoreBridge.layerColorLabel(index),
            write = { ReverieCoreBridge.setLayerColorLabel(index, it as Int) },
            read = { ReverieCoreBridge.layerColorLabel(index) },
            matches = { it == v },
        )
    }
    patch.passThrough?.let { v ->
        ops += LayerPropOp(
            key = "passThrough",
            requested = v,
            previous = entry.passThrough,
            write = { ReverieCoreBridge.setGroupPassThrough(index, it as Boolean) },
            read = { readPassThrough(index) },
            matches = { it == v },
        )
    }
    return ops
}

/**
 * 写一层 + 逐属性回读复核。返回 null = 全部生效; 否则返回拒绝原因, 并已尽力把本层写过的属性写回旧值
 * (回滚留在同一个宏里, 不多出撤销步)。
 */
private fun applyLayerOps(index: Int, ops: List<LayerPropOp>, macro: BatchUndoMacro): String? {
    val wasLocked = ReverieCoreBridge.layerLocked(index)
    val written = ArrayList<LayerPropOp>(ops.size)
    var mismatch = false
    for (op in ops) {
        // 已经一致: 不写, 也不入撤销栈 (引擎对 opacity/blendMode 是无条件 push 命令的)
        if (op.matches(op.read())) continue
        macro.ensureOpen()
        op.write(op.requested)
        written += op
        if (!op.matches(op.read())) {
            mismatch = true
            break
        }
    }
    if (!mismatch) {
        // 终轮跨属性复核: 剪切蒙版与继承透明度互斥, 后写的一项可能把先写的一项顶掉
        for (op in ops) {
            if (!op.matches(op.read())) {
                mismatch = true
                break
            }
        }
    }
    if (!mismatch) return null
    for (k in written.indices.reversed()) {
        val op = written[k]
        runCatching { op.write(op.previous) }
    }
    return if (wasLocked) "locked" else "engine rejected"
}

internal val pluginLayerBatchMethods: Map<String, PluginHostHandler> = mapOf(

    // 批量改图层属性: 整批恰好一个撤销步, 每个属性写完都做引擎回读复核 (修掉单属性写方法的假成功)
    "layers.setProps" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val targets = try {
            parseTargetIndices(ctx.args)
        } catch (e: LayerBatchArgException) {
            return@to PluginHostBridge.error(e.message ?: "invalid indices")
        }
        val patch = try {
            parsePropsPatch(ctx.args)
        } catch (e: LayerBatchArgException) {
            return@to PluginHostBridge.error(e.message ?: "invalid props")
        }
        val bound = ctx.vm.engineSync {
            capturePropsTargets(
                targets, ReverieCoreBridge.layerCount(), ReverieCoreBridge::layerId, ReverieCoreBridge::layerUuid,
            )
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (bound.isEmpty()) return@to PluginHostBridge.error("layer index out of range")
        if (bound.any { it.id == 0L }) return@to PluginHostBridge.error("layer snapshot unavailable")

        // 协同权限由主线程镜像提供, 必须在同一次读取里确认它指向刚绑定的引擎图层。
        val collabRejected = LinkedHashSet<Int>()
        if (ctx.snap.collabActive) {
            val synced = ctx.vm.mainRead {
                for (target in bound) {
                    val index = target.index
                    if (ctx.vm.layers.getOrNull(index)?.id != target.id) return@mainRead false
                    val allowed = ctx.vm.ensureCollabLayerPropsEditable(index, showToast = false) &&
                        (!patch.needsLockToggleGate ||
                            ctx.vm.ensureCollabLayerLockToggleAllowed(index, showToast = false))
                    if (!allowed) collabRejected += index
                }
                true
            } ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
            if (!synced) return@to PluginHostBridge.error("layer mirror out of sync")
        }

        val applied = JSONArray()
        val rejected = JSONArray()
        for (index in collabRejected) {
            rejected.put(JSONObject().put("index", index).put("reason", "not editable"))
        }
        var changed = false
        var hardFailure: String? = null

        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = LAYER_BATCH_OP_TIMEOUT_MS,
            afterMain = { if (changed) ctx.vm.notifyLayerChanged() },
        ) {
            if (layerBatchSessionBusyLive(ctx)) {
                hardFailure = "filter session active"
                return@engineSync false
            }
            val page = LayerSnapshotProbe.read()
            if (page == null) {
                hardFailure = "layer snapshot unavailable"
                return@engineSync false
            }
            // 第一遍 (不写引擎): 按 layerId 重定位 + 预检; 硬失败只可能发生在这一遍, 所以不留半更新
            val writable = ArrayList<LayerBatchPlan>(targets.size)
            for (target in bound) {
                val requestIndex = target.index
                if (requestIndex in collabRejected) continue
                val live = target.resolve(page.layers, ReverieCoreBridge::layerUuid)
                if (live < 0) {
                    hardFailure = "layer order changed during call"
                    return@engineSync false
                }
                val entry = page.layers[live]
                val why = precheckPropsRejection(live, patch, entry)
                if (why != null) {
                    rejected.put(JSONObject().put("index", requestIndex).put("reason", why))
                } else {
                    writable += LayerBatchPlan(requestIndex, live, entry)
                }
            }
            // 第二遍 (写引擎): 宏懒开, 逐属性回读复核, 不符即回滚该层并进 rejected
            val macro = BatchUndoMacro(LAYER_BATCH_UNDO_TITLE)
            try {
                for (plan in writable) {
                    val ops = buildPropOps(plan.liveIndex, patch, plan.entry)
                    val why = applyLayerOps(plan.liveIndex, ops, macro)
                    if (why != null) {
                        rejected.put(JSONObject().put("index", plan.requestIndex).put("reason", why))
                    } else {
                        applied.put(plan.requestIndex)
                    }
                }
            } finally {
                macro.close()
                // 在 finally 里落定: op 抛异常时 afterMain 仍要刷新镜像
                changed = macro.touched
            }
            true
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done) return@to PluginHostBridge.error(hardFailure ?: "cannot change layer properties")
        PluginHostBridge.ok(JSONObject().put("applied", applied).put("rejected", rejected))
    },

    // 把图层移入**已有**组: 引擎 moveLayersToGroup 自带单步宏, 这里不再外包
    "layers.moveIntoGroup" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val targets = try {
            parseTargetIndices(ctx.args)
        } catch (e: LayerBatchArgException) {
            return@to PluginHostBridge.error(e.message ?: "invalid indices")
        }
        if (!ctx.args.has("groupIndex") || ctx.args.isNull("groupIndex")) {
            return@to PluginHostBridge.error("groupIndex required")
        }
        val groupIndex = try {
            intArg(ctx.args.opt("groupIndex"), "groupIndex")
        } catch (e: LayerBatchArgException) {
            return@to PluginHostBridge.error(e.message ?: "invalid groupIndex")
        }
        // 索引校验: 引擎桥失败与越界分开报
        val count = ctx.vm.engineSync { ReverieCoreBridge.layerCount() }
            ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (groupIndex !in 1 until count) return@to PluginHostBridge.error("group index out of range")
        if (targets.any { it !in 0 until count }) return@to PluginHostBridge.error("layer index out of range")
        // 背景层 (index 0) 不可移动, 组也不能移进自己
        if (targets.any { it < 1 }) return@to PluginHostBridge.error("background layer cannot be moved")
        if (targets.contains(groupIndex)) return@to PluginHostBridge.error("a group cannot be moved into itself")
        val ids = targets.map { ctx.snap.layers.getOrNull(it)?.id ?: 0L }
        if (ids.any { it == 0L }) return@to PluginHostBridge.error("layer mirror out of sync")
        val groupId = ctx.snap.layers.getOrNull(groupIndex)?.id ?: 0L
        if (groupId == 0L) return@to PluginHostBridge.error("layer mirror out of sync")

        // 协同门: 源层属性可编辑 + 目标组可插入 (与 layers.group / layers.extras.moveOut 同门)
        for (index in targets) {
            if (!ctx.propsEditable(index)) {
                if (ctx.bridgeFailed) return@to ctx.vm.pluginSyncFailure("main thread timeout")
                return@to PluginHostBridge.error("layer not editable")
            }
        }
        if (ctx.snap.collabActive) {
            val allowed = ctx.vm.mainRead { ctx.vm.ensureCollabInsertIntoGroup(groupIndex, showToast = false) }
            if (allowed == null) return@to ctx.vm.pluginSyncFailure("main thread timeout")
            if (!allowed) return@to PluginHostBridge.error("layer not editable")
        }

        var changed = false
        var failure: String? = null
        var moved: JSONArray? = null
        var movedGroupIndex = -1

        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = LAYER_BATCH_OP_TIMEOUT_MS,
            afterMain = { if (changed) ctx.vm.notifyLayerChanged() },
        ) {
            if (layerBatchSessionBusyLive(ctx)) {
                failure = "filter session active"
                return@engineSync false
            }
            val page = LayerSnapshotProbe.read()
            if (page == null) {
                failure = "layer snapshot unavailable"
                return@engineSync false
            }
            // 按 layerId 重定位组与源层 (与 layers.group 同策略), 定位不到就整批放弃
            val liveGroup = resolveLiveIndex(page.layers, groupId)
            if (liveGroup < 0) {
                failure = "layer order changed during call"
                return@engineSync false
            }
            if (!ReverieCoreBridge.layerIsGroup(liveGroup)) {
                failure = "target is not a group layer"
                return@engineSync false
            }
            if (ReverieCoreBridge.layerLocked(liveGroup)) {
                failure = "group layer is locked"
                return@engineSync false
            }
            val liveIndices = ArrayList<Int>(targets.size)
            for (k in targets.indices) {
                val live = resolveLiveIndex(page.layers, ids[k])
                if (live < 0) {
                    failure = "layer order changed during call"
                    return@engineSync false
                }
                val entry = page.layers[live]
                if (live <= 0 || entry.isBackground) {
                    failure = "background layer cannot be moved"
                    return@engineSync false
                }
                // 锁定层不可入组 (与 layers.group 的既有门控一致; 引擎侧同样是静默跳过)
                if (ReverieCoreBridge.layerLocked(live)) {
                    failure = "locked layer cannot be moved into a group"
                    return@engineSync false
                }
                // 蒙版与宿主一体: 单独把蒙版拖进组会撕裂绑定, 引擎会静默跳过
                if (LayerNodeType.isMask(entry.nodeType)) {
                    failure = "mask node cannot be moved into a group"
                    return@engineSync false
                }
                if (isAncestorOf(page.layers, live, liveGroup)) {
                    failure = "cannot move a group into its own descendant"
                    return@engineSync false
                }
                liveIndices += live
            }
            val undoBefore = ReverieCoreBridge.undoCount()
            if (!ReverieCoreBridge.moveLayersToGroup(liveIndices.toIntArray(), liveGroup)) {
                failure = "engine rejected move into group"
                return@engineSync false
            }
            changed = true
            // 回读复核: 入组后每个源层必须真的挂在目标组下, 否则就是"成功"了却没移进去
            val after = LayerSnapshotProbe.read()
            if (after == null) {
                // 回滚: 只有确认这一步恰好往撤销栈推了一步才撤销, 否则可能误撤用户的上一步
                if (ReverieCoreBridge.undoCount() == undoBefore + 1) ReverieCoreBridge.undo()
                failure = "layer snapshot unavailable"
                return@engineSync false
            }
            val afterGroup = resolveLiveIndex(after.layers, groupId)
            val movedOut = JSONArray()
            var missing = 0
            for (k in targets.indices) {
                val live = resolveLiveIndex(after.layers, ids[k])
                if (live < 0 || enclosingGroupId(after.layers, live) != groupId) {
                    missing++
                    continue
                }
                movedOut.put(JSONObject().put("index", live).put("id", ids[k]))
            }
            if (afterGroup < 0 || missing > 0) {
                // 回滚: 只有确认这一步恰好往撤销栈推了一步才撤销, 否则可能误撤用户的上一步
                if (ReverieCoreBridge.undoCount() == undoBefore + 1) ReverieCoreBridge.undo()
                failure = "engine moved ${movedOut.length()} of ${targets.size} layers"
                return@engineSync false
            }
            moved = movedOut
            movedGroupIndex = afterGroup
            true
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done) return@to PluginHostBridge.error(failure ?: "cannot move layers into group")
        PluginHostBridge.ok(
            JSONObject()
                .put("moved", moved ?: JSONArray())
                .put("groupIndex", movedGroupIndex),
        )
    },
)
