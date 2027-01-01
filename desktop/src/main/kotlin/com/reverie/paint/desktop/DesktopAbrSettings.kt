// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.document.AbrPresetInfo
import com.reverie.paint.model.BrushCompositeIds
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.BrushSizeLimits
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.model.isBrushTipAsset
import com.reverie.paint.studio.PresetDynamics
import com.reverie.paint.studio.PresetField
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StampTiltChannel
import com.reverie.paint.studio.StudioPreset
import com.reverie.paint.studio.StudioPresetSettings
import com.reverie.paint.studio.findBrushBlendEntry

// This bundled pixel paintop supports both generated and file-backed tips. Its own
// size and flow curves and automatic spacing must not leak into an imported preset.
internal const val ABR_FACTORY_PRESET = "b)_Basic-5_Size_default.kpp"

private const val JITTER_THRESHOLD = .05
private const val SCATTER_THRESHOLD = .001

internal data class DesktopAbrSettings(val settings: StudioPresetSettings, val approximate: Boolean)

/** Photoshop control 3 uses pen elevation, except for tip rotation which follows the pen azimuth. */
internal fun AbrPresetInfo.tiltResponses(): Map<StampTiltChannel, DynamicOptionConfig> = buildMap {
    fun elevation(channel: StampTiltChannel, minimum: Double) {
        val points = listOf(CurvePoint(0f, minimum.toFloat()), CurvePoint(1f, 1f))
        put(channel, DynamicOptionConfig(channel.name, true, BrushSensor.TILT_ELEVATION.id, points))
    }
    // Keep the same primary control priority as AbrPresetConverter on Android.
    if (tiltSize && !pressureSize) elevation(StampTiltChannel.Size, minDiameterRatio)
    if (tiltOpacity && !pressureOpacity) elevation(StampTiltChannel.Opacity, opacityMin)
    if (tiltFlow && !pressureFlow) elevation(StampTiltChannel.Flow, flowMin)
    if (tiltRoundness && !pressureRoundness) elevation(StampTiltChannel.Ratio, minRoundness)
    if (tiltAngle && !followDirection) {
        put(StampTiltChannel.Rotation, DynamicOptionConfig("Rotation", true, BrushSensor.TILT_DIRECTION.id))
    }
}

/** The caller resolves sampledData by UUID and passes only the registered runtime basename.
 * No live preset is loaded here. Keep these settings as the reset point for the imported copy.
 */
internal fun abrSettings(
    info: AbrPresetInfo, tip: String? = null, surface: RasterSurface? = null,
): DesktopAbrSettings? {
    if (!info.supportedAbrBrush()) return null
    if (info.isComputed && tip != null || !info.isComputed && (tip == null || !isBrushTipAsset(tip))) return null
    val id = BrushCompositeIds.canonical(info.compositeOp)
    val mode = findBrushBlendEntry(BrushCompositeIds.forStroke(id))?.takeUnless { it.isBrushUnsupported }
    val composite = mode?.id ?: "normal"
    // Brush diameter is in document pixels. The renderer scales a bitmap tip to that
    // diameter independently of the PNG dimensions. Both hosts use setPaintOpAngle in degrees.
    val diameter = info.brushDiameter
    val angle = info.brushAngle
    val ratio = info.brushRatio
    val scatter = info.scatter > SCATTER_THRESHOLD
    val spacing = info.compatibleSpacing()

    // Match Android's COMPAT_SAFE transfer policy. A pressure-only flow brush can
    // rely on the matching opacity ramp for layering. Apply the floor to that ramp,
    // never to the static opacity or flow (both can legitimately be zero).
    val opacityPressure = info.pressureOpacity || info.isComputed && info.pressureFlow
    val opacityMinimum = if (opacityPressure && (info.airbrush || info.spacing <= .02)) {
        maxOf(.12, info.opacityMin)
    } else info.opacityMin
    val tilt = info.tiltResponses()
    val dynamics = PresetDynamics.overrides {
        this[PresetField.StrokeAuto] = false
        this[PresetField.Tip] = tip ?: "auto"
        this[PresetField.Composite] = composite
        this[PresetField.TipRatio] = ratio.toFloat()
        if (info.isComputed) {
            val solid = info.texture != null && surface?.texture != true && surface?.masking != true
            this[PresetField.TipFade] = if (solid) 1f else info.hardness.toFloat()
        }
        if (surface != null) applyAbrSurface(surface)
        val size = response("Size", info.pressureSize, info.minDiameterRatio.coerceAtMost(.95))
        option(tilt[StampTiltChannel.Size] ?: size)
        val opacity = if (opacityPressure) null else tilt[StampTiltChannel.Opacity]
        option(opacity ?: response("Opacity", opacityPressure, opacityMinimum, info.opacityJitter))
        option(tilt[StampTiltChannel.Flow] ?: response("Flow", info.pressureFlow, info.flowMin, info.flowJitter))
        val ratioCurve = tilt[StampTiltChannel.Ratio]
        if (ratioCurve != null) {
            option(ratioCurve)
        } else if (info.pressureRoundness || info.roundnessJitter > JITTER_THRESHOLD) {
            val floor = if (info.pressureRoundness) info.minRoundness.coerceAtMost(.95) else info.minRoundness
            option(response("Ratio", info.pressureRoundness, floor, info.roundnessJitter))
        }
        if (info.followDirection) option(DynamicOptionConfig("Rotation", true, BrushSensor.DRAWING_ANGLE.id))
        tilt[StampTiltChannel.Rotation]?.let { option(it) }
        // Krita adds SizeJitter and TipJitter as separate fuzzy sensors after the primary curves.
        // Their unit is an amplitude, so a 25% jitter leaves the tip at least 75% of its base size.
        if (info.sizeJitter > JITTER_THRESHOLD) {
            this[PresetField.SizeJitter] = minOf(info.sizeJitter, 1.0 - info.minDiameterRatio).toFloat()
        }
        if (info.angleJitter > JITTER_THRESHOLD) this[PresetField.TipJitter] = info.angleJitter.toFloat()
        if (info.flipXJitter) this[PresetField.TipFlipX] = true
        if (info.flipYJitter) this[PresetField.TipFlipY] = true
        if (scatter) {
            this[PresetField.StrokeAxisX] = info.scatterBothAxes
            this[PresetField.TipScatter] = info.scatter.coerceAtMost(1.0).toFloat()
            val sensor = if (info.scatterPressure) BrushSensor.PRESSURE else BrushSensor.FUZZY
            option(DynamicOptionConfig("Scatter", true, sensor.id))
        }
        if (info.airbrush) this[PresetField.Airbrush] = true
        info.colorDynamics?.let { colors ->
            if (colors.hueJitter > 0) this[PresetField.HueJitter] = colors.hueJitter.toFloat()
            if (colors.satJitter > 0) this[PresetField.SatJitter] = colors.satJitter.toFloat()
            if (colors.valJitter > 0) this[PresetField.ValJitter] = colors.valJitter.toFloat()
            // Random foreground/background jitter cannot be represented by constant mixing.
            if (colors.fgBgControl != 0 && colors.secondaryMix > 0) {
                this[PresetField.SecondaryMix] = colors.secondaryMix.toFloat()
            }
        }
    }
    val step = spacing.coerceIn(dynamics.spacingRange)
    val preset = StudioPreset(ABR_FACTORY_PRESET, info.toolFlow.toFloat(), angle, step.toFloat(), dynamics)
    val settings = StudioPresetSettings(preset, diameter.toFloat(), info.toolOpacity.toFloat())
    val approximate = diameter != info.diameter || ratio != info.roundness || step != info.spacing ||
        info.compositeApproximate || composite != id || opacityPressure != info.pressureOpacity ||
        opacityMinimum != info.opacityMin || info.hasApproximateDynamics()
    return DesktopAbrSettings(settings, approximate)
}

private fun AbrPresetInfo.hasApproximateDynamics(): Boolean {
    if (texture != null || dualBrush != null || flipX || flipY || (colorDynamics?.secondaryMix ?: 0.0) > 0) return true
    if (angleControl != 0 && !followDirection && !tiltAngle) return true
    if (scatter > 1.0 || scatter > SCATTER_THRESHOLD && (scatterPressure || scatterCount > 1)) return true
    // The desktop editor exposes only one response sensor for each of these channels.
    return pressureRoundness && minRoundness > .95 || pressureSize && minDiameterRatio > .95 ||
        (pressureRoundness || tiltRoundness) && roundnessJitter > JITTER_THRESHOLD ||
        (pressureOpacity || tiltOpacity) && opacityJitter > JITTER_THRESHOLD ||
        (pressureFlow || tiltFlow) && flowJitter > JITTER_THRESHOLD
}

internal val AbrPresetInfo.brushDiameter get() = diameter.coerceIn(1.0, BrushSizeLimits.MAXIMUM)
internal val AbrPresetInfo.brushAngle get() = ((angle % 360.0 + 540.0) % 360.0 - 180.0).toFloat()
internal val AbrPresetInfo.brushRatio get() = roundness.coerceIn(.05, 1.0)

// Krita approximates multiple impressions by reducing the distance between steps.
internal fun AbrPresetInfo.compatibleSpacing(): Double =
    if (scatter > SCATTER_THRESHOLD) spacing / scatterCount else stampSpacing()

internal fun AbrPresetInfo.stampSpacing(): Double = when {
    scatter > SCATTER_THRESHOLD -> spacing
    isComputed && spacing <= .02 -> .06
    !isComputed && spacing < .04 -> .04
    else -> spacing
}

private fun response(key: String, pressure: Boolean, minimum: Double, jitter: Double = 0.0): DynamicOptionConfig {
    if (!pressure && jitter <= JITTER_THRESHOLD) return DynamicOptionConfig(key, enabled = false)
    val sensor = if (pressure) BrushSensor.PRESSURE else BrushSensor.FUZZY
    val floor = if (pressure) minimum else maxOf(1.0 - jitter, minimum)
    val points = listOf(CurvePoint(0f, floor.toFloat()), CurvePoint(1f, 1f))
    return DynamicOptionConfig(key, true, sensor.id, points)
}

internal fun AbrPresetInfo.supportedAbrBrush(): Boolean {
    if (toolClass !in listOf("", "PbTl", "toolOptions")) return false
    if (!diameter.isFinite() || !angle.isFinite() || !spacing.isFinite() ||
        !scatter.isFinite() || scatter < 0 || scatterCount !in 1..16
    ) return false
    val ratios = doubleArrayOf(
        toolOpacity, toolFlow, roundness, hardness, minDiameterRatio, minRoundness, opacityMin, flowMin,
        sizeJitter, angleJitter, roundnessJitter, opacityJitter, flowJitter,
    )
    if (ratios.any { it !in 0.0..1.0 }) return false
    val color = colorDynamics ?: return true
    return doubleArrayOf(color.hueJitter, color.satJitter, color.valJitter, color.secondaryMix).all { it in 0.0..1.0 }
}
