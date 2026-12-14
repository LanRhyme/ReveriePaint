/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWidgetTree.kt - 插件自建面板/对话框的受限控件树协议与纯 Kotlin 校验器 (无 Android 依赖, 可 JVM 单测)
 *
 * 脚本返回的 JSON:
 * {"title":"可选标题","width":240,"items":[ ...21 种节点... ]}
 *
 * 支持 8 种基础组件 + 4 种布局容器 (row/column/grid/card) + 6 种扩展组件
 * (divider/input/progress/badge/tabs/swatches) + 1 种矢量/像素自绘交互组件 (canvas)
 * + 2 种通用原语: image (位图显示, 引用优先) 与 list (宿主虚拟化的可伸缩列表)。
 * 宿主只按本模型渲染; 任何违规一律报错, 不做隐式修正 (slider 值不钳制, 缺失 label 不回落)
 */
package com.reverie.paint.model.plugin

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.math.floor

/**
 * 协议支持的节点类型 (wire 名大小写敏感)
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
    ROW("row"),
    COLUMN("column"),
    GRID("grid"),
    CARD("card"),
    DIVIDER("divider"),
    INPUT("input"),
    PROGRESS("progress"),
    BADGE("badge"),
    TABS("tabs"),
    SWATCHES("swatches"),
    CANVAS("canvas"),
    IMAGE("image"),
    LIST("list"),
    STEPPER("stepper"),
    RANGE_SLIDER("range_slider"),
    CHIPS("chips"),
    DROPDOWN("dropdown"),
    COLLAPSIBLE("collapsible"),
    CALLOUT("callout"),
    STAT("stat"),
    KV("kv"),
    TEXTAREA("textarea"),
    ICON_BUTTON("icon_button"),
    CURVE("curve"),
    ANGLE("angle"),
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

/** 横向排列容器 */
data class PluginWidgetRow(
    val items: List<PluginWidgetNode>,
    val gap: Int = 6,
    val equal: Boolean = true,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.ROW
}

/** 纵向排列容器 */
data class PluginWidgetColumn(
    val items: List<PluginWidgetNode>,
    val gap: Int = 6,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.COLUMN
}

/** 等宽网格容器 */
data class PluginWidgetGrid(
    val columns: Int,
    val items: List<PluginWidgetNode>,
    val gap: Int = 6,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.GRID
}

/** 莫兰迪圆角分组卡片 */
data class PluginWidgetCard(
    val title: String?,
    val items: List<PluginWidgetNode>,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.CARD
}

/** 只读说明文本 */
data class PluginWidgetText(
    val label: String,
    val value: String,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.TEXT
}

/** 动作按钮 (无值); style 可选 default / primary / danger */
data class PluginWidgetButton(
    val id: String,
    val label: String,
    val style: String = "default",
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

/** 分隔线 (不需要 label) */
data object PluginWidgetDivider : PluginWidgetNode {
    override val type get() = PluginWidgetType.DIVIDER
}

/** 文本输入框 (回车或点确认提交新字符串) */
data class PluginWidgetInput(
    val id: String,
    val label: String,
    val value: String,
    val placeholder: String = "",
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.INPUT
}

/** 只读进度条: value ∈ [0.0, 1.0] */
data class PluginWidgetProgress(
    val label: String,
    val value: Double,
    val valueText: String? = null,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.PROGRESS
}

/** 状态徽标: tone ∈ neutral / accent / warning / error */
data class PluginWidgetBadge(
    val label: String,
    val value: String,
    val tone: String = "accent",
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.BADGE
}

/** 分段页签切换: value 为 options 下标 */
data class PluginWidgetTabs(
    val id: String,
    val options: List<String>,
    val value: Int,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.TABS
}

/** 紧凑色卡网格: colors 形如 #RRGGBB */
data class PluginWidgetSwatches(
    val id: String,
    val label: String?,
    val colors: List<String>,
    val selected: Int? = null,
    val columns: Int = 6,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.SWATCHES
}

/** 自绘矢量指令 (坐标默认相对画布 0..1 归一化或逻辑像素? 约定为逻辑 dp, 与 width/height 同一坐标系) */
sealed interface PluginDrawCommand {
    data class Rect(
        val x: Double,
        val y: Double,
        val w: Double,
        val h: Double,
        val color: String,
        val fill: Boolean = true,
        val strokeWidth: Double = 1.5,
        val radius: Double = 0.0,
    ) : PluginDrawCommand

    data class Circle(
        val cx: Double,
        val cy: Double,
        val r: Double,
        val color: String,
        val fill: Boolean = true,
        val strokeWidth: Double = 1.5,
    ) : PluginDrawCommand

    data class Line(
        val x1: Double,
        val y1: Double,
        val x2: Double,
        val y2: Double,
        val color: String,
        val strokeWidth: Double = 1.5,
    ) : PluginDrawCommand

    data class Path(
        val points: List<Pair<Double, Double>>,
        val color: String,
        val fill: Boolean = false,
        val closed: Boolean = false,
        val strokeWidth: Double = 1.5,
    ) : PluginDrawCommand

    data class Arc(
        val cx: Double,
        val cy: Double,
        val r: Double,
        val startAngle: Double,
        val sweepAngle: Double,
        val color: String,
        val fill: Boolean = false,
        val strokeWidth: Double = 2.0,
    ) : PluginDrawCommand

    data class GradientRect(
        val x: Double,
        val y: Double,
        val w: Double,
        val h: Double,
        val colors: List<String>,
        val angle: Double = 0.0,
        val radius: Double = 0.0,
    ) : PluginDrawCommand

    data class Text(
        val x: Double,
        val y: Double,
        val text: String,
        val color: String,
        val size: Double = 11.0,
        val align: String = "left",
    ) : PluginDrawCommand
}

/** 自绘交互画布 (支持矢量指令 + RGBA8888 像素缓冲 + 点击/拖拽回调) */
data class PluginWidgetCanvas(
    val id: String?,
    val label: String?,
    val width: Int?,
    val height: Int,
    val background: String?,
    val commands: List<PluginDrawCommand>,
    val pixelWidth: Int? = null,
    val pixelHeight: Int? = null,
    val pixelsBase64: String? = null,
    val liveDrag: Boolean = false,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.CANVAS
}

/**
 * 位图来源: **只允许插件自己的命名空间** —— 工作区条目 / 包内相对路径 / 小图内联兜底。
 * 绝不接受任意文件系统路径或 URI; 解析期就按各自白名单校验, 解析失败一律走错误路径。
 */
sealed interface PluginImageSource {
    /**
     * 插件私有工作区条目 (workspace.* 落盘的大块字节)。
     *
     * [rev] 是缓存代号: 同一 key 的字节被覆盖后必须换 rev, 否则宿主继续复用旧位图。
     */
    data class Workspace(val key: String, val rev: String?) : PluginImageSource

    /** 插件包内相对路径 (经 [PluginPathGuard] 校验, 禁止绝对路径 / .. / 隐藏段) */
    data class Package(val path: String, val rev: String?) : PluginImageSource

    /** 内联 base64 小图兜底 (解码后 ≤ [PluginWidgetTreeParser.MAX_IMAGE_INLINE_BYTES]) */
    data class Inline(val dataBase64: String) : PluginImageSource
}

/**
 * 位图显示 (只读, 无交互)。
 *
 * 引用优先: 512KB 的树 JSON 只塞得下一张满规格位图, 所以大图必须走 workspace / package 引用。
 * [fit] ∈ contain / cover / fill; [width] 缺省时铺满可用宽度; [radius] 为圆角 (dp)。
 */
data class PluginWidgetImage(
    val label: String?,
    val width: Int?,
    val height: Int,
    val fit: String,
    val radius: Int,
    val source: PluginImageSource,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.IMAGE
}

/**
 * 列表项: [key] 可选 (缺省按序号生成), 同一列表内 key 必须唯一; [nodes] 必须非空。
 *
 * 列表项内容仍有独立节点预算与深度约束 (深度从项根重新计 1), 且不允许再嵌 list。
 */
data class PluginWidgetListItem(
    val key: String?,
    val nodes: List<PluginWidgetNode>,
)

/**
 * 可伸缩列表 (宿主侧 LazyColumn 虚拟化, 只有视口内的项会被组合)。
 *
 * 列表项**不计入整树 MAX_NODES**, 改用独立预算: 单项 ≤ MAX_LIST_ITEM_NODES、
 * 单列表 ≤ MAX_LIST_ITEMS、整树所有列表项合计 ≤ MAX_LIST_TOTAL_NODES。
 */
data class PluginWidgetList(
    val label: String?,
    val height: Int,
    val gap: Int,
    val items: List<PluginWidgetListItem>,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.LIST
}

/**
 * 控件树 (顶层 title / width / collapsedStatus 可选, items 允许为空数组)
 */
data class PluginWidgetTree(
    val title: String?,
    val items: List<PluginWidgetNode>,
    val width: Int? = null,
    val collapsedStatus: PluginPanelCollapsedStatus? = null,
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
    BAD_LAYOUT,
    BAD_CANVAS,
    BAD_IMAGE,
    BAD_LIST,
}

sealed interface PluginWidgetTreeResult {
    data class Ok(val tree: PluginWidgetTree) : PluginWidgetTreeResult
    data class Err(val code: PluginWidgetTreeError, val detail: String = "") : PluginWidgetTreeResult
}

/**
 * 受限控件树解析器
 */
object PluginWidgetTreeParser {

    /** 控件树 JSON 上限 (含自绘像素 base64 缓冲) */
    const val MAX_TREE_JSON_BYTES = 512 * 1024

    /** 节点总数上限 (含嵌套) */
    const val MAX_NODES = 64

    /** 嵌套深度上限 (顶层 items 深度为 1) */
    const val MAX_DEPTH = 4

    const val MIN_TREE_WIDTH = 160
    const val MAX_TREE_WIDTH = 420

    const val MAX_TITLE_LENGTH = 60
    const val MAX_ID_LENGTH = 64
    const val MAX_LABEL_LENGTH = 100
    const val MAX_TEXT_LENGTH = 500
    const val MAX_INPUT_LENGTH = 200
    const val MAX_BADGE_VALUE_LENGTH = 100
    const val MAX_VALUE_TEXT_LENGTH = 40
    const val MIN_OPTIONS = 1
    const val MAX_OPTIONS = 16
    const val MAX_OPTION_LENGTH = 60
    const val MAX_DROPDOWN_OPTIONS = 32
    const val MAX_UNIT_LENGTH = 12
    const val MAX_KV_ITEMS = 16
    const val MAX_KV_VALUE_LENGTH = 200
    const val MAX_TEXTAREA_LENGTH = 2000
    const val MIN_CURVE_POINTS = 2
    const val MAX_CURVE_POINTS = 12
    const val MIN_TABS = 2
    const val MAX_TABS = 6
    const val MAX_TAB_LENGTH = 30
    const val MIN_SWATCHES = 1
    const val MAX_SWATCHES = 24
    const val MAX_CANVAS_COMMANDS = 128
    const val MAX_CANVAS_PIXELS = 65_536
    const val MAX_CANVAS_PIXEL_EDGE = 256
    const val MAX_PATH_POINTS = 64
    const val MAX_CANVAS_TEXT_LENGTH = 64

    // ---- image 节点 ----

    /** 显示边长范围 (dp) */
    const val MIN_IMAGE_EDGE = 16
    const val MAX_IMAGE_EDGE = 360

    /** 圆角上限 (dp) */
    const val MAX_IMAGE_RADIUS = 24

    /** 内联 base64 解码后字节上限 (只作小图兜底; 再大就必须走 workspace / package 引用) */
    const val MAX_IMAGE_INLINE_BYTES = 64 * 1024

    /** 引用来源 (workspace 条目 / 包内文件) 单次读取的字节上限 */
    const val MAX_IMAGE_SOURCE_BYTES = 4L * 1024 * 1024

    /** 引用来源的像素总量上限 (只读边界, 不整体解码; 超出即报错) */
    const val MAX_IMAGE_SOURCE_PIXELS = 4096L * 4096L

    /** 解码后位图像素上限 (按显示尺寸降采样后仍超限即报错) */
    const val MAX_IMAGE_PIXELS = 1024L * 1024L

    /** 引用身份 (workspace key / 包内路径) 长度上限 */
    const val MAX_IMAGE_REF_LENGTH = 128

    /** 缓存代号长度上限 */
    const val MAX_IMAGE_REV_LENGTH = 64

    // ---- list 节点 ----

    /** 列表视口高度范围 (dp) */
    const val MIN_LIST_HEIGHT = 60
    const val MAX_LIST_HEIGHT = 480

    /** 单个列表的项数上限 */
    const val MAX_LIST_ITEMS = 200

    /** 单个列表项内的节点数上限 */
    const val MAX_LIST_ITEM_NODES = 12

    /** 整棵树所有列表项的节点合计上限 (防"多列表 × 多项"把解析与组合拖垮) */
    const val MAX_LIST_TOTAL_NODES = 1600

    /** 列表项 key 长度上限 */
    const val MAX_LIST_KEY_LENGTH = 64

    private val COLOR_RGB_PATTERN = Regex("^#[0-9a-fA-F]{6}$")
    private val COLOR_HEX_PATTERN = Regex("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
    private val BUTTON_STYLES = setOf("default", "primary", "danger")
    private val BADGE_TONES = setOf("neutral", "accent", "warning", "error")
    private val CALLOUT_TONES = setOf("info", "success", "warning", "error")
    private val STAT_TONES = setOf("neutral", "accent", "success", "warning", "error")
    private val BUILTIN_ICON_PATTERN = Regex("^[a-z0-9_]{1,48}$")
    private val TEXT_ALIGNS = setOf("left", "center", "right")
    private val IMAGE_FITS = setOf("contain", "cover", "fill")
    private val IMAGE_REV_PATTERN = Regex("^[A-Za-z0-9._-]{1,$MAX_IMAGE_REV_LENGTH}$")
    private val LIST_KEY_PATTERN = Regex("^[A-Za-z0-9._:-]{1,$MAX_LIST_KEY_LENGTH}$")

    fun parse(json: String): PluginWidgetTreeResult {
        if (json.length > MAX_TREE_JSON_BYTES) {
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
            val title = readTitle(root, "title", PluginWidgetTreeError.BAD_TITLE)
            val width = readOptionalIntRange(
                obj = root,
                name = "width",
                path = "width",
                min = MIN_TREE_WIDTH,
                max = MAX_TREE_WIDTH,
                code = PluginWidgetTreeError.BAD_LAYOUT,
            )
            val items = readNodeArray(
                obj = root,
                name = "items",
                path = "items",
                depth = 1,
                ctx = ctx,
                code = PluginWidgetTreeError.BAD_ITEMS,
                allowEmpty = true,
            )
            val collapsedStatus = readCollapsedStatus(root)
            PluginWidgetTreeResult.Ok(PluginWidgetTree(title, items, width, collapsedStatus))
        } catch (e: Reject) {
            PluginWidgetTreeResult.Err(e.code, e.detail)
        }
    }

    /** 供动态图标渲染器等复用 draw commands 校验 */
    fun parseDrawCommandsJson(arr: JSONArray, maxCommands: Int = MAX_CANVAS_COMMANDS): List<PluginDrawCommand>? {
        if (arr.length() > maxCommands) return null
        return try {
            val out = ArrayList<PluginDrawCommand>(arr.length())
            for (i in 0 until arr.length()) {
                out.add(readDrawCommand(arr.opt(i), "commands[$i]"))
            }
            out
        } catch (_: Reject) {
            null
        }
    }

    private fun readCollapsedStatus(root: JSONObject): PluginPanelCollapsedStatus? {
        val raw = field(root, "collapsedStatus") ?: return null
        if (raw !is JSONObject) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "collapsedStatus must be a JSON object")
        }
        return when (val r = PluginPanelCollapsedStatusParser.parse(raw)) {
            is PluginPanelStatusResult.Ok -> r.status
            is PluginPanelStatusResult.Err -> throw Reject(PluginWidgetTreeError.BAD_VALUE, "collapsedStatus: ${r.message}")
        }
    }

    /** 解析期共享状态: 节点计数与 id 去重 */
    private class Context {
        var nodeCount = 0

        /** 当前列表项已用节点数 (每项开始前清零) */
        var itemNodes = 0

        /** 整棵树所有列表项的节点合计 */
        var listItemNodes = 0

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

    private fun optionalString(
        obj: JSONObject,
        name: String,
        path: String,
        code: PluginWidgetTreeError,
    ): String? {
        val v = field(obj, name) ?: return null
        if (v !is String) throw Reject(code, "$path.$name must be a string")
        return v
    }

    private fun optionalBoolean(
        obj: JSONObject,
        name: String,
        path: String,
        default: Boolean,
        code: PluginWidgetTreeError,
    ): Boolean {
        val v = field(obj, name) ?: return default
        if (v !is Boolean) throw Reject(code, "$path.$name must be a boolean")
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

    private fun optionalNumber(
        obj: JSONObject,
        name: String,
        path: String,
        default: Double,
        code: PluginWidgetTreeError,
    ): Double {
        val v = field(obj, name) ?: return default
        if (v !is Number) throw Reject(code, "$path.$name must be a number")
        val d = v.toDouble()
        if (!d.isFinite()) throw Reject(code, "$path.$name must be a finite number")
        return d
    }

    private fun readIntRange(
        obj: JSONObject,
        name: String,
        path: String,
        min: Int,
        max: Int,
        code: PluginWidgetTreeError,
    ): Int {
        val raw = field(obj, name) ?: throw Reject(code, "$path.$name is missing")
        return parseIntInRange(raw, "$path.$name", min, max, code)
    }

    private fun readOptionalIntRange(
        obj: JSONObject,
        name: String,
        path: String,
        min: Int,
        max: Int,
        code: PluginWidgetTreeError,
    ): Int? {
        val raw = field(obj, name) ?: return null
        return parseIntInRange(raw, path, min, max, code)
    }

    private fun parseIntInRange(
        raw: Any,
        label: String,
        min: Int,
        max: Int,
        code: PluginWidgetTreeError,
    ): Int {
        if (raw !is Number) throw Reject(code, "$label must be an integer")
        val d = raw.toDouble()
        if (!d.isFinite() || d != floor(d)) throw Reject(code, "$label must be an integer")
        if (d < min.toDouble() || d > max.toDouble()) {
            throw Reject(code, "$label must be within $min..$max")
        }
        return d.toInt()
    }

    private fun readTitle(obj: JSONObject, key: String, code: PluginWidgetTreeError): String? {
        val v = field(obj, key) ?: return null
        if (v !is String) {
            throw Reject(code, "$key must be a string")
        }
        if (v.length > MAX_TITLE_LENGTH) {
            throw Reject(code, "$key exceeds $MAX_TITLE_LENGTH chars")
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
        inItem: Boolean = false,
    ): List<PluginWidgetNode> {
        val raw = field(obj, name) ?: throw Reject(code, "$path is missing")
        if (raw !is JSONArray) throw Reject(code, "$path must be an array")
        if (raw.length() == 0 && !allowEmpty) throw Reject(code, "$path must not be empty")
        val out = ArrayList<PluginWidgetNode>(raw.length())
        for (i in 0 until raw.length()) {
            out.add(readNode(raw.opt(i), "$path[$i]", depth, ctx, inItem))
        }
        return out
    }

    private fun readNode(
        raw: Any?,
        path: String,
        depth: Int,
        ctx: Context,
        inItem: Boolean = false,
    ): PluginWidgetNode {
        if (raw !is JSONObject) {
            throw Reject(PluginWidgetTreeError.BAD_NODE, "$path must be a JSON object")
        }
        if (depth > MAX_DEPTH) {
            throw Reject(PluginWidgetTreeError.TOO_DEEP, "$path exceeds max depth $MAX_DEPTH")
        }
        if (inItem) {
            // 列表项走独立预算, 不占用整树 MAX_NODES
            ctx.itemNodes++
            ctx.listItemNodes++
            if (ctx.itemNodes > MAX_LIST_ITEM_NODES) {
                throw Reject(
                    PluginWidgetTreeError.TOO_MANY_NODES,
                    "$path exceeds $MAX_LIST_ITEM_NODES nodes per list item",
                )
            }
            if (ctx.listItemNodes > MAX_LIST_TOTAL_NODES) {
                throw Reject(
                    PluginWidgetTreeError.TOO_MANY_NODES,
                    "more than $MAX_LIST_TOTAL_NODES list item nodes",
                )
            }
        } else {
            ctx.nodeCount++
            if (ctx.nodeCount > MAX_NODES) {
                throw Reject(PluginWidgetTreeError.TOO_MANY_NODES, "more than $MAX_NODES nodes")
            }
        }
        val typeRaw = field(raw, "type")
        val type = (typeRaw as? String)?.let { PluginWidgetType.fromWire(it) }
            ?: throw Reject(PluginWidgetTreeError.UNKNOWN_TYPE, "$path.type is unknown")
        return when (type) {
            PluginWidgetType.SECTION -> readSection(raw, path, depth, ctx, inItem)
            PluginWidgetType.TEXT -> readText(raw, path)
            PluginWidgetType.BUTTON -> readButton(raw, path, ctx)
            PluginWidgetType.SLIDER -> readSlider(raw, path, ctx)
            PluginWidgetType.TOGGLE -> readToggle(raw, path, ctx)
            PluginWidgetType.SELECT -> readSelect(raw, path, ctx)
            PluginWidgetType.COLOR -> readColor(raw, path, ctx)
            PluginWidgetType.SPACER -> readNoArgNode(raw, path, PluginWidgetSpacer)
            PluginWidgetType.ROW -> readRow(raw, path, depth, ctx, inItem)
            PluginWidgetType.COLUMN -> readColumn(raw, path, depth, ctx, inItem)
            PluginWidgetType.GRID -> readGrid(raw, path, depth, ctx, inItem)
            PluginWidgetType.CARD -> readCard(raw, path, depth, ctx, inItem)
            PluginWidgetType.DIVIDER -> readNoArgNode(raw, path, PluginWidgetDivider)
            PluginWidgetType.INPUT -> readInput(raw, path, ctx)
            PluginWidgetType.PROGRESS -> readProgress(raw, path)
            PluginWidgetType.BADGE -> readBadge(raw, path)
            PluginWidgetType.TABS -> readTabs(raw, path, ctx)
            PluginWidgetType.SWATCHES -> readSwatches(raw, path, ctx)
            PluginWidgetType.CANVAS -> readCanvas(raw, path, ctx)
            PluginWidgetType.IMAGE -> readImage(raw, path)
            PluginWidgetType.LIST -> readList(raw, path, ctx, inItem)
            PluginWidgetType.STEPPER -> readStepper(raw, path, ctx)
            PluginWidgetType.RANGE_SLIDER -> readRangeSlider(raw, path, ctx)
            PluginWidgetType.CHIPS -> readChips(raw, path, ctx)
            PluginWidgetType.DROPDOWN -> readDropdown(raw, path, ctx)
            PluginWidgetType.COLLAPSIBLE -> readCollapsible(raw, path, depth, ctx, inItem)
            PluginWidgetType.CALLOUT -> readCallout(raw, path)
            PluginWidgetType.STAT -> readStat(raw, path)
            PluginWidgetType.KV -> readKv(raw, path)
            PluginWidgetType.TEXTAREA -> readTextarea(raw, path, ctx)
            PluginWidgetType.ICON_BUTTON -> readIconButton(raw, path, ctx)
            PluginWidgetType.CURVE -> readCurve(raw, path, ctx)
            PluginWidgetType.ANGLE -> readAngle(raw, path, ctx)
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

    private fun readOptionalLabel(obj: JSONObject, path: String): String? {
        val raw = field(obj, "label") ?: return null
        if (raw !is String) {
            throw Reject(PluginWidgetTreeError.BAD_LABEL, "$path.label must be a string")
        }
        if (raw.isBlank()) {
            throw Reject(PluginWidgetTreeError.BAD_LABEL, "$path.label must not be blank")
        }
        if (raw.length > MAX_LABEL_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_LABEL, "$path.label exceeds $MAX_LABEL_LENGTH chars")
        }
        return raw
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

    private fun readSection(
        obj: JSONObject,
        path: String,
        depth: Int,
        ctx: Context,
        inItem: Boolean,
    ): PluginWidgetNode {
        val label = readLabel(obj, path)
        val items = readNodeArray(
            obj = obj,
            name = "items",
            path = "$path.items",
            depth = depth + 1,
            ctx = ctx,
            code = PluginWidgetTreeError.BAD_SECTION,
            allowEmpty = false,
            inItem = inItem,
        )
        return PluginWidgetSection(label, items)
    }

    private fun readRow(
        obj: JSONObject,
        path: String,
        depth: Int,
        ctx: Context,
        inItem: Boolean,
    ): PluginWidgetNode {
        val gap = readOptionalIntRange(obj, "gap", "$path.gap", 0, 24, PluginWidgetTreeError.BAD_LAYOUT) ?: 6
        val equal = optionalBoolean(obj, "equal", path, true, PluginWidgetTreeError.BAD_LAYOUT)
        val items = readNodeArray(
            obj = obj,
            name = "items",
            path = "$path.items",
            depth = depth + 1,
            ctx = ctx,
            code = PluginWidgetTreeError.BAD_LAYOUT,
            allowEmpty = false,
            inItem = inItem,
        )
        return PluginWidgetRow(items, gap, equal)
    }

    private fun readColumn(
        obj: JSONObject,
        path: String,
        depth: Int,
        ctx: Context,
        inItem: Boolean,
    ): PluginWidgetNode {
        val gap = readOptionalIntRange(obj, "gap", "$path.gap", 0, 24, PluginWidgetTreeError.BAD_LAYOUT) ?: 6
        val items = readNodeArray(
            obj = obj,
            name = "items",
            path = "$path.items",
            depth = depth + 1,
            ctx = ctx,
            code = PluginWidgetTreeError.BAD_LAYOUT,
            allowEmpty = false,
            inItem = inItem,
        )
        return PluginWidgetColumn(items, gap)
    }

    private fun readGrid(
        obj: JSONObject,
        path: String,
        depth: Int,
        ctx: Context,
        inItem: Boolean,
    ): PluginWidgetNode {
        val columns = readIntRange(obj, "columns", path, 2, 6, PluginWidgetTreeError.BAD_LAYOUT)
        val gap = readOptionalIntRange(obj, "gap", "$path.gap", 0, 24, PluginWidgetTreeError.BAD_LAYOUT) ?: 6
        val items = readNodeArray(
            obj = obj,
            name = "items",
            path = "$path.items",
            depth = depth + 1,
            ctx = ctx,
            code = PluginWidgetTreeError.BAD_LAYOUT,
            allowEmpty = false,
            inItem = inItem,
        )
        return PluginWidgetGrid(columns, items, gap)
    }

    private fun readCard(
        obj: JSONObject,
        path: String,
        depth: Int,
        ctx: Context,
        inItem: Boolean,
    ): PluginWidgetNode {
        val title = readTitle(obj, "title", PluginWidgetTreeError.BAD_TITLE)
        val items = readNodeArray(
            obj = obj,
            name = "items",
            path = "$path.items",
            depth = depth + 1,
            ctx = ctx,
            code = PluginWidgetTreeError.BAD_LAYOUT,
            allowEmpty = false,
            inItem = inItem,
        )
        return PluginWidgetCard(title, items)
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
        val style = optionalString(obj, "style", path, PluginWidgetTreeError.BAD_VALUE) ?: "default"
        if (style !in BUTTON_STYLES) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.style must be default, primary, or danger")
        }
        return PluginWidgetButton(id, label, style)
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

    private fun readStringOptions(
        obj: JSONObject,
        path: String,
        minCount: Int,
        maxCount: Int,
        maxLen: Int,
    ): List<String> {
        val raw = field(obj, "options")
            ?: throw Reject(PluginWidgetTreeError.BAD_OPTIONS, "$path.options is missing")
        if (raw !is JSONArray) {
            throw Reject(PluginWidgetTreeError.BAD_OPTIONS, "$path.options must be an array")
        }
        if (raw.length() < minCount || raw.length() > maxCount) {
            throw Reject(
                PluginWidgetTreeError.BAD_OPTIONS,
                "$path.options must contain $minCount..$maxCount entries",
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
            if (o.length > maxLen) {
                throw Reject(
                    PluginWidgetTreeError.BAD_OPTIONS,
                    "$path.options[$i] exceeds $maxLen chars",
                )
            }
            options.add(o)
        }
        return options
    }

    private fun readSelect(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readLabel(obj, path)
        val options = readStringOptions(obj, path, MIN_OPTIONS, MAX_OPTIONS, MAX_OPTION_LENGTH)
        val index = readIndex(obj, "value", path, options.size)
        return PluginWidgetSelect(id, label, index, options)
    }

    private fun readTabs(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val options = readStringOptions(obj, path, MIN_TABS, MAX_TABS, MAX_TAB_LENGTH)
        val index = readIndex(obj, "value", path, options.size)
        return PluginWidgetTabs(id, options, index)
    }

    /** 读取 0..size-1 的整数下标 (接受 JSON 里写成 1.0 的整数值, 拒绝 1.5 与字符串) */
    private fun readIndex(obj: JSONObject, name: String, path: String, size: Int): Int {
        val raw = field(obj, name) ?: throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.$name is missing")
        return parseIntInRange(raw, "$path.$name", 0, size - 1, PluginWidgetTreeError.BAD_VALUE)
    }

    private fun readColor(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readLabel(obj, path)
        val value = requireString(obj, "value", path, PluginWidgetTreeError.BAD_VALUE)
        if (!COLOR_RGB_PATTERN.matches(value)) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.value must match #RRGGBB")
        }
        return PluginWidgetColor(id, label, value)
    }

    private fun readInput(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readLabel(obj, path)
        val value = requireString(obj, "value", path, PluginWidgetTreeError.BAD_VALUE)
        if (value.length > MAX_INPUT_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.value exceeds $MAX_INPUT_LENGTH chars")
        }
        val placeholder = optionalString(obj, "placeholder", path, PluginWidgetTreeError.BAD_VALUE) ?: ""
        if (placeholder.length > MAX_LABEL_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.placeholder exceeds $MAX_LABEL_LENGTH chars")
        }
        return PluginWidgetInput(id, label, value, placeholder)
    }

    private fun readProgress(obj: JSONObject, path: String): PluginWidgetNode {
        val label = readLabel(obj, path)
        val value = requireNumber(obj, "value", path, PluginWidgetTreeError.BAD_VALUE)
        if (value < 0.0 || value > 1.0) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.value must be within [0, 1]")
        }
        val valueText = optionalString(obj, "valueText", path, PluginWidgetTreeError.BAD_VALUE)
        if (valueText != null && valueText.length > MAX_VALUE_TEXT_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.valueText exceeds $MAX_VALUE_TEXT_LENGTH chars")
        }
        return PluginWidgetProgress(label, value, valueText)
    }

    private fun readBadge(obj: JSONObject, path: String): PluginWidgetNode {
        val label = readLabel(obj, path)
        val value = requireString(obj, "value", path, PluginWidgetTreeError.BAD_VALUE)
        if (value.length > MAX_BADGE_VALUE_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.value exceeds $MAX_BADGE_VALUE_LENGTH chars")
        }
        val tone = optionalString(obj, "tone", path, PluginWidgetTreeError.BAD_VALUE) ?: "accent"
        if (tone !in BADGE_TONES) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.tone must be neutral, accent, warning, or error")
        }
        return PluginWidgetBadge(label, value, tone)
    }

    private fun readSwatches(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readOptionalLabel(obj, path)
        val raw = field(obj, "colors")
            ?: throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.colors is missing")
        if (raw !is JSONArray) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.colors must be an array")
        }
        if (raw.length() < MIN_SWATCHES || raw.length() > MAX_SWATCHES) {
            throw Reject(
                PluginWidgetTreeError.BAD_VALUE,
                "$path.colors must contain $MIN_SWATCHES..$MAX_SWATCHES entries",
            )
        }
        val colors = ArrayList<String>(raw.length())
        for (i in 0 until raw.length()) {
            val c = raw.opt(i)
            if (c !is String || !COLOR_RGB_PATTERN.matches(c)) {
                throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.colors[$i] must match #RRGGBB")
            }
            colors.add(c)
        }
        val selected = field(obj, "selected")?.let { rawSel ->
            parseIntInRange(rawSel, "$path.selected", 0, colors.size - 1, PluginWidgetTreeError.BAD_VALUE)
        }
        val columns = readOptionalIntRange(obj, "columns", "$path.columns", 2, 8, PluginWidgetTreeError.BAD_LAYOUT) ?: 6
        return PluginWidgetSwatches(id, label, colors, selected, columns)
    }

    private fun readCanvas(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = if (field(obj, "id") != null) readId(obj, path, ctx) else null
        val label = readOptionalLabel(obj, path)
        val width = readOptionalIntRange(obj, "width", "$path.width", 40, 320, PluginWidgetTreeError.BAD_CANVAS)
        val height = readIntRange(obj, "height", path, 24, 260, PluginWidgetTreeError.BAD_CANVAS)
        val bg = optionalString(obj, "background", path, PluginWidgetTreeError.BAD_CANVAS)?.also {
            if (!COLOR_HEX_PATTERN.matches(it)) {
                throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.background must be #RRGGBB or #AARRGGBB")
            }
        }
        val liveDrag = optionalBoolean(obj, "liveDrag", path, false, PluginWidgetTreeError.BAD_CANVAS)

        val commands = ArrayList<PluginDrawCommand>()
        val rawCmds = field(obj, "commands")
        if (rawCmds != null) {
            if (rawCmds !is JSONArray) {
                throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.commands must be an array")
            }
            if (rawCmds.length() > MAX_CANVAS_COMMANDS) {
                throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.commands exceeds $MAX_CANVAS_COMMANDS")
            }
            for (i in 0 until rawCmds.length()) {
                commands.add(readDrawCommand(rawCmds.opt(i), "$path.commands[$i]"))
            }
        }

        val pwRaw = field(obj, "pixelWidth")
        val phRaw = field(obj, "pixelHeight")
        val pbRaw = field(obj, "pixelsBase64")
        val presentCount = listOf(pwRaw, phRaw, pbRaw).count { it != null }
        var pixelWidth: Int? = null
        var pixelHeight: Int? = null
        var pixelsBase64: String? = null
        if (presentCount != 0) {
            if (presentCount != 3) {
                throw Reject(
                    PluginWidgetTreeError.BAD_CANVAS,
                    "$path requires pixelWidth, pixelHeight, and pixelsBase64 together",
                )
            }
            pixelWidth = parseIntInRange(pwRaw!!, "$path.pixelWidth", 1, MAX_CANVAS_PIXEL_EDGE, PluginWidgetTreeError.BAD_CANVAS)
            pixelHeight = parseIntInRange(phRaw!!, "$path.pixelHeight", 1, MAX_CANVAS_PIXEL_EDGE, PluginWidgetTreeError.BAD_CANVAS)
            if (pixelWidth * pixelHeight > MAX_CANVAS_PIXELS) {
                throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path pixel buffer exceeds $MAX_CANVAS_PIXELS pixels")
            }
            if (pbRaw !is String) {
                throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.pixelsBase64 must be a string")
            }
            val decodedBytes = measureBase64ByteLength(pbRaw)
            val expectedBytes = pixelWidth * pixelHeight * 4
            if (decodedBytes != expectedBytes) {
                throw Reject(
                    PluginWidgetTreeError.BAD_CANVAS,
                    "$path.pixelsBase64 decoded size ($decodedBytes) != $expectedBytes",
                )
            }
            pixelsBase64 = pbRaw
        }

        return PluginWidgetCanvas(
            id = id,
            label = label,
            width = width,
            height = height,
            background = bg,
            commands = commands,
            pixelWidth = pixelWidth,
            pixelHeight = pixelHeight,
            pixelsBase64 = pixelsBase64,
            liveDrag = liveDrag,
        )
    }

    /**
     * image 节点: 引用优先 (workspace / package), 内联只作小图兜底。
     *
     * wire: {"type":"image","label":"可选","width":120,"height":90,"fit":"contain","radius":6,
     *        "src":{"kind":"workspace","key":"previews/a.png","rev":"v3"}}
     * src.kind ∈ workspace(key) / package(path) / inline(data)
     */
    private fun readImage(obj: JSONObject, path: String): PluginWidgetNode {
        val label = readOptionalLabel(obj, path)
        val width = readOptionalIntRange(
            obj = obj,
            name = "width",
            path = "$path.width",
            min = MIN_IMAGE_EDGE,
            max = MAX_IMAGE_EDGE,
            code = PluginWidgetTreeError.BAD_IMAGE,
        )
        val height = readIntRange(
            obj = obj,
            name = "height",
            path = path,
            min = MIN_IMAGE_EDGE,
            max = MAX_IMAGE_EDGE,
            code = PluginWidgetTreeError.BAD_IMAGE,
        )
        val fit = optionalString(obj, "fit", path, PluginWidgetTreeError.BAD_IMAGE) ?: "contain"
        if (fit !in IMAGE_FITS) {
            throw Reject(PluginWidgetTreeError.BAD_IMAGE, "$path.fit must be contain, cover, or fill")
        }
        val radius = readOptionalIntRange(
            obj = obj,
            name = "radius",
            path = "$path.radius",
            min = 0,
            max = MAX_IMAGE_RADIUS,
            code = PluginWidgetTreeError.BAD_IMAGE,
        ) ?: 0

        val srcRaw = field(obj, "src") ?: throw Reject(PluginWidgetTreeError.BAD_IMAGE, "$path.src is missing")
        if (srcRaw !is JSONObject) {
            throw Reject(PluginWidgetTreeError.BAD_IMAGE, "$path.src must be a JSON object")
        }
        val srcPath = "$path.src"
        val kind = requireString(srcRaw, "kind", srcPath, PluginWidgetTreeError.BAD_IMAGE)
        val rev = optionalString(srcRaw, "rev", srcPath, PluginWidgetTreeError.BAD_IMAGE)?.also {
            if (!IMAGE_REV_PATTERN.matches(it)) {
                throw Reject(
                    PluginWidgetTreeError.BAD_IMAGE,
                    "$srcPath.rev must be 1..$MAX_IMAGE_REV_LENGTH chars of [A-Za-z0-9._-]",
                )
            }
        }
        val source = when (kind) {
            "workspace" -> {
                val key = requireString(srcRaw, "key", srcPath, PluginWidgetTreeError.BAD_IMAGE)
                if (!isValidWorkspaceImageKey(key)) {
                    throw Reject(PluginWidgetTreeError.BAD_IMAGE, "$srcPath.key is not a valid workspace key")
                }
                PluginImageSource.Workspace(key, rev)
            }

            "package" -> {
                val entry = requireString(srcRaw, "path", srcPath, PluginWidgetTreeError.BAD_IMAGE)
                if (!PluginPathGuard.isSafeRelativePath(entry)) {
                    throw Reject(PluginWidgetTreeError.BAD_IMAGE, "$srcPath.path is not a safe package-relative path")
                }
                PluginImageSource.Package(entry, rev)
            }

            "inline" -> {
                if (rev != null) {
                    throw Reject(PluginWidgetTreeError.BAD_IMAGE, "$srcPath.rev is not allowed for inline images")
                }
                val data = requireString(srcRaw, "data", srcPath, PluginWidgetTreeError.BAD_IMAGE)
                val decoded = measureBase64ByteLength(data)
                if (decoded < 0) {
                    throw Reject(PluginWidgetTreeError.BAD_IMAGE, "$srcPath.data must be standard base64")
                }
                if (decoded > MAX_IMAGE_INLINE_BYTES) {
                    throw Reject(
                        PluginWidgetTreeError.BAD_IMAGE,
                        "$srcPath.data exceeds $MAX_IMAGE_INLINE_BYTES bytes; use a workspace or package reference",
                    )
                }
                PluginImageSource.Inline(data)
            }

            else -> throw Reject(PluginWidgetTreeError.BAD_IMAGE, "$srcPath.kind '$kind' unknown")
        }
        return PluginWidgetImage(label, width, height, fit, radius, source)
    }

    /**
     * 工作区 key 白名单 (与 core 侧 workspace.* 的 key 规则同口径的纯 Kotlin 镜像)。
     *
     * 宿主解析时仍按 sha256(key) 定位落盘文件, key 本身不参与路径拼接; 这里只是协议期先拦掉非法 key,
     * 避免"解析通过但读取必然失败"的半合法节点。
     */
    private fun isValidWorkspaceImageKey(key: String): Boolean {
        if (key.isEmpty() || key.length > MAX_IMAGE_REF_LENGTH) return false
        if (key.contains("..")) return false
        if (key.startsWith("/") || key.endsWith("/")) return false
        for (ch in key) {
            val ok = ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' ||
                ch == '.' || ch == '_' || ch == '-' || ch == '/'
            if (!ok) return false
        }
        for (seg in key.split('/')) {
            if (seg.isEmpty() || seg == "." || seg == "..") return false
            if (seg.startsWith(".") || seg.endsWith(".")) return false
        }
        return true
    }

    /**
     * list 节点: 宿主侧虚拟化渲染, 列表项有独立节点预算。
     *
     * wire: {"type":"list","label":"可选","height":240,"gap":6,
     *        "items":[{"key":"brush-12","nodes":[ ...节点... ]}, ...]}
     * 列表项内容深度从项根重新计 1 (仍受 MAX_DEPTH 约束), 且项内禁止再嵌 list。
     */
    private fun readList(
        obj: JSONObject,
        path: String,
        ctx: Context,
        inItem: Boolean,
    ): PluginWidgetNode {
        if (inItem) {
            throw Reject(PluginWidgetTreeError.BAD_LIST, "$path must not appear inside a list item")
        }
        val label = readOptionalLabel(obj, path)
        val height = readOptionalIntRange(
            obj = obj,
            name = "height",
            path = "$path.height",
            min = MIN_LIST_HEIGHT,
            max = MAX_LIST_HEIGHT,
            code = PluginWidgetTreeError.BAD_LIST,
        ) ?: 240
        val gap = readOptionalIntRange(obj, "gap", "$path.gap", 0, 24, PluginWidgetTreeError.BAD_LIST) ?: 6

        val raw = field(obj, "items") ?: throw Reject(PluginWidgetTreeError.BAD_LIST, "$path.items is missing")
        if (raw !is JSONArray) throw Reject(PluginWidgetTreeError.BAD_LIST, "$path.items must be an array")
        if (raw.length() == 0) throw Reject(PluginWidgetTreeError.BAD_LIST, "$path.items must not be empty")
        if (raw.length() > MAX_LIST_ITEMS) {
            throw Reject(
                PluginWidgetTreeError.TOO_MANY_NODES,
                "$path.items exceeds $MAX_LIST_ITEMS entries",
            )
        }
        val keys = HashSet<String>()
        val items = ArrayList<PluginWidgetListItem>(raw.length())
        for (i in 0 until raw.length()) {
            val itemPath = "$path.items[$i]"
            val itemRaw = raw.opt(i)
            if (itemRaw !is JSONObject) {
                throw Reject(PluginWidgetTreeError.BAD_LIST, "$itemPath must be a JSON object")
            }
            val key = optionalString(itemRaw, "key", itemPath, PluginWidgetTreeError.BAD_LIST)?.also {
                if (!LIST_KEY_PATTERN.matches(it)) {
                    throw Reject(
                        PluginWidgetTreeError.BAD_LIST,
                        "$itemPath.key must be 1..$MAX_LIST_KEY_LENGTH chars of [A-Za-z0-9._:-]",
                    )
                }
                if (!keys.add(it)) {
                    throw Reject(PluginWidgetTreeError.BAD_LIST, "$itemPath.key '$it' is used more than once")
                }
            }
            ctx.itemNodes = 0
            val nodes = readNodeArray(
                obj = itemRaw,
                name = "nodes",
                path = "$itemPath.nodes",
                depth = 1,
                ctx = ctx,
                code = PluginWidgetTreeError.BAD_LIST,
                allowEmpty = false,
                inItem = true,
            )
            items.add(PluginWidgetListItem(key, nodes))
        }
        return PluginWidgetList(label, height, gap, items)
    }

    private fun readDrawCommand(raw: Any?, path: String): PluginDrawCommand {
        if (raw !is JSONObject) {
            throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path must be a JSON object")
        }
        val type = requireString(raw, "type", path, PluginWidgetTreeError.BAD_CANVAS)
        fun hexColor(fieldName: String = "color"): String {
            val c = requireString(raw, fieldName, path, PluginWidgetTreeError.BAD_CANVAS)
            if (!COLOR_HEX_PATTERN.matches(c)) {
                throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.$fieldName must be #RRGGBB or #AARRGGBB")
            }
            return c
        }
        fun strokeWidth(default: Double): Double {
            val sw = optionalNumber(raw, "strokeWidth", path, default, PluginWidgetTreeError.BAD_CANVAS)
            if (sw < 0.25 || sw > 32.0) {
                throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.strokeWidth must be within 0.25..32")
            }
            return sw
        }
        return when (type) {
            "rect" -> {
                val x = requireNumber(raw, "x", path, PluginWidgetTreeError.BAD_CANVAS)
                val y = requireNumber(raw, "y", path, PluginWidgetTreeError.BAD_CANVAS)
                val w = requireNumber(raw, "w", path, PluginWidgetTreeError.BAD_CANVAS)
                val h = requireNumber(raw, "h", path, PluginWidgetTreeError.BAD_CANVAS)
                if (w < 0.0 || h < 0.0) throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path w/h must be >= 0")
                val fill = optionalBoolean(raw, "fill", path, true, PluginWidgetTreeError.BAD_CANVAS)
                val radius = optionalNumber(raw, "radius", path, 0.0, PluginWidgetTreeError.BAD_CANVAS)
                if (radius < 0.0) throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.radius must be >= 0")
                PluginDrawCommand.Rect(x, y, w, h, hexColor(), fill, strokeWidth(1.5), radius)
            }
            "circle" -> {
                val cx = requireNumber(raw, "cx", path, PluginWidgetTreeError.BAD_CANVAS)
                val cy = requireNumber(raw, "cy", path, PluginWidgetTreeError.BAD_CANVAS)
                val r = requireNumber(raw, "r", path, PluginWidgetTreeError.BAD_CANVAS)
                if (r < 0.0) throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.r must be >= 0")
                val fill = optionalBoolean(raw, "fill", path, true, PluginWidgetTreeError.BAD_CANVAS)
                PluginDrawCommand.Circle(cx, cy, r, hexColor(), fill, strokeWidth(1.5))
            }
            "line" -> {
                val x1 = requireNumber(raw, "x1", path, PluginWidgetTreeError.BAD_CANVAS)
                val y1 = requireNumber(raw, "y1", path, PluginWidgetTreeError.BAD_CANVAS)
                val x2 = requireNumber(raw, "x2", path, PluginWidgetTreeError.BAD_CANVAS)
                val y2 = requireNumber(raw, "y2", path, PluginWidgetTreeError.BAD_CANVAS)
                PluginDrawCommand.Line(x1, y1, x2, y2, hexColor(), strokeWidth(1.5))
            }
            "path" -> {
                val ptsRaw = field(raw, "points") ?: throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.points missing")
                if (ptsRaw !is JSONArray || ptsRaw.length() < 2 || ptsRaw.length() > MAX_PATH_POINTS) {
                    throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.points must have 2..$MAX_PATH_POINTS points")
                }
                val pts = ArrayList<Pair<Double, Double>>(ptsRaw.length())
                for (i in 0 until ptsRaw.length()) {
                    val p = ptsRaw.opt(i)
                    if (p !is JSONArray || p.length() != 2) {
                        throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.points[$i] must be [x, y]")
                    }
                    val px = (p.opt(0) as? Number)?.toDouble()
                    val py = (p.opt(1) as? Number)?.toDouble()
                    if (px == null || py == null || !px.isFinite() || !py.isFinite()) {
                        throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.points[$i] coords must be finite numbers")
                    }
                    pts.add(px to py)
                }
                val fill = optionalBoolean(raw, "fill", path, false, PluginWidgetTreeError.BAD_CANVAS)
                val closed = optionalBoolean(raw, "closed", path, false, PluginWidgetTreeError.BAD_CANVAS)
                PluginDrawCommand.Path(pts, hexColor(), fill, closed, strokeWidth(1.5))
            }
            "arc" -> {
                val cx = requireNumber(raw, "cx", path, PluginWidgetTreeError.BAD_CANVAS)
                val cy = requireNumber(raw, "cy", path, PluginWidgetTreeError.BAD_CANVAS)
                val r = requireNumber(raw, "r", path, PluginWidgetTreeError.BAD_CANVAS)
                if (r < 0.0) throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.r must be >= 0")
                val startAngle = requireNumber(raw, "startAngle", path, PluginWidgetTreeError.BAD_CANVAS)
                val sweepAngle = requireNumber(raw, "sweepAngle", path, PluginWidgetTreeError.BAD_CANVAS)
                val fill = optionalBoolean(raw, "fill", path, false, PluginWidgetTreeError.BAD_CANVAS)
                PluginDrawCommand.Arc(cx, cy, r, startAngle, sweepAngle, hexColor(), fill, strokeWidth(2.0))
            }
            "gradientRect" -> {
                val x = requireNumber(raw, "x", path, PluginWidgetTreeError.BAD_CANVAS)
                val y = requireNumber(raw, "y", path, PluginWidgetTreeError.BAD_CANVAS)
                val w = requireNumber(raw, "w", path, PluginWidgetTreeError.BAD_CANVAS)
                val h = requireNumber(raw, "h", path, PluginWidgetTreeError.BAD_CANVAS)
                if (w < 0.0 || h < 0.0) throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path w/h must be >= 0")
                val colsRaw = field(raw, "colors") ?: throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.colors missing")
                if (colsRaw !is JSONArray || colsRaw.length() < 2 || colsRaw.length() > 8) {
                    throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.colors must have 2..8 colors")
                }
                val cols = ArrayList<String>(colsRaw.length())
                for (i in 0 until colsRaw.length()) {
                    val c = colsRaw.opt(i)
                    if (c !is String || !COLOR_HEX_PATTERN.matches(c)) {
                        throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.colors[$i] invalid color")
                    }
                    cols.add(c)
                }
                val angle = optionalNumber(raw, "angle", path, 0.0, PluginWidgetTreeError.BAD_CANVAS)
                val radius = optionalNumber(raw, "radius", path, 0.0, PluginWidgetTreeError.BAD_CANVAS)
                if (radius < 0.0) throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.radius must be >= 0")
                PluginDrawCommand.GradientRect(x, y, w, h, cols, angle, radius)
            }
            "text" -> {
                val x = requireNumber(raw, "x", path, PluginWidgetTreeError.BAD_CANVAS)
                val y = requireNumber(raw, "y", path, PluginWidgetTreeError.BAD_CANVAS)
                val text = requireString(raw, "text", path, PluginWidgetTreeError.BAD_CANVAS)
                if (text.length > MAX_CANVAS_TEXT_LENGTH) {
                    throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.text exceeds $MAX_CANVAS_TEXT_LENGTH chars")
                }
                val size = optionalNumber(raw, "size", path, 11.0, PluginWidgetTreeError.BAD_CANVAS)
                if (size < 8.0 || size > 32.0) {
                    throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.size must be within 8..32")
                }
                val align = optionalString(raw, "align", path, PluginWidgetTreeError.BAD_CANVAS) ?: "left"
                if (align !in TEXT_ALIGNS) {
                    throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.align must be left, center, or right")
                }
                PluginDrawCommand.Text(x, y, text, hexColor(), size, align)
            }
            else -> throw Reject(PluginWidgetTreeError.BAD_CANVAS, "$path.type '$type' unknown")
        }
    }

    /** 纯 Kotlin 校验 RFC4648 base64 并返回解码后字节数; 非法返回 -1 */
    private fun measureBase64ByteLength(s: String): Int {
        val n = s.length
        if (n == 0 || n % 4 != 0) return -1
        var padding = 0
        for (i in 0 until n) {
            val ch = s[i]
            if (ch == '=') {
                if (i < n - 2) return -1
                padding++
            } else {
                if (padding > 0) return -1
                val valid = (ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') || ch == '+' || ch == '/'
                if (!valid) return -1
            }
        }
        return (n / 4) * 3 - padding
    }

    /** spacer / divider 不要求 label; 若显式给出则仍须是合法字符串 */
    private fun readNoArgNode(obj: JSONObject, path: String, node: PluginWidgetNode): PluginWidgetNode {
        val raw = field(obj, "label") ?: return node
        if (raw !is String) {
            throw Reject(PluginWidgetTreeError.BAD_LABEL, "$path.label must be a string")
        }
        if (raw.length > MAX_LABEL_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_LABEL, "$path.label exceeds $MAX_LABEL_LENGTH chars")
        }
        return node
    }

    private fun readOptionalUnit(obj: JSONObject, path: String): String? {
        val u = optionalString(obj, "unit", path, PluginWidgetTreeError.BAD_VALUE) ?: return null
        val trimmed = u.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.length > MAX_UNIT_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.unit exceeds $MAX_UNIT_LENGTH chars")
        }
        return trimmed
    }

    private fun readStepper(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readLabel(obj, path)
        val min = requireNumber(obj, "min", path, PluginWidgetTreeError.BAD_VALUE)
        val max = requireNumber(obj, "max", path, PluginWidgetTreeError.BAD_VALUE)
        val step = optionalNumber(obj, "step", path, 1.0, PluginWidgetTreeError.BAD_VALUE)
        val value = requireNumber(obj, "value", path, PluginWidgetTreeError.BAD_VALUE)
        if (!(min < max)) throw Reject(PluginWidgetTreeError.BAD_RANGE, "$path requires min < max")
        if (!(step > 0.0)) throw Reject(PluginWidgetTreeError.BAD_RANGE, "$path.step must be > 0")
        if (value < min || value > max) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.value must be within [min, max]")
        }
        return PluginWidgetStepper(id, label, value, min, max, step, readOptionalUnit(obj, path))
    }

    private fun readRangeSlider(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readLabel(obj, path)
        val min = requireNumber(obj, "min", path, PluginWidgetTreeError.BAD_VALUE)
        val max = requireNumber(obj, "max", path, PluginWidgetTreeError.BAD_VALUE)
        val step = optionalNumber(obj, "step", path, 0.01, PluginWidgetTreeError.BAD_VALUE)
        val low = requireNumber(obj, "low", path, PluginWidgetTreeError.BAD_VALUE)
        val high = requireNumber(obj, "high", path, PluginWidgetTreeError.BAD_VALUE)
        if (!(min < max)) throw Reject(PluginWidgetTreeError.BAD_RANGE, "$path requires min < max")
        if (!(step > 0.0)) throw Reject(PluginWidgetTreeError.BAD_RANGE, "$path.step must be > 0")
        if (low < min || low > high || high > max) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path requires min <= low <= high <= max")
        }
        return PluginWidgetRangeSlider(id, label, low, high, min, max, step, readOptionalUnit(obj, path))
    }

    private fun readChips(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readOptionalLabel(obj, path)
        val options = readStringOptions(obj, path, MIN_OPTIONS, MAX_OPTIONS, MAX_OPTION_LENGTH)
        val multi = optionalBoolean(obj, "multi", path, true, PluginWidgetTreeError.BAD_VALUE)
        val rawSel = field(obj, "selected")
            ?: throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.selected is missing")
        if (rawSel !is JSONArray) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.selected must be an array")
        }
        val selected = ArrayList<Int>(rawSel.length())
        val seen = HashSet<Int>()
        for (i in 0 until rawSel.length()) {
            val idx = parseIntInRange(rawSel.opt(i) ?: -1, "$path.selected[$i]", 0, options.size - 1, PluginWidgetTreeError.BAD_VALUE)
            if (!seen.add(idx)) {
                throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.selected contains duplicate index $idx")
            }
            selected.add(idx)
        }
        if (!multi && selected.size > 1) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.selected must have at most 1 item when multi=false")
        }
        return PluginWidgetChips(id, label, options, selected, multi)
    }

    private fun readDropdown(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readLabel(obj, path)
        val options = readStringOptions(obj, path, MIN_OPTIONS, MAX_DROPDOWN_OPTIONS, MAX_OPTION_LENGTH)
        val index = readIndex(obj, "value", path, options.size)
        return PluginWidgetDropdown(id, label, options, index)
    }

    private fun readCollapsible(
        obj: JSONObject,
        path: String,
        depth: Int,
        ctx: Context,
        inItem: Boolean,
    ): PluginWidgetNode {
        val id = if (field(obj, "id") != null) readId(obj, path, ctx) else null
        val title = requireString(obj, "title", path, PluginWidgetTreeError.BAD_LABEL)
        if (title.isBlank()) throw Reject(PluginWidgetTreeError.BAD_LABEL, "$path.title must not be blank")
        if (title.length > MAX_LABEL_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_LABEL, "$path.title exceeds $MAX_LABEL_LENGTH chars")
        }
        val expanded = optionalBoolean(obj, "expanded", path, false, PluginWidgetTreeError.BAD_VALUE)
        val items = readNodeArray(
            obj = obj,
            name = "items",
            path = "$path.items",
            depth = depth + 1,
            ctx = ctx,
            code = PluginWidgetTreeError.BAD_LAYOUT,
            allowEmpty = false,
            inItem = inItem,
        )
        return PluginWidgetCollapsible(id, title, expanded, items)
    }

    private fun readCallout(obj: JSONObject, path: String): PluginWidgetNode {
        val title = readTitle(obj, "title", PluginWidgetTreeError.BAD_TITLE)
        val text = requireString(obj, "text", path, PluginWidgetTreeError.BAD_VALUE)
        if (text.isBlank()) throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.text must not be blank")
        if (text.length > MAX_TEXT_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.text exceeds $MAX_TEXT_LENGTH chars")
        }
        val tone = optionalString(obj, "tone", path, PluginWidgetTreeError.BAD_VALUE) ?: "info"
        if (tone !in CALLOUT_TONES) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.tone must be info, success, warning, or error")
        }
        return PluginWidgetCallout(title, text, tone)
    }

    private fun readStat(obj: JSONObject, path: String): PluginWidgetNode {
        val label = readLabel(obj, path)
        val value = requireString(obj, "value", path, PluginWidgetTreeError.BAD_VALUE)
        if (value.isBlank()) throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.value must not be blank")
        if (value.length > MAX_VALUE_TEXT_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.value exceeds $MAX_VALUE_TEXT_LENGTH chars")
        }
        val delta = optionalString(obj, "delta", path, PluginWidgetTreeError.BAD_VALUE)?.also {
            if (it.length > MAX_TAB_LENGTH) {
                throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.delta exceeds $MAX_TAB_LENGTH chars")
            }
        }
        val tone = optionalString(obj, "tone", path, PluginWidgetTreeError.BAD_VALUE) ?: "neutral"
        if (tone !in STAT_TONES) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.tone must be neutral, accent, success, warning, or error")
        }
        return PluginWidgetStat(label, value, delta?.ifBlank { null }, tone)
    }

    private fun readKv(obj: JSONObject, path: String): PluginWidgetNode {
        val raw = field(obj, "items") ?: throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.items is missing")
        if (raw !is JSONArray) throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.items must be an array")
        if (raw.length() < 1 || raw.length() > MAX_KV_ITEMS) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.items must contain 1..$MAX_KV_ITEMS entries")
        }
        val items = ArrayList<Pair<String, String>>(raw.length())
        for (i in 0 until raw.length()) {
            val row = raw.opt(i)
            if (row !is JSONObject) throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.items[$i] must be a JSON object")
            val k = requireString(row, "key", "$path.items[$i]", PluginWidgetTreeError.BAD_LABEL)
            if (k.isBlank() || k.length > MAX_LABEL_LENGTH) {
                throw Reject(PluginWidgetTreeError.BAD_LABEL, "$path.items[$i].key must be 1..$MAX_LABEL_LENGTH chars")
            }
            val v = requireString(row, "value", "$path.items[$i]", PluginWidgetTreeError.BAD_VALUE)
            if (v.length > MAX_KV_VALUE_LENGTH) {
                throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.items[$i].value exceeds $MAX_KV_VALUE_LENGTH chars")
            }
            items.add(k to v)
        }
        return PluginWidgetKv(items)
    }

    private fun readTextarea(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readLabel(obj, path)
        val maxLength = readOptionalIntRange(obj, "maxLength", "$path.maxLength", 1, MAX_TEXTAREA_LENGTH, PluginWidgetTreeError.BAD_RANGE)
            ?: MAX_TEXT_LENGTH
        val value = requireString(obj, "value", path, PluginWidgetTreeError.BAD_VALUE)
        if (value.length > maxLength) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.value exceeds $maxLength chars")
        }
        val placeholder = optionalString(obj, "placeholder", path, PluginWidgetTreeError.BAD_VALUE) ?: ""
        if (placeholder.length > MAX_LABEL_LENGTH) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.placeholder exceeds $MAX_LABEL_LENGTH chars")
        }
        val lines = readOptionalIntRange(obj, "lines", "$path.lines", 2, 8, PluginWidgetTreeError.BAD_LAYOUT) ?: 3
        return PluginWidgetTextarea(id, label, value, placeholder, lines, maxLength)
    }

    private fun readIconButton(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val iconRaw = requireString(obj, "icon", path, PluginWidgetTreeError.BAD_VALUE).trim()
        val normalizedIcon = if (iconRaw.startsWith("pkg:")) {
            val rel = PluginPathGuard.normalize(iconRaw.removePrefix("pkg:"))
                ?: throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.icon unsafe pkg path")
            "pkg:$rel"
        } else {
            if (!BUILTIN_ICON_PATTERN.matches(iconRaw)) {
                throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.icon must be built-in icon name or pkg:<path>")
            }
            iconRaw
        }
        val label = readOptionalLabel(obj, path)
        val style = optionalString(obj, "style", path, PluginWidgetTreeError.BAD_VALUE) ?: "default"
        if (style !in BUTTON_STYLES) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.style must be default, primary, or danger")
        }
        val active = optionalBoolean(obj, "active", path, false, PluginWidgetTreeError.BAD_VALUE)
        return PluginWidgetIconButton(id, normalizedIcon, label, style, active)
    }

    private fun readCurve(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readOptionalLabel(obj, path)
        val rawPts = field(obj, "points") ?: throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.points is missing")
        if (rawPts !is JSONArray || rawPts.length() < MIN_CURVE_POINTS || rawPts.length() > MAX_CURVE_POINTS) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.points must have $MIN_CURVE_POINTS..$MAX_CURVE_POINTS points")
        }
        val points = ArrayList<Pair<Double, Double>>(rawPts.length())
        var prevX = -1.0
        for (i in 0 until rawPts.length()) {
            val p = rawPts.opt(i)
            if (p !is JSONArray || p.length() != 2) {
                throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.points[$i] must be [x, y]")
            }
            val x = (p.opt(0) as? Number)?.toDouble()
            val y = (p.opt(1) as? Number)?.toDouble()
            if (x == null || y == null || !x.isFinite() || !y.isFinite() || x < 0.0 || x > 1.0 || y < 0.0 || y > 1.0) {
                throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.points[$i] coords must be within [0, 1]")
            }
            if (i > 0 && x <= prevX) {
                throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.points[$i].x must strictly increase")
            }
            prevX = x
            points.add(x to y)
        }
        val height = readOptionalIntRange(obj, "height", "$path.height", 80, 220, PluginWidgetTreeError.BAD_LAYOUT) ?: 120
        return PluginWidgetCurve(id, label, points, height)
    }

    private fun readAngle(obj: JSONObject, path: String, ctx: Context): PluginWidgetNode {
        val id = readId(obj, path, ctx)
        val label = readLabel(obj, path)
        val value = requireNumber(obj, "value", path, PluginWidgetTreeError.BAD_VALUE)
        if (value < 0.0 || value > 360.0) {
            throw Reject(PluginWidgetTreeError.BAD_VALUE, "$path.value must be within [0, 360]")
        }
        val step = optionalNumber(obj, "step", path, 1.0, PluginWidgetTreeError.BAD_RANGE)
        if (!(step > 0.0 && step <= 90.0)) {
            throw Reject(PluginWidgetTreeError.BAD_RANGE, "$path.step must be within (0, 90]")
        }
        return PluginWidgetAngle(id, label, value, step)
    }
}
