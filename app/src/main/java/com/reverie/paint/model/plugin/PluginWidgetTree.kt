/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWidgetTree.kt - 插件自建面板/对话框的受限控件树协议与纯 Kotlin 校验器 (无 Android 依赖, 可 JVM 单测)
 *
 * 脚本返回的 JSON:
 * {"title":"可选标题","items":[ ...8 种节点... ]}
 *
 * 宿主只按本模型渲染; 任何违规一律报错, 不做隐式修正 (slider 值不钳制, 缺失 label 不回落)
 */
package com.reverie.paint.model.plugin

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.math.floor

/**
 * 协议支持的 8 种节点类型 (wire 名大小写敏感)
 */
enum class PluginWidgetType(val wireName: String) {
    SECTION("section"),
    TEXT("text"),
    BUTTON("button"),
    SLIDER("slider"),
    TOGGLE("toggle"),
    SELECT("select"),
    COLOR("color"),
    SPACER("spacer"),
    ;

    companion object {
        private val byWire = entries.associateBy { it.wireName }
        fun fromWire(value: String): PluginWidgetType? = byWire[value]
    }
}

/**
 * 控件树节点 (不可变); 字段名与协议一致
 */
sealed interface PluginWidgetNode {
    val type: PluginWidgetType
}

/** 分组: items 必须非空 */
data class PluginWidgetSection(
    val label: String,
    val items: List<PluginWidgetNode>,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.SECTION
}

/** 只读说明文本 */
data class PluginWidgetText(
    val label: String,
    val value: String,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.TEXT
}

/** 动作按钮 (无值) */
data class PluginWidgetButton(
    val id: String,
    val label: String,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.BUTTON
}

/** 滑杆: min < max, step > 0, value ∈ [min, max] */
data class PluginWidgetSlider(
    val id: String,
    val label: String,
    val value: Double,
    val min: Double,
    val max: Double,
    val step: Double,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.SLIDER
}

/** 开关 */
data class PluginWidgetToggle(
    val id: String,
    val label: String,
    val value: Boolean,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.TOGGLE
}

/** 单选: value 为 options 下标 */
data class PluginWidgetSelect(
    val id: String,
    val label: String,
    val value: Int,
    val options: List<String>,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.SELECT
}

/** 颜色: value 形如 #RRGGBB */
data class PluginWidgetColor(
    val id: String,
    val label: String,
    val value: String,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.COLOR
}

/** 空白间隔 (不需要 label) */
data object PluginWidgetSpacer : PluginWidgetNode {
    override val type get() = PluginWidgetType.SPACER
}

/**
 * 控件树 (顶层 title 可选, items 允许为空数组)
 */
data class PluginWidgetTree(
    val title: String?,
    val items: List<PluginWidgetNode>,
)

enum class PluginWidgetTreeError {
    INVALID_JSON,
    NOT_OBJECT,
    BAD_TITLE,
    BAD_ITEMS,
    BAD_NODE,
    TOO_MANY_NODES,
    TOO_DEEP,
    UNKNOWN_TYPE,
    BAD_ID,
    DUPLICATE_ID,
    BAD_LABEL,
    BAD_VALUE,
    BAD_RANGE,
    BAD_OPTIONS,
    BAD_SECTION,
}

sealed interface PluginWidgetTreeResult {
    data class Ok(val tree: PluginWidgetTree) : PluginWidgetTreeResult
    data class Err(val code: PluginWidgetTreeError, val detail: String = "") : PluginWidgetTreeResult
}

/**
 * 受限控件树解析器
 *
 * 校验规则:
 * - 顶层必须是对象; title 可选 (String, ≤60 字符); items 必须是数组 (允许为空)
 * - 节点总数 (含嵌套) ≤64; 嵌套深度 ≤4 (顶层 items 深度为 1)
 * - type 必须是 8 种之一 (大小写敏感)
 * - button/slider/toggle/select/color 必须带 ASCII 标识符 id (≤64 字符), 整棵树内唯一
 * - 除 spacer 外必须带非空白 label (≤100 字符)
 * - slider: min/max/step/value 必须是有限数, min < max, step > 0, value ∈ [min, max] (越界报错, 不钳制)
 * - toggle: value 必须是布尔
 * - select: options 1..16 条, 每条非空白且 ≤60 字符; value 是 0..options.size-1 的整数
 * - color: value 必须匹配 ^#[0-9a-fA-F]{6}$
 * - text: value 是 String 且 ≤500 字符
 * - section: items 必须是非空数组
 * - 任何字段类型不符一律报错; 未知多余字段忽略 (协议向前兼容)
 */
object PluginWidgetTreeParser {

    /** 节点总数上限 (含嵌套) */
    const val MAX_NODES = 64

    /** 嵌套深度上限 (顶层 items 深度为 1) */
    const val MAX_DEPTH = 4

    const val MAX_TITLE_LENGTH = 60
    const val MAX_ID_LENGTH = 64
    const val MAX_LABEL_LENGTH = 100
    const val MAX_TEXT_LENGTH = 500
    const val MIN_OPTIONS = 1
    const val MAX_OPTIONS = 16
    const val MAX_OPTION_LENGTH = 60

    private val COLOR_PATTERN = Regex("^#[0-9a-fA-F]{6}$")

    fun parse(json: String): PluginWidgetTreeResult {
        if (json.length > PluginPackageLimits.MAX_JSON_BYTES) {
            return PluginWidgetTreeResult.Err(PluginWidgetTreeError.INVALID_JSON, "json exceeds size limit")
        }
        val root = try {
            JSONTokener(json).nextValue()
        } catch (_: Exception) {
            return PluginWidgetTreeResult.Err(PluginWidgetTreeError.INVALID_JSON, "json is not well-formed")
        }
        if (root !is JSONObject) {
            return PluginWidgetTreeResult.Err(PluginWidgetTreeError.NOT_OBJECT, "root must be a JSON object")
        }
        return try {
            val ctx = Context()
            val title = readTitle(root)
            val items = readNodeArray(
                obj = root,
                name = "items",
                path = "items",
                depth = 1,
                ctx = ctx,
                code = PluginWidgetTreeError.BAD_ITEMS,
                allowEmpty = true,
            )
            PluginWidgetTreeResult.Ok(PluginWidgetTree(title, items))
        } catch (e: Reject) {
            PluginWidgetTreeResult.Err(e.code, e.detail)
        }
    }

    /** 解析期共享状态: 节点计数与 id 去重 */
    private class Context {
        var nodeCount = 0
        val ids = HashSet<String>()
    }

    private class Reject(val code: PluginWidgetTreeError, val detail: String) : Exception()

    /** 字段缺失或显式 null 一律视为缺失 */
    private fun field(obj: JSONObject, name: String): Any? {
        if (!obj.has(name)) return null
        val v: Any? = obj.opt(name)
        return if (v === JSONObject.NULL) null else v
    }

    private fun requireString(
        obj: JSONObject,
        name: String,
        path: String,
        code: PluginWidgetTreeError,
    ): String {
        val v = field(obj, name) ?: throw Reject(code, "$path.$name is missing")
        if (v !is String) throw Reject(code, "$path.$name must be a string")
        return v
    }

    private fun requireNumber(
        obj: JSONObject,
        name: String,
        path: String,
        code: PluginWidgetTreeError,
    ): Double {
        val v = field(obj, name) ?: throw Reject(code, "$path.$name is missing")
        if (v !is Number) throw Reject(code, "$path.$name must be a number")
        val d = v.toDouble()
        if (!d.isFinite()) throw Reject(code, "$path.$name must be a finite number")
        return d
    }

    private fun readTitle(obj: JSONObject): String? {
        val v = field(obj, "title") ?: return null
        if (v !is String) {
            throw Reject(PluginWidgetTreeError.BAD_TITLE, "title must be a string")
        }
        if (v.length > MAX_TITLE_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_TITLE, "title exceeds $MAX_TITLE_LENGTH chars")
        }
        return v
    }

    private fun readNodeArray(
        obj: JSONObject,
        name: String,
        path: String,
        depth: Int,
        ctx: Context,
        code: PluginWidgetTreeError,
        allowEmpty: Boolean,
    ): List<PluginWidgetNode> {
        val raw = field(obj, name) ?: throw Reject(code, "$path is missing")
        if (raw !is JSONArray) throw Reject(code, "$path must be an array")
        if (raw.length() == 0 && !allowEmpty) throw Reject(code, "$path must not be empty")
        val out = ArrayList<PluginWidgetNode>(raw.length())
        for (i in 0 until raw.length()) {
            out.add(readNode(raw.opt(i), "$path[$i]", depth, ctx))
        }
        return out
    }

    private fun readNode(raw: Any?, path: String, depth: Int, ctx: Context): PluginWidgetNode {
        if (raw !is JSONObject) {
            throw Reject(PluginWidgetTreeError.BAD_NODE, "$path must be a JSON object")
        }
        if (depth > MAX_DEPTH) {
            throw Reject(PluginWidgetTreeError.TOO_DEEP, "$path exceeds max depth $MAX_DEPTH")
        }
        ctx.nodeCount++
        if (ctx.nodeCount > MAX_NODES) {
            throw Reject(PluginWidgetTreeError.TOO_MANY_NODES, "more than $MAX_NODES nodes")
        }
        val typeRaw = field(raw, "type")
        val type = (typeRaw as? String)?.let { PluginWidgetType.fromWire(it) }
            ?: throw Reject(PluginWidgetTreeError.UNKNOWN_TYPE, "$path.type is unknown")
        return when (type) {
            PluginWidgetType.SECTION -> readSection(raw, path, depth, ctx)
            PluginWidgetType.TEXT -> readText(raw, path)
            PluginWidgetType.BUTTON -> readButton(raw, path, ctx)
            PluginWidgetType.SLIDER -> readSlider(raw, path, ctx)
            PluginWidgetType.TOGGLE -> readToggle(raw, path, ctx)
            PluginWidgetType.SELECT -> readSelect(raw, path, ctx)
            PluginWidgetType.COLOR -> readColor(raw, path, ctx)
            PluginWidgetType.SPACER -> readSpacer(raw, path)
        }
    }

    private fun readLabel(obj: JSONObject, path: String): String {
        val label = requireString(obj, "label", path, PluginWidgetTreeError.BAD_LABEL)
        if (label.isBlank()) {
            throw Reject(PluginWidgetTreeError.BAD_LABEL, "$path.label must not be blank")
        }
        if (label.length > MAX_LABEL_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_LABEL, "$path.label exceeds $MAX_LABEL_LENGTH chars")
        }
        return label
    }

    private fun readId(obj: JSONObject, path: String, ctx: Context): String {
        val id = requireString(obj, "id", path, PluginWidgetTreeError.BAD_ID)
        if (!PluginPathGuard.isValidParamKey(id)) {
            throw Reject(
                PluginWidgetTreeError.BAD_ID,
                "$path.id must be an ASCII identifier of at most $MAX_ID_LENGTH chars",
            )
        }
        if (!ctx.ids.add(id)) {
            throw Reject(PluginWidgetTreeError.DUPLICATE_ID, "id '$id' is used more than once")
        }
        return id
    }

    private fun readSection(obj: JSONObject, path: String, depth: Int, ctx: Context): PluginWidgetNode {
        val label = readLabel(obj, path)
        val items = readNodeArray(
            obj = obj,
            name = "items",
            path = "$path.items",
            depth = depth + 1,
            ctx = ctx,
            code = PluginWidgetTreeError.BAD_SECTION,
            allowEmpty = false,
        )
        return PluginWidgetSection(label, items)
    }

    private fun readText(obj: JSONObject, path: String): PluginWidgetNode {
        val label = readLabel(obj, path)
        val value = requireString(obj, "value", path, PluginWidgetTreeError.BAD_VALUE)
        if (value.length > MAX_TEXT_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.value exceeds $MAX_TEXT_LENGTH chars")
        }
        return PluginWidgetText(label, value)
    }

    private fun readButton(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readLabel(obj, path)
        return PluginWidgetButton(id, label)
    }

    private fun readSlider(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readLabel(obj, path)
        val min = requireNumber(obj, "min", path, PluginWidgetTreeError.BAD_VALUE)
        val max = requireNumber(obj, "max", path, PluginWidgetTreeError.BAD_VALUE)
        val step = requireNumber(obj, "step", path, PluginWidgetTreeError.BAD_VALUE)
        val value = requireNumber(obj, "value", path, PluginWidgetTreeError.BAD_VALUE)
        if (!(min < max)) {
            throw Reject(PluginWidgetTreeError.BAD_RANGE, "$path requires min < max")
        }
        if (!(step > 0.0)) {
            throw Reject(PluginWidgetTreeError.BAD_RANGE, "$path.step must be > 0")
        }
        if (value < min || value > max) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.value must be within [min, max]")
        }
        return PluginWidgetSlider(id, label, value, min, max, step)
    }

    private fun readToggle(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readLabel(obj, path)
        val raw = field(obj, "value") ?: throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.value is missing")
        if (raw !is Boolean) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.value must be a boolean")
        }
        return PluginWidgetToggle(id, label, raw)
    }

    private fun readSelect(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readLabel(obj, path)
        val raw = field(obj, "options")
            ?: throw Reject(PluginWidgetTreeError.BAD_OPTIONS, "$path.options is missing")
        if (raw !is JSONArray) {
            throw Reject(PluginWidgetTreeError.BAD_OPTIONS, "$path.options must be an array")
        }
        if (raw.length() < MIN_OPTIONS || raw.length() > MAX_OPTIONS) {
            throw Reject(
                PluginWidgetTreeError.BAD_OPTIONS,
                "$path.options must contain $MIN_OPTIONS..$MAX_OPTIONS entries",
            )
        }
        val options = ArrayList<String>(raw.length())
        for (i in 0 until raw.length()) {
            val o: Any? = raw.opt(i)
            if (o !is String) {
                throw Reject(PluginWidgetTreeError.BAD_OPTIONS, "$path.options[$i] must be a string")
            }
            if (o.isBlank()) {
                throw Reject(PluginWidgetTreeError.BAD_OPTIONS, "$path.options[$i] must not be blank")
            }
            if (o.length > MAX_OPTION_LENGTH) {
                throw Reject(
                    PluginWidgetTreeError.BAD_OPTIONS,
                    "$path.options[$i] exceeds $MAX_OPTION_LENGTH chars",
                )
            }
            options.add(o)
        }
        val index = readIndex(obj, "value", path, options.size)
        return PluginWidgetSelect(id, label, index, options)
    }

    /** 读取 0..size-1 的整数下标 (接受 JSON 里写成 1.0 的整数值, 拒绝 1.5 与字符串) */
    private fun readIndex(obj: JSONObject, name: String, path: String, size: Int): Int {
        val raw = field(obj, name) ?: throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.$name is missing")
        if (raw !is Number) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.$name must be an integer")
        }
        val d = raw.toDouble()
        if (!d.isFinite() || d != floor(d)) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.$name must be an integer")
        }
        if (d < 0.0 || d > (size - 1).toDouble()) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.$name must be within 0..${size - 1}")
        }
        return d.toInt()
    }

    private fun readColor(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readLabel(obj, path)
        val value = requireString(obj, "value", path, PluginWidgetTreeError.BAD_VALUE)
        if (!COLOR_PATTERN.matches(value)) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.value must match #RRGGBB")
        }
        return PluginWidgetColor(id, label, value)
    }

    /** spacer 不要求 label; 若显式给出则仍须是合法字符串 */
    private fun readSpacer(obj: JSONObject, path: String): PluginWidgetNode {
        val raw = field(obj, "label") ?: return PluginWidgetSpacer
        if (raw !is String) {
            throw Reject(PluginWidgetTreeError.BAD_LABEL, "$path.label must be a string")
        }
        if (raw.length > MAX_LABEL_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_LABEL, "$path.label exceeds $MAX_LABEL_LENGTH chars")
        }
        return PluginWidgetSpacer
    }
}
