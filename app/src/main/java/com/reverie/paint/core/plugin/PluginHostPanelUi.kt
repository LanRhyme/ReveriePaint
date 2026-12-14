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
import com.reverie.paint.core.closePluginDialog
import com.reverie.paint.core.closePluginPanel
import com.reverie.paint.core.ensurePluginPanelStateLoaded
import com.reverie.paint.core.mainSync
import com.reverie.paint.core.openPluginPanel
import com.reverie.paint.core.openPluginPanelKeys
import com.reverie.paint.core.pluginDialogSession
import com.reverie.paint.core.pluginPanelCollapsed
import com.reverie.paint.core.pluginPanelKey
import com.reverie.paint.core.pluginPanelPositions
import com.reverie.paint.core.pluginPanelSizes
import com.reverie.paint.core.pluginPanelSurfaces
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.resetPluginPanelIcon
import com.reverie.paint.core.setPluginPanelBounds
import com.reverie.paint.core.setPluginPanelDynamicIcon
import com.reverie.paint.core.setPluginPanelStatus
import com.reverie.paint.core.showActionToast
import com.reverie.paint.model.PLUGIN_PANEL_ANCHORS
import com.reverie.paint.model.PLUGIN_PANEL_RUNTIME_HEIGHT_RANGE
import com.reverie.paint.model.PLUGIN_PANEL_RUNTIME_WIDTH_RANGE
import com.reverie.paint.model.isFloatingWindowPositioned
import com.reverie.paint.model.plugin.PluginDrawCommand
import com.reverie.paint.model.plugin.PluginPanelCollapsedStatusParser
import com.reverie.paint.model.plugin.PluginPanelStatusResult
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginWidgetTreeParser
import com.reverie.paint.model.plugin.parseHexColor
import com.reverie.paint.model.resolvePluginPanelAnchorOrigin
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val MAX_ICON_BASE64_DECODED_BYTES = 64 * 1024
private const val MAX_ICON_WORKSPACE_BYTES = 512 * 1024
private const val MAX_ICON_DRAW_COMMANDS = 32
private const val PANEL_ICON_PX = 96
private const val MAX_TOAST_MESSAGE_LEN = 120

internal val pluginPanelUiMethods: Map<String, PluginHostHandler> = mapOf(
    "panel.open" to ::handlePanelOpen,
    "panel.close" to ::handlePanelClose,
    "panel.list" to ::handlePanelList,
    "panel.setBounds" to ::handlePanelSetBounds,
    "panel.getBounds" to ::handlePanelGetBounds,
    "panel.setIcon" to ::handlePanelSetIcon,
    "panel.setStatus" to ::handlePanelSetStatus,
    "dialog.close" to ::handleDialogClose,
    "ui.toast" to ::handleUiToast,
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

private fun handlePanelOpen(ctx: PluginHostContext): String = applyPanelWindowControl(ctx, openPanel = true)

private fun handlePanelClose(ctx: PluginHostContext): String {
    val pair = findDeclaredPanel(ctx)
        ?: return PluginHostBridge.error("panel not declared in manifest")
    val key = pluginPanelKey(pair.first.id, pair.second.id)
    val ok = ctx.vm.mainSync { ctx.vm.closePluginPanel(key) }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(true)
}

private fun handlePanelSetBounds(ctx: PluginHostContext): String = applyPanelWindowControl(ctx, openPanel = false)

private fun handlePanelList(ctx: PluginHostContext): String {
    val plugin = ctx.snap.plugins.firstOrNull { it.id == ctx.pluginId }
        ?: return PluginHostBridge.error("plugin unavailable")
    val panels = plugin.manifest?.panels.orEmpty()
    val arr = JSONArray()
    val ok = ctx.vm.mainSync {
        ctx.vm.ensurePluginPanelStateLoaded()
        for (p in panels) {
            val key = pluginPanelKey(plugin.id, p.id)
            val snap = buildBoundsSnapshot(ctx, key, p).put("name", p.name)
            arr.put(snap)
        }
    }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(JSONObject().put("panels", arr))
}

private fun handleDialogClose(ctx: PluginHostContext): String {
    val targetDialogId = (ctx.args.opt("id") as? String)?.trim()?.takeIf { it.isNotEmpty() }
    var closed = false
    val ok = ctx.vm.mainSync {
        val cur = ctx.vm.pluginDialogSession
        if (cur != null && cur.pluginId == ctx.pluginId &&
            (targetDialogId == null || cur.dialogId == targetDialogId)
        ) {
            ctx.vm.closePluginDialog()
            closed = true
        }
    }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(JSONObject().put("closed", closed))
}

private fun handleUiToast(ctx: PluginHostContext): String {
    val raw = ctx.args.opt("message") as? String
        ?: return PluginHostBridge.error("message must be a string")
    val clean = raw.trim()
    if (clean.isEmpty()) return PluginHostBridge.error("message must not be blank")
    if (clean.length > MAX_TOAST_MESSAGE_LEN) {
        return PluginHostBridge.error("message too long (max $MAX_TOAST_MESSAGE_LEN)")
    }
    val ok = ctx.vm.mainSync { ctx.vm.showActionToast(clean) }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(true)
}

private fun handlePanelGetBounds(ctx: PluginHostContext): String {
    val pair = findDeclaredPanel(ctx)
        ?: return PluginHostBridge.error("panel not declared in manifest")
    val (plugin, panel) = pair
    val key = pluginPanelKey(plugin.id, panel.id)
    var outJson: JSONObject? = null
    val ok = ctx.vm.mainSync {
        ctx.vm.ensurePluginPanelStateLoaded()
        outJson = buildBoundsSnapshot(ctx, key, panel)
    }
    if (!ok || outJson == null) return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(outJson!!)
}

private fun applyPanelWindowControl(ctx: PluginHostContext, openPanel: Boolean): String {
    val pair = findDeclaredPanel(ctx)
        ?: return PluginHostBridge.error("panel not declared in manifest")
    val (plugin, panel) = pair
    val key = pluginPanelKey(plugin.id, panel.id)
    val args = ctx.args

    val reset = args.optBoolean("reset", false)
    val persist = args.optBoolean("persist", false)
    val widthDp: Int? = if (args.has("width") && !args.isNull("width")) {
        val raw = args.optDouble("width", Double.NaN)
        if (!raw.isFinite()) return PluginHostBridge.error("width must be a number")
        raw.roundToInt().coerceIn(PLUGIN_PANEL_RUNTIME_WIDTH_RANGE)
    } else {
        null
    }
    val heightDp: Int? = if (args.has("height") && !args.isNull("height")) {
        val raw = args.optDouble("height", Double.NaN)
        if (!raw.isFinite()) return PluginHostBridge.error("height must be a number")
        raw.roundToInt().coerceIn(PLUGIN_PANEL_RUNTIME_HEIGHT_RANGE)
    } else {
        null
    }
    val anchor = if (args.has("anchor") && !args.isNull("anchor")) {
        val a = args.optString("anchor", "").trim().lowercase()
        if (a.isNotEmpty() && a !in PLUGIN_PANEL_ANCHORS) {
            return PluginHostBridge.error("unsupported anchor: $a")
        }
        a.ifEmpty { null }
    } else {
        null
    }
    val unit = args.optString("unit", "dp").trim().lowercase().ifEmpty { "dp" }
    if (unit != "dp" && unit != "ratio" && unit != "px") {
        return PluginHostBridge.error("unit must be dp, ratio, or px")
    }
    val xVal: Float? = if (args.has("x") && !args.isNull("x")) {
        val v = args.optDouble("x", Double.NaN)
        if (!v.isFinite()) return PluginHostBridge.error("x must be a number")
        v.toFloat()
    } else {
        null
    }
    val yVal: Float? = if (args.has("y") && !args.isNull("y")) {
        val v = args.optDouble("y", Double.NaN)
        if (!v.isFinite()) return PluginHostBridge.error("y must be a number")
        v.toFloat()
    } else {
        null
    }
    val offXDp = args.optDouble("offsetX", 0.0).let { if (it.isFinite()) it.toFloat() else 0f }
    val offYDp = args.optDouble("offsetY", 0.0).let { if (it.isFinite()) it.toFloat() else 0f }
    val collapsedOpt: Boolean? = if (args.has("collapsed") && !args.isNull("collapsed")) {
        val raw = args.opt("collapsed")
        if (raw !is Boolean) return PluginHostBridge.error("collapsed must be boolean")
        raw
    } else {
        null
    }
    val hasPositionChange = anchor != null || xVal != null || yVal != null
    if (!openPanel && !reset && widthDp == null && heightDp == null && !hasPositionChange && collapsedOpt == null) {
        return PluginHostBridge.error("provide width, height, anchor, x, y, collapsed, or reset")
    }

    var snapshot: JSONObject? = null
    val ok = ctx.vm.mainSync {
        val vm = ctx.vm
        vm.ensurePluginPanelStateLoaded()
        val density = if (vm.isAppContextReady()) {
            vm.appContext.resources.displayMetrics.density.coerceAtLeast(0.5f)
        } else {
            1f
        }
        val hostW = vm.floatingHostWidthPx.takeIf { it > 0f }
            ?: (if (vm.isAppContextReady()) vm.appContext.resources.displayMetrics.widthPixels.toFloat() else 1280f)
        val hostH = vm.floatingHostHeightPx.takeIf { it > 0f }
            ?: (if (vm.isAppContextReady()) vm.appContext.resources.displayMetrics.heightPixels.toFloat() else 800f)

        val runtimeSize = vm.pluginPanelSizes[key]
        val surfaceTree = vm.pluginPanelSurfaces[key]?.tree
        val effWidthDp = (widthDp
            ?: runtimeSize?.first?.takeIf { it > 0 }
            ?: panel.width
            ?: surfaceTree?.width
            ?: 212).coerceIn(PLUGIN_PANEL_RUNTIME_WIDTH_RANGE)
        val effHeightDp = (heightDp
            ?: runtimeSize?.second?.takeIf { it > 0 }
            ?: panel.height
            ?: 240).coerceIn(PLUGIN_PANEL_RUNTIME_HEIGHT_RANGE)

        val originPx = if (hasPositionChange) {
            val effAnchor = anchor ?: if (xVal == null && yVal == null) "center" else null
            resolvePluginPanelAnchorOrigin(
                anchor = effAnchor,
                x = xVal,
                y = yVal,
                unit = unit,
                offsetXDp = offXDp,
                offsetYDp = offYDp,
                cursorPx = PluginPointerTracker.latestScreenPos(),
                panelWidthPx = effWidthDp * density,
                panelHeightPx = (effHeightDp + 24) * density,
                hostWidthPx = hostW,
                hostHeightPx = hostH,
                density = density,
            )
        } else {
            null
        }

        if (reset || widthDp != null || heightDp != null || originPx != null || collapsedOpt != null) {
            vm.setPluginPanelBounds(
                key = key,
                widthDp = widthDp,
                heightDp = heightDp,
                xPx = originPx?.first,
                yPx = originPx?.second,
                collapsed = collapsedOpt,
                persist = persist,
                reset = reset,
            )
        }
        if (openPanel) {
            vm.openPluginPanel(key)
        }
        snapshot = buildBoundsSnapshot(ctx, key, panel)
    }
    if (!ok || snapshot == null) return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(snapshot!!)
}

private fun buildBoundsSnapshot(
    ctx: PluginHostContext,
    key: String,
    panel: com.reverie.paint.model.plugin.PluginPanelDef,
): JSONObject {
    val vm = ctx.vm
    val density = if (vm.isAppContextReady()) {
        vm.appContext.resources.displayMetrics.density.coerceAtLeast(0.5f)
    } else {
        1f
    }
    val hostW = vm.floatingHostWidthPx.takeIf { it > 0f }
        ?: (if (vm.isAppContextReady()) vm.appContext.resources.displayMetrics.widthPixels.toFloat() else 0f)
    val hostH = vm.floatingHostHeightPx.takeIf { it > 0f }
        ?: (if (vm.isAppContextReady()) vm.appContext.resources.displayMetrics.heightPixels.toFloat() else 0f)
    val runtimeSize = vm.pluginPanelSizes[key]
    val surfaceTree = vm.pluginPanelSurfaces[key]?.tree
    val widthDp = (runtimeSize?.first?.takeIf { it > 0 }
        ?: panel.width
        ?: surfaceTree?.width
        ?: 212).coerceIn(PLUGIN_PANEL_RUNTIME_WIDTH_RANGE)
    val heightDp = (runtimeSize?.second?.takeIf { it > 0 }
        ?: panel.height
        ?: 0)
    val pos = vm.pluginPanelPositions[key]?.takeIf { isFloatingWindowPositioned(it.first, it.second) }
    val xDp = if (pos != null) (pos.first / density).toDouble() else JSONObject.NULL
    val yDp = if (pos != null) (pos.second / density).toDouble() else JSONObject.NULL
    return JSONObject()
        .put("id", panel.id)
        .put("open", key in vm.openPluginPanelKeys)
        .put("collapsed", key in vm.pluginPanelCollapsed)
        .put("width", widthDp)
        .put("height", if (heightDp > 0) heightDp else JSONObject.NULL)
        .put("x", xDp)
        .put("y", yDp)
        .put("viewportWidth", (hostW / density).toDouble())
        .put("viewportHeight", (hostH / density).toDouble())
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
