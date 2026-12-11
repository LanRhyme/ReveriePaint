/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostLayerExtras.kt - 图层补充能力 (layers.extras.*)
 *
 * 补的是既有 layers.* 没覆盖、且**不需要 UI 交互、不破坏撤销栈**的那部分图层能力:
 * 结构/身份只读面 (uuid / depth / nodeType / 组穿透 / 继承透明度) 与三个自带单步撤销的引擎写操作。
 *
 * 撤销口径: setLayerAlphaInherited / setGroupPassThrough / moveLayerOut / stampVisibleLayers
 * 在引擎侧各自 push 自己的命令 (moveLayerOut 带附属蒙版时内部开宏), 因此这里**不外包宏** ——
 * 外包空宏会在 KUndo2QStack 里留下一个什么都不做的撤销步 (beginMacro 立即入栈, endMacro 只推进 index)。
 *
 * 刻意不暴露: rasterizeLayer / flattenGroup (调整层栅格化会把滤镜永久烘进下方兄弟层, 波及面超出目标图层)、
 * soloLayer (纯渲染过滤但会改 UI 独显态)、panelMeta (分格会话状态)、collab 归属/权限 (属协同域)。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.LayerSnapshotProbe
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.ensureCollabInsertIntoGroup
import com.reverie.paint.core.isHistoryBlockedByTransform
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.notifyLayerChanged
import com.reverie.paint.core.pluginFilterSession
import com.reverie.paint.core.pluginGeometryBlockReason
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.LayerNodeType
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONObject

private const val LAYER_EXTRAS_OP_TIMEOUT_MS = 8_000L

private const val LAYER_EXTRAS_SESSION_RECHECK_TIMEOUT_MS = 250L

private class ExtrasTarget(val index: Int, val id: Long, val error: String?)

private class ExtrasRead(val json: JSONObject?, val error: String?)

/** 写操作目标: 索引合法 (引擎桥失败与越界分开报) + 记下镜像 id 供 op 内复核下标没被重排 */
private fun resolveExtrasTarget(ctx: PluginHostContext): ExtrasTarget {
    // 缺省 = 当前层 (与 fill.gradient / text.get 同一口径), 显式传入才按传入值
    val index = if (!ctx.args.has("index") || ctx.args.isNull("index")) {
        ctx.snap.currentLayerIndex
    } else {
        ctx.args.optInt("index", -1)
    }
    val count = ctx.vm.engineSync { ReverieCoreBridge.layerCount() }
        ?: return ExtrasTarget(-1, 0L, ctx.vm.pluginSyncFailure("engine timeout"))
    if (index !in 0 until count) {
        return ExtrasTarget(-1, 0L, PluginHostBridge.error("layer index out of range"))
    }
    val id = ctx.snap.layers.getOrNull(index)?.id ?: 0L
    if (id == 0L) return ExtrasTarget(-1, 0L, PluginHostBridge.error("layer mirror out of sync"))
    return ExtrasTarget(index, id, null)
}

/** 活状态复核: 写操作会重组合投影, 与在途的 UI 滤镜会话/变换预览叠加会让那一步撤销语义错乱 */
private fun extrasSessionBusyLive(ctx: PluginHostContext): Boolean {
    val clear = ctx.vm.mainRead(timeoutMs = LAYER_EXTRAS_SESSION_RECHECK_TIMEOUT_MS) {
        if (ctx.vm.pluginFilterSession != null) return@mainRead false
        if (ctx.vm.isFilterAdjustActive) return@mainRead false
        if (ctx.vm.isHistoryBlockedByTransform) return@mainRead false
        true
    }
    return clear != true
}

/** 与 VM collabEnclosingGroupIndex 同口径, 但读分发快照 (工作线程可读, 不碰 Compose 状态) */
private fun enclosingGroupIndex(layers: List<PaintViewModel.LayerUiState>, index: Int): Int {
    val target = layers.getOrNull(index) ?: return -1
    if (target.depth <= 0) return -1
    for (k in (index - 1) downTo 0) {
        val cand = layers[k]
        if (cand.isGroup && cand.depth == target.depth - 1) return k
    }
    return -1
}

internal val pluginLayerExtrasMethods: Map<String, PluginHostHandler> = mapOf(

    // 结构与身份只读面: layers.info 之外的 uuid / 树深度 / 节点类型 / 组穿透 / 继承透明度 / 独显
    "layers.extras.struct" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val explicitIndex = if (!ctx.args.has("index") || ctx.args.isNull("index")) null else ctx.args.optInt("index", -1)
        val read = ctx.vm.engineSync(timeoutMs = LAYER_EXTRAS_OP_TIMEOUT_MS) {
            val page = LayerSnapshotProbe.read()
                ?: return@engineSync ExtrasRead(null, "layer snapshot unavailable")
            // 缺省 = 当前层 (与 fill.gradient / text.get 同一口径)
            val index = explicitIndex ?: page.currentLayer
            val entry = page.layers.getOrNull(index)
                ?: return@engineSync ExtrasRead(null, "layer index out of range")
            ExtrasRead(
                JSONObject()
                    .put("index", entry.index)
                    .put("id", entry.id)
                    .put("uuid", ReverieCoreBridge.layerUuid(index))
                    .put("name", entry.name)
                    .put("nodeType", entry.nodeType)
                    .put("depth", entry.depth)
                    .put("isGroup", entry.isGroup)
                    .put("isBackground", entry.isBackground)
                    .put("alphaInherited", entry.alphaInherited)
                    .put("passThrough", entry.passThrough)
                    .put("soloed", entry.soloed)
                    .put("current", page.currentLayer == index),
                null,
            )
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        read.error?.let { return@to PluginHostBridge.error(it) }
        PluginHostBridge.ok(read.json)
    },

    // 按 uuid 反查当前下标: 图层下标会随增删/重排漂移, uuid 在同一文档内稳定 (随 .revp 持久化)
    "layers.extras.findByUuid" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val uuid = ctx.args.optString("uuid", "").trim()
        if (uuid.isEmpty()) return@to PluginHostBridge.error("uuid required")
        val found = ctx.vm.engineSync { ReverieCoreBridge.layerIndexByUuid(uuid) }
            ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        PluginHostBridge.ok(JSONObject().put("found", found >= 0).put("index", found))
    },

    // 继承透明度 (inherit alpha): 引擎自带单步撤销; 开启时会自动关掉剪切蒙版 (二者互斥)
    "layers.extras.setAlphaInherited" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val target = resolveExtrasTarget(ctx)
        target.error?.let { return@to it }
        val index = target.index
        if (index == 0) return@to PluginHostBridge.error("background layer has no alpha inheritance")
        val entry = ctx.snap.layers.getOrNull(index)
            ?: return@to PluginHostBridge.error("layer mirror out of sync")
        // 引擎对蒙版节点是静默 no-op, 且 getter 会回落到 m_layers 的缓存值 -> 必须先挡掉, 否则会假成功
        if (LayerNodeType.isMask(entry.nodeType)) return@to PluginHostBridge.error("mask node cannot inherit alpha")
        val enable = ctx.args.optBoolean("value", ctx.args.optBoolean("enabled", false))
        if (!ctx.propsEditable(index)) return@to ctx.notEditable()
        var applied = false
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = LAYER_EXTRAS_OP_TIMEOUT_MS,
            afterMain = { if (applied) ctx.vm.notifyLayerChanged() },
        ) {
            if (extrasSessionBusyLive(ctx)) {
                failure = "filter session active"
                return@engineSync false
            }
            if (ReverieCoreBridge.layerId(index) != target.id) {
                failure = "layer order changed during call"
                return@engineSync false
            }
            ReverieCoreBridge.setLayerAlphaInherited(index, enable)
            // 引擎对不可改的层是静默 no-op: 回读确认, 否则会返回"成功"却什么都没改
            applied = ReverieCoreBridge.layerAlphaInherited(index) == enable
            if (!applied) failure = "engine rejected (not a layer / collab / locked)"
            applied
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done) return@to PluginHostBridge.error(failure ?: "cannot change alpha inheritance")
        PluginHostBridge.ok(true)
    },

    // 组穿透混合 (pass-through): 仅对图层组有效, 引擎自带单步撤销
    "layers.extras.setPassThrough" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val target = resolveExtrasTarget(ctx)
        target.error?.let { return@to it }
        val index = target.index
        val passThrough = ctx.args.optBoolean("value", ctx.args.optBoolean("passThrough", false))
        if (!ctx.propsEditable(index)) return@to ctx.notEditable()
        var applied = false
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = LAYER_EXTRAS_OP_TIMEOUT_MS,
            afterMain = { if (applied) ctx.vm.notifyLayerChanged() },
        ) {
            if (extrasSessionBusyLive(ctx)) {
                failure = "filter session active"
                return@engineSync false
            }
            if (ReverieCoreBridge.layerId(index) != target.id) {
                failure = "layer order changed during call"
                return@engineSync false
            }
            if (!ReverieCoreBridge.layerIsGroup(index)) {
                failure = "not a group layer"
                return@engineSync false
            }
            applied = ReverieCoreBridge.setGroupPassThrough(index, passThrough)
            if (!applied) failure = "engine rejected pass-through change"
            applied
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done) return@to PluginHostBridge.error(failure ?: "cannot change pass-through")
        PluginHostBridge.ok(true)
    },

    // 移出所在组 (落到根层): 引擎自带单步撤销 (带附属蒙版时内部开宏成一步)
    "layers.extras.moveOut" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val target = resolveExtrasTarget(ctx)
        target.error?.let { return@to it }
        val index = target.index
        val entry = ctx.snap.layers.getOrNull(index)
            ?: return@to PluginHostBridge.error("layer mirror out of sync")
        if (entry.depth <= 0) return@to PluginHostBridge.error("layer is not inside a group")
        if (!ctx.propsEditable(index)) return@to ctx.notEditable()
        if (ctx.snap.collabActive) {
            // 与 VM moveLayerOut 同门: 落点组也要有插入权限
            val enclosing = enclosingGroupIndex(ctx.snap.layers, index)
            if (enclosing >= 0) {
                val allowed = ctx.vm.mainRead {
                    ctx.vm.ensureCollabInsertIntoGroup(enclosing, showToast = false)
                }
                if (allowed == null) return@to ctx.vm.pluginSyncFailure("main thread timeout")
                if (!allowed) return@to PluginHostBridge.error("layer not editable")
            }
        }
        var moved = false
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = LAYER_EXTRAS_OP_TIMEOUT_MS,
            afterMain = { if (moved) ctx.vm.notifyLayerChanged() },
        ) {
            if (extrasSessionBusyLive(ctx)) {
                failure = "filter session active"
                return@engineSync false
            }
            if (ReverieCoreBridge.layerId(index) != target.id) {
                failure = "layer order changed during call"
                return@engineSync false
            }
            moved = ReverieCoreBridge.moveLayerOut(index)
            if (!moved) failure = "engine rejected move out (locked / mask node / not in a group)"
            moved
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done) return@to PluginHostBridge.error(failure ?: "cannot move layer out of group")
        PluginHostBridge.ok(true)
    },

    // 盖印可见图层: 把当前可见内容合并成一张新图层 (引擎自带单步撤销, 返回新图层下标)
    "layers.extras.stamp" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        var created = -1
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = LAYER_EXTRAS_OP_TIMEOUT_MS,
            afterMain = { if (created >= 0) ctx.vm.notifyLayerChanged() },
        ) {
            if (extrasSessionBusyLive(ctx)) {
                failure = "filter session active"
                return@engineSync false
            }
            if (ReverieCoreBridge.docWidth() <= 0 || ReverieCoreBridge.docHeight() <= 0) {
                failure = "empty document"
                return@engineSync false
            }
            created = ReverieCoreBridge.stampVisibleLayers()
            if (created < 0) failure = "engine rejected stamp"
            created >= 0
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done) return@to PluginHostBridge.error(failure ?: "cannot stamp visible layers")
        PluginHostBridge.ok(JSONObject().put("index", created))
    },
)
