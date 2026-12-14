/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostExtras.kt - 色板颜色微调 / 最近色查询 / 选区剪贴板能力补充
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.R
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.addColorToPalette
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.getString
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.mainSync
import com.reverie.paint.core.notifyLayerChanged
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.refreshCanvasEditCapabilities
import com.reverie.paint.core.removeColorFromPalette
import com.reverie.paint.model.plugin.PluginPalettePack
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

private val HEX_COLOR_STRICT = Regex("^#[0-9a-fA-F]{6}$")

internal val pluginExtrasMethods: Map<String, PluginHostHandler> = mapOf(
    "colors.recent" to ::handleColorsRecent,
    "palettes.addColor" to ::handlePalettesAddColor,
    "palettes.removeColor" to ::handlePalettesRemoveColor,
    "selection.copy" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.SELECTION_WRITE)) return@to ctx.denied(PluginPermission.SELECTION_WRITE)
        handleSelectionClipboardCopyOrCut(ctx, cut = false)
    },
    "selection.cut" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.SELECTION_WRITE)) return@to ctx.denied(PluginPermission.SELECTION_WRITE)
        handleSelectionClipboardCopyOrCut(ctx, cut = true)
    },
    "selection.paste" to ::handleSelectionPaste,
)

private fun handleColorsRecent(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.PALETTE_READ)) return ctx.denied(PluginPermission.PALETTE_READ)
    val recent = ctx.vm.mainRead { ctx.vm.recentColors.toList() }
        ?: return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(JSONObject().put("colors", JSONArray(recent)))
}

private fun handlePalettesAddColor(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.PALETTE_WRITE)) return ctx.denied(PluginPermission.PALETTE_WRITE)
    val id = (ctx.args.opt("id") as? String)?.trim().orEmpty()
    if (id.isEmpty()) return PluginHostBridge.error("id required")
    val color = (ctx.args.opt("color") as? String)?.trim().orEmpty()
    if (!HEX_COLOR_STRICT.matches(color)) return PluginHostBridge.error("color must be #RRGGBB")

    var err: String? = null
    var count = 0
    val ok = ctx.vm.mainSync {
        val target = ctx.vm.userPalettes.firstOrNull { it.id == id }
        if (target == null) {
            err = "unknown palette"
            return@mainSync
        }
        if (target.colors.size >= PluginPalettePack.MAX_COLORS) {
            err = "palette color limit reached"
            return@mainSync
        }
        ctx.vm.addColorToPalette(id, color.uppercase())
        count = ctx.vm.userPalettes.firstOrNull { it.id == id }?.colors?.size ?: target.colors.size
    }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    err?.let { return PluginHostBridge.error(it) }
    return PluginHostBridge.ok(JSONObject().put("id", id).put("count", count))
}

private fun handlePalettesRemoveColor(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.PALETTE_WRITE)) return ctx.denied(PluginPermission.PALETTE_WRITE)
    val id = (ctx.args.opt("id") as? String)?.trim().orEmpty()
    if (id.isEmpty()) return PluginHostBridge.error("id required")
    val rawIndex = ctx.args.opt("index")
    if (rawIndex is Boolean || rawIndex !is Number || !rawIndex.toDouble().isFinite() || rawIndex.toDouble() % 1.0 != 0.0) {
        return PluginHostBridge.error("index must be an integer")
    }
    val index = rawIndex.toInt()

    var err: String? = null
    var count = 0
    val ok = ctx.vm.mainSync {
        val target = ctx.vm.userPalettes.firstOrNull { it.id == id }
        if (target == null) {
            err = "unknown palette"
            return@mainSync
        }
        if (index !in target.colors.indices) {
            err = "index out of range"
            return@mainSync
        }
        ctx.vm.removeColorFromPalette(id, index)
        count = ctx.vm.userPalettes.firstOrNull { it.id == id }?.colors?.size ?: 0
    }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    err?.let { return PluginHostBridge.error(it) }
    return PluginHostBridge.ok(JSONObject().put("id", id).put("count", count))
}

private fun handleSelectionClipboardCopyOrCut(ctx: PluginHostContext, cut: Boolean): String {
    if (cut && !ctx.layerEditable(ctx.snap.currentLayerIndex)) return ctx.notEditable()

    val success = ctx.vm.engineSync(notify = cut) {
        val caps = ReverieCoreBridge.canvasClipboardCapabilities()
        val required = if (cut) 2 else 1
        if ((caps and required) != 0) {
            ReverieCoreBridge.copyCanvasToClipboard(cut)
        } else {
            false
        }
    } ?: return ctx.vm.pluginSyncFailure("engine timeout")
    if (!success) {
        return PluginHostBridge.error(if (cut) "cannot cut selection" else "cannot copy selection")
    }
    ctx.vm.mainSync { ctx.vm.refreshCanvasEditCapabilities() }
    return PluginHostBridge.ok(true)
}

private fun handleSelectionPaste(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return ctx.denied(PluginPermission.LAYER_WRITE)
    val defaultName = (ctx.args.opt("name") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        ?: ctx.vm.getString(R.string.canvas_edit_pasted_layer)

    val newIndex = ctx.vm.engineSync(notify = true) {
        val caps = ReverieCoreBridge.canvasClipboardCapabilities()
        if ((caps and 4) == 0) return@engineSync -1
        val idx = ReverieCoreBridge.pasteCanvasClipboard()
        if (idx >= 0) {
            ReverieCoreBridge.setLayerName(idx, defaultName)
        }
        idx
    } ?: return ctx.vm.pluginSyncFailure("engine timeout")
    if (newIndex < 0) {
        return PluginHostBridge.error("clipboard empty or paste failed")
    }
    ctx.vm.mainSync {
        ctx.vm.notifyLayerChanged(pixelChanged = true)
        ctx.vm.refreshCanvasEditCapabilities()
    }
    return PluginHostBridge.ok(JSONObject().put("index", newIndex))
}
