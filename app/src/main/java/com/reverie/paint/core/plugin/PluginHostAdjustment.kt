/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostAdjustment.kt - 调整图层与内置滤镜面 (filters.list / filter.applyType / filter.curves / adjust.*)
 *
 * 引擎侧已注册 reverie-f0..35 共 36 个滤镜 (ReverieCoreFilterRegistry), 调整图层走
 * createAdjustmentLayer / setAdjustmentLayerConfig / getAdjustmentLayerConfig。
 * 像素滤镜走既有三步协议 (beginFilterPreviewMulti → apply*PreviewMulti → commitFilterMulti) 包单步撤销。
 */
package com.reverie.paint.core.plugin

import android.util.Base64
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.getString
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.PLUGIN_FILTER_CATALOG
import com.reverie.paint.model.PLUGIN_FILTER_ID_MAX
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

private const val FILTER_OP_TIMEOUT_MS = 8_000L

/** 与 pixels/几何同一道门: 滤镜会话或变换预览在途时引擎状态不可叠加 */
private fun blockReason(ctx: PluginHostContext): String? = when {
    ctx.snap.pluginFilterSessionActive -> "plugin filter session active"
    ctx.snap.filterAdjustActive -> "filter session active"
    ctx.snap.transformPreviewActive -> "transform preview active"
    else -> null
}

private fun resolveIndices(ctx: PluginHostContext): IntArray? {
    val arr = ctx.args.optJSONArray("indices")
    val list = if (arr != null) {
        (0 until arr.length()).map { arr.optInt(it, -1) }
    } else {
        listOf(ctx.snap.currentLayerIndex)
    }
    if (list.isEmpty() || list.any { it < 0 }) return null
    return list.toIntArray()
}

/** 引擎层数校验 (与分发层 indexValid 同语义: 桥失败与越界要区分) */
private fun indexInRange(ctx: PluginHostContext, index: Int): Boolean {
    val n = ctx.vm.engineSync { ReverieCoreBridge.layerCount() } ?: return false
    return index in 0 until n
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

internal val pluginAdjustmentMethods: Map<String, PluginHostHandler> = mapOf(

    // 内置滤镜目录: id / 名称 / 分类 / 每个参数槽的范围与单位
    "filters.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        val out = JSONArray()
        for (meta in PLUGIN_FILTER_CATALOG) {
            val params = JSONArray()
            for (p in meta.params) {
                params.put(
                    JSONObject()
                        .put("slot", p.slot)
                        .put("name", if (p.nameRes != 0) ctx.vm.getString(p.nameRes) else "")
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
                    .put("params", params),
            )
        }
        PluginHostBridge.ok(JSONObject().put("filters", out).put("maxId", PLUGIN_FILTER_ID_MAX))
    },

    // 按滤镜类型一次性应用 (三步协议包单步撤销)
    "filter.applyType" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        blockReason(ctx)?.let { return@to PluginHostBridge.error(it) }
        val type = ctx.args.optInt("type", -1)
        if (type !in 0..PLUGIN_FILTER_ID_MAX) {
            return@to PluginHostBridge.error("type must be 0..$PLUGIN_FILTER_ID_MAX")
        }
        val indices = resolveIndices(ctx) ?: return@to PluginHostBridge.error("invalid indices")
        for (i in indices) {
            if (!indexInRange(ctx, i)) return@to PluginHostBridge.error("layer index out of range")
            if (!ctx.layerEditable(i)) return@to ctx.notEditable()
        }
        val p1 = ctx.args.optDouble("p1", 0.0)
        val p2 = ctx.args.optDouble("p2", 0.0)
        val p3 = ctx.args.optDouble("p3", 0.0)
        val p4 = ctx.args.optDouble("p4", 0.0)
        if (listOf(p1, p2, p3, p4).any { !it.isFinite() }) {
            return@to PluginHostBridge.error("invalid filter parameters")
        }
        val label = ctx.args.optString("label", "").ifBlank {
            PLUGIN_FILTER_CATALOG.firstOrNull { it.id == type }?.let { ctx.vm.getString(it.nameRes) } ?: "filter"
        }
        var committed = false
        val done = ctx.vm.engineSync(notify = true, timeoutMs = FILTER_OP_TIMEOUT_MS, afterMain = {
            PluginEvents.post("filter.committed", label)
        }) {
            ReverieCoreBridge.beginFilterPreviewMulti(indices)
            try {
                ReverieCoreBridge.applyFilterPreviewMulti(indices, type, p1, p2, p3, p4)
                ReverieCoreBridge.commitFilterMulti(indices, label)
                committed = true
            } finally {
                if (!committed) ReverieCoreBridge.cancelFilterMulti(indices)
            }
            true
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!committed || !done) return@to PluginHostBridge.error("cannot apply filter")
        PluginHostBridge.ok(JSONObject().put("applied", indices.size))
    },

    // 曲线 LUT: r/g/b 各 256 字节 base64
    "filter.curves" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        blockReason(ctx)?.let { return@to PluginHostBridge.error(it) }
        val indices = resolveIndices(ctx) ?: return@to PluginHostBridge.error("invalid indices")
        for (i in indices) {
            if (!indexInRange(ctx, i)) return@to PluginHostBridge.error("layer index out of range")
            if (!ctx.layerEditable(i)) return@to ctx.notEditable()
        }
        val lutR = decodeLut(ctx.args.optString("r", ""), intArrayOf(256))
        val lutG = decodeLut(ctx.args.optString("g", ""), intArrayOf(256))
        val lutB = decodeLut(ctx.args.optString("b", ""), intArrayOf(256))
        if (lutR == null || lutG == null || lutB == null) {
            return@to PluginHostBridge.error("r/g/b must be base64 of 256 bytes each")
        }
        val label = ctx.args.optString("label", "").ifBlank { "curves" }
        var committed = false
        val done = ctx.vm.engineSync(notify = true, timeoutMs = FILTER_OP_TIMEOUT_MS, afterMain = {
            PluginEvents.post("filter.committed", label)
        }) {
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
        if (!committed || !done) return@to PluginHostBridge.error("cannot apply curves")
        PluginHostBridge.ok(JSONObject().put("applied", indices.size))
    },

    // 新建调整图层 (非破坏, 不落像素)
    "adjust.create" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        if (ctx.snap.collabActive) return@to PluginHostBridge.error("adjustment layers are not supported in collab")
        val type = ctx.args.optInt("type", -1)
        if (type !in 0..PLUGIN_FILTER_ID_MAX) {
            return@to PluginHostBridge.error("type must be 0..$PLUGIN_FILTER_ID_MAX")
        }
        val name = ctx.args.optString("name", "").ifBlank { "滤镜图层" }
        val lut = decodeLut(ctx.args.optString("lut", ""), intArrayOf(768, 1024))
        if (ctx.args.optString("lut", "").isNotBlank() && lut == null) {
            return@to PluginHostBridge.error("lut must be base64 of 768 (curves) or 1024 (gradient map) bytes")
        }
        val p1 = ctx.args.optDouble("p1", 0.0)
        val p2 = ctx.args.optDouble("p2", 0.0)
        val p3 = ctx.args.optDouble("p3", 0.0)
        val p4 = ctx.args.optDouble("p4", 0.0)
        if (listOf(p1, p2, p3, p4).any { !it.isFinite() }) {
            return@to PluginHostBridge.error("invalid filter parameters")
        }
        val created = ctx.vm.engineSync(notify = true, timeoutMs = FILTER_OP_TIMEOUT_MS) {
            if (!ReverieCoreBridge.createAdjustmentLayer(name, type, p1, p2, p3, p4, lut)) return@engineSync -1
            ReverieCoreBridge.currentLayerIndex()
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (created < 0) return@to PluginHostBridge.error("cannot create adjustment layer")
        PluginHostBridge.ok(JSONObject().put("index", created))
    },

    // 读取调整层当前配置 (非调整层返回空串)
    "adjust.get" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val index = ctx.args.optInt("index", -1)
        if (!indexInRange(ctx, index)) return@to PluginHostBridge.error("layer index out of range")
        val json = ctx.vm.engineSync(timeoutMs = FILTER_OP_TIMEOUT_MS) {
            ReverieCoreBridge.getAdjustmentLayerConfig(index)
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (json.isBlank()) return@to PluginHostBridge.error("not an adjustment layer")
        PluginHostBridge.ok(JSONObject().put("config", json))
    },

    // 更新调整层配置 (入撤销栈; orig 传进入编辑前的配置快照, 撤销时完整回退)
    "adjust.set" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        if (ctx.snap.collabActive) return@to PluginHostBridge.error("adjustment layers are not supported in collab")
        val index = ctx.args.optInt("index", -1)
        if (!indexInRange(ctx, index)) return@to PluginHostBridge.error("layer index out of range")
        if (!ctx.propsEditable(index)) return@to ctx.notEditable()
        val type = ctx.args.optInt("type", -1)
        if (type !in 0..PLUGIN_FILTER_ID_MAX) {
            return@to PluginHostBridge.error("type must be 0..$PLUGIN_FILTER_ID_MAX")
        }
        val lutRaw = ctx.args.optString("lut", "")
        val lut = decodeLut(lutRaw, intArrayOf(768, 1024))
        if (lutRaw.isNotBlank() && lut == null) {
            return@to PluginHostBridge.error("lut must be base64 of 768 (curves) or 1024 (gradient map) bytes")
        }
        val p1 = ctx.args.optDouble("p1", 0.0)
        val p2 = ctx.args.optDouble("p2", 0.0)
        val p3 = ctx.args.optDouble("p3", 0.0)
        val p4 = ctx.args.optDouble("p4", 0.0)
        if (listOf(p1, p2, p3, p4).any { !it.isFinite() }) {
            return@to PluginHostBridge.error("invalid filter parameters")
        }
        val orig = ctx.args.optString("orig", "").ifBlank { null }
        val ok = ctx.vm.engineSync(notify = true, timeoutMs = FILTER_OP_TIMEOUT_MS) {
            ReverieCoreBridge.setAdjustmentLayerConfig(index, type, p1, p2, p3, p4, lut, orig)
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!ok) return@to PluginHostBridge.error("cannot update adjustment layer")
        PluginHostBridge.ok(true)
    },
)
