// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.desktop.files.valid
import com.reverie.paint.document.kpp.KppXml
import com.reverie.paint.studio.StampTangent

/** Older presets can omit sensitivity and mix. Explicit malformed values must never select another axis. */
internal fun readKppTangent(xml: String): StampTangent {
    fun number(key: String, default: Double): Double {
        val text = KppXml.get(xml, "Tangent/$key") ?: return default
        return text.trim().toDoubleOrNull()?.takeIf { it.isFinite() } ?: fail(FileError.DAMAGED)
    }

    fun index(key: String, default: Int): Int {
        val value = number(key, default.toDouble())
        valid(value in 0.0..5.0 && value % 1.0 == 0.0)
        return value.toInt()
    }

    fun percent(key: String, default: Double): Float {
        val value = number(key, default)
        valid(value in 0.0..100.0)
        return (value / 100.0).toFloat()
    }

    val wire = index("directionType", 0)
    return StampTangent(
        source = StampTangent.Source.entries.firstOrNull { it.wire == wire } ?: fail(FileError.DAMAGED),
        red = index("swizzleRed", 0), green = index("swizzleGreen", 2), blue = index("swizzleBlue", 4),
        sensitivity = percent("elevationSensitivity", 100.0), mix = percent("mixValue", 50.0),
    )
}

internal fun StampTangent.writeKpp(set: (String, Any) -> Unit) {
    set("Tangent/directionType", source.wire)
    set("Tangent/swizzleRed", red)
    set("Tangent/swizzleGreen", green)
    set("Tangent/swizzleBlue", blue)
    set("Tangent/elevationSensitivity", sensitivity * 100.0)
    set("Tangent/mixValue", mix * 100.0)
}
