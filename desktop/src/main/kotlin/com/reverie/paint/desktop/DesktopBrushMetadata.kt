// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.BrushCopyInput
import com.reverie.paint.model.BrushCredits
import com.reverie.paint.model.ReverieBrushManifest
import com.reverie.paint.model.BrushInputProfile
import com.reverie.paint.model.BrushSliderSlots
import com.reverie.paint.studio.PortableBrush
import org.json.JSONObject

internal fun BrushCredits.toBrushJson() = JSONObject()
    .put("author", author).put("version", version).put("description", description).put("isAuthorLocked", locked)

internal fun readBrushCredits(data: JSONObject): BrushCredits {
    val author = data.getString("author")
    val version = data.getString("version")
    val description = data.getString("description")
    require(author.length <= BrushCredits.AUTHOR_LIMIT && version.length <= BrushCredits.VERSION_LIMIT)
    require(description.length <= BrushCredits.DESCRIPTION_LIMIT)
    return BrushCredits(author, version, description, data.getBoolean("isAuthorLocked"))
}

internal fun BrushCopyInput.toBrushJson(): JSONObject = JSONObject().apply {
    put("controls", JSONObject().put("streamline", streamline).put("taper", taper)
        .put("minSizeLimit", minSizeLimit).put("maxSizeLimit", maxSizeLimit)
        .put("pressureEnabled", pressureEnabled).put("pressureCurve", pressureCurve))
    if (smoothing != null || useLocalSlots || slots.isNotEmpty()) {
        put("input", JSONObject(BrushInputProfile(smoothing, useLocalSlots, slots).encode()))
    }
}

internal fun readBrushInput(data: JSONObject): BrushCopyInput {
    val controls = ReverieBrushManifest.baseline(data)
    val profile = if (data.has("input")) {
        val input = data.getJSONObject("input").toString()
        require(input.length <= 8192)
        BrushInputProfile.decode(input)
    } else BrushInputProfile()
    return BrushCopyInput(
        controls.getDouble("streamline").toFloat(), controls.getDouble("taper").toFloat(), profile.smoothing,
        controls.getDouble("minSizeLimit"), controls.getDouble("maxSizeLimit"),
        controls.getBoolean("pressureEnabled"), controls.getInt("pressureCurve"),
        profile.useLocalSlots, profile.banks,
    )
}

/** Send the effective controls to Android while preserving the untouched baseline for a desktop round-trip. */
internal fun PortableBrush.effectiveInput(
    original: BrushCopyInput = copy.input ?: BrushCopyInput(0f, 0f, null),
): BrushCopyInput {
    val base = slotOverride?.let { original.copy(useLocalSlots = it.local, slots = it.banks) } ?: original
    val preset = (settings ?: importedDefaults)?.preset ?: return base
    return base.copy(
        streamline = preset.streamline, taper = preset.taper, smoothing = preset.smoothing,
        pressureEnabled = preset.pressure?.enabled ?: base.pressureEnabled,
        pressureCurve = preset.pressure?.curve ?: base.pressureCurve,
    )
}

internal fun BrushCopyInput.slotOverride(base: BrushCopyInput?): BrushSliderSlots? =
    sliderSlots.takeUnless { it == (base?.sliderSlots ?: BrushSliderSlots()) }
