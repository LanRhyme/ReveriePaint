/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.core.brushstore.PresetReadback
import com.reverie.paint.core.brushstore.toCurveXml
import com.reverie.paint.model.*
import org.json.JSONArray
import org.json.JSONObject
import com.reverie.paint.core.PaintViewModel.ToolBrushState

// 拆分自 PaintViewModel.kt: 同域实现集中于此 (AGENTS.md §6 单文件行数上限)

internal fun PaintViewModel.pushTextInputActive() {
    if (textInputCounter == 0) pluginInput.cancelInput()
    if (textInputCounter == 0 && (shortcutInput.drag.hasCapture || holdTemporaryKey != null ||
            shortcutInput.compareCode >= 0 || shortcutInput.pluginKeys.isNotEmpty())
    ) clearTemporaryToolHold()
    textInputCounter++
    isTextInputActive = true
}

internal fun PaintViewModel.popTextInputActive() {
    textInputCounter = (textInputCounter - 1).coerceAtLeast(0)
    isTextInputActive = textInputCounter > 0
}

internal fun PaintViewModel.finishPicker(sampled: Boolean) {
    val target = pickerAfterAction.targetTool(lastToolId, sampled, isTemporaryPicker)
    isTemporaryPicker = false
    if (target != null) applyTool(target)
}

internal fun PaintViewModel.getBrushDynamicOption(key: String): com.reverie.paint.model.DynamicOptionConfig {
    val canonicalKey = when (key.lowercase()) {
        "hue" -> "h"
        "saturation", "sat" -> "s"
        "value", "val" -> "v"
        else -> key
    }
    return brushDynamicOptions[canonicalKey] ?: brushDynamicOptions[key] ?: com.reverie.paint.model.DynamicOptionConfig.defaultFor(canonicalKey).let { def ->
        val sensor = when (canonicalKey.lowercase()) {
            "size" -> brushParams.sizeSensor
            "opacity" -> brushParams.opacitySensor
            "flow" -> brushParams.flowSensor
            "rotation" -> brushParams.rotationSensor
            "scatter" -> brushParams.scatterSensor
            "h", "s", "v" -> com.reverie.paint.model.BrushSensor.FUZZY.id
            else -> def.sensorId
        }
        def.copy(sensorId = sensor.ifBlank { def.sensorId })
    }.also {
        brushDynamicOptions[canonicalKey] = it
    }
}

internal fun PaintViewModel.updateBrushDynamicOption(config: com.reverie.paint.model.DynamicOptionConfig) {
    updateBrushDynamicOption(config.optionKey, config)
}

internal fun PaintViewModel.updateBrushDynamicOption(
    key: String,
    config: com.reverie.paint.model.DynamicOptionConfig,
) {
    val canonicalKey = when (key.lowercase()) {
        "hue" -> "h"
        "saturation", "sat" -> "s"
        "value", "val" -> "v"
        else -> key
    }
    val finalConfig = if (config.enabled && config.strength <= 0.001f) config.copy(strength = 1.0f) else config
    brushDynamicOptions[canonicalKey] = finalConfig
    val strength = if (finalConfig.enabled) finalConfig.strength.toDouble() else 0.0
    brushParams = when (canonicalKey.lowercase()) {
        "size" -> brushParams.copy(
            pressureSize = strength,
            pressureEnabled = brushPressureEnabled || finalConfig.enabled,
            sizeSensor = finalConfig.sensorId,
        )
        "opacity" -> brushParams.copy(
            pressureOpacity = strength,
            pressureEnabled = brushPressureEnabled || finalConfig.enabled,
            opacitySensor = finalConfig.sensorId,
        )
        "flow" -> brushParams.copy(
            pressureFlow = strength,
            pressureEnabled = brushPressureEnabled || finalConfig.enabled,
            flowSensor = finalConfig.sensorId,
        )
        "scatter" -> brushParams.copy(scatterSensor = finalConfig.sensorId)
        "rotation" -> brushParams.copy(rotationSensor = finalConfig.sensorId)
        "h" -> {
            if (finalConfig.enabled && brushParams.hueJitter <= 0.001) {
                val j = finalConfig.strength.toDouble().coerceIn(0.05, 1.0)
                brushParams = brushParams.copy(hueJitter = j)
                BrushStoreVm.stage(this, com.reverie.paint.core.brushstore.ControlId.HUE_JITTER, j)
            } else if (!finalConfig.enabled && brushParams.hueJitter > 0.001) {
                brushParams = brushParams.copy(hueJitter = 0.0)
                BrushStoreVm.stage(this, com.reverie.paint.core.brushstore.ControlId.HUE_JITTER, 0.0)
            }
            brushParams
        }
        "s" -> {
            if (finalConfig.enabled && brushParams.satJitter <= 0.001) {
                val j = finalConfig.strength.toDouble().coerceIn(0.05, 1.0)
                brushParams = brushParams.copy(satJitter = j)
                BrushStoreVm.stage(this, com.reverie.paint.core.brushstore.ControlId.SAT_JITTER, j)
            } else if (!finalConfig.enabled && brushParams.satJitter > 0.001) {
                brushParams = brushParams.copy(satJitter = 0.0)
                BrushStoreVm.stage(this, com.reverie.paint.core.brushstore.ControlId.SAT_JITTER, 0.0)
            }
            brushParams
        }
        "v" -> {
            if (finalConfig.enabled && brushParams.valJitter <= 0.001) {
                val j = finalConfig.strength.toDouble().coerceIn(0.05, 1.0)
                brushParams = brushParams.copy(valJitter = j)
                BrushStoreVm.stage(this, com.reverie.paint.core.brushstore.ControlId.VAL_JITTER, j)
            } else if (!finalConfig.enabled && brushParams.valJitter > 0.001) {
                brushParams = brushParams.copy(valJitter = 0.0)
                BrushStoreVm.stage(this, com.reverie.paint.core.brushstore.ControlId.VAL_JITTER, 0.0)
            }
            brushParams
        }
        else -> brushParams
    }
    val cid = when (canonicalKey.lowercase()) {
        "size" -> com.reverie.paint.core.brushstore.ControlId.CURVE_SIZE
        "opacity" -> com.reverie.paint.core.brushstore.ControlId.CURVE_OPACITY
        "flow" -> com.reverie.paint.core.brushstore.ControlId.CURVE_FLOW
        "rotation" -> com.reverie.paint.core.brushstore.ControlId.CURVE_ROTATION
        "scatter" -> com.reverie.paint.core.brushstore.ControlId.CURVE_SCATTER
        "softness" -> com.reverie.paint.core.brushstore.ControlId.CURVE_SOFTNESS
        "spacing" -> com.reverie.paint.core.brushstore.ControlId.CURVE_SPACING
        "smudgerate" -> com.reverie.paint.core.brushstore.ControlId.CURVE_SMUDGE_RATE
        "colorrate" -> com.reverie.paint.core.brushstore.ControlId.CURVE_COLOR_RATE
        "ratio" -> com.reverie.paint.core.brushstore.ControlId.CURVE_RATIO
        "sharpness" -> com.reverie.paint.core.brushstore.ControlId.CURVE_SHARPNESS
        "darken" -> com.reverie.paint.core.brushstore.ControlId.CURVE_DARKEN
        "lightnessstrength" -> com.reverie.paint.core.brushstore.ControlId.CURVE_LIGHTNESS_STRENGTH
        "smudgeradius" -> com.reverie.paint.core.brushstore.ControlId.CURVE_SMUDGE_RADIUS
        "paintthickness" -> com.reverie.paint.core.brushstore.ControlId.CURVE_PAINT_THICKNESS
        "h" -> com.reverie.paint.core.brushstore.ControlId.CURVE_HUE
        "s" -> com.reverie.paint.core.brushstore.ControlId.CURVE_SATURATION
        "v" -> com.reverie.paint.core.brushstore.ControlId.CURVE_VALUE
        else -> null
    }
    if (cid != null) {
        BrushStoreVm.stage(this, cid, finalConfig.toCurveXml())
    }
}

internal fun PaintViewModel.checkBrushSizeLimit() {
    // While indexing presets on the home screen, docWidth/docHeight still describe a placeholder.
    // Both document entry paths call us again with the actual dimensions.
    if (currentPage != Page.PAINTING) return
    val temporary = isInfiniteCanvas || (collab.isActive && !collab.hasReceivedInitialSnapshot)
    val maxL = effectiveBrushMaxSize
    val requested = canvasBrushSizeMemory.requested(brushSize)
    val effective = requested.coerceAtMost(maxL)
    if (effective != brushSize) {
        updateBrushSize(effective, commit = !temporary && requested > maxL)
    }
    // A tool switch (including forced re-selection on document open) snapshots this size.
    // Only an explicit edit or a normal fixed-canvas limit should replace the user's choice.
    if (temporary) canvasBrushSizeMemory.bind(requested, effective)
    else canvasBrushSizeMemory.clear()
}

internal fun PaintViewModel.toggleFavoriteBrush(id: String) {
    if (id.isBlank()) return
    favoriteBrushIds = if (favoriteBrushIds.contains(id)) {
        favoriteBrushIds - id
    } else {
        favoriteBrushIds + id
    }
    persistBrushPanelState()
}

internal fun PaintViewModel.isFavoriteBrush(id: String): Boolean = favoriteBrushIds.contains(id)

internal fun PaintViewModel.recordRecentBrush(id: String) {
    if (id.isBlank()) return
    val list = (listOf(id) + recentBrushIds.filter { it != id }).take(com.reverie.paint.core.brushstore.BrushIdPrefs.RECENT_MAX)
    recentBrushIds = list
    persistBrushPanelState()
}

internal fun PaintViewModel.updateBrushPanelViewMode(mode: BrushPanelViewMode) {
    if (brushPanelViewMode == mode) return
    brushPanelViewMode = mode
    persistBrushPanelState()
}

internal fun PaintViewModel.toggleBrushPanelGridView() {
    brushPanelViewMode = if (brushPanelViewMode.isGrid) {
        BrushPanelViewMode.STROKE_ICON_NAME
    } else {
        BrushPanelViewMode.GRID
    }
    persistBrushPanelState()
}

internal fun PaintViewModel.getCategoryPresetScroll(cat: String): Pair<Int, Int> {
    return categoryPresetScrollMap[cat] ?: Pair(brushPresetScrollIndex, brushPresetScrollOffset)
}

internal fun PaintViewModel.saveCategoryPresetScroll(cat: String, index: Int, offset: Int, persist: Boolean = false) {
    brushPresetScrollIndex = index
    brushPresetScrollOffset = offset
    categoryPresetScrollMap = categoryPresetScrollMap.toMutableMap().apply {
        put(cat, Pair(index, offset))
    }
    val t = com.reverie.paint.model.Tool.fromId(currentToolId)
    if (t == com.reverie.paint.model.Tool.BRUSH || t == com.reverie.paint.model.Tool.ERASER || t == com.reverie.paint.model.Tool.SMUDGE) {
        val state = toolBrushStates[t.id] ?: ToolBrushState()
        toolBrushStates = toolBrushStates.toMutableMap().apply {
            put(t.id, state.copy(presetScrollIndex = index, presetScrollOffset = offset))
        }
    }
    if (persist) {
        persistBrushPanelState()
    }
}

/** A temporary eraser uses its own preset. Keep the cursor and the stroke on the same size,
 * without reading the preset on each hover event or modifying either tool's memory. */
internal fun PaintViewModel.temporaryToolSize(id: String, requested: Double): Double {
    if (!isInfiniteCanvas) return requested
    if (brushSizeScalesWithCanvas) return requested.coerceAtMost(CanvasBrushLimits.INFINITE_MAX)
    if (id.isBlank()) return requested.coerceAtMost(effectiveBrushMaxSize)
    return canvasBrushSizeMemory.limitTemporary(id, brushModifiedEpoch, requested) {
        val params = PresetReadback.withAppControls(
            PresetReadback.baseline(id), BrushStoreVm.exportOverrides(id).controls,
        )
        CanvasBrushLimits.maximum(0, 0, true, false, params.minSizeLimit, params.maxSizeLimit)
    }
}

/**
 * 获取指定工具 (如 "eraser") 的当前有效笔尖尺寸
 */
internal fun PaintViewModel.getToolEffectiveSize(toolId: String): Double {
    val state = toolBrushStates[toolId]
    val curPreset = brushPresets.firstOrNull { it.index == state?.presetIndex }
    val pid = curPreset?.id ?: state?.presetId
    if (!pid.isNullOrBlank()) {
        state?.paramMemory?.get(pid)?.getOrNull(0)?.let { return temporaryToolSize(pid, it) }
        cachedToolPresetSizes[pid]?.let { return temporaryToolSize(pid, it) }
        val isKpp = BrushStoreVm.resolveEntry(pid)?.ext?.equals("kpp", ignoreCase = true) != false
        val read = if (isKpp) BrushStoreVm.readback(pid) else null
        if (read != null) {
            val eff = read.first
            val rawSize = read.second.takeIf { it.isFile }?.let { f ->
                com.reverie.paint.core.brushstore.PresetReadback.rawSize(f)
            }
            if (rawSize != null) {
                cachedToolPresetSizes[pid] = eff.size
                return temporaryToolSize(pid, eff.size)
            }
            val cachedNativeSize = com.reverie.paint.core.brushstore.BrushApply.cachedDefaultSize(pid)
            if (cachedNativeSize != null) {
                cachedToolPresetSizes[pid] = cachedNativeSize
                return temporaryToolSize(pid, cachedNativeSize)
            }
            val presetIdx = curPreset?.index ?: -1
            if (presetIdx >= 0 && warmingToolPresetSizeIds.add(pid)) {
                var warmedSize: Double? = null
                runCore(render = false, after = {
                    warmingToolPresetSizeIds.remove(pid)
                    warmedSize?.let { cachedToolPresetSizes[pid] = it }
                }) {
                    warmedSize = com.reverie.paint.core.brushstore.BrushApply
                        .resolveAndCacheNativeDefaultSizeOnEngineThread(pid, presetIdx)
                }
            }
            return temporaryToolSize(pid, eff.size)
        }
    }
    return brushSize
}

internal fun PaintViewModel.persistBrushPanelState() {
    if (!isAppContextReady()) return
    try {
        val p = prefs.edit()
        p.putString("brush_panel_category", canonicalBrushGroupId(brushPanelSelectedCategory))
        p.putInt("brush_cat_scroll_idx", brushCategoryScrollIndex)
        p.putInt("brush_cat_scroll_offset", brushCategoryScrollOffset)
        p.putInt("brush_preset_scroll_idx", brushPresetScrollIndex)
        p.putInt("brush_preset_scroll_offset", brushPresetScrollOffset)
        p.putInt("brush_prop_scroll_val", brushPropertyScrollValue)

        // Persist per-category scroll positions as JSON
        val json = org.json.JSONObject()
        categoryPresetScrollMap.forEach { (cat, pair) ->
            val arr = org.json.JSONArray().apply {
                put(pair.first)
                put(pair.second)
            }
            json.put(cat, arr)
        }
        p.putString("brush_category_preset_scroll_map", json.toString())

        if (brushPanelDetailIndex != null) {
            p.putInt("brush_panel_detail_idx", brushPanelDetailIndex!!)
        } else {
            p.remove("brush_panel_detail_idx")
        }

        p.putString("brush_panel_view_mode", brushPanelViewMode.prefValue)
        p.putBoolean("brush_panel_grid_view", brushPanelViewMode.isGrid)
        if (brushIdPrefsLoaded) {
            p.putString(com.reverie.paint.core.brushstore.BrushIdPrefs.FAV_IDS, com.reverie.paint.core.brushstore.BrushIdPrefs.encodeList(favoriteBrushIds))
            p.putString(com.reverie.paint.core.brushstore.BrushIdPrefs.RECENT_IDS, com.reverie.paint.core.brushstore.BrushIdPrefs.encodeList(recentBrushIds))
        }

        p.apply()
    } catch (_: Exception) {}
}
