// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.model.*
import com.reverie.paint.studio.create.CanvasCreationOptions
import com.reverie.paint.studio.create.CanvasPresetItem

internal enum class CreateProblem { Density, Dimensions, Pixels }

private fun String.wholeNumber(): Int? = takeIf { length in 1..16 && all { it in '0'..'9' } }?.toIntOrNull()

/** Retain an axis's original input across edits to the other axis, unit changes and swaps. */
private class CreateAxis(val text: String, val unit: CanvasUnit, val dpi: Int) {
    val length = parse()?.let { CanvasLength(it, unit, dpi) }

    private fun parse(): Double? {
        if (unit == CanvasUnit.PX) return text.wholeNumber()?.toDouble()
        if (text.length !in 1..32 || text.any { it !in "0123456789.," }) return null
        return text.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    fun display(target: CanvasUnit, density: Int): String {
        if (unit == target && (unit != CanvasUnit.PX || dpi == density)) return text
        val original = length ?: return text
        // Match CreatePage's compact print labels without feeding a rounded value back into the raster.
        if (unit == CanvasUnit.PX && target != CanvasUnit.PX) {
            return formatUnitValue(pxToUnit(original.value, target, dpi), target)
        }
        return original.inputText(target, density)
    }
}

@Stable
internal class CreateOptions(private val maxLayers: (Int, Int) -> Int) {
    var unit by mutableStateOf(CanvasUnit.PX)
        private set
    private var density by mutableIntStateOf(300)
    var dpiText by mutableStateOf(density.toString())
        private set
    private var horizontal by mutableStateOf(CreateAxis("1600", unit, density))
    private var vertical by mutableStateOf(CreateAxis("1100", unit, density))
    var flags by mutableStateOf(CanvasCreationOptions())

    val dpi get() = dpiText.wholeNumber()?.takeIf { it in MIN_CANVAS_DPI..MAX_CANVAS_DPI }
    val width get() = horizontal.display(unit, density)
    val height get() = vertical.display(unit, density)

    /** The editor can show an over-budget preview without ever allocating an image of that size. */
    val dimensions: CanvasArea? get() {
        val d = dpi ?: return null
        val w = horizontal.length?.pixelsAt(d) ?: return null
        val h = vertical.length?.pixelsAt(d) ?: return null
        if (w !in MIN_CANVAS_SIZE..MAX_CANVAS_SIZE || h !in MIN_CANVAS_SIZE..MAX_CANVAS_SIZE) return null
        return CanvasArea(0, 0, w, h)
    }

    val problem: CreateProblem? get() {
        if (dpi == null) return CreateProblem.Density
        val dimensions = dimensions ?: return CreateProblem.Dimensions
        return if (fits(dimensions)) null else CreateProblem.Pixels
    }

    private fun fits(area: CanvasArea) = area.valid() && maxLayers(area.width, area.height) > 0

    val area get() = dimensions?.takeIf(::fits)

    fun editWidth(text: String) {
        if (text == width) return
        horizontal = CreateAxis(text, unit, density)
    }

    fun editHeight(text: String) {
        if (text == height) return
        vertical = CreateAxis(text, unit, density)
    }

    fun editDpi(text: String) {
        if (text == dpiText) return
        dpiText = text
        val next = dpi ?: return
        if (density == next) return
        if (unit == CanvasUnit.PX) {
            // Pixel input fixes the raster. In a physical unit the original measurement stays fixed instead.
            horizontal = CreateAxis(width, unit, next)
            vertical = CreateAxis(height, unit, next)
        }
        density = next
    }

    fun selectUnit(next: CanvasUnit) {
        // Never discard a partial entry, a malformed number or invalid DPI during conversion.
        if (dpi == null || horizontal.length == null || vertical.length == null) return
        unit = next
    }

    fun swap() {
        val old = horizontal
        horizontal = vertical
        vertical = old
    }

    fun choose(next: CanvasPresetItem) {
        // Presets supply pixels and a print density. The user's current display unit stays selected.
        density = next.defaultPpi
        dpiText = density.toString()
        horizontal = CreateAxis(next.width.toString(), CanvasUnit.PX, density)
        vertical = CreateAxis(next.height.toString(), CanvasUnit.PX, density)
    }

    fun choose(width: String, height: String, unit: CanvasUnit, dpi: Int) {
        density = dpi
        dpiText = density.toString()
        this.unit = unit
        horizontal = CreateAxis(width, unit, density)
        vertical = CreateAxis(height, unit, density)
    }
}
