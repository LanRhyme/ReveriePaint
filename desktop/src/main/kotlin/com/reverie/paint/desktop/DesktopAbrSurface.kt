// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.resizeMask
import com.reverie.paint.document.AbrBlendMapping
import com.reverie.paint.document.AbrPatternReader
import com.reverie.paint.document.AbrPresetInfo
import com.reverie.paint.document.surfaceSettings
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import com.reverie.paint.model.brushTextureModes
import com.reverie.paint.studio.PresetDynamics
import com.reverie.paint.studio.PresetField
import com.reverie.paint.studio.RasterSurface
import java.awt.image.BufferedImage
import kotlin.math.roundToInt

internal data class AbrPattern(val filename: String, val reduction: Double)

/** Keep original gray values. Java's grayscale color space would turn a mid-gray sample into 188. */
internal fun AbrPatternReader.Pattern.stage(
    images: DesktopBrushAssetStore.PresetImages, fallback: String,
): AbrPattern {
    val reduction = maxOf(1.0, maxOf(width, height).toDouble() / IMPORT_PATTERN_EDGE)
    val w = (width / reduction).roundToInt().coerceAtLeast(1)
    val h = (height / reduction).roundToInt().coerceAtLeast(1)
    val samples = resizeMask(data, width, height, w, h)
    val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
    val row = IntArray(w)
    for (y in 0 until h) {
        for (x in row.indices) row[x] = -0x1000000 or ((samples[y * w + x].toInt() and 255) * 0x010101)
        image.setRGB(0, y, w, 1, row, 0, w)
    }
    return AbrPattern(images.pattern(name.ifBlank { fallback }, image), reduction)
}

/** Resolve within one ABR. A missing sample disables that channel, never the primary brush. */
internal fun AbrPresetInfo.abrSurface(
    tips: Map<String, String>, patterns: Map<String, AbrPattern>,
): RasterSurface? {
    if (dualBrush == null && texture == null) return null
    val dual = dualBrush?.takeIf { it.tipUuid == null || it.tipUuid in tips }
    val pattern = texture?.let { patterns[it.patternUuid] }
    val settings = copy(dualBrush = dual).surfaceSettings(AbrBlendMapping.Policy.COMPAT_SAFE)
    var surface = RasterSurface()
    if (dual != null) {
        surface = surface.copy(
            masking = true, maskTip = dual.tipUuid?.let(tips::getValue).orEmpty(),
            ratio = settings.maskRatio.toFloat().coerceIn(.1f, 3f),
            spacing = settings.maskSpacing.toFloat().coerceIn(.02f, 1.5f),
            angle = ((dual.angle % 360.0 + 360.0) % 360.0).toFloat(),
            blend = RasterSurface.maskBlendOrDefault(settings.maskBlend),
            flipX = dual.flipX, flipY = dual.flipY,
            scatter = dual.scatter.toFloat().coerceIn(0f, 1f), scatterBothAxes = dual.scatterBothAxes,
        )
    }
    val paper = texture
    if (paper != null && pattern != null) {
        surface = surface.copy(
            texture = true, pattern = pattern.filename,
            scale = (paper.scale * pattern.reduction).toFloat().coerceIn(.2f, 4f),
            strength = settings.textureDepth.toFloat(), invert = paper.invert,
            brightness = settings.brightness.toFloat(), contrast = settings.contrast.toFloat(),
            textureMinimum = settings.textureMinimum.toFloat(),
            textureMode = brushTextureModes.indexOf(settings.textureMode).coerceAtLeast(0),
            textureSoft = true,
        )
    }
    return surface
}

/** Preserve the same edits in the optional pixel paintop and its portable brush bundle. */
internal fun PresetDynamics.Overrides.applyAbrSurface(surface: RasterSurface) {
    if (surface.masking) {
        masking = true
        this[PresetField.MaskMode] = surface.blend
        this[PresetField.MaskTip] = surface.maskTip.ifEmpty { "auto" }
        this[PresetField.MaskRatio] = surface.ratio
        this[PresetField.MaskSpacing] = surface.spacing
        this[PresetField.MaskAngle] = surface.angle
        this[PresetField.MaskFlipX] = surface.flipX
        this[PresetField.MaskFlipY] = surface.flipY
        this[PresetField.MaskScatter] = surface.scatter
        this[PresetField.MaskAxisX] = surface.scatterBothAxes
    }
    if (surface.texture) {
        this[PresetField.Texture] = true
        this[PresetField.Pattern] = surface.pattern
        this[PresetField.TextureMode] = surface.textureMode.toString()
        this[PresetField.TextureScale] = surface.scale
        this[PresetField.TextureStrength] = surface.strength
        this[PresetField.TextureMinimum] = surface.textureMinimum
        this[PresetField.TextureInvert] = surface.invert
        this[PresetField.TextureSoft] = surface.textureSoft
        this[PresetField.TextureBrightness] = surface.brightness
        this[PresetField.TextureContrast] = surface.contrast
    }
}
