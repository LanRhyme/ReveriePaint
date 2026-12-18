/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostLayerQuery.kt - 图层只读查询 (layers.list / layers.tree / layers.thumbnail / layers.bounds)
 *
 * 方法表在 PluginHostMethods 里汇总; 本文件只负责自己这一域的权限门控/引擎往返/错误信封。
 * 所有方法一律只读: 不写 PluginStrokeEvents、不入撤销栈、不改任何镜像状态, 因此全部归 LAYER_READ。
 *
 * 线程口径:
 *  - 图层结构/身份/像素一律在引擎线程取 (engineSync + LayerSnapshotProbe + ReverieCoreBridge);
 *  - isText / is3D 来自 Compose 快照状态 (vm.activeTextLayers / vm.active3DLayers), 只能走 guardedAfterMain,
 *    绝不在 JS 工作线程直读;
 *  - 超时一律 ctx.vm.pluginSyncFailure(...), 且**超时后不得读引擎线程仍在写的位图/缓冲** (位图放弃 recycle 交 GC)。
 *
 * 图层数组口径 (与引擎 m_layers 一致): 下标 0 = 最底层 (背景层), 越往上越大; 引擎按前序 DFS 展开,
 * 子节点紧跟父节点, 因此"向前最近的更浅节点"就是结构父节点 (见 [parentIndexOf])。
 */
package com.reverie.paint.core.plugin

import android.graphics.Bitmap
import android.util.Base64
import com.reverie.paint.core.LayerSnapshotProbe
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.SnapshotLayer
import com.reverie.paint.core.SnapshotPage
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.pluginGeometryBlockReason
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.LayerNodeType
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer

/** 整树 / 缩略图 / 包围盒都要在引擎线程取, 与滤镜/几何同级的往返预算 */
private const val LAYER_QUERY_OP_TIMEOUT_MS = 8_000L

private const val THUMB_DEFAULT_SIZE = 128
private const val THUMB_MAX_SIZE = 512

/** bounds 歧义时按像素求包围盒: 每个目标一次整幅读取, 目标数必须有上限 */
private const val BOUNDS_MAX_INDICES = 64

// ---------------------------------------------------------------- layers.list / layers.tree

/** 同一次引擎操作内补齐快照不含的 UUID 和完整名称 (原生 name 只有 63 个 UTF-8 字节)。 */
internal class PluginLayerPage(
    private val snapshot: SnapshotPage,
    nameAt: (Int) -> String,
    uuidAt: (Int) -> String,
    visibleAt: (Int) -> Boolean,
) {
    val layers = snapshot.layers
    private val names = layers.map { nameAt(it.index) }
    private val uuids = layers.map { uuidAt(it.index) }
    // 独显期间 list 仍返回图层自身的显隐开关, tree 保留快照里的实际显示效果。
    private val visibility = if (snapshot.soloActive) layers.map { visibleAt(it.index) } else null

    fun row(i: Int, tree: Boolean): JSONObject {
        val layer = layers[i]
        return JSONObject()
            .put("index", layer.index)
            .put("uuid", uuids[i])
            .put("name", names[i])
            .put("visible", if (tree) layer.visible else visibility?.get(i) ?: layer.visible)
            .put("locked", layer.locked)
            .put("opacity", layer.opacity)
            .put("current", layer.index == snapshot.currentLayer)
    }

    fun listJson(): JSONArray = JSONArray().also { out ->
        for (i in layers.indices) out.put(row(i, tree = false))
    }
}

private fun queryLayers(ctx: PluginHostContext, tree: Boolean): String {
    var page: PluginLayerPage? = null
    var textIds: Set<Long> = emptySet()
    var threeDIds: Set<Long> = emptySet()
    var sessionValid = false
    val ready = ctx.vm.engineSync(
        timeoutMs = LAYER_QUERY_OP_TIMEOUT_MS,
        // 复用引擎回调的主线程往返。排队期间文档已切换时 engineSync 会跳过 afterMain,
        // 此时不能把旧图层表返回给插件, 也不能用新文档的文字/3D 标记补全它。
        afterMain = ctx.guardedAfterMain(if (tree) "layers.tree" else "layers.list") {
            if (tree && page != null) {
                textIds = ctx.vm.activeTextLayers.keys.toSet()
                threeDIds = ctx.vm.active3DLayers.keys.toSet()
            }
            sessionValid = true
        },
    ) {
        if (!tree && ReverieCoreBridge.layerCount() == 0) return@engineSync true
        val snapshot = LayerSnapshotProbe.read() ?: return@engineSync false
        page = PluginLayerPage(
            snapshot, ReverieCoreBridge::layerName, ReverieCoreBridge::layerUuid, ReverieCoreBridge::layerVisible,
        )
        true
    } ?: return ctx.vm.pluginSyncFailure("engine timeout")
    if (!sessionValid) return ctx.vm.pluginSyncFailure("layer query expired")
    if (!ready) return PluginHostBridge.error("layer snapshot unavailable")
    val result = page ?: return PluginHostBridge.ok(JSONArray())
    return if (tree) PluginHostBridge.ok(buildTreeJson(result, textIds, threeDIds))
    else PluginHostBridge.ok(result.listJson())
}

/**
 * 结构父节点: 引擎按前序 DFS 展开图层树 (子节点紧跟父节点), 因此向前第一个 depth 更浅的节点必然是父节点。
 *
 * 对普通图层/组内图层它就是**所在组** (与宿主 collabEnclosingGroupIndex 的"向前最近的更浅组节点"同结果);
 * 对蒙版节点它是**宿主图层** (蒙版不是组, 宿主侧的 enclosingGroupIndex 对蒙版无意义, 这里给的是真实结构父)。
 * 根层 (depth <= 0) 没有父节点, 返回 -1。深度异常 (跳级/乱序) 时最坏也只是回退到更远的祖先, 不会越界。
 */
private fun parentIndexOf(layers: List<SnapshotLayer>, index: Int): Int {
    val depth = layers[index].depth
    if (depth <= 0) return -1
    for (k in index - 1 downTo 0) {
        if (layers[k].depth < depth) return k
    }
    return -1
}

/** 该节点是否挂了蒙版: 与 mask.status (resolveMaskEntry) 同口径 —— 看紧邻的下一条是否为子蒙版 */
private fun hasMaskNode(layers: List<SnapshotLayer>, index: Int): Boolean {
    val entry = layers[index]
    if (LayerNodeType.isMask(entry.nodeType)) return false
    val next = layers.getOrNull(index + 1) ?: return false
    return LayerNodeType.isMask(next.nodeType) && next.depth >= entry.depth && next.depth <= entry.depth + 1
}

internal fun buildTreeJson(page: PluginLayerPage, textIds: Set<Long>, threeDIds: Set<Long>): JSONObject {
    val layers = page.layers
    val parents = IntArray(layers.size) { parentIndexOf(layers, it) }
    val children = Array(layers.size) { ArrayList<Int>() }
    for (i in layers.indices) {
        val p = parents[i]
        if (p in layers.indices) children[p].add(i)
    }
    val arr = JSONArray()
    for (i in layers.indices) {
        val e = layers[i]
        val o = page.row(i, tree = true)
            .put("id", e.id)
            .put("nodeType", e.nodeType)
            .put("depth", e.depth)
            .put("parentIndex", parents[i])
            .put("childIndices", JSONArray(children[i]))
            .put("alphaLocked", e.alphaLocked)
            .put("clipped", e.clipped)
            .put("colorLabel", e.colorLabel)
            .put("blendMode", e.blendMode)
            .put("alphaInherited", e.alphaInherited)
            .put("passThrough", e.passThrough)
            .put("soloed", e.soloed)
            .put("isGroup", e.isGroup)
            .put("isBackground", e.isBackground)
            .put("hasMask", hasMaskNode(layers, i))
            .put("isText", e.id in textIds)
            .put("is3D", e.id in threeDIds)
            .put("isAdjustment", e.nodeType == LayerNodeType.ADJUSTMENT)
        // 填充/描边参数只在对应图层类型上才有意义: 没有就省略该键, 免得插件把默认值当成真实值
        if (e.nodeType == LayerNodeType.FILL) o.put("fillColor", e.fillColor)
        if (e.isStrokeLayer) {
            o.put("strokeSize", e.strokeSize)
                .put("strokeColor", e.strokeColor)
                .put("strokePosition", e.strokePosition)
                .put("strokeOpacity", e.strokeOpacity)
        }
        arr.put(o)
    }
    return JSONObject().put("layers", arr)
}

// ---------------------------------------------------------------- layers.thumbnail

private class ThumbArg(val index: Int, val size: Int, val error: String?)

private class ThumbRead(val error: String?)

/** index 必填整数; maxSize 缺省 128, 越界报错不静默夹取 */
private fun resolveThumbArg(ctx: PluginHostContext): ThumbArg {
    val rawIndex = ctx.args.opt("index")
    val index = (rawIndex as? Number)?.toInt()
        ?: return ThumbArg(-1, 0, "index required (integer layer index)")
    val rawSize = ctx.args.opt("maxSize")
    if (rawSize == null || rawSize === JSONObject.NULL) return ThumbArg(index, THUMB_DEFAULT_SIZE, null)
    val size = (rawSize as? Number)?.toInt()
        ?: return ThumbArg(-1, 0, "maxSize must be a number")
    if (size < 1 || size > THUMB_MAX_SIZE) {
        return ThumbArg(-1, 0, "maxSize must be 1..$THUMB_MAX_SIZE")
    }
    return ThumbArg(index, size, null)
}

// ---------------------------------------------------------------- layers.bounds

private class BoundsArg(val indices: IntArray?, val error: String?)

private class BoundsTarget(
    val indices: IntArray,
    val rect: IntArray,
    val selectionActive: Boolean,
    val docWidth: Int,
    val docHeight: Int,
)

private class BoundsRead(val data: BoundsTarget?, val error: String?)

private class ContentScan(val box: IntArray?, val error: String?, val timedOut: Boolean)

/** indices 缺省 = 当前层; 显式空数组报错 (引擎会把空数组静默当成当前层, 这里不允许歧义) */
private fun resolveBoundsArg(ctx: PluginHostContext): BoundsArg {
    val raw = ctx.args.opt("indices")
    if (raw == null || raw === JSONObject.NULL) return BoundsArg(null, null)
    if (raw !is JSONArray) return BoundsArg(null, "indices must be an array of layer indices")
    if (raw.length() == 0) {
        return BoundsArg(null, "indices must not be empty (omit it for the current layer)")
    }
    if (raw.length() > BOUNDS_MAX_INDICES) {
        return BoundsArg(null, "indices too many (max $BOUNDS_MAX_INDICES)")
    }
    // 去重: 同一个下标重复读一次整幅像素只是白烧引擎线程时间
    val set = LinkedHashSet<Int>(raw.length())
    for (i in 0 until raw.length()) {
        val n = (raw.opt(i) as? Number)?.toInt()
            ?: return BoundsArg(null, "indices must be an array of layer indices")
        set.add(n)
    }
    return BoundsArg(set.toIntArray(), null)
}

private fun emptyBounds(): String = PluginHostBridge.ok(JSONObject().put("empty", true))

private fun boundsJson(box: IntArray): String = PluginHostBridge.ok(
    JSONObject()
        .put("empty", false)
        .put("x", box[0])
        .put("y", box[1])
        .put("width", box[2])
        .put("height", box[3]),
)

/**
 * 按像素求目标图层的 alpha 包围盒 (文档像素, 并集)。
 *
 * 只在引擎给的矩形不可信时调用: contentBounds 在"目标层没有任何内容"时回退成整幅画布矩形,
 * 有选区时又返回"内容 ∩ 选区"的变换框口径 —— 两者都无法区分空图层, 因此这里自己读一遍像素定界。
 * 读不到像素设备的节点 (调整层等) 按"无内容"处理, 与引擎 contentBounds 跳过它们的口径一致。
 */
private fun scanContentBounds(ctx: PluginHostContext, targets: IntArray, w: Int, h: Int): ContentScan {
    if (w <= 0 || h <= 0) return ContentScan(null, "empty document", false)
    var full: Bitmap? = null
    // 引擎超时后仍在读该位图/缓冲: 放弃 recycle, 交由 GC, 避免与引擎线程 use-after-free
    var recycle = true
    return try {
        val src = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        full = src
        val buf = ByteBuffer.allocate(w * h * 4)
        val px = buf.array()
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        // 每个目标一次引擎往返 (只做整幅读取), alpha 扫描留在调用线程, 不占引擎线程
        for (idx in targets) {
            val read = ctx.vm.engineSync(timeoutMs = LAYER_QUERY_OP_TIMEOUT_MS) {
                ReverieCoreBridge.pluginShaderReadSource(idx, src)
            }
            if (read == null) {
                recycle = false
                return ContentScan(null, null, true)
            }
            // 读不到像素设备的节点 (调整层等) 按"无内容"处理, 与引擎 contentBounds 跳过它们同口径
            if (!read) continue
            buf.clear()
            src.copyPixelsToBuffer(buf)
            for (y in 0 until h) {
                var rowHas = false
                val rowBase = y * w * 4 + 3
                for (x in 0 until w) {
                    if (px[rowBase + x * 4] != 0.toByte()) {
                        if (!rowHas) {
                            rowHas = true
                            if (y < minY) minY = y
                            maxY = y
                        }
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                    }
                }
            }
        }
        if (maxX < 0 || maxY < 0) ContentScan(null, null, false)
        else ContentScan(intArrayOf(minX, minY, maxX - minX + 1, maxY - minY + 1), null, false)
    } catch (_: OutOfMemoryError) {
        ContentScan(null, "out of memory", false)
    } finally {
        if (recycle) full?.recycle()
    }
}

internal val pluginLayerQueryMethods: Map<String, PluginHostHandler> = mapOf(

    "layers.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        queryLayers(ctx, tree = false)
    },
    "layers.tree" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        queryLayers(ctx, tree = true)
    },

    // 图层缩略图: 引擎按 maxSize×maxSize 等比缩放居中, 四周留透明边
    "layers.thumbnail" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val arg = resolveThumbArg(ctx)
        arg.error?.let { return@to PluginHostBridge.error(it) }
        val index = arg.index
        val size = arg.size
        var thumb: Bitmap? = null
        // 引擎超时后仍在写该位图: 放弃 recycle, 交由 GC, 避免与引擎线程 use-after-free
        var recycle = true
        try {
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            thumb = bmp
            val read = ctx.vm.engineSync(timeoutMs = LAYER_QUERY_OP_TIMEOUT_MS) {
                val count = ReverieCoreBridge.layerCount()
                if (count <= 0) return@engineSync ThumbRead("no active document")
                if (index !in 0 until count) return@engineSync ThumbRead("layer index out of range")
                val page = LayerSnapshotProbe.read()
                    ?: return@engineSync ThumbRead("layer snapshot unavailable")
                val entry = page.layers.getOrNull(index)
                    ?: return@engineSync ThumbRead("layer not found")
                if (entry.nodeType == LayerNodeType.ADJUSTMENT) {
                    return@engineSync ThumbRead("adjustment layer has no thumbnail")
                }
                if (!ReverieCoreBridge.renderLayerThumb(index, bmp)) {
                    return@engineSync ThumbRead("cannot render layer thumbnail (no paint device)")
                }
                ThumbRead(null)
            }
            if (read == null) {
                recycle = false
                return@to ctx.vm.pluginSyncFailure("engine timeout")
            }
            read.error?.let { return@to PluginHostBridge.error(it) }
            // 裸字节拷贝: 与 pixels.read 同口径 (预乘 RGBA8, 行优先, 原点左上), 不经 Skia 语义通道
            val buf = ByteBuffer.allocate(size * size * 4)
            bmp.copyPixelsToBuffer(buf)
            val data = Base64.encodeToString(buf.array(), Base64.NO_WRAP)
            PluginHostBridge.ok(
                JSONObject()
                    .put("width", size)
                    .put("height", size)
                    .put("format", "rgba8_premul")
                    .put("data", data),
            )
        } catch (_: OutOfMemoryError) {
            PluginHostBridge.error("out of memory")
        } finally {
            if (recycle) thumb?.recycle()
        }
    },

    // 内容包围盒: 缺省 = 当前层; 空/全透明图层返回 {empty:true} 而不是 0 尺寸
    "layers.bounds" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val arg = resolveBoundsArg(ctx)
        arg.error?.let { return@to PluginHostBridge.error(it) }
        val read = ctx.vm.engineSync(timeoutMs = LAYER_QUERY_OP_TIMEOUT_MS) {
            val count = ReverieCoreBridge.layerCount()
            if (count <= 0) return@engineSync BoundsRead(null, "no active document")
            val targets = arg.indices ?: intArrayOf(ReverieCoreBridge.currentLayerIndex())
            for (i in targets) {
                if (i !in 0 until count) return@engineSync BoundsRead(null, "layer index out of range")
            }
            val rect = ReverieCoreBridge.contentBoundsLayers(targets)
                ?: return@engineSync BoundsRead(null, "content bounds unavailable")
            if (rect.size < 4) return@engineSync BoundsRead(null, "content bounds unavailable")
            BoundsRead(
                BoundsTarget(
                    indices = targets,
                    rect = rect,
                    selectionActive = ReverieCoreBridge.hasSelection(),
                    docWidth = ReverieCoreBridge.docWidth(),
                    docHeight = ReverieCoreBridge.docHeight(),
                ),
                null,
            )
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        read.error?.let { return@to PluginHostBridge.error(it) }
        val data = read.data ?: return@to PluginHostBridge.error("content bounds unavailable")
        val rect = data.rect
        if (rect[2] <= 0 || rect[3] <= 0) return@to emptyBounds()
        // 引擎在"目标层无任何内容"时回退成整幅画布矩形, 有选区时又按"内容 ∩ 选区"给变换框:
        // 这两种情况引擎矩形都不能当内容包围盒用, 改成自己按像素定界。
        val fallbackRect = rect[0] == 0 && rect[1] == 0 &&
            rect[2] == data.docWidth && rect[3] == data.docHeight
        if (!data.selectionActive && !fallbackRect) return@to boundsJson(rect)
        val scan = scanContentBounds(ctx, data.indices, data.docWidth, data.docHeight)
        if (scan.timedOut) return@to ctx.vm.pluginSyncFailure("engine timeout")
        scan.error?.let { return@to PluginHostBridge.error(it) }
        val box = scan.box ?: return@to emptyBounds()
        boundsJson(box)
    },
)
