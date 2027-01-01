// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushSizeLimits
import com.reverie.paint.model.CanvasBrushLimits
import kotlin.math.roundToInt

internal const val MAX_PRESET_DIAMETER = BrushSizeLimits.MAXIMUM
// Preserve the existing manual slider range until the user or a preset supplies a different limit.
private val defaultLimits = DefaultStampInput.limits
internal fun BrushCatalog.baseLimits(id: String) = copies[id]?.input?.limits ?: defaultLimits

internal val StudioState.brushLimits: BrushSizeLimits get() = limitsFor(tool)

private fun StudioState.limitsFor(input: StudioTool): BrushSizeLimits {
    if (input == StudioTool.Brush && presets.raster.current == null) {
        stamps.custom?.preset?.input?.let { return it.limits }
    }
    val id = presetFor(input)?.filename ?: when (input) {
        StudioTool.Smudge, StudioTool.Eraser -> null
        else -> presets.raster.current?.id
    } ?: return defaultLimits
    return presets.catalog.sizeLimits[id] ?: presets.catalog.baseLimits(id)
}

/** Both the cursor and the engine receive document pixels. Viewport zoom is applied by the display only. */
internal fun StudioState.brushMaximum(limits: BrushSizeLimits = brushLimits): Double {
    if (!brushSizeScalesWithCanvas) return limits.maximum
    val doc = document
    if (doc.width <= 0 || doc.height <= 0) return limits.maximum
    return CanvasBrushLimits.maximum(
        doc.width, doc.height, infinite = false, followCanvas = true, limits.minimum, limits.maximum,
    ).coerceAtMost(MAX_PRESET_DIAMETER)
}

// An odd long side can produce a half-pixel cap. Never suggest 76 px for a 75.5 px field.
internal fun brushPixelNumber(value: Float, low: Float, high: Float): String {
    val whole = value.roundToInt()
    val edge = value <= low || value >= high || whole < low || whole > high
    return if (edge && value != whole.toFloat()) value.toString() else whole.toString()
}

internal fun StudioState.limitedDiameter(value: Float, input: StudioTool = tool): Float {
    val limits = limitsFor(input)
    return value.coerceIn(limits.minimum.toFloat(), brushMaximum(limits).toFloat())
}

/** A preset's settings are independent of the current tool and of the open drawing. */
data class StudioPresetSettings(val preset: StudioPreset, val size: Float, val opacity: Float) {
    val filename get() = preset.filename

    fun applyTo(state: StudioState) {
        state.presets.active = preset
        state.restoreBrushDiameter(size)
        state.brushOpacity = opacity
    }
}

internal fun StudioState.currentSettings() = activePreset?.let { StudioPresetSettings(it, requestedDiameter, opacity) }

internal fun StudioState.presetModified(filename: String) =
    filename in presets.catalog.sizeLimits || filename in presets.raster.edits || presetEdits(filename) != null

internal fun StudioState.presetEdits(filename: String): StudioPresetSettings? {
    if (activePreset?.filename == filename) return currentSettings()?.let { presets.sharedEdit(it, activeDefaults) }
    if (eraser.preset?.filename == filename) return eraser.settings?.let { presets.sharedEdit(it, eraser.defaults) }
    if (smudgePreset?.filename == filename) return smudgeSettings?.let { presets.sharedEdit(it, smudgeDefaults) }
    val brush = presets.active
    if (brush?.filename == filename) {
        return presets.sharedEdit(StudioPresetSettings(brush, requestedBrushDiameter, brushOpacity), presets.defaults)
    }
    return presets.edits[filename]
}

/** Commit pending slider changes when saving or leaving a brush, outside the stroke input path. */
fun StudioState.rememberPresetEdits() {
    pendingPresetParameters { key, value ->
        if (value == null) presets.parameters.remove(key) else presets.parameters[key] = value
    }
    pendingPresetEdits { filename, edit ->
        if (edit == null) presets.edits.remove(filename) else presets.edits[filename] = edit
    }
}

/** Capture all freehand tools for a background save without modifying the observed workbench. */
fun StudioState.snapshotPresetEdits(): Map<String, StudioPresetSettings> {
    var edits = presets.edits.toMap()
    pendingPresetEdits { filename, edit ->
        if (edits[filename] != edit) edits = if (edit == null) edits - filename else edits + (filename to edit)
    }
    return edits
}

private fun StudioState.pendingPresetEdits(emit: (String, StudioPresetSettings?) -> Unit) {
    fun remember(settings: StudioPresetSettings, defaults: StudioPresetSettings?) {
        if (settings.filename != defaults?.filename) return
        emit(settings.filename, presets.sharedEdit(settings, defaults))
    }
    val brush = presets.active
    val smudge = smudgeSettings
    val erase = eraser.settings
    // Catalog edits are indexed by filename. The active tool owns a shared preset on save.
    val owner = activePreset?.filename
    if (brush != null && (brush.filename != owner || (!eraserActive && !smudgeActive))) {
        remember(StudioPresetSettings(brush, requestedBrushDiameter, brushOpacity), presets.defaults)
    }
    if (smudge != null && (smudgeActive || smudge.filename != owner && smudge.filename != brush?.filename)) {
        remember(smudge, smudgeDefaults)
    }
    if (erase != null && (eraserActive || erase.filename != brush?.filename && erase.filename != smudge?.filename)) {
        remember(erase, eraser.defaults)
    }
}

fun StudioState.leavePreset() {
    rememberPresetEdits()
    presets.active = null
    presets.defaults = null
}

/** Revert only edits made since entering the workbench. Factory reset is a separate operation. */
internal class BrushWorkbenchSnapshot(state: StudioState) {
    private val preset = state.activePreset
    private val brushId = state.libraryBrushId
    private val credits = state.presets.catalog.copies[brushId]?.credits
    private val limits = state.presets.catalog.sizeLimits[brushId]
    private val diameter = state.requestedDiameter
    private val opacity = state.opacity
    private val smudge = state.smudgeActive
    private val erasing = state.eraserActive
    private val painting = !erasing && !smudge
    private val flow = state.brushFlow
    private val smoothing = state.smoothing
    private val pressureSmoothing = state.pressureSmoothing
    private val speedPressure = state.speedPressure
    private val speedPressureInfluence = state.speedPressureInfluence
    private val tip = state.autoTip
    private val stamp = state.stamps.current.takeIf { painting }
    private val eraseOverride = state.brushEraseOverride
    private val surface = state.activeRasterSurface.takeIf { state.canEditRasterSurface }

    private fun stampChanged(current: StudioStamp?) =
        stamp?.preset != current?.preset || stamp?.angle != current?.angle || stamp?.spacing != current?.spacing ||
            stamp?.scatter != current?.scatter || stamp?.scatterBothAxes != current?.scatterBothAxes

    fun changed(state: StudioState): Boolean =
        preset != state.activePreset || diameter != state.requestedDiameter || opacity != state.opacity ||
            flow != state.brushFlow || smoothing != state.smoothing || (painting && tip != state.autoTip) ||
            (surface != null && surface != state.activeRasterSurface) ||
            credits != state.presets.catalog.copies[brushId]?.credits ||
            limits != state.presets.catalog.sizeLimits[brushId] ||
            pressureSmoothing != state.pressureSmoothing || speedPressure != state.speedPressure ||
            speedPressureInfluence != state.speedPressureInfluence ||
            (painting && stampChanged(state.stamps.current))

    fun revert(state: StudioState) {
        if (smudge != state.smudgeActive || erasing != state.eraserActive) return
        if (preset?.filename != state.activePreset?.filename) return
        if (painting && stamp?.id != state.stamps.selectedId) return
        state.activePreset = preset
        val catalog = state.presets.catalog
        val id = brushId
        val copy = catalog.copies[id]
        if (id != null) {
            state.presets.catalog = catalog.copy(
                copies = if (copy != null) catalog.copies + (id to copy.copy(credits = credits)) else catalog.copies,
                sizeLimits = if (limits == null) catalog.sizeLimits - id else catalog.sizeLimits + (id to limits),
            )
        }
        state.restoreActiveDiameter(diameter)
        state.opacity = opacity
        state.brushFlow = flow
        state.smoothing = smoothing
        state.pressureSmoothing = pressureSmoothing
        state.speedPressure = speedPressure
        state.speedPressureInfluence = speedPressureInfluence
        if (painting) state.autoTip = tip
        if (surface != null && state.canEditRasterSurface) state.activeRasterSurface = surface
        if (stamp != null && state.stamps.restoreSettings(stamp)) state.brushEraseOverride = eraseOverride
        state.rememberPresetEdits()
    }
}
