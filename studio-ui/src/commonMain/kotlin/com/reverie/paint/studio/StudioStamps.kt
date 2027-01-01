// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.document.LayerBlend
import com.reverie.paint.model.BrushCopyInput
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.BrushSizeLimits
import com.reverie.paint.model.DynamicOptionConfig

/** Per-dab HSV variation and the maximum contribution of the current secondary color. */
@Immutable
data class StampColor(
    val hueJitter: Float = 0f,
    val satJitter: Float = 0f,
    val valJitter: Float = 0f,
    val secondaryMix: Float = 0f,
    /** Use maximum mix at zero pressure and foreground at full pressure. When off, randomize the mix per dab. */
    val pressureMix: Boolean = false,
) {
    val valid get() = hueJitter in 0f..1f && satJitter in 0f..1f && valJitter in 0f..1f && secondaryMix in 0f..1f

    companion object {
        val None = StampColor()
    }
}

/** Extra variation applied independently at each step of a sampled or computed brush. */
data class StampVariation(
    val roundnessMinimum: Float = 1f,
    val sizeJitter: Float = 0f,
    val angleJitter: Float = 0f,
    val roundnessJitter: Float = 0f,
    val opacityJitter: Float = 0f,
    val flowJitter: Float = 0f,
    val scatterCount: Int = 1,
    val scatterPressure: Boolean = false,
    val followDirection: Boolean = false,
    val flipXJitter: Boolean = false,
    val flipYJitter: Boolean = false,
    val color: StampColor = StampColor.None,
) {
    val valid get() = roundnessMinimum in 0f..1f && sizeJitter in 0f..1f && angleJitter in 0f..1f &&
        roundnessJitter in 0f..1f && opacityJitter in 0f..1f && flowJitter in 0f..1f && scatterCount in 1..16 &&
        color.valid

    companion object {
        val None = StampVariation()
    }
}

/** The two Krita color-smudge modes sample the previous footprint or a single averaged color. */
data class StampSmudge(
    val mode: Int = SMEARING,
    val length: Float = 1f,
    val colorRate: Float = 0f,
    val radius: Float = 0f,
    val smearAlpha: Boolean = true,
    val overlayMode: Boolean = false,
    val useNewEngine: Boolean = false,
) {
    val valid get() = mode in SMEARING..DULLING && length in 0f..1f && colorRate in 0f..1f && radius in 0f..3f

    companion object {
        const val SMEARING = 0
        const val DULLING = 1
    }
}

/** A tangent-space normal is the ink itself. Each pair selects the positive or inverted X, Y or Z axis. */
@Immutable
data class StampTangent(
    val source: Source = Source.Tilt,
    val red: Int = 0,
    val green: Int = 2,
    val blue: Int = 4,
    val sensitivity: Float = 1f,
    val mix: Float = .5f,
) {
    enum class Source(val wire: Int) { Tilt(0), Drawing(1), Rotation(2), Mix(3) }

    val valid get() = red in 0..5 && green in 0..5 && blue in 0..5 && sensitivity in 0f..1f && mix in 0f..1f
}

/** Defaults from an imported brush. Without a curve, a minimum of one disables pressure on that channel. */
data class StampPreset(
    val diameter: Float,
    val opacity: Float,
    val flow: Float,
    val sizeMinimum: Float,
    val opacityMinimum: Float,
    val flowMinimum: Float,
    val variation: StampVariation = StampVariation.None,
    /** Existing libraries inherit the shared surface until a per-brush surface is imported or edited. */
    val surface: RasterSurface? = null,
    /** A temporary eraser toggle must leave the preset's original paint operation intact. */
    val composite: LayerBlend = LayerBlend.Normal,
    val eraser: Boolean = false,
    /** Only curves that cannot be reconstructed from a pressure minimum need extra settings. */
    val curves: Map<StampChannel, DynamicOptionConfig> = emptyMap(),
    /** Standard .revquill controls live outside the KPP, even for exact desktop records. */
    val input: BrushCopyInput = DefaultStampInput,
    val smudge: StampSmudge? = null,
    val tilt: Map<StampAxisChannel, DynamicOptionConfig> = emptyMap(),
    val motion: List<StampMotionCurve> = emptyList(),
    val tangent: StampTangent? = null,
    val sketch: StampSketch? = null,
    val hatching: StampHatching? = null,
    val curveBrush: StampCurveBrush? = null,
) {
    val family get() = when {
        smudge != null -> StampChannel.Family.Smudge
        sketch != null -> StampChannel.Family.Sketch
        hatching != null -> StampChannel.Family.Hatching
        curveBrush != null -> StampChannel.Family.CurveBrush
        else -> StampChannel.Family.Common
    }

    val usesComposite get() = eraser || composite != LayerBlend.Normal
    val needsClock get() = motion.any { it.option.enabled && it.option.sensorId in clockSensors }

    val valid: Boolean get() = diameter in BrushSizeLimits.DIAMETERS && opacity in 0f..1f && flow in 0f..1f &&
        sizeMinimum in 0f..1f && opacityMinimum in 0f..1f && flowMinimum in 0f..1f && variation.valid &&
        surface?.valid != false && composite != LayerBlend.Erase && validPressureCurves() && input.validStampInput() &&
        validTiltCurves() && validMotion() && (smudge == null || smudge.valid && surface?.masking != true) &&
        (tangent == null || tangent.valid && smudge == null && variation.color == StampColor.None) &&
        (sketch == null || sketch.valid && hatching == null && curveBrush == null) &&
        (hatching == null || hatching.valid && curveBrush == null) && curveBrush?.valid != false &&
        (sketch == null && hatching == null && curveBrush == null ||
            smudge == null && tangent == null && variation.color == StampColor.None &&
            !variation.scatterPressure && variation.scatterCount == 1)

    private companion object {
        val clockSensors = setOf(BrushSensor.SPEED.id, BrushSensor.TIME.id)
    }
}

/** The host owns the full mask. The small preview is an unrotated coverage map in the alpha channel. */
data class StudioStamp(
    val id: String,
    val name: String,
    val preview: ImageBitmap,
    val width: Int,
    val height: Int,
    val spacing: Float = .25f,
    val angle: Float = 0f,
    /** Derived from the original coverage, never from the downsampled library thumbnail. */
    val outline: Lazy<List<FloatArray>>? = null,
    val scatter: Float = 0f,
    val scatterBothAxes: Boolean = true,
    val preset: StampPreset? = null,
    /** Optional immutable GIH asset. The preview and cursor keep the first visible coverage plane. */
    val pipe: String? = null,
)

@Stable
class StudioStamps(private val raster: StudioRasterPresets = StudioRasterPresets()) {
    companion object {
        const val MAX_STAMPS = 64
        const val MAX_NAME_LENGTH = 80
        const val MAX_ID_LENGTH = 96
        val SPACING = .05f..2f
        val ANGLE = -180f..180f
        val SCATTER = 0f..1f

        internal fun validName(name: String) =
            name.isNotBlank() && name.length <= MAX_NAME_LENGTH && name.none { it.isISOControl() }
    }

    var items by mutableStateOf<List<StudioStamp>>(emptyList())
        private set
    var customId by mutableStateOf<String?>(null)
        private set
    val selectedId: String? get() = raster.current?.id ?: customId
    val custom: StudioStamp? get() = items.firstOrNull { it.id == customId }
    val current: StudioStamp? get() = raster.current ?: custom
    var managing by mutableStateOf(false)

    /** Invalid or unavailable selections fall back to the user's built-in brush. */
    fun restore(items: List<StudioStamp>, selectedId: String?) {
        val seen = mutableSetOf<String>()
        this.items = buildList {
            for (stamp in items) {
                if (size >= MAX_STAMPS) break
                val id = stamp.id
                if (id.isBlank() || id.length > MAX_ID_LENGTH || id.any { it.isISOControl() } || id in seen) continue
                if (stamp.width < 1 || stamp.height < 1 || stamp.preview.width < 1 || stamp.preview.height < 1) continue
                if (stamp.spacing !in SPACING || stamp.angle !in ANGLE || stamp.scatter !in SCATTER) continue
                if (stamp.preset?.valid == false) continue
                val name = stamp.name.trim()
                if (!validName(name)) continue
                seen += id
                add(if (name == stamp.name) stamp else stamp.copy(name = name))
            }
        }
        customId = selectedId?.takeIf { it in seen }
        if (customId != null) raster.deselect()
    }

    fun select(id: String?): Boolean {
        if (id != null && items.none { it.id == id }) return false
        raster.deselect()
        customId = id
        return true
    }

    internal fun rename(name: String): Boolean {
        val title = name.trim()
        return customId != null && validName(title) && update { it.copy(name = title) }
    }

    internal fun setSpacing(value: Float) = value in SPACING && update { it.copy(spacing = value) }

    internal fun setAngle(value: Float) = value in ANGLE && update { it.copy(angle = value) }

    private fun supportsScatter() = current?.preset?.let { StampChannel.Scatter.appliesTo(it) } != false

    fun setScatter(value: Float) = value in SCATTER && supportsScatter() && update { it.copy(scatter = value) }

    fun setScatterBothAxes(value: Boolean) = supportsScatter() && update { it.copy(scatterBothAxes = value) }

    internal fun resetScatter() = update {
        val reset = it.preset?.let { tip ->
            tip.copy(
                variation = tip.variation.copy(scatterCount = 1, scatterPressure = false),
                curves = tip.curves - StampChannel.Scatter,
            )
        }
        it.copy(scatter = 0f, scatterBothAxes = true, preset = reset)
    }

    /** Numeric editors can outlive their tab or be invalidated by a brush shortcut. */
    internal fun editPreset(id: String, change: (StampPreset) -> StampPreset): Boolean {
        if (id != selectedId) return false
        val preset = current?.preset ?: return false
        val edited = change(preset)
        if (!edited.valid) return false
        return update { it.copy(preset = edited) }
    }

    internal fun restoreSettings(stamp: StudioStamp) = stamp.id == selectedId && update {
        it.copy(
            angle = stamp.angle, spacing = stamp.spacing, preset = stamp.preset,
            scatter = stamp.scatter, scatterBothAxes = stamp.scatterBothAxes,
        )
    }

    private inline fun update(change: (StudioStamp) -> StudioStamp): Boolean {
        raster.current?.let { return raster.change(change(it)) }
        val id = customId ?: return false
        items = items.map { if (it.id == id) change(it) else it }
        return true
    }

    internal fun delete(): Boolean {
        val id = customId ?: return false
        items = items.filterNot { it.id == id }
        customId = null
        return true
    }
}
