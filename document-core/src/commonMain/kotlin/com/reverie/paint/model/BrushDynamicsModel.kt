/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import kotlin.math.roundToInt

/**
 * 曲线控制点，范围严格归一化于 [0.0, 1.0]
 */
data class CurvePoint(
    val x: Float,
    val y: Float,
) {
    init {
        require(x in 0f..1f && y in 0f..1f) {
            "CurvePoint coordinates must be within [0, 1], got x=$x, y=$y"
        }
    }

    companion object {
        fun of(x: Float, y: Float): CurvePoint {
            return CurvePoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
        }
    }
}

/**
 * 常用曲线预设模板
 */
enum class CurvePreset {
    LINEAR,
    SOFT,
    HARD,
    S_CURVE,
    PEAK,
    STEPS;

    fun createPoints(): List<CurvePoint> = when (this) {
        LINEAR -> listOf(CurvePoint(0f, 0f), CurvePoint(1f, 1f))
        SOFT -> listOf(
            CurvePoint(0f, 0f),
            CurvePoint(0.25f, 0.5f),
            CurvePoint(0.75f, 0.9f),
            CurvePoint(1f, 1f),
        )
        HARD -> listOf(
            CurvePoint(0f, 0f),
            CurvePoint(0.25f, 0.1f),
            CurvePoint(0.75f, 0.5f),
            CurvePoint(1f, 1f),
        )
        S_CURVE -> listOf(
            CurvePoint(0f, 0f),
            CurvePoint(0.25f, 0.1f),
            CurvePoint(0.75f, 0.9f),
            CurvePoint(1f, 1f),
        )
        PEAK -> listOf(
            CurvePoint(0f, 0f),
            CurvePoint(0.5f, 1f),
            CurvePoint(1f, 0f),
        )
        STEPS -> listOf(
            CurvePoint(0f, 0f),
            CurvePoint(0.48f, 0f),
            CurvePoint(0.52f, 1f),
            CurvePoint(1f, 1f),
        )
    }
}

/**
 * Krita 笔刷核心动态传感器全集
 */
enum class BrushSensor(
    val id: String,
) {
    PRESSURE("pressure"),
    SPEED("speed"),
    DRAWING_ANGLE("drawingangle"),
    TILT_ELEVATION("declination"),
    TILT_DIRECTION("ascension"),
    TILT_X("xtilt"),
    TILT_Y("ytilt"),
    ROTATION("rotation"),
    TANGENTIAL_PRESSURE("tangentialpressure"),
    FADE("fade"),
    DISTANCE("distance"),
    TIME("time"),
    FUZZY("fuzzy"),
    FUZZY_STROKE("fuzzystroke"),
    PERSPECTIVE("perspective");

    companion object {
        fun fromId(id: String): BrushSensor {
            val normalized = id.trim().lowercase()
            return when (normalized) {
                "declination", "tilt-elevation", "tiltelevation" -> TILT_ELEVATION
                "ascension", "tilt-direction", "tiltdirection" -> TILT_DIRECTION
                "xtilt", "tilt-x", "tiltx" -> TILT_X
                "ytilt", "tilt-y", "tilty" -> TILT_Y
                "fuzzystroke", "fuzzy_stroke", "fuzzy-stroke" -> FUZZY_STROKE
                else -> entries.firstOrNull { it.id == normalized } ?: PRESSURE
            }
        }

        fun fromIdOrNull(id: String): BrushSensor? {
            val normalized = id.trim().lowercase()
            return when (normalized) {
                "declination", "tilt-elevation", "tiltelevation" -> TILT_ELEVATION
                "ascension", "tilt-direction", "tiltdirection" -> TILT_DIRECTION
                "xtilt", "tilt-x", "tiltx" -> TILT_X
                "ytilt", "tilt-y", "tilty" -> TILT_Y
                "fuzzystroke", "fuzzy_stroke", "fuzzy-stroke" -> FUZZY_STROKE
                else -> entries.firstOrNull { it.id == normalized }
            }
        }
    }
}

/**
 * 单项参数的动态响应配置
 */
data class DynamicOptionConfig(
    val optionKey: String,
    val enabled: Boolean = false,
    val sensorId: String = BrushSensor.PRESSURE.id,
    val points: List<CurvePoint> = CurvePreset.LINEAR.createPoints(),
    val strength: Float = 1.0f,
) {
    /**
     * 将控制点序列化为 Krita 标准格式 (e.g. "0,0;0.5,0.7;1,1;")
     */
    fun toKritaCurveString(): String {
        if (points.isEmpty()) return "0,0;1,1;"
        val sorted = points.sortedBy { it.x }
        fun fixed(value: Float): String {
            val scaled = (value.toDouble() * 1000).roundToInt()
            return "${scaled / 1000}.${(scaled % 1000).toString().padStart(3, '0')}"
        }
        val sb = StringBuilder()
        for (pt in sorted) {
            sb.append(fixed(pt.x)).append(',').append(fixed(pt.y)).append(';')
        }
        return sb.toString()
    }

    // A curve belongs to an immutable option. Reuse its coefficients for every editor or pen sample.
    private val spline by lazy(LazyThreadSafetyMode.PUBLICATION) { BrushCurveSpline(points) }

    /** Natural cubic interpolation between points, constant beyond the endpoints. */
    fun evaluate(x: Float): Float = spline.evaluate(x)
    companion object {
        fun defaultFor(optionKey: String): DynamicOptionConfig {
            val defSensor = when (optionKey.lowercase()) {
                "rotation" -> BrushSensor.DRAWING_ANGLE.id
                "scatter", "h", "s", "v", "hue", "sat", "saturation", "val", "value" -> BrushSensor.FUZZY.id
                else -> BrushSensor.PRESSURE.id
            }
            return DynamicOptionConfig(
                optionKey = optionKey,
                enabled = false,
                sensorId = defSensor,
                points = CurvePreset.LINEAR.createPoints(),
                strength = 1.0f,
            )
        }

        /**
         * 从 Krita 格式反序列化点列表
         */
        fun parseKritaCurve(curveStr: String): List<CurvePoint> {
            val trimmed = curveStr.trim()
            if (trimmed.isBlank()) return CurvePreset.LINEAR.createPoints()
            val tokens = trimmed.split(';').map { it.trim() }.filter { it.isNotEmpty() }
            val parsed = mutableListOf<CurvePoint>()
            for (t in tokens) {
                val parts = t.split(',')
                if (parts.size == 2) {
                    val x = parts[0].toFloatOrNull()
                    val y = parts[1].toFloatOrNull()
                    if (x != null && y != null) {
                        parsed.add(CurvePoint.of(x, y))
                    }
                }
            }
            if (parsed.size < 2) return CurvePreset.LINEAR.createPoints()
            return parsed.sortedBy { it.x }
        }
    }
}
