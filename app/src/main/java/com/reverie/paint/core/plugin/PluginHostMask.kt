/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostMask.kt - 图层蒙版 (mask.*)
 *
 * 方法表在 PluginHostMethods 里汇总; 本文件只负责自己这一域的权限门控/引擎往返/错误信封。
 *
 * 引擎侧四个蒙版 JNI (addMaskToLayer / removeMask / invertMask / applyMask) **自带单步撤销**:
 * KisImageLayerAddCommand / KisImageLayerRemoveCommand / KisTransaction / applyMask 内部
 * beginUndoMacro-endUndoMacro。因此这里**不再外包宏** —— KUndo2QStack::beginMacro 会立刻把命令入栈,
 * endMacro 只推进 index, 外包一个空宏等于往用户撤销栈里塞一个什么都不做的撤销步 (失败路径尤其明显)。
 *
 * 索引语义与引擎一致: remove / invert / apply 传**宿主或蒙版节点**的索引都能被引擎解析;
 * add 只接受宿主索引, 且引擎拒绝背景层 (index 0)。蒙版节点类型一律读引擎快照 (LayerSnapshotProbe,
 * 在引擎 op 内取), 不用分发快照猜 —— 快照是分发开始时拍的, 排队期间蒙版可能已被增删。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.LayerSnapshotProbe
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.SnapshotLayer
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.isHistoryBlockedByTransform
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.notifyLayerChanged
import com.reverie.paint.core.pluginFilterSession
import com.reverie.paint.core.pluginGeometryBlockReason
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.LayerMaskType
import com.reverie.paint.model.LayerNodeType
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONObject

/** 蒙版结构操作会重组合投影并增删节点, 给足与滤镜/几何同级的引擎往返预算 */
private const val MASK_OP_TIMEOUT_MS = 8_000L

/** op 内复核会话态的主线程往返预算: 读不到主线程状态一律按"会话在途"保守拒绝 */
private const val MASK_SESSION_RECHECK_TIMEOUT_MS = 250L

private class MaskTarget(val index: Int, val id: Long, val error: String?)

private class MaskStatus(val json: JSONObject?, val error: String?)

/**
 * 写操作目标: 索引合法 (引擎桥失败与越界分开报) + 记下镜像 id 供 op 内复核下标没被重排。
 * 协同门是在快照下标上做的, 真正写入在另一个 op 里, 下标漂移时宁可整条放弃也不能对别的图层动手。
 */
private fun resolveMaskTarget(ctx: PluginHostContext): MaskTarget {
    // 缺省 = 当前层 (与 fill.gradient / text.get 同一口径), 显式传入才按传入值
    val index = if (!ctx.args.has("index") || ctx.args.isNull("index")) {
        ctx.snap.currentLayerIndex
    } else {
        ctx.args.optInt("index", -1)
    }
    val count = ctx.vm.engineSync { ReverieCoreBridge.layerCount() }
        ?: return MaskTarget(-1, 0L, ctx.vm.pluginSyncFailure("engine timeout"))
    if (index !in 0 until count) {
        return MaskTarget(-1, 0L, PluginHostBridge.error("layer index out of range"))
    }
    val id = ctx.snap.layers.getOrNull(index)?.id ?: 0L
    if (id == 0L) return MaskTarget(-1, 0L, PluginHostBridge.error("layer mirror out of sync"))
    return MaskTarget(index, id, null)
}

/**
 * 活状态复核 (主线程一次往返): 快照是分发开始时拍的, 排队期间用户可能刚好打开内置滤镜面板或变换预览,
 * 蒙版增删会重组合整幅投影并改图层树, 与在途会话叠加会让 UI 那一步的撤销语义错乱。
 * 读不到主线程状态 (超时/代际已变) 一律按"在途"拒绝。
 */
private fun maskSessionBusyLive(ctx: PluginHostContext): Boolean {
    val clear = ctx.vm.mainRead(timeoutMs = MASK_SESSION_RECHECK_TIMEOUT_MS) {
        if (ctx.vm.pluginFilterSession != null) return@mainRead false
        if (ctx.vm.isFilterAdjustActive) return@mainRead false
        if (ctx.vm.isHistoryBlockedByTransform) return@mainRead false
        true
    }
    return clear != true
}

private fun maskTypeName(nodeType: Int): String = when (nodeType) {
    LayerNodeType.TRANSPARENCY_MASK -> "transparency"
    LayerNodeType.FILTER_MASK -> "filter"
    LayerNodeType.TRANSFORM_MASK -> "transform"
    LayerNodeType.SELECTION_MASK -> "selection"
    else -> "unknown"
}

/**
 * 在引擎快照里解析 index 指向的蒙版: 传蒙版节点本身就返回它 (宿主 = 最近的更浅层前驱);
 * 传宿主则按引擎 removeMask/applyMask 的约定看紧邻的下一条 (子蒙版 depth+1, 同级画层蒙版 depth 相同)。
 */
private fun resolveMaskEntry(layers: List<SnapshotLayer>, index: Int): Pair<SnapshotLayer, Int>? {
    val entry = layers.getOrNull(index) ?: return null
    if (LayerNodeType.isMask(entry.nodeType)) {
        var host = index - 1
        while (host >= 0 && layers[host].depth >= entry.depth) host--
        return entry to host
    }
    val next = layers.getOrNull(index + 1) ?: return null
    if (!LayerNodeType.isMask(next.nodeType)) return null
    if (next.depth < entry.depth || next.depth > entry.depth + 1) return null
    return next to index
}

internal val pluginMaskMethods: Map<String, PluginHostHandler> = mapOf(

    // 给图层加蒙版: transparency = 空白透明蒙版 (全透光), selection = 用当前选区建局部选区蒙版
    "mask.add" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val typeArg = ctx.args.optString("type", "transparency").trim().lowercase()
        val maskType = when (typeArg) {
            "", "transparency" -> LayerMaskType.TRANSPARENCY
            "selection" -> LayerMaskType.SELECTION
            else -> return@to PluginHostBridge.error("type must be transparency or selection")
        }
        // 与 VM addMaskToLayer 同门: 协同房间里只支持透明蒙版 (引擎侧同样拒绝其它类型)
        if (ctx.snap.collabActive && maskType != LayerMaskType.TRANSPARENCY) {
            return@to PluginHostBridge.error("only transparency masks are supported in collab")
        }
        val target = resolveMaskTarget(ctx)
        target.error?.let { return@to it }
        val index = target.index
        if (index == 0) return@to PluginHostBridge.error("background layer cannot take a mask")
        if (!ctx.propsEditable(index)) return@to ctx.notEditable()
        var maskIndex = -1
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = MASK_OP_TIMEOUT_MS,
            afterMain = { if (maskIndex >= 0) ctx.vm.notifyLayerChanged() },
        ) {
            if (maskSessionBusyLive(ctx)) {
                failure = "filter session active"
                return@engineSync false
            }
            if (ReverieCoreBridge.layerId(index) != target.id) {
                failure = "layer order changed during call"
                return@engineSync false
            }
            if (maskType == LayerMaskType.SELECTION && !ReverieCoreBridge.hasSelection()) {
                failure = "no selection to build a selection mask from"
                return@engineSync false
            }
            if (!ReverieCoreBridge.addMaskToLayer(index, maskType)) {
                failure = "engine rejected mask creation (layer cannot take a mask)"
                return@engineSync false
            }
            // 引擎把当前层停在新建/已存在的蒙版上 (宿主已有透明蒙版时是切换而非新建)
            maskIndex = ReverieCoreBridge.currentLayerIndex()
            true
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done || maskIndex < 0) return@to PluginHostBridge.error(failure ?: "cannot add mask")
        PluginHostBridge.ok(
            JSONObject()
                .put("index", maskIndex)
                .put("hostIndex", index)
                .put("type", if (maskType == LayerMaskType.SELECTION) "selection" else "transparency"),
        )
    },

    // 移除蒙版 (传宿主或蒙版节点索引均可; 引擎自带单步撤销, 删完当前层回到宿主)
    "mask.remove" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val target = resolveMaskTarget(ctx)
        target.error?.let { return@to it }
        val index = target.index
        if (!ctx.propsEditable(index)) return@to ctx.notEditable()
        // 传宿主索引时引擎会连带删掉紧邻上方的透明蒙版 (引擎 case 2): 两个下标都要过协同门
        val next = ctx.snap.layers.getOrNull(index + 1)
        if (next != null && next.nodeType == LayerNodeType.TRANSPARENCY_MASK && !ctx.propsEditable(index + 1)) {
            return@to ctx.notEditable()
        }
        var removed = false
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = MASK_OP_TIMEOUT_MS,
            afterMain = { if (removed) ctx.vm.notifyLayerChanged() },
        ) {
            if (maskSessionBusyLive(ctx)) {
                failure = "filter session active"
                return@engineSync false
            }
            if (ReverieCoreBridge.layerId(index) != target.id) {
                failure = "layer order changed during call"
                return@engineSync false
            }
            removed = ReverieCoreBridge.removeMask(index)
            if (!removed) failure = "engine rejected mask removal (no mask on this layer)"
            removed
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done) return@to PluginHostBridge.error(failure ?: "cannot remove mask")
        PluginHostBridge.ok(true)
    },

    // 反转蒙版 (传宿主或蒙版节点索引均可; 引擎走 KisTransaction, 自带单步撤销)
    "mask.invert" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val target = resolveMaskTarget(ctx)
        target.error?.let { return@to it }
        val index = target.index
        if (!ctx.layerEditable(index)) return@to ctx.notEditable()
        var inverted = false
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = MASK_OP_TIMEOUT_MS,
            afterMain = { if (inverted) ctx.vm.notifyLayerChanged(pixelChanged = true) },
        ) {
            if (maskSessionBusyLive(ctx)) {
                failure = "filter session active"
                return@engineSync false
            }
            if (ReverieCoreBridge.layerId(index) != target.id) {
                failure = "layer order changed during call"
                return@engineSync false
            }
            inverted = ReverieCoreBridge.invertMask(index)
            if (!inverted) failure = "engine rejected mask invert (no mask on this layer)"
            inverted
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done) return@to PluginHostBridge.error(failure ?: "cannot invert mask")
        PluginHostBridge.ok(true)
    },

    // 应用(合并)蒙版: 把蒙版烘进宿主 alpha 并删除蒙版节点 (引擎内部宏 = 单步撤销)
    "mask.apply" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val target = resolveMaskTarget(ctx)
        target.error?.let { return@to it }
        val index = target.index
        if (!ctx.layerEditable(index)) return@to ctx.notEditable()
        var applied = false
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = MASK_OP_TIMEOUT_MS,
            afterMain = { if (applied) ctx.vm.notifyLayerChanged(pixelChanged = true) },
        ) {
            if (maskSessionBusyLive(ctx)) {
                failure = "filter session active"
                return@engineSync false
            }
            if (ReverieCoreBridge.layerId(index) != target.id) {
                failure = "layer order changed during call"
                return@engineSync false
            }
            applied = ReverieCoreBridge.applyMask(index)
            if (!applied) failure = "engine rejected mask apply (no mask / host is not a paint layer)"
            applied
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done) return@to PluginHostBridge.error(failure ?: "cannot apply mask")
        PluginHostBridge.ok(true)
    },

    // 读蒙版状态: 是否已挂蒙版 / 蒙版是否启用(可见) / 是否来自选区; 一律读引擎快照, 不用分发快照
    "mask.status" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val explicitIndex = if (!ctx.args.has("index") || ctx.args.isNull("index")) null else ctx.args.optInt("index", -1)
        val status = ctx.vm.engineSync(timeoutMs = MASK_OP_TIMEOUT_MS) {
            val page = LayerSnapshotProbe.read()
                ?: return@engineSync MaskStatus(null, "layer snapshot unavailable")
            val layers = page.layers
            // 缺省 = 当前层 (与 fill.gradient / text.get 同一口径)
            val index = explicitIndex ?: page.currentLayer
            if (index !in 0 until layers.size) {
                return@engineSync MaskStatus(null, "layer index out of range")
            }
            val resolved = resolveMaskEntry(layers, index)
            val mask = resolved?.first
            val hostIndex = resolved?.second ?: index
            MaskStatus(
                JSONObject()
                    .put("index", index)
                    .put("hostIndex", hostIndex)
                    .put("hasMask", mask != null)
                    .put("maskIndex", mask?.index ?: -1)
                    .put("id", mask?.id ?: 0L)
                    .put("name", mask?.name ?: "")
                    .put("type", if (mask != null) maskTypeName(mask.nodeType) else "")
                    .put("enabled", mask?.visible ?: false)
                    .put("fromSelection", mask != null && mask.nodeType == LayerNodeType.SELECTION_MASK)
                    .put("current", page.currentLayer == (mask?.index ?: -1)),
                null,
            )
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        status.error?.let { return@to PluginHostBridge.error(it) }
        PluginHostBridge.ok(status.json)
    },
)
