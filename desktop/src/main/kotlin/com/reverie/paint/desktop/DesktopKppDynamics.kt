// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.desktop.files.valid
import com.reverie.paint.document.LayerBlend
import com.reverie.paint.document.kpp.BrushParams
import com.reverie.paint.document.kpp.CurveValue
import com.reverie.paint.document.kpp.KppSensors
import com.reverie.paint.model.BrushCompositeIds
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.model.PaintOpIds
import com.reverie.paint.model.brushTextureModeCode
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StampAxisChannel
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampColor
import com.reverie.paint.studio.StampMotionCurve
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampSmudge
import com.reverie.paint.studio.StampVariation
import com.reverie.paint.studio.StudioStamps
import com.reverie.paint.studio.withMotionCurve
import com.reverie.paint.studio.withPressureCurve
import com.reverie.paint.studio.withTiltCurve
import kotlin.math.sqrt

/** Each sensor keeps its own options. Only a shared curve overrides the individual child curves. */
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

    private fun points(id: String): List<CurvePoint> {
        val curve = common ?: KppSensors.sensorCurve(sensor, id) ?: KppSensors.LINEAR
        valid(curve.length <= 8192)
        val raw = CurveValue.points(curve)
        valid(raw.size in 2..StampChannel.MAX_POINTS)
        val points = raw.map { (x, y) ->
            // Smudge_block_tilt reaches full opacity at 3.69583e-276. Preserve the step at zero
            // even on targets that flush subnormal floats. Actual duplicate knots still fail.
            val position = x.unit()
            CurvePoint(if (x > 0.0) position.coerceAtLeast(java.lang.Float.MIN_NORMAL) else position, y.unit())
        }.sortedBy { it.x }
        valid((1 until points.size).all { points[it - 1].x < points[it].x })
        return points
    }

    fun applyTo(preset: StampPreset, channel: StampChannel): StampPreset {
        val axes = StampAxisChannel.of(channel)?.let { applyAxes(preset, it) } ?: preset
        if (!pressure) return axes
        val id = if ("pressure" in ids) "pressure" else "pressurein"
        val option = DynamicOptionConfig(channel.name, enabled = true, points = points(id))
        return axes.withPressureCurve(channel, option)
    }

    fun applyAxes(preset: StampPreset, channel: StampAxisChannel, strength: Double = 1.0): StampPreset {
        fun option(id: String) = DynamicOptionConfig(channel.name, true, id, points(id), strength.unit())
        var result = preset
        val tilt = ids.firstOrNull { id -> channel.tiltSensors.any { it.id == id } }
        if (tilt != null) result = result.withTiltCurve(channel, option(tilt))
        for (axis in StampMotionCurve.sensors) {
            val id = axis.id
            if (id !in ids) continue
            valid(ids.count { it == id } == 1)
            val default = StampMotionCurve.defaultSpan(id)
            val curve = if (default == 1) {
                StampMotionCurve(channel, option(id))
            } else {
                val span = KppSensors.span(sensor, id, default) ?: fail(FileError.DAMAGED)
                StampMotionCurve(channel, option(id), span.length, span.periodic)
            }
            valid(curve.valid)
            result = result.withMotionCurve(curve)
        }
        return result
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
    val mix = KppResponse(xml, "Mix")
    val p = params
    val tangent = if (p.paintOpId == PaintOpIds.TANGENT_NORMAL) readKppTangent(xml) else null
    val sketch = if (p.paintOpId == PaintOpIds.SKETCH) readKppSketch(xml) else null
    val hatching = if (p.paintOpId == PaintOpIds.HATCHING) readKppHatching(xml) else null
    val curveBrush = if (p.paintOpId == PaintOpIds.CURVE) readKppCurveBrush(xml) else null
    val lines = sketch != null || hatching != null || curveBrush != null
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
        // The normal and line engines supply their own RGB, even with stale pixel-brush jitter.
        color = if (tangent != null || lines) StampColor.None else StampColor(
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
        tangent = tangent,
        sketch = sketch,
        hatching = hatching,
        curveBrush = curveBrush,
        smudge = if (p.paintOpId == PaintOpIds.COLOR_SMUDGE) StampSmudge(
            mode = p.smudgeMode, length = p.smudgeLength.unit(), colorRate = p.colorRate.unit(),
            radius = p.smudgeRadius.value(0.0, 3.0), smearAlpha = p.smudgeSmearAlpha,
            overlayMode = p.smudgeOverlayMode, useNewEngine = p.smudgeUseNewEngine,
        ) else null,
    )
    preset = size.applyTo(preset, StampChannel.Size)
    preset = opacity.applyTo(preset, StampChannel.Opacity)
    preset = flow.applyTo(preset, StampChannel.Flow)
    preset = ratio.applyTo(preset, StampChannel.Ratio)
    preset = KppResponse(xml, "Rotation").applyAxes(
        preset, StampAxisChannel.Rotation, KppSensors.readStrength(xml, "Rotation", 1.0),
    )
    // Pixel scatter must not change a line engine's density or spacing.
    if (!lines) preset = KppResponse(xml, "Scatter").applyTo(preset, StampChannel.Scatter)
    for (channel in StampChannel.entries) {
        if (channel.family != StampChannel.Family.Common && channel.appliesTo(preset)) {
            preset = KppResponse(xml, channel.kppKey).applyTo(preset, channel)
        }
    }
    valid(preset.valid && step.isFinite())
    return StampSource(
        tip.copy(
            spacing = step.toFloat().coerceIn(StudioStamps.SPACING),
            angle = if (angle > 180f) angle - 360f else angle,
        ),
        preset, if (lines) 0f else p.scatter.unit(), lines || p.scatterBothAxes,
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
    // Krita's color-smudge engine ignores Dual Brush even if a previous engine left the option on.
    masking = maskingEnabled && paintOpId != "colorsmudge",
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
