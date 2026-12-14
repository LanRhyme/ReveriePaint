/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostPanelUi.kt - 插件浮动面板动态图标与折叠状态信息桥 (panel.setIcon / panel.setStatus)
 *
 * 允许插件:
 * 1) 动态修改自己在工具栏/浮球里展示的面板图标 (包内路径 / workspace 图片 / base64 小图 / 矢量绘制指令 / 恢复默认), 可选持久化
 * 2) 在浮动面板收起态圆球/胶囊中展示实时状态信息 (文字 / 副文案 / 角标 / 指示色 / 进度环)
 */
package com.reverie.paint.core.plugin

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.Base64
import com.reverie.paint.core.mainSync
import com.reverie.paint.core.pluginPanelKey
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.resetPluginPanelIcon
import com.reverie.paint.core.setPluginPanelDynamicIcon
import com.reverie.paint.core.setPluginPanelStatus
import com.reverie.paint.model.plugin.PluginDrawCommand
import com.reverie.paint.model.plugin.PluginPanelCollapsedStatusParser
import com.reverie.paint.model.plugin.PluginPanelStatusResult
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginWidgetTreeParser
import com.reverie.paint.model.plugin.parseHexColor
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val MAX_ICON_BASE64_DECODED_BYTES = 64 * 1024
private const val MAX_ICON_WORKSPACE_BYTES = 512 * 1024
private const val MAX_ICON_DRAW_COMMANDS = 32
private const val PANEL_ICON_PX = 96

internal val pluginPanelUiMethods: Map<String, PluginHostHandler> = mapOf(
    "panel.setIcon" to ::handlePanelSetIcon,
    "panel.setStatus" to ::handlePanelSetStatus,
)

private fun findDeclaredPanel(ctx: PluginHostContext): Pair<InstalledPlugin, com.reverie.paint.model.plugin.PluginPanelDef>? {
    val panelId = ctx.args.optString("id", "").trim()
    if (panelId.isEmpty()) return null
    val plugin = ctx.snap.plugins.firstOrNull { it.id == ctx.pluginId } ?: return null
    val def = plugin.manifest?.panels?.firstOrNull { it.id == panelId } ?: return null
    return plugin to def
}

private fun handlePanelSetIcon(ctx: PluginHostContext): String {
    val pair = findDeclaredPanel(ctx)
        ?: return PluginHostBridge.error("panel not declared in manifest")
    val (plugin, panel) = pair
    val key = pluginPanelKey(plugin.id, panel.id)

    if (ctx.args.optBoolean("reset", false)) {
        val ok = ctx.vm.mainSync {
            ctx.vm.resetPluginPanelIcon(key, plugin.id, panel.id, panel.iconPath)
        }
        if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
        return PluginHostBridge.ok(true)
    }

    val persist = ctx.args.optBoolean("persist", false)
    val bitmap: Bitmap = when {
        ctx.args.has("commands") && !ctx.args.isNull("commands") -> {
            val arr = ctx.args.optJSONArray("commands")
                ?: return PluginHostBridge.error("commands must be an array")
            val commands = PluginWidgetTreeParser.parseDrawCommandsJson(arr, MAX_ICON_DRAW_COMMANDS)
                ?: return PluginHostBridge.error("invalid draw commands (max $MAX_ICON_DRAW_COMMANDS)")
            val logicalSize = ctx.args.optDouble("size", 48.0).let {
                if (it.isFinite()) it.coerceIn(24.0, 96.0).toFloat() else 48f
            }
            val bgArgb = ctx.args.optString("background", "").trim()
                .takeIf { it.isNotEmpty() }
                ?.let { parseHexColor(it) ?: return PluginHostBridge.error("invalid background color") }
            renderVectorIconBitmap(commands, logicalSize, bgArgb)
        }

        ctx.args.has("path") && !ctx.args.isNull("path") -> {
            val raw = ctx.args.optString("path", "")
            val rel = PluginPathGuard.normalize(raw)
                ?: return PluginHostBridge.error("unsafe icon path")
            PluginRepository.loadIconFromPath(plugin, rel, PANEL_ICON_PX)
                ?: return PluginHostBridge.error("icon file missing or invalid")
        }

        ctx.args.has("workspace") && !ctx.args.isNull("workspace") -> {
            if (PluginPermission.WORKSPACE !in ctx.granted) {
                return PluginHostBridge.error("permission denied: ${PluginPermission.WORKSPACE.wireName}")
            }
            val wsKey = ctx.args.optString("workspace", "").trim()
            val bytes = readWorkspaceIconBytes(ctx, plugin, wsKey)
                ?: return PluginHostBridge.error("workspace icon missing or invalid")
            decodeBoundedIconBitmap(bytes, PANEL_ICON_PX)
                ?: return PluginHostBridge.error("workspace icon decode failed")
        }

        ctx.args.has("base64") && !ctx.args.isNull("base64") -> {
            val rawB64 = ctx.args.optString("base64", "").trim()
            if (rawB64.length > MAX_ICON_BASE64_DECODED_BYTES * 4 / 3 + 16) {
                return PluginHostBridge.error("base64 icon exceeds 64KB")
            }
            val bytes = runCatching { Base64.decode(rawB64, Base64.DEFAULT) }.getOrNull()
                ?: return PluginHostBridge.error("invalid base64 icon")
            if (bytes.isEmpty() || bytes.size > MAX_ICON_BASE64_DECODED_BYTES) {
                return PluginHostBridge.error("base64 icon size must be 1..64KB")
            }
            decodeBoundedIconBitmap(bytes, PANEL_ICON_PX)
                ?: return PluginHostBridge.error("base64 icon decode failed")
        }

        else -> return PluginHostBridge.error("provide reset, commands, path, workspace, or base64")
    }

    val ok = ctx.vm.mainSync {
        ctx.vm.setPluginPanelDynamicIcon(key, plugin.id, panel.id, bitmap, persist)
    }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(true)
}

private fun handlePanelSetStatus(ctx: PluginHostContext): String {
    val pair = findDeclaredPanel(ctx)
        ?: return PluginHostBridge.error("panel not declared in manifest")
    val (plugin, panel) = pair
    val key = pluginPanelKey(plugin.id, panel.id)

    if (ctx.args.optBoolean("clear", false)) {
        val ok = ctx.vm.mainSync { ctx.vm.setPluginPanelStatus(key, null) }
        if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
        return PluginHostBridge.ok(true)
    }

    val status = when (val res = PluginPanelCollapsedStatusParser.parse(ctx.args)) {
        is PluginPanelStatusResult.Ok -> res.status
        is PluginPanelStatusResult.Err -> return PluginHostBridge.error(res.message)
    }

    val ok = ctx.vm.mainSync { ctx.vm.setPluginPanelStatus(key, status) }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(true)
}

private fun readWorkspaceIconBytes(
    ctx: PluginHostContext,
    plugin: InstalledPlugin,
    key: String,
): ByteArray? = try {
    val env = JSONObject(PluginWorkspace.get(ctx.vm, plugin, key, 0L, MAX_ICON_WORKSPACE_BYTES))
    val value = env.optJSONObject("value")
    when {
        !env.optBoolean("ok", false) || value == null -> null
        !value.optBoolean("eof", false) -> null
        else -> Base64.decode(value.optString("data", ""), Base64.DEFAULT)
    }
} catch (_: Throwable) {
    null
}

private fun decodeBoundedIconBitmap(bytes: ByteArray, targetPx: Int): Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        if (bounds.outWidth.toLong() * bounds.outHeight.toLong() > 2048L * 2048L) return null
        var sample = 1
        while (bounds.outWidth / sample > targetPx * 2 || bounds.outHeight / sample > targetPx * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    } catch (_: Throwable) {
        null
    }
}

private fun renderVectorIconBitmap(
    commands: List<PluginDrawCommand>,
    logicalSize: Float,
    bgArgb: Int?,
): Bitmap {
    val bmp = Bitmap.createBitmap(PANEL_ICON_PX, PANEL_ICON_PX, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    if (bgArgb != null) {
        canvas.drawColor(bgArgb)
    }
    val scale = PANEL_ICON_PX.toFloat() / logicalSize.coerceAtLeast(1f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isSubpixelText = true }

    for (cmd in commands) {
        when (cmd) {
            is PluginDrawCommand.Rect -> {
                paint.shader = null
                paint.color = parseHexColor(cmd.color) ?: 0
                paint.style = if (cmd.fill) Paint.Style.FILL else Paint.Style.STROKE
                paint.strokeWidth = cmd.strokeWidth.toFloat() * scale
                val rect = RectF(
                    cmd.x.toFloat() * scale,
                    cmd.y.toFloat() * scale,
                    (cmd.x + cmd.w).toFloat() * scale,
                    (cmd.y + cmd.h).toFloat() * scale,
                )
                val r = cmd.radius.toFloat() * scale
                if (r > 0f) canvas.drawRoundRect(rect, r, r, paint) else canvas.drawRect(rect, paint)
            }

            is PluginDrawCommand.Circle -> {
                paint.shader = null
                paint.color = parseHexColor(cmd.color) ?: 0
                paint.style = if (cmd.fill) Paint.Style.FILL else Paint.Style.STROKE
                paint.strokeWidth = cmd.strokeWidth.toFloat() * scale
                canvas.drawCircle(
                    cmd.cx.toFloat() * scale,
                    cmd.cy.toFloat() * scale,
                    cmd.r.toFloat() * scale,
                    paint,
                )
            }

            is PluginDrawCommand.Line -> {
                paint.shader = null
                paint.color = parseHexColor(cmd.color) ?: 0
                paint.style = Paint.Style.STROKE
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeWidth = cmd.strokeWidth.toFloat() * scale
                canvas.drawLine(
                    cmd.x1.toFloat() * scale,
                    cmd.y1.toFloat() * scale,
                    cmd.x2.toFloat() * scale,
                    cmd.y2.toFloat() * scale,
                    paint,
                )
            }

            is PluginDrawCommand.Path -> {
                paint.shader = null
                paint.color = parseHexColor(cmd.color) ?: 0
                paint.style = if (cmd.fill) Paint.Style.FILL else Paint.Style.STROKE
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeWidth = cmd.strokeWidth.toFloat() * scale
                val path = Path()
                cmd.points.forEachIndexed { i, (px, py) ->
                    val x = px.toFloat() * scale
                    val y = py.toFloat() * scale
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                if (cmd.closed) path.close()
                canvas.drawPath(path, paint)
            }

            is PluginDrawCommand.Arc -> {
                paint.shader = null
                paint.color = parseHexColor(cmd.color) ?: 0
                paint.style = if (cmd.fill) Paint.Style.FILL else Paint.Style.STROKE
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeWidth = cmd.strokeWidth.toFloat() * scale
                val r = cmd.r.toFloat() * scale
                val cx = cmd.cx.toFloat() * scale
                val cy = cmd.cy.toFloat() * scale
                canvas.drawArc(
                    RectF(cx - r, cy - r, cx + r, cy + r),
                    cmd.startAngle.toFloat(),
                    cmd.sweepAngle.toFloat(),
                    cmd.fill,
                    paint,
                )
            }

            is PluginDrawCommand.GradientRect -> {
                val intColors = cmd.colors.mapNotNull(::parseHexColor).toIntArray()
                if (intColors.size >= 2) {
                    val left = cmd.x.toFloat() * scale
                    val top = cmd.y.toFloat() * scale
                    val w = cmd.w.toFloat() * scale
                    val h = cmd.h.toFloat() * scale
                    val rad = Math.toRadians(cmd.angle)
                    val dx = (cos(rad) * w * 0.5).toFloat()
                    val dy = (sin(rad) * h * 0.5).toFloat()
                    val cx = left + w * 0.5f
                    val cy = top + h * 0.5f
                    paint.style = Paint.Style.FILL
                    paint.shader = LinearGradient(
                        cx - dx, cy - dy, cx + dx, cy + dy,
                        intColors, null, Shader.TileMode.CLAMP,
                    )
                    val r = cmd.radius.toFloat() * scale
                    val rect = RectF(left, top, left + w, top + h)
                    if (r > 0f) canvas.drawRoundRect(rect, r, r, paint) else canvas.drawRect(rect, paint)
                    paint.shader = null
                }
            }

            is PluginDrawCommand.Text -> {
                paint.shader = null
                paint.color = parseHexColor(cmd.color) ?: 0
                paint.style = Paint.Style.FILL
                paint.textSize = cmd.size.toFloat() * scale
                paint.textAlign = when (cmd.align) {
                    "center" -> Paint.Align.CENTER
                    "right" -> Paint.Align.RIGHT
                    else -> Paint.Align.LEFT
                }
                val fm = paint.fontMetrics
                val baseline = cmd.y.toFloat() * scale - fm.ascent
                canvas.drawText(cmd.text, cmd.x.toFloat() * scale, baseline, paint)
            }
        }
    }
    return bmp
}
