/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostBrushEngine.kt - 当前笔刷引擎实时参数 (brush.engine.*)
 *
 * 方法表在 PluginHostMethods 里汇总; 本文件只负责自己这一域的权限门控/引擎往返/错误信封。
 *
 * 与 brush.presets.* 的分工: presets.* 改的是**用户笔刷库里的预设** (落盘 + 覆盖表), 本域改的是
 * **当前正在用的这一支笔**的实时工具状态 (尺寸 / 不透明度 / 流量 / 次要色), 不落盘、不进撤销栈。
 *
 * 生效路径 (硬性要求: 不得绕过预设覆盖机制):
 *  - 写一律走既有 VM 入口 updateBrushSize / updateBrushOpacity / updateBrushFlow / updateBrushSecondaryColor,
 *    与设置页滑块 / 快捷键完全同一条路 (镜像 brushParams + 按工具记忆 rememberToolParamSnapshot +
 *    BrushApply.applyLive 引擎施加); 本文件**不直接调用**任何 REBUILD 类 JNI setter。
 *  - 涂抹率 / 涂抹长度 / 气笔 的引擎 setter (setBrushSmudgeRate / setBrushSmudgeLength / setBrushAirbrush)
 *    在 BrushApply 里被明确划为"只给回放用"的 REBUILD 类 (不在 EngineFacade 内), 直接裸调会改写
 *    预设 settings 对象却不更新覆盖表与镜像, 下次选笔即被冲掉 —— 因此本域**不暴露**这些写操作,
 *    brush.engine.set 收到这类键一律报错并指向 brush.presets.update。
 *  - setPresetIsEraser 同理不暴露 (引擎侧只是覆盖位, 没有对应镜像写路径)。
 *
 * 落笔门控: 落笔会话 / 侧键临时工具覆盖 / 预设加载在途时一律拒绝 (读也拒绝: 引擎 op 会占住引擎线程,
 * 预设加载中途改参数会被随后的 applyAfterLoad 覆盖成旧值, 造成镜像与引擎不一致)。
 * 写操作的复核与落地在**同一个主线程闭包**里完成, 门控与写入之间不会插进新的落笔。
 *
 * 撤销: 本域用到的 JNI (setBrushSize / setBrushOpacity / setBrushFlow / setBrushSecondaryColor) 只改引擎
 * 镜像变量与 paintop settings, 不产生任何撤销步; 读侧 (currentBrushPreset / currentBrushPaintOpId /
 * brushPressureFraction) 纯读。轮廓查询不直调 JNI, 一律经 VM 的 fetchBrushOutlinePolygons 通道。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.fetchBrushOutlinePolygons
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.updateBrushFlow
import com.reverie.paint.core.updateBrushOpacity
import com.reverie.paint.core.updateBrushSecondaryColor
import com.reverie.paint.core.updateBrushSize
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 引擎往返预算: 本域 op 都是纯内存读写 (无落盘 / 无像素), 3s 足够 */
private const val BRUSH_ENGINE_OP_TIMEOUT_MS = 3_000L

/** 次要色格式: 严格 #RRGGBB (与分发层 brush.setColor 同一口径, 引擎 QColor 解析失败会静默变无效色) */
private val HEX_COLOR = Regex("^#[0-9a-fA-F]{6}$")

/** brush.engine.set 可写字段: 只有走设置页 LIVE 路径的三项 */
private val SETTABLE_KEYS = setOf("size", "opacity", "flow")

private class EngineArgException(message: String) : Exception(message)

/** 已校验的待写字段 (null = 该字段不动) */
private class EngineSetPlan(val size: Double?, val opacity: Double?, val flow: Double?)

/** 引擎侧读回 (用包装类区分"无轮廓"与"同步桥超时") */
private class EnginePart(val presetIndex: Int, val paintOpId: String, val pressureFraction: Float)

/** 落笔 / 预设加载门控: 只能在主线程调用 (activeStrokeToolOverride 与 brushPresetIndex 是 Compose 状态) */
private fun engineGateReason(vm: PaintViewModel): String? = when {
    vm.isStrokeSessionActive -> "stroke in progress"
    vm.activeStrokeToolOverride != null -> "stroke in progress"
    vm.isPresetLoading -> "brush preset is loading"
    vm.brushPresetIndex < 0 -> "no active brush preset"
    else -> null
}

/** 只能在主线程调用: 当前笔的镜像快照 (brushParams 一次状态读, 保持字段间一致) */
private fun mirrorSnapshot(vm: PaintViewModel): JSONObject {
    val p = vm.brushParams
    return JSONObject()
        .put("size", p.size)
        .put("opacity", p.opacity)
        .put("flow", p.flow)
        .put("smudgeRate", p.smudgeRate)
        .put("smudgeLength", p.smudgeLength)
        .put("airbrush", p.airbrush)
        .put("airbrushRate", p.airbrushRate)
        .put("isEraser", vm.isEraserMode || vm.currentToolId == "eraser" || p.eraserMode)
        .put("secondaryColor", vm.brushSecondaryColor)
}

/** 引擎侧只读部分 (引擎线程): 当前预设序号 / paintop id / Size 压感曲线求值 */
private fun readEnginePart(ctx: PluginHostContext, pressure: Float): EnginePart? =
    ctx.vm.engineSync(timeoutMs = BRUSH_ENGINE_OP_TIMEOUT_MS) {
        EnginePart(
            ReverieCoreBridge.currentBrushPreset(),
            ReverieCoreBridge.currentBrushPaintOpId(),
            ReverieCoreBridge.brushPressureFraction(pressure),
        )
    }

/** 完整快照 = 引擎读回 + 主线程镜像; 返回完整信封 */
private fun readSnapshot(ctx: PluginHostContext, pressure: Float): String {
    val engine = readEnginePart(ctx, pressure) ?: return ctx.vm.pluginSyncFailure("engine timeout")
    var mirror: JSONObject? = null
    ctx.guardedMainRead("brush.engine.snapshot") { mirror = mirrorSnapshot(ctx.vm) }?.let { return it }
    val m = mirror ?: return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(
        m.put("presetIndex", engine.presetIndex)
            .put("paintOpId", engine.paintOpId)
            .put("pressureFraction", engine.pressureFraction.toDouble()),
    )
}

/** 只读门控 (主线程一次往返); 返回完整错误信封或 null */
private fun readGate(ctx: PluginHostContext): String? {
    var blocked: String? = null
    ctx.guardedMainRead("brush.engine.gate") { blocked = engineGateReason(ctx.vm) }?.let { return it }
    return blocked?.let { PluginHostBridge.error(it) }
}

/**
 * 写操作: 门控复核与落地在**同一个主线程闭包**里完成 (原子), 异常一律转错误信封。
 * 返回 null = 成功, 非空 = 完整错误信封。
 */
private fun applyEngineWrite(ctx: PluginHostContext, what: String, op: () -> Unit): String? {
    var blocked: String? = null
    ctx.guardedMainRead(what) {
        val reason = engineGateReason(ctx.vm)
        if (reason != null) blocked = reason else op()
    }?.let { return it }
    return blocked?.let { PluginHostBridge.error(it) }
}

/** 可选有限数值: 缺失返回 null; 存在但不是数字 / 非有限一律报错 (不静默丢弃) */
private fun numberArg(args: JSONObject, key: String): Double? {
    if (!args.has(key)) return null
    val raw = args.opt(key)
    if (raw == null || raw === JSONObject.NULL) throw EngineArgException("$key must be a number")
    val v = (raw as? Number)?.toDouble() ?: throw EngineArgException("$key must be a number")
    if (!v.isFinite()) throw EngineArgException("$key must be finite")
    return v
}

/** 0..1 归一量: 越界直接报错 (与分发层 brush.setOpacity / brush.setFlow 同一口径, 不静默夹取) */
private fun unitArg(args: JSONObject, key: String): Double? {
    val v = numberArg(args, key) ?: return null
    if (v < 0.0 || v > 1.0) throw EngineArgException("$key must be in 0..1")
    return v
}

/** 纯校验: 未知键 / 预设级键一律报错, 不静默忽略 */
private fun planEngineSet(args: JSONObject): EngineSetPlan {
    val unknown = args.keys().asSequence().filter { it !in SETTABLE_KEYS }.sorted().toList()
    if (unknown.isNotEmpty()) {
        val names = unknown.joinToString()
        throw EngineArgException(
            "unsupported field(s): $names (writable: size, opacity, flow; " +
                "preset-level params go through brush.presets.update; " +
                "secondaryColor has its own method brush.engine.secondaryColor)",
        )
    }
    val size = numberArg(args, "size")
    if (size != null && size <= 0.0) throw EngineArgException("size must be > 0")
    val opacity = unitArg(args, "opacity")
    val flow = unitArg(args, "flow")
    if (size == null && opacity == null && flow == null) {
        throw EngineArgException("no supported field provided")
    }
    return EngineSetPlan(size, opacity, flow)
}

/** 轮廓 JSON: 多边形点集 (每点 [x, y], 归一化到 [-1, 1]); 无轮廓时 available=false 而不是错误 */
private fun outlineJson(polys: List<FloatArray>?): JSONObject {
    val arr = JSONArray()
    if (polys != null) {
        for (pts in polys) {
            val one = JSONArray()
            for (v in pts) one.put(v.toDouble())
            arr.put(one)
        }
    }
    return JSONObject()
        .put("available", arr.length() > 0)
        .put("polygonCount", arr.length())
        .put("polygons", arr)
}

internal val pluginBrushEngineMethods: Map<String, PluginHostHandler> = mapOf(

    // 当前笔的实时参数快照 (尺寸 / 不透明度 / 流量 / 涂抹率 / 涂抹长度 / 气笔 / 压感比例 / paintop id / 是否橡皮 / 次要色)
    "brush.engine.get" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        readGate(ctx)?.let { return@to it }
        val pressure = try {
            val v = numberArg(ctx.args, "pressure")
            if (v == null) {
                1.0f
            } else if (v < 0.0 || v > 1.0) {
                throw EngineArgException("pressure must be in 0..1")
            } else {
                v.toFloat()
            }
        } catch (e: EngineArgException) {
            return@to PluginHostBridge.error(e.message ?: "invalid arguments")
        }
        readSnapshot(ctx, pressure)
    },

    // 按字段批量设置当前笔参数 (未传的字段不动); 返回设置后的快照
    "brush.engine.set" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.BRUSH_WRITE)) return@to ctx.denied(PluginPermission.BRUSH_WRITE)
        val plan = try {
            planEngineSet(ctx.args)
        } catch (e: EngineArgException) {
            return@to PluginHostBridge.error(e.message ?: "invalid arguments")
        }
        val size = plan.size
        val opacity = plan.opacity
        val flow = plan.flow
        applyEngineWrite(ctx, "brush.engine.set") {
            val vm = ctx.vm
            if (size != null) vm.updateBrushSize(size)
            if (opacity != null) vm.updateBrushOpacity(opacity)
            if (flow != null) vm.updateBrushFlow(flow)
        }?.let { return@to it }
        readSnapshot(ctx, 1.0f)
    },

    // 当前笔刷轮廓 (归一化到 [-1, 1] 的多边形点集)
    "brush.engine.outline" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        readGate(ctx)?.let { return@to it }
        // 轮廓查询只能经 VM 的 BrushOutlineFetch 通道 (与 loadBrushPreset 同一个渲染线程队列);
        // 插件线程直调 JNI 会读到正在被换掉的预设 (v52 平板实测 SIGSEGV)
        val latch = CountDownLatch(1)
        var polys: List<FloatArray>? = null
        ctx.vm.fetchBrushOutlinePolygons { list ->
            polys = list
            latch.countDown()
        }
        if (!latch.await(BRUSH_ENGINE_OP_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            return@to ctx.vm.pluginSyncFailure("engine timeout")
        }
        PluginHostBridge.ok(outlineJson(polys))
    },

    // 设置当前笔的次要色 (走 updateBrushSecondaryColor: 镜像 + prefs + 引擎)
    "brush.engine.secondaryColor" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.BRUSH_WRITE)) return@to ctx.denied(PluginPermission.BRUSH_WRITE)
        val color = (ctx.args.opt("color") as? String)?.trim()
            ?: return@to PluginHostBridge.error("color must be a string")
        if (!HEX_COLOR.matches(color)) return@to PluginHostBridge.error("color must be #RRGGBB")
        applyEngineWrite(ctx, "brush.engine.secondaryColor") {
            ctx.vm.updateBrushSecondaryColor(color)
        }?.let { return@to it }
        var applied: String? = null
        ctx.guardedMainRead("brush.engine.secondaryColor.readback") {
            applied = ctx.vm.brushSecondaryColor
        }?.let { return@to it }
        val value = applied ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        PluginHostBridge.ok(JSONObject().put("secondaryColor", value))
    },
)
