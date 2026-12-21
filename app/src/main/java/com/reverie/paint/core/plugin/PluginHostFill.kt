/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostFill.kt - 渐变与图案填充 (fill.gradient / fill.pattern / fill.patterns)
 *
 * 方法表在 PluginHostMethods 里汇总; 本文件只负责自己这一域的权限门控/引擎往返/错误信封。
 *
 * 引擎语义 (ReverieCoreRender.cpp / ReverieCorePatternFill.cpp / reverie_jni_{tools,layers}.cpp):
 * - gradientFillV3 / floodFillPatternAt / setFillLayerPattern 各自把一次 KisTransaction (填充层则是
 *   一条 FillConfigCommand) 收成**恰好一条**撤销步, 因此本域不再外包 beginUndoMacro/endUndoMacro
 *   (再包一层只会多一个空宏步)。宿主在同一个引擎 op 内用 undoCount() 差值复核"恰好一步",
 *   不符即把本次推入的步全部回滚并报错。
 * - gradientFillV3 与 floodFillPatternAt 都作用在引擎**当前层**上, setFillLayerPattern 按索引。
 *   目标层不是当前层时先 setCurrentLayer 再在 finally 里复原, 不给用户留下"当前层被插件改掉"的副作用。
 * - gradientFillV3 是 void, 且对不可写图层 / 退化端点 / 协同不可编辑**静默 return**; floodFillPatternAt
 *   的早退同样发生在事务创建之前。因此所有前置条件 (文档非空 / 图层可写 / 端点不退化 / 会话不在途)
 *   必须由宿主复核, 否则会返回"成功却什么都没改"。
 *
 * 图案来源安全边界: fill.pattern / fill.patterns 只认**插件自己包内**、且由 manifest.pattern 指向的
 * reverie-patterns 清单显式声明的 .png 条目 (PluginPatternPack 解析, 条目路径已经 PluginPathGuard
 * 规范化并限定 .png 后缀)。宿主不提供任何"按路径 / URI / 图案库取图案"的入口: 插件读不到用户图案库、
 * 包外文件, 也读不到清单未声明的包内文件 (脚本源码 / 其它资源一律不可达)。
 *
 * 图案填充预览 (beginPatternFillPreview + updateFillPreview + commitFillPreview) **不暴露**:
 * 引擎的 m_fillPreview 是与 UI 实时容差填充共用的**单例**会话 —— begin 会静默 cancelFillPreview() 掉
 * 用户正在拖动的预览; 预览事务跨多次 host 调用存活, 期间任何其它插件 op (pixels.write / filter.applyType
 * 的 beginFilterPreviewMulti) 都会叠在未提交的预览像素上, 而引擎没有 fillPreviewActive() 之类的查询口
 * 让其它路径避让 (只有 filterPreviewActive)。故只提供一次性提交接口, 不做"预览后提交"的两步协议。
 */
package com.reverie.paint.core.plugin

import android.graphics.BitmapFactory
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.ensureCollabLayerEditable
import com.reverie.paint.core.isHistoryBlockedByTransform
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.notifyLayerChanged
import com.reverie.paint.core.pluginFilterSession
import com.reverie.paint.core.pluginGeometryBlockReason
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.refreshUndoCounts
import com.reverie.paint.model.LayerNodeType
import com.reverie.paint.model.PatternFillEvent
import com.reverie.paint.model.plugin.PluginGradientPack
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.model.plugin.PluginPatternEntry
import com.reverie.paint.model.plugin.PluginPatternPack
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.parseHexColor
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.floor
import kotlin.math.roundToInt

/** 整幅运算 (渐变要按文档尺寸铺 QImage), 沿用像素/几何/滤镜域的 8s 引擎等待预算 */
private const val FILL_OP_TIMEOUT_MS = 8_000L

/** op 内复核会话态的主线程往返预算: 读不到主线程状态一律按"会话在途"保守拒绝 */
private const val FILL_LIVE_RECHECK_TIMEOUT_MS = 250L

/** 渐变形状 / 重复方式取值上限 (GradientType 0..4, GradientRepeat 0..2) */
private const val GRADIENT_TYPE_MAX = 4
private const val GRADIENT_REPEAT_MAX = 2

/** 洪水填充数值范围: 与引擎 qBound 口径一致 (tolerance 1..100 / expand -32..64 / feather 0..32 / closeGap 0..32) */
private const val PATTERN_TOLERANCE_MIN = 1
private const val PATTERN_TOLERANCE_MAX = 100
private const val PATTERN_TOLERANCE_DEFAULT = 16
private const val PATTERN_EXPAND_MIN = -32
private const val PATTERN_EXPAND_MAX = 64
private const val PATTERN_FEATHER_MAX = 32
private const val PATTERN_CLOSE_GAP_MAX = 32
private const val PATTERN_CLOSE_GAP_DEFAULT = 4

/**
 * 混合模式白名单: 只放行 UI 渐变面板 / 图案填充面板已经在用、因而在这两条 JNI 路径上验证过的 id。
 * 引擎侧 painter.setCompositeOpId 对未知 id 拿不到 KoCompositeOp, 后续 bitBlt 会空指针, 故必须白名单。
 */
private val GRADIENT_BLEND_MODES = setOf(
    "normal", "multiply", "screen", "overlay", "soft_light", "hard_light", "dodge", "burn",
)
private val PATTERN_COMPOSITE_OPS = setOf(
    "normal", "multiply", "screen", "overlay", "darken", "lighten", "difference",
)

// ---------------------------------------------------------------- 参数解析

/** 数值参数: 非法时 value 置 NaN 且 error 非空 (调用方先 firstError 再取值) */
private class NumArg(val value: Double, val error: String?) {
    companion object {
        fun ok(v: Double) = NumArg(v, null)
        fun fail(message: String) = NumArg(Double.NaN, message)
    }
}

private fun firstError(vararg args: NumArg): String? = args.firstOrNull { it.error != null }?.error

/** 必填有限数值 */
private fun requiredNumber(args: JSONObject, key: String): NumArg {
    if (!args.has(key) || args.isNull(key)) return NumArg.fail("$key required")
    val raw = args.opt(key) as? Number ?: return NumArg.fail("$key must be a number")
    val v = raw.toDouble()
    if (!v.isFinite()) return NumArg.fail("$key must be a finite number")
    return NumArg.ok(v)
}

/** 可选有限数值 (缺省 / null → default) */
private fun optionalNumber(args: JSONObject, key: String, default: Double): NumArg =
    if (!args.has(key) || args.isNull(key)) NumArg.ok(default) else requiredNumber(args, key)

/** 枚举型整数: 必须落在 [min, max] 且是整数, 越界直接报错 (不静默夹取, 免得插件以为换了形状) */
private fun enumIntArg(args: JSONObject, key: String, default: Int, min: Int, max: Int): NumArg {
    if (!args.has(key) || args.isNull(key)) return NumArg.ok(default.toDouble())
    val raw = requiredNumber(args, key)
    val v = raw.value
    if (raw.error != null) return raw
    if (v != floor(v) || v < min.toDouble() || v > max.toDouble()) {
        return NumArg.fail("$key must be an integer in $min..$max")
    }
    return NumArg.ok(v)
}

/** 连续量: 按引擎 qBound 口径夹取 (先夹取再取整, 避免 1e300 这类值在 roundToInt 里回绕) */
private fun clampedIntArg(args: JSONObject, key: String, default: Int, min: Int, max: Int): NumArg {
    if (!args.has(key) || args.isNull(key)) return NumArg.ok(default.toDouble())
    val raw = requiredNumber(args, key)
    val v = raw.value
    if (raw.error != null) return raw
    return NumArg.ok(v.coerceIn(min.toDouble(), max.toDouble()))
}

/**
 * 渐变端点: 允许落在画布外 (UI 手柄也能拖出去), 但必须有限且在 [-extent, 2*extent] 窗口内;
 * 越界一律报错, 不做静默夹取 —— 端点被悄悄挪动会让插件画出来的渐变与它声明的不一致。
 */
private fun coordArg(args: JSONObject, key: String, extent: Int): NumArg {
    val raw = requiredNumber(args, key)
    val v = raw.value
    if (raw.error != null) return raw
    val e = extent.coerceAtLeast(1).toDouble()
    if (v < -e || v > e * 2.0) {
        return NumArg.fail("$key out of range (allowed ${(-e).toInt()}..${(e * 2.0).toInt()})")
    }
    return NumArg.ok(v)
}

/** 洪水填充种子点: 必须落在文档内 (引擎对越界点是静默 return false) */
private fun docPointArg(args: JSONObject, key: String, extent: Int): NumArg {
    val raw = requiredNumber(args, key)
    val v = raw.value
    if (raw.error != null) return raw
    if (v < 0.0 || v >= extent.coerceAtLeast(1).toDouble()) {
        return NumArg.fail("$key out of document bounds")
    }
    return NumArg.ok(v)
}

/** 可选字符串 (缺省 / null → default; 类型不符返回错误) */
private fun stringArg(args: JSONObject, key: String, default: String): Pair<String, String?> {
    if (!args.has(key) || args.isNull(key)) return default to null
    val raw = args.opt(key) as? String ?: return default to "$key must be a string"
    return raw to null
}

private class GradientStops(val positions: FloatArray, val colors: IntArray)

private class StopsArg(val stops: GradientStops?, val error: String?)

/**
 * 色标: `stops: [{pos, color}]`, 2..16 条 (与 PluginGradientPack 同口径), pos 位于 [0,1] 且**严格递增**,
 * color 为 #RRGGBB / #AARRGGBB。
 *
 * JNI 侧按 `GetArrayLength(stopPositions)` 遍历并直接下标读 stopColors, 两个数组长度必须一致;
 * 菱形渐变的 LUT 还要求色标按位置升序, 因此这里只接受严格递增, 不做排序兜底。
 */
private fun readStops(args: JSONObject): StopsArg {
    val arr = args.optJSONArray("stops")
        ?: return StopsArg(null, "stops required (array of {pos, color})")
    val n = arr.length()
    if (n < PluginGradientPack.MIN_STOPS || n > PluginGradientPack.MAX_STOPS) {
        return StopsArg(
            null,
            "stops must contain ${PluginGradientPack.MIN_STOPS}..${PluginGradientPack.MAX_STOPS} entries",
        )
    }
    val positions = FloatArray(n)
    val colors = IntArray(n)
    var prev = Double.NEGATIVE_INFINITY
    for (i in 0 until n) {
        val obj = arr.optJSONObject(i) ?: return StopsArg(null, "stops[$i] must be an object {pos, color}")
        val pos = obj.optDouble("pos", Double.NaN)
        if (!pos.isFinite() || pos < 0.0 || pos > 1.0) {
            return StopsArg(null, "stops[$i].pos must be a finite number in 0..1")
        }
        if (pos <= prev) return StopsArg(null, "stops positions must be strictly increasing")
        prev = pos
        val color = parseHexColor(obj.optString("color", ""))
            ?: return StopsArg(null, "stops[$i].color must be #RRGGBB or #AARRGGBB")
        positions[i] = pos.toFloat()
        colors[i] = color
    }
    return StopsArg(GradientStops(positions, colors), null)
}

// ---------------------------------------------------------------- 门控

/**
 * 活状态复核 (主线程一次往返), 用于在**引擎 op 内部**再判一次会话是否在途。
 *
 * 快照是分发开始时拍的, 排队期间用户可能刚好打开内置滤镜面板 / 拖动实时容差填充预览; 而
 * beginFilterPreviewMulti 第一行就 `m_filterBackups.clear()`。读不到主线程状态 (超时 / 代际已变)
 * 一律按"在途"拒绝: 宁可让插件这次调用失败, 也不能毁掉用户的撤销步或预览事务。
 */
private fun fillSessionBusyLive(ctx: PluginHostContext, index: Int): Boolean {
    val clear = ctx.vm.mainRead(timeoutMs = FILL_LIVE_RECHECK_TIMEOUT_MS) {
        if (ctx.vm.pluginFilterSession != null) return@mainRead false
        if (ctx.vm.isFilterAdjustActive) return@mainRead false
        if (ctx.vm.isHistoryBlockedByTransform) return@mainRead false
        // UI 实时容差填充预览在途: 引擎 m_fillPreview 是单例, 与本域的写操作抢同一段事务
        if (ctx.vm.liveTolSessionActive) return@mainRead false
        if (ctx.snap.collabActive && !ctx.vm.ensureCollabLayerEditable(index, showToast = false)) {
            return@mainRead false
        }
        true
    }
    return clear != true
}

private class FillTarget(val index: Int, val id: Long, val nodeType: Int, val error: String?)

/** 目标层前置校验: 索引合法 (桥失败与越界分开报) + 协同可编辑 + 镜像可用 (记下 layerId 供 op 内复核) */
private fun resolveFillTarget(ctx: PluginHostContext): FillTarget {
    val index = if (!ctx.args.has("index") || ctx.args.isNull("index")) {
        ctx.snap.currentLayerIndex
    } else {
        val raw = ctx.args.opt("index") as? Number
            ?: return FillTarget(-1, 0L, 0, PluginHostBridge.error("index must be a number"))
        val d = raw.toDouble()
        if (!d.isFinite() || d != floor(d) || d < 0.0 || d > Int.MAX_VALUE.toDouble()) {
            return FillTarget(-1, 0L, 0, PluginHostBridge.error("index must be a non-negative integer"))
        }
        d.toInt()
    }
    if (index < 0) return FillTarget(-1, 0L, 0, PluginHostBridge.error("layer index out of range"))
    // 引擎桥失败 (超时/代际已变/授权纪元已变) 返回 null, 不能伪装成"索引越界"
    val count = ctx.vm.engineSync { ReverieCoreBridge.layerCount() }
        ?: return FillTarget(-1, 0L, 0, ctx.vm.pluginSyncFailure("engine timeout"))
    if (index !in 0 until count) {
        return FillTarget(-1, 0L, 0, PluginHostBridge.error("layer index out of range"))
    }
    if (!ctx.layerEditable(index)) return FillTarget(-1, 0L, 0, ctx.notEditable())
    // 协同门是在快照下标上做的, 真正写入在另一个 op 里: 记下 layerId, op 内复核下标没被重排
    val mirror = ctx.snap.layers.getOrNull(index)
        ?: return FillTarget(-1, 0L, 0, PluginHostBridge.error("layer mirror out of sync"))
    if (mirror.id == 0L) return FillTarget(-1, 0L, 0, PluginHostBridge.error("layer mirror out of sync"))
    return FillTarget(index, mirror.id, mirror.nodeType, null)
}

/**
 * 引擎侧只读可编辑性复核 (与 ReverieCore::currentPaintDevice 同口径)。
 * 必须在引擎 op 内调用: 引擎对这些层是**静默 return** 的, 不复核就会返回"成功却什么都没改"。
 * 蒙版类型 (10..13) 引擎没有对应 JNI 谓词, 由调用方用快照镜像的 nodeType 先行拒绝。
 */
private fun fillEnginePaintable(index: Int): Boolean =
    !ReverieCoreBridge.layerIsGroup(index) &&
        !ReverieCoreBridge.layerBackground(index) &&
        !ReverieCoreBridge.layerLocked(index) &&
        ReverieCoreBridge.getAdjustmentLayerConfig(index).isBlank()

/** 把本次调用推入的撤销步全部撤回 (引擎 op 串行, delta 步全部属于本次调用) */
private fun rollbackUndoSteps(steps: Int) {
    var remaining = steps
    while (remaining > 0 && ReverieCoreBridge.canUndo()) {
        ReverieCoreBridge.undo()
        remaining--
    }
}

// ---------------------------------------------------------------- 插件包内图案

private class PatternPackRef(val plugin: InstalledPlugin, val entries: List<PluginPatternEntry>)

private class PatternPackLoad(val pack: PatternPackRef?, val error: String?)

/** 读插件自己的 reverie-patterns 清单; 未声明 / 不可读 / 解析失败一律是错误信封 (不回落宿主图案库) */
private fun loadPatternPack(ctx: PluginHostContext): PatternPackLoad {
    val plugin = ctx.snap.plugins.find { it.id == ctx.pluginId }
        ?: return PatternPackLoad(null, "unknown plugin")
    val path = plugin.manifest?.patternPath
        ?: return PatternPackLoad(null, "plugin declares no pattern pack (manifest.pattern)")
    val text = PluginRepository.readEntryText(plugin, path)
        ?: return PatternPackLoad(null, "pattern pack manifest is unreadable")
    val entries = PluginPatternPack.parse(text)
        ?: return PatternPackLoad(null, "pattern pack manifest is invalid")
    return PatternPackLoad(PatternPackRef(plugin, entries), null)
}

/** 包内文件的 canonical 前缀复核 (在 PluginRepository 的相对路径守卫之外再补一道, 防符号链接逃逸) */
private fun packageFile(plugin: InstalledPlugin, relativePath: String): File? {
    if (!PluginPathGuard.isSafeRelativePath(relativePath)) return null
    return try {
        val file = File(plugin.dir, relativePath)
        val root = plugin.dir.canonicalPath
        if (file.canonicalPath.startsWith(root + File.separator)) file else null
    } catch (_: Exception) {
        null
    }
}

private fun isPng(bytes: ByteArray): Boolean =
    bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
        bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
        bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()

private fun pngBounds(file: File): Pair<Int, Int>? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, opts)
    return if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
}

private class PatternSource(
    val name: String,
    val file: String,
    val png: ByteArray,
    val width: Int,
    val height: Int,
)

/**
 * 按清单条目名取包内 PNG 字节。
 *
 * 引擎 decodePattern 只接受 ≤16MiB 且宽高 ≤2048 的 PNG, 越界时静默返回 false; 这里提前按同一口径
 * 卡住并给明确错误, 免得插件拿到一句"引擎拒绝"。
 */
private fun loadPatternPng(pack: PatternPackRef, entry: PluginPatternEntry): PatternSource? {
    val file = packageFile(pack.plugin, entry.file) ?: return null
    val cap = PatternFillEvent.MAX_PATTERN_BYTES.toLong()
    if (!file.isFile || file.length() <= 0L || file.length() > cap) return null
    val bytes = PluginRepository.readEntryBytes(pack.plugin, entry.file, cap) ?: return null
    if (!isPng(bytes)) return null
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    if (opts.outWidth !in 1..PatternFillEvent.MAX_PATTERN_DIMENSION) return null
    if (opts.outHeight !in 1..PatternFillEvent.MAX_PATTERN_DIMENSION) return null
    return PatternSource(entry.name, entry.file, bytes, opts.outWidth, opts.outHeight)
}

// ---------------------------------------------------------------- 方法实现

/**
 * fill.gradient — 在指定图层 (缺省当前层) 上按起止点 + 色标铺一整幅渐变, 引擎自带单步撤销。
 *
 * 参数: {x1, y1, x2, y2, stops:[{pos,color}], type?(0..4), repeat?(0..2), reverse?, opacity?(0..1),
 *        blendMode?, dither?(默认 true), index?}
 * 返回: {index, stops}
 * 权限: layer_write
 */
private fun fillGradient(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return ctx.denied(PluginPermission.LAYER_WRITE)
    pluginGeometryBlockReason(ctx.snap)?.let { return PluginHostBridge.error(it) }
    if (ctx.snap.docWidth <= 0 || ctx.snap.docHeight <= 0) return PluginHostBridge.error("empty document")

    val x1Arg = coordArg(ctx.args, "x1", ctx.snap.docWidth)
    val y1Arg = coordArg(ctx.args, "y1", ctx.snap.docHeight)
    val x2Arg = coordArg(ctx.args, "x2", ctx.snap.docWidth)
    val y2Arg = coordArg(ctx.args, "y2", ctx.snap.docHeight)
    val typeArg = enumIntArg(ctx.args, "type", 0, 0, GRADIENT_TYPE_MAX)
    val repeatArg = enumIntArg(ctx.args, "repeat", 0, 0, GRADIENT_REPEAT_MAX)
    val opacityArg = optionalNumber(ctx.args, "opacity", 1.0)
    firstError(x1Arg, y1Arg, x2Arg, y2Arg, typeArg, repeatArg, opacityArg)?.let {
        return PluginHostBridge.error(it)
    }
    val (blendMode, blendError) = stringArg(ctx.args, "blendMode", "normal")
    if (blendError != null) return PluginHostBridge.error(blendError)
    if (blendMode !in GRADIENT_BLEND_MODES) {
        return PluginHostBridge.error("blendMode must be one of ${GRADIENT_BLEND_MODES.joinToString()}")
    }
    val stopsParsed = readStops(ctx.args)
    stopsParsed.error?.let { return PluginHostBridge.error(it) }
    val stops = stopsParsed.stops ?: return PluginHostBridge.error("stops required")

    val ix1 = x1Arg.value.roundToInt()
    val iy1 = y1Arg.value.roundToInt()
    val ix2 = x2Arg.value.roundToInt()
    val iy2 = y2Arg.value.roundToInt()
    // 引擎对退化端点是静默 return: 提前拒掉, 否则会返回"成功却什么都没改"
    if (ix1 == ix2 && iy1 == iy2) {
        return PluginHostBridge.error("degenerate gradient (start and end are the same point)")
    }
    val type = typeArg.value.toInt()
    val repeat = repeatArg.value.toInt()
    val opacity = opacityArg.value.coerceIn(0.0, 1.0).toFloat()
    val reverse = ctx.args.optBoolean("reverse", false)
    val dither = ctx.args.optBoolean("dither", true)

    val target = resolveFillTarget(ctx)
    target.error?.let { return it }
    val index = target.index
    if (LayerNodeType.isMask(target.nodeType)) {
        return PluginHostBridge.error("mask layers are not supported")
    }
    if (fillSessionBusyLive(ctx, index)) return PluginHostBridge.error("filter session active")

    val targetId = target.id
    var applied = false
    var failure: String? = null
    val done = ctx.vm.engineSync(
        notify = false,
        timeoutMs = FILL_OP_TIMEOUT_MS,
        afterMain = ctx.guardedAfterMain("fill.gradient") {
            if (applied) {
                ctx.vm.notifyLayerChanged(pixelChanged = true)
                ctx.vm.refreshUndoCounts()
            }
        },
    ) {
        if (fillSessionBusyLive(ctx, index)) {
            failure = "filter session active"
            return@engineSync false
        }
        if (ReverieCoreBridge.docWidth() <= 0 || ReverieCoreBridge.docHeight() <= 0) {
            failure = "empty document"
            return@engineSync false
        }
        // 协同门与可编辑性都是在快照下标上做的: 这里复核下标仍然指向同一个图层
        if (ReverieCoreBridge.layerId(index) != targetId) {
            failure = "layer order changed during call"
            return@engineSync false
        }
        if (!fillEnginePaintable(index)) {
            failure = "layer not editable by engine (group/background/locked/adjustment)"
            return@engineSync false
        }
        // 引擎真身复核: 滤镜会话在途时本 op 会叠在未提交的预览像素上, 且 begin/commit 语义会被搅乱
        if (ReverieCoreBridge.filterPreviewActive()) {
            failure = "filter session active"
            return@engineSync false
        }
        val before = ReverieCoreBridge.undoCount()
        val prev = ReverieCoreBridge.currentLayerIndex()
        try {
            ReverieCoreBridge.setCurrentLayer(index)
            if (ReverieCoreBridge.currentLayerIndex() != index) {
                failure = "cannot target layer $index"
            } else {
                ReverieCoreBridge.gradientFillV3(
                    ix1, iy1, ix2, iy2, type, repeat, reverse,
                    opacity, blendMode, dither, stops.positions, stops.colors,
                )
            }
        } finally {
            // 无论成败都把引擎当前层复原, 不给用户留下"当前层被插件改掉"的副作用
            ReverieCoreBridge.setCurrentLayer(prev)
        }
        if (failure != null) return@engineSync false
        val delta = ReverieCoreBridge.undoCount() - before
        if (delta != 1) {
            rollbackUndoSteps(delta)
            failure = if (delta <= 0) {
                "engine wrote nothing (layer not paintable)"
            } else {
                "unexpected undo steps ($delta), rolled back"
            }
            return@engineSync false
        }
        applied = true
        true
    } ?: return ctx.vm.pluginSyncFailure("engine timeout")
    if (!applied || !done) return PluginHostBridge.error(failure ?: "cannot apply gradient")
    return PluginHostBridge.ok(JSONObject().put("index", index).put("stops", stops.positions.size))
}

/**
 * fill.pattern — 用**插件自己包内**声明的图案做整层填充 (mode=layer, 仅填充层) 或按图案洪水填充
 * (mode=flood, 任意可写颜料层), 引擎自带单步撤销。
 *
 * 参数: {mode:"layer"|"flood", name, index?,
 *        flood 额外: x, y, tolerance?(1..100), sampleMerged?(默认 true), expand?(-32..64),
 *                    feather?(0..32), closeGap?(0..32), opacity?(0..1), compositeOp?}
 * 返回: {mode, index, name, width, height}
 * 权限: layer_write
 */
private fun fillPattern(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return ctx.denied(PluginPermission.LAYER_WRITE)
    pluginGeometryBlockReason(ctx.snap)?.let { return PluginHostBridge.error(it) }
    // 读包内 PNG 是阻塞 IO (单文件可达 16MiB), 主线程调用会 ANR
    if (isMainThread()) return PluginHostBridge.error("fill.pattern must be called off the main thread")

    val (mode, modeError) = stringArg(ctx.args, "mode", "")
    if (modeError != null) return PluginHostBridge.error(modeError)
    if (mode != "layer" && mode != "flood") {
        return PluginHostBridge.error("mode must be \"layer\" or \"flood\"")
    }
    val (name, nameError) = stringArg(ctx.args, "name", "")
    if (nameError != null) return PluginHostBridge.error(nameError)
    if (name.isBlank()) return PluginHostBridge.error("name required (pattern name from fill.patterns)")

    val packLoad = loadPatternPack(ctx)
    val pack = packLoad.pack ?: return PluginHostBridge.error(packLoad.error ?: "cannot read pattern pack")
    val entry = pack.entries.firstOrNull { it.name == name }
        ?: return PluginHostBridge.error(
            "unknown pattern \"$name\" (declared: ${pack.entries.joinToString { it.name }.take(200)})",
        )
    val source = loadPatternPng(pack, entry)
        ?: return PluginHostBridge.error(
            "pattern \"$name\" is unreadable or invalid " +
                "(needs a PNG of 1..${PatternFillEvent.MAX_PATTERN_DIMENSION} px, " +
                "≤${PatternFillEvent.MAX_PATTERN_BYTES} bytes)",
        )

    val wholeLayer = mode == "layer"
    val toleranceArg = clampedIntArg(ctx.args, "tolerance", PATTERN_TOLERANCE_DEFAULT,
        PATTERN_TOLERANCE_MIN, PATTERN_TOLERANCE_MAX)
    val expandArg = clampedIntArg(ctx.args, "expand", 0, PATTERN_EXPAND_MIN, PATTERN_EXPAND_MAX)
    val featherArg = clampedIntArg(ctx.args, "feather", 0, 0, PATTERN_FEATHER_MAX)
    val closeGapArg = clampedIntArg(ctx.args, "closeGap", PATTERN_CLOSE_GAP_DEFAULT, 0, PATTERN_CLOSE_GAP_MAX)
    val opacityArg = optionalNumber(ctx.args, "opacity", 1.0)
    val x: Int
    val y: Int
    if (wholeLayer) {
        x = 0
        y = 0
        firstError(toleranceArg, expandArg, featherArg, closeGapArg, opacityArg)?.let {
            return PluginHostBridge.error(it)
        }
    } else {
        if (ctx.snap.docWidth <= 0 || ctx.snap.docHeight <= 0) {
            return PluginHostBridge.error("empty document")
        }
        val fx = docPointArg(ctx.args, "x", ctx.snap.docWidth)
        val fy = docPointArg(ctx.args, "y", ctx.snap.docHeight)
        firstError(fx, fy, toleranceArg, expandArg, featherArg, closeGapArg, opacityArg)?.let {
            return PluginHostBridge.error(it)
        }
        x = fx.value.roundToInt()
        y = fy.value.roundToInt()
    }
    val (compositeOp, opError) = stringArg(ctx.args, "compositeOp", "normal")
    if (opError != null) return PluginHostBridge.error(opError)
    if (compositeOp !in PATTERN_COMPOSITE_OPS) {
        return PluginHostBridge.error("compositeOp must be one of ${PATTERN_COMPOSITE_OPS.joinToString()}")
    }
    val tolerance = toleranceArg.value.roundToInt()
    val expand = expandArg.value.roundToInt()
    val feather = featherArg.value.roundToInt()
    val closeGap = closeGapArg.value.roundToInt()
    val opacity = opacityArg.value.coerceIn(0.0, 1.0)
    val sampleLayers = if (ctx.args.optBoolean("sampleMerged", true)) 1 else 0

    val target = resolveFillTarget(ctx)
    target.error?.let { return it }
    val index = target.index
    if (!wholeLayer && LayerNodeType.isMask(target.nodeType)) {
        return PluginHostBridge.error("mask layers are not supported")
    }
    if (fillSessionBusyLive(ctx, index)) return PluginHostBridge.error("filter session active")

    val targetId = target.id
    val png = source.png
    var applied = false
    var failure: String? = null
    val done = ctx.vm.engineSync(
        notify = false,
        timeoutMs = FILL_OP_TIMEOUT_MS,
        afterMain = ctx.guardedAfterMain("fill.pattern") {
            if (applied) {
                ctx.vm.notifyLayerChanged(pixelChanged = true)
                ctx.vm.refreshUndoCounts()
            }
        },
    ) {
        if (fillSessionBusyLive(ctx, index)) {
            failure = "filter session active"
            return@engineSync false
        }
        if (ReverieCoreBridge.docWidth() <= 0 || ReverieCoreBridge.docHeight() <= 0) {
            failure = "empty document"
            return@engineSync false
        }
        if (ReverieCoreBridge.layerId(index) != targetId) {
            failure = "layer order changed during call"
            return@engineSync false
        }
        if (ReverieCoreBridge.filterPreviewActive()) {
            failure = "filter session active"
            return@engineSync false
        }
        val before = ReverieCoreBridge.undoCount()
        val ok = if (wholeLayer) {
            // 引擎自己判"是不是填充层 / 可不可编辑", 不满足时返回 false 且不推撤销
            ReverieCoreBridge.setFillLayerPattern(index, png)
        } else if (!fillEnginePaintable(index)) {
            failure = "layer not editable by engine (group/background/locked/adjustment)"
            false
        } else if (x < 0 || y < 0 || x >= ReverieCoreBridge.docWidth() || y >= ReverieCoreBridge.docHeight()) {
            failure = "point out of document bounds"
            false
        } else {
            val prev = ReverieCoreBridge.currentLayerIndex()
            try {
                ReverieCoreBridge.setCurrentLayer(index)
                if (ReverieCoreBridge.currentLayerIndex() != index) {
                    failure = "cannot target layer $index"
                    false
                } else {
                    val filled = ReverieCoreBridge.floodFillPatternAt(
                        x, y, tolerance, sampleLayers, expand, feather, closeGap, opacity, compositeOp, png,
                    )
                    // 填充直接改了当前帧像素, 洋葱皮缓存要失效 (它不感知帧内改动)
                    if (filled) ReverieCoreBridge.flushOnionSkinCaches()
                    filled
                }
            } finally {
                ReverieCoreBridge.setCurrentLayer(prev)
            }
        }
        if (!ok) {
            failure = failure ?: "pattern fill rejected by engine (not a fill layer / not editable)"
            return@engineSync false
        }
        val delta = ReverieCoreBridge.undoCount() - before
        if (delta != 1) {
            rollbackUndoSteps(delta)
            failure = if (delta <= 0) {
                "engine wrote nothing"
            } else {
                "unexpected undo steps ($delta), rolled back"
            }
            return@engineSync false
        }
        applied = true
        true
    } ?: return ctx.vm.pluginSyncFailure("engine timeout")
    if (!applied || !done) return PluginHostBridge.error(failure ?: "cannot apply pattern fill")
    return PluginHostBridge.ok(
        JSONObject()
            .put("mode", mode)
            .put("index", index)
            .put("name", source.name)
            .put("width", source.width)
            .put("height", source.height),
    )
}

/**
 * fill.patterns — 列出**插件自己包内**声明的图案资源 (名称 / 包内相对路径 / 尺寸 / 字节数)。
 *
 * 只列 manifest.pattern 清单里的条目: 这正是 fill.pattern 能用的全集, 宿主图案库与包外文件都不在其中。
 * 尺寸走 inJustDecodeBounds 只读文件头, 不把整张 PNG 读进内存。
 *
 * 参数: 无
 * 返回: {patterns:[{name, file, valid, bytes, width?, height?}], maxBytes, maxDimension}
 * 权限: layer_read
 */
private fun fillPatterns(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return ctx.denied(PluginPermission.LAYER_READ)
    pluginGeometryBlockReason(ctx.snap)?.let { return PluginHostBridge.error(it) }
    if (isMainThread()) return PluginHostBridge.error("fill.patterns must be called off the main thread")

    val packLoad = loadPatternPack(ctx)
    val pack = packLoad.pack ?: return PluginHostBridge.error(packLoad.error ?: "cannot read pattern pack")

    val cap = PatternFillEvent.MAX_PATTERN_BYTES.toLong()
    val out = JSONArray()
    for (entry in pack.entries) {
        val obj = JSONObject().put("name", entry.name).put("file", entry.file)
        val file = packageFile(pack.plugin, entry.file)
        if (file == null || !file.isFile || file.length() <= 0L || file.length() > cap) {
            out.put(obj.put("valid", false).put("bytes", 0))
            continue
        }
        val bounds = pngBounds(file)
        if (bounds == null ||
            bounds.first !in 1..PatternFillEvent.MAX_PATTERN_DIMENSION ||
            bounds.second !in 1..PatternFillEvent.MAX_PATTERN_DIMENSION
        ) {
            obj.put("valid", false).put("bytes", file.length())
        } else {
            obj.put("valid", true).put("bytes", file.length())
                .put("width", bounds.first).put("height", bounds.second)
        }
        out.put(obj)
    }
    return PluginHostBridge.ok(
        JSONObject()
            .put("patterns", out)
            .put("maxBytes", PatternFillEvent.MAX_PATTERN_BYTES)
            .put("maxDimension", PatternFillEvent.MAX_PATTERN_DIMENSION),
    )
}

internal val pluginFillMethods: Map<String, PluginHostHandler> = mapOf(
    "fill.gradient" to ::fillGradient,
    "fill.pattern" to ::fillPattern,
    "fill.patterns" to ::fillPatterns,
)
