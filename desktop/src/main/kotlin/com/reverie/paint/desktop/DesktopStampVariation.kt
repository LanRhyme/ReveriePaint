// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.document.LayerBlend
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampColor
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampSmudge
import com.reverie.paint.studio.StampVariation

private const val CURVE_STEPS = 1024
private const val CURVE_HEADER = 19
private const val SMUDGE_HEADER = CURVE_HEADER + 7
private const val SMUDGE_FLAG = 256

internal fun StampPreset.stampPacket(secondary: Int = -1, erase: Boolean = eraser) =
    variation.stampVariationPacket(secondary, if (erase) LayerBlend.Erase else composite, curves, smudge)

/** A single packet per stroke. Keep the order synchronized with readStampVariation in the desktop bridge. */
internal fun StampVariation.stampVariationPacket(
    secondary: Int = -1, composite: LayerBlend = LayerBlend.Normal,
    curves: Map<StampChannel, DynamicOptionConfig> = emptyMap(),
    smudge: StampSmudge? = null,
): FloatArray? {
    fun flag(value: Boolean) = if (value) 1f else 0f
    val wet = smudge?.takeUnless { composite == LayerBlend.Erase }
    val header = if (wet != null) SMUDGE_HEADER else CURVE_HEADER
    val active = curves.count { it.value.enabled && (wet != null || !it.key.smudgeOnly) }
    val length = when {
        wet != null || active > 0 -> header + active * (CURVE_STEPS + 1)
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
    }
    if (wet != null || active > 0) {
        // Sample the editor spline once at stroke start. Native dabs interpolate adjacent levels.
        var mask = if (wet != null) SMUDGE_FLAG else 0
        var offset = header
        for (channel in StampChannel.entries) {
            val curve = curves[channel] ?: continue
            if (!curve.enabled || channel.smudgeOnly && wet == null) continue
            mask = mask or channel.bit
            for (level in 0..CURVE_STEPS) packet[offset++] = curve.evaluate(level.toFloat() / CURVE_STEPS)
        }
        packet[18] = mask.toFloat()
    }
    return packet
}
