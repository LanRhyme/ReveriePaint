/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostTransform.kt - 变换家族与按颜色选区 (transform.perspective / transform.warp / selection.color.*)
 *
 * 变换直接走引擎 applyPerspectiveTransformLayers / applyWarpMeshTransformLayers: 两者各自把每个目标设备的
 * KisTransaction 收成一条 ReverieCompositeCommand 推入撤销栈 (ReverieCoreTransform.cpp), 天然就是**单步撤销**,
 * 因此与既有 layers.transform 同口径, 不再外包 beginUndoMacro/endUndoMacro (再包一层只会多一个空宏步)。
 * 目标层筛选 (组/背景/锁定/调整层/克隆层/蒙版类型) 由引擎 collectTransformTargets 兜底, 落空时返回 false。
 *
 * 液化 (liquifyBegin / liquifyAt / liquifyDabs / liquifyEnd / liquifyCancel) **不暴露**:
 * 引擎侧由 m_liquifyTxnActive 独占一段手势事务, 预览由 GPU 覆盖层 (LiquifyGpuPreview / LiquifyGlesPreview) 与
 * liquifyPresentation 按手势代号驱动, 物化队列还要按帧调 liquifyMaterializeTick 推进。
 * 插件一次性调用会与用户正在进行的拖拽抢同一事务 (liquifyBegin 撞上在途手势会静默 no-op, 随后插件的
 * liquifyEnd 反而把用户的手势提交掉), 也会留下无人收口的预览覆盖层, 故不做一次性封装。
 *
 * 按颜色选区走引擎 selectContiguousAt / selectSimilarAt (各自 pushUndoCommand 一步撤销), 镜像刷新与
 * selection.load 同源: 叠加位图与轮廓在引擎线程一并捕获, 主线程只做赋值, 不 notify 图层变更。
 *
 * 恒等变换 (审查修复): applyPerspectiveTransformLayers 在 quadToQuad 得到单位矩阵时**直接 return true**,
 * 既不写像素也不推撤销。宿主若按"返回值 = 写过像素"去 notifyLayerChanged(pixelChanged = true), 就会把
 * 一个字节都没变的文档标脏 (拉起自动保存 / 延时摄影 / 缩略图重刷)。因此:
 *  - source 显式给出时宿主可以精确判定恒等 (目标四角 == 源矩形四角, 顺序一致), 直接短路: 不进引擎、不标脏,
 *    返回 {applied: 0, noop: true};
 *  - source 缺省时源矩形由引擎按目标内容并集推导, 宿主无从得知, 只能照旧走引擎 (见交付说明的残留项)。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.buildSelectionOverlayLocked
import com.reverie.paint.core.discardTransientTransformSelection
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.notifyLayerChanged
import com.reverie.paint.core.pluginGeometryBlockReason
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.refreshDisplay
import com.reverie.paint.core.refreshSelection
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

/** 形变/选区都是整幅运算, 沿用像素与几何操作的 8s 引擎等待预算 */
private const val TRANSFORM_OP_TIMEOUT_MS = 8_000L
private const val SELECTION_OP_TIMEOUT_MS = 8_000L

/** 单次调用的图层索引个数上限 (与分发层 layers.group / filter.apply 的 PLUGIN_INDICES_MAX 同口径) */
private const val TRANSFORM_INDICES_MAX = 64

/**
 * 网格形变点数上限。
 *
 * 引擎 KisWarpTransformWorker 以 pixelPrecision=8 在源包围盒上铺网格, 每个网格顶点都要跑一遍
 * O(点数) 的 MLS 刚体变换 (三次遍历 + pow)。文档上限 4M px 时约 6.6 万个网格顶点, 256 点约 5e7 次
 * 内层迭代 (秒级内), 再翻 4 倍就会顶穿 8s 同步桥预算并把引擎线程长时间占死。
 * UI 的扭曲工具固定 4x4=16 点, 这里给到 16 倍密度。
 */
private const val WARP_MESH_POINTS_MIN = 4
private const val WARP_MESH_POINTS_MAX = 256

/** 按颜色选区数值范围: 与 UI 选区面板的钳制口径一致 (引擎侧另有 qBound 兜底, 这里只是提前收敛)。
 *  selectSimilarAt 的 tolerance 引擎不钳制, 容差平方溢出成负数会让整幅掩码落空, 必须在这里收住。 */
private const val SELECTION_TOLERANCE_MIN = 1
private const val SELECTION_TOLERANCE_MAX = 100
private const val SELECTION_TOLERANCE_DEFAULT = 24
private const val SELECTION_EXPAND_MIN = -64
private const val SELECTION_EXPAND_MAX = 64
private const val SELECTION_FEATHER_MAX = 32
private const val SELECTION_CLOSE_GAP_MAX = 32
private const val SELECTION_SMOOTH_MAX = 16

/** 坐标允许越出画布的余量 = 该轴边长的一半, 形变结果包围盒最多膨胀到 2x2 倍文档面积 */
private fun coordSlack(extent: Int): Double = extent.coerceAtLeast(1).toDouble() * 0.5

private fun clampCoord(value: Double, extent: Int): Double {
    val slack = coordSlack(extent)
    return value.coerceIn(-slack, extent.toDouble() + slack)
}

/**
 * 解析目标图层: `indices` 优先, 其次 `index`, 都缺省取当前层。
 * 返回 null 表示参数本身不合法 (空 / 负数 / 超上限)。
 */
private fun resolveTargets(ctx: PluginHostContext): IntArray? {
    val arr = ctx.args.optJSONArray("indices")
    val list = when {
        arr != null -> (0 until arr.length()).map { arr.optInt(it, -1) }
        ctx.args.has("index") -> listOf(ctx.args.optInt("index", -1))
        else -> listOf(ctx.snap.currentLayerIndex)
    }.distinct()
    if (list.isEmpty() || list.size > TRANSFORM_INDICES_MAX) return null
    if (list.any { it < 0 }) return null
    return list.toIntArray()
}

/** 解析 [[x,y], ...] 点列; 结构不符或出现非有限数值时返回 null */
private fun parsePointList(raw: JSONArray?): Pair<DoubleArray, DoubleArray>? {
    if (raw == null) return null
    val n = raw.length()
    if (n <= 0) return null
    val xs = DoubleArray(n)
    val ys = DoubleArray(n)
    for (i in 0 until n) {
        val p = raw.optJSONArray(i) ?: return null
        if (p.length() != 2) return null
        val x = p.optDouble(0, Double.NaN)
        val y = p.optDouble(1, Double.NaN)
        if (!x.isFinite() || !y.isFinite()) return null
        xs[i] = x
        ys[i] = y
    }
    return xs to ys
}

/**
 * 解析可选的源矩形 `{x, y, width, height}`; 缺省返回全 0 ——
 * 引擎在 origW/origH <= 0 时按目标内容并集自动推导, 与 UI 的 contentBounds 语义一致。
 */
private fun parseSourceRect(ctx: PluginHostContext): DoubleArray? {
    val obj = ctx.args.optJSONObject("source") ?: return doubleArrayOf(0.0, 0.0, 0.0, 0.0)
    val x = obj.optDouble("x", Double.NaN)
    val y = obj.optDouble("y", Double.NaN)
    val w = obj.optDouble("width", Double.NaN)
    val h = obj.optDouble("height", Double.NaN)
    if (!x.isFinite() || !y.isFinite() || !w.isFinite() || !h.isFinite()) return null
    if (w <= 0.0 || h <= 0.0) return null
    return doubleArrayOf(x, y, w, h)
}

private fun clampPoints(xs: DoubleArray, ys: DoubleArray, ctx: PluginHostContext) {
    for (i in xs.indices) {
        xs[i] = clampCoord(xs[i], ctx.snap.docWidth)
        ys[i] = clampCoord(ys[i], ctx.snap.docHeight)
    }
}

private fun clampSourceRect(src: DoubleArray, ctx: PluginHostContext) {
    if (src[2] <= 0.0 || src[3] <= 0.0) return
    src[0] = clampCoord(src[0], ctx.snap.docWidth)
    src[1] = clampCoord(src[1], ctx.snap.docHeight)
    src[2] = src[2].coerceIn(1.0, ctx.snap.docWidth.coerceAtLeast(1).toDouble() * 2.0)
    src[3] = src[3].coerceIn(1.0, ctx.snap.docHeight.coerceAtLeast(1).toDouble() * 2.0)
}

/**
 * 恒等判定: 目标四角与源矩形四角逐点相同 (顺序与引擎 srcQuad 一致) 时 quadToQuad 得到单位矩阵,
 * 引擎会直接 return true 而**不写像素不推撤销**。
 *
 * 源矩形由引擎推导 (width/height <= 0) 时宿主不知道 srcQuad, 一律返回 false (不猜)。
 */
private fun isIdentityQuad(xs: DoubleArray, ys: DoubleArray, src: DoubleArray): Boolean {
    if (src[2] <= 0.0 || src[3] <= 0.0) return false
    val x0 = src[0]
    val y0 = src[1]
    val x1 = src[0] + src[2]
    val y1 = src[1] + src[3]
    return xs[0] == x0 && ys[0] == y0 &&
        xs[1] == x1 && ys[1] == y0 &&
        xs[2] == x1 && ys[2] == y1 &&
        xs[3] == x0 && ys[3] == y1
}

/** 引擎层数: null 表示同步桥失败 (超时/令牌过期), 与"索引越界"区分开 */
private fun resolveLayerCount(ctx: PluginHostContext): Int? =
    ctx.vm.engineSync { ReverieCoreBridge.layerCount() }

/** 变换家族共用的前置校验结果: 索引有效时 [indices] 非空, 否则 [error] 是完整错误信封 */
private class TransformTargets(val indices: IntArray?, val error: String?, val ids: List<Long> = emptyList())

/** 变换家族共用的前置校验: 目标层索引 + 协同可编辑性 (会话门控由调用方先判) */
private fun checkTransformTargets(ctx: PluginHostContext): TransformTargets {
    val indices = resolveTargets(ctx)
        ?: return TransformTargets(
            null,
            PluginHostBridge.error(
                "invalid index/indices (non-negative, at most $TRANSFORM_INDICES_MAX entries)",
            ),
        )
    val count = resolveLayerCount(ctx)
        ?: return TransformTargets(null, ctx.vm.pluginSyncFailure("engine timeout"))
    if (indices.any { it !in 0 until count }) {
        return TransformTargets(null, PluginHostBridge.error("layer index out of range"))
    }
    for (i in indices) {
        if (!ctx.layerEditable(i)) return TransformTargets(null, ctx.notEditable())
    }
    // 协同门是在快照下标上做的, 真正写入在另一个 op 里: 记下 layerId, op 内复核下标没被重排
    val ids = indices.map { ctx.snap.layers.getOrNull(it)?.id ?: 0L }
    if (ids.any { it == 0L }) return TransformTargets(null, PluginHostBridge.error("layer mirror out of sync"))
    return TransformTargets(indices, null, ids)
}

internal val pluginTransformMethods: Map<String, PluginHostHandler> = mapOf(

    // 透视变换: 把源矩形四角映射到 corners 指定的四个目标点
    "transform.perspective" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val cornersRaw = ctx.args.optJSONArray("corners")
            ?: return@to PluginHostBridge.error("corners required ([[x,y] x 4])")
        if (cornersRaw.length() != 4) {
            return@to PluginHostBridge.error("corners must contain exactly 4 points")
        }
        val quad = parsePointList(cornersRaw)
            ?: return@to PluginHostBridge.error("corners must be [[x,y] x 4] with finite numbers")
        val src = parseSourceRect(ctx)
            ?: return@to PluginHostBridge.error("source must be {x, y, width>0, height>0} with finite numbers")
        clampPoints(quad.first, quad.second, ctx)
        clampSourceRect(src, ctx)
        val targets = checkTransformTargets(ctx)
        val targetIds = targets.ids
        val gateError = targets.error
        if (gateError != null) return@to gateError
        val indices = targets.indices ?: return@to PluginHostBridge.error("invalid index/indices")
        val xs = quad.first
        val ys = quad.second
        // 恒等变换: 引擎会 return true 但一个像素都没写, 这里直接短路 —— 不进引擎、不标脏、不推撤销
        if (isIdentityQuad(xs, ys, src)) {
            return@to PluginHostBridge.ok(JSONObject().put("applied", 0).put("noop", true))
        }
        // 引擎没写出任何像素时不得标脏文档 / 刷缩略图: 用闭包内标志把 afterMain 也一起门住
        var wrote = false
        var hadSelection = false
        var reordered = false
        val applied = ctx.vm.engineSync(
            notify = false,
            timeoutMs = TRANSFORM_OP_TIMEOUT_MS,
            afterMain = ctx.guardedAfterMain("transform.perspective") {
                if (wrote) {
                    ctx.vm.notifyLayerChanged(pixelChanged = true)
                    // 有选区时引擎会连带形变选区掩码, 蚂蚁线必须重取, 否则停在旧几何上
                    if (hadSelection) ctx.vm.refreshSelection()
                }
            },
        ) {
            // 协同门与可编辑性都是在快照下标上做的: 复核下标仍指向同一批图层
            if (indices.indices.any { ReverieCoreBridge.layerId(indices[it]) != targetIds[it] }) {
                reordered = true
                wrote = false
                return@engineSync false
            }
            hadSelection = ReverieCoreBridge.hasSelection()
            val ok = ReverieCoreBridge.applyPerspectiveTransformLayers(
                indices,
                xs[0], ys[0],
                xs[1], ys[1],
                xs[2], ys[2],
                xs[3], ys[3],
                src[0], src[1], src[2], src[3],
            )
            wrote = ok
            ok
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (reordered) return@to PluginHostBridge.error("layer order changed during call")
        if (!applied) {
            return@to PluginHostBridge.error(
                "perspective transform rejected by engine " +
                    "(no editable target / degenerate quad / nothing written)",
            )
        }
        PluginHostBridge.ok(JSONObject().put("applied", indices.size))
    },

    // 网格扭曲: MLS 刚体变换, orig/next 点数必须一致且 >= 4
    "transform.warp" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val mesh = ctx.args.optJSONObject("mesh")
            ?: return@to PluginHostBridge.error("mesh required ({orig:[[x,y]...], next:[[x,y]...]})")
        val origRaw = mesh.optJSONArray("orig")
        val nextRaw = mesh.optJSONArray("next")
        if (origRaw == null || nextRaw == null) {
            return@to PluginHostBridge.error("mesh.orig and mesh.next are required")
        }
        if (origRaw.length() != nextRaw.length()) {
            return@to PluginHostBridge.error("mesh.orig and mesh.next must have the same point count")
        }
        val count = origRaw.length()
        if (count < WARP_MESH_POINTS_MIN || count > WARP_MESH_POINTS_MAX) {
            return@to PluginHostBridge.error(
                "mesh point count must be $WARP_MESH_POINTS_MIN..$WARP_MESH_POINTS_MAX",
            )
        }
        val orig = parsePointList(origRaw)
            ?: return@to PluginHostBridge.error("mesh.orig must be [[x,y]...] with finite numbers")
        val next = parsePointList(nextRaw)
            ?: return@to PluginHostBridge.error("mesh.next must be [[x,y]...] with finite numbers")
        val src = parseSourceRect(ctx)
            ?: return@to PluginHostBridge.error("source must be {x, y, width>0, height>0} with finite numbers")
        clampPoints(orig.first, orig.second, ctx)
        clampPoints(next.first, next.second, ctx)
        clampSourceRect(src, ctx)
        val targets = checkTransformTargets(ctx)
        val targetIds = targets.ids
        val gateError = targets.error
        if (gateError != null) return@to gateError
        val indices = targets.indices ?: return@to PluginHostBridge.error("invalid index/indices")
        var wrote = false
        var hadSelection = false
        var reordered = false
        // count 必须与四个数组的真实长度一致: JNI 层按 count 直接读数组, 不做越界校验
        val applied = ctx.vm.engineSync(
            notify = false,
            timeoutMs = TRANSFORM_OP_TIMEOUT_MS,
            afterMain = ctx.guardedAfterMain("transform.warp") {
                if (wrote) {
                    ctx.vm.notifyLayerChanged(pixelChanged = true)
                    if (hadSelection) ctx.vm.refreshSelection()
                }
            },
        ) {
            // 协同门与可编辑性都是在快照下标上做的: 复核下标仍指向同一批图层
            if (indices.indices.any { ReverieCoreBridge.layerId(indices[it]) != targetIds[it] }) {
                reordered = true
                wrote = false
                return@engineSync false
            }
            hadSelection = ReverieCoreBridge.hasSelection()
            val ok = ReverieCoreBridge.applyWarpMeshTransformLayers(
                indices,
                orig.first, orig.second,
                next.first, next.second,
                count,
                src[0], src[1], src[2], src[3],
            )
            wrote = ok
            ok
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (reordered) return@to PluginHostBridge.error("layer order changed during call")
        if (!applied) {
            return@to PluginHostBridge.error(
                "warp transform rejected by engine " +
                    "(no editable target / degenerate mesh / nothing written)",
            )
        }
        PluginHostBridge.ok(JSONObject().put("applied", indices.size).put("points", count))
    },

    // 魔棒: 从 (x, y) 出发的连通区域按颜色容差建选区
    "selection.color.contiguous" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.SELECTION_WRITE)) return@to ctx.denied(PluginPermission.SELECTION_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val x = ctx.args.optInt("x", Int.MIN_VALUE)
        val y = ctx.args.optInt("y", Int.MIN_VALUE)
        if (x < 0 || y < 0 || x >= ctx.snap.docWidth || y >= ctx.snap.docHeight) {
            return@to PluginHostBridge.error("point out of document bounds")
        }
        val tolerance = ctx.args
            .optInt("tolerance", SELECTION_TOLERANCE_DEFAULT)
            .coerceIn(SELECTION_TOLERANCE_MIN, SELECTION_TOLERANCE_MAX)
        val sampleMerged = ctx.args.optBoolean("sampleMerged", true)
        val expand = ctx.args.optInt("expand", 0).coerceIn(SELECTION_EXPAND_MIN, SELECTION_EXPAND_MAX)
        val feather = ctx.args.optInt("feather", 0).coerceIn(0, SELECTION_FEATHER_MAX)
        val closeGap = ctx.args.optInt("closeGap", 4).coerceIn(0, SELECTION_CLOSE_GAP_MAX)
        val smooth = ctx.args.optInt("smooth", 0).coerceIn(0, SELECTION_SMOOTH_MAX)
        var applied = false
        var outOfBounds = false
        var overlay: android.graphics.Bitmap? = null
        var outline: androidx.compose.ui.graphics.Path? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = SELECTION_OP_TIMEOUT_MS,
            afterMain = ctx.guardedAfterMain("selection.color.contiguous") {
                if (applied) {
                    ctx.vm.hasSelection = overlay != null
                    ctx.vm.selectionOverlayBitmap = overlay
                    ctx.vm.selectionOutlinePath = outline
                    // 与 UI 魔棒同口径: 变换工具留下的临时暂存选区要丢弃, 否则"撤销变换选区"会还原出过期选区。
                    // 必须等引擎确认成功之后再丢: 选区操作失败时用户的暂存选区不可恢复
                    ctx.vm.discardTransientTransformSelection()
                    PluginEvents.post("selection.changed")
                }
            },
        ) {
            // 快照里的文档尺寸可能滞后于引擎: 引擎对越界点是静默 return, 这里复核后给明确错误
            if (x < 0 || y < 0 || x >= ReverieCoreBridge.docWidth() || y >= ReverieCoreBridge.docHeight()) {
                outOfBounds = true
                return@engineSync false
            }
            ReverieCoreBridge.selectContiguousAt(x, y, tolerance, sampleMerged, expand, feather, closeGap, smooth)
            overlay = ctx.vm.buildSelectionOverlayLocked()
            outline = ctx.vm.pendingSelectionOutlinePath
            ctx.vm.refreshDisplay()
            applied = true
            true
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (outOfBounds) return@to PluginHostBridge.error("point out of document bounds")
        if (!done) return@to PluginHostBridge.error("contiguous selection rejected by engine")
        PluginHostBridge.ok(JSONObject().put("active", overlay != null))
    },

    // 相似颜色: 全局扫描与 (x, y) 颜色距离在容差内的像素 (不限连通)
    "selection.color.similar" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.SELECTION_WRITE)) return@to ctx.denied(PluginPermission.SELECTION_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val x = ctx.args.optInt("x", Int.MIN_VALUE)
        val y = ctx.args.optInt("y", Int.MIN_VALUE)
        if (x < 0 || y < 0 || x >= ctx.snap.docWidth || y >= ctx.snap.docHeight) {
            return@to PluginHostBridge.error("point out of document bounds")
        }
        // 引擎对 selectSimilarAt 的 tolerance 不做钳制, 容差平方溢出成负数会让整幅掩码落空
        val tolerance = ctx.args
            .optInt("tolerance", SELECTION_TOLERANCE_DEFAULT)
            .coerceIn(SELECTION_TOLERANCE_MIN, SELECTION_TOLERANCE_MAX)
        val sampleMerged = ctx.args.optBoolean("sampleMerged", true)
        val expand = ctx.args.optInt("expand", 0).coerceIn(SELECTION_EXPAND_MIN, SELECTION_EXPAND_MAX)
        val feather = ctx.args.optInt("feather", 0).coerceIn(0, SELECTION_FEATHER_MAX)
        val smooth = ctx.args.optInt("smooth", 0).coerceIn(0, SELECTION_SMOOTH_MAX)
        var applied = false
        var outOfBounds = false
        var overlay: android.graphics.Bitmap? = null
        var outline: androidx.compose.ui.graphics.Path? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = SELECTION_OP_TIMEOUT_MS,
            afterMain = ctx.guardedAfterMain("selection.color.similar") {
                if (applied) {
                    ctx.vm.hasSelection = overlay != null
                    ctx.vm.selectionOverlayBitmap = overlay
                    ctx.vm.selectionOutlinePath = outline
                    // 同上: 成功后才丢暂存选区
                    ctx.vm.discardTransientTransformSelection()
                    PluginEvents.post("selection.changed")
                }
            },
        ) {
            if (x < 0 || y < 0 || x >= ReverieCoreBridge.docWidth() || y >= ReverieCoreBridge.docHeight()) {
                outOfBounds = true
                return@engineSync false
            }
            ReverieCoreBridge.selectSimilarAt(x, y, tolerance, sampleMerged, expand, feather, smooth)
            overlay = ctx.vm.buildSelectionOverlayLocked()
            outline = ctx.vm.pendingSelectionOutlinePath
            ctx.vm.refreshDisplay()
            applied = true
            true
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (outOfBounds) return@to PluginHostBridge.error("point out of document bounds")
        if (!done) return@to PluginHostBridge.error("similar selection rejected by engine")
        PluginHostBridge.ok(JSONObject().put("active", overlay != null))
    },
)
