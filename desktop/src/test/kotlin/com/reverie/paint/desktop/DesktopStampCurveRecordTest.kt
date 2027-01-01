// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.model.PortableStampRecord
import com.reverie.paint.studio.HatchStyle
import com.reverie.paint.studio.StampAxisChannel
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampHatching
import com.reverie.paint.studio.StampCurveBrush
import com.reverie.paint.studio.StampMotionCurve
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampSketch
import com.reverie.paint.studio.StampSmudge
import com.reverie.paint.studio.StampTangent
import com.reverie.paint.studio.withMotionCurve
import com.reverie.paint.studio.withPressureCurve
import com.reverie.paint.studio.withTiltCurve
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import kotlin.io.encoding.Base64
import kotlin.test.*

class DesktopStampCurveRecordTest {
    private val flat = StampPreset(16f, 1f, 1f, 1f, 1f, 1f)
    private val record = DesktopTipSettings("Ink", .2f, 0f, 0f, true, flat)

    @Test fun everyChannelAtThePointLimitAndDisabledEditsFitThePortableHeader() {
        val knots = List(64) { CurvePoint(it / 63f, it % 3 / 2f) }
        var preset = flat
        for (channel in StampChannel.entries.reversed()) {
            val option = DynamicOptionConfig(channel.name, enabled = channel.ordinal % 2 == 0, points = knots)
            preset = preset.withPressureCurve(channel, option)
        }
        val settings = record.copy(preset = preset)
        val bytes = settings.encodeSettings()
        assertTrue(bytes.length < PortableStampRecord.MAX_SETTING_CHARS)
        assertTrue(bytes.startsWith(PortableStampRecord.CURVE_PREFIX))
        val result = decodeStampSettings("Ink", bytes)
        assertEquals(settings, result)
        assertEquals(bytes, result.encodeSettings())
        assertFailsWith<IOException> {
            decodeStampSettings("Ink", bytes.replaceFirst(PortableStampRecord.CURVE_PREFIX, "RPT8."))
        }
    }

    @Test fun wetChannelsAreVersionedAndShareARecordWithLocalInput() {
        val knots = List(64) { CurvePoint(it / 63f, it % 3 / 2f) }
        var preset = flat.copy(smudge = StampSmudge(), input = flat.input.copy(streamline = .37f))
        for (channel in StampChannel.entries.reversed()) {
            val option = DynamicOptionConfig(channel.name, enabled = channel.ordinal % 2 == 0, points = knots)
            preset = preset.withPressureCurve(channel, option)
        }
        assertEquals(StampChannel.entries.filter { it.appliesTo(preset) }.toSet(), preset.curves.keys)
        val settings = record.copy(preset = preset)
        val bytes = settings.encodeSettings()
        assertTrue(bytes.length < PortableStampRecord.MAX_SETTING_CHARS)
        assertTrue(bytes.startsWith(PortableStampRecord.SMUDGE_PREFIX))
        assertEquals(settings, decodeStampSettings("Ink", bytes))
        val body = Base64.decode(bytes.substringAfter('.'))
        for (position in listOf(body.lastIndex, body.lastIndex - 2, body.lastIndex - 15)) {
            val damaged = body.copyOf().apply { this[position] = 7 }
            assertFailsWith<IOException> {
                decodeStampSettings("Ink", PortableStampRecord.SMUDGE_PREFIX + Base64.encode(damaged))
            }
        }
    }

    @Test fun combinedTiltPressureAndWetCurvesRetainAllPointsAndDisabledSensors() {
        val knots = List(64) { CurvePoint(it / 63f, it % 3 / 2f) }
        var preset = flat.copy(smudge = StampSmudge(), input = flat.input.copy(streamline = .37f))
        for (channel in StampChannel.entries.reversed()) {
            preset = preset.withPressureCurve(channel, DynamicOptionConfig(channel.name, true, points = knots))
        }
        for (channel in StampAxisChannel.entries.reversed()) {
            val option = DynamicOptionConfig(
                channel.name, channel != StampAxisChannel.Opacity, channel.tiltSensors.last().id, knots,
                if (channel == StampAxisChannel.Rotation) .6f else 1f,
            )
            preset = preset.withTiltCurve(channel, option)
        }
        assertEquals(StampAxisChannel.entries.size, preset.tilt.size)
        assertTrue(preset.valid)
        val settings = record.copy(preset = preset)
        val bytes = settings.encodeSettings()
        assertTrue(bytes.startsWith(PortableStampRecord.TILT_PREFIX))
        assertTrue(bytes.length < PortableStampRecord.MAX_SETTING_CHARS)
        val decoded = decodeStampSettings("Ink", bytes)
        assertEquals(settings, decoded)
        assertEquals(bytes, decoded.encodeSettings())
        assertFails { decodeStampSettings("Ink", PortableStampRecord.SMUDGE_PREFIX + bytes.substringAfter('.')) }
        assertFailsWith<IllegalStateException> {
            DataOutputStream(ByteArrayOutputStream()).use {
                DesktopStampRecord.write(it, DesktopStampRecord.RPT11, settings)
            }
        }
    }

    @Test fun everyMotionSensorAlongsideTiltPressureAndWetCurvesSurvivesTheMaximumKnots() {
        val points = List(64) { CurvePoint(it / 63f, it % 3 / 2f) }
        var preset = flat.copy(smudge = StampSmudge(), input = flat.input.copy(streamline = .41f))
        for (channel in StampChannel.entries) {
            preset = preset.withPressureCurve(channel, DynamicOptionConfig(channel.name, true, points = points))
        }
        for (channel in StampAxisChannel.entries.reversed()) {
            val tilt = DynamicOptionConfig(channel.name, true, channel.tiltSensors.last().id, points)
            preset = preset.withTiltCurve(channel, tilt)
            for (sensor in StampMotionCurve.sensors.reversed()) {
                val option = DynamicOptionConfig(
                    channel.name, channel != StampAxisChannel.Flow, sensor.id, points,
                    if (channel == StampAxisChannel.Rotation) .4f else 1f,
                )
                val item = StampMotionCurve(channel, option)
                val curve = if (item.hasSpan) item.copy(span = StampMotionCurve.MAX_SPAN, periodic = true) else item
                preset = preset.withMotionCurve(curve)
            }
        }
        assertTrue(preset.valid)
        assertEquals(25, preset.motion.size)
        val settings = record.copy(preset = preset)
        val bytes = settings.encodeSettings()
        assertTrue(bytes.startsWith(PortableStampRecord.MOTION_PREFIX))
        assertTrue(bytes.length in PortableStampRecord.MAX_SETTING_CHARS..PortableStampRecord.settingLimit(bytes))
        val decoded = decodeStampSettings("Ink", bytes)
        assertEquals(settings, decoded)
        assertEquals(bytes, decoded.encodeSettings())
        assertFails { decodeStampSettings("Ink", PortableStampRecord.TILT_PREFIX + bytes.substringAfter('.')) }
        assertFailsWith<IllegalStateException> {
            DataOutputStream(ByteArrayOutputStream()).use {
                DesktopStampRecord.write(it, DesktopStampRecord.RPT12, settings)
            }
        }
    }

    @Test fun curveBrushHistoryAndLineOpacityRequireAVersionedAndUnambiguousRecord() {
        val path = StampCurveBrush(300, true, true, .6f, .5f, .7f)
        val tip = flat.copy(curveBrush = path).withPressureCurve(
            StampChannel.CurvesOpacity, DynamicOptionConfig(StampChannel.CurvesOpacity.name, true),
        )
        assertTrue(tip.valid)
        assertFalse(tip.copy(curveBrush = null).valid)
        assertFalse(tip.copy(hatching = StampHatching()).valid)
        assertFalse(tip.copy(sketch = StampSketch()).valid)
        assertFalse(tip.copy(smudge = StampSmudge()).valid)
        assertFalse(tip.copy(tangent = StampTangent()).valid)
        val settings = record.copy(preset = tip)
        val encoded = settings.encodeSettings()
        assertTrue(encoded.startsWith(PortableStampRecord.CURVE_BRUSH_PREFIX))
        assertEquals(settings, decodeStampSettings("Ink", encoded))
        val body = Base64.decode(encoded.substringAfter('.'))
        fun reject(bytes: ByteArray) = assertFails {
            decodeStampSettings("Ink", PortableStampRecord.CURVE_BRUSH_PREFIX + Base64.encode(bytes))
        }
        for (i in listOf(16, 14, 13)) reject(body.copyOf().also { it[it.size - i] = 2 })
        for (i in listOf(12, 8, 4)) reject(body.copyOf().also { it[it.size - i] = 0x7f })
        reject(body.copyOf(body.size - 1))
        assertFails { decodeStampSettings("Ink", PortableStampRecord.HATCH_PREFIX + encoded.substringAfter('.')) }
        assertFailsWith<IllegalStateException> {
            DataOutputStream(ByteArrayOutputStream()).use {
                DesktopStampRecord.write(it, DesktopStampRecord.RPT16, settings)
            }
        }
    }

    @Test fun hatchingRequiresItsOwnVersionAndRejectsDamagedOriginsSwitchesAndStyles() {
        val hatch = StampHatching(
            style = HatchStyle.Moire, originX = -300f, thickness = 30f, separation = 1f,
            subpixel = true, antialias = true, randomCross = true, crossScale = .8f,
        )
        val tip = flat.copy(hatching = hatch).withPressureCurve(
            StampChannel.Crosshatching, DynamicOptionConfig(StampChannel.Crosshatching.name, true),
        )
        assertFalse(tip.copy(hatching = null).valid)
        assertFalse(tip.copy(sketch = StampSketch()).valid)
        assertFalse(tip.copy(smudge = StampSmudge()).valid)
        assertFalse(tip.copy(tangent = StampTangent()).valid)
        val settings = record.copy(preset = tip)
        val encoded = settings.encodeSettings()
        assertTrue(encoded.startsWith(PortableStampRecord.HATCH_PREFIX))
        assertEquals(settings, decodeStampSettings("Ink", encoded))
        val body = Base64.decode(encoded.substringAfter('.'))
        fun reject(bytes: ByteArray) = assertFails {
            decodeStampSettings("Ink", PortableStampRecord.HATCH_PREFIX + Base64.encode(bytes))
        }
        for (i in 17..20) reject(body.copyOf().also { it[it.size - i] = 2 })
        reject(body.copyOf().also { it[it.size - 42] = 5 })
        reject(body.copyOf().also { it[it.size - 29] = 0x7f })
        reject(body.copyOf().also { it[it.size - 21] = 8 })
        reject(body.copyOf().also { it[it.size - 4] = 0x7f })
        reject(body.copyOf(body.size - 1))
        reject(body.copyOf(body.size + 1))
        assertFails { decodeStampSettings("Ink", PortableStampRecord.SKETCH_PREFIX + encoded.substringAfter('.')) }
        assertFailsWith<IllegalStateException> {
            DataOutputStream(ByteArrayOutputStream()).use {
                DesktopStampRecord.write(it, DesktopStampRecord.RPT15, settings)
            }
        }
    }

    @Test fun sketchKeepsItsPrivatePressureTablesAndRejectsDamagedOrOlderRecords() {
        val sketch = StampSketch(6, .35f, 1.8f, randomRGB = true, magnetify = false, widthScale = .6f)
        val option = DynamicOptionConfig(StampChannel.LineWidth.name, true)
        val tip = flat.copy(sketch = sketch).withPressureCurve(StampChannel.LineWidth, option)
        assertEquals(flat, flat.withPressureCurve(StampChannel.LineWidth, option))
        assertFalse(tip.copy(sketch = null).valid)
        val settings = record.copy(preset = tip)
        val encoded = settings.encodeSettings()
        assertTrue(encoded.startsWith(PortableStampRecord.SKETCH_PREFIX))
        assertEquals(settings, decodeStampSettings("Ink", encoded))
        val body = Base64.decode(encoded.substringAfter('.'))
        fun reject(bytes: ByteArray) = assertFails {
            decodeStampSettings("Ink", PortableStampRecord.SKETCH_PREFIX + Base64.encode(bytes))
        }
        for (i in 13..20) reject(body.copyOf().also { it[it.size - i] = 2 })
        reject(body.copyOf().also { it[it.size - 29] = 0 })
        reject(body.copyOf().also { it[it.size - 4] = 0x7f })
        reject(body.copyOf(body.size - 1))
        reject(body.copyOf(body.size + 1))
        assertFails { decodeStampSettings("Ink", PortableStampRecord.TANGENT_PREFIX + encoded.substringAfter('.')) }
        assertFailsWith<IllegalStateException> {
            DataOutputStream(ByteArrayOutputStream()).use {
                DesktopStampRecord.write(it, DesktopStampRecord.RPT14, settings)
            }
        }
    }

    @Test fun normalsKeepMotionAndRejectInvalidChannelsTruncationAndDowngrades() {
        val motion = StampMotionCurve(StampAxisChannel.Size, DynamicOptionConfig("Size", true, "speed"))
        val normal = StampTangent(StampTangent.Source.Mix, 1, 3, 5, .4f, .7f)
        val settings = record.copy(preset = flat.withMotionCurve(motion).copy(tangent = normal))
        val bytes = settings.encodeSettings()
        assertTrue(bytes.startsWith(PortableStampRecord.TANGENT_PREFIX))
        assertEquals(settings, decodeStampSettings("Ink", bytes))
        val body = Base64.decode(bytes.substringAfter('.'))
        fun reject(binary: ByteArray) {
            val encoded = PortableStampRecord.TANGENT_PREFIX + Base64.encode(binary)
            assertFails { decodeStampSettings("Ink", encoded) }
        }
        for (i in 9..13) reject(body.copyOf().also { it[it.size - i] = -1 })
        reject(body.copyOf(body.size - 1))
        reject(body.copyOf().also { it[it.size - 4] = 0x7f })
        assertFails { decodeStampSettings("Ink", PortableStampRecord.MOTION_PREFIX + bytes.substringAfter('.')) }
        assertFailsWith<IllegalStateException> {
            DataOutputStream(ByteArrayOutputStream()).use {
                DesktopStampRecord.write(it, DesktopStampRecord.RPT13, settings)
            }
        }
    }

    @Test fun packedMotionRejectsInvalidSensorsSpansDuplicateKeysAndMissingData() {
        val curve = StampMotionCurve(StampAxisChannel.Flow, DynamicOptionConfig("Flow", true, "fade"))
        fun reject(vararg items: StampMotionCurve) {
            val encoded = record.copy(preset = flat.copy(motion = items.toList())).encodeSettings()
            assertFailsWith<IOException> { decodeStampSettings("Ink", encoded) }
        }
        reject(curve, curve)
        reject(curve.copy(span = 0))
        reject(curve.copy(span = StampMotionCurve.MAX_SPAN + 1))
        reject(curve.copy(option = curve.option.copy(sensorId = "unknown")))
        reject(curve.copy(option = curve.option.copy(strength = Float.NaN)))
        val raw = record.copy(preset = flat.withMotionCurve(curve)).encodeSettings()
        assertFailsWith<IOException> { decodeStampSettings("Ink", raw.dropLast(4)) }
    }

    @Test fun malformedTiltSensorsAndDuplicateKeysFailClosed() {
        val prefix = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use { DesktopStampRecord.write(it, DesktopStampRecord.RPT11, record) }
        }.toByteArray()
        fun reject(key: String, sensor: String, value: Float = 1f, count: Int = 1) {
            val out = ByteArrayOutputStream()
            DataOutputStream(out).use {
                it.write(prefix)
                it.writeByte(count)
                repeat(count) { _ ->
                    it.writeUTF(key)
                    it.writeBoolean(true)
                    it.writeUTF(sensor)
                    it.writeFloat(value)
                    it.writeByte(2)
                    it.writeFloat(0f)
                    it.writeFloat(0f)
                    it.writeFloat(1f)
                    it.writeFloat(1f)
                }
            }
            val encoded = PortableStampRecord.TILT_PREFIX + Base64.encode(out.toByteArray())
            assertFails { decodeStampSettings("Ink", encoded) }
        }
        reject("Size", "xtilt", count = 0)
        reject("Size", "xtilt", count = 2)
        reject("Size", "ascension")
        reject("Size", "declination", .5f)
        reject("Ratio", "ytilt", Float.POSITIVE_INFINITY)
        reject("SmudgeRate", "xtilt")
        reject("Rotation", "pressure")
        reject("Rotation", "ascension", Float.NaN)
    }

    @Test fun duplicateKeysInvalidCoordinatesAndInconsistentPressureFloorsAreRejected() {
        // A v9 record extends the same preset body as v8.
        val payload = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use { DesktopStampRecord.write(it, DesktopStampRecord.RPT8, record) }
        }
        fun DataOutputStream.channel(name: String, first: Float = 1f, lastX: Float = 1f) {
            writeUTF(name)
            writeBoolean(true)
            writeByte(2)
            writeFloat(0f)
            writeFloat(first)
            writeFloat(lastX)
            writeFloat(.25f)
        }
        fun reject(count: Int, appendCurves: DataOutputStream.() -> Unit) {
            val bytes = ByteArrayOutputStream().apply {
                payload.writeTo(this)
                DataOutputStream(this).use {
                    it.writeByte(count)
                    it.appendCurves()
                }
            }.toByteArray()
            val encoded = PortableStampRecord.CURVE_PREFIX + Base64.encode(bytes)
            assertFailsWith<IOException> { decodeStampSettings("Ink", encoded) }
        }
        reject(0) {}
        reject(6) {}
        reject(2) { repeat(2) { channel("Size") } }
        reject(1) { channel("Unknown") }
        reject(1) { channel("SmudgeRate") }
        reject(1) { channel("Size", first = .5f) }
        reject(1) { channel("Size", first = Float.NaN) }
        reject(1) { channel("Size", lastX = 0f) }
        reject(1) { channel("Size", lastX = Float.POSITIVE_INFINITY) }
        reject(1) {
            writeUTF("Opacity")
            writeBoolean(true)
            writeByte(65)
        }
    }
}
