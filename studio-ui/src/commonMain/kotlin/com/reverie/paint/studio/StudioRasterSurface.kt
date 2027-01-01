// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.reverie.paint.model.brushTextureModes
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTextButton

/** Shared by the portable brushes and stamps. A blank secondary tip selects the generated shape. */
data class RasterSurface(
    val texture: Boolean = false,
    val pattern: String = "",
    val scale: Float = 1f,
    val strength: Float = .5f,
    val invert: Boolean = false,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val masking: Boolean = false,
    val maskTip: String = "",
    val shape: Int = 0,
    val ratio: Float = 1f,
    val spacing: Float = .1f,
    val angle: Float = 0f,
    val blend: String = "multiply",
    val flipX: Boolean = false,
    val flipY: Boolean = false,
    val scatter: Float = 0f,
    val scatterBothAxes: Boolean = true,
    val fade: Float = 1f,
    /** Fraction of texture strength at zero pressure, or -1 for constant depth. */
    val textureMinimum: Float = -1f,
    val textureMode: Int = 0,
    val textureSoft: Boolean = false,
) {
    val blendCode: Int get() = maskBlendIds.indexOf(blend).coerceAtLeast(0)

    internal val valid: Boolean get() =
        (if (pattern.isEmpty()) !texture else PresetField.Pattern.accepts(pattern)) &&
            (maskTip.isEmpty() || maskTip != "auto" && PresetField.MaskTip.accepts(maskTip)) &&
            scale in .2f..4f && strength in 0f..1f && brightness in -1f..1f && contrast in 0f..2f &&
            shape in 0..1 && ratio in .1f..3f && spacing in .02f..1.5f && angle in 0f..360f &&
            blend in maskBlendIds && scatter in 0f..1f && fade in 0f..1f &&
            (textureMinimum == -1f || textureMinimum in 0f..1f) && textureMode in brushTextureModes.indices

    /** A missing bitmap must not silently become an enabled, generated mask. */
    fun withAvailableAssets(
        patterns: Collection<String>, tips: Collection<String>,
        customPatterns: Set<String> = emptySet(), customTips: Set<String> = emptySet(),
    ): RasterSurface {
        val validPattern = pattern.isNotBlank() && (pattern in customPatterns || pattern in patterns)
        val validTip = maskTip.isEmpty() || maskTip in customTips || maskTip in tips
        if (validTip && (validPattern || pattern.isEmpty() && !texture)) return this
        return copy(
            texture = texture && validPattern, pattern = if (validPattern) pattern else "",
            masking = masking && validTip, maskTip = if (validTip) maskTip else "",
        )
    }

    internal fun resetTab(tab: StudioTab): RasterSurface = when (tab) {
        StudioTab.TEXTURE -> copyTexture(defaults)
        StudioTab.MASKING -> defaults.copyTexture(this)
        else -> this
    }

    private fun copyTexture(from: RasterSurface) = copy(
        texture = from.texture, pattern = from.pattern, scale = from.scale, strength = from.strength,
        invert = from.invert, brightness = from.brightness, contrast = from.contrast,
        textureMinimum = from.textureMinimum, textureMode = from.textureMode, textureSoft = from.textureSoft,
    )

    companion object {
        private val defaults = RasterSurface()

        fun maskBlendOrDefault(name: String) = name.takeIf { it in maskBlendIds } ?: defaults.blend
    }
}

/** The workbench and its host must agree on which tools can use assets without a preset. */
val StudioState.canEditRasterSurface
    get() = !smudgeActive && (eraserActive || !kritaAvailable) && activePreset == null

@Composable
internal fun StudioRasterSurface(state: StudioState, tab: StudioTab) {
    val surface = state.activeRasterSurface
    val tool = state.brushEditorTool
    val stamp = state.stamps.selectedId
    // File selection and numeric input can complete after other controls have changed.
    fun edit(change: RasterSurface.() -> RasterSurface) {
        if (state.brushEditorTool == tool && state.canEditRasterSurface && state.stamps.selectedId == stamp) {
            state.activeRasterSurface = state.activeRasterSurface.change()
        }
    }
    fun number(value: Float, change: RasterSurface.(Float) -> RasterSurface) =
        BrushValue(value.toDouble()) { edit { change(it.toFloat()) } }

    val slider = state.surfaceSlider()
    when (tab) {
        StudioTab.TEXTURE -> StudioTexture(
            state.presets,
            pattern = BrushValue(surface.pattern) { edit { copy(pattern = it, texture = true) } },
            enabled = BrushValue(surface.texture) { edit { copy(texture = it) } },
            mode = BrushValue(surface.textureMode) { edit { copy(textureMode = it) } },
            scale = number(surface.scale) { copy(scale = it) },
            strength = number(surface.strength) { copy(strength = it) },
            minimum = number(surface.textureMinimum) { copy(textureMinimum = it) },
            invert = BrushValue(surface.invert) { edit { copy(invert = it) } },
            soft = BrushValue(surface.textureSoft) { edit { copy(textureSoft = it) } },
            brightness = number(surface.brightness) { copy(brightness = it) },
            contrast = number(surface.contrast) { copy(contrast = it) },
            slider = slider, requirePattern = true,
        )
        StudioTab.MASKING -> {
            if (tool == StudioTool.Brush && state.stamps.current?.preset?.smudge != null) {
                PaintingMaskSmudgeHint()
                return
            }
            PaintingMaskSwitch(surface.masking, { edit { copy(masking = it) } })
            if (surface.masking) {
                StudioMaskTip(
                    state.presets, surface.maskTip,
                    shape = BrushValue(surface.shape) { edit { copy(shape = it) } },
                    blend = BrushValue(surface.blend) { edit { copy(blend = it) } },
                ) { edit { copy(maskTip = it) } }
                PaintingMaskParameters(
                    automatic = surface.maskTip.isBlank(),
                    ratio = number(surface.ratio) { copy(ratio = it) },
                    spacing = number(surface.spacing) { copy(spacing = it) },
                    angle = number(surface.angle) { copy(angle = it) },
                    scatter = number(surface.scatter) { copy(scatter = it) },
                    fade = number(surface.fade) { if (maskTip.isBlank()) copy(fade = it) else this },
                    bothAxes = BrushValue(surface.scatterBothAxes) { edit { copy(scatterBothAxes = it) } },
                    flipX = BrushValue(surface.flipX) { edit { copy(flipX = it) } },
                    flipY = BrushValue(surface.flipY) { edit { copy(flipY = it) } },
                    slider = slider,
                )
            }
        }
        else -> return
    }
    if (surface.resetTab(tab) != surface) {
        RevoTextButton({ edit { resetTab(tab) } }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.common_reset))
        }
    }
}
