// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_SIZE
import com.reverie.paint.studio.CanvasArea
import com.reverie.paint.studio.create.CanvasPresetItem
import java.util.Properties
import java.util.UUID

internal const val MAX_CANVAS_PRESETS = 64

/** Desktop preferences and portable Android presets use the same validation and preserve stable IDs. */
internal fun customCanvasPreset(
    id: String?, name: String, width: Int, height: Int, dpi: Int, description: String,
): CanvasPresetItem? {
    if (name.isBlank() || name.length > 80 || dpi !in MIN_CANVAS_DPI..MAX_CANVAS_DPI ||
        width < MIN_CANVAS_SIZE || height < MIN_CANVAS_SIZE || !CanvasArea(0, 0, width, height).valid()
    ) return null
    val key = id?.takeIf { it.isNotBlank() && it.length <= 96 && !it.startsWith("sys_") && it.none(Char::isISOControl) }
    return CanvasPresetItem(
        id = key ?: UUID.randomUUID().toString(), name = name, width = width, height = height,
        defaultPpi = dpi, description = description.take(1024).dropLastWhile { it.isHighSurrogate() }, isCustom = true,
    )
}

internal fun Properties.loadCanvasPresets() = (0 until MAX_CANVAS_PRESETS).mapNotNull { index ->
    val key = "canvas_preset_${index}_"
    fun value(field: String) = getProperty(key + field)
    customCanvasPreset(
        value("id"), value("name") ?: return@mapNotNull null,
        value("width")?.toIntOrNull() ?: return@mapNotNull null,
        value("height")?.toIntOrNull() ?: return@mapNotNull null,
        value("dpi")?.toIntOrNull() ?: return@mapNotNull null, value("description").orEmpty(),
    )
}.distinctBy { it.id }

internal fun Properties.storeCanvasPresets(presets: List<CanvasPresetItem>) {
    presets.take(MAX_CANVAS_PRESETS).forEachIndexed { index, item ->
        val key = "canvas_preset_${index}_"
        setProperty(key + "id", item.id)
        setProperty(key + "description", item.description)
        setProperty(key + "name", item.name)
        setProperty(key + "width", item.width.toString())
        setProperty(key + "height", item.height.toString())
        setProperty(key + "dpi", item.defaultPpi.toString())
    }
}
