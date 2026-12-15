/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostLayerStamp.kt - 大画布局部贴图写入 (layers.stampImage)
 *
 * pixels.write 受文档总像素 4M 上限约束, 在 A4 300dpi / 3K / 4K 等常见大画布上无法写入
 * 哪怕一张 1024x1024 的局部图。本域只限制单张贴图自身 <= 2048x2048 (编码 <= 16 MiB),
 * 复用引擎既有 stampBitmap (单次 KisTransaction, 自带单步撤销), 不限制画布总像素。
 *
 * 输入: Base64 的 PNG/WebP (`data`) 或本插件 workspace key (`workspace`), 二选一; 解码与
 * workspace 读取在工作线程完成。目标层缺省为当前层, 可用 `index` 指定; 非当前层时在引擎
 * op 内临时切换并在 finally 还原, 不给用户留下当前层被改的副作用。
 *
 * 安全与一致性边界:
 * - 先按快照校验会话态与目标层, 再在引擎 op 内复核 layerId / 可编辑性 / 协同门与实时会话;
 * - 拒绝蒙版层 (引擎的当前绘制设备会落到 mask 设备) 与不可编辑层 (组/背景/锁定/调整层);
 * - 写入后按 undoCount 差值复核恰好一步, 不符则回滚本次推入的撤销步;
 * - 位图只在 engineSync 正常返回后回收; 超时路径不回收, 防止引擎仍在读取时 use-after-free.
 */
package com.reverie.paint.core.plugin

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.reverie.paint.core.ImageImportHelper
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
import com.reverie.paint.model.plugin.PLUGIN_STAMP_IMAGE_BASE64_MAX_CHARS
import com.reverie.paint.model.plugin.PLUGIN_STAMP_IMAGE_MAX_BYTES
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.pluginStampImageIntersectsCanvas
import com.reverie.paint.model.plugin.validatePluginStampImageBytes
import com.reverie.paint.model.plugin.validatePluginStampImageDimensions
import org.json.JSONObject
import kotlin.math.floor

private const val STAMP_OP_TIMEOUT_MS = 8_000L

/** 引擎 op 内复核会话/协同/笔画状态的主线程等待预算 */
private const val STAMP_SESSION_RECHECK_TIMEOUT_MS = 250L

private class StampTarget(val index: Int, val id: Long, val error: String?)

private class StampNumber(val value: Int, val error: String?)

private class StampLoad(val bytes: ByteArray?, val error: String?)

private class StampBitmapResult(val bitmap: Bitmap?, val error: String?)

private fun stampIntArg(obj: JSONObject, key: String): StampNumber {
    if (!obj.has(key) || obj.isNull(key)) return StampNumber(0, null)
    val raw = obj.opt(key) as? Number ?: return StampNumber(0, "$key must be a number")
    val d = raw.toDouble()
    if (!d.isFinite() || d != floor(d) ||
        d < Int.MIN_VALUE.toDouble() || d > Int.MAX_VALUE.toDouble()
    ) {
        return StampNumber(0, "$key must be a finite integer")
    }
    return StampNumber(d.toInt(), null)
}

private fun resolveStampTarget(ctx: PluginHostContext): StampTarget {
    val index = if (!ctx.args.has("index") || ctx.args.isNull("index")) {
        ctx.snap.currentLayerIndex
    } else {
        val raw = ctx.args.opt("index") as? Number
            ?: return StampTarget(-1, 0L, PluginHostBridge.error("index must be a number"))
        val d = raw.toDouble()
        if (!d.isFinite() || d != floor(d) || d < 0.0 || d > Int.MAX_VALUE.toDouble()) {
            return StampTarget(-1, 0L, PluginHostBridge.error("index must be a non-negative integer"))
        }
        d.toInt()
    }
    if (index < 0) return StampTarget(-1, 0L, PluginHostBridge.error("layer index out of range"))
    val count = ctx.vm.engineSync { ReverieCoreBridge.layerCount() }
        ?: return StampTarget(-1, 0L, ctx.vm.pluginSyncFailure("engine timeout"))
    if (index !in 0 until count) {
        return StampTarget(-1, 0L, PluginHostBridge.error("layer index out of range"))
    }
    if (!ctx.layerEditable(index)) return StampTarget(-1, 0L, ctx.notEditable())
    val mirror = ctx.snap.layers.getOrNull(index)
        ?: return StampTarget(-1, 0L, PluginHostBridge.error("layer mirror out of sync"))
    if (mirror.id == 0L) return StampTarget(-1, 0L, PluginHostBridge.error("layer mirror out of sync"))
    // 蒙版层: 引擎 currentPaintDevice 会落到蒙版设备, 且没有普通绘制层的合成语义
    if (LayerNodeType.isMask(mirror.nodeType)) {
        return StampTarget(-1, 0L, PluginHostBridge.error("mask layers are not supported"))
    }
    return StampTarget(index, mirror.id, null)
}

/** 与 fill.gradient 同口径的活状态复核; 读不到主线程状态一律按"会话在途"拒绝 */
private fun stampSessionBusyLive(ctx: PluginHostContext, index: Int): Boolean {
    val clear = ctx.vm.mainRead(timeoutMs = STAMP_SESSION_RECHECK_TIMEOUT_MS) {
        val vm = ctx.vm
        if (vm.pluginFilterSession != null) return@mainRead false
        if (vm.isFilterAdjustActive) return@mainRead false
        if (vm.isHistoryBlockedByTransform) return@mainRead false
        if (vm.liveTolSessionActive) return@mainRead false
        if (vm.isStrokeSessionActive || vm.activeStrokeToolOverride != null) return@mainRead false
        if (ctx.snap.collabActive && !vm.ensureCollabLayerEditable(index, showToast = false)) {
            return@mainRead false
        }
        true
    }
    return clear != true
}

/** 引擎侧只读可编辑性复核 (与 ReverieCore::isLayerEditable 同口径, 不含蒙版判断) */
private fun stampEngineEditable(index: Int): Boolean =
    !ReverieCoreBridge.layerIsGroup(index) &&
        !ReverieCoreBridge.layerBackground(index) &&
        !ReverieCoreBridge.layerLocked(index) &&
        ReverieCoreBridge.getAdjustmentLayerConfig(index).isBlank()

/** 把本次调用推入的撤销步全部撤回 (引擎 op 串行, delta 步全部属于本次调用) */
private fun stampRollbackUndoSteps(steps: Int) {
    var remaining = steps
    while (remaining > 0 && ReverieCoreBridge.canUndo()) {
        ReverieCoreBridge.undo()
        remaining--
    }
}

private fun loadStampBytes(ctx: PluginHostContext): StampLoad {
    val hasData = ctx.args.has("data") && !ctx.args.isNull("data")
    val hasWorkspace = ctx.args.has("workspace") && !ctx.args.isNull("workspace")
    if (hasData == hasWorkspace) {
        return StampLoad(
            null,
            PluginHostBridge.error("provide exactly one of data (base64 PNG/WebP) or workspace"),
        )
    }

    if (hasData) {
        val encoded = ctx.args.opt("data") as? String
            ?: return StampLoad(null, PluginHostBridge.error("data must be a base64 string"))
        if (encoded.isEmpty()) return StampLoad(null, PluginHostBridge.error("image data is empty"))
        if (encoded.length > PLUGIN_STAMP_IMAGE_BASE64_MAX_CHARS) {
            return StampLoad(null, PluginHostBridge.error("image data too large"))
        }
        val bytes = try {
            Base64.decode(encoded, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            return StampLoad(null, PluginHostBridge.error("data is not valid base64"))
        } catch (_: OutOfMemoryError) {
            return StampLoad(null, PluginHostBridge.error("out of memory"))
        }
        validatePluginStampImageBytes(bytes)?.let { return StampLoad(null, PluginHostBridge.error(it)) }
        return StampLoad(bytes, null)
    }

    PluginWorkspace.guard(ctx)?.let { return StampLoad(null, it) }
    val plugin = PluginWorkspace.pluginOf(ctx)
        ?: return StampLoad(null, PluginHostBridge.error("unknown plugin"))
    val key = (ctx.args.opt("workspace") as? String)?.trim().orEmpty()
    if (key.isEmpty()) return StampLoad(null, PluginHostBridge.error("workspace key required"))
    val env = try {
        JSONObject(PluginWorkspace.get(ctx.vm, plugin, key, 0L, PLUGIN_STAMP_IMAGE_MAX_BYTES))
    } catch (_: OutOfMemoryError) {
        return StampLoad(null, PluginHostBridge.error("out of memory"))
    } catch (_: Throwable) {
        return StampLoad(null, PluginHostBridge.error("workspace read failed"))
    }
    if (!env.optBoolean("ok", false)) {
        val message = env.optString("error", "workspace read failed").ifBlank { "workspace read failed" }
        return StampLoad(null, PluginHostBridge.error(message))
    }
    val value = env.optJSONObject("value")
        ?: return StampLoad(null, PluginHostBridge.error("workspace read failed"))
    if (!value.optBoolean("eof", false)) {
        return StampLoad(
            null,
            PluginHostBridge.error("workspace image too large (max $PLUGIN_STAMP_IMAGE_MAX_BYTES bytes)"),
        )
    }
    val bytes = try {
        Base64.decode(value.optString("data", ""), Base64.DEFAULT)
    } catch (_: IllegalArgumentException) {
        return StampLoad(null, PluginHostBridge.error("workspace image is not valid base64"))
    } catch (_: OutOfMemoryError) {
        return StampLoad(null, PluginHostBridge.error("out of memory"))
    }
    validatePluginStampImageBytes(bytes)?.let { return StampLoad(null, PluginHostBridge.error(it)) }
    return StampLoad(bytes, null)
}

private fun decodeStampBitmap(bytes: ByteArray): StampBitmapResult {
    var source: Bitmap? = null
    try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        validatePluginStampImageDimensions(bounds.outWidth, bounds.outHeight)?.let {
            return StampBitmapResult(null, PluginHostBridge.error(it))
        }
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
        }
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: return StampBitmapResult(null, PluginHostBridge.error("cannot decode PNG/WebP image"))
        source = ImageImportHelper.ensureArgb8888(raw)
        val swapped = ImageImportHelper.swapRedAndBlueForStamp(source)
        if (swapped !== source) {
            source.recycle()
            source = null
        }
        return StampBitmapResult(swapped, null)
    } catch (_: OutOfMemoryError) {
        source?.let { runCatching { it.recycle() } }
        return StampBitmapResult(null, PluginHostBridge.error("out of memory"))
    } catch (_: Throwable) {
        source?.let { runCatching { it.recycle() } }
        return StampBitmapResult(null, PluginHostBridge.error("cannot decode PNG/WebP image"))
    }
}

internal val pluginLayerStampMethods: Map<String, PluginHostHandler> = mapOf(

    // 大画布局部贴图: PNG/WebP -> 目标图层原位合成 (单步撤销), 只限制单张贴图尺寸
    "layers.stampImage" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) {
            return@to ctx.denied(PluginPermission.LAYER_WRITE)
        }
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        // workspace 读取与 PNG/WebP 解码都是阻塞操作, 主线程调用会 ANR
        if (isMainThread()) {
            return@to PluginHostBridge.error("layers.stampImage must be called off the main thread")
        }
        val xArg = stampIntArg(ctx.args, "x")
        xArg.error?.let { return@to PluginHostBridge.error(it) }
        val yArg = stampIntArg(ctx.args, "y")
        yArg.error?.let { return@to PluginHostBridge.error(it) }
        val x = xArg.value
        val y = yArg.value
        val docW = ctx.snap.docWidth
        val docH = ctx.snap.docHeight
        if (docW <= 0 || docH <= 0) return@to PluginHostBridge.error("no active document")

        val target = resolveStampTarget(ctx)
        target.error?.let { return@to it }
        val index = target.index

        val load = loadStampBytes(ctx)
        load.error?.let { return@to it }
        val bytes = load.bytes ?: return@to PluginHostBridge.error("image data is empty")
        val decoded = decodeStampBitmap(bytes)
        decoded.error?.let { return@to it }
        val bitmap = decoded.bitmap
            ?: return@to PluginHostBridge.error("cannot decode PNG/WebP image")
        val stampWidth = bitmap.width
        val stampHeight = bitmap.height
        if (!pluginStampImageIntersectsCanvas(docW, docH, x, y, stampWidth, stampHeight)) {
            bitmap.recycle()
            return@to PluginHostBridge.error("image is outside the canvas")
        }

        var applied = false
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = STAMP_OP_TIMEOUT_MS,
            afterMain = ctx.guardedAfterMain("layers.stampImage") {
                if (!applied) return@guardedAfterMain
                ctx.vm.notifyLayerChanged(forceThumbs = true, pixelChanged = true)
                ctx.vm.refreshUndoCounts()
            },
        ) {
            if (stampSessionBusyLive(ctx, index)) {
                failure = "filter session active"
                return@engineSync false
            }
            if (ReverieCoreBridge.filterPreviewActive()) {
                failure = "filter session active"
                return@engineSync false
            }
            if (ReverieCoreBridge.layerId(index) != target.id) {
                failure = "layer order changed during call"
                return@engineSync false
            }
            if (!stampEngineEditable(index)) {
                failure = "layer not editable by engine (group/background/locked/adjustment)"
                return@engineSync false
            }
            val before = ReverieCoreBridge.undoCount()
            val prev = ReverieCoreBridge.currentLayerIndex()
            try {
                ReverieCoreBridge.setCurrentLayer(index)
                if (ReverieCoreBridge.currentLayerIndex() != index) {
                    failure = "cannot target layer $index"
                } else {
                    ReverieCoreBridge.stampBitmap(x, y, bitmap)
                }
            } finally {
                if (ReverieCoreBridge.currentLayerIndex() != prev) {
                    ReverieCoreBridge.setCurrentLayer(prev)
                }
            }
            if (failure != null) return@engineSync false
            val delta = ReverieCoreBridge.undoCount() - before
            if (delta != 1) {
                stampRollbackUndoSteps(delta)
                failure = if (delta <= 0) {
                    "engine wrote nothing (layer not paintable)"
                } else {
                    "unexpected undo steps ($delta), rolled back"
                }
                return@engineSync false
            }
            applied = true
            true
        }
        if (done == null) {
            // 引擎超时后可能仍在读取该位图: 放弃 recycle, 交由 GC
            return@to ctx.vm.pluginSyncFailure("engine timeout")
        }
        bitmap.recycle()
        if (!done) return@to PluginHostBridge.error(failure ?: "cannot stamp image")
        PluginHostBridge.ok(
            JSONObject()
                .put("index", index)
                .put("x", x)
                .put("y", y)
                .put("width", stampWidth)
                .put("height", stampHeight),
        )
    },
)
