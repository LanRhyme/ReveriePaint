/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginOverlayState.kt - 插件画布叠加层状态持有者 (Compose 快照状态, 由 PluginCanvasOverlay 订阅绘制)
 *
 * 叠加层只在画布上方绘制矢量指令与像素块: 不写引擎像素、不碰前缓冲、不触发任何引擎渲染。
 *
 * 指令协议与控件树 canvas 节点完全同源 (PluginDrawCommand 七种指令 + pixelWidth/pixelHeight/pixelsBase64),
 * 这里只是把解析后的指令在 set 时**一次性编译**成绘制图元 (Path / Brush / DrawStyle 预先建好),
 * 绘制热路径只读不再分配。坐标系见 PluginHostOverlay.kt 头注释。
 *
 * "缩得很小时线宽不足 1 屏幕像素要补足" 需要的最小线宽样式同样在 set 期预建 ([PluginMinStrokeStyles]),
 * 绘制期只查表, 不 new Stroke。
 *
 * 本文件同时持有**两层**内容: 宿主层 (overlay.set/get/clear) 与落笔回调专用层 (按 pluginId),
 * 绘制侧读到的 [PluginOverlayState.content] 是两层的合并视图 (见该 object 的 KDoc)。
 */
package com.reverie.paint.core.plugin

import android.graphics.Bitmap
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import com.reverie.paint.model.plugin.PluginDrawCommand
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin

/**
 * 预编译绘制图元 (文档像素坐标系; 样式对象在 set 期建好, 绘制期零分配)
 */
internal sealed class PluginOverlayItem {

    /** 描边类图元的文档空间线宽; 填充类为 0 */
    abstract val strokeDoc: Float

    /** 预建样式 (Fill 或按文档线宽的 Stroke) */
    abstract val style: DrawStyle

    class Rect(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val color: Color,
        fill: Boolean,
        strokeWidth: Float,
        val radius: Float,
    ) : PluginOverlayItem() {
        override val strokeDoc: Float = if (fill) 0f else strokeWidth
        override val style: DrawStyle =
            if (fill) Fill else Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    }

    class Circle(
        val cx: Float,
        val cy: Float,
        val r: Float,
        val color: Color,
        fill: Boolean,
        strokeWidth: Float,
    ) : PluginOverlayItem() {
        override val strokeDoc: Float = if (fill) 0f else strokeWidth
        override val style: DrawStyle =
            if (fill) Fill else Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    }

    class Line(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val color: Color,
        strokeWidth: Float,
    ) : PluginOverlayItem() {
        override val strokeDoc: Float = strokeWidth
        override val style: DrawStyle = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    }

    class PathShape(
        val path: Path,
        val color: Color,
        fill: Boolean,
        strokeWidth: Float,
    ) : PluginOverlayItem() {
        override val strokeDoc: Float = if (fill) 0f else strokeWidth
        override val style: DrawStyle =
            if (fill) Fill else Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    }

    class Arc(
        val cx: Float,
        val cy: Float,
        val r: Float,
        val startAngle: Float,
        val sweepAngle: Float,
        val color: Color,
        fill: Boolean,
        strokeWidth: Float,
    ) : PluginOverlayItem() {
        override val strokeDoc: Float = if (fill) 0f else strokeWidth
        override val style: DrawStyle =
            if (fill) Fill else Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    }

    class GradientRect(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val brush: Brush,
        val radius: Float,
    ) : PluginOverlayItem() {
        override val strokeDoc: Float = 0f
        override val style: DrawStyle = Fill
    }

    class Text(
        val x: Float,
        val y: Float,
        val text: String,
        val color: Color,
        /** 字号按 dp 解释 (屏幕恒定大小), 位置仍是文档坐标 */
        val sizeDp: Float,
        val align: android.graphics.Paint.Align,
    ) : PluginOverlayItem() {
        override val strokeDoc: Float = 0f
        override val style: DrawStyle = Fill
    }
}

/**
 * 最小线宽样式表 (绘制期零分配)。
 *
 * 缩得很小时文档线宽在屏幕上不足 1px, 需要临时换成约 1 屏幕像素的线宽, 而这个宽度随缩放连续变化。
 * 早期实现是"不够细就 new 一个 Stroke" —— 缩小时每帧每图元都分配。这里按 2^(1/4) 的等比档位
 * 预建一整张表, 绘制期只做 O(1) 查表; 表由 [warm] 在 overlay.set 期建好, 绘制期永不分配。
 */
internal object PluginMinStrokeStyles {
    /** 每档 2^(1/4) ≈ 1.19 倍 */
    private const val STEP_BITS = 4

    /** 最小档 2^-2 = 0.25 文档像素, 最大档 2^12 = 4096 文档像素 */
    private const val MIN_EXP = -2
    private const val MAX_EXP = 12
    private const val COUNT = (MAX_EXP - MIN_EXP) * STEP_BITS + 1

    private val styles: Array<DrawStyle> = Array(COUNT) { i ->
        val exp = MIN_EXP + i.toFloat() / STEP_BITS
        Stroke(width = 2f.pow(exp), cap = StrokeCap.Round, join = StrokeJoin.Round)
    }

    /** 预建整张表 (overlay.set 时调用; 幂等, 只为不让首次绘制承担分配) */
    fun warm(): Int = styles.size

    /** 取不小于 [minDoc] 的最小档位; 超表上限时给最大档 (略细于 1 屏幕像素, 但不分配) */
    fun forWidth(minDoc: Float): DrawStyle {
        if (!(minDoc > 0f)) return styles[0]
        val idx = ceil(log2(minDoc) * STEP_BITS).toInt() - MIN_EXP * STEP_BITS
        return styles[idx.coerceIn(0, COUNT - 1)]
    }
}

/**
 * 叠加层内容快照 (不可变; 用普通类而非 data class, 保证每次 install 都触发重绘)
 */
internal class PluginOverlayContent(
    val ownerPluginId: String,
    val items: List<PluginOverlayItem>,
    val commandCount: Int,
    val pixels: ImageBitmap?,
    val pixelWidth: Int,
    val pixelHeight: Int,
) {
    val isEmpty: Boolean get() = items.isEmpty() && pixels == null

    companion object {
        val EMPTY = PluginOverlayContent("", emptyList(), 0, null, 0, 0)
    }
}

/**
 * 插件画布叠加层状态 (应用级单例, 与单实例引擎假设一致)
 *
 * 两层内容, 各自 install / 各自清空, **互不覆盖**:
 * - **宿主层** ([hostContent]): `overlay.set` / `overlay.clear` / `overlay.get` 的唯一数据源, 语义一字未改
 *   (全局单份 + 归属校验);
 * - **回调专用层** ([callbackLayers]): 落笔期回调的 `overlay` 返回值, 按 pluginId 各存一份,
 *   只能由 [installCallbackLayer] / [clearCallbackLayer] / [clearCallbackLayers] 动,
 *   抬笔 / 断开 / 工具退出由 [PluginStrokeParamApply.endStroke] 同一条路径清空。
 *
 * 绘制侧 ([PluginCanvasOverlay]) 只读合并视图 [content] (宿主层在下, 回调层在上); 合并只在 install /
 * 清空时重算一次 (set 期分配), 绘制期只读这份不可变快照 —— 绘制热路径零分配。
 *
 * 线程约定:
 * - [content] / [hostContent] / [callbackLayers] 是主线程状态, **只能在主线程写/读**;
 *   工作线程要读写一律经 PaintViewModel.mainRead
 * - [pixelsFor] 是给工作线程用的纯解码入口 (位图构建不需要主线程), 只碰 @Volatile 普通字段
 */
internal object PluginOverlayState {

    /** 宿主层内容 (overlay.set 写入的那一份; 主线程读写) */
    private var hostContent: PluginOverlayContent by mutableStateOf(PluginOverlayContent.EMPTY)

    /** 回调专用层: pluginId → 该插件最近一次回调图形输出 (主线程读写; 落笔期专用) */
    private val callbackLayers = LinkedHashMap<String, PluginOverlayContent>()

    /**
     * 绘制侧读取的合并视图 (宿主层 + 回调专用层, 回调层画在上层); EMPTY = 无内容。
     *
     * [ownerPluginId] 沿用宿主层归属; 宿主层为空时取第一个回调层的 pluginId, 便于绘制侧的
     * "归属插件被停用/卸载 → 清空" 兜底逻辑仍然有意义。
     */
    var content: PluginOverlayContent by mutableStateOf(PluginOverlayContent.EMPTY)
        private set

    /**
     * 用户可见性开关 (Compose 快照状态, 默认可见; 主线程读写)。
     *
     * 属于**用户偏好**, 与内容生命周期正交: [clear] / [clearIfOwnedBy] 只清内容, 绝不动这个开关 ——
     * 插件被停用/卸载/换文档后用户"我不看叠加层"的选择依然保留, 新内容再画出来时同样保持隐藏。
     */
    var userVisible: Boolean by mutableStateOf(true)
        private set

    /** 主线程: 用户点一下开 / 再点一下关 */
    fun toggleUserVisible() {
        userVisible = !userVisible
    }

    // 像素块缓存: 内容未变时复用已解码位图, 不重建 (绘制侧拿到的永远是现成 ImageBitmap)
    @Volatile private var lastPixelsBase64: String? = null
    @Volatile private var lastPixels: ImageBitmap? = null
    @Volatile private var lastPixelEdge: Int = 0

    /**
     * 工作线程: 取与给定 base64 对应的位图; 内容与上次一致时直接复用, 否则重新解码。
     * 解码失败返回 null (调用方回错误信封)。
     */
    fun pixelsFor(base64: String?, width: Int?, height: Int?): ImageBitmap? {
        if (base64 == null || width == null || height == null) return null
        if (width <= 0 || height <= 0) return null
        val edge = (width shl 16) or height
        if (base64 == lastPixelsBase64 && edge == lastPixelEdge) return lastPixels
        return decodeOverlayPixels(base64, width, height)
    }

    /** 主线程: 整体替换叠加层 (内容与归属一起换) —— 只动宿主层 */
    fun install(
        ownerPluginId: String,
        items: List<PluginOverlayItem>,
        commandCount: Int,
        pixels: ImageBitmap?,
        pixelWidth: Int,
        pixelHeight: Int,
        pixelsBase64: String?,
    ) {
        // 最小线宽档位表在 set 期预建, 绘制期只查表不分配
        PluginMinStrokeStyles.warm()
        lastPixels = pixels
        lastPixelsBase64 = pixelsBase64
        lastPixelEdge = (pixelWidth shl 16) or pixelHeight
        hostContent = PluginOverlayContent(
            ownerPluginId = ownerPluginId,
            items = items,
            commandCount = commandCount,
            pixels = pixels,
            pixelWidth = pixelWidth,
            pixelHeight = pixelHeight,
        )
        rebuildMerged()
    }

    /** 主线程: 无条件清空 (宿主层 + 回调专用层; 换文档 / 离开绘画页 / 运行时复位) */
    fun clear() {
        lastPixels = null
        lastPixelsBase64 = null
        lastPixelEdge = 0
        hostContent = PluginOverlayContent.EMPTY
        callbackLayers.clear()
        rebuildMerged()
    }

    /** 主线程: 仅当**宿主层**归属该插件时清空; 返回 false 表示当前内容属于别的插件 */
    fun clearIfOwnedBy(pluginId: String): Boolean {
        val cur = hostContent
        if (cur.isEmpty) return true
        if (cur.ownerPluginId != pluginId) return false
        clearHostLayer()
        return true
    }

    /** 主线程: 宿主层摘要 (指令数 / 是否带像素块) —— 只统计宿主层, 语义不变 */
    fun summary(): JSONObject {
        val cur = hostContent
        return JSONObject()
            .put("commands", cur.commandCount)
            .put("hasPixels", cur.pixels != null)
            .put("pixelWidth", cur.pixelWidth)
            .put("pixelHeight", cur.pixelHeight)
            .put("empty", cur.isEmpty)
    }

    // ---------------------------------------------------------------- 回调专用层 (落笔期)

    /**
     * 主线程: 安装 / 替换某插件的回调专用层 (图元已在派发线程预编译, 绘制期只读不分配)。
     *
     * 只动这一个 pluginId 的回调层: 宿主层与别的插件的回调层一律不动。
     */
    fun installCallbackLayer(pluginId: String, items: List<PluginOverlayItem>, commandCount: Int) {
        if (pluginId.isEmpty()) return
        // 最小线宽档位表同样在 install 期预建
        PluginMinStrokeStyles.warm()
        callbackLayers[pluginId] = PluginOverlayContent(pluginId, items, commandCount, null, 0, 0)
        rebuildMerged()
    }

    /** 主线程: 清空某插件的回调专用层 (不动宿主层, 也不动别的插件的回调层) */
    fun clearCallbackLayer(pluginId: String) {
        if (callbackLayers.remove(pluginId) != null) rebuildMerged()
    }

    /** 主线程: 清空全部回调专用层 (抬笔 / 断开 / 工具退出; 宿主层照旧不动) */
    fun clearCallbackLayers() {
        if (callbackLayers.isEmpty()) return
        callbackLayers.clear()
        rebuildMerged()
    }

    /** 主线程: 当前挂着回调专用层的插件数 (0 = 没有任何回调图形, 调用方可直接跳过清扫) */
    val callbackLayerCount: Int get() = callbackLayers.size

    /**
     * 主线程: 当前挂着回调专用层的 pluginId 只读视图 (遍历用, **不得修改**)。
     *
     * 给"插件在落笔途中被停用 / 卸载 / 收回授权"时的清扫用: 调用方必须先收集再清, 不得在遍历中
     * 调 [clearCallbackLayer] (会 ConcurrentModificationException)。
     */
    fun callbackLayerIds(): Set<String> = callbackLayers.keys

    // ---------------------------------------------------------------- 内部

    /** 主线程: 只清宿主层 (回调专用层原样保留) */
    private fun clearHostLayer() {
        lastPixels = null
        lastPixelsBase64 = null
        lastPixelEdge = 0
        hostContent = PluginOverlayContent.EMPTY
        rebuildMerged()
    }

    /**
     * 主线程: 重算绘制侧合并视图 (宿主层在下, 回调专用层在上)。
     *
     * 只在 install / 清空时调用 (set 期分配一次列表), 绘制期只读这份不可变快照。
     */
    private fun rebuildMerged() {
        val host = hostContent
        if (callbackLayers.isEmpty()) {
            content = host
            return
        }
        var owner = host.ownerPluginId
        var commands = host.commandCount
        var merged: ArrayList<PluginOverlayItem>? = null
        for ((pluginId, layer) in callbackLayers) {
            if (owner.isEmpty()) owner = pluginId
            commands += layer.commandCount
            if (layer.items.isEmpty()) continue
            val acc = merged ?: ArrayList<PluginOverlayItem>(host.items.size + layer.items.size).apply {
                addAll(host.items)
            }
            acc.addAll(layer.items)
            merged = acc
        }
        content = PluginOverlayContent(
            ownerPluginId = owner,
            items = merged ?: host.items,
            commandCount = commands,
            pixels = host.pixels,
            pixelWidth = host.pixelWidth,
            pixelHeight = host.pixelHeight,
        )
    }
}

/** #RRGGBB / #AARRGGBB → Compose Color; 非法返回 null */
internal fun overlayColor(hex: String): Color? = runCatching {
    Color(android.graphics.Color.parseColor(hex))
}.getOrNull()

/**
 * 把控件树 canvas 的矢量指令一次性编译成绘制图元 (文档像素坐标)。
 * 颜色非法 / 渐变色不足两条的指令直接跳过 (解析器已保证格式, 这里只兜底)。
 */
internal fun buildOverlayItems(commands: List<PluginDrawCommand>): List<PluginOverlayItem> {
    if (commands.isEmpty()) return emptyList()
    val out = ArrayList<PluginOverlayItem>(commands.size)
    for (cmd in commands) {
        when (cmd) {
            is PluginDrawCommand.Rect -> out.add(
                PluginOverlayItem.Rect(
                    x = cmd.x.toFloat(),
                    y = cmd.y.toFloat(),
                    w = cmd.w.toFloat(),
                    h = cmd.h.toFloat(),
                    color = overlayColor(cmd.color) ?: Color.Transparent,
                    fill = cmd.fill,
                    strokeWidth = cmd.strokeWidth.toFloat(),
                    radius = cmd.radius.toFloat(),
                ),
            )

            is PluginDrawCommand.Circle -> out.add(
                PluginOverlayItem.Circle(
                    cx = cmd.cx.toFloat(),
                    cy = cmd.cy.toFloat(),
                    r = cmd.r.toFloat(),
                    color = overlayColor(cmd.color) ?: Color.Transparent,
                    fill = cmd.fill,
                    strokeWidth = cmd.strokeWidth.toFloat(),
                ),
            )

            is PluginDrawCommand.Line -> out.add(
                PluginOverlayItem.Line(
                    x1 = cmd.x1.toFloat(),
                    y1 = cmd.y1.toFloat(),
                    x2 = cmd.x2.toFloat(),
                    y2 = cmd.y2.toFloat(),
                    color = overlayColor(cmd.color) ?: Color.Transparent,
                    strokeWidth = cmd.strokeWidth.toFloat(),
                ),
            )

            is PluginDrawCommand.Path -> {
                val path = Path()
                cmd.points.forEachIndexed { idx, (px, py) ->
                    if (idx == 0) {
                        path.moveTo(px.toFloat(), py.toFloat())
                    } else {
                        path.lineTo(px.toFloat(), py.toFloat())
                    }
                }
                if (cmd.closed) path.close()
                out.add(
                    PluginOverlayItem.PathShape(
                        path = path,
                        color = overlayColor(cmd.color) ?: Color.Transparent,
                        fill = cmd.fill,
                        strokeWidth = cmd.strokeWidth.toFloat(),
                    ),
                )
            }

            is PluginDrawCommand.Arc -> out.add(
                PluginOverlayItem.Arc(
                    cx = cmd.cx.toFloat(),
                    cy = cmd.cy.toFloat(),
                    r = cmd.r.toFloat(),
                    startAngle = cmd.startAngle.toFloat(),
                    sweepAngle = cmd.sweepAngle.toFloat(),
                    color = overlayColor(cmd.color) ?: Color.Transparent,
                    fill = cmd.fill,
                    strokeWidth = cmd.strokeWidth.toFloat(),
                ),
            )

            is PluginDrawCommand.GradientRect -> {
                val cols = cmd.colors.mapNotNull { overlayColor(it) }
                if (cols.size >= 2) {
                    val x = cmd.x.toFloat()
                    val y = cmd.y.toFloat()
                    val w = cmd.w.toFloat()
                    val h = cmd.h.toFloat()
                    val rad = cmd.angle * PI / 180.0
                    val dx = cos(rad).toFloat()
                    val dy = sin(rad).toFloat()
                    val halfW = w / 2f
                    val halfH = h / 2f
                    val cx = x + halfW
                    val cy = y + halfH
                    val span = abs(dx) * halfW + abs(dy) * halfH
                    out.add(
                        PluginOverlayItem.GradientRect(
                            x = x,
                            y = y,
                            w = w,
                            h = h,
                            brush = Brush.linearGradient(
                                colors = cols,
                                start = Offset(cx - dx * span, cy - dy * span),
                                end = Offset(cx + dx * span, cy + dy * span),
                            ),
                            radius = cmd.radius.toFloat(),
                        ),
                    )
                }
            }

            is PluginDrawCommand.Text -> out.add(
                PluginOverlayItem.Text(
                    x = cmd.x.toFloat(),
                    y = cmd.y.toFloat(),
                    text = cmd.text,
                    color = overlayColor(cmd.color) ?: Color.Black,
                    sizeDp = cmd.size.toFloat(),
                    align = when (cmd.align) {
                        "center" -> android.graphics.Paint.Align.CENTER
                        "right" -> android.graphics.Paint.Align.RIGHT
                        else -> android.graphics.Paint.Align.LEFT
                    },
                ),
            )
        }
    }
    return out
}

/** RGBA8888 字节流 → ImageBitmap (与控件树 canvas 同一字节序: R,G,B,A) */
private fun decodeOverlayPixels(base64: String, width: Int, height: Int): ImageBitmap? {
    val bytes = try {
        Base64.decode(base64, Base64.DEFAULT)
    } catch (_: IllegalArgumentException) {
        return null
    }
    if (bytes.size != width * height * 4) return null
    return try {
        val argb = IntArray(width * height)
        var bi = 0
        for (i in argb.indices) {
            val r = bytes[bi].toInt() and 0xFF
            val g = bytes[bi + 1].toInt() and 0xFF
            val b = bytes[bi + 2].toInt() and 0xFF
            val a = bytes[bi + 3].toInt() and 0xFF
            argb[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            bi += 4
        }
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(argb, 0, width, 0, 0, width, height)
        }.asImageBitmap()
    } catch (_: Exception) {
        null
    }
}
