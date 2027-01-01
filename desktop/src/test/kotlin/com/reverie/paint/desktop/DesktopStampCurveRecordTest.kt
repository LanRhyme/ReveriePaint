// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.model.PortableStampRecord
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampSmudge
import com.reverie.paint.studio.withPressureCurve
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
        assertEquals(StampChannel.entries.size, preset.curves.size)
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
