// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.PaintOpIds
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.model.colorJitterAmount
import com.reverie.paint.model.withColorJitter

private const val MAX_DYNAMICS_CHARS = 32768
internal const val TIP_LIGHTNESS_OPTION = "LightnessStrength"

internal val presetSensors = listOf(
    BrushSensor.PRESSURE, BrushSensor.DRAWING_ANGLE, BrushSensor.FADE, BrushSensor.DISTANCE,
    BrushSensor.SPEED, BrushSensor.TIME, BrushSensor.FUZZY, BrushSensor.FUZZY_STROKE,
    BrushSensor.TILT_ELEVATION, BrushSensor.TILT_DIRECTION, BrushSensor.TILT_X, BrushSensor.TILT_Y,
    BrushSensor.ROTATION,
)

/**
 * Only send actual overrides to Krita. Rewriting all options would discard nested sensor lists
 * and other settings that the editor does not model. Cache the wire format outside stroke input.
 */
@ConsistentCopyVisibility
data class PresetDynamics private constructor(
    val options: Map<String, DynamicOptionConfig>,
    val masking: Boolean?,
    private val original: Map<String, DynamicOptionConfig>,
    private val originalMask: Boolean?,
    private val fields: Map<PresetField, String> = emptyMap(),
    private val defaults: Map<PresetField, String> = emptyMap(),
) {
    constructor() : this(emptyMap(), null, emptyMap(), null)

    private val edits = options.filter { (key, config) -> original[key] != config }
    private val maskEdit = masking.takeIf { it != originalMask }

    private val overrides = fields.filter { (key, value) -> defaults[key] != value }
    val engine get() = fields[PresetField.Engine]
    val paintingMode get() = fields[PresetField.PaintingMode]?.toIntOrNull()
    val smudgeActive get() = engine?.let { it == PaintOpIds.COLOR_SMUDGE }
        ?: (PresetField.SmudgeMode in fields)
    val spacingRange get() = fields[PresetField.StrokeAuto]?.let { brushSpacingRange(it == "1") } ?: (.05..2.0)
    /** Zero disarms stationary dabs. Freeze this interval at pointer down. */
    val airbrushIntervalMs: Int
        get() = if (fields[PresetField.Airbrush] == "1") {
            (1000.0 / (fields[PresetField.AirbrushRate]?.toDoubleOrNull() ?: 30.0)).toInt().coerceIn(8, 100)
        } else 0
    val composite get() = fields[PresetField.Composite]
    val eraser get() = fields[PresetField.Eraser]?.let { it == "1" }

    internal operator fun get(key: PresetField) = fields[key]
    internal fun withField(key: PresetField, value: String): PresetDynamics {
        if (key !in fields || !key.accepts(value)) return this
        val original = defaults[key]
        val normalized = original?.takeIf {
            it.toDoubleOrNull() != null && it.toDoubleOrNull() == value.toDoubleOrNull()
        } ?: value
        return copy(fields = fields + (key to normalized))
    }

    fun withEngine(id: String) = withField(PresetField.Engine, id)
    fun withPaintingMode(mode: Int) = withField(PresetField.PaintingMode, mode.toString())
    fun withComposite(id: String) = withField(PresetField.Composite, id)
    fun withEraser(enabled: Boolean) = withField(PresetField.Eraser, if (enabled) "1" else "0")

    val encoded: String = if (edits.isEmpty() && maskEdit == null && overrides.isEmpty()) "" else buildString {
        // Retain secondary settings when a newly created mask is switched off.
        // The native side needs an explicit mask row to create its definition.
        val mask = maskEdit ?: masking?.takeIf { !it && overrides.keys.any { key -> key.tab == StudioTab.MASKING } }
        append("mask=").append(when (mask) { true -> 1; false -> 0; null -> -1 })
        if (engine == PaintOpIds.PAINTBRUSH && PresetField.Engine !in overrides &&
            overrides.keys.any { it in PresetField.SmudgeMode..PresetField.ThicknessMode }
        ) {
            // Keep dormant smudge controls after switching back to the factory pixel engine.
            append("\n@Engine=").append(engine)
        }
        overrides.forEach { (field, value) -> append('\n').append('@').append(field.name).append('=').append(value) }
        edits.values.forEach { config ->
            append('\n').append(config.optionKey).append('|').append(if (config.enabled) 1 else 0)
            append('|').append(config.sensorId).append('|').append(config.strength).append('|')
            config.points.forEach { append(it.x).append(',').append(it.y).append(';') }
        }
    }

    /** The secondary color belongs to the canvas. Only include it in the live stroke, never in saved edits. */
    fun encodedForStroke(secondaryArgb: Int): String {
        val rgb = secondaryArgb and 0xffffff
        if (rgb == 0xffffff || fields.isEmpty()) return encoded
        // Tips and textures can sample the canvas gradient even with a plain color source.
        // Other paintops (e.g. spray) read the painter background directly, without ColorSource.
        val gradient = fields[PresetField.ColorSource] == "gradient" || fields[PresetField.TipApplication] == "3" ||
            (fields[PresetField.Texture] == "1" && fields[PresetField.TextureMode] == "3")
        val mix = !smudgeActive && (fields[PresetField.PressureMix] == "1" ||
            (fields[PresetField.SecondaryMix]?.toFloatOrNull() ?: 0f) > 0f)
        if (!gradient && !mix && PresetField.ColorSource in fields) return encoded
        return encoded.ifEmpty { "mask=-1" } + "\n@MixColor=$rgb"
    }

    internal fun editColorStrength(key: String, amount: Double): PresetDynamics {
        val field = colorStrengthFields[key] ?: return this
        if (field !in fields || amount !in 0.0..1.0) return this
        val updated = withField(field, amount.toFloat().toString())
        val option = options[key]?.takeUnless { key == "Darken" } ?: return updated
        return updated.withOption(option.withColorJitter(amount))
    }

    internal fun editCurve(option: DynamicOptionConfig): PresetDynamics {
        val updated = withOption(option)
        if (updated === this || option.optionKey == "Darken") return updated
        val field = colorStrengthFields[option.optionKey] ?: return updated
        val previous = fields[field]?.toDoubleOrNull() ?: return updated
        val amount = option.colorJitterAmount(previous)
        return if (amount == previous) updated else updated.withField(field, amount.toFloat().toString())
    }

    fun withOption(config: DynamicOptionConfig): PresetDynamics {
        if (config.optionKey !in options || !config.isSupported()) return this
        return copy(options = options + (config.optionKey to config))
    }

    fun withMask(enabled: Boolean) = if (masking == null) this else copy(masking = enabled)

    private fun curveTab(key: String) = when (key) {
        TIP_LIGHTNESS_OPTION -> StudioTab.TIP
        in dynamicsKeys -> StudioTab.DYNAMICS
        else -> StudioTab.COLOR
    }

    internal fun hasEdits(tab: StudioTab) =
        (tab == StudioTab.MASKING && maskEdit != null) ||
            edits.keys.any { curveTab(it) == tab } || overrides.keys.any { it.tab == tab }

    internal fun resetTab(tab: StudioTab) = copy(
        options = original + edits.filterKeys { curveTab(it) != tab },
        masking = if (tab == StudioTab.MASKING) originalMask else masking,
        fields = defaults + overrides.filterKeys { it.tab != tab },
    )

    fun reset() = copy(options = original, masking = originalMask, fields = defaults)

    /** Collect a detached set of edits before a factory preset is available on the engine thread. */
    class Overrides internal constructor() {
        private val fields = mutableMapOf<PresetField, String>()
        private val options = mutableMapOf<String, DynamicOptionConfig>()
        var masking: Boolean? = null

        operator fun set(field: PresetField, value: Boolean) = set(field, if (value) "1" else "0")
        operator fun set(field: PresetField, value: Float) = set(field, value.toString())

        operator fun set(field: PresetField, value: String) {
            require(value.none { it.isISOControl() } && field.accepts(value))
            fields[field] = value
        }

        fun option(config: DynamicOptionConfig) {
            val snapshot = config.copy(points = buildList { addAll(config.points) })
            require(snapshot.isSupported())
            options[snapshot.optionKey] = snapshot
        }

        internal fun build() = PresetDynamics(
            options = buildMap { putAll(options) }, masking = masking,
            original = emptyMap(), originalMask = null, fields = buildMap { putAll(fields) },
        ).also { require(it.encoded.length <= MAX_DYNAMICS_CHARS) }
    }

    companion object {
        /** Unlike editor changes, imports have no live fields yet. [load] still gates them by factory support. */
        fun overrides(block: Overrides.() -> Unit): PresetDynamics = Overrides().apply(block).build()

        /** Read the saved edits before the engine has loaded the matching preset. */
        fun restore(encoded: String?): PresetDynamics {
            if (encoded.isNullOrEmpty() || encoded.length > MAX_DYNAMICS_CHARS) return PresetDynamics()
            val lines = encoded.lineSequence().iterator()
            val mask = when (lines.next()) {
                "mask=1" -> true
                "mask=0" -> false
                "mask=-1" -> null
                else -> return PresetDynamics()
            }
            val fields = mutableMapOf<PresetField, String>()
            val options = buildMap {
                for (line in lines) {
                    if (line.startsWith('@')) {
                        val key = line.substringBefore('=').drop(1)
                        val field = PresetField.entries.firstOrNull { it.name == key } ?: continue
                        val value = line.substringAfter('=', "")
                        if (field.accepts(value)) fields[field] = value
                        continue
                    }
                    val option = parseOption(line) ?: continue
                    put(option.optionKey, option)
                }
            }
            return PresetDynamics(options, mask, emptyMap(), null, fields)
        }

        /** A replaced preset may support fewer options, even when its filename has not changed. */
        fun load(
            native: String?,
            saved: PresetDynamics? = null,
            availablePatterns: Collection<String>? = null,
            availableMaskTips: Collection<String>? = null,
        ): PresetDynamics {
            val defaults = restore(native)
            val options = defaults.options.mapValues { (key, value) -> saved?.edits?.get(key) ?: value }
            val mask = defaults.masking?.let { saved?.maskEdit ?: it }
            val fields = defaults.fields.mapValues { (key, value) ->
                val edit = saved?.overrides?.get(key) ?: return@mapValues value
                // Keep embedded factory patterns. Only overrides require a file in the current bundle.
                when (key) {
                    PresetField.Pattern -> if (availablePatterns == null || edit in availablePatterns) edit else value
                    PresetField.Tip, PresetField.MaskTip -> {
                        if (edit == "auto" || availableMaskTips == null || edit in availableMaskTips) edit else value
                    }
                    else -> edit
                }
            }
            return PresetDynamics(options, mask, defaults.options, defaults.masking, fields, defaults.fields)
        }
    }
}

private fun DynamicOptionConfig.isSupported(): Boolean =
    (optionKey == TIP_LIGHTNESS_OPTION || optionKey in dynamicsKeys || optionKey in colorDynamicsKeys ||
        optionKey in smudgeDynamicsKeys) &&
        presetSensors.any { it.id == sensorId } &&
        strength in 0f..1f && points.size in 2..64 &&
        (1 until points.size).all { points[it - 1].x < points[it].x }

private fun String.normalized() = toFloatOrNull()?.takeIf { it in 0f..1f }

private fun parseOption(line: String): DynamicOptionConfig? {
    val fields = line.split('|', limit = 6)
    if (fields.size != 5) return null
    val enabled = when (fields[1]) {
        "0" -> false
        "1" -> true
        else -> return null
    }
    val strength = fields[3].normalized() ?: return null
    val points = fields[4].removeSuffix(";").split(';', limit = 65)
    if (points.size !in 2..64) return null
    val curve = points.map { point ->
        val comma = point.indexOf(',')
        if (comma <= 0) return null
        val x = point.substring(0, comma).normalized() ?: return null
        val y = point.substring(comma + 1).normalized() ?: return null
        CurvePoint(x, y)
    }
    return DynamicOptionConfig(fields[0], enabled, fields[2], curve, strength).takeIf { it.isSupported() }
}
