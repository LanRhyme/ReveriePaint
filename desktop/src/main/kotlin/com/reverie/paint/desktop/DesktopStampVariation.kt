// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.document.LayerBlend
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.StampAxisChannel
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampColor
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampVariation

private const val CURVE_STEPS = 1024
private const val CURVE_HEADER = 19
private const val SMUDGE_HEADER = CURVE_HEADER + 7
private const val TANGENT_HEADER = CURVE_HEADER + 6
private const val SKETCH_HEADER = CURVE_HEADER + 14
private const val HATCH_HEADER = CURVE_HEADER + 1 + 15
private const val CURVE_BRUSH_HEADER = CURVE_HEADER + 1 + 6
private const val MASK_PAGE = 20
private const val WIDE_FLAG = 1 shl MASK_PAGE
private const val HATCH_FLAG = 1 shl 20
private const val CURVE_BRUSH_FLAG = 1 shl 25
private const val SMUDGE_FLAG = 256
private const val MOTION_FLAG = 1 shl 14
private const val TANGENT_FLAG = 1 shl 15
private const val SKETCH_FLAG = 1 shl 16
private const val MOTION_FIELDS = 5

/** The original image-tip response, including the KPP knots used to approximate sqrt(pressure). */
internal object ImageTipPressure {
    const val MIN_SIZE = .15f
    private val opacity = DynamicOptionConfig(
        StampChannel.Opacity.name, true,
        points = List(5) { index -> (index / 4f).let { CurvePoint(it * it, it) } },
    )
    val opacityCurve = opacity.points.joinToString("") { "${it.x},${it.y};" }
    private val defaultCurves = mapOf(StampChannel.Opacity to opacity)

    fun preset(diameter: Float) = StampPreset(diameter, 1f, 1f, MIN_SIZE, 0f, 1f, curves = defaultCurves)

    // When only input controls changed, retain the exact native square root and coverage accumulation.
    fun matches(preset: StampPreset) = with(preset) {
        sizeMinimum == MIN_SIZE && opacityMinimum == 0f && flowMinimum == 1f &&
            variation == StampVariation.None && !usesComposite && smudge == null && curves == defaultCurves &&
            tangent == null && sketch == null && hatching == null && curveBrush == null &&
            tilt.values.none { it.enabled } && motion.none { it.option.enabled }
    }
}

/** A null response selects DesktopRaster::Stamp::vary's legacy image-tip path. */
internal fun StampPreset.nativeResponse() = takeUnless(ImageTipPressure::matches)

internal fun StampPreset.stampPacket(secondary: Int = -1, erase: Boolean = eraser) =
    variation.stampVariationPacket(secondary, this, if (erase) LayerBlend.Erase else composite)

internal fun StampVariation.stampVariationPacket(secondary: Int = -1) =
    stampVariationPacket(secondary, null, LayerBlend.Normal)

/** A single packet per stroke. Keep the order synchronized with readStampVariation in the desktop bridge. */
private fun StampVariation.stampVariationPacket(
    secondary: Int, preset: StampPreset?, composite: LayerBlend,
): FloatArray? {
    fun flag(value: Boolean) = if (value) 1f else 0f
    val curves = preset?.curves.orEmpty()
    val tilt = preset?.tilt.orEmpty()
    val motion = preset?.motion.orEmpty()
    val wet = preset?.smudge?.takeUnless { composite == LayerBlend.Erase }
    val normal = preset?.tangent?.takeUnless { composite == LayerBlend.Erase }
    val sketch = preset?.sketch
    val hatching = preset?.hatching
    val curveBrush = preset?.curveBrush
    val header = when {
        wet != null -> SMUDGE_HEADER
        normal != null -> TANGENT_HEADER
        sketch != null -> SKETCH_HEADER
        hatching != null -> HATCH_HEADER
        curveBrush != null -> CURVE_BRUSH_HEADER
        else -> CURVE_HEADER
    }
    val family = if (preset == null || preset.smudge != null && wet == null) StampChannel.Family.Common
        else preset.family
    fun applies(channel: StampChannel) = channel.appliesTo(family)
    val active = curves.count { (channel, curve) -> curve.enabled && applies(channel) }
    val tilted = tilt.values.count { it.enabled }
    val moving = motion.count { it.option.enabled }
    val hasCurves = header > CURVE_HEADER || active > 0 || tilted > 0 || moving > 0
    val length = when {
        hasCurves -> header + active * (CURVE_STEPS + 1) + tilted * (CURVE_STEPS + 3) +
            moving * (CURVE_STEPS + 1 + MOTION_FIELDS)
        composite != LayerBlend.Normal -> 18
        color != StampColor.None -> 17
        this != StampVariation.None -> 11
        else -> return null
    }
    val packet = FloatArray(length)
    packet[0] = roundnessMinimum
    packet[1] = sizeJitter
    packet[2] = angleJitter
    packet[3] = roundnessJitter
    packet[4] = opacityJitter
    packet[5] = flowJitter
    packet[6] = scatterCount.toFloat()
    packet[7] = flag(scatterPressure)
    packet[8] = flag(followDirection)
    packet[9] = flag(flipXJitter)
    packet[10] = flag(flipYJitter)
    if (packet.size >= 17) {
        packet[11] = color.hueJitter
        packet[12] = color.satJitter
        packet[13] = color.valJitter
        packet[14] = color.secondaryMix
        packet[15] = flag(color.pressureMix)
        // A Float represents every 24-bit RGB integer exactly. Opacity belongs to the stroke.
        packet[16] = (secondary and 0xffffff).toFloat()
    }
    if (packet.size >= 18) packet[17] = composite.ordinal.toFloat()
    if (wet != null) {
        packet[19] = wet.mode.toFloat()
        packet[20] = wet.length
        packet[21] = wet.colorRate
        packet[22] = wet.radius
        packet[23] = flag(wet.smearAlpha)
        packet[24] = flag(wet.overlayMode)
        packet[25] = flag(wet.useNewEngine)
    } else if (normal != null) {
        packet[19] = normal.source.wire.toFloat()
        packet[20] = normal.red.toFloat()
        packet[21] = normal.green.toFloat()
        packet[22] = normal.blue.toFloat()
        packet[23] = normal.sensitivity
        packet[24] = normal.mix
    } else if (sketch != null) {
        packet[19] = sketch.lineWidth.toFloat()
        packet[20] = sketch.probability
        packet[21] = sketch.offset
        packet[22] = flag(sketch.simpleMode)
        packet[23] = flag(sketch.makeConnection)
        packet[24] = flag(sketch.magnetify)
        packet[25] = flag(sketch.randomRGB)
        packet[26] = flag(sketch.randomOpacity)
        packet[27] = flag(sketch.distanceOpacity)
        packet[28] = flag(sketch.distanceDensity)
        packet[29] = flag(sketch.antiAliasing)
        packet[30] = sketch.widthScale
        packet[31] = sketch.densityScale
        packet[32] = sketch.offsetScale
    } else if (hatching != null) {
        // packet[19] holds the second curve mask word.
        packet[20] = hatching.angle
        packet[21] = hatching.separation
        packet[22] = hatching.thickness
        packet[23] = hatching.originX
        packet[24] = hatching.originY
        packet[25] = hatching.style.wire.toFloat()
        packet[26] = hatching.intervals.toFloat()
        packet[27] = flag(hatching.antialias)
        packet[28] = flag(hatching.subpixel)
        packet[29] = flag(hatching.background)
        packet[30] = flag(hatching.randomCross)
        fun scale(channel: StampChannel) = hatching.scale(channel, curves[channel]?.enabled == true)
        packet[31] = scale(StampChannel.HatchAngle)
        packet[32] = scale(StampChannel.Separation)
        packet[33] = scale(StampChannel.Thickness)
        packet[34] = scale(StampChannel.Crosshatching)
    } else if (curveBrush != null) {
        packet[20] = curveBrush.history.toFloat()
        packet[21] = flag(curveBrush.makeConnection)
        packet[22] = flag(curveBrush.smoothing)
        packet[23] = curveBrush.curvesOpacity
        packet[24] = curveBrush.widthScale
        packet[25] = curveBrush.opacityScale
    }
    if (hasCurves) {
        // Sample the editor spline once at stroke start. Native dabs interpolate adjacent levels.
        var mask = when {
            wet != null -> SMUDGE_FLAG
            normal != null -> TANGENT_FLAG
            sketch != null -> SKETCH_FLAG
            hatching != null -> HATCH_FLAG
            curveBrush != null -> CURVE_BRUSH_FLAG
            else -> 0
        }
        var offset = header
        fun sample(curve: DynamicOptionConfig) {
            for (level in 0..CURVE_STEPS) packet[offset++] = curve.evaluate(level.toFloat() / CURVE_STEPS)
        }
        // The native reader visits active channels in ascending bit order, including the pen axes.
        fun pressure(afterAxes: Boolean) {
            for (channel in StampChannel.entries) {
                if ((channel.bit > MOTION_FLAG) != afterAxes || !applies(channel)) continue
                val curve = curves[channel] ?: continue
                if (!curve.enabled) continue
                mask = mask or channel.bit
                sample(curve)
            }
        }
        pressure(afterAxes = false)
        for (channel in StampAxisChannel.entries) {
            val curve = tilt[channel] ?: continue
            if (!curve.enabled) continue
            mask = mask or channel.tiltBit
            packet[offset++] = when (curve.sensorId) {
                BrushSensor.TILT_ELEVATION.id -> 0f
                BrushSensor.TILT_X.id -> 1f
                BrushSensor.TILT_Y.id -> 2f
                BrushSensor.TILT_DIRECTION.id -> 3f
                BrushSensor.ROTATION.id -> 4f
                else -> error("Invalid pen axis")
            }
            packet[offset++] = curve.strength
            sample(curve)
        }
        pressure(afterAxes = true)
        for (curve in motion) {
            if (!curve.option.enabled) continue
            mask = mask or MOTION_FLAG
            packet[offset++] = curve.channel.wire.toFloat()
            packet[offset++] = curve.sensorIndex.toFloat()
            packet[offset++] = curve.span.toFloat()
            packet[offset++] = flag(curve.periodic)
            packet[offset++] = curve.option.strength
            sample(curve.option)
        }
        check(offset == length)
        if (mask < WIDE_FLAG) {
            packet[18] = mask.toFloat()
        } else {
            // Each word fits in the 24-bit significand, even with all channels active.
            packet[18] = ((mask and (WIDE_FLAG - 1)) or WIDE_FLAG).toFloat()
            packet[19] = (mask ushr MASK_PAGE).toFloat()
        }
    }
    return packet
}
