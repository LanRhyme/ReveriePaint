// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.desktop.files.valid
import com.reverie.paint.document.kpp.KppHelper
import com.reverie.paint.document.kpp.KppSensors
import com.reverie.paint.document.kpp.KppXml
import com.reverie.paint.document.kpp.PngChunks
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.model.PaintOpIds
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StampAxisChannel
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampSmudge
import com.reverie.paint.studio.StampVariation
import com.reverie.paint.studio.StudioStamp
import com.reverie.paint.studio.StudioStamps
import java.security.MessageDigest
import java.util.HexFormat

/**
 * The stamp manifest preserves the exact desktop brush. Android and Krita read this KPP preset
 * instead. Shape, aspect ratio and static flips are already baked into the main alpha mask.
 */
internal fun stampKpp(
    stamp: StudioStamp, tip: String, preview: ByteArray, resources: Map<String, ByteArray>,
): ByteArray {
    valid(stamp.width in 1..512 && stamp.height in 1..512 && stamp.preset?.valid != false)
    valid(stamp.spacing in StudioStamps.SPACING && stamp.angle in StudioStamps.ANGLE &&
        stamp.scatter in StudioStamps.SCATTER)
    valid(stamp.name.isNotBlank() && stamp.name.length <= StudioStamps.MAX_NAME_LENGTH &&
        stamp.name.none { it.isISOControl() || it == '\uFFFE' || it == '\uFFFF' })
    // Only accept the locally generated raster thumbnail. Never inflate metadata from the source PNG.
    valid(preview.size <= 4 * 1024 * 1024 && PngChunks.isPng(preview))
    var header = false
    var image = false
    var end = false
    for (chunk in PngChunks.chunks(preview)) {
        valid(!end && !PngChunks.isText(chunk))
        if (!header) valid(chunk.type == "IHDR")
        when (chunk.type) {
            "IHDR" -> {
                valid(!header && chunk.dataEnd - chunk.dataStart == 13)
                header = true
            }
            "IDAT" -> image = true
            "IEND" -> end = chunk.end == preview.size && chunk.dataStart == chunk.dataEnd
        }
    }
    valid(image && end)
    fun asset(folder: String, name: String): ByteArray {
        valid(name.length in 1..255 && name.none { it.isISOControl() || it in "/\\:\"<>&" })
        valid(name.endsWith(".png") || (folder == "brushes" && name.endsWith(".gih")))
        return resources["$folder/$name"]?.takeIf { it.isNotEmpty() } ?: fail(FileError.DAMAGED)
    }
    valid(tip.endsWith(if (stamp.pipe == null) ".png" else ".gih"))
    asset("brushes", tip)
    val brush = StampKppXml(stamp)
    brush.main(tip)
    stamp.preset?.let { preset ->
        val surface = preset.surface ?: return@let
        if (surface.maskTip.isNotEmpty()) asset("brushes", surface.maskTip)
        if (surface.masking || surface.maskTip.isNotEmpty()) brush.mask(surface, preset.diameter)
        if (surface.pattern.isNotEmpty()) brush.texture(surface, asset("patterns", surface.pattern))
    }
    return KppHelper.replacePresetXml(preview, brush.xml)
}

private class StampKppXml(private val stamp: StudioStamp) {
    private val name = stamp.name
    private val engine = when {
        stamp.preset?.curveBrush != null -> PaintOpIds.CURVE
        stamp.preset?.sketch != null -> PaintOpIds.SKETCH
        stamp.preset?.hatching != null -> PaintOpIds.HATCHING
        stamp.preset?.tangent != null -> PaintOpIds.TANGENT_NORMAL
        stamp.preset?.smudge != null -> PaintOpIds.COLOR_SMUDGE
        else -> PaintOpIds.PAINTBRUSH
    }
    private val title = name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    var xml = """<?xml version="1.0" encoding="UTF-8"?>
<Preset name="$title" paintopid="$engine">
</Preset>"""
        private set

    private fun set(key: String, value: Any) {
        xml = KppXml.set(xml, key, value.toString())
    }

    fun main(tip: String) {
        val preset = stamp.preset
        val variation = preset?.variation ?: StampVariation.None
        val edge = maxOf(stamp.width, stamp.height)
        val diameter = preset?.diameter ?: edge.toFloat()
        // Krita has no independent scatter count. Follow the Android ABR importer's density approximation.
        val count = if (stamp.scatter > 0f) variation.scatterCount else 1
        val spacing = (stamp.spacing / count).coerceAtLeast(.01f)
        set("paintop", engine)
        preset?.tangent?.writeKpp(::set)
        preset?.hatching?.let { hatch ->
            hatch.writeKpp(::set)
            for (channel in StampChannel.entries) {
                if (channel.family != StampChannel.Family.Hatching) continue
                var sensor = pressureCurve(channel)?.let { KppSensors.single("pressure", it) }
                if (channel == StampChannel.Crosshatching && hatch.randomCross) {
                    sensor = KppSensors.addSensor(sensor, "fuzzy")
                }
                val scale = hatch.scale(channel, sensor != null)
                option(channel.kppKey, if (scale < 0f) 1f else scale, sensor, scale >= 0f)
            }
        }
        fun strength(channel: StampChannel, value: Float) {
            val sensor = pressureCurve(channel)?.let { KppSensors.single("pressure", it) }
            option(channel.kppKey, value, sensor, sensor != null || value != 1f)
        }
        preset?.curveBrush?.let { path ->
            path.writeKpp(diameter, ::set)
            strength(StampChannel.LineWidth, path.widthScale)
            strength(StampChannel.CurvesOpacity, path.opacityScale)
        }
        preset?.sketch?.let { sketch ->
            sketch.writeKpp(::set)
            strength(StampChannel.LineWidth, sketch.widthScale)
            strength(StampChannel.Density, sketch.densityScale)
            strength(StampChannel.OffsetScale, sketch.offsetScale)
        }
        preset?.smudge?.let(::smudge)
        if (preset?.usesComposite == true) {
            set("CompositeOp", preset.composite.id)
            set("EraserMode", preset.eraser)
        }
        set("paintopSize", diameter)
        set("PaintOpAction", 2)
        set(KppXml.BRUSH_DEF, fileTip(tip, stamp.angle, spacing, diameter.toDouble() / edge, stamp))
        set("requiredBrushFile", tip)
        set("requiredBrushFilesList", tip)

        // Plain masks use the same size and opacity response as DesktopRaster::Stamp::vary.
        response(StampChannel.Size, 1f, preset?.sizeMinimum ?: ImageTipPressure.MIN_SIZE, variation.sizeJitter)
        if (preset == null) {
            option("Opacity", 1f, KppSensors.single("pressure", ImageTipPressure.opacityCurve))
        } else {
            response(StampChannel.Opacity, preset.opacity, preset.opacityMinimum, variation.opacityJitter)
        }
        response(StampChannel.Flow, preset?.flow ?: 1f, preset?.flowMinimum ?: 1f, variation.flowJitter)
        response(StampChannel.Ratio, 1f, variation.roundnessMinimum, variation.roundnessJitter)
        rotation(variation)
        scatter(stamp.scatter, stamp.scatterBothAxes, variation.scatterPressure)
        mirror(variation.flipXJitter, variation.flipYJitter)

        val color = variation.color
        xml = KppSensors.writeJitter(xml, "h", color.hueJitter.toDouble(), color.hueJitter > 0f)
        xml = KppSensors.writeJitter(xml, "s", color.satJitter.toDouble(), color.satJitter > 0f)
        xml = KppSensors.writeJitter(xml, "v", color.valJitter.toDouble(), color.valJitter > 0f)
        if (color.secondaryMix > 0f) {
            // Mix curves express foreground weight. A constant MixValue would wash out the stroke.
            val driver = if (color.pressureMix) "pressure" else "fuzzy"
            option("Mix", 1f, KppSensors.single(driver, ramp(1f - color.secondaryMix)))
        }
    }

    private fun fileTip(
        file: String, angle: Float, spacing: Float, scale: Double = 1.0, stamp: StudioStamp? = null,
    ): String {
        val type = if (file.endsWith(".gih")) "gbr_brush" else "png_brush"
        val size = if (stamp == null) "" else """ width="${stamp.width}" height="${stamp.height}""""
        return """<Brush scale="$scale"$size type="$type" useAutoSpacing="0" spacing="$spacing" BrushVersion="2" """ +
            """filename="$file" angle="${Math.toRadians(angle.toDouble())}" brushApplication="0"/>"""
    }

    private fun ramp(minimum: Float) = if (minimum == 0f) KppSensors.LINEAR else "0,$minimum;1,1;"

    private fun option(id: String, value: Float, sensor: String?, checked: Boolean = sensor != null) {
        xml = KppSensors.writeStrength(xml, id, value.toDouble(), checked)
        set("${id}UseCurve", sensor != null)
        if (sensor == null) return
        xml = KppSensors.writeSensor(xml, id, sensor)
        // Pressure, tilt, progress and jitter have independent curves.
        set("${id}UseSameCurve", false)
        set("${id}curveMode", 0)
    }

    private fun smudge(settings: StampSmudge) {
        set("SmudgeRateMode", settings.mode)
        set("SmudgeRateSmearAlpha", settings.smearAlpha)
        set("SmudgeRateUseNewEngine", settings.useNewEngine)
        set("MergedPaint", settings.overlayMode)
        set("SmudgeRadiusVersion", 2)
        fun strength(channel: StampChannel, value: Float) {
            val sensor = pressureCurve(channel)?.let { KppSensors.single("pressure", it) }
            // An unchecked SmudgeRate means full transport. Keep a checked zero explicit.
            val checked = channel == StampChannel.SmudgeRate || value > 0f || sensor != null
            option(channel.name, value, sensor, checked)
        }
        strength(StampChannel.SmudgeRate, settings.length)
        strength(StampChannel.ColorRate, settings.colorRate)
        strength(StampChannel.SmudgeRadius, settings.radius)
    }

    private fun DynamicOptionConfig.knots() = points.joinToString("") { "${it.x},${it.y};" }

    private fun pressureCurve(channel: StampChannel) =
        stamp.preset?.curves?.get(channel)?.takeIf { it.enabled }?.knots()

    private fun response(channel: StampChannel, value: Float, minimum: Float, jitter: Float) {
        val curve = pressureCurve(channel) ?: if (minimum < 1f) ramp(minimum) else null
        var sensor = curve?.let { KppSensors.single("pressure", it) }
        val tilt = StampAxisChannel.of(channel)?.let { stamp.preset?.tilt?.get(it) }
        if (tilt?.enabled == true) sensor = KppSensors.addSensor(sensor, tilt.sensorId, tilt.knots())
        if (jitter > 0f) sensor = KppSensors.addSensor(sensor, "fuzzy", ramp(1f - jitter))
        option(channel.name, value, addMotion(channel.name, sensor))
    }

    private fun addMotion(channel: String, original: String?): String? {
        var sensor = original
        for (curve in stamp.preset?.motion.orEmpty()) {
            if (!curve.option.enabled || curve.channel.name != channel) continue
            val span = if (curve.hasSpan) KppSensors.Span(curve.span, curve.periodic) else null
            sensor = KppSensors.addSensor(sensor, curve.option.sensorId, curve.option.knots(), span)
        }
        return sensor
    }

    private fun rotation(variation: StampVariation) {
        var sensor = if (variation.followDirection) KppSensors.single("drawingangle") else null
        val tilt = stamp.preset?.tilt?.get(StampAxisChannel.Rotation)?.takeIf { it.enabled }
        if (tilt != null) sensor = KppSensors.addSensor(sensor, tilt.sensorId, tilt.knots())
        if (variation.angleJitter > 0f) sensor = KppSensors.addSensor(sensor, "fuzzy")
        // KPP has one strength for all rotation sensors. The exact record keeps both controls.
        sensor = addMotion("Rotation", sensor)
        val turn = stamp.preset?.motion?.firstOrNull { it.channel == StampAxisChannel.Rotation && it.option.enabled }
        val value = variation.angleJitter.takeIf { it > 0f } ?: tilt?.strength ?: turn?.option?.strength ?: 1f
        if (sensor != null) option("Rotation", value, sensor)
    }

    private fun scatter(value: Float, both: Boolean, pressure: Boolean, prefix: String = "") {
        if (value <= 0f) return
        val fuzzy = KppSensors.single("fuzzy")
        val sensor = if (pressure) {
            KppSensors.addSensor(fuzzy, "pressure", pressureCurve(StampChannel.Scatter) ?: KppSensors.LINEAR)
        } else fuzzy
        set("${prefix}PressureScatter", true)
        set("${prefix}ScatterValue", value)
        set("${prefix}ScatterUseCurve", true)
        set("${prefix}ScatterSensor", sensor)
        set("${prefix}ScatterUseSameCurve", false)
        set("${prefix}ScattercurveMode", 0)
        set("${prefix}Scattering/AxisX", both)
        set("${prefix}Scattering/AxisY", true)
    }

    private fun mirror(x: Boolean, y: Boolean, prefix: String = "") {
        if (!x && !y) return
        set("${prefix}PressureMirror", true)
        set("${prefix}MirrorUseCurve", true)
        set("${prefix}MirrorSensor", KppSensors.single("fuzzy"))
        set("${prefix}HorizontalMirrorEnabled", x)
        set("${prefix}VerticalMirrorEnabled", y)
    }

    fun mask(surface: RasterSurface, diameter: Float) {
        val prefix = "MaskingBrush/Preset/"
        set("MaskingBrush/Enabled", surface.masking)
        set("MaskingBrush/MaskingCompositeOp", surface.blend)
        set("MaskingBrush/UseMasterSize", true)
        set("MaskingBrush/MasterSizeCoeff", surface.ratio)
        set("${prefix}paintop", "paintbrush")
        set("${prefix}OpacityUseCurve", false)
        set("${prefix}FlowUseCurve", false)
        val definition = if (surface.maskTip.isBlank()) {
            KppXml.autoBrushDef(
                size = diameter.toDouble() * surface.ratio, spacing = surface.spacing.toDouble(),
                angleRad = Math.toRadians(surface.angle.toDouble()), fade = surface.fade.toDouble(),
                shape = surface.shape,
            )
        } else {
            set("${prefix}SoftnessValue", surface.fade)
            set("${prefix}PressureSoftness", true)
            set("${prefix}SoftnessUseCurve", false)
            fileTip(surface.maskTip, surface.angle, surface.spacing)
        }
        set(KppXml.MASK_BRUSH_DEF, definition)
        scatter(surface.scatter, surface.scatterBothAxes, false, prefix)
        mirror(surface.flipX, surface.flipY, prefix)
    }

    fun texture(surface: RasterSurface, png: ByteArray) {
        val digest = MessageDigest.getInstance("MD5").digest(png)
        set("Texture/Pattern/Enabled", surface.texture)
        set("Texture/Pattern/PatternFileName", surface.pattern)
        set("Texture/Pattern/Name", surface.pattern)
        set("Texture/Pattern/PatternMD5Sum", HexFormat.of().formatHex(digest))
        set("Texture/Pattern/PatternMD5", "")
        set("Texture/Pattern/Scale", surface.scale)
        set("Texture/Pattern/TexturingMode", surface.textureMode)
        set("Texture/Pattern/Invert", surface.invert)
        set("Texture/Pattern/UseSoftTexturing", surface.textureSoft)
        set("Texture/Pattern/Brightness", surface.brightness)
        set("Texture/Pattern/Contrast", surface.contrast)
        val id = "Texture/Strength/"
        xml = KppSensors.writeStrength(xml, id, surface.strength.toDouble(), true)
        if (surface.textureMinimum >= 0f) {
            set("${id}UseCurve", true)
            val curve = ramp(surface.textureMinimum)
            set("${id}commonCurve", curve)
            xml = KppSensors.writeSensor(xml, id, KppSensors.single("pressure", curve))
        }
    }
}
