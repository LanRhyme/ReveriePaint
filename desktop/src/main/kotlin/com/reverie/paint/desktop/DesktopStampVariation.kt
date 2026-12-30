// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.studio.StampVariation

/** A single packet per stroke. Keep the order synchronized with readStampVariation in the desktop bridge. */
internal fun StampVariation.stampVariationPacket(): FloatArray? {
    if (this == StampVariation.None) return null
    fun flag(value: Boolean) = if (value) 1f else 0f
    return floatArrayOf(
        roundnessMinimum, sizeJitter, angleJitter, roundnessJitter, opacityJitter, flowJitter,
        scatterCount.toFloat(), flag(scatterPressure), flag(followDirection), flag(flipXJitter), flag(flipYJitter),
    )
}
