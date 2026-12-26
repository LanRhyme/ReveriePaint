// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.model.*

internal enum class CreatePreset(
    val width: String,
    val height: String,
    val unit: CanvasUnit = CanvasUnit.PX,
    val dpi: Int = 300,
) {
    Drawing("1600", "1100"),
    Square("2048", "2048"),
    FullHD("1920", "1080", dpi = 72),
    UHD("3840", "2160", dpi = 150),
    A4("210", "297", CanvasUnit.MM),
    Letter("8.5", "11", CanvasUnit.INCH),
}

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
        return length?.inputText(target, density) ?: text
    }
}

@Stable
internal class CreateOptions {
    var preset by mutableStateOf<CreatePreset?>(CreatePreset.Drawing)
        private set
    var unit by mutableStateOf(CreatePreset.Drawing.unit)
        private set
    private var density by mutableIntStateOf(CreatePreset.Drawing.dpi)
    var dpiText by mutableStateOf(density.toString())
        private set
    private var horizontal by mutableStateOf(CreateAxis(CreatePreset.Drawing.width, unit, density))
    private var vertical by mutableStateOf(CreateAxis(CreatePreset.Drawing.height, unit, density))
    var transparent by mutableStateOf(false)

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
        return if (dimensions.valid()) null else CreateProblem.Pixels
    }

    val area get() = dimensions?.takeIf { it.valid() }

    fun editWidth(text: String) {
        if (text == width) return
        horizontal = CreateAxis(text, unit, density)
        preset = null
    }

    fun editHeight(text: String) {
        if (text == height) return
        vertical = CreateAxis(text, unit, density)
        preset = null
    }

    fun editDpi(text: String) {
        if (text == dpiText) return
        dpiText = text
        preset = null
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
        preset = null
    }

    fun choose(next: CreatePreset) {
        preset = next
        density = next.dpi
        dpiText = density.toString()
        unit = next.unit
        horizontal = CreateAxis(next.width, unit, density)
        vertical = CreateAxis(next.height, unit, density)
    }
}
