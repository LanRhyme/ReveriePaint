// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_SIZE
import com.reverie.paint.studio.CanvasArea
import com.reverie.paint.studio.create.CanvasPresetItem
import java.util.Properties

internal const val MAX_CANVAS_PRESETS = 64

internal fun Properties.loadCanvasPresets() = (0 until MAX_CANVAS_PRESETS).mapNotNull { index ->
    val key = "canvas_preset_${index}_"
    fun value(field: String) = getProperty(key + field)
    val name = value("name")?.takeIf { it.isNotBlank() && it.length <= 80 } ?: return@mapNotNull null
    val width = value("width")?.toIntOrNull() ?: return@mapNotNull null
    val height = value("height")?.toIntOrNull() ?: return@mapNotNull null
    val dpi = value("dpi")?.toIntOrNull() ?: return@mapNotNull null
    if (dpi !in MIN_CANVAS_DPI..MAX_CANVAS_DPI || width < MIN_CANVAS_SIZE || height < MIN_CANVAS_SIZE ||
        !CanvasArea(0, 0, width, height).valid()
    ) return@mapNotNull null
    CanvasPresetItem(name = name, width = width, height = height, defaultPpi = dpi, isCustom = true)
}

internal fun Properties.storeCanvasPresets(presets: List<CanvasPresetItem>) {
    presets.take(MAX_CANVAS_PRESETS).forEachIndexed { index, item ->
        val key = "canvas_preset_${index}_"
        setProperty(key + "name", item.name)
        setProperty(key + "width", item.width.toString())
        setProperty(key + "height", item.height.toString())
        setProperty(key + "dpi", item.defaultPpi.toString())
    }
}
