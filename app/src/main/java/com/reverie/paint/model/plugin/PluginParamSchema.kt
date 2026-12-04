/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginParamSchema.kt - params.json 声明式控件模型与默认值/范围校验 (纯 Kotlin, 可 JVM 单测)
 *
 * 宿主按此 Schema 统一渲染莫兰迪风格参数表单, 插件不能自绘 UI
 */
package com.reverie.paint.model.plugin

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

enum class PluginParamType(val wireName: String) {
    FLOAT("float"),
    INT("int"),
    TOGGLE("toggle"),
    COLOR("color"),
    SELECT("select"),
    POINT2D("point2d"),
    ;

    companion object {
        private val byWire = entries.associateBy { it.wireName }
        fun fromWire(value: String): PluginParamType? = byWire[value.trim().lowercase()]
    }
}

/**
 * 参数运行时值 (与 Schema 类型一一对应)
 */
sealed class PluginParamValue {
    data class FloatVal(val value: Float) : PluginParamValue()
    data class IntVal(val value: Int) : PluginParamValue()
    data class BoolVal(val value: Boolean) : PluginParamValue()
    data class ColorVal(val argb: Int) : PluginParamValue()
    data class SelectVal(val value: String) : PluginParamValue()
    data class PointVal(val x: Float, val y: Float) : PluginParamValue()
}

/**
 * 单个声明式控件定义
 */
sealed class PluginParamDef {
    abstract val key: String
    abstract val label: String
    abstract val type: PluginParamType

    abstract fun defaultValue(): PluginParamValue

    /** 类型不符时回落默认值; 类型相符时做范围钳制/步进吸附 */
    abstract fun coerce(value: PluginParamValue): PluginParamValue

    data class FloatSlider(
        override val key: String,
        override val label: String,
        val min: Float,
        val max: Float,
        val step: Float,
        val default: Float,
    ) : PluginParamDef() {
        override val type get() = PluginParamType.FLOAT
        override fun defaultValue() = PluginParamValue.FloatVal(default)
        override fun coerce(value: PluginParamValue): PluginParamValue {
            val raw = when (value) {
                is PluginParamValue.FloatVal -> value.value
                is PluginParamValue.IntVal -> value.value.toFloat()
                else -> return defaultValue()
            }
            return PluginParamValue.FloatVal(snapFloat(raw, min, max, step))
        }
    }

    data class IntSlider(
        override val key: String,
        override val label: String,
        val min: Int,
        val max: Int,
        val step: Int,
        val default: Int,
    ) : PluginParamDef() {
        override val type get() = PluginParamType.INT
        override fun defaultValue() = PluginParamValue.IntVal(default)
        override fun coerce(value: PluginParamValue): PluginParamValue {
            val raw = when (value) {
                is PluginParamValue.IntVal -> value.value
                is PluginParamValue.FloatVal -> value.value.roundToInt()
                else -> return defaultValue()
            }
            val clamped = raw.coerceIn(min, max)
            val snapped = if (step > 1) min + ((clamped - min) / step) * step else clamped
            return PluginParamValue.IntVal(snapped.coerceIn(min, max))
        }
    }

    data class Toggle(
        override val key: String,
        override val label: String,
        val default: Boolean,
    ) : PluginParamDef() {
        override val type get() = PluginParamType.TOGGLE
        override fun defaultValue() = PluginParamValue.BoolVal(default)
        override fun coerce(value: PluginParamValue) =
            if (value is PluginParamValue.BoolVal) value else defaultValue()
    }

    data class Color(
        override val key: String,
        override val label: String,
        val defaultArgb: Int,
    ) : PluginParamDef() {
        override val type get() = PluginParamType.COLOR
        override fun defaultValue() = PluginParamValue.ColorVal(defaultArgb)
        override fun coerce(value: PluginParamValue) =
            if (value is PluginParamValue.ColorVal) value else defaultValue()
    }

    data class Select(
        override val key: String,
        override val label: String,
        val options: List<Option>,
        val default: String,
    ) : PluginParamDef() {
        override val type get() = PluginParamType.SELECT
        override fun defaultValue() = PluginParamValue.SelectVal(default)
        override fun coerce(value: PluginParamValue): PluginParamValue {
            if (value is PluginParamValue.SelectVal && options.any { it.value == value.value }) return value
            return defaultValue()
        }

        data class Option(val value: String, val label: String)
    }

    data class Point2D(
        override val key: String,
        override val label: String,
        val defaultX: Float,
        val defaultY: Float,
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float,
    ) : PluginParamDef() {
        override val type get() = PluginParamType.POINT2D
        override fun defaultValue() = PluginParamValue.PointVal(defaultX, defaultY)
        override fun coerce(value: PluginParamValue): PluginParamValue {
            if (value !is PluginParamValue.PointVal) return defaultValue()
            return PluginParamValue.PointVal(
                value.x.coerceIn(minX, maxX),
                value.y.coerceIn(minY, maxY),
            )
        }
    }

    companion object {
        internal fun snapFloat(raw: Float, min: Float, max: Float, step: Float): Float {
            val clamped = raw.coerceIn(min, max)
            if (step <= 0f) return clamped
            val snapped = min + ((clamped - min) / step).roundToInt() * step
            return snapped.coerceIn(min, max)
        }
    }
}

enum class PluginParamErrorCode {
    INVALID_JSON,
    INVALID_STRUCTURE,
    TOO_MANY_PARAMS,
    INVALID_KEY,
    DUPLICATE_KEY,
    UNKNOWN_TYPE,
    INVALID_RANGE,
    INVALID_DEFAULT,
    INVALID_OPTIONS,
    INVALID_COLOR,
    INVALID_POINT,
}

sealed class PluginParamSchemaResult {
    data class Ok(val schema: PluginParamSchema) : PluginParamSchemaResult()
    data class Err(val code: PluginParamErrorCode, val detail: String? = null) : PluginParamSchemaResult()
}

/**
 * 声明式参数表单 Schema
 */
data class PluginParamSchema(val params: List<PluginParamDef>) {

    val byKey: Map<String, PluginParamDef> = params.associateBy { it.key }

    fun defaultValues(): Map<String, PluginParamValue> =
        params.associate { it.key to it.defaultValue() }

    /**
     * 规范化用户参数: 丢弃未知 key, 缺失补默认值, 越界钳制, 类型不符回落默认
     */
    fun coerce(values: Map<String, PluginParamValue>): Map<String, PluginParamValue> =
        params.associate { def ->
            val incoming = values[def.key]
            def.key to (if (incoming == null) def.defaultValue() else def.coerce(incoming))
        }

    companion object {
        val EMPTY = PluginParamSchema(emptyList())

        const val MAX_PARAMS = 64
        const val MAX_LABEL_LENGTH = 100
        const val MAX_OPTIONS = 64
        const val MAX_OPTION_VALUE_LENGTH = 64

        fun parse(json: String): PluginParamSchemaResult {
            if (json.length > PluginPackageLimits.MAX_JSON_BYTES) {
                return PluginParamSchemaResult.Err(PluginParamErrorCode.INVALID_STRUCTURE, "params.json")
            }
            val root = try {
                JSONObject(json)
            } catch (_: Exception) {
                return PluginParamSchemaResult.Err(PluginParamErrorCode.INVALID_JSON)
            }
            val arr = root.optJSONArray("params")
                ?: return PluginParamSchemaResult.Err(PluginParamErrorCode.INVALID_STRUCTURE, "params")
            if (arr.length() > MAX_PARAMS) {
                return PluginParamSchemaResult.Err(PluginParamErrorCode.TOO_MANY_PARAMS)
            }
            val defs = ArrayList<PluginParamDef>(arr.length())
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i)
                    ?: return PluginParamSchemaResult.Err(PluginParamErrorCode.INVALID_STRUCTURE, "params[$i]")
                when (val r = parseDef(obj)) {
                    is ParseDefResult.Ok -> {
                        if (!seen.add(r.def.key)) {
                            return PluginParamSchemaResult.Err(PluginParamErrorCode.DUPLICATE_KEY, r.def.key)
                        }
                        defs.add(r.def)
                    }
                    is ParseDefResult.Err -> return PluginParamSchemaResult.Err(r.code, r.detail)
                }
            }
            return PluginParamSchemaResult.Ok(PluginParamSchema(defs))
        }

        private sealed class ParseDefResult {
            data class Ok(val def: PluginParamDef) : ParseDefResult()
            data class Err(val code: PluginParamErrorCode, val detail: String?) : ParseDefResult()
        }

        private fun parseDef(obj: JSONObject): ParseDefResult {
            val key = obj.optString("key", "")
            if (!PluginPathGuard.isValidParamKey(key)) {
                return ParseDefResult.Err(PluginParamErrorCode.INVALID_KEY, key.ifEmpty { null })
            }
            val type = PluginParamType.fromWire(obj.optString("type", ""))
                ?: return ParseDefResult.Err(PluginParamErrorCode.UNKNOWN_TYPE, obj.optString("type", ""))
            val label = obj.optString("label", "").ifBlank { key }
            if (label.length > MAX_LABEL_LENGTH) {
                return ParseDefResult.Err(PluginParamErrorCode.INVALID_STRUCTURE, key)
            }
            return when (type) {
                PluginParamType.FLOAT -> parseFloat(key, label, obj)
                PluginParamType.INT -> parseInt(key, label, obj)
                PluginParamType.TOGGLE -> ParseDefResult.Ok(
                    PluginParamDef.Toggle(key, label, obj.optBoolean("default", false))
                )
                PluginParamType.COLOR -> parseColor(key, label, obj)
                PluginParamType.SELECT -> parseSelect(key, label, obj)
                PluginParamType.POINT2D -> parsePoint(key, label, obj)
            }
        }

        private fun parseFloat(key: String, label: String, obj: JSONObject): ParseDefResult {
            val min = obj.optDouble("min", 0.0).toFloat()
            val max = obj.optDouble("max", 1.0).toFloat()
            if (!min.isFinite() || !max.isFinite() || min >= max) {
                return ParseDefResult.Err(PluginParamErrorCode.INVALID_RANGE, key)
            }
            val step = obj.optDouble("step", 0.0).toFloat()
            if (!step.isFinite() || step < 0f) {
                return ParseDefResult.Err(PluginParamErrorCode.INVALID_RANGE, key)
            }
            val default = PluginParamDef.snapFloat(obj.optDouble("default", min.toDouble()).toFloat(), min, max, step)
            return ParseDefResult.Ok(PluginParamDef.FloatSlider(key, label, min, max, step, default))
        }

        private fun parseInt(key: String, label: String, obj: JSONObject): ParseDefResult {
            val min = obj.optInt("min", 0)
            val max = obj.optInt("max", 100)
            if (min >= max) return ParseDefResult.Err(PluginParamErrorCode.INVALID_RANGE, key)
            val step = obj.optInt("step", 1)
            if (step < 1) return ParseDefResult.Err(PluginParamErrorCode.INVALID_RANGE, key)
            val default = obj.optInt("default", min).coerceIn(min, max)
            return ParseDefResult.Ok(PluginParamDef.IntSlider(key, label, min, max, step, default))
        }

        private fun parseColor(key: String, label: String, obj: JSONObject): ParseDefResult {
            val raw = obj.optString("default", "#FFFFFFFF")
            val argb = parseHexColor(raw)
                ?: return ParseDefResult.Err(PluginParamErrorCode.INVALID_COLOR, key)
            return ParseDefResult.Ok(PluginParamDef.Color(key, label, argb))
        }

        private fun parseSelect(key: String, label: String, obj: JSONObject): ParseDefResult {
            val arr = obj.optJSONArray("options")
                ?: return ParseDefResult.Err(PluginParamErrorCode.INVALID_OPTIONS, key)
            if (arr.length() == 0 || arr.length() > MAX_OPTIONS) {
                return ParseDefResult.Err(PluginParamErrorCode.INVALID_OPTIONS, key)
            }
            val options = ArrayList<PluginParamDef.Select.Option>(arr.length())
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                    ?: return ParseDefResult.Err(PluginParamErrorCode.INVALID_OPTIONS, key)
                val value = o.optString("value", "")
                if (value.isEmpty() || value.length > MAX_OPTION_VALUE_LENGTH || !seen.add(value)) {
                    return ParseDefResult.Err(PluginParamErrorCode.INVALID_OPTIONS, key)
                }
                options.add(PluginParamDef.Select.Option(value, o.optString("label", "").ifBlank { value }))
            }
            val default = obj.optString("default", options[0].value)
            if (options.none { it.value == default }) {
                return ParseDefResult.Err(PluginParamErrorCode.INVALID_DEFAULT, key)
            }
            return ParseDefResult.Ok(PluginParamDef.Select(key, label, options, default))
        }

        private fun parsePoint(key: String, label: String, obj: JSONObject): ParseDefResult {
            val min = readPoint(obj.optJSONArray("min"), 0f, 0f)
                ?: return ParseDefResult.Err(PluginParamErrorCode.INVALID_POINT, key)
            val max = readPoint(obj.optJSONArray("max"), 1f, 1f)
                ?: return ParseDefResult.Err(PluginParamErrorCode.INVALID_POINT, key)
            if (min.first > max.first || min.second > max.second) {
                return ParseDefResult.Err(PluginParamErrorCode.INVALID_RANGE, key)
            }
            val def = readPoint(obj.optJSONArray("default"), 0.5f, 0.5f)
                ?: return ParseDefResult.Err(PluginParamErrorCode.INVALID_POINT, key)
            val dx = def.first.coerceIn(min.first, max.first)
            val dy = def.second.coerceIn(min.second, max.second)
            return ParseDefResult.Ok(
                PluginParamDef.Point2D(key, label, dx, dy, min.first, min.second, max.first, max.second)
            )
        }

        private fun readPoint(arr: JSONArray?, fallbackX: Float, fallbackY: Float): Pair<Float, Float>? {
            if (arr == null) return fallbackX to fallbackY
            if (arr.length() != 2) return null
            val x = arr.optDouble(0, Double.NaN).toFloat()
            val y = arr.optDouble(1, Double.NaN).toFloat()
            if (!x.isFinite() || !y.isFinite()) return null
            return x to y
        }
    }
}

/**
 * 解析 #RRGGBB / #AARRGGBB 十六进制颜色为 ARGB Int (纯 Kotlin, 不依赖 android.graphics)
 */
fun parseHexColor(raw: String): Int? {
    val s = raw.trim()
    if (!s.startsWith("#")) return null
    val hex = s.substring(1)
    if (hex.length != 6 && hex.length != 8) return null
    if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    val v = hex.toLong(16)
    return if (hex.length == 6) (0xFF000000L or v).toInt() else v.toInt()
}

/**
 * 参数值 Map 的 JSON 编解码 (用于 prefs 持久化用户调整后的参数)
 *
 * 线格式: {"amount":0.5,"radius":4,"invert":true,"tint":"#FF808080","mode":"a","center":[0.5,0.5]}
 */
object PluginParamValueCodec {

    fun toJson(values: Map<String, PluginParamValue>): String {
        val obj = JSONObject()
        for ((key, v) in values) {
            when (v) {
                is PluginParamValue.FloatVal -> obj.put(key, v.value.toDouble())
                is PluginParamValue.IntVal -> obj.put(key, v.value)
                is PluginParamValue.BoolVal -> obj.put(key, v.value)
                is PluginParamValue.ColorVal -> obj.put(key, formatHexColor(v.argb))
                is PluginParamValue.SelectVal -> obj.put(key, v.value)
                is PluginParamValue.PointVal -> obj.put(key, JSONArray().put(v.x.toDouble()).put(v.y.toDouble()))
            }
        }
        return obj.toString()
    }

    fun fromJson(json: String, schema: PluginParamSchema): Map<String, PluginParamValue> {
        val obj = try {
            JSONObject(json)
        } catch (_: Exception) {
            return schema.defaultValues()
        }
        val raw = HashMap<String, PluginParamValue>()
        for (def in schema.params) {
            if (!obj.has(def.key)) continue
            val v = decodeValue(def, obj) ?: continue
            raw[def.key] = v
        }
        return schema.coerce(raw)
    }

    private fun decodeValue(def: PluginParamDef, obj: JSONObject): PluginParamValue? {
        return when (def) {
            is PluginParamDef.FloatSlider -> {
                val d = obj.optDouble(def.key, Double.NaN)
                if (d.isFinite()) PluginParamValue.FloatVal(d.toFloat()) else null
            }
            is PluginParamDef.IntSlider -> {
                val d = obj.optDouble(def.key, Double.NaN)
                if (d.isFinite()) PluginParamValue.IntVal(d.roundToInt()) else null
            }
            is PluginParamDef.Toggle -> {
                val v = obj.opt(def.key)
                if (v is Boolean) PluginParamValue.BoolVal(v) else null
            }
            is PluginParamDef.Color -> {
                val s = obj.optString(def.key, "")
                parseHexColor(s)?.let { PluginParamValue.ColorVal(it) }
            }
            is PluginParamDef.Select -> {
                val s = obj.optString(def.key, "")
                if (s.isNotEmpty()) PluginParamValue.SelectVal(s) else null
            }
            is PluginParamDef.Point2D -> {
                val arr = obj.optJSONArray(def.key) ?: return null
                if (arr.length() != 2) return null
                val x = arr.optDouble(0, Double.NaN).toFloat()
                val y = arr.optDouble(1, Double.NaN).toFloat()
                if (x.isFinite() && y.isFinite()) PluginParamValue.PointVal(x, y) else null
            }
        }
    }

    fun formatHexColor(argb: Int): String = "#%08X".format(argb)
}