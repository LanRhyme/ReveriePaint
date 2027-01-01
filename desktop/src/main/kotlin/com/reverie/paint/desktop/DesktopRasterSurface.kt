// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.readImageTip
import com.reverie.paint.model.brushTextureModes
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.StudioTool
import java.awt.image.BufferedImage
import java.io.IOException
import java.util.Properties
import kotlin.math.abs
import kotlin.math.roundToInt

/** Capture on the event thread. A Krita brush already carries its own surface in the preset. */
internal fun StudioState.strokeSurface(input: StudioTool = tool): RasterSurface? {
    val surface = when (input) {
        StudioTool.Eraser -> eraser.surface.takeIf { eraser.preset == null }
        StudioTool.Brush -> brushRasterSurface.takeIf { !kritaAvailable && presetFor(input) == null }
        else -> null
    }
    return surface?.takeIf { it.texture || it.masking }
}

/** The engine worker shares the latest decoded texture and tip pair across all three paint targets. */
internal class DesktopRasterSurface(private val assets: DesktopBrushAssets?) {
    private val plain = RasterSurface()
    private var applied: RasterSurface? = null
    private var appliedPipe: String? = null
    private var key = 0L
    private var appliedBackground = -1
    private var texture: Texture? = null
    private var tip: Mask? = null
    private var primary: Mask? = null
    private var generated: AutomaticMask? = null

    // Keep the native surface key valid. Only changed settings need to decode the source again.
    fun releaseDecodedAssets() {
        texture = null
        tip = null
        primary = null
        generated = null
    }

    fun prepare(source: RasterSurface?, secondary: Int = -1, pipe: String? = null): Long {
        val surface = source ?: plain
        if (pipe == null && !surface.texture && !surface.masking) return 0
        val background = if (surface.texture && surface.textureMode == 3) secondary else -1
        if (surface == applied && background == appliedBackground && pipe == appliedPipe) return key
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
                loadMask(surface.maskTip).also { tip = it }
            }
        }
        val sequence = pipe?.let { name ->
            primary?.takeIf { it.name == name } ?: (stamp?.takeIf { it.name == name } ?: loadMask(name))
                .also { primary = it }
        }
        val next = Core.configureRasterSurface(
            tile?.width ?: 0, tile?.height ?: 0, tile?.samples(surface), surface.scale,
            stamp?.width ?: 0, stamp?.height ?: 0, stamp?.mask,
            surface.ratio, surface.spacing, surface.angle, surface.blendCode,
            surface.flipX, surface.flipY, surface.scatter, surface.scatterBothAxes, surface.textureMinimum,
            surface.textureMode, surface.textureSoft, surface.strength,
            if (surface.textureMode in 2..3) tile?.alpha else null, background,
            maskFrames = stamp?.frames ?: 1, maskMode = stamp?.mode ?: 0,
            primaryWidth = sequence?.width ?: 0, primaryHeight = sequence?.height ?: 0,
            primary = sequence?.mask, primaryFrames = sequence?.frames ?: 1, primaryMode = sequence?.mode ?: 0,
        )
        if (next == 0L) throw IOException("Brush materials could not be prepared")
        applied = surface
        appliedPipe = pipe
        appliedBackground = background
        key = next
        return key
    }

    private class Mask(
        val name: String, val width: Int, val height: Int, val mask: ByteArray,
        val frames: Int = 1, val mode: Int = 0,
    )

    private fun loadMask(name: String): Mask {
        val tips = checkNotNull(assets).tips
        if (name.endsWith(".gih")) {
            val pipe = tips.pipe(name)
            return Mask(name, pipe.width, pipe.height, pipe.mask, pipe.frames, pipe.mode)
        }
        val image = readImageTip(tips.image(name), name)
        return Mask(name, image.width, image.height, image.mask)
    }

    private class Texture(val name: String, image: BufferedImage) {
        val width = image.width
        val height = image.height
        private val luma = ByteArray(width * height)
        val alpha = ByteArray(width * height)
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

        fun samples(surface: RasterSurface): ByteArray {
            // Color modes use the original transparency separately. Alpha-only
            // modes flatten over white before adjusting brightness and contrast.
            val colors = surface.textureMode in 2..3
            val lut = ByteArray(256) { i ->
                val value = ((i / 255f - surface.brightness - .5f) * surface.contrast + .5f).coerceIn(0f, 1f)
                val gray = (255 * value).roundToInt()
                (if (surface.invert) 255 - gray else gray).toByte()
            }
            for (i in luma.indices) {
                val gray = luma[i].toInt() and 255
                val a = alpha[i].toInt() and 255
                val index = if (colors) gray else 255 - ((255 - gray) * a + 127) / 255
                transfer[i] = lut[index]
            }
            return transfer
        }
    }

    // Same 256 px sampling grid as AutoTip in DesktopKrita.cpp. Keep the generated
    // coverage separate from the decoded file tip, whose alpha must never be softened.
    private class AutomaticMask(val shape: Int, val fade: Float) {
        val stamp: Mask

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
            stamp = Mask("", side, side, mask)
        }
    }
}

internal const val ERASER_SURFACE_PREFIX = "eraser_surface_"

internal fun Properties.readRasterSurface(prefix: String = "surface_"): RasterSurface {
    fun read(key: String) = getProperty("$prefix$key")
    fun number(key: String, range: ClosedFloatingPointRange<Float>, fallback: Float) =
        read(key)?.toFloatOrNull()?.takeIf { it in range } ?: fallback
    val defaults = RasterSurface()
    val value = RasterSurface(
        texture = read("texture").toBoolean(), pattern = read("pattern").orEmpty(),
        textureMinimum = number("texture_minimum", 0f..1f, defaults.textureMinimum),
        textureMode = brushTextureModes.indexOf(read("texture_mode").orEmpty()).coerceAtLeast(0),
        // Old portable brushes used soft multiply for all patterns.
        textureSoft = read("texture_soft")?.toBooleanStrictOrNull()
            ?: (read("texture_mode") == null && read("texture").toBoolean()),
        scale = number("scale", .2f..4f, defaults.scale), strength = number("strength", 0f..1f, defaults.strength),
        invert = read("invert").toBoolean(), brightness = number("brightness", -1f..1f, defaults.brightness),
        contrast = number("contrast", 0f..2f, defaults.contrast),
        masking = read("masking").toBoolean(), maskTip = read("mask_tip").orEmpty(),
        shape = if (read("shape") == "1") 1 else 0, ratio = number("ratio", .1f..3f, defaults.ratio),
        spacing = number("spacing", .02f..1.5f, defaults.spacing), angle = number("angle", 0f..360f, defaults.angle),
        blend = RasterSurface.maskBlendOrDefault(read("blend").orEmpty()),
        flipX = read("flip_x").toBoolean(), flipY = read("flip_y").toBoolean(),
        fade = number("fade", 0f..1f, defaults.fade),
        scatter = number("scatter", 0f..1f, defaults.scatter),
        scatterBothAxes = read("scatter_both_axes")?.toBooleanStrictOrNull() ?: defaults.scatterBothAxes,
    )
    return value
}

internal fun Properties.storeRasterSurface(value: RasterSurface, prefix: String = "surface_") {
    fun put(key: String, data: Any) { setProperty("$prefix$key", data.toString()) }
    put("texture", value.texture)
    put("texture_minimum", value.textureMinimum)
    put("texture_mode", brushTextureModes[value.textureMode])
    put("texture_soft", value.textureSoft)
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
