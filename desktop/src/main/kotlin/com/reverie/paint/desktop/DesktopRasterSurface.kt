// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.desktop.files.readImageTip
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StudioState
import java.awt.image.BufferedImage
import java.util.Properties
import kotlin.math.abs
import kotlin.math.roundToInt

/** Capture on the event thread. A Krita brush already carries its own surface in the preset. */
internal fun StudioState.strokeSurface(): RasterSurface? =
    rasterSurface.takeIf { !kritaAvailable && activePreset == null && (it.texture || it.masking) }

/** Only the engine worker touches the cache. Both paint targets share a single pair of decoded assets. */
internal class DesktopRasterSurface(private val assets: DesktopBrushAssets?) {
    private var applied: RasterSurface? = null
    private var key = 0L
    private var texture: Texture? = null
    private var tip: ImportedTip? = null
    private var generated: AutomaticMask? = null

    // Keep the native surface key valid. Only changed settings need to decode the source again.
    fun releaseDecodedAssets() {
        texture = null
        tip = null
        generated = null
    }

    fun prepare(surface: RasterSurface?): Long {
        if (surface == null || (!surface.texture && !surface.masking)) return 0
        if (surface == applied) return key
        val tile = if (surface.texture) {
            texture?.takeIf { it.name == surface.pattern }
                ?: Texture(surface.pattern, checkNotNull(assets).patterns.image(surface.pattern)).also { texture = it }
        } else null
        val stamp = when {
            !surface.masking -> null
            surface.maskTip.isBlank() -> {
                val cached = generated?.takeIf { it.shape == surface.shape && it.fade == surface.fade }
                (cached ?: AutomaticMask(surface.shape, surface.fade).also { generated = it }).stamp
            }
            else -> tip?.takeIf { it.name == surface.maskTip } ?: run {
                readImageTip(checkNotNull(assets).tips.image(surface.maskTip), surface.maskTip).also { tip = it }
            }
        }
        val next = Core.configureRasterSurface(
            tile?.width ?: 0, tile?.height ?: 0, tile?.opacity(surface), surface.scale,
            stamp?.width ?: 0, stamp?.height ?: 0, stamp?.mask,
            surface.ratio, surface.spacing, surface.angle, surface.blendCode,
            surface.flipX, surface.flipY, surface.scatter, surface.scatterBothAxes, surface.textureMinimum,
        )
        check(next != 0L)
        applied = surface
        key = next
        return key
    }

    private class Texture(val name: String, image: BufferedImage) {
        val width = image.width
        val height = image.height
        private val luma = ByteArray(width * height)
        private val alpha = ByteArray(width * height)
        private val transfer = ByteArray(width * height)

        init {
            val row = IntArray(width)
            for (y in 0 until height) {
                image.getRGB(0, y, width, 1, row, 0, width)
                for (x in row.indices) {
                    val c = row[x]
                    val at = y * width + x
                    // Qt qGray weights, independent of the source image color model.
                    luma[at] = ((11 * (c shr 16 and 255) + 16 * (c shr 8 and 255) + 5 * (c and 255)) / 32).toByte()
                    alpha[at] = (c ushr 24).toByte()
                }
            }
        }

        fun opacity(surface: RasterSurface): ByteArray {
            val lut = FloatArray(256) { i ->
                val value = ((i / 255f - .5f) * surface.contrast + .5f + surface.brightness).coerceIn(0f, 1f)
                surface.strength * if (surface.invert) value else 1f - value
            }
            for (i in luma.indices) {
                val reduction = lut[luma[i].toInt() and 255] * (alpha[i].toInt() and 255)
                transfer[i] = (255f - reduction).roundToInt().toByte()
            }
            return transfer
        }
    }

    // Same 256 px sampling grid as AutoTip in DesktopKrita.cpp. Keep the generated
    // coverage separate from the decoded file tip, whose alpha must never be softened.
    private class AutomaticMask(val shape: Int, val fade: Float) {
        val stamp: ImportedTip

        init {
            require(shape in 0..1 && fade in 0f..1f)
            val side = 256
            val radius = side / 2.0
            val core = if (fade == 0f) 1.0 else radius * fade
            val mask = ByteArray(side * side) { i ->
                val x = abs(i % side + .5 - radius)
                val y = abs(i / side + .5 - radius)
                // Measure the outer boundary and the antialiased inner edge. The
                // circle uses squared radii, the square uses the longer coordinate.
                val outer: Double
                val inner: Double
                if (shape == 0) {
                    outer = (x * x + y * y) / (radius * radius)
                    inner = ((x + 1) * (x + 1) + (y + 1) * (y + 1)) / (core * core)
                } else {
                    val extent = maxOf(x, y)
                    outer = extent / radius
                    inner = (extent + 1) / core
                }
                val coverage = when {
                    outer >= 1 -> 0
                    inner <= 1 -> 255
                    else -> 255 - (255 * outer * (inner - 1) / (inner - outer)).toInt()
                }
                coverage.toByte()
            }
            stamp = ImportedTip("", side, side, mask)
        }
    }
}

internal fun Properties.readRasterSurface(): RasterSurface {
    fun read(key: String) = getProperty("surface_$key")
    fun number(key: String, range: ClosedFloatingPointRange<Float>, fallback: Float) =
        read(key)?.toFloatOrNull()?.takeIf { it in range } ?: fallback
    val defaults = RasterSurface()
    val value = RasterSurface(
        texture = read("texture").toBoolean(), pattern = read("pattern").orEmpty(),
        textureMinimum = number("texture_minimum", 0f..1f, defaults.textureMinimum),
        scale = number("scale", .2f..4f, defaults.scale), strength = number("strength", 0f..1f, defaults.strength),
        invert = read("invert").toBoolean(), brightness = number("brightness", -1f..1f, defaults.brightness),
        contrast = number("contrast", 0f..2f, defaults.contrast),
        masking = read("masking").toBoolean(), maskTip = read("mask_tip").orEmpty(),
        shape = if (read("shape") == "1") 1 else 0, ratio = number("ratio", .1f..3f, defaults.ratio),
        spacing = number("spacing", .02f..1.5f, defaults.spacing), angle = number("angle", 0f..360f, defaults.angle),
        blend = read("blend") ?: defaults.blend,
        flipX = read("flip_x").toBoolean(), flipY = read("flip_y").toBoolean(),
        fade = number("fade", 0f..1f, defaults.fade),
        scatter = number("scatter", 0f..1f, defaults.scatter),
        scatterBothAxes = read("scatter_both_axes")?.toBooleanStrictOrNull() ?: defaults.scatterBothAxes,
    )
    return if (value.blendCode == 0) value.copy(blend = defaults.blend) else value
}

internal fun Properties.storeRasterSurface(value: RasterSurface) {
    fun put(key: String, data: Any) { setProperty("surface_$key", data.toString()) }
    put("texture", value.texture)
    put("texture_minimum", value.textureMinimum)
    put("pattern", value.pattern)
    put("scale", value.scale)
    put("strength", value.strength)
    put("invert", value.invert)
    put("brightness", value.brightness)
    put("contrast", value.contrast)
    put("masking", value.masking)
    put("mask_tip", value.maskTip)
    put("shape", value.shape)
    put("ratio", value.ratio)
    put("spacing", value.spacing)
    put("angle", value.angle)
    put("blend", value.blend)
    put("flip_x", value.flipX)
    put("flip_y", value.flipY)
    put("fade", value.fade)
    put("scatter", value.scatter)
    put("scatter_both_axes", value.scatterBothAxes)
}
