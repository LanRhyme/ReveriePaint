// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.studio.resources.*
import kotlin.math.roundToInt

fun StudioState.chooseStamp(id: String?) {
    if (presets.raster.current != null) rememberPresetEdits()
    if (!stamps.select(id)) return
    leavePreset()
    tool = StudioTool.Brush
    stamps.current?.preset?.let {
        restoreBrushDiameter(it.diameter)
        brushOpacity = it.opacity
        portableBrushFlow = it.flow
    }
}

/** Match Android's full library order. The host publishes a preset only after the engine loads it. */
internal fun StudioState.stepBrushPreset(delta: Int) {
    if (busy || keyboard.contact) return
    fun next(index: Int, count: Int) = if (index < 0) 0 else (index + delta + count) % count
    if (presets.names.isNotEmpty() && !presets.raster.available) {
        val entries = presets.catalog.entries(presets.names)
        presets.select(entries[next(entries.indexOf(activePreset?.filename), entries.size)])
        return
    }

    // Keep the quick tips and imported stamps in the cycle alongside bundled raster presets.
    val tips = brushTips
    val stamp = stamps.current
    val entries = if (presets.raster.available) presets.catalog.entries(presets.names) else emptyList()
    val start = tips.size + stamps.items.size
    val index = when {
        stamp == null -> tips.indexOf(tip)
        presets.raster.current != null -> start + entries.indexOf(stamp.id)
        else -> tips.size + stamps.items.indexOf(stamp)
    }
    val target = next(index, start + entries.size)
    if (target < tips.size) {
        chooseQuickBrush(tips[target])
        actions.show(tip.title, Res.drawable.ic_brush)
    } else if (target >= start) {
        presets.select(entries[target - start])
    } else {
        val item = stamps.items[target - tips.size]
        chooseStamp(item.id)
        actions.brushSelected(item.name)
    }
}

/** A zero step resets the angle. The workbench stores signed angles except on raster mask tips. */
internal fun StudioState.rotateBrushTip(step: Float) {
    fun angle(current: Float, signed: Boolean = true): Float {
        val degrees = if (step == 0f) 0f else (current + step + 360f) % 360f
        actions.show(Res.string.brush_angle_notice, Res.drawable.ic_brush, (degrees.roundToInt() % 360).toString())
        return if (signed && degrees > 180f) degrees - 360f else degrees
    }

    val preset = activePreset
    val brush = brushEditorTool == StudioTool.Brush
    val stamp = stamps.current
    when {
        preset != null -> activePreset = preset.copy(angle = angle(preset.angle))
        brush && stamp != null -> stamps.setAngle(angle(stamp.angle))
        brush && kritaAvailable && tip == BrushTip.Krita -> autoTip = autoTip.copy(angle = angle(autoTip.angle))
        canEditRasterSurface && activeRasterSurface.masking -> {
            val surface = activeRasterSurface
            activeRasterSurface = surface.copy(angle = angle(surface.angle, signed = false))
        }
        else -> actions.show(Res.string.shortcut_unavailable, Res.drawable.ic_brush)
    }
}
