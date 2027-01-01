// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.document.LayerBlend
import com.reverie.paint.model.BrushCopyInput
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.DefaultStampInput
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StampAxisChannel
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampMotionCurve
import com.reverie.paint.studio.StampColor
import com.reverie.paint.studio.StampCurveBrush
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.HatchStyle
import com.reverie.paint.studio.StampHatching
import com.reverie.paint.studio.StampSketch
import com.reverie.paint.studio.StampSmudge
import com.reverie.paint.studio.StampTangent
import com.reverie.paint.studio.StampVariation
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.Properties
import org.json.JSONObject

/** Select the oldest standalone settings format that can reproduce this preset. */
internal val StampPreset?.settingsVersion: Int get() = when {
    this == null -> DesktopStampRecord.RPT6
    curveBrush != null -> DesktopStampRecord.RPT17
    hatching != null -> DesktopStampRecord.RPT16
    sketch != null -> DesktopStampRecord.RPT15
    tangent != null -> DesktopStampRecord.RPT14
    motion.isNotEmpty() -> DesktopStampRecord.RPT13
    tilt.isNotEmpty() -> DesktopStampRecord.RPT12
    smudge != null -> DesktopStampRecord.RPT11
    input != DefaultStampInput -> DesktopStampRecord.RPT10
    curves.isNotEmpty() -> DesktopStampRecord.RPT9
    usesComposite || diameter > 512f -> DesktopStampRecord.RPT8
    else -> DesktopStampRecord.RPT6
}

/** Persist the same tip settings in the local library and in the optional desktop record in a brush bundle. */
internal object DesktopStampRecord {
    const val RPT1 = 0x52505401
    const val RPT2 = 0x52505402 // Scatter amount and axis flag precede each mask.
    const val RPT3 = 0x52505403 // Optional preset defaults and pressure minima.
    const val RPT4 = 0x52505404 // Per-dab shape, transfer and scatter variation.
    const val RPT5 = 0x52505405 // Optional per-preset texture and secondary tip settings.
    const val RPT6 = 0x52505406 // Color dynamics. The actual secondary color is captured at stroke start.
    const val RPT7 = 0x52505407 // Immutable primary pipe identifier after the editable settings.
    const val RPT8 = 0x52505408 // Brush composite ID and default eraser state in the editable settings.
    const val RPT9 = 0x52505409 // Named pressure curves with original control points.
    const val RPT10 = 0x5250540a // Local input controls. Brush packages use the shared manifest instead.
    const val RPT11 = 0x5250540b // Color-smudge settings. Dry tips in the same library have no extra payload.
    const val RPT12 = 0x5250540c // Tilt sensor IDs, strength and knots, independently of pressure.
    const val RPT13 = 0x5250540d // Per-property speed, fade, distance, time and per-stroke random curves.
    const val RPT14 = 0x5250540e // Tangent normal source, channel mapping and tilt response.
    const val RPT15 = 0x5250540f // Sketch neighborhood, connections and line controls.
    const val RPT16 = 0x52505410 // Document-aligned hatching, pitch and pressure response.
    const val RPT17 = 0x52505411 // Curve brush history, connections and opacity.
    const val LATEST = RPT17

    fun readPipe(stream: DataInputStream, version: Int): String? {
        if (version < RPT7) return null
        return stream.readUTF().ifEmpty { null }?.also(::checkPipe)
    }

    fun writePipe(stream: DataOutputStream, version: Int, pipe: String?) {
        if (pipe != null) checkPipe(pipe)
        if (version >= RPT7) stream.writeUTF(pipe.orEmpty()) else check(pipe == null)
    }

    private fun checkPipe(name: String) {
        if (name.length !in 5..255 || !name.endsWith(".gih") ||
            name.any { it == '/' || it == '\\' || it.isISOControl() }
        ) {
            throw IOException("Invalid brush pipe name")
        }
    }

    fun read(stream: DataInputStream, version: Int, name: String): DesktopTipSettings {
        val spacing = stream.readFloat()
        val angle = stream.readFloat()
        val scatter = if (version >= RPT2) stream.readFloat() else 0f
        val bothAxes = version == RPT1 || stream.flag()
        val preset = if (version >= RPT3 && stream.flag()) StampPreset(
            stream.readFloat(), stream.readFloat(), stream.readFloat(),
            stream.readFloat(), stream.readFloat(), stream.readFloat(),
            if (version >= RPT4) stream.variation(version) else StampVariation.None,
            if (version >= RPT5 && stream.flag()) stream.surface() else null,
            if (version >= RPT8) stream.composite() else LayerBlend.Normal,
            version >= RPT8 && stream.flag(),
            if (version >= RPT9) stream.curves(StampChannel.entries) else emptyMap(),
            if (version >= RPT10) stream.inputProfile() else DefaultStampInput,
            if (version >= RPT11 && stream.flag()) stream.smudge() else null,
            if (version >= RPT12) stream.curves(StampAxisChannel.entries) else emptyMap(),
            if (version >= RPT13) stream.motion() else emptyList(),
            if (version >= RPT14 && stream.flag()) stream.tangent() else null,
            if (version >= RPT15 && stream.flag()) stream.sketch() else null,
            if (version >= RPT16 && stream.flag()) stream.hatching() else null,
            if (version >= RPT17 && stream.flag()) stream.curveBrush() else null,
        ) else null
        return DesktopTipSettings(name, spacing, angle, scatter, bothAxes, preset)
    }

    fun write(data: DataOutputStream, version: Int, tip: DesktopTipSettings) {
        data.writeFloat(tip.spacing)
        data.writeFloat(tip.angle)
        if (version >= RPT2) {
            data.writeFloat(tip.scatter)
            data.writeBoolean(tip.scatterBothAxes)
        }
        if (version >= RPT3) {
            data.writeBoolean(tip.preset != null)
            tip.preset?.let {
                data.writeFloat(it.diameter)
                data.writeFloat(it.opacity)
                data.writeFloat(it.flow)
                data.writeFloat(it.sizeMinimum)
                data.writeFloat(it.opacityMinimum)
                data.writeFloat(it.flowMinimum)
                if (version >= RPT4) data.variation(it.variation, version)
                if (version >= RPT5) data.surface(it.surface)
                if (version >= RPT8) {
                    data.writeUTF(it.composite.id)
                    data.writeBoolean(it.eraser)
                } else check(it.settingsVersion < RPT8)
                if (version >= RPT9) data.curves(StampChannel.entries, it.curves) else check(it.curves.isEmpty())
                if (version >= RPT10) {
                    data.writeUTF(if (it.input == DefaultStampInput) "" else it.input.toBrushJson().toString())
                } else check(it.input == DefaultStampInput)
                if (version >= RPT11) data.smudge(it.smudge) else check(it.smudge == null)
                if (version >= RPT12) data.curves(StampAxisChannel.entries, it.tilt) else check(it.tilt.isEmpty())
                if (version >= RPT13) data.motion(it.motion) else check(it.motion.isEmpty())
                if (version >= RPT14) data.tangent(it.tangent) else check(it.tangent == null)
                if (version >= RPT15) data.sketch(it.sketch) else check(it.sketch == null)
                if (version >= RPT16) data.hatching(it.hatching) else check(it.hatching == null)
                if (version >= RPT17) data.curveBrush(it.curveBrush) else check(it.curveBrush == null)
            }
        }
    }

    private fun DataInputStream.curveBrush() = StampCurveBrush(
        readUnsignedShort(), flag(), flag(), readFloat(), readFloat(), readFloat(),
    ).also { if (!it.valid) throw IOException("Invalid curve brush settings") }

    private fun DataOutputStream.curveBrush(value: StampCurveBrush?) {
        writeBoolean(value != null)
        if (value == null) return
        writeShort(value.history)
        writeBoolean(value.makeConnection)
        writeBoolean(value.smoothing)
        writeFloat(value.curvesOpacity)
        writeFloat(value.widthScale)
        writeFloat(value.opacityScale)
    }

    private fun DataInputStream.hatching(): StampHatching {
        val code = readUnsignedByte()
        val style = HatchStyle.entries.firstOrNull { it.wire == code }
            ?: throw IOException("Invalid hatching style")
        return StampHatching(
            readFloat(), readFloat(), readFloat(), readFloat(), readFloat(), style, readUnsignedByte(),
            flag(), flag(), flag(), flag(), readFloat(), readFloat(), readFloat(), readFloat(),
        ).also { if (!it.valid) throw IOException("Invalid hatching settings") }
    }

    private fun DataOutputStream.hatching(value: StampHatching?) {
        writeBoolean(value != null)
        if (value == null) return
        check(value.valid)
        writeByte(value.style.wire)
        writeFloat(value.angle)
        writeFloat(value.separation)
        writeFloat(value.thickness)
        writeFloat(value.originX)
        writeFloat(value.originY)
        writeByte(value.intervals)
        writeBoolean(value.antialias)
        writeBoolean(value.subpixel)
        writeBoolean(value.background)
        writeBoolean(value.randomCross)
        writeFloat(value.angleScale)
        writeFloat(value.separationScale)
        writeFloat(value.thicknessScale)
        writeFloat(value.crossScale)
    }

    private fun DataInputStream.sketch() = StampSketch(
        readUnsignedByte(), readFloat(), readFloat(), flag(), flag(), flag(), flag(), flag(), flag(), flag(), flag(),
        readFloat(), readFloat(), readFloat(),
    ).also { if (!it.valid) throw IOException("Invalid sketch settings") }

    private fun DataOutputStream.sketch(value: StampSketch?) {
        writeBoolean(value != null)
        if (value == null) return
        check(value.valid)
        writeByte(value.lineWidth)
        writeFloat(value.probability)
        writeFloat(value.offset)
        writeBoolean(value.simpleMode)
        writeBoolean(value.makeConnection)
        writeBoolean(value.magnetify)
        writeBoolean(value.randomRGB)
        writeBoolean(value.randomOpacity)
        writeBoolean(value.distanceOpacity)
        writeBoolean(value.distanceDensity)
        writeBoolean(value.antiAliasing)
        writeFloat(value.widthScale)
        writeFloat(value.densityScale)
        writeFloat(value.offsetScale)
    }

    private fun DataInputStream.tangent(): StampTangent {
        val wire = readUnsignedByte()
        val source = StampTangent.Source.entries.firstOrNull { it.wire == wire }
            ?: throw IOException("Invalid tangent source")
        return StampTangent(
            source, readUnsignedByte(), readUnsignedByte(), readUnsignedByte(), readFloat(), readFloat(),
        ).also { if (!it.valid) throw IOException("Invalid tangent settings") }
    }

    private fun DataOutputStream.tangent(value: StampTangent?) {
        writeBoolean(value != null)
        if (value == null) return
        check(value.valid)
        writeByte(value.source.wire)
        writeByte(value.red)
        writeByte(value.green)
        writeByte(value.blue)
        writeFloat(value.sensitivity)
        writeFloat(value.mix)
    }

    private fun DataInputStream.smudge() = StampSmudge(
        readUnsignedByte(), readFloat(), readFloat(), readFloat(), flag(), flag(), flag(),
    ).also { if (!it.valid) throw IOException("Invalid color smudge settings") }

    private fun DataOutputStream.smudge(wet: StampSmudge?) {
        writeBoolean(wet != null)
        if (wet == null) return
        writeByte(wet.mode)
        writeFloat(wet.length)
        writeFloat(wet.colorRate)
        writeFloat(wet.radius)
        writeBoolean(wet.smearAlpha)
        writeBoolean(wet.overlayMode)
        writeBoolean(wet.useNewEngine)
    }

    private fun DataInputStream.inputProfile(): BrushCopyInput {
        val raw = readUTF()
        if (raw.isEmpty()) return DefaultStampInput
        if (raw.length > 8192) throw IOException("Invalid brush input length")
        return try {
            readBrushInput(JSONObject(raw))
        } catch (failure: IllegalArgumentException) {
            throw IOException("Invalid brush input", failure)
        } catch (failure: org.json.JSONException) {
            throw IOException("Invalid brush input", failure)
        }
    }

    private fun <C : Enum<C>> DataInputStream.curves(channels: List<C>): Map<C, DynamicOptionConfig> {
        val count = readUnsignedByte()
        if (count > channels.size) throw IOException("Too many brush curves")
        return buildMap {
            repeat(count) {
                val name = readUTF()
                val channel = channels.firstOrNull { it.name == name } ?: throw IOException("Unknown brush channel")
                if (channel in this) throw IOException("Duplicate brush channel")
                val enabled = flag()
                val sensor = if (channel is StampAxisChannel) readUTF() else BrushSensor.PRESSURE.id
                val strength = if (channel is StampAxisChannel) readFloat() else 1f
                put(channel, DynamicOptionConfig(name, enabled, sensor, points(), strength))
            }
        }
    }

    private fun <C : Enum<C>> DataOutputStream.curves(channels: List<C>, options: Map<C, DynamicOptionConfig>) {
        writeByte(options.size)
        for (channel in channels) {
            val option = options[channel] ?: continue
            writeUTF(channel.name)
            writeBoolean(option.enabled)
            if (channel is StampAxisChannel) {
                writeUTF(option.sensorId)
                writeFloat(option.strength)
            }
            points(option.points)
        }
    }

    private fun DataInputStream.points(): List<CurvePoint> {
        val length = readUnsignedByte()
        if (length !in 2..StampChannel.MAX_POINTS) throw IOException("Invalid curve length")
        var previous = -1f
        return List(length) {
            val x = readFloat()
            val y = readFloat()
            if (x !in 0f..1f || y !in 0f..1f || x <= previous) throw IOException("Invalid curve point")
            previous = x
            CurvePoint(x, y)
        }
    }

    private fun DataOutputStream.points(points: List<CurvePoint>) {
        writeByte(points.size)
        for (point in points) {
            writeFloat(point.x)
            writeFloat(point.y)
        }
    }

    private fun DataInputStream.motion(): List<StampMotionCurve> {
        val count = readUnsignedByte()
        if (count > StampMotionCurve.limit) throw IOException("Too many motion curves")
        return List(count) {
            val name = readUTF()
            val channel = StampAxisChannel.entries.firstOrNull { it.name == name }
                ?: throw IOException("Unknown motion channel")
            val enabled = flag()
            val sensor = readUTF()
            val strength = readFloat()
            val span = readInt()
            val periodic = flag()
            val option = DynamicOptionConfig(name, enabled, sensor, points(), strength)
            StampMotionCurve(channel, option, span, periodic)
        }
    }

    private fun DataOutputStream.motion(curves: List<StampMotionCurve>) {
        writeByte(curves.size)
        for (curve in curves) {
            writeUTF(curve.channel.name)
            writeBoolean(curve.option.enabled)
            writeUTF(curve.option.sensorId)
            writeFloat(curve.option.strength)
            writeInt(curve.span)
            writeBoolean(curve.periodic)
            points(curve.option.points)
        }
    }

    private fun DataInputStream.composite(): LayerBlend {
        val name = readUTF()
        return LayerBlend.fromId(name)?.takeIf { it.id == name && it != LayerBlend.Erase }
            ?: throw IOException("Invalid brush composite")
    }

    private fun DataInputStream.flag() = when (readUnsignedByte()) {
        0 -> false
        1 -> true
        else -> throw IOException("Invalid tip flag")
    }

    // RPT4 uses fixed-width values inside the optional preset record. Plain tips have no extra payload.
    private fun DataInputStream.variation(version: Int) = StampVariation(
        readFloat(), readFloat(), readFloat(), readFloat(), readFloat(), readFloat(),
        readUnsignedByte(), flag(), flag(), flag(), flag(),
        if (version >= RPT6) {
            StampColor(readFloat(), readFloat(), readFloat(), readFloat(), flag())
        } else StampColor.None,
    )

    private fun DataOutputStream.variation(value: StampVariation, version: Int) {
        writeFloat(value.roundnessMinimum)
        writeFloat(value.sizeJitter)
        writeFloat(value.angleJitter)
        writeFloat(value.roundnessJitter)
        writeFloat(value.opacityJitter)
        writeFloat(value.flowJitter)
        writeByte(value.scatterCount)
        writeBoolean(value.scatterPressure)
        writeBoolean(value.followDirection)
        writeBoolean(value.flipXJitter)
        writeBoolean(value.flipYJitter)
        if (version >= RPT6) with(value.color) {
            writeFloat(hueJitter)
            writeFloat(satJitter)
            writeFloat(valJitter)
            writeFloat(secondaryMix)
            writeBoolean(pressureMix)
        }
    }

    // Reuse the portable surface keys and ranges, but reject unknown or damaged values in the
    // binary library. Preferences can fall back silently. A library must survive a failed read intact.
    private fun RasterSurface.properties() = Properties().apply { storeRasterSurface(this@properties, "") }

    private fun DataInputStream.surface(): RasterSurface {
        val fields = Properties()
        val count = readUnsignedByte()
        if (count !in 1..32) throw IOException("Invalid surface field count")
        repeat(count) {
            val key = readUTF()
            val value = readUTF()
            if (key.length > 32 || value.length > 255 || fields.setProperty(key, value) != null) {
                throw IOException("Invalid surface field")
            }
        }
        val surface = fields.readRasterSurface("")
        if (surface.properties() != fields) throw IOException("Invalid brush surface")
        return surface
    }

    private fun DataOutputStream.surface(value: RasterSurface?) {
        writeBoolean(value != null)
        if (value == null) return
        val fields = value.properties()
        writeByte(fields.size)
        for (key in fields.stringPropertyNames().sorted()) {
            writeUTF(key)
            writeUTF(fields.getProperty(key))
        }
    }
}
