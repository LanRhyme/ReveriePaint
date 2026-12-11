/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostBrush.kt - 笔刷预设 CRUD (brush.presets.*)
 *
 * 只动用户笔刷库: 内置出厂预设一律只读 (改参数 / 改名 / 删除全部拒绝),
 * 复制内置笔刷允许 (产物是用户笔刷)。写入全部复用既有 VM 入口
 * (createNewBrushPreset / duplicateBrushPreset / deleteBrushPreset / renameBrushPreset)
 * 与 brushstore 的 stage + flush, 不自己拼 prefs 键。
 *
 * 线程: 列表 / 收藏 / 分组等 Compose 镜像读走 mainRead; 参数读回与引擎侧 applyLive 走 engineSync;
 * 落盘 (materialize + 活动笔重载) 走主线程的 BrushStoreVm.flush(host = VmFlushHost), 与笔刷工坊提交同路径。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.BrushStoreVm
import com.reverie.paint.core.brushstore.BrushIdentity
import com.reverie.paint.core.brushstore.BrushOverrideStore
import com.reverie.paint.core.brushstore.BrushStoreBootstrap
import com.reverie.paint.core.brushstore.ControlClass
import com.reverie.paint.core.brushstore.ControlId
import com.reverie.paint.core.brushstore.PresetPropertyMap
import com.reverie.paint.core.brushstore.PresetReadback
import com.reverie.paint.core.createNewBrushPreset
import com.reverie.paint.core.deleteBrushPreset
import com.reverie.paint.core.duplicateBrushPreset
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.renameBrushPreset
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

private const val BRUSH_OP_TIMEOUT_MS = 6_000L

/** engineSync 返回 null 既可能是同步桥失败也可能是"没找到", 用盒子区分 */
private class BrushBox<T>(val value: T?)

/** 主线程查到的预设快照 (index 是引擎原生表序号, 不是列表位置) */
private class PresetRef(val index: Int, val name: String, val isBuiltIn: Boolean, val isActive: Boolean)

private class BrushLookup(val ref: PresetRef?, val strokeActive: Boolean)

/** 主线程查预设; 返回 null = 同步桥失败 (超时/令牌过期), [BrushLookup.ref] 为 null = 库里没有这支笔 */
private fun lookupPreset(ctx: PluginHostContext, id: String): BrushLookup? =
    ctx.vm.mainRead {
        val vm = ctx.vm
        val p = vm.brushPresets.firstOrNull { it.id == id }
        BrushLookup(
            ref = p?.let { PresetRef(it.index, it.name, it.isBuiltIn, it.index == vm.brushPresetIndex) },
            strokeActive = vm.activeStrokeToolOverride != null,
        )
    }

/** 写操作前的统一门: 存储只读 / 落笔进行中 (重载预设表会打断在途笔画) */
private fun writeBlocked(ctx: PluginHostContext, lookup: BrushLookup): String? = when {
    BrushStoreBootstrap.readOnly -> PluginHostBridge.error("brush store is read-only")
    lookup.strokeActive -> PluginHostBridge.error("stroke in progress")
    else -> null
}

/** params 必须是对象; 缺省返回 null (调用方按"不改参数"处理) */
private fun paramsArg(ctx: PluginHostContext): JSONObject? {
    if (!ctx.args.has("params")) return null
    return ctx.args.optJSONObject("params")
        ?: throw IllegalArgumentException("params must be an object")
}

/**
 * 把 params 逐项 stage 进覆盖表并落盘。返回 null = 成功, 否则是完整错误信封。
 *
 * - 未知键直接报错 (拼错键名不能静默丢弃)
 * - size / opacity / flow 归按工具记忆, 不是预设数据, 明确拒绝
 * - LIVE 控件 (angle / rotation) 会直接下发引擎当前笔, 只有目标就是活动笔时才允许
 */
private fun applyPresetParams(
    ctx: PluginHostContext,
    id: String,
    params: JSONObject,
    allowLive: Boolean,
): String? {
    val staged = ctx.vm.engineSync(timeoutMs = BRUSH_OP_TIMEOUT_MS) {
        val e = BrushStoreBootstrap.managedEntry(id)
            ?: return@engineSync BrushBox<String?>("preset not found")
        val current = BrushStoreVm.readback(e)?.first
            ?: return@engineSync BrushBox<String?>("cannot read preset")
        for (key in params.keys()) {
            val cid = ControlId.fromKey(key)
                ?: return@engineSync BrushBox<String?>("unknown param: $key")
            val raw = params.opt(key)
            if (raw == null || raw === JSONObject.NULL) {
                return@engineSync BrushBox<String?>("param $key must not be null")
            }
            if (cid in PresetReadback.TOOL_MEMORY) {
                return@engineSync BrushBox<String?>("$key is per-tool memory, not a preset param")
            }
            if (cid.klass == ControlClass.LIVE && !allowLive) {
                return@engineSync BrushBox<String?>("$key applies to the active brush only")
            }
            val expected = runCatching { PresetPropertyMap.spec(cid).get(current) }.getOrNull()
            val value: Any = when (expected) {
                is Boolean -> raw as? Boolean
                    ?: return@engineSync BrushBox<String?>("param $key must be a boolean")
                is Number -> (raw as? Number)?.toDouble()
                    ?: return@engineSync BrushBox<String?>("param $key must be a number")
                is String -> raw as? String
                    ?: return@engineSync BrushBox<String?>("param $key must be a string")
                else -> return@engineSync BrushBox<String?>("param $key is not writable")
            }
            BrushStoreVm.stage(id, cid, value, null)
        }
        BrushBox<String?>(null)
    } ?: return ctx.vm.pluginSyncFailure("engine timeout")
    staged.value?.let { return PluginHostBridge.error(it) }

    // 落盘 + 活动笔重载走主线程 (与 flushBrushStudioChanges 同路径, host 读 Compose 状态)
    val flushed = ctx.vm.mainRead {
        BrushStoreVm.flush(id, BrushStoreVm.VmFlushHost(ctx.vm)) != null
    } ?: return ctx.vm.pluginSyncFailure("main thread timeout")
    if (!flushed) return PluginHostBridge.error("cannot write preset")
    return null
}

internal val pluginBrushMethods: Map<String, PluginHostHandler> = mapOf(

    // 用户可见的笔刷库 (含内置): id / 名称 / 是否内置 / 是否收藏 / 生效分组
    "brush.presets.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        val rows = ctx.vm.mainRead {
            val vm = ctx.vm
            val favorites = vm.favoriteBrushIds
            vm.brushPresets.map { p ->
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("isBuiltIn", p.isBuiltIn)
                    .put("isFavorite", p.id in favorites)
                    .apply { if (p.group.isNotBlank()) put("group", p.group) }
            }
        } ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        val out = JSONArray()
        rows.forEach { out.put(it) }
        PluginHostBridge.ok(JSONObject().put("presets", out).put("count", out.length()))
    },

    // 单支笔刷的可序列化参数: params 的键就是 overrides.json 的稳定控件键 (ControlId.key)
    "brush.presets.get" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        val id = ctx.args.optString("id", "")
        if (id.isBlank()) return@to PluginHostBridge.error("id required")
        val box = ctx.vm.engineSync(timeoutMs = BRUSH_OP_TIMEOUT_MS) {
            val e = BrushStoreBootstrap.managedEntry(id) ?: return@engineSync BrushBox<JSONObject?>(null)
            val params = BrushStoreVm.readback(e)?.first ?: return@engineSync BrushBox<JSONObject?>(null)
            val values = JSONObject()
            for (cid in ControlId.entries) {
                val v = runCatching { PresetPropertyMap.spec(cid).get(params) }.getOrNull() ?: continue
                when (v) {
                    is Number -> values.put(cid.key, v.toDouble())
                    is Boolean -> values.put(cid.key, v)
                    is String -> values.put(cid.key, v)
                    else -> values.put(cid.key, v.toString())
                }
            }
            BrushBox<JSONObject?>(
                JSONObject()
                    .put("id", e.id)
                    .put("name", e.name)
                    .put("ext", e.ext)
                    .put("isBuiltIn", e.kind == BrushIdentity.Kind.BUILTIN)
                    .put("hasOverrides", !BrushOverrideStore.get(e.id).isEmpty())
                    .put("params", values),
            )
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        val json = box.value ?: return@to PluginHostBridge.error("preset not found")
        PluginHostBridge.ok(json)
    },

    // 从基底预设派生一支新的用户笔刷; fromId 缺省时用默认内置基底
    "brush.presets.create" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.BRUSH_WRITE)) return@to ctx.denied(PluginPermission.BRUSH_WRITE)
        val name = ctx.args.optString("name", "").trim()
        if (name.isBlank()) return@to PluginHostBridge.error("name required")
        val params = try {
            paramsArg(ctx)
        } catch (e: IllegalArgumentException) {
            return@to PluginHostBridge.error(e.message ?: "invalid params")
        }
        val fromId = ctx.args.optString("fromId", "").ifBlank { null }
        val group = ctx.args.optString("group", "").ifBlank { "自定义" }
        val gate = ctx.vm.mainRead {
            val vm = ctx.vm
            BrushLookup(
                ref = fromId?.let { wanted -> vm.brushPresets.firstOrNull { it.id == wanted } }
                    ?.let { PresetRef(it.index, it.name, it.isBuiltIn, it.index == vm.brushPresetIndex) },
                strokeActive = vm.activeStrokeToolOverride != null,
            )
        } ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        writeBlocked(ctx, gate)?.let { return@to it }
        if (fromId != null && gate.ref == null) return@to PluginHostBridge.error("fromId not found")
        val before = BrushIdentity.all().mapTo(HashSet()) { it.id }
        val created = ctx.vm.mainRead {
            ctx.vm.createNewBrushPreset(
                name = name,
                group = group,
                basePresetIndex = gate.ref?.index ?: -1,
                reload = true,
            )
        } ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        if (!created) return@to PluginHostBridge.error("cannot create preset")
        val newId = BrushIdentity.all().firstOrNull { it.id !in before }?.id
            ?: return@to PluginHostBridge.error("preset created but id not resolved")
        if (params != null && params.length() > 0) {
            // 新笔刷默认不是活动笔: LIVE 控件会污染引擎当前笔, 一律拒绝
            applyPresetParams(ctx, newId, params, allowLive = false)?.let { return@to it }
        }
        PluginHostBridge.ok(JSONObject().put("id", newId))
    },

    // 改用户笔刷的名字与/或参数; 内置出厂预设只读
    "brush.presets.update" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.BRUSH_WRITE)) return@to ctx.denied(PluginPermission.BRUSH_WRITE)
        val id = ctx.args.optString("id", "")
        if (id.isBlank()) return@to PluginHostBridge.error("id required")
        val params = try {
            paramsArg(ctx)
        } catch (e: IllegalArgumentException) {
            return@to PluginHostBridge.error(e.message ?: "invalid params")
        }
        val hasName = ctx.args.has("name")
        if (!hasName && params == null) return@to PluginHostBridge.error("name or params required")
        val lookup = lookupPreset(ctx, id) ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        val ref = lookup.ref ?: return@to PluginHostBridge.error("preset not found")
        if (ref.isBuiltIn) return@to PluginHostBridge.error("built-in presets are read-only")
        writeBlocked(ctx, lookup)?.let { return@to it }
        if (hasName) {
            val newName = ctx.args.optString("name", "").trim()
            if (newName.isBlank()) return@to PluginHostBridge.error("name must not be blank")
            val renamed = ctx.vm.mainRead { ctx.vm.renameBrushPreset(ref.index, newName) }
                ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
            if (!renamed) return@to PluginHostBridge.error("cannot rename preset")
        }
        if (params != null && params.length() > 0) {
            // 改名后 id 不变; LIVE 控件只在目标就是活动笔时放行
            applyPresetParams(ctx, id, params, allowLive = ref.isActive)?.let { return@to it }
        }
        PluginHostBridge.ok(true)
    },

    // 删除用户笔刷 (磁盘文件 + identity + 快照 + 覆盖 + 缩略图 + 偏好, 异步完成后自动重载)
    "brush.presets.delete" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.BRUSH_WRITE)) return@to ctx.denied(PluginPermission.BRUSH_WRITE)
        val id = ctx.args.optString("id", "")
        if (id.isBlank()) return@to PluginHostBridge.error("id required")
        val lookup = lookupPreset(ctx, id) ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        val ref = lookup.ref ?: return@to PluginHostBridge.error("preset not found")
        if (ref.isBuiltIn) return@to PluginHostBridge.error("built-in presets cannot be deleted")
        writeBlocked(ctx, lookup)?.let { return@to it }
        val deleted = ctx.vm.mainRead { ctx.vm.deleteBrushPreset(ref.index) }
            ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        if (!deleted) return@to PluginHostBridge.error("cannot delete preset")
        PluginHostBridge.ok(true)
    },

    // 复制一支笔刷 (内置笔刷也允许复制, 产物是用户笔刷)
    "brush.presets.duplicate" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.BRUSH_WRITE)) return@to ctx.denied(PluginPermission.BRUSH_WRITE)
        val id = ctx.args.optString("id", "")
        if (id.isBlank()) return@to PluginHostBridge.error("id required")
        val lookup = lookupPreset(ctx, id) ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        val ref = lookup.ref ?: return@to PluginHostBridge.error("preset not found")
        writeBlocked(ctx, lookup)?.let { return@to it }
        val newName = ctx.args.optString("name", "").trim().ifBlank { null }
        val before = BrushIdentity.all().mapTo(HashSet()) { it.id }
        val copied = ctx.vm.mainRead { ctx.vm.duplicateBrushPreset(ref.index, newName) }
            ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        if (!copied) return@to PluginHostBridge.error("cannot duplicate preset")
        val newId = BrushIdentity.all().firstOrNull { it.id !in before }?.id
            ?: return@to PluginHostBridge.error("preset duplicated but id not resolved")
        PluginHostBridge.ok(JSONObject().put("id", newId))
    },
)
