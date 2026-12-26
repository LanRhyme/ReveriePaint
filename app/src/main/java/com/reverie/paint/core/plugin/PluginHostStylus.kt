/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostStylus.kt - 手写笔与压感设置 (stylus.*)
 *
 * 方法表在 PluginHostMethods 里汇总; 本文件只负责自己这一域的权限门控/参数校验/主线程往返/错误信封。
 *
 * 线程模型: handler 跑在插件 JS 工作线程 / WebView 宿主线程。手写笔设置全部是 Compose 快照状态 +
 * prefs, 一律经 ctx.vm.mainRead { } 回主线程读写 (不得在工作线程直读快照状态); 写入走既有
 * update* 入口, 与设置页完全同一条生效路径 (含 stylusDriver?.syncSettings() / 音效引擎同步)。
 *
 * 边界:
 * - 不自拼 prefs 键: 只调 PaintViewModel 既有 update* 访问器 (AGENTS.md §6 偏好读写统一走 prefs 访问器)
 * - 不暴露笔型声明 (oppoPencilModelMode 等) 与驱动总开关 (genericStylusEnabled / tabletAdapterEnabled):
 *   改笔型会让驱动按错误硬件能力走厂商 SDK 分支 (例如声明 PRO 即可打开笔身内置震动)
 * - 不暴露笔尖落点校准写入: 属于需要用户实测的物理校准, 插件无法验证, 写错会静默让墨迹与笔尖错位
 * - 不做硬件探测 (InputDevice / 厂商 SDK 查询): 只读 VM 镜像里的已缓存状态
 */
package com.reverie.paint.core.plugin

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.stylus.StylusAudioType
import com.reverie.paint.core.updateBrushCursorMode
import com.reverie.paint.core.updateCursorOutlineReflectsActualSize
import com.reverie.paint.core.updateCursorStyleMode
import com.reverie.paint.core.updateCustomPressureCurve
import com.reverie.paint.core.updateEraserCursorMode
import com.reverie.paint.core.updatePenModeSingleFingerPan
import com.reverie.paint.core.updatePenOnlyMode
import com.reverie.paint.core.updatePressureCurvePreset
import com.reverie.paint.core.updateSpeedPressureFingerOnly
import com.reverie.paint.core.updateSpeedPressureInfluence
import com.reverie.paint.core.updateSpeedSimulatedPressureEnabled
import com.reverie.paint.core.updateStylusAudioEnabled
import com.reverie.paint.core.updateStylusAudioType
import com.reverie.paint.core.updateStylusAudioVolume
import com.reverie.paint.core.updateStylusHapticsEnabled
import com.reverie.paint.core.updateStylusHapticsIntensity
import com.reverie.paint.core.updateStylusPredictionMaster
import com.reverie.paint.core.updateStylusStrokePredictionEnabled
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** 曲线控制点数量上下限 (与设置页曲线编辑器一致: 上限 6 个, 首尾钉在 x=0 / x=1) */
private const val CURVE_MIN_POINTS = 2
private const val CURVE_MAX_POINTS = 6

/** 相邻控制点最小 x 间距 (编辑器拖拽时的同一约束) */
private const val CURVE_MIN_GAP = 0.02

/** 首尾端点容差 */
private const val CURVE_ENDPOINT_EPS = 1e-4

/** 参数类型/取值不合法: 由各 handler 捕获后转错误信封, 不吞掉真实异常 */
internal class StylusArgException(message: String) : Exception(message)

/** 可选布尔: 缺失返回 null; 存在但不是 JSON 布尔 (含 null/数字/字符串) 报错 */
private fun JSONObject.optBoolStrict(key: String): Boolean? {
    if (!has(key)) return null
    return opt(key) as? Boolean ?: throw StylusArgException("$key must be boolean")
}

/** 可选有限数值: 缺失返回 null; 存在但不是数字或非有限值报错 */
private fun JSONObject.optNumberStrict(key: String): Double? {
    if (!has(key)) return null
    val v = opt(key) as? Number ?: throw StylusArgException("$key must be number")
    val d = v.toDouble()
    if (!d.isFinite()) throw StylusArgException("$key must be finite")
    return d
}

/** 至少要有一个可写字段, 避免空调用静默返回 ok */
private fun requireAny(vararg values: Any?) {
    if (values.all { it == null }) throw StylusArgException("no supported field provided")
}

/** 离散取值校验 (枚举/模式类不做夹取: 夹取会静默落到另一个语义上, 直接报错更安全) */
private fun requireInRange(key: String, value: Int, min: Int, max: Int): Int {
    if (value !in min..max) throw StylusArgException("$key must be $min..$max")
    return value
}

/** 可选整数 (离散字段): 缺失返回 null; 非整数或越界报错 */
private fun JSONObject.optIntStrict(key: String, min: Int, max: Int): Int? {
    val d = optNumberStrict(key) ?: return null
    if (d != d.toInt().toDouble()) throw StylusArgException("$key must be an integer")
    return requireInRange(key, d.toInt(), min, max)
}

/** 写操作统一门控: 权限 → 参数校验 → 主线程落地 → 事件通知 */
internal inline fun withStylusWrite(ctx: PluginHostContext, block: () -> String): String {
    if (!ctx.requirePerm(PluginPermission.STYLUS_WRITE)) return ctx.denied(PluginPermission.STYLUS_WRITE)
    return try {
        block()
    } catch (e: StylusArgException) {
        PluginHostBridge.error(e.message ?: "invalid arguments")
    }
}

/**
 * 在主线程落地一组写入 (同一调用内的多个字段必须原子生效), 成功返回 null, 失败返回错误信封。
 * 事件只带静态标签, 不带任何用户数据。
 *
 * 主线程闭包内的异常一律吞掉转错误信封: 驱动 syncSettings / 适配器注册抛异常若逃出 mainHandler.post
 * 会直接崩主线程。多个字段时可能只落地了一部分, 调用方按失败处理并可再调 settings.get 复核。
 */
internal fun PluginHostContext.applyStylusWrite(what: String, op: () -> Unit): String? {
    var failure: String? = null
    val done = vm.mainRead {
        try {
            op()
            PluginEvents.post("stylus.changed", what)
        } catch (e: Throwable) {
            PluginDiagnostics.log("stylus.writeFailed", "what" to what, "msg" to e.message)
            failure = e.message ?: e.javaClass.simpleName
        }
        true
    } ?: return vm.pluginSyncFailure("main thread timeout")
    if (!done) return vm.pluginSyncFailure("main thread timeout")
    return failure?.let { PluginHostBridge.error("stylus write failed: $it") }
}

internal val pluginStylusMethods: Map<String, PluginHostHandler> = mapOf(
    "stylus.settings.get" to ::stylusSettingsGet,
    "stylus.setPressureCurve" to ::stylusSetPressureCurve,
    "stylus.setSpeedPressure" to ::stylusSetSpeedPressure,
    "stylus.setPrediction" to ::stylusSetPrediction,
    "stylus.setFeedback" to ::stylusSetFeedback,
    "stylus.setCursor" to ::stylusSetCursor,
    "stylus.setPenMode" to ::stylusSetPenMode,
    "stylus.setButton" to ::stylusSetButton,
)

// ---------------------------------------------------------------- 只读快照

/**
 * stylus.settings.get — 当前手写笔相关设置快照 (只读)。
 *
 * 参数: 无
 * 返回: {pressure, speedPressure, prediction, penMode, cursor, feedback, tipOffset, brands, tablet,
 *        actions[], slideActions[], sensitivities[], audioTypes[]} (后四项是可写入取值白名单)
 * 权限: document_meta
 */
private fun stylusSettingsGet(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return ctx.denied(PluginPermission.DOCUMENT_META)
    val payload = ctx.vm.mainRead { buildStylusSettingsSnapshot(ctx.vm) }
        ?: return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(payload)
}

/** 只能在主线程调用 */
private fun buildStylusSettingsSnapshot(vm: PaintViewModel): JSONObject {
    val points = JSONArray()
    for (pt in vm.pressureControlPoints) {
        points.put(JSONArray().put(pt.x.toDouble()).put(pt.y.toDouble()))
    }
    return JSONObject()
        .put(
            "pressure",
            JSONObject()
                .put("preset", vm.pressureCurvePreset)
                .put("points", points),
        )
        .put(
            "speedPressure",
            JSONObject()
                .put("enabled", vm.speedSimulatedPressureEnabled)
                .put("influence", vm.speedPressureInfluence.toDouble())
                .put("fingerOnly", vm.speedPressureFingerOnly),
        )
        .put(
            "prediction",
            JSONObject()
                .put("frontBuffer", vm.frontBufferPredictionEnabled)
                .put("oem", vm.stylusStrokePredictionEnabled),
        )
        .put(
            "penMode",
            JSONObject()
                .put("penOnly", vm.penOnlyMode)
                .put("singleFingerPan", vm.penModeSingleFingerPanEnabled),
        )
        .put(
            "cursor",
            JSONObject()
                .put("brushMode", vm.brushCursorMode)
                .put("eraserMode", vm.eraserCursorMode)
                .put("style", vm.cursorStyleMode)
                .put("outlineActualSize", vm.cursorOutlineReflectsActualSize),
        )
        .put(
            "feedback",
            JSONObject()
                .put("haptics", vm.stylusHapticsEnabled)
                .put("hapticsIntensity", vm.stylusHapticsIntensity.toDouble())
                .put("audio", vm.stylusAudioEnabled)
                .put("audioVolume", vm.stylusAudioVolume.toDouble())
                .put("audioType", vm.stylusAudioType.ordinal)
                .put("audioTypeName", vm.stylusAudioType.name),
        )
        // 存储值是设备自然方向下的修正量 (px), 与屏幕朝向无关
        .put(
            "tipOffset",
            JSONObject()
                .put("x", vm.stylusTipOffsetX)
                .put("y", vm.stylusTipOffsetY),
        )
        .put(
            "brands",
            JSONObject()
                .put(
                    "generic",
                    JSONObject()
                        .put("enabled", vm.genericStylusEnabled)
                        .put("primary", vm.genericPrimaryButtonAction)
                        .put("secondary", vm.genericSecondaryButtonAction)
                        .put("tertiary", vm.genericTertiaryButtonAction)
                        .put("doubleTap", vm.genericDoubleTapAction)
                        .put("longPress", vm.genericLongPressAction)
                        .put("sideButtonErase", vm.genericSideButtonErase)
                        .put("haptics", vm.genericHapticsEnabled),
                )
                .put(
                    "oppo",
                    JSONObject()
                        .put("modelMode", vm.oppoPencilModelMode)
                        .put("doubleTap", vm.oppoDoubleTapAction)
                        .put("slide", vm.oppoSlideAction)
                        .put("slideSensitivity", vm.oppoSlideSensitivity)
                        .put("inPenHaptics", vm.oppoInPenHapticsEnabled),
                )
                .put(
                    "huawei",
                    JSONObject()
                        .put("modelMode", vm.huaweiPencilModelMode)
                        .put("doubleTap", vm.huaweiDoubleTapAction)
                        .put("squeeze", vm.huaweiSqueezeAction)
                        .put("singleClick", vm.huaweiSingleClickAction)
                        .put("longPress", vm.huaweiLongPressAction)
                        .put("sideButtonErase", vm.huaweiSideButtonErase)
                        .put("haptics", vm.huaweiHapticsEnabled),
                )
                .put(
                    "honor",
                    JSONObject()
                        .put("modelMode", vm.honorPencilModelMode)
                        .put("doubleTap", vm.honorDoubleTapAction)
                        .put("singleClick", vm.honorSingleClickAction)
                        .put("sideButtonErase", vm.honorSideButtonErase)
                        .put("haptics", vm.honorHapticsEnabled),
                )
                .put(
                    "samsung",
                    JSONObject()
                        .put("singleClick", vm.samsungSingleClickAction)
                        .put("doubleClick", vm.samsungDoubleClickAction)
                        .put("longPress", vm.samsungLongPressAction)
                        .put("sideButtonErase", vm.samsungSideButtonErase),
                )
                .put(
                    "xiaomi",
                    JSONObject()
                        .put("modelMode", vm.xiaomiPencilModelMode)
                        .put("primary", vm.xiaomiPrimaryButtonAction)
                        .put("secondary", vm.xiaomiSecondaryButtonAction)
                        .put("focus", vm.xiaomiFocusButtonAction)
                        .put("doubleTap", vm.xiaomiDoubleTapAction)
                        .put("squeeze", vm.xiaomiSqueezeAction)
                        .put("slide", vm.xiaomiSlideAction)
                        .put("slideSensitivity", vm.xiaomiSlideSensitivity)
                        .put("sideButtonErase", vm.xiaomiSideButtonErase),
                )
                .put(
                    "vivo",
                    JSONObject()
                        .put("modelMode", vm.vivoPencilModelMode)
                        .put("doubleTap", vm.vivoDoubleTapAction)
                        .put("primaryClick", vm.vivoPrimaryClickAction)
                        .put("secondaryClick", vm.vivoSecondaryClickAction)
                        .put("sideButtonErase", vm.vivoSideButtonErase)
                        .put("writingVibrate", vm.vivoWritingVibrateEnabled),
                )
                .put(
                    "lenovo",
                    JSONObject()
                        .put("haptics", vm.lenovoZuiHapticsEnabled),
                ),
        )
        .put(
            "tablet",
            JSONObject()
                .put("adapterEnabled", vm.tabletAdapterEnabled)
                .put("driverMode", vm.tabletDriverMode)
                .put("rotationMode", vm.tabletRotationMode)
                .put("mappingScope", vm.tabletMappingScope)
                .put("aspectMode", vm.tabletAspectMode)
                .put("antiTouchBypass", vm.tabletAntiTouchBypassEnabled),
        )
        // 可写入的取值白名单 (与设置页下拉一致, 供插件自检)
        .put("actions", JSONArray(STYLUS_ACTION_IDS))
        .put("slideActions", JSONArray(STYLUS_SLIDE_ACTION_IDS))
        .put("sensitivities", JSONArray(STYLUS_SLIDE_SENSITIVITIES))
        .put("audioTypes", JSONArray(StylusAudioType.entries.map { it.name }))
}

// ---------------------------------------------------------------- 压力曲线

/**
 * stylus.setPressureCurve — 全局压力曲线。
 *
 * 参数: {preset?: 0..4, points?: [[x,y],...] | [{x,y},...]}
 *       points 存在时优先生效并把预设置为 4 (自定义); 约束与曲线编辑器一致:
 *       2..6 个点、x 升序且首尾钉在 0/1、相邻 x 间距 >= 0.02、y 夹取到 0..1
 * 返回: {preset, points}
 * 权限: stylus_write
 */
private fun stylusSetPressureCurve(ctx: PluginHostContext): String = withStylusWrite(ctx) {
    val preset = ctx.args.optIntStrict("preset", 0, 4)
    val rawPoints = if (ctx.args.has("points")) {
        ctx.args.optJSONArray("points") ?: throw StylusArgException("points must be array")
    } else {
        null
    }
    requireAny(preset, rawPoints)
    val points = rawPoints?.let { parseCurvePoints(it) }
    val err = ctx.applyStylusWrite("pressureCurve") {
        // 预设先落, 自定义点后落 (updateCustomPressureCurve 内部会把预设改回 4)
        if (preset != null) ctx.vm.updatePressureCurvePreset(preset)
        if (points != null) ctx.vm.updateCustomPressureCurve(points)
    }
    if (err != null) return@withStylusWrite err
    val snapshot = ctx.vm.mainRead { buildStylusSettingsSnapshot(ctx.vm).getJSONObject("pressure") }
        ?: return@withStylusWrite ctx.vm.pluginSyncFailure("main thread timeout")
    PluginHostBridge.ok(snapshot)
}

/** 解析并校验控制点; 输出按 x 升序 (热路径 applyGlobalPressureCurve 假定升序, 必须保证) */
private fun parseCurvePoints(raw: JSONArray): List<Offset> {
    val n = raw.length()
    if (n < CURVE_MIN_POINTS || n > CURVE_MAX_POINTS) {
        throw StylusArgException("points must contain $CURVE_MIN_POINTS..$CURVE_MAX_POINTS entries")
    }
    val parsed = ArrayList<Pair<Double, Double>>(n)
    for (i in 0 until n) {
        val (x, y) = when (val item = raw.opt(i)) {
            is JSONArray -> {
                if (item.length() < 2) throw StylusArgException("points[$i] must be [x, y]")
                item.optDouble(0, Double.NaN) to item.optDouble(1, Double.NaN)
            }
            is JSONObject -> item.optDouble("x", Double.NaN) to item.optDouble("y", Double.NaN)
            else -> throw StylusArgException("points[$i] must be [x, y] or {x, y}")
        }
        if (!x.isFinite() || !y.isFinite()) throw StylusArgException("points[$i] must be finite")
        parsed.add(x to y)
    }
    val sorted = parsed.sortedBy { it.first }
    if (abs(sorted.first().first) > CURVE_ENDPOINT_EPS) {
        throw StylusArgException("first point must sit at x=0")
    }
    if (abs(sorted.last().first - 1.0) > CURVE_ENDPOINT_EPS) {
        throw StylusArgException("last point must sit at x=1")
    }
    for (i in 1 until sorted.size) {
        if (sorted[i].first - sorted[i - 1].first < CURVE_MIN_GAP - 1e-9) {
            throw StylusArgException("points must be at least $CURVE_MIN_GAP apart on x")
        }
    }
    return sorted.map { (x, y) ->
        Offset(x.toFloat().coerceIn(0f, 1f), y.toFloat().coerceIn(0f, 1f))
    }
}

// ---------------------------------------------------------------- 速度模拟压感

/**
 * stylus.setSpeedPressure — 速度模拟压感。
 *
 * 参数: {enabled?: boolean, influence?: 0.05..1, fingerOnly?: boolean}
 * 返回: {enabled, influence, fingerOnly}
 * 权限: stylus_write
 */
private fun stylusSetSpeedPressure(ctx: PluginHostContext): String = withStylusWrite(ctx) {
    val enabled = ctx.args.optBoolStrict("enabled")
    // 连续量按设置页滑块范围夹取 (越界不报错, 落值以返回快照为准)
    val influence = ctx.args.optNumberStrict("influence")?.coerceIn(0.05, 1.0)?.toFloat()
    val fingerOnly = ctx.args.optBoolStrict("fingerOnly")
    requireAny(enabled, influence, fingerOnly)
    val err = ctx.applyStylusWrite("speedPressure") {
        if (enabled != null) ctx.vm.updateSpeedSimulatedPressureEnabled(enabled)
        if (influence != null) ctx.vm.updateSpeedPressureInfluence(influence)
        if (fingerOnly != null) ctx.vm.updateSpeedPressureFingerOnly(fingerOnly)
    }
    if (err != null) return@withStylusWrite err
    val snapshot = ctx.vm.mainRead { buildStylusSettingsSnapshot(ctx.vm).getJSONObject("speedPressure") }
        ?: return@withStylusWrite ctx.vm.pluginSyncFailure("main thread timeout")
    PluginHostBridge.ok(snapshot)
}

// ---------------------------------------------------------------- 笔迹预测

/**
 * stylus.setPrediction — 笔迹预测模式 (新旧两条预测链路互斥, 走既有互斥入口)。
 *
 * 参数: {mode: "off" | "frontBuffer" | "oem"}
 *       off → 两条都关; frontBuffer → APP 前缓冲预测总开关; oem → 旧版超低延迟预测 (会自动关掉前缓冲)
 * 返回: {frontBuffer, oem}
 * 权限: stylus_write
 */
private fun stylusSetPrediction(ctx: PluginHostContext): String = withStylusWrite(ctx) {
    val mode = (ctx.args.opt("mode") as? String)?.trim()?.lowercase()
        ?: throw StylusArgException("mode must be \"off\" | \"frontBuffer\" | \"oem\"")
    // 模式必须在进主线程前校验完: 主线程闭包里抛异常会直接崩主线程
    if (mode != "off" && mode != "frontbuffer" && mode != "oem") {
        throw StylusArgException("mode must be \"off\" | \"frontBuffer\" | \"oem\"")
    }
    val err = ctx.applyStylusWrite("prediction") {
        when (mode) {
            "off" -> ctx.vm.updateStylusPredictionMaster(false)
            "frontbuffer" -> ctx.vm.updateStylusPredictionMaster(true)
            else -> ctx.vm.updateStylusStrokePredictionEnabled(true)
        }
    }
    if (err != null) return@withStylusWrite err
    val snapshot = ctx.vm.mainRead { buildStylusSettingsSnapshot(ctx.vm).getJSONObject("prediction") }
        ?: return@withStylusWrite ctx.vm.pluginSyncFailure("main thread timeout")
    PluginHostBridge.ok(snapshot)
}

// ---------------------------------------------------------------- 触感与书写音效

/**
 * stylus.setFeedback — 触感与书写音效。
 *
 * 参数: {haptics?: boolean, hapticsIntensity?: 0..1, audio?: boolean, audioVolume?: 0..1,
 *        audioType?: 0..2 | "PENCIL" | "INK_PEN" | "SOFT_TICK"}
 * 返回: {haptics, hapticsIntensity, audio, audioVolume, audioType, audioTypeName}
 * 权限: stylus_write
 *
 * 音效三个字段会走 getOrCreateStylusDriver(appContext).syncSettings() (与设置页同一入口),
 * 驱动不存在时会按既有路径创建并注册各品牌适配器。
 */
private fun stylusSetFeedback(ctx: PluginHostContext): String = withStylusWrite(ctx) {
    val haptics = ctx.args.optBoolStrict("haptics")
    // 连续量按设置页滑块范围夹取 (越界不报错, 落值以返回快照为准)
    val hapticsIntensity = ctx.args.optNumberStrict("hapticsIntensity")?.coerceIn(0.0, 1.0)?.toFloat()
    val audio = ctx.args.optBoolStrict("audio")
    val audioVolume = ctx.args.optNumberStrict("audioVolume")?.coerceIn(0.0, 1.0)?.toFloat()
    val audioType = if (ctx.args.has("audioType")) {
        when (val raw = ctx.args.opt("audioType")) {
            is Number -> {
                val d = raw.toDouble()
                if (!d.isFinite() || d != d.toInt().toDouble()) {
                    throw StylusArgException("audioType must be an integer")
                }
                StylusAudioType.fromOrdinal(
                    requireInRange("audioType", d.toInt(), 0, StylusAudioType.entries.lastIndex),
                )
            }
            is String -> StylusAudioType.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
                ?: throw StylusArgException("audioType must be one of ${StylusAudioType.entries.joinToString { it.name }}")
            else -> throw StylusArgException("audioType must be number or string")
        }
    } else {
        null
    }
    requireAny(haptics, hapticsIntensity, audio, audioVolume, audioType)
    val err = ctx.applyStylusWrite("feedback") {
        if (haptics != null) ctx.vm.updateStylusHapticsEnabled(haptics)
        if (hapticsIntensity != null) ctx.vm.updateStylusHapticsIntensity(hapticsIntensity)
        if (audio != null) ctx.vm.updateStylusAudioEnabled(audio)
        if (audioVolume != null) ctx.vm.updateStylusAudioVolume(audioVolume)
        if (audioType != null) ctx.vm.updateStylusAudioType(audioType)
    }
    if (err != null) return@withStylusWrite err
    val snapshot = ctx.vm.mainRead { buildStylusSettingsSnapshot(ctx.vm).getJSONObject("feedback") }
        ?: return@withStylusWrite ctx.vm.pluginSyncFailure("main thread timeout")
    PluginHostBridge.ok(snapshot)
}

// ---------------------------------------------------------------- 光标 / 悬停显示

/**
 * stylus.setCursor — 笔光标显示 (含悬停光标)。
 *
 * 没有独立的"悬停开关": 悬停光标由 brushMode / eraserMode 的取值决定
 * (0 不显示 / 1 绘画时显示 / 2 悬空显示 / 3 绘画与悬空都显示)。
 *
 * 参数: {brushMode?: 0..3, eraserMode?: 0..3, style?: 0..6, outlineActualSize?: boolean}
 * 返回: {brushMode, eraserMode, style, outlineActualSize}
 * 权限: stylus_write
 */
private fun stylusSetCursor(ctx: PluginHostContext): String = withStylusWrite(ctx) {
    val brushMode = ctx.args.optIntStrict("brushMode", 0, 3)
    val eraserMode = ctx.args.optIntStrict("eraserMode", 0, 3)
    val style = ctx.args.optIntStrict("style", 0, 6)
    val outline = ctx.args.optBoolStrict("outlineActualSize")
    requireAny(brushMode, eraserMode, style, outline)
    val err = ctx.applyStylusWrite("cursor") {
        if (brushMode != null) ctx.vm.updateBrushCursorMode(brushMode)
        if (eraserMode != null) ctx.vm.updateEraserCursorMode(eraserMode)
        if (style != null) ctx.vm.updateCursorStyleMode(style)
        if (outline != null) ctx.vm.updateCursorOutlineReflectsActualSize(outline)
    }
    if (err != null) return@withStylusWrite err
    val snapshot = ctx.vm.mainRead { buildStylusSettingsSnapshot(ctx.vm).getJSONObject("cursor") }
        ?: return@withStylusWrite ctx.vm.pluginSyncFailure("main thread timeout")
    PluginHostBridge.ok(snapshot)
}

// ---------------------------------------------------------------- 笔模式输入

/**
 * stylus.setPenMode — 笔模式输入行为。
 *
 * 参数: {penOnly?: boolean, singleFingerPan?: boolean}
 * 返回: {penOnly, singleFingerPan}
 * 权限: stylus_write
 */
private fun stylusSetPenMode(ctx: PluginHostContext): String = withStylusWrite(ctx) {
    val penOnly = ctx.args.optBoolStrict("penOnly")
    val singleFingerPan = ctx.args.optBoolStrict("singleFingerPan")
    requireAny(penOnly, singleFingerPan)
    val err = ctx.applyStylusWrite("penMode") {
        if (penOnly != null) ctx.vm.updatePenOnlyMode(penOnly)
        if (singleFingerPan != null) ctx.vm.updatePenModeSingleFingerPan(singleFingerPan)
    }
    if (err != null) return@withStylusWrite err
    val snapshot = ctx.vm.mainRead { buildStylusSettingsSnapshot(ctx.vm).getJSONObject("penMode") }
        ?: return@withStylusWrite ctx.vm.pluginSyncFailure("main thread timeout")
    PluginHostBridge.ok(snapshot)
}
