/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWidgetCanvasView.kt - 插件控件树自绘与交互画布渲染器 (矢量指令 + RGBA8888 像素缓冲)
 *                          + image 节点位图原语 (引用优先的解码 / 缓存 / 降级占位)
 *
 * 坐标以逻辑 dp 为单位 (与 manifest/tree width/height 同一坐标系);
 * 交互时支持点击 tap 与拖拽 (liveDrag 开启时按 ~32ms 节流回传 move, 松手必发 end, 拖动期本地十字准星跟手反馈)
 */
package com.reverie.paint.ui.painting.plugin

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.core.plugin.PluginDiagnostics
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.core.plugin.PluginWorkspace
import com.reverie.paint.model.plugin.PluginDrawCommand
import com.reverie.paint.model.plugin.PluginImageSource
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginWidgetCanvas
import com.reverie.paint.model.plugin.PluginWidgetImage
import com.reverie.paint.model.plugin.PluginWidgetTreeParser
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.Theme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun PluginWidgetCanvasView(
    node: PluginWidgetCanvas,
    enabled: Boolean,
    onAction: PluginWidgetAction,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    val density = LocalDensity.current
    val bgColor = node.background?.let { parseCanvasHexColor(it) } ?: colors.panelHi
    val shape = PaintCornerShape(Theme.corners.md)

    val pixelBitmap = remember(node.pixelWidth, node.pixelHeight, node.pixelsBase64) {
        decodeRgbaBitmap(node.pixelWidth, node.pixelHeight, node.pixelsBase64)
    }
    var dragPosPx by remember(node.id) { mutableStateOf<Offset?>(null) }
    var lastLiveDispatchNs by remember(node.id) { mutableStateOf(0L) }
    val textPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isSubpixelText = true
        }
    }

    fun emitPointerEvent(phase: String, posPx: Offset, widthPx: Int, heightPx: Int) {
        val id = node.id ?: return
        val xDp = (posPx.x.coerceIn(0f, widthPx.toFloat().coerceAtLeast(1f)) / density.density).toDouble()
        val yDp = (posPx.y.coerceIn(0f, heightPx.toFloat().coerceAtLeast(1f)) / density.density).toDouble()
        onAction(
            id,
            JSONObject()
                .put("x", xDp)
                .put("y", yDp)
                .put("phase", phase),
        )
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        node.label?.let { label ->
            Text(text = label, color = colors.text, fontSize = 12.sp)
        }
        val boxModifier = (if (node.width != null) Modifier.width(node.width.dp) else Modifier.fillMaxWidth())
            .height(node.height.dp)
            .clip(shape)
            .background(bgColor)
            .border(0.75.dp, colors.hairline, shape)
            .then(
                if (enabled && node.id != null) {
                    Modifier
                        .pointerInput(node.id) {
                            detectTapGestures { off ->
                                emitPointerEvent("tap", off, size.width, size.height)
                            }
                        }
                        .pointerInput(node.id, node.liveDrag) {
                            detectDragGestures(
                                onDragStart = { start ->
                                    dragPosPx = start
                                    if (node.liveDrag) {
                                        lastLiveDispatchNs = System.nanoTime()
                                        emitPointerEvent("move", start, size.width, size.height)
                                    }
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val p = change.position
                                    dragPosPx = p
                                    if (node.liveDrag) {
                                        val now = System.nanoTime()
                                        if (now - lastLiveDispatchNs >= 32_000_000L) {
                                            lastLiveDispatchNs = now
                                            emitPointerEvent("move", p, size.width, size.height)
                                        }
                                    }
                                },
                                onDragEnd = {
                                    val p = dragPosPx
                                    dragPosPx = null
                                    if (p != null) {
                                        emitPointerEvent("end", p, size.width, size.height)
                                    }
                                },
                                onDragCancel = {
                                    dragPosPx = null
                                },
                            )
                        }
                } else {
                    Modifier
                },
            )

        Box(modifier = boxModifier) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val dp = density.density
                if (pixelBitmap != null) {
                    drawImage(
                        image = pixelBitmap,
                        dstSize = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
                    )
                }

                for (cmd in node.commands) {
                    when (cmd) {
                        is PluginDrawCommand.Rect -> {
                            val c = parseCanvasHexColor(cmd.color) ?: Color.Transparent
                            val style = if (cmd.fill) Fill else Stroke(width = cmd.strokeWidth.toFloat() * dp)
                            val tl = Offset(cmd.x.toFloat() * dp, cmd.y.toFloat() * dp)
                            val sz = Size(cmd.w.toFloat() * dp, cmd.h.toFloat() * dp)
                            if (cmd.radius > 0.0) {
                                val r = cmd.radius.toFloat() * dp
                                drawRoundRect(c, tl, sz, CornerRadius(r, r), style = style)
                            } else {
                                drawRect(c, tl, sz, style = style)
                            }
                        }

                        is PluginDrawCommand.Circle -> {
                            val c = parseCanvasHexColor(cmd.color) ?: Color.Transparent
                            val style = if (cmd.fill) Fill else Stroke(width = cmd.strokeWidth.toFloat() * dp)
                            drawCircle(
                                color = c,
                                radius = cmd.r.toFloat() * dp,
                                center = Offset(cmd.cx.toFloat() * dp, cmd.cy.toFloat() * dp),
                                style = style,
                            )
                        }

                        is PluginDrawCommand.Line -> {
                            val c = parseCanvasHexColor(cmd.color) ?: Color.Transparent
                            drawLine(
                                color = c,
                                start = Offset(cmd.x1.toFloat() * dp, cmd.y1.toFloat() * dp),
                                end = Offset(cmd.x2.toFloat() * dp, cmd.y2.toFloat() * dp),
                                strokeWidth = cmd.strokeWidth.toFloat() * dp,
                                cap = StrokeCap.Round,
                            )
                        }

                        is PluginDrawCommand.Path -> {
                            val c = parseCanvasHexColor(cmd.color) ?: Color.Transparent
                            val p = Path()
                            cmd.points.forEachIndexed { idx, (px, py) ->
                                val sx = px.toFloat() * dp
                                val sy = py.toFloat() * dp
                                if (idx == 0) p.moveTo(sx, sy) else p.lineTo(sx, sy)
                            }
                            if (cmd.closed) p.close()
                            val style = if (cmd.fill) {
                                Fill
                            } else {
                                Stroke(
                                    width = cmd.strokeWidth.toFloat() * dp,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                )
                            }
                            drawPath(path = p, color = c, style = style)
                        }

                        is PluginDrawCommand.Arc -> {
                            val c = parseCanvasHexColor(cmd.color) ?: Color.Transparent
                            val rPx = cmd.r.toFloat() * dp
                            val cxPx = cmd.cx.toFloat() * dp
                            val cyPx = cmd.cy.toFloat() * dp
                            val style = if (cmd.fill) {
                                Fill
                            } else {
                                Stroke(width = cmd.strokeWidth.toFloat() * dp, cap = StrokeCap.Round)
                            }
                            drawArc(
                                color = c,
                                startAngle = cmd.startAngle.toFloat(),
                                sweepAngle = cmd.sweepAngle.toFloat(),
                                useCenter = cmd.fill,
                                topLeft = Offset(cxPx - rPx, cyPx - rPx),
                                size = Size(rPx * 2f, rPx * 2f),
                                style = style,
                            )
                        }

                        is PluginDrawCommand.GradientRect -> {
                            val cols = cmd.colors.mapNotNull { parseCanvasHexColor(it) }
                            if (cols.size >= 2) {
                                val xPx = cmd.x.toFloat() * dp
                                val yPx = cmd.y.toFloat() * dp
                                val wPx = cmd.w.toFloat() * dp
                                val hPx = cmd.h.toFloat() * dp
                                val rad = cmd.angle * PI / 180.0
                                val dx = cos(rad).toFloat()
                                val dy = sin(rad).toFloat()
                                val halfW = wPx / 2f
                                val halfH = hPx / 2f
                                val center = Offset(xPx + halfW, yPx + halfH)
                                val span = kotlin.math.abs(dx) * halfW + kotlin.math.abs(dy) * halfH
                                val brush = Brush.linearGradient(
                                    colors = cols,
                                    start = Offset(center.x - dx * span, center.y - dy * span),
                                    end = Offset(center.x + dx * span, center.y + dy * span),
                                )
                                if (cmd.radius > 0.0) {
                                    val r = cmd.radius.toFloat() * dp
                                    drawRoundRect(
                                        brush = brush,
                                        topLeft = Offset(xPx, yPx),
                                        size = Size(wPx, hPx),
                                        cornerRadius = CornerRadius(r, r),
                                    )
                                } else {
                                    drawRect(
                                        brush = brush,
                                        topLeft = Offset(xPx, yPx),
                                        size = Size(wPx, hPx),
                                    )
                                }
                            }
                        }

                        is PluginDrawCommand.Text -> {
                            val c = parseCanvasHexColor(cmd.color) ?: colors.text
                            textPaint.color = c.toArgb()
                            textPaint.textSize = cmd.size.toFloat() * dp
                            textPaint.textAlign = when (cmd.align) {
                                "center" -> Paint.Align.CENTER
                                "right" -> Paint.Align.RIGHT
                                else -> Paint.Align.LEFT
                            }
                            drawIntoCanvas { canvas ->
                                canvas.nativeCanvas.drawText(
                                    cmd.text,
                                    cmd.x.toFloat() * dp,
                                    cmd.y.toFloat() * dp,
                                    textPaint,
                                )
                            }
                        }
                    }
                }

                // 拖动时绘制本地 60fps 十字准星视觉反馈
                val cur = dragPosPx
                if (cur != null) {
                    val cx = cur.x.coerceIn(0f, size.width)
                    val cy = cur.y.coerceIn(0f, size.height)
                    val rOuter = 7f * dp
                    drawCircle(
                        color = colors.onAccent,
                        radius = rOuter,
                        center = Offset(cx, cy),
                        style = Stroke(width = 2f * dp),
                    )
                    drawCircle(
                        color = colors.accent,
                        radius = rOuter - 1.5f * dp,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.5f * dp),
                    )
                }
            }
        }
    }
}

private fun parseCanvasHexColor(hex: String): Color? = runCatching {
    Color(android.graphics.Color.parseColor(hex))
}.getOrNull()

private fun decodeRgbaBitmap(w: Int?, h: Int?, b64: String?): androidx.compose.ui.graphics.ImageBitmap? {
    if (w == null || h == null || b64 == null) return null
    return runCatching {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        if (bytes.size != w * h * 4) return null
        val argb = IntArray(w * h)
        var bi = 0
        for (i in argb.indices) {
            val r = bytes[bi].toInt() and 0xFF
            val g = bytes[bi + 1].toInt() and 0xFF
            val b = bytes[bi + 2].toInt() and 0xFF
            val a = bytes[bi + 3].toInt() and 0xFF
            argb[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            bi += 4
        }
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(argb, 0, w, 0, 0, w, h)
        }.asImageBitmap()
    }.getOrNull()
}

// ---------------------------------------------------------------------------------------------
// image 节点: 位图原语 (引用优先 → 进程级 LRU 缓存 → 显式错误占位)
// ---------------------------------------------------------------------------------------------

/** 一次位图请求: 引用身份 + 目标解码边长 (px) */
private data class PluginImageRequest(
    val pluginId: String,
    val installedAt: Long,
    val source: PluginImageSource,
    val targetWidthPx: Int,
    val targetHeightPx: Int,
)

/** 位图节点的三态: 载入中 / 就绪 / 显式失败 (失败一律降级为占位, 不留白块、不崩) */
internal sealed interface PluginImageOutcome {
    data object Pending : PluginImageOutcome
    data class Ready(val bitmap: ImageBitmap) : PluginImageOutcome
    data class Failed(val reason: String) : PluginImageOutcome
}

/**
 * 插件位图解码与缓存 (进程级, 跨重入复用)。
 *
 * - 缓存键 = 插件 id + 安装时间 + 引用身份 + rev + 目标边长; 覆盖升级/重装 (installedAt 变) 自动失效,
 *   同一 workspace key 字节被覆盖时由插件换 rev 失效。
 * - 内存上限: 单张 ≤ MAX_IMAGE_PIXELS, 缓存合计 ≤ 12 MiB / 48 条, LRU 淘汰; 淘汰**不 recycle**
 *   (位图可能仍被 HWUI 消费, 交给 GC)。
 * - 同一键的并发请求合并成一次解码 (列表里几十项引用同一张图时只解码一次)。
 * - 内联 base64 不进全局缓存 (键里会长期持有大字符串), 只在组合内按节点记忆。
 */
private object PluginImageStore {

    private const val MAX_ENTRIES = 48
    private const val MAX_BYTES = 12L * 1024 * 1024
    private const val MAX_DECODE_EDGE_PX = 2048

    private val lock = Any()
    private val cache = LinkedHashMap<String, ImageBitmap>()
    private var cacheBytes = 0L
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<PluginImageOutcome>>()

    suspend fun load(
        request: PluginImageRequest,
        vm: PaintViewModel,
        plugin: InstalledPlugin,
    ): PluginImageOutcome {
        val key = if (request.source is PluginImageSource.Inline) null else cacheKeyOf(request)
        if (key == null) return decode(request, vm, plugin)
        peekKey(key)?.let { return PluginImageOutcome.Ready(it) }
        val mine = CompletableDeferred<PluginImageOutcome>()
        val running = inFlight.putIfAbsent(key, mine)
        if (running != null) return running.await()
        return try {
            val outcome = decode(request, vm, plugin)
            if (outcome is PluginImageOutcome.Ready) put(key, outcome.bitmap)
            mine.complete(outcome)
            outcome
        } catch (t: Throwable) {
            val failed = PluginImageOutcome.Failed("exception ${t.javaClass.simpleName}")
            mine.complete(failed)
            // 取消必须继续向上抛, 否则等待同一键的其它协程会永远挂住
            if (t is CancellationException) throw t
            failed
        } finally {
            inFlight.remove(key, mine)
        }
    }

    /** 组合期同步探缓存 (纯内存, 不做 IO): 命中就直接出图, 列表滚动与重入不闪占位 */
    fun peek(request: PluginImageRequest): PluginImageOutcome? {
        if (request.source is PluginImageSource.Inline) return null
        return peekKey(cacheKeyOf(request))?.let { PluginImageOutcome.Ready(it) }
    }

    private fun peekKey(key: String): ImageBitmap? = synchronized(lock) {
        // 命中即挪到队尾, 淘汰时先掉最久未用的
        val existing = cache[key]
        if (existing != null) {
            cache.remove(key)
            cache[key] = existing
        }
        existing
    }

    private fun cacheKeyOf(request: PluginImageRequest): String = buildString {
        append(request.pluginId).append('|').append(request.installedAt).append('|')
        when (val source = request.source) {
            is PluginImageSource.Workspace -> append("ws|").append(source.key).append('|').append(source.rev.orEmpty())
            is PluginImageSource.Package -> append("pkg|").append(source.path).append('|').append(source.rev.orEmpty())
            is PluginImageSource.Inline -> append("inline")
        }
        append('|').append(request.targetWidthPx).append('x').append(request.targetHeightPx)
    }

    private fun put(key: String, bitmap: ImageBitmap) {
        val bytes = bitmap.width.toLong() * bitmap.height.toLong() * 4L
        synchronized(lock) {
            cache.remove(key)?.let { cacheBytes -= it.width.toLong() * it.height.toLong() * 4L }
            cache[key] = bitmap
            cacheBytes += bytes
            val iterator = cache.entries.iterator()
            while (iterator.hasNext() && (cache.size > MAX_ENTRIES || cacheBytes > MAX_BYTES)) {
                val eldest = iterator.next()
                cacheBytes -= eldest.value.width.toLong() * eldest.value.height.toLong() * 4L
                iterator.remove()
            }
        }
    }

    /** 取字节 + 按显示尺寸降采样解码; 任何一步失败都返回带原因的 Failed */
    private fun decode(
        request: PluginImageRequest,
        vm: PaintViewModel,
        plugin: InstalledPlugin,
    ): PluginImageOutcome {
        if (!plugin.enabled || plugin.isBroken) {
            return PluginImageOutcome.Failed("plugin disabled or damaged")
        }
        val bytes = when (val source = request.source) {
            is PluginImageSource.Workspace -> {
                if (PluginPermission.WORKSPACE !in plugin.granted) {
                    return PluginImageOutcome.Failed("workspace permission not granted")
                }
                readWorkspaceBytes(vm, plugin, source.key)
                    ?: return PluginImageOutcome.Failed("workspace key unavailable or too large")
            }

            is PluginImageSource.Package ->
                PluginRepository.readEntryBytes(
                    plugin = plugin,
                    relativePath = source.path,
                    cap = PluginWidgetTreeParser.MAX_IMAGE_SOURCE_BYTES,
                ) ?: return PluginImageOutcome.Failed("package entry unavailable or too large")

            is PluginImageSource.Inline ->
                runCatching { Base64.decode(source.dataBase64, Base64.DEFAULT) }.getOrNull()
                    ?: return PluginImageOutcome.Failed("inline base64 invalid")
        }
        if (bytes.isEmpty()) return PluginImageOutcome.Failed("empty source")
        val bitmap = decodeBounded(bytes, request.targetWidthPx, request.targetHeightPx)
            ?: return PluginImageOutcome.Failed("decode failed or exceeds pixel budget")
        return PluginImageOutcome.Ready(bitmap)
    }

    /** 只读本插件自己的工作区条目; 超过上限的条目直接拒 (不做静默截断) */
    private fun readWorkspaceBytes(vm: PaintViewModel, plugin: InstalledPlugin, key: String): ByteArray? = try {
        val cap = PluginWidgetTreeParser.MAX_IMAGE_SOURCE_BYTES
        val envelope = JSONObject(PluginWorkspace.get(vm, plugin, key, 0L, cap.toInt()))
        val value = envelope.optJSONObject("value")
        when {
            !envelope.optBoolean("ok", false) || value == null -> null
            !value.optBoolean("eof", false) -> null
            else -> Base64.decode(value.optString("data", ""), Base64.DEFAULT)
        }
    } catch (_: Throwable) {
        null
    }

    /** 先读边界再按目标尺寸降采样, 全程不整体解码超大图 */
    private fun decodeBounded(bytes: ByteArray, targetWidthPx: Int, targetHeightPx: Int): ImageBitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val srcWidth = bounds.outWidth
        val srcHeight = bounds.outHeight
        when {
            srcWidth <= 0 || srcHeight <= 0 -> null
            srcWidth.toLong() * srcHeight.toLong() > PluginWidgetTreeParser.MAX_IMAGE_SOURCE_PIXELS -> null
            else -> {
                val wantWidth = targetWidthPx.coerceIn(1, MAX_DECODE_EDGE_PX)
                val wantHeight = targetHeightPx.coerceIn(1, MAX_DECODE_EDGE_PX)
                var sample = 1
                while (srcWidth / sample > wantWidth * 2 || srcHeight / sample > wantHeight * 2) {
                    sample *= 2
                }
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                when {
                    bitmap == null -> null
                    bitmap.width.toLong() * bitmap.height.toLong() >
                        PluginWidgetTreeParser.MAX_IMAGE_PIXELS -> {
                        bitmap.recycle()
                        null
                    }

                    else -> bitmap.asImageBitmap()
                }
            }
        }
    } catch (_: Throwable) {
        null
    }
}

/**
 * image 节点渲染: 位图只来自插件自己的命名空间 (workspace / package) 或小图内联。
 *
 * 解码在 IO 线程; 引用解析失败 / 字节超限 / 尺寸非法一律降级为显式错误占位 (原因写插件诊断日志)。
 */
@Composable
internal fun PluginWidgetImageView(
    node: PluginWidgetImage,
    vm: PaintViewModel?,
    pluginId: String?,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    val density = LocalDensity.current
    val shape = RoundedCornerShape(node.radius.dp)
    val plugin = vm?.installedPlugins?.firstOrNull { it.id == pluginId }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        node.label?.let { label ->
            Text(text = label, color = colors.text, fontSize = 12.sp)
        }
        BoxWithConstraints(
            modifier = (if (node.width != null) Modifier.width(node.width.dp) else Modifier.fillMaxWidth())
                .height(node.height.dp)
                .clip(shape)
                .background(colors.panelHi)
                .border(0.75.dp, colors.hairline, shape),
            contentAlignment = Alignment.Center,
        ) {
            val targetWidthPx = if (node.width != null) {
                with(density) { node.width.dp.toPx() }
            } else {
                constraints.maxWidth.toFloat()
            }
            val targetHeightPx = with(density) { node.height.dp.toPx() }
            val request = PluginImageRequest(
                pluginId = pluginId.orEmpty(),
                installedAt = plugin?.installedAt ?: 0L,
                source = node.source,
                targetWidthPx = targetWidthPx.toInt().coerceAtLeast(1),
                targetHeightPx = targetHeightPx.toInt().coerceAtLeast(1),
            )
            var outcome by remember(request) {
                mutableStateOf(PluginImageStore.peek(request) ?: PluginImageOutcome.Pending)
            }
            LaunchedEffect(request, plugin?.id, plugin?.enabled, plugin?.installedAt) {
                val host = vm
                val target = plugin
                if (host == null || target == null || pluginId.isNullOrEmpty()) {
                    outcome = PluginImageOutcome.Failed("no plugin namespace")
                    return@LaunchedEffect
                }
                val loaded = withContext(Dispatchers.IO) { PluginImageStore.load(request, host, target) }
                outcome = loaded
                if (loaded is PluginImageOutcome.Failed) {
                    PluginDiagnostics.log(
                        "widget.imageError",
                        "plugin" to pluginId,
                        "reason" to loaded.reason,
                    )
                }
            }

            when (val current = outcome) {
                is PluginImageOutcome.Ready -> Image(
                    bitmap = current.bitmap,
                    contentDescription = node.label,
                    contentScale = when (node.fit) {
                        "cover" -> ContentScale.Crop
                        "fill" -> ContentScale.FillBounds
                        else -> ContentScale.Fit
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                is PluginImageOutcome.Failed -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.padding(horizontal = 6.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_alert_triangle),
                        contentDescription = null,
                        tint = colors.error,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(R.string.canvas_toast_image_load_failed),
                        color = colors.error,
                        fontSize = 10.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                PluginImageOutcome.Pending -> CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 1.5.dp,
                    color = colors.accent,
                )
            }
        }
    }
}
