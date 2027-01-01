// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.document.LayerBlend
import com.reverie.paint.studio.StampColor
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampVariation

internal fun StampPreset.stampPacket(secondary: Int = -1, erase: Boolean = eraser) =
    variation.stampVariationPacket(secondary, if (erase) LayerBlend.Erase else composite)

/** A single packet per stroke. Keep the order synchronized with readStampVariation in the desktop bridge. */
internal fun StampVariation.stampVariationPacket(
    secondary: Int = -1, composite: LayerBlend = LayerBlend.Normal,
): FloatArray? {
    fun flag(value: Boolean) = if (value) 1f else 0f
    val length = when {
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
    if (packet.size == 18) packet[17] = composite.ordinal.toFloat()
    return packet
}
