// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushSizeLimits
import com.reverie.paint.model.CanvasBrushLimits
import kotlin.math.roundToInt

/** Keep Android's higher ceiling in the bundle even when the host renderer caps dabs at 512 px. */
internal const val MAX_PRESET_DIAMETER = 512.0
private val defaultLimits = BrushSizeLimits(1.0, MAX_PRESET_DIAMETER)
internal val BrushSizeLimits.effectiveMaximum get() = maximum.coerceAtMost(MAX_PRESET_DIAMETER)
internal fun BrushCatalog.baseLimits(id: String) = copies[id]?.input?.limits ?: defaultLimits

internal val StudioState.brushLimits: BrushSizeLimits get() = limitsFor(activePreset)

private fun StudioState.limitsFor(preset: StudioPreset?): BrushSizeLimits {
    val id = preset?.filename ?: return defaultLimits
    return presets.catalog.sizeLimits[id] ?: presets.catalog.baseLimits(id)
}

/** Both the cursor and the engine receive document pixels. Viewport zoom is applied by the display only. */
internal fun StudioState.brushMaximum(limits: BrushSizeLimits = brushLimits): Double {
    if (!brushSizeScalesWithCanvas) return limits.effectiveMaximum
    val doc = document
    if (doc.width <= 0 || doc.height <= 0) return limits.effectiveMaximum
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

internal fun StudioState.limitedDiameter(value: Float, preset: StudioPreset? = activePreset): Float {
    val limits = limitsFor(preset)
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
    filename in presets.catalog.sizeLimits || presetEdits(filename) != null

internal fun StudioState.presetEdits(filename: String): StudioPresetSettings? {
    if (activePreset?.filename == filename) return currentSettings()?.takeUnless { it == activeDefaults }
    if (smudgePreset?.filename == filename) return smudgeSettings?.takeUnless { it == smudgeDefaults }
    val brush = presets.active
    if (brush?.filename == filename) {
        return StudioPresetSettings(brush, requestedBrushDiameter, brushOpacity).takeUnless { it == presets.defaults }
    }
    return presets.edits[filename]
}

/** Commit pending slider changes when saving or leaving a brush, outside the stroke input path. */
fun StudioState.rememberPresetEdits() {
    pendingPresetEdits { filename, edit ->
        if (edit == null) presets.edits.remove(filename) else presets.edits[filename] = edit
    }
}

/** Capture both tools for a background save without modifying the observed workbench. */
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
        emit(settings.filename, settings.takeUnless { it == defaults })
    }
    val brush = presets.active
    val smudge = smudgeSettings
    if (brush != null && (!smudgeActive || brush.filename != smudge?.filename)) {
        remember(StudioPresetSettings(brush, requestedBrushDiameter, brushOpacity), presets.defaults)
    }
    if (smudge != null && (smudgeActive || smudge.filename != brush?.filename)) {
        remember(smudge, smudgeDefaults)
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
    private val credits = state.presets.catalog.copies[preset?.filename]?.credits
    private val limits = state.presets.catalog.sizeLimits[preset?.filename]
    private val diameter = state.requestedDiameter
    private val opacity = state.opacity
    private val smudge = state.smudgeActive
    private val flow = state.brushFlow
    private val smoothing = state.smoothing
    private val pressureSmoothing = state.pressureSmoothing
    private val speedPressure = state.speedPressure
    private val speedPressureInfluence = state.speedPressureInfluence
    private val tip = state.autoTip
    private val stamp = state.stamps.current
    private val surface = state.rasterSurface.takeIf { state.canEditRasterSurface }

    fun changed(state: StudioState): Boolean =
        preset != state.activePreset || diameter != state.requestedDiameter || opacity != state.opacity ||
            flow != state.brushFlow || smoothing != state.smoothing || tip != state.autoTip ||
            (surface != null && surface != state.rasterSurface) ||
            credits != state.presets.catalog.copies[preset?.filename]?.credits ||
            limits != state.presets.catalog.sizeLimits[preset?.filename] ||
            pressureSmoothing != state.pressureSmoothing || speedPressure != state.speedPressure ||
            speedPressureInfluence != state.speedPressureInfluence ||
            stamp?.angle != state.stamps.current?.angle || stamp?.spacing != state.stamps.current?.spacing

    fun revert(state: StudioState) {
        if (preset?.filename != state.activePreset?.filename || stamp?.id != state.stamps.selectedId) return
        if (smudge != state.smudgeActive) return
        state.activePreset = preset
        val catalog = state.presets.catalog
        val id = preset?.filename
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
        state.autoTip = tip
        if (surface != null && state.canEditRasterSurface) state.rasterSurface = surface
        if (stamp != null) {
            state.stamps.setSpacing(stamp.spacing)
            state.stamps.setAngle(stamp.angle)
        }
        state.rememberPresetEdits()
    }
}
