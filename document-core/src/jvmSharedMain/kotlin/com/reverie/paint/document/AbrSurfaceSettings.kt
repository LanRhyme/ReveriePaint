// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

/** Common transfer rules for a brush's secondary tip and paper texture, before renderer limits. */
data class AbrSurfaceSettings(
    val maskRatio: Double,
    val maskSpacing: Double,
    val maskBlend: String,
    val textureMode: String,
    val textureDepth: Double,
    val textureMinimum: Double,
    val brightness: Double,
    val contrast: Double,
) {
    companion object {
        const val MIN_MASK_SPACING = 0.05
    }
}

/**
 * The descriptor keeps the original values so an import can be repeated with another policy.
 * Hosts should resolve external resources by UUID before enabling their respective channels.
 */
fun AbrPresetInfo.surfaceSettings(policy: AbrBlendMapping.Policy): AbrSurfaceSettings {
    val safe = policy == AbrBlendMapping.Policy.COMPAT_SAFE
    val mask = dualBrush
    val paper = texture
    val ratio = if (mask != null && diameter > 0) (mask.diameter / diameter).coerceIn(.05, 5.0) else 1.0
    val spacing = when {
        mask == null -> .1
        safe && mask.scatter <= .001 -> maxOf(mask.spacing, AbrSurfaceSettings.MIN_MASK_SPACING)
        else -> mask.spacing
    }
    // A burn mask can remove all coverage after applying both tips.
    val maskBlend = when {
        mask == null -> "multiply"
        safe && (mask.compositeOp == "linear_burn" || mask.compositeOp == "burn" ||
            mask.rawMode.equals("linearBurn", true) || mask.rawMode.equals("CBrn", true)) -> "multiply"
        else -> mask.compositeOp
    }
    val mode = when {
        paper == null -> "multiply"
        safe && (paper.mode == "linear_burn" || paper.rawMode.equals("linearBurn", true)) -> "color_burn"
        else -> paper.mode
    }
    // Subtractive texture consumes the remaining alpha. Leave ink even after a second mask.
    val subtract = safe && (mode == "subtract" || paper?.rawMode.equals("Sbtr", true))
    val depth = when {
        paper == null -> .5
        subtract && mask != null -> .08
        subtract && paper.depth >= .99 -> .30
        else -> paper.depth
    }
    val minimum = when {
        paper?.depthPressure != true -> -1.0
        subtract && mask != null -> minOf(paper.depthMin, .08)
        else -> paper.depthMin
    }
    // Both renderers subtract brightness and scale contrast about mid-gray.
    val brightness = if (paper == null) 0.0 else -(paper.brightness / 255.0)
    val contrast = if (paper == null) 1.0 else (1.0 + paper.contrast / 100.0).coerceIn(0.0, 2.0)
    return AbrSurfaceSettings(ratio, spacing, maskBlend, mode, depth, minimum, brightness, contrast)
}
