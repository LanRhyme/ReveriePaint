// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.document.LayerBlend
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampColor
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampVariation

private const val CURVE_STEPS = 1024
private const val CURVE_HEADER = 19

internal fun StampPreset.stampPacket(secondary: Int = -1, erase: Boolean = eraser) =
    variation.stampVariationPacket(secondary, if (erase) LayerBlend.Erase else composite, curves)

/** A single packet per stroke. Keep the order synchronized with readStampVariation in the desktop bridge. */
internal fun StampVariation.stampVariationPacket(
    secondary: Int = -1, composite: LayerBlend = LayerBlend.Normal,
    curves: Map<StampChannel, DynamicOptionConfig> = emptyMap(),
): FloatArray? {
    fun flag(value: Boolean) = if (value) 1f else 0f
    val active = curves.count { it.value.enabled }
    val length = when {
        active > 0 -> CURVE_HEADER + active * (CURVE_STEPS + 1)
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
    if (active > 0) {
        // Sample the editor spline once at stroke start. Native dabs interpolate adjacent levels.
        var mask = 0
        var offset = CURVE_HEADER
        for (channel in StampChannel.entries) {
            val curve = curves[channel] ?: continue
            if (!curve.enabled) continue
            mask = mask or channel.bit
            for (level in 0..CURVE_STEPS) packet[offset++] = curve.evaluate(level.toFloat() / CURVE_STEPS)
        }
        packet[18] = mask.toFloat()
    }
    return packet
}
