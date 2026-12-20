/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core.plugin

import android.os.SystemClock
import com.reverie.paint.core.*
import com.reverie.paint.model.ALL_SHORTCUT_DEFINITIONS
import com.reverie.paint.model.PluginShortcutPolicy
import com.reverie.paint.model.ShortcutDefinition
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

internal val pluginShortcutMethods: Map<String, PluginHostHandler> = mapOf(
    "shortcut.list" to ::listPluginShortcuts,
    "shortcut.run" to ::runPluginShortcut,
)

private fun listPluginShortcuts(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return ctx.denied(PluginPermission.DOCUMENT_META)
    val resources = ctx.vm.appContext.resources
    val items = JSONArray()
    for (def in ALL_SHORTCUT_DEFINITIONS) {
        val permissions = PluginShortcutPolicy.permissions[def.id] ?: continue
        items.put(
            JSONObject()
                .put("id", def.id)
                .put("name", resources.getString(def.nameRes))
                .put("category", def.category.id)
                .put("categoryName", resources.getString(def.category.titleRes))
                .put("repeat", def.repeat.name.lowercase())
                .put("intervalMs", def.repeat.intervalMs)
                .put("permissions", JSONArray(permissions.map { it.wireName }))
                .put("granted", ctx.granted.containsAll(permissions)),
        )
    }
    return PluginHostBridge.ok(JSONObject().put("items", items).put("count", items.length()))
}

private fun runPluginShortcut(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return ctx.denied(PluginPermission.DOCUMENT_META)
    val id = ctx.args.opt("id") as? String ?: return PluginHostBridge.error("shortcut id required")
    val action = PluginShortcutPolicy.definitions[id] ?: return PluginHostBridge.error("unknown built-in shortcut")
    if (id !in PluginShortcutPolicy.permissions) return PluginHostBridge.error("unsupported shortcut")
    PluginShortcutPolicy.missing(id, ctx.granted)?.let { return ctx.denied(it) }
    val repeating = if (!ctx.args.has("repeating")) false else ctx.args.opt("repeating") as? Boolean
        ?: return PluginHostBridge.error("repeating must be a boolean")

    // An expired task queued behind a stalled UI must never fire a destructive action later.
    val deadline = SystemClock.uptimeMillis() + 1500L
    val error = ctx.vm.mainRead {
        val now = SystemClock.uptimeMillis()
        if (now >= deadline) return@mainRead "shortcut expired"
        ctx.vm.shortcutBlockReason(action)?.let { return@mainRead it }
        ctx.vm.pluginInput.repeats.reject(ctx.pluginId, action, repeating, ctx.vm.shortcutAutoRepeatEnabled, now)
            ?.let { return@mainRead it }
        if (id == "filter_compare") {
            if (!ctx.vm.pluginInput.compareFilter()) return@mainRead "filter comparison unavailable"
        } else {
            ctx.vm.executeShortcutAction(id, repeating = repeating)
        }
        ""
    } ?: return ctx.vm.pluginSyncFailure("main thread timeout")
    if (error.isNotEmpty()) return PluginHostBridge.error(error)
    // Some commands are consumed asynchronously by PaintingPage or the engine.
    return PluginHostBridge.ok(JSONObject().put("id", id).put("dispatched", true))
}

// Called inside the same main-thread operation as dispatch. The running plugin itself owns the JS busy flag.
private fun PaintViewModel.shortcutBlockReason(action: ShortcutDefinition): String? {
    val id = action.id
    val view = canvasHost
    when {
        currentPage != Page.PAINTING || view == null || !pluginInput.focused -> return "canvas not focused"
        isTextInputActive || isShortcutRecordingActive || isCanvasAdjustActive -> return "shortcut input blocked"
        isStrokeSessionActive || isStylusTouching || activeStrokeToolOverride != null ||
            pluginStrokeDrawActive() -> return "stroke in progress"
        view.isInteracting || view.isTransformActive || view.isContinuousUndoing || shortcutInput.down ||
            isHistoryBlockedByTransform || isQuickShapeEditing || isTypographyEditing || isInteracting3D ||
            isBlockingLoading || isPresetLoading || canvasEditBusy || historySession.busy || isLayerBackendBusy() ||
            liveTolSessionActive ||
            pendingUiCommand != null || pluginFilterSession != null -> return "canvas busy"
        isFilterAdjustActive && id != "filter_compare" && id != "filter_reset" -> return "filter session active"
        id == "filter_reset" && shortcutInput.compare == null -> return "no active filter"
        id.startsWith("anim_") && !anim.enabled -> return "animation disabled"
        anim.isPlaying && id != "anim_play_pause" && id != "anim_loop" && id != "anim_timeline" ->
            return "animation playing"
    }
    if (!collab.isActive) return null
    val index = currentLayerIndex
    val allowed = when (id) {
        "save_document" -> !isCollabFullSaveRestricted()
        "canvas_adjust", "canvas_resize", "tool_crop", "layer_stamp" -> false
        "layer_lock" -> ensureCollabLayerLockToggleAllowed(index, showToast = false)
        "layer_delete" -> ensureCollabLayerDeletable(index, showToast = false)
        "layer_toggle_vis", "layer_alpha_lock", "layer_clip", "layer_inherit", "layer_opacity_inc",
        "layer_opacity_dec" -> ensureCollabLayerPropsEditable(index, showToast = false)
        "layer_new", "layer_new_group", "layer_prev", "layer_next", "layer_pick", "layer_to_selection" -> true
        "selection_erase", "cut", "paste" -> ensureCollabLayerEditable(index, showToast = false)
        else -> if (id.startsWith("layer_") || id.startsWith("filter_") || id.startsWith("anim_")) {
            ensureCollabLayerEditable(index, showToast = false)
        } else true
    }
    return if (allowed) null else "shortcut restricted in collaboration"
}
