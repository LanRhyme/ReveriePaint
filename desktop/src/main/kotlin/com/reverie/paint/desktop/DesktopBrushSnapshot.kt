// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.toProfileJson
import com.reverie.paint.studio.BrushTip
import com.reverie.paint.studio.KritaTip
import com.reverie.paint.studio.RasterBrushSettings
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StudioPreset
import com.reverie.paint.studio.StudioPresetKey
import com.reverie.paint.studio.StudioPresetParameters
import com.reverie.paint.studio.StudioPresetSettings
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.StudioTool
import com.reverie.paint.studio.snapshotPresetEdits
import com.reverie.paint.studio.snapshotPresetParameters
import java.util.Properties

internal const val PORTABLE_BRUSH_FLOW = "portable_brush_flow"
internal const val PORTABLE_PRESET = "portable_preset"

internal data class DesktopEraserSnapshot(
    val presetId: String?,
    val category: String,
    val diameter: Float,
    val opacity: Float,
    val flow: Float,
    val surface: RasterSurface,
)

/** Values only. Never hand a live StudioState or the mutable preset library to the writer. */
internal data class DesktopBrushSnapshot(
    val edits: Map<String, StudioPresetSettings>,
    val parameters: Map<StudioPresetKey, StudioPresetParameters>,
    val catalog: BrushCatalog,
    val active: StudioPreset?,
    val tip: BrushTip?,
    val stampId: String?,
    val stampEdits: DesktopStampEdits,
    val diameter: Float,
    val opacity: Float,
    val autoTip: KritaTip,
    val rasterSurface: RasterSurface,
    val portableFlow: Float,
    val smudgePresetId: String?,
    val smudgeDiameter: Float,
    val smudgeOpacity: Float,
    val smudgeFlow: Float,
    val eraser: DesktopEraserSnapshot,
    val workspaceSetupCompleted: Boolean,
    val onboardingCompleted: Boolean,
    val importedDefaults: Map<String, StudioPresetSettings> = emptyMap(),
    val rasterId: String? = null,
    val rasterEdits: Map<String, RasterBrushSettings> = emptyMap(),
) {
    /** Null removes an optional key, e.g. returning to the portable brush or clearing smoothing. */
    fun settings(): Map<String, String?> = buildMap {
        put("tip", tip?.name)
        put("stamp_id", stampId)
        put(PORTABLE_PRESET, rasterId)
        put("diameter", tip?.let { diameter.toString() })
        put("opacity", opacity.toString())
        put("preset_name", active?.filename)
        put("preset_flow", active?.flow?.toString())
        put("preset_angle", active?.angle?.toString())
        put("preset_spacing", active?.spacing?.toString())
        put("preset_dynamics", active?.dynamics?.encoded)
        put("preset_streamline", active?.streamline?.toString())
        put("preset_taper", active?.taper?.toString())
        put("preset_smoothing", active?.smoothing?.toProfileJson()?.toString())
        put("krita_shape", autoTip.shape.name)
        put("krita_ratio", autoTip.ratio.toString())
        put("krita_hardness", autoTip.hardness.toString())
        put("krita_spacing", autoTip.spacing.toString())
        put("krita_angle", autoTip.angle.toString())
        put("smudge_diameter", smudgeDiameter.toString())
        put("smudge_opacity", smudgeOpacity.toString())
        put("smudge_flow", smudgeFlow.toString())
        put("smudge_preset", smudgePresetId)
        put("eraser_preset", eraser.presetId)
        put("eraser_category", eraser.category)
        put("eraser_diameter", eraser.diameter.toString())
        put("eraser_opacity", eraser.opacity.toString())
        put("eraser_flow", eraser.flow.toString())
        put(PORTABLE_BRUSH_FLOW, portableFlow.toString())
        val surface = Properties().apply {
            storeRasterSurface(rasterSurface)
            storeRasterSurface(eraser.surface, ERASER_SURFACE_PREFIX)
        }
        for (key in surface.stringPropertyNames()) put(key, surface.getProperty(key))
    }
}

/** The same ownership rules as rememberPresetEdits, without publishing edits from snapshotFlow. */
internal fun DesktopPreferences.captureBrush(state: StudioState): DesktopBrushSnapshot {
    val brush = state.presets.active
    val diameter = state.requestedBrushDiameter
    // Closing at Home before creating a document must not commit the fallback round brush.
    val pending = initialBrushPending && state.presets.names.isEmpty() && brush == null &&
        state.tip == BrushTip.Round && diameter == BrushTip.Round.diameter && state.stamps.selectedId == null
    return DesktopBrushSnapshot(
        state.snapshotPresetEdits(), state.snapshotPresetParameters(), state.presets.catalog,
        brush, state.tip.takeUnless { pending },
        state.stamps.customId, stampStore.capture(state.stamps), diameter, state.brushOpacity,
        state.autoTip, state.rasterSurface, state.portableBrushFlow,
        state.smudgePresetId, state.smudgeDiameter, state.smudgeOpacity, state.smudgeFlow,
        with(state.eraser) {
            DesktopEraserSnapshot(presetId, category, this.diameter, opacity, flow, surface)
        },
        workspaceSetupCompleted, state.onboarding.completed, state.presets.importedDefaults.toMap(),
        state.presets.raster.selectedId, state.presets.raster.edits.toMap(),
    )
}

/** Versions 1 and 2 stored one slider triplet for the whole preset. Seed only previously used tools. */
internal fun StudioState.migratePresetParameters() {
    for ((id, settings) in presets.edits) {
        val values = StudioPresetParameters(settings.size, settings.opacity, settings.preset.flow)
        presets.parameters.putIfAbsent(StudioPresetKey(StudioTool.Brush, id), values)
        if (eraser.presetId != null) presets.parameters.putIfAbsent(StudioPresetKey(StudioTool.Eraser, id), values)
        if (smudgePresetId != null) presets.parameters.putIfAbsent(StudioPresetKey(StudioTool.Smudge, id), values)
    }
}
