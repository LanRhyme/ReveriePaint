/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostAdjustment.kt - 调整图层与内置滤镜面 (filters.list / filter.applyType / filter.curves / adjust.*)
 *
 * 引擎侧已注册 reverie-f0..35 共 36 个滤镜 (ReverieCoreFilterRegistry), 调整图层走
 * createAdjustmentLayer / setAdjustmentLayerConfig / getAdjustmentLayerConfig。
 * 像素滤镜走既有三步协议 (beginFilterPreviewMulti → apply*PreviewMulti → commitFilterMulti) 包单步撤销。
 *
 * 参数槽语义一律以 PluginFilterCatalog 的引擎 p 槽为准 (slot 0 = p1), 值域按内核 qBound 夹取后再下发:
 * 内核多处直接 int(p1), 传 1e308 属 UB。
 *
 * 引擎对"不可编辑"的索引是**静默跳过**的 (isLayerEditable 排除组/背景/锁定/调整层, 备份表为空时
 * commitFilterMulti 直接 return 不推撤销), 因此本文件在同一个引擎往返里先复核可编辑性, 再决定是否
 * 落像素 —— 否则会返回"成功"却什么都没改。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.R
import android.util.Base64
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.ensureCollabLayerEditable
import com.reverie.paint.core.getString
import com.reverie.paint.core.isHistoryBlockedByTransform
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.notifyLayerChanged
import com.reverie.paint.core.pluginFilterSession
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.PLUGIN_FILTER_CATALOG
import com.reverie.paint.model.PLUGIN_FILTER_ID_MAX
import com.reverie.paint.model.PluginFilterMeta
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

private const val FILTER_OP_TIMEOUT_MS = 8_000L

/** 单次调用的图层索引个数上限 (与分发层 layers.group / filter.apply 的 PLUGIN_INDICES_MAX 同口径):
 *  引擎 beginFilterPreviewMulti 会给**每个**索引克隆一整幅画布做备份, 不设上限可被脚本放大成 OOM。 */
private const val ADJUSTMENT_INDICES_MAX = 64

/** op 内复核会话态的主线程往返预算: 读不到主线程状态一律按"会话在途"保守拒绝 (见 sessionBusyLive) */
private const val SESSION_RECHECK_TIMEOUT_MS = 250L

/** filter.curves 的 r/g/b 各 256 字节 */
private const val CURVES_CHANNEL_BYTES = 256

/** 与 pixels/几何同一道门: 滤镜会话或变换预览在途时引擎状态不可叠加 (分发开始时的主线程快照) */
private fun blockReason(ctx: PluginHostContext): String? = when {
    ctx.snap.pluginFilterSessionActive -> "plugin filter session active"
    ctx.snap.filterAdjustActive -> "filter session active"
    ctx.snap.transformPreviewActive -> "transform preview active"
    else -> null
}

/**
 * 活状态复核 (主线程一次往返), 用于在**引擎 op 内部**再判一次会话是否在途。
 *
 * 快照是分发开始时拍的, 排队期间用户可能刚好打开内置滤镜面板; 而引擎 beginFilterPreviewMulti 第一行就
 * `m_filterBackups.clear()` —— 晚到的插件 op 会抹掉 UI 会话的备份, 随后 UI 的 commitFilterMulti 因
 * 备份表为空直接 return (不推撤销), 用户的滤镜像素已生效却撤不回来。
 *
 * 读不到主线程状态 (超时 / 代际已变) 一律按"在途"拒绝: 宁可让插件这次调用失败, 也不能毁掉用户的撤销步。
 */
private fun sessionBusyLive(ctx: PluginHostContext, indices: IntArray): Boolean {
    val clear = ctx.vm.mainRead(timeoutMs = SESSION_RECHECK_TIMEOUT_MS) {
        if (ctx.vm.pluginFilterSession != null) return@mainRead false
        if (ctx.vm.isFilterAdjustActive) return@mainRead false
        if (ctx.vm.isHistoryBlockedByTransform) return@mainRead false
        if (ctx.snap.collabActive) {
            for (i in indices) {
                if (!ctx.vm.ensureCollabLayerEditable(i, showToast = false)) return@mainRead false
            }
        }
        true
    }
    return clear != true
}

private class ResolvedIndices(val indices: IntArray?, val error: String?)

/** 解析 indices: 去重 + 上限 + 非负; 空列表/超上限一律是错误 (不静默退化成当前层) */
private fun resolveIndices(ctx: PluginHostContext): ResolvedIndices {
    val arr = ctx.args.optJSONArray("indices")
    val list = (if (arr != null) {
        (0 until arr.length()).map { arr.optInt(it, -1) }
    } else {
        listOf(ctx.snap.currentLayerIndex)
    }).distinct()
    if (list.isEmpty()) return ResolvedIndices(null, PluginHostBridge.error("indices must not be empty"))
    if (list.size > ADJUSTMENT_INDICES_MAX) {
        return ResolvedIndices(null, PluginHostBridge.error("too many indices (max $ADJUSTMENT_INDICES_MAX)"))
    }
    if (list.any { it < 0 }) {
        return ResolvedIndices(null, PluginHostBridge.error("indices must be non-negative"))
    }
    return ResolvedIndices(list.toIntArray(), null)
}

private class Targets(val indices: IntArray?, val error: String?, val ids: List<Long> = emptyList())

/** 目标层前置校验: 索引合法 (桥失败与越界分开报) + 协同可编辑 */
private fun resolveTargets(ctx: PluginHostContext): Targets {
    val resolved = resolveIndices(ctx)
    val indices = resolved.indices ?: return Targets(null, resolved.error)
    // 引擎桥失败 (超时/代际已变/授权纪元已变) 返回 null, 不能伪装成"索引越界"
    val count = ctx.vm.engineSync { ReverieCoreBridge.layerCount() }
        ?: return Targets(null, ctx.vm.pluginSyncFailure("engine timeout"))
    if (indices.any { it !in 0 until count }) {
        return Targets(null, PluginHostBridge.error("layer index out of range"))
    }
    for (i in indices) {
        if (!ctx.layerEditable(i)) return Targets(null, ctx.notEditable())
    }
    // 协同门是在快照下标上做的, 真正写入在另一个 op 里: 记下这些下标对应的 layerId,
    // op 内复核下标没被重排, 否则宁可整条放弃也不能对另一个图层动手
    val ids = indices.map { ctx.snap.layers.getOrNull(it)?.id ?: 0L }
    if (ids.any { it == 0L }) return Targets(null, PluginHostBridge.error("layer mirror out of sync"))
    return Targets(indices, null, ids)
}

/**
 * 引擎侧只读可编辑性复核 (与 ReverieCore::isLayerEditable + layerPaintDeviceFor 同口径)。
 * 必须在引擎 op 内调用: 引擎对这些索引是静默跳过的, 全被跳过时备份表为空 → commit 不推撤销。
 */
private fun engineLayerEditable(index: Int): Boolean =
    !ReverieCoreBridge.layerIsGroup(index) &&
        !ReverieCoreBridge.layerBackground(index) &&
        !ReverieCoreBridge.layerLocked(index) &&
        ReverieCoreBridge.getAdjustmentLayerConfig(index).isBlank()

/**
 * 读 p1..p4: 缺省 → 0.0 (保留内核"零值即默认"的语义); 显式给出则必须有限, 并按目录 min/max 夹取。
 * 目录未登记的槽 (引擎不读) 直接归零, 避免 int(1e308) 这类 UB。返回 null 表示参数非法。
 */
private fun readParams(meta: PluginFilterMeta, args: JSONObject): DoubleArray? {
    val out = DoubleArray(4)
    for (slot in 0..3) {
        val key = "p${slot + 1}"
        if (!args.has(key) || args.isNull(key)) continue
        val raw = args.opt(key) as? Number ?: return null
        val value = raw.toDouble()
        if (!value.isFinite()) return null
        val p = meta.params.firstOrNull { it.slot == slot }
        out[slot] = if (p == null) 0.0 else value.coerceIn(p.min.toDouble(), p.max.toDouble())
    }
    return out
}

private fun decodeLut(raw: String, expectSizes: IntArray): ByteArray? {
    if (raw.isBlank()) return null
    val bytes = try {
        Base64.decode(raw, Base64.DEFAULT)
    } catch (_: IllegalArgumentException) {
        return null
    }
    return if (bytes.size in expectSizes) bytes else null
}

/** 按目录解析 lut: LUT 型滤镜必须给够 lutBytes, 非 LUT 型滤镜不接受 lut (引擎会静默忽略) */
private fun resolveLut(meta: PluginFilterMeta, args: JSONObject): Pair<ByteArray?, String?> {
    val raw = args.optString("lut", "")
    if (meta.requiresLut) {
        val lut = decodeLut(raw, intArrayOf(meta.lutBytes))
            ?: return null to "filter ${meta.id} needs a ${meta.lutBytes}-byte base64 lut"
        return lut to null
    }
    if (raw.isNotBlank()) {
        return null to "lut is only used by LUT filters (13 curves / 30 gradient map)"
    }
    return null to null
}

private fun metaOf(type: Int): PluginFilterMeta? = PLUGIN_FILTER_CATALOG.firstOrNull { it.id == type }

internal val pluginAdjustmentMethods: Map<String, PluginHostHandler> = mapOf(

    // 内置滤镜目录: id / 名称 / 分类 / 每个引擎 p 槽的范围、单位与稳定 key
    "filters.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        val out = JSONArray()
        for (meta in PLUGIN_FILTER_CATALOG) {
            val params = JSONArray()
            for (p in meta.params) {
                params.put(
                    JSONObject()
                        .put("slot", p.slot)
                        .put("key", p.key)
                        .put("name", if (p.nameRes != 0) ctx.vm.getString(p.nameRes) else p.key)
                        .put("min", p.min.toDouble())
                        .put("max", p.max.toDouble())
                        .put("unit", p.unit),
                )
            }
            out.put(
                JSONObject()
                    .put("id", meta.id)
                    .put("name", ctx.vm.getString(meta.nameRes))
                    .put("description", if (meta.descRes != 0) ctx.vm.getString(meta.descRes) else "")
                    .put("category", meta.categoryId)
                    .put("hasSliders", meta.hasSliders)
                    .put("requiresLut", meta.requiresLut)
                    .put("lutBytes", meta.lutBytes)
                    .put("params", params),
            )
        }
        PluginHostBridge.ok(JSONObject().put("filters", out).put("maxId", PLUGIN_FILTER_ID_MAX))
    },

    // 按滤镜类型一次性应用 (三步协议包单步撤销); LUT 型滤镜 (13/30) 不走这条路径
    "filter.applyType" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        blockReason(ctx)?.let { return@to PluginHostBridge.error(it) }
        val type = ctx.args.optInt("type", -1)
        if (type !in 0..PLUGIN_FILTER_ID_MAX) {
            return@to PluginHostBridge.error("type must be 0..$PLUGIN_FILTER_ID_MAX")
        }
        val meta = metaOf(type) ?: return@to PluginHostBridge.error("unknown filter type $type")
        if (meta.requiresLut) {
            return@to PluginHostBridge.error(
                "filter $type needs a ${meta.lutBytes}-byte LUT " +
                    "(use filter.curves for 13, a gradient map LUT for 30)",
            )
        }
        val targets = resolveTargets(ctx)
        val gateError = targets.error
        if (gateError != null) return@to gateError
        val indices = targets.indices ?: return@to PluginHostBridge.error("invalid indices")
        val targetIds = targets.ids
        val params = readParams(meta, ctx.args) ?: return@to PluginHostBridge.error("invalid filter parameters")
        // 进入引擎前先复核一次活状态 (快照是分发开始时拍的, 可能已过期)
        if (sessionBusyLive(ctx, indices)) return@to PluginHostBridge.error("filter session active")
        val label = ctx.args.optString("label", "").ifBlank {
            if (meta.nameRes != 0) ctx.vm.getString(meta.nameRes) else "filter"
        }
        var committed = false
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = FILTER_OP_TIMEOUT_MS,
            afterMain = {
                if (committed) {
                    ctx.vm.notifyLayerChanged(pixelChanged = true)
                    PluginEvents.post("filter.committed", label)
                }
            },
        ) {
            if (sessionBusyLive(ctx, indices)) {
                failure = "filter session active"
                return@engineSync false
            }
            if (ReverieCoreBridge.docWidth() <= 0 || ReverieCoreBridge.docHeight() <= 0) {
                failure = "empty document"
                return@engineSync false
            }
            // 协同门与可编辑性都是在快照下标上做的: 这里复核下标仍然指向同一批图层
            val reordered = indices.indices.filter { ReverieCoreBridge.layerId(indices[it]) != targetIds[it] }
            if (reordered.isNotEmpty()) {
                failure = "layer order changed during call"
                return@engineSync false
            }
            val blocked = indices.filter { !engineLayerEditable(it) }
            if (blocked.isNotEmpty()) {
                failure = "layer not editable by engine (group/background/locked/adjustment): " +
                    blocked.joinToString()
                return@engineSync false
            }
            // 引擎真身复核: 这是与 UI 滤镜会话竞态的最后一关 —— beginFilterPreviewMulti 第一行会
            // clear() 备份表, 若 UI 会话已在途, 插件的 begin 会抹掉它的备份导致用户无法撤销。
            // 两个 op 都在引擎线程串行, 这里查到在途就整条放弃, 不碰备份表。
            if (ReverieCoreBridge.filterPreviewActive()) {
                failure = "filter session active"
                return@engineSync false
            }
            ReverieCoreBridge.beginFilterPreviewMulti(indices)
            try {
                ReverieCoreBridge.applyFilterPreviewMulti(
                    indices, type, params[0], params[1], params[2], params[3],
                )
                ReverieCoreBridge.commitFilterMulti(indices, label)
                committed = true
            } finally {
                if (!committed) ReverieCoreBridge.cancelFilterMulti(indices)
            }
            true
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!committed || !done) return@to PluginHostBridge.error(failure ?: "cannot apply filter")
        PluginHostBridge.ok(JSONObject().put("applied", indices.size))
    },

    // 曲线 LUT: r/g/b 各 256 字节 base64
    "filter.curves" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        blockReason(ctx)?.let { return@to PluginHostBridge.error(it) }
        val targets = resolveTargets(ctx)
        val gateError = targets.error
        if (gateError != null) return@to gateError
        val indices = targets.indices ?: return@to PluginHostBridge.error("invalid indices")
        val targetIds = targets.ids
        val lutSizes = intArrayOf(CURVES_CHANNEL_BYTES)
        val lutR = decodeLut(ctx.args.optString("r", ""), lutSizes)
        val lutG = decodeLut(ctx.args.optString("g", ""), lutSizes)
        val lutB = decodeLut(ctx.args.optString("b", ""), lutSizes)
        if (lutR == null || lutG == null || lutB == null) {
            return@to PluginHostBridge.error("r/g/b must be base64 of $CURVES_CHANNEL_BYTES bytes each")
        }
        if (sessionBusyLive(ctx, indices)) return@to PluginHostBridge.error("filter session active")
        val label = ctx.args.optString("label", "").ifBlank { "curves" }
        var committed = false
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = FILTER_OP_TIMEOUT_MS,
            afterMain = {
                if (committed) {
                    ctx.vm.notifyLayerChanged(pixelChanged = true)
                    PluginEvents.post("filter.committed", label)
                }
            },
        ) {
            if (sessionBusyLive(ctx, indices)) {
                failure = "filter session active"
                return@engineSync false
            }
            if (ReverieCoreBridge.docWidth() <= 0 || ReverieCoreBridge.docHeight() <= 0) {
                failure = "empty document"
                return@engineSync false
            }
            // 协同门与可编辑性都是在快照下标上做的: 这里复核下标仍然指向同一批图层
            val reordered = indices.indices.filter { ReverieCoreBridge.layerId(indices[it]) != targetIds[it] }
            if (reordered.isNotEmpty()) {
                failure = "layer order changed during call"
                return@engineSync false
            }
            val blocked = indices.filter { !engineLayerEditable(it) }
            if (blocked.isNotEmpty()) {
                failure = "layer not editable by engine (group/background/locked/adjustment): " +
                    blocked.joinToString()
                return@engineSync false
            }
            // 引擎真身复核: 这是与 UI 滤镜会话竞态的最后一关 —— beginFilterPreviewMulti 第一行会
            // clear() 备份表, 若 UI 会话已在途, 插件的 begin 会抹掉它的备份导致用户无法撤销。
            // 两个 op 都在引擎线程串行, 这里查到在途就整条放弃, 不碰备份表。
            if (ReverieCoreBridge.filterPreviewActive()) {
                failure = "filter session active"
                return@engineSync false
            }
            ReverieCoreBridge.beginFilterPreviewMulti(indices)
            try {
                ReverieCoreBridge.applyCurvesLUTPreviewMulti(indices, lutR, lutG, lutB)
                ReverieCoreBridge.commitFilterMulti(indices, label)
                committed = true
            } finally {
                if (!committed) ReverieCoreBridge.cancelFilterMulti(indices)
            }
            true
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!committed || !done) return@to PluginHostBridge.error(failure ?: "cannot apply curves")
        PluginHostBridge.ok(JSONObject().put("applied", indices.size))
    },

    // 新建调整图层 (非破坏, 不落像素); 引擎侧会 cancelTransformPreview, 故必须先过会话门
    "adjust.create" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        blockReason(ctx)?.let { return@to PluginHostBridge.error(it) }
        if (ctx.snap.collabActive) return@to PluginHostBridge.error("adjustment layers are not supported in collab")
        val type = ctx.args.optInt("type", -1)
        if (type !in 0..PLUGIN_FILTER_ID_MAX) {
            return@to PluginHostBridge.error("type must be 0..$PLUGIN_FILTER_ID_MAX")
        }
        val meta = metaOf(type) ?: return@to PluginHostBridge.error("unknown filter type $type")
        val (lut, lutError) = resolveLut(meta, ctx.args)
        if (lutError != null) return@to PluginHostBridge.error(lutError)
        val params = readParams(meta, ctx.args) ?: return@to PluginHostBridge.error("invalid filter parameters")
        val name = ctx.args.optString("name", "").ifBlank { ctx.vm.getString(R.string.layer_default_filter) }
        if (sessionBusyLive(ctx, IntArray(0))) return@to PluginHostBridge.error("filter session active")
        var created = -1
        var failure: String? = null
        val index = ctx.vm.engineSync(
            notify = false,
            timeoutMs = FILTER_OP_TIMEOUT_MS,
            afterMain = { if (created >= 0) ctx.vm.notifyLayerChanged() },
        ) {
            if (sessionBusyLive(ctx, IntArray(0))) {
                failure = "filter session active"
                return@engineSync -1
            }
            if (!ReverieCoreBridge.createAdjustmentLayer(
                    name, type, params[0], params[1], params[2], params[3], lut,
                )
            ) {
                failure = "cannot create adjustment layer"
                return@engineSync -1
            }
            created = ReverieCoreBridge.currentLayerIndex()
            created
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (index < 0) return@to PluginHostBridge.error(failure ?: "cannot create adjustment layer")
        PluginHostBridge.ok(JSONObject().put("index", index))
    },

    // 读取调整层当前配置 (非调整层返回空串)
    "adjust.get" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        blockReason(ctx)?.let { return@to PluginHostBridge.error(it) }
        val index = ctx.args.optInt("index", -1)
        val count = ctx.vm.engineSync { ReverieCoreBridge.layerCount() }
            ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (index !in 0 until count) return@to PluginHostBridge.error("layer index out of range")
        val json = ctx.vm.engineSync(timeoutMs = FILTER_OP_TIMEOUT_MS) {
            ReverieCoreBridge.getAdjustmentLayerConfig(index)
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (json.isBlank()) return@to PluginHostBridge.error("not an adjustment layer")
        PluginHostBridge.ok(JSONObject().put("config", json))
    },

    // 更新调整层配置 (入撤销栈); 撤销基线由引擎当前配置在同一次往返里给出, 插件传入的 orig 一律忽略
    "adjust.set" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        blockReason(ctx)?.let { return@to PluginHostBridge.error(it) }
        if (ctx.snap.collabActive) return@to PluginHostBridge.error("adjustment layers are not supported in collab")
        val index = ctx.args.optInt("index", -1)
        val count = ctx.vm.engineSync { ReverieCoreBridge.layerCount() }
            ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (index !in 0 until count) return@to PluginHostBridge.error("layer index out of range")
        if (!ctx.propsEditable(index)) return@to ctx.notEditable()
        val type = ctx.args.optInt("type", -1)
        if (type !in 0..PLUGIN_FILTER_ID_MAX) {
            return@to PluginHostBridge.error("type must be 0..$PLUGIN_FILTER_ID_MAX")
        }
        val meta = metaOf(type) ?: return@to PluginHostBridge.error("unknown filter type $type")
        val (lut, lutError) = resolveLut(meta, ctx.args)
        if (lutError != null) return@to PluginHostBridge.error(lutError)
        val params = readParams(meta, ctx.args) ?: return@to PluginHostBridge.error("invalid filter parameters")
        if (sessionBusyLive(ctx, intArrayOf(index))) return@to PluginHostBridge.error("filter session active")
        var applied = false
        var failure: String? = null
        val ok = ctx.vm.engineSync(
            notify = false,
            timeoutMs = FILTER_OP_TIMEOUT_MS,
            afterMain = { if (applied) ctx.vm.notifyLayerChanged() },
        ) {
            if (sessionBusyLive(ctx, intArrayOf(index))) {
                failure = "filter session active"
                return@engineSync false
            }
            // 撤销基线必须是引擎当前配置: 插件自报 orig 可让一次撤销跳到任意状态, 连续 set 各带不同 orig
            // 还会让撤销栈语义错乱
            val current = ReverieCoreBridge.getAdjustmentLayerConfig(index)
            if (current.isBlank()) {
                failure = "not an adjustment layer"
                return@engineSync false
            }
            applied = ReverieCoreBridge.setAdjustmentLayerConfig(
                index, type, params[0], params[1], params[2], params[3], lut, current,
            )
            applied
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!ok) return@to PluginHostBridge.error(failure ?: "cannot update adjustment layer")
        PluginHostBridge.ok(true)
    },
)
