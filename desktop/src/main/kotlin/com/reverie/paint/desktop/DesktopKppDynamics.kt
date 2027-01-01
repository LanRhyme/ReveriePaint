// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.desktop.files.valid
import com.reverie.paint.document.LayerBlend
import com.reverie.paint.document.kpp.BrushParams
import com.reverie.paint.document.kpp.CurveValue
import com.reverie.paint.document.kpp.KppSensors
import com.reverie.paint.model.BrushCompositeIds
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.model.brushTextureModeCode
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampColor
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampVariation
import com.reverie.paint.studio.StudioStamps
import com.reverie.paint.studio.withPressureCurve
import kotlin.math.sqrt

/** Read pressure separately from fuzzy variation. A shared curve overrides both child curves. */
private class KppResponse(xml: String, channel: String) {
    private val sensor = if (KppSensors.isChecked(xml, channel) && KppSensors.useCurve(xml, channel)) {
        KppSensors.sensorXml(xml, channel)
    } else null
    private val ids = KppSensors.sensorIds(sensor)
    private val common = KppSensors.commonCurve(xml, channel)
    val pressure = KppSensors.hasPressure(ids)

    private fun minimum(id: String): Float {
        val curve = common ?: KppSensors.sensorCurve(sensor, id) ?: return 0f
        val first = CurveValue.points(curve).minByOrNull { it.first } ?: return 0f
        return first.second.unit()
    }

    fun pressureFloor() = when {
        !pressure -> 1f
        "pressure" in ids -> minimum("pressure")
        else -> minimum("pressurein")
    }

    fun applyTo(preset: StampPreset, channel: StampChannel): StampPreset {
        if (!pressure) return preset
        val id = if ("pressure" in ids) "pressure" else "pressurein"
        val curve = common ?: KppSensors.sensorCurve(sensor, id) ?: return preset
        valid(curve.length <= 8192)
        val raw = CurveValue.points(curve)
        valid(raw.size in 2..StampChannel.MAX_POINTS)
        val points = raw.map { (x, y) -> CurvePoint(x.unit(), y.unit()) }.sortedBy { it.x }
        valid((1 until points.size).all { points[it - 1].x < points[it].x })
        val option = DynamicOptionConfig(channel.name, enabled = true, points = points)
        return preset.withPressureCurve(channel, option)
    }

    fun jitter() = if ("fuzzy" in ids) 1f - minimum("fuzzy") else 0f
}

private fun Double.value(min: Double, max: Double): Float {
    valid(isFinite())
    return coerceIn(min, max).toFloat()
}

private fun Double.unit() = value(0.0, 1.0)

/** Keep the same safe brush aliases as Android. An unsupported operation must never erase pixels. */
internal fun stampComposite(op: String): LayerBlend {
    val id = BrushCompositeIds.forStroke(BrushCompositeIds.canonical(op))
    return LayerBlend.fromId(id)?.takeUnless { it == LayerBlend.Erase } ?: LayerBlend.Normal
}

private fun Double.degrees(): Float {
    valid(isFinite())
    return ((this % 360.0 + 360.0) % 360.0).toFloat()
}

internal fun DesktopKppPreset.stamp(
    tip: ImportedTip, originalEdge: Int, pattern: String, maskTip: String,
    patternReduction: Double = 1.0,
): StampSource {
    val diameter = diameter(originalEdge)
    val size = KppResponse(xml, "Size")
    val opacity = KppResponse(xml, "Opacity")
    val flow = KppResponse(xml, "Flow")
    val ratio = KppResponse(xml, "Ratio")
    val scatter = KppResponse(xml, "Scatter")
    val mix = KppResponse(xml, "Mix")
    val p = params
    // The codec keeps constant Mix separate. In the curve, y is foreground weight.
    val secondary = if (mix.pressure) 1f - mix.pressureFloor() else maxOf(mix.jitter(), p.secondaryMix.unit())
    // Krita's auto step is coeff * sqrt(diameter) pixels. Portable stamps store a fraction of diameter.
    val step = if (p.useAutoSpacing) p.spacing / sqrt(diameter.toDouble()) else p.spacing
    val angle = (p.angle + p.rotation).degrees()
    val variation = StampVariation(
        sizeJitter = size.jitter(),
        angleJitter = p.jitterAngle.unit(),
        roundnessJitter = ratio.jitter(),
        opacityJitter = opacity.jitter(),
        flowJitter = flow.jitter(),
        followDirection = p.followDirection,
        flipXJitter = p.randomFlipX,
        flipYJitter = p.randomFlipY,
        color = StampColor(
            p.hueJitter.unit(), p.satJitter.unit(), p.valJitter.unit(),
            secondary, pressureMix = mix.pressure,
        ),
    )
    var preset = StampPreset(
        diameter, p.opacity.unit(), p.flow.unit(),
        1f, 1f, 1f,
        variation, p.surface(pattern, maskTip, patternReduction),
        composite = stampComposite(p.compositeOp),
        eraser = p.eraserMode || p.compositeOp == "erase",
    )
    preset = size.applyTo(preset, StampChannel.Size)
    preset = opacity.applyTo(preset, StampChannel.Opacity)
    preset = flow.applyTo(preset, StampChannel.Flow)
    preset = ratio.applyTo(preset, StampChannel.Ratio)
    preset = scatter.applyTo(preset, StampChannel.Scatter)
    valid(preset.valid && step.isFinite())
    return StampSource(
        tip.copy(
            spacing = step.toFloat().coerceIn(StudioStamps.SPACING),
            angle = if (angle > 180f) angle - 360f else angle,
        ),
        preset, p.scatter.unit(), p.scatterBothAxes,
    )
}

private fun BrushParams.surface(
    pattern: String, mask: String, reduction: Double,
): RasterSurface = RasterSurface(
    texture = textureEnabled && pattern.isNotEmpty(),
    pattern = pattern,
    scale = (textureScale * reduction).value(.2, 4.0),
    strength = textureStrength.unit(),
    invert = textureInvert,
    brightness = textureBrightness.value(-1.0, 1.0),
    contrast = textureContrast.value(0.0, 2.0),
    textureMinimum = if (textureStrengthPressureMin >= 0) textureStrengthPressureMin.unit() else -1f,
    textureMode = brushTextureModeCode(textureMode),
    textureSoft = textureSoft,
    masking = maskingEnabled,
    maskTip = mask,
    shape = maskingTipShape.coerceIn(0, 1),
    ratio = maskingSizeRatio.value(.1, 3.0),
    spacing = maskingSpacing.value(.02, 1.5),
    angle = maskingAngle.degrees(),
    blend = RasterSurface.maskBlendOrDefault(maskingCompositeOp),
    flipX = maskingFlipX,
    flipY = maskingFlipY,
    scatter = maskingScatter.unit(),
    scatterBothAxes = maskingScatterBothAxes,
    fade = maskingFade.unit(),
)
