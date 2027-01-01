// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.document.kpp.KppSensors
import com.reverie.paint.document.kpp.KppXml
import com.reverie.paint.studio.StampChannel

/** Missing engine fields inherit Krita defaults. Do not turn corrupted values into defaults. */
internal class KppControls(private val xml: String, private val group: String) {
    fun flag(key: String, default: Boolean = false) = when (KppXml.get(xml, "$group/$key")?.trim()?.lowercase()) {
        null -> default
        "true", "1" -> true
        "false", "0" -> false
        else -> fail(FileError.DAMAGED)
    }

    fun number(key: String, default: Double): Double {
        val raw = KppXml.get(xml, "$group/$key") ?: return default
        return raw.trim().toDoubleOrNull()?.takeIf { it.isFinite() } ?: fail(FileError.DAMAGED)
    }

    fun strength(channel: StampChannel, off: Float = 1f): Float {
        if (!KppSensors.isChecked(xml, channel.kppKey)) return off
        val raw = KppXml.get(xml, "${channel.kppKey}Value") ?: return 1f
        return raw.trim().toDoubleOrNull()?.takeIf { it in 0.0..1.0 }?.toFloat() ?: fail(FileError.DAMAGED)
    }
}
