/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostText.kt - 文本图层 (text.get / text.set)
 *
 * 文本图层在本工程里**不是** Krita 矢量文字层: 图层像素是普通光栅层, 真正的文字内容存在 Kotlin 侧的
 * `PaintViewModel.activeTextLayers` (layerId → TypographyConfig 列表, 随工程 JSON 持久化, 见
 * PaintViewModelProjects 的 activeTextLayers 读写), 落像素走 `TypographyEngine.renderToBitmap` +
 * `clearLayer` + `stampBitmap` (与 PaintViewModelTypography.commitTypographyToCanvas 同路径)。
 *
 * 因此本域**不**走 `ReverieCoreBridge.drawText` —— 引擎侧它是空实现 (ReverieCoreMiscTools.cpp 里
 * Q_UNUSED 掉全部参数: Qt 无头环境没有字体引擎), 调它等于"返回成功但一个像素都没画"。
 *
 * 未暴露的能力 (附原因):
 * - 文本撤销/重做: `ReverieCoreBridge.undoText()` / `redoText()` **不是**文本编辑会话内的撤销, 它们只返回
 *   文档撤销栈栈顶命令的**名称** (ReverieCore::undoText → ReverieUndoStore::undoText → KUndo2QStack::undoText),
 *   不执行任何回滚; 真正的历史回滚是既有的扁平 `undo` / `redo` 宿主方法 (走文档撤销栈)。再开一对 text.*
 *   只会让插件把"读栈顶标签"当成"撤销文本", 并与文档撤销栈互相踩。text.set 的写入本身就落进文档撤销栈
 *   (clearLayer / stampBitmap 各开一个 KisTransaction), 由既有 undo / redo 统一回滚, 故本域不重复暴露。
 * - 新建文本图层 / 栅格化文本图层 / 增删单个文字块: 需要驱动 UI 文字工具会话 (isTypographyEditing /
 *   editingTextLayerId / syncTextLayerToolLockState / 输入焦点), 属 UI 交互面; 本域只做"读内容"与"整层替换内容"。
 * - fontPath: 插件传路径会进 `Typeface.createFromFile` (任意文件读取原语), 一律拒绝, 只保留图层原有值。
 *
 * 写路径的三条硬约束:
 * 1. 进门先过会话门 (滤镜会话 / 内置滤镜面板 / 变换预览在途一律拒绝), 进引擎 op 后再复核一次活状态;
 * 2. 图层校验 (按 layerId 重定位 + 引擎可编辑性 + 协同门) 与真正写入必须在**同一次** engineSync 内完成,
 *    引擎对不可编辑的图层是**静默跳过**的 (clearLayer / stampBitmap 开头都直接 return), 不复核就会"成功却没改";
 * 3. 先渲染、后清层: 全部文字块渲染成功且至少有一块与画布相交才允许 clearLayer —— 否则宁可整条失败,
 *    也不能把用户的文字清空却什么都没印上去。位图只在 engineSync 正常返回后回收 (超时后引擎可能仍在用)。
 */
package com.reverie.paint.core.plugin

import android.graphics.Bitmap
import android.graphics.Color
import com.reverie.paint.core.ImageImportHelper
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.TypographyEngine
import com.reverie.paint.core.brushOpacity
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.isHistoryBlockedByTransform
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.notifyLayerChanged
import com.reverie.paint.core.pluginFilterSession
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.syncTextLayerToolLockState
import com.reverie.paint.document.toJsonObject
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

private const val TEXT_OP_TIMEOUT_MS = 8_000L

/** op 内复核活状态的主线程往返预算: 读不到主线程状态一律按"会话在途"保守拒绝 */
private const val TEXT_SESSION_RECHECK_TIMEOUT_MS = 250L

/** 单层文字块个数上限: 每个块都要渲染一整张位图, 不设上限可被脚本放大成 OOM */
private const val TEXT_MAX_ITEMS = 32

/** 单个文字块文本长度上限 (字符数) */
private const val TEXT_MAX_CHARS = 4096

/** 字号夹取区间 (TypographyEngine 自身只兜底 >= 8) */
private const val TEXT_MIN_FONT_SIZE = 8f
private const val TEXT_MAX_FONT_SIZE = 1024f

/** 文本框宽高夹取上限 (px) */
private const val TEXT_MIN_BOX_WIDTH = 24f
private const val TEXT_MAX_BOX = 8192f

/** 旋转角夹取区间 (度) */
private const val TEXT_MAX_ROTATION = 360f

/** 落点夹取区间 (文档坐标, px): 允许贴边/略微出画, 但不允许把排版推到无意义的远处 */
private const val TEXT_COORD_MIN = -8192f
private const val TEXT_COORD_MAX = 16384f

/** 单张渲染位图边长上限与整次调用的像素总预算 */
private const val TEXT_MAX_RENDER_DIM = 8192
private const val TEXT_MAX_TOTAL_PIXELS = 16L * 1024L * 1024L

/** 插件可写的字段白名单: 拼错键名直接报错, 不能静默丢弃 */
private val TEXT_ITEM_KEYS = setOf(
    "id", "text", "fontFamilyName", "fontSize", "letterSpacingSp", "lineHeightMultiplier",
    "isBold", "isItalic", "isUnderline", "isAllCaps", "alignment", "textColor",
    "posX", "posY", "boxWidth", "boxHeight", "rotationDeg", "snapEnabled", "isVertical", "verticalRtl",
)

/** 允许插件指定的字体族 (FontManager 预设 id); 自定义字体靠"保持图层原值"沿用, 不接受插件自报路径 */
private val TEXT_FONT_FAMILIES = setOf(
    "system:default", "bundled:lxgw_wenkai", "system:serif",
    "system:monospace", "system:cursive", "system:sans",
)

/** 与像素/几何同一道门: 滤镜会话或变换预览在途时引擎状态不可叠加 (分发开始时的主线程快照) */
private fun textBlockReason(ctx: PluginHostContext): String? = when {
    ctx.snap.pluginFilterSessionActive -> "plugin filter session active"
    ctx.snap.filterAdjustActive -> "filter session active"
    ctx.snap.transformPreviewActive -> "transform preview active"
    else -> null
}

/**
 * 活状态复核 (主线程一次往返), 用于在**引擎 op 内部**再判一次会话是否在途。
 *
 * 快照是分发开始时拍的, 排队期间用户可能刚好打开内置滤镜面板 / 变换预览; 读不到主线程状态
 * (超时 / 代际已变) 一律按"在途"拒绝 —— 宁可让插件这次调用失败, 也不能把字印进用户正在预览的图层里。
 */
private fun textSessionBusyLive(ctx: PluginHostContext): Boolean {
    val clear = ctx.vm.mainRead(timeoutMs = TEXT_SESSION_RECHECK_TIMEOUT_MS) {
        val vm = ctx.vm
        if (vm.pluginFilterSession != null) return@mainRead false
        if (vm.isFilterAdjustActive) return@mainRead false
        if (vm.isHistoryBlockedByTransform) return@mainRead false
        true
    }
    return clear != true
}

/** 目标图层 (快照下标 + 稳定的 layerId): 真正写入时按 layerId 重定位, 下标会随协同/脚本/用户增删漂移 */
private class TextTarget(val index: Int, val layerId: Long)

private fun resolveTarget(ctx: PluginHostContext): TextTarget? {
    val index = if (ctx.args.has("layer")) ctx.args.optInt("layer", -1) else ctx.snap.currentLayerIndex
    val id = ctx.snap.layers.getOrNull(index)?.id ?: return null
    return if (id == 0L) null else TextTarget(index, id)
}

/** 引擎线程内按 layerId 重定位下标; 找不到返回 -1 */
private fun layerIndexById(id: Long): Int {
    val n = ReverieCoreBridge.layerCount()
    for (i in 0 until n) {
        if (ReverieCoreBridge.layerId(i) == id) return i
    }
    return -1
}

/** 引擎侧只读可编辑性复核 (与 ReverieCore::isLayerEditable 同口径): 引擎对这些图层是静默跳过的 */
private fun engineLayerEditable(index: Int): Boolean =
    !ReverieCoreBridge.layerIsGroup(index) &&
        !ReverieCoreBridge.layerBackground(index) &&
        !ReverieCoreBridge.layerLocked(index) &&
        ReverieCoreBridge.getAdjustmentLayerConfig(index).isBlank()

/** 主线程读到的文本图层镜像 (activeTextLayers 是 Compose 快照状态, 只能在主线程读) */
private class TextMirror(
    val items: List<TypographyConfig>?,
    val editing: Boolean,
    val strokeActive: Boolean,
    val opacity: Double,
)

private class MirrorResult(val mirror: TextMirror?, val error: String?)

private fun readTextMirror(ctx: PluginHostContext, layerId: Long, what: String): MirrorResult {
    var out: TextMirror? = null
    val err = ctx.guardedMainRead(what) {
        val vm = ctx.vm
        out = TextMirror(
            items = vm.activeTextLayers[layerId],
            // 画布正在编辑同一层时, 图层的静态位图被刻意清空并由 CanvasOverlay 实时渲染;
            // 此时插件写进去会被下一次 commit / cancel 整层覆盖, 一律拒绝
            editing = vm.isTypographyEditing && vm.editingTextLayerId == layerId,
            strokeActive = vm.isStrokeSessionActive || vm.activeStrokeToolOverride != null,
            opacity = vm.brushOpacity,
        )
    }
    if (err != null) return MirrorResult(null, err)
    val mirror = out ?: return MirrorResult(null, ctx.vm.pluginSyncFailure("main thread timeout"))
    return MirrorResult(mirror, null)
}

private fun present(obj: JSONObject, key: String): Boolean = obj.has(key) && !obj.isNull(key)

private fun numberArg(obj: JSONObject, key: String): Double? {
    val raw = obj.opt(key) as? Number ?: return null
    val v = raw.toDouble()
    return if (v.isFinite()) v else null
}

private fun boolArg(obj: JSONObject, key: String): Boolean? = obj.opt(key) as? Boolean

private fun stringArg(obj: JSONObject, key: String): String? = obj.opt(key) as? String

private class MergeResult(val cfg: TypographyConfig?, val error: String?)

/**
 * 在 [base] 上叠加插件给出的字段。全部字段先纯校验再合并: 任一字段非法则整条报错, 不产生半更新。
 *
 * 夹取口径与渲染侧一致 (字号 >= 8, 行高倍数 0.8..3, 字距按字号归一化后落在 -0.2..1),
 * 坐标/文本框/旋转角按上面的常量夹取; 枚举类字段 (alignment / 字体族) 不夹取, 直接报错。
 */
private fun mergeItem(base: TypographyConfig, obj: JSONObject, requireText: Boolean): MergeResult {
    if (present(obj, "fontPath")) return MergeResult(null, "fontPath is not settable")
    for (key in obj.keys()) {
        if (key !in TEXT_ITEM_KEYS) return MergeResult(null, "unknown field: $key")
    }

    var cfg = base

    if (present(obj, "text")) {
        val text = stringArg(obj, "text") ?: return MergeResult(null, "text must be a string")
        if (text.isBlank()) return MergeResult(null, "text must not be blank")
        if (text.length > TEXT_MAX_CHARS) return MergeResult(null, "text too long (max $TEXT_MAX_CHARS)")
        cfg = cfg.copy(text = text)
    } else if (requireText) {
        return MergeResult(null, "text required")
    }
    if (cfg.text.isBlank()) return MergeResult(null, "text must not be blank")

    if (present(obj, "fontFamilyName")) {
        val family = stringArg(obj, "fontFamilyName")
            ?: return MergeResult(null, "fontFamilyName must be a string")
        // 只放行内置预设族; 图层原有的自定义字体族可以原样传回 (不构成新的文件读取)
        if (family != base.fontFamilyName && family !in TEXT_FONT_FAMILIES) {
            return MergeResult(null, "unknown font family: $family")
        }
        cfg = cfg.copy(fontFamilyName = family)
    }
    if (present(obj, "fontSize")) {
        val v = numberArg(obj, "fontSize") ?: return MergeResult(null, "fontSize must be a finite number")
        cfg = cfg.copy(fontSize = v.toFloat().coerceIn(TEXT_MIN_FONT_SIZE, TEXT_MAX_FONT_SIZE))
    }
    if (present(obj, "letterSpacingSp")) {
        val v = numberArg(obj, "letterSpacingSp")
            ?: return MergeResult(null, "letterSpacingSp must be a finite number")
        cfg = cfg.copy(letterSpacingSp = v.toFloat())
    }
    if (present(obj, "lineHeightMultiplier")) {
        val v = numberArg(obj, "lineHeightMultiplier")
            ?: return MergeResult(null, "lineHeightMultiplier must be a finite number")
        cfg = cfg.copy(lineHeightMultiplier = v.toFloat())
    }
    if (present(obj, "alignment")) {
        val v = numberArg(obj, "alignment") ?: return MergeResult(null, "alignment must be a number")
        val ai = v.toInt()
        if (v != ai.toDouble() || ai !in 0..2) return MergeResult(null, "alignment must be 0, 1 or 2")
        cfg = cfg.copy(alignment = ai)
    }
    if (present(obj, "textColor")) {
        val color = stringArg(obj, "textColor") ?: return MergeResult(null, "textColor must be a string")
        if (color.length > 32) return MergeResult(null, "textColor is too long")
        try {
            Color.parseColor(color)
        } catch (_: Throwable) {
            return MergeResult(null, "textColor is not a valid color")
        }
        cfg = cfg.copy(textColor = color)
    }
    if (present(obj, "posX")) {
        val v = numberArg(obj, "posX") ?: return MergeResult(null, "posX must be a finite number")
        cfg = cfg.copy(posX = v.toFloat().coerceIn(TEXT_COORD_MIN, TEXT_COORD_MAX))
    }
    if (present(obj, "posY")) {
        val v = numberArg(obj, "posY") ?: return MergeResult(null, "posY must be a finite number")
        cfg = cfg.copy(posY = v.toFloat().coerceIn(TEXT_COORD_MIN, TEXT_COORD_MAX))
    }
    if (present(obj, "boxWidth")) {
        val v = numberArg(obj, "boxWidth") ?: return MergeResult(null, "boxWidth must be a finite number")
        cfg = cfg.copy(boxWidth = v.toFloat().coerceIn(TEXT_MIN_BOX_WIDTH, TEXT_MAX_BOX))
    }
    if (present(obj, "boxHeight")) {
        val v = numberArg(obj, "boxHeight") ?: return MergeResult(null, "boxHeight must be a finite number")
        cfg = cfg.copy(boxHeight = v.toFloat().coerceIn(0f, TEXT_MAX_BOX))
    }
    if (present(obj, "rotationDeg")) {
        val v = numberArg(obj, "rotationDeg") ?: return MergeResult(null, "rotationDeg must be a finite number")
        cfg = cfg.copy(rotationDeg = v.toFloat().coerceIn(-TEXT_MAX_ROTATION, TEXT_MAX_ROTATION))
    }
    if (present(obj, "isBold")) {
        cfg = cfg.copy(isBold = boolArg(obj, "isBold") ?: return MergeResult(null, "isBold must be a boolean"))
    }
    if (present(obj, "isItalic")) {
        cfg = cfg.copy(isItalic = boolArg(obj, "isItalic") ?: return MergeResult(null, "isItalic must be a boolean"))
    }
    if (present(obj, "isUnderline")) {
        cfg = cfg.copy(
            isUnderline = boolArg(obj, "isUnderline") ?: return MergeResult(null, "isUnderline must be a boolean"),
        )
    }
    if (present(obj, "isAllCaps")) {
        cfg = cfg.copy(
            isAllCaps = boolArg(obj, "isAllCaps") ?: return MergeResult(null, "isAllCaps must be a boolean"),
        )
    }
    if (present(obj, "snapEnabled")) {
        cfg = cfg.copy(
            snapEnabled = boolArg(obj, "snapEnabled") ?: return MergeResult(null, "snapEnabled must be a boolean"),
        )
    }
    if (present(obj, "isVertical")) {
        cfg = cfg.copy(
            isVertical = boolArg(obj, "isVertical") ?: return MergeResult(null, "isVertical must be a boolean"),
        )
    }
    if (present(obj, "verticalRtl")) {
        cfg = cfg.copy(
            verticalRtl = boolArg(obj, "verticalRtl") ?: return MergeResult(null, "verticalRtl must be a boolean"),
        )
    }

    // 渲染侧的口径兜底 (与 TypographyEngine.createTextPaint / createLayout 的 coerce 一致)
    val fontSize = cfg.fontSize.coerceIn(TEXT_MIN_FONT_SIZE, TEXT_MAX_FONT_SIZE)
    cfg = cfg.copy(
        fontSize = fontSize,
        letterSpacingSp = cfg.letterSpacingSp.coerceIn(-0.2f * fontSize, fontSize),
        lineHeightMultiplier = cfg.lineHeightMultiplier.coerceIn(0.8f, 3.0f),
    )
    return MergeResult(cfg, null)
}

private class ItemPlan(val items: List<TypographyConfig>, val error: String?)

/**
 * 解析写入内容:
 * - `items`: 整层替换 (逐块合并到同 id 的既有块, 无 id 的块新建); `[]` 表示清空该文本图层的全部文字块;
 * - `text` (+ 可选属性): 单块图层的简写, 仅当该层文字块 <= 1 个时可用 (多块必须走 items[], 避免猜错目标块)。
 */
private fun planItems(ctx: PluginHostContext, existing: List<TypographyConfig>): ItemPlan {
    val rawItems = ctx.args.optJSONArray("items")
    if (present(ctx.args, "items") && rawItems == null) {
        return ItemPlan(emptyList(), "items must be an array")
    }
    if (rawItems != null) {
        if (rawItems.length() > TEXT_MAX_ITEMS) {
            return ItemPlan(emptyList(), "too many items (max $TEXT_MAX_ITEMS)")
        }
        val out = ArrayList<TypographyConfig>(rawItems.length())
        for (i in 0 until rawItems.length()) {
            val obj = rawItems.optJSONObject(i) ?: return ItemPlan(emptyList(), "items[$i] must be an object")
            val isNew = !present(obj, "id")
            val base = if (isNew) {
                TypographyConfig()
            } else {
                existing.firstOrNull { it.id == obj.optString("id", "") }
                    ?: return ItemPlan(emptyList(), "items[$i]: unknown item id")
            }
            val merged = mergeItem(base, obj, requireText = isNew)
            merged.error?.let { return ItemPlan(emptyList(), "items[$i]: $it") }
            out.add(merged.cfg ?: return ItemPlan(emptyList(), "items[$i]: cannot merge"))
        }
        return ItemPlan(out, null)
    }

    if (!present(ctx.args, "text")) return ItemPlan(emptyList(), "items or text required")
    if (existing.size > 1) {
        return ItemPlan(emptyList(), "layer has ${existing.size} text items; pass items[] to replace")
    }
    val base = existing.firstOrNull() ?: TypographyConfig()
    // 简写路径只吃文字块字段: layer 这类调用级参数不能混进字段白名单
    val single = JSONObject()
    for (key in ctx.args.keys()) {
        if (key == "layer") continue
        single.put(key, ctx.args.opt(key))
    }
    if (present(single, "id") && single.optString("id", "") != base.id) {
        return ItemPlan(emptyList(), "unknown item id")
    }
    val merged = mergeItem(base, single, requireText = existing.isEmpty())
    merged.error?.let { return ItemPlan(emptyList(), it) }
    val cfg = merged.cfg ?: return ItemPlan(emptyList(), "cannot merge")
    return ItemPlan(listOf(cfg), null)
}

/** 已换好通道序、待印制的位图 (docLeft/docTop 为文档坐标) */
private class RenderedStamp(val bitmap: Bitmap, val left: Int, val top: Int)

private class RenderResult(val stamps: List<RenderedStamp>, val error: String?)

private fun recycleAll(stamps: List<RenderedStamp>) {
    for (s in stamps) {
        runCatching { s.bitmap.recycle() }
    }
}

/**
 * 在工作线程把全部文字块渲染成待印位图 (不进引擎线程, 避免占住笔画/渲染队列)。
 *
 * 任何一块渲染失败 / 超预算 / 全部落在画布外, 都整条失败并回收已渲染的位图 —— 调用方此时不会去清图层。
 */
private fun renderStamps(
    items: List<TypographyConfig>,
    opacity: Double,
    docWidth: Int,
    docHeight: Int,
): RenderResult {
    val stamps = ArrayList<RenderedStamp>(items.size)
    var totalPixels = 0L
    var intersectsCanvas = false
    try {
        for (item in items) {
            val rendered = TypographyEngine.renderToBitmap(item, opacity) ?: continue
            val (textBmp, left, top) = rendered
            if (textBmp.width <= 0 || textBmp.height <= 0 ||
                textBmp.width > TEXT_MAX_RENDER_DIM || textBmp.height > TEXT_MAX_RENDER_DIM
            ) {
                runCatching { textBmp.recycle() }
                recycleAll(stamps)
                return RenderResult(emptyList(), "rendered text is too large")
            }
            totalPixels += textBmp.width.toLong() * textBmp.height.toLong()
            if (totalPixels > TEXT_MAX_TOTAL_PIXELS) {
                runCatching { textBmp.recycle() }
                recycleAll(stamps)
                return RenderResult(emptyList(), "rendered text exceeds the pixel budget")
            }
            val stampBmp = ImageImportHelper.swapRedAndBlueForStamp(textBmp)
            if (stampBmp !== textBmp) runCatching { textBmp.recycle() }
            stamps.add(RenderedStamp(stampBmp, left, top))
            if (left < docWidth && top < docHeight &&
                left + stampBmp.width > 0 && top + stampBmp.height > 0
            ) {
                intersectsCanvas = true
            }
        }
    } catch (_: OutOfMemoryError) {
        recycleAll(stamps)
        return RenderResult(emptyList(), "out of memory")
    }
    if (items.isNotEmpty() && !intersectsCanvas) {
        recycleAll(stamps)
        return RenderResult(emptyList(), "text is outside the canvas")
    }
    return RenderResult(stamps, null)
}

internal val pluginTextMethods: Map<String, PluginHostHandler> = mapOf(

    // 读文本图层内容与可读属性 (layer 缺省 = 当前图层); 非文本图层明确报错
    "text.get" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        textBlockReason(ctx)?.let { return@to PluginHostBridge.error(it) }
        val target = resolveTarget(ctx)
            ?: return@to PluginHostBridge.error("layer index out of range (or layer mirror out of sync)")
        val mirrorResult = readTextMirror(ctx, target.layerId, "text.get")
        mirrorResult.error?.let { return@to it }
        val mirror = mirrorResult.mirror ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        val items = mirror.items ?: return@to PluginHostBridge.error("not a text layer")
        // 镜像可能已过期 (图层被协同/脚本/用户删掉): 按 layerId 回引擎复核一次
        val exists = ctx.vm.engineSync(timeoutMs = TEXT_OP_TIMEOUT_MS) {
            layerIndexById(target.layerId) >= 0
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!exists) return@to PluginHostBridge.error("layer not found")
        val arr = JSONArray()
        for (item in items) {
            val obj = item.toJsonObject()
            // 不下发 fontPath: 那是应用沙盒里的绝对路径
            obj.remove("fontPath")
            arr.put(obj)
        }
        PluginHostBridge.ok(
            JSONObject()
                .put("layer", target.index)
                .put("layerId", target.layerId)
                .put("editing", mirror.editing)
                .put("items", arr),
        )
    },

    // 整层替换文本内容 (items[] 或单块简写 text); 清空全部文字块用 items: []
    "text.set" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        textBlockReason(ctx)?.let { return@to PluginHostBridge.error(it) }
        val target = resolveTarget(ctx)
            ?: return@to PluginHostBridge.error("layer index out of range (or layer mirror out of sync)")
        if (!ctx.layerEditable(target.index)) return@to ctx.notEditable()
        val mirrorResult = readTextMirror(ctx, target.layerId, "text.set")
        mirrorResult.error?.let { return@to it }
        val mirror = mirrorResult.mirror ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        val existing = mirror.items ?: return@to PluginHostBridge.error("not a text layer")
        if (mirror.editing) return@to PluginHostBridge.error("text layer is being edited on the canvas")
        if (mirror.strokeActive) return@to PluginHostBridge.error("stroke in progress")
        val plan = planItems(ctx, existing)
        plan.error?.let { return@to PluginHostBridge.error(it) }
        val items = plan.items

        // 先渲染: 失败则一个像素都不动 (不允许"清空了却没印上去"的半更新)
        val rendered = renderStamps(items, mirror.opacity, ctx.snap.docWidth, ctx.snap.docHeight)
        rendered.error?.let { return@to PluginHostBridge.error(it) }
        val stamps = rendered.stamps

        var committed = false
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = TEXT_OP_TIMEOUT_MS,
            afterMain = ctx.guardedAfterMain("text.set") {
                if (!committed) return@guardedAfterMain
                val vm = ctx.vm
                vm.activeTextLayers = if (items.isEmpty()) {
                    vm.activeTextLayers - target.layerId
                } else {
                    vm.activeTextLayers + (target.layerId to items)
                }
                // 整层清空等于解除文字绑定: 与 UI 的 deleteTextItem 同口径, 释放被锁定的文本工具
                if (items.isEmpty()) vm.syncTextLayerToolLockState()
                vm.notifyLayerChanged(forceThumbs = true, pixelChanged = true)
                PluginEvents.post("text.changed", target.layerId.toString())
            },
        ) {
            if (textSessionBusyLive(ctx)) {
                failure = "filter session active"
                return@engineSync false
            }
            val index = layerIndexById(target.layerId)
            if (index < 0) {
                failure = "layer not found"
                return@engineSync false
            }
            if (!engineLayerEditable(index)) {
                failure = "layer not editable by engine (group/background/locked/adjustment)"
                return@engineSync false
            }
            // 与 commitTypographyToCanvas 同路径: 切到目标层 → 清空静态位图 → 逐块印制 → 还原当前层
            val previous = ReverieCoreBridge.currentLayerIndex()
            ReverieCoreBridge.setCurrentLayer(index)
            ReverieCoreBridge.clearLayer(index)
            for (s in stamps) ReverieCoreBridge.stampBitmap(s.left, s.top, s.bitmap)
            ReverieCoreBridge.setCurrentLayer(previous)
            committed = true
            true
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        // 引擎 op 已结束 (latch 已 countDown) 才回收位图; 超时路径在上面直接 return, 不回收
        recycleAll(stamps)
        if (!committed || !done) return@to PluginHostBridge.error(failure ?: "cannot write text layer")
        PluginHostBridge.ok(
            JSONObject()
                .put("layer", target.index)
                .put("layerId", target.layerId)
                .put("items", items.size),
        )
    },
)
