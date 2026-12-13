/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostBrush.kt - 笔刷预设 CRUD (brush.presets.*)
 *
 * 只动用户笔刷库: 内置出厂预设一律只读 (改参数 / 改名 / 删除全部拒绝),
 * 复制内置笔刷允许 (产物是用户笔刷)。写入全部复用既有 VM 入口
 * (createNewBrushPreset / duplicateBrushPreset / deleteBrushPreset / renameBrushPreset)
 * 与 brushstore 的 stage + flush, 不自己拼 prefs 键。
 *
 * 线程: 列表 / 收藏 / 分组等 Compose 镜像读走主线程护栏 (guardedMainRead);
 * 参数读回与引擎侧 applyLive 走 engineSync (读回前先过落笔门控, 见 strokeBlocked);
 * 落盘 (materialize + 活动笔重载) 走主线程的 BrushStoreVm.flush(host = VmFlushHost),
 * 与笔刷工坊提交同路径。
 *
 * 一致性约定 (AGENTS §5「失败时保持 UI 状态一致, 不允许半更新」):
 *  - params 先**纯校验**收集成有序列表, 全部通过后才统一 stage (旧实现边校验边 stage, 任一 key 失败
 *    时已 stage 的控件已经落盘/下发引擎, 且 JSONObject.keys() 顺序不定导致不可复现);
 *  - update 先校验 params 再改名 (旧实现先改名再校验, params 失败时插件收到错误但名字已经改了);
 *  - delete 的真正删除在 IO 协程里, 本方法只能返回 pending (不谎报"已删除")。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.BrushGroupIds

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
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.renameBrushPreset
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

private const val BRUSH_OP_TIMEOUT_MS = 6_000L

/** 主线程查到的预设快照 (index 是引擎原生表序号, 不是列表位置) */
private class PresetRef(val index: Int, val name: String, val isBuiltIn: Boolean, val isActive: Boolean)

private class BrushLookup(val ref: PresetRef?, val strokeActive: Boolean)

/** 主线程查询结果: [error] 非空 = 完整错误信封; [lookup] 为 null = 同步桥失败 */
private class PresetLookupResult(val lookup: BrushLookup?, val error: String?)

/** 主线程查预设 (闭包异常转错误信封, 不让异常逃出 mainHandler.post) */
private fun lookupPreset(ctx: PluginHostContext, id: String): PresetLookupResult {
    var out: BrushLookup? = null
    val err = ctx.guardedMainRead("brush.presets.lookup") {
        val vm = ctx.vm
        val p = vm.brushPresets.firstOrNull { it.id == id }
        out = BrushLookup(
            ref = p?.let { PresetRef(it.index, it.name, it.isBuiltIn, it.index == vm.brushPresetIndex) },
            strokeActive = vm.activeStrokeToolOverride != null,
        )
    }
    return PresetLookupResult(out, err)
}

/** 写操作前的统一门: 存储只读 / 落笔进行中 (重载预设表会打断在途笔画) */
private fun writeBlocked(lookup: BrushLookup): String? = when {
    BrushStoreBootstrap.readOnly -> PluginHostBridge.error("brush store is read-only")
    lookup.strokeActive -> PluginHostBridge.error("stroke in progress")
    else -> null
}

/**
 * 落笔门控 (只读路径用): readback 会在**引擎线程** materialize + 读盘 + 解析 XML,
 * 落笔中跑它会把引擎线程占死 (笔画成段)。进入 engineSync 之前先在主线程读现成的落笔信号:
 *  - [PaintViewModel.isStrokeSessionActive]: 画布笔画会话真源 (CanvasTouchView.strokeStarted 驱动;
 *    它是 @Volatile 普通字段, 但同一次主线程往返里一并读, 不给工作线程加额外时序假设)
 *  - [PaintViewModel.activeStrokeToolOverride]: 侧键 / 物理橡皮擦的临时工具覆盖 (Compose 快照状态,
 *    只能在主线程读)
 *
 * 返回 null = 放行; 非空 = 完整错误信封 (落笔中 / 主线程同步桥失败)。
 */
private fun strokeBlocked(ctx: PluginHostContext): String? {
    var active = false
    ctx.guardedMainRead("brush.presets.strokeGate") {
        val vm = ctx.vm
        active = vm.isStrokeSessionActive || vm.activeStrokeToolOverride != null
    }?.let { return it }
    return if (active) PluginHostBridge.error("stroke in progress") else null
}

/** params 必须是对象; 缺省返回 null (调用方按"不改参数"处理) */
private fun paramsArg(ctx: PluginHostContext): JSONObject? {
    if (!ctx.args.has("params")) return null
    return ctx.args.optJSONObject("params")
        ?: throw IllegalArgumentException("params must be an object")
}

/**
 * params 的纯校验结果: 全部通过时 [values] 是**有序**待写列表, 任一失败时 [error] 是完整错误信封。
 *
 * 校验规则:
 * - 未知键直接报错 (拼错键名不能静默丢弃)
 * - size / opacity / flow 归按工具记忆, 不是预设数据, 明确拒绝
 * - LIVE 控件 (angle / rotation) 会直接下发引擎当前笔, 只有目标就是活动笔时才允许
 * - 键按字典序排序后逐项校验: JSONObject.keys() 顺序不定, 排序后同参同错、行为可复现
 */
private class ParamPlan(val values: List<Pair<ControlId, Any>>, val error: String?)

/** 只校验不写入; 返回 null = 同步桥失败 */
private fun planPresetParams(
    ctx: PluginHostContext,
    id: String,
    params: JSONObject,
    allowLive: Boolean,
): ParamPlan? {
    val planned = ctx.vm.engineSync(timeoutMs = BRUSH_OP_TIMEOUT_MS) {
        val e = BrushStoreBootstrap.managedEntry(id)
            ?: return@engineSync ParamPlan(emptyList(), "preset not found")
        val current = BrushStoreVm.readback(e)?.first
            ?: return@engineSync ParamPlan(emptyList(), "cannot read preset")
        val values = ArrayList<Pair<ControlId, Any>>(params.length())
        for (key in params.keys().asSequence().sorted()) {
            val cid = ControlId.fromKey(key)
                ?: return@engineSync ParamPlan(emptyList(), "unknown param: $key")
            val raw = params.opt(key)
            if (raw == null || raw === JSONObject.NULL) {
                return@engineSync ParamPlan(emptyList(), "param $key must not be null")
            }
            if (cid in PresetReadback.TOOL_MEMORY) {
                return@engineSync ParamPlan(emptyList(), "$key is per-tool memory, not a preset param")
            }
            if (cid.klass == ControlClass.LIVE && !allowLive) {
                return@engineSync ParamPlan(emptyList(), "$key applies to the active brush only")
            }
            val expected = runCatching { PresetPropertyMap.spec(cid).get(current) }.getOrNull()
            val value: Any = when (expected) {
                is Boolean -> raw as? Boolean
                    ?: return@engineSync ParamPlan(emptyList(), "param $key must be a boolean")
                is Number -> (raw as? Number)?.toDouble()
                    ?: return@engineSync ParamPlan(emptyList(), "param $key must be a number")
                is String -> raw as? String
                    ?: return@engineSync ParamPlan(emptyList(), "param $key must be a string")
                else -> return@engineSync ParamPlan(emptyList(), "param $key is not writable")
            }
            values.add(cid to value)
        }
        ParamPlan(values, null)
    }
    return planned
}

/**
 * 把**已校验**的控件值统一 stage 进覆盖表并落盘。返回 null = 成功, 否则是完整错误信封。
 *
 * stage 必须在引擎线程 (LIVE 控件会直接 BrushApply.applyLive 到引擎当前笔); 落盘 + 活动笔重载走主线程
 * (与 flushBrushStudioChanges 同路径, host 读 Compose 状态)。
 */
private fun commitPresetParams(
    ctx: PluginHostContext,
    id: String,
    values: List<Pair<ControlId, Any>>,
): String? {
    if (values.isEmpty()) return null
    ctx.vm.engineSync(timeoutMs = BRUSH_OP_TIMEOUT_MS) {
        for ((cid, value) in values) BrushStoreVm.stage(id, cid, value, null)
        true
    } ?: return ctx.vm.pluginSyncFailure("engine timeout")

    var flushed = false
    ctx.guardedMainRead("brush.presets.flush") {
        flushed = BrushStoreVm.flush(id, BrushStoreVm.VmFlushHost(ctx.vm)) != null
    }?.let { return it }
    if (!flushed) return PluginHostBridge.error("cannot write preset")
    return null
}

/** 校验 + 写入 (create 路径用: 新笔刷默认不是活动笔, LIVE 控件一律拒绝) */
private fun applyPresetParams(
    ctx: PluginHostContext,
    id: String,
    params: JSONObject,
    allowLive: Boolean,
): String? {
    val plan = planPresetParams(ctx, id, params, allowLive) ?: return ctx.vm.pluginSyncFailure("engine timeout")
    plan.error?.let { return PluginHostBridge.error(it) }
    return commitPresetParams(ctx, id, plan.values)
}

internal val pluginBrushMethods: Map<String, PluginHostHandler> = mapOf(

    // 用户可见的笔刷库 (含内置): id / 名称 / 是否内置 / 是否收藏 / 生效分组
    "brush.presets.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        var rows: List<JSONObject>? = null
        ctx.guardedMainRead("brush.presets.list") {
            val vm = ctx.vm
            val favorites = vm.favoriteBrushIds
            rows = vm.brushPresets.map { p ->
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("isBuiltIn", p.isBuiltIn)
                    .put("isFavorite", p.id in favorites)
                    .apply { if (p.group.isNotBlank()) put("group", p.group) }
            }
        }?.let { return@to it }
        val list = rows ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        val out = JSONArray()
        list.forEach { out.put(it) }
        PluginHostBridge.ok(JSONObject().put("presets", out).put("count", out.length()))
    },

    // 单支笔刷的可序列化参数: params 的键就是 overrides.json 的稳定控件键 (ControlId.key)
    "brush.presets.get" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        val id = ctx.args.optString("id", "")
        if (id.isBlank()) return@to PluginHostBridge.error("id required")
        // readback 在引擎线程 materialize + 读盘 + 解析 XML: 落笔中直接拒绝, 不占死引擎线程
        strokeBlocked(ctx)?.let { return@to it }
        var missing = false
        val json = ctx.vm.engineSync(timeoutMs = BRUSH_OP_TIMEOUT_MS) {
            val e = BrushStoreBootstrap.managedEntry(id)
            if (e == null) {
                missing = true
                return@engineSync null
            }
            val params = BrushStoreVm.readback(e)?.first
            if (params == null) {
                missing = true
                return@engineSync null
            }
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
            JSONObject()
                .put("id", e.id)
                .put("name", e.name)
                .put("ext", e.ext)
                .put("isBuiltIn", e.kind == BrushIdentity.Kind.BUILTIN)
                .put("hasOverrides", !BrushOverrideStore.get(e.id).isEmpty())
                .put("params", values)
        } ?: return@to if (missing) {
            PluginHostBridge.error("preset not found")
        } else {
            ctx.vm.pluginSyncFailure("engine timeout")
        }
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
        val group = ctx.args.optString("group", "").ifBlank { BrushGroupIds.CUSTOM }
        var gate: BrushLookup? = null
        ctx.guardedMainRead("brush.presets.create.gate") {
            val vm = ctx.vm
            gate = BrushLookup(
                ref = fromId?.let { wanted -> vm.brushPresets.firstOrNull { it.id == wanted } }
                    ?.let { PresetRef(it.index, it.name, it.isBuiltIn, it.index == vm.brushPresetIndex) },
                strokeActive = vm.activeStrokeToolOverride != null,
            )
        }?.let { return@to it }
        val lookup = gate ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        writeBlocked(lookup)?.let { return@to it }
        if (fromId != null && lookup.ref == null) return@to PluginHostBridge.error("fromId not found")
        val before = BrushIdentity.all().mapTo(HashSet()) { it.id }
        var created = false
        ctx.guardedMainRead("brush.presets.create") {
            // select = false: 插件只想建一支笔, 不得把新笔设成活动笔并写进工具槽 (含橡皮槽)
            created = ctx.vm.createNewBrushPreset(
                name = name,
                group = group,
                basePresetIndex = lookup.ref?.index ?: -1,
                reload = true,
                select = false,
            )
        }?.let { return@to it }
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
        val found = lookupPreset(ctx, id)
        found.error?.let { return@to it }
        val lookup = found.lookup ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        val ref = lookup.ref ?: return@to PluginHostBridge.error("preset not found")
        if (ref.isBuiltIn) return@to PluginHostBridge.error("built-in presets are read-only")
        writeBlocked(lookup)?.let { return@to it }
        // params 必须**先**整体校验通过才允许改名: 旧实现先改名 (已落盘 + reload) 再校验, params 失败时
        // 插件拿到错误但名字已经改了 (半更新)
        val plan = if (params != null && params.length() > 0) {
            planPresetParams(ctx, id, params, allowLive = ref.isActive)
                ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        } else {
            null
        }
        plan?.error?.let { return@to PluginHostBridge.error(it) }
        if (hasName) {
            val newName = ctx.args.optString("name", "").trim()
            if (newName.isBlank()) return@to PluginHostBridge.error("name must not be blank")
            var renamed = false
            ctx.guardedMainRead("brush.presets.rename") {
                // select = false: 插件只是改个名字, 不得把被改名的笔设成活动笔并写进工具槽
                renamed = ctx.vm.renameBrushPreset(ref.index, newName, select = false)
            }?.let { return@to it }
            if (!renamed) return@to PluginHostBridge.error("cannot rename preset")
        }
        if (plan != null) {
            // 改名后 id 不变; LIVE 控件只在目标就是活动笔时放行 (校验阶段已按 ref.isActive 判定)
            commitPresetParams(ctx, id, plan.values)?.let { return@to it }
        }
        PluginHostBridge.ok(true)
    },

    // 删除用户笔刷 (磁盘文件 + identity + 快照 + 覆盖 + 缩略图 + 偏好)
    "brush.presets.delete" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.BRUSH_WRITE)) return@to ctx.denied(PluginPermission.BRUSH_WRITE)
        val id = ctx.args.optString("id", "")
        if (id.isBlank()) return@to PluginHostBridge.error("id required")
        val found = lookupPreset(ctx, id)
        found.error?.let { return@to it }
        val lookup = found.lookup ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        val ref = lookup.ref ?: return@to PluginHostBridge.error("preset not found")
        if (ref.isBuiltIn) return@to PluginHostBridge.error("built-in presets cannot be deleted")
        writeBlocked(lookup)?.let { return@to it }
        var accepted = false
        ctx.guardedMainRead("brush.presets.delete") {
            accepted = ctx.vm.deleteBrushPreset(ref.index)
        }?.let { return@to it }
        if (!accepted) return@to PluginHostBridge.error("cannot delete preset")
        // deleteBrushPreset 只是把 purge 排进 viewModelScope 的 IO 协程就返回 true, 真正删除失败会被静默吞掉:
        // 这里如实返回 pending, 不谎报"已删除" (插件可稍后用 brush.presets.list / get 复核)
        PluginHostBridge.ok(JSONObject().put("id", id).put("pending", true))
    },

    // 复制一支笔刷 (内置笔刷也允许复制, 产物是用户笔刷)
    "brush.presets.duplicate" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.BRUSH_WRITE)) return@to ctx.denied(PluginPermission.BRUSH_WRITE)
        val id = ctx.args.optString("id", "")
        if (id.isBlank()) return@to PluginHostBridge.error("id required")
        val found = lookupPreset(ctx, id)
        found.error?.let { return@to it }
        val lookup = found.lookup ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        val ref = lookup.ref ?: return@to PluginHostBridge.error("preset not found")
        writeBlocked(lookup)?.let { return@to it }
        val newName = ctx.args.optString("name", "").trim().ifBlank { null }
        val before = BrushIdentity.all().mapTo(HashSet()) { it.id }
        var copied = false
        ctx.guardedMainRead("brush.presets.duplicate") {
            // select = false: 复制出的笔不得切走用户当前正在用的笔
            copied = ctx.vm.duplicateBrushPreset(ref.index, newName, select = false)
        }?.let { return@to it }
        if (!copied) return@to PluginHostBridge.error("cannot duplicate preset")
        val newId = BrushIdentity.all().firstOrNull { it.id !in before }?.id
            ?: return@to PluginHostBridge.error("preset duplicated but id not resolved")
        PluginHostBridge.ok(JSONObject().put("id", newId))
    },
)
