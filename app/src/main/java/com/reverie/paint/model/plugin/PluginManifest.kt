/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginManifest.kt - manifest.json 数据模型/解析校验/版本兼容性 (纯 Kotlin, 可 JVM 单测)
 */
package com.reverie.paint.model.plugin

import com.reverie.paint.model.VersionComparator
import org.json.JSONObject

enum class PluginType(val wireName: String) {
    /** Shader 实时滤镜/程序化生成器 */
    FILTER_SHADER("filter_shader"),

    /** QuickJS 自动化脚本/批处理宏 */
    SCRIPT_JS("script_js"),

    /** WASM CPU 像素算法 */
    PIXEL_WASM("pixel_wasm"),

    /** 调色板等资源包 */
    RESOURCE_PACK("resource_pack"),
    ;

    companion object {
        private val byWire = entries.associateBy { it.wireName }
        fun fromWire(value: String): PluginType? = byWire[value.trim().lowercase()]
    }
}

/**
 * 脚本插件的单个可触发动作 (≈Krita Extension.createAction)
 *
 * [id] 为 ASCII 标识符 (动态快捷动作 id 的一段), [entry] 为脚本内全局函数名 (默认 main)
 */
data class PluginAction(
    val id: String,
    val name: String,
    val entry: String = PluginManifest.DEFAULT_SCRIPT_ENTRY,
    val description: String = "",
    val shortcut: String? = null,
    val mode: String = PluginManifest.ACTION_MODE_TAP,
    val onRelease: String? = null,
    val stylus: Boolean = true,
)

/**
 * 工具声明的落笔回调 (stroke) 能力; **null = 该工具不落笔** (宏工具, 触摸什么都不做, 行为与现状完全一致)
 *
 * 三个回调都是脚本内全局函数名, 宿主在独立派发线程上异步调用 (落笔线程永不等待):
 * - [onStart] / [onEnd] 每笔必发, [onMove] 按 [intervalMs] 节流
 * - 回调入参是一个 ctx 对象, 返回可省略 (= 不改参数) 或 `{size?, opacity?, flow?, secondaryColor?}`
 *
 * [intervalMs] 声明 move 回调的最小间隔, 合法范围
 * [PluginManifest.MIN_STROKE_INTERVAL_MS]..[PluginManifest.MAX_STROKE_INTERVAL_MS],
 * 缺省取上限 (宿主自身就是 32ms 节流, 声明更大的值没有意义, 解析期即拒绝)
 */
data class PluginToolStrokeDef(
    val onStart: String,
    val onMove: String,
    val onEnd: String,
    val intervalMs: Int = PluginManifest.MAX_STROKE_INTERVAL_MS,
)

/**
 * 脚本插件声明的独立工具 (宿主为每个插件注册到工具轨)
 *
 * [id] 为 ASCII 标识符 (本类内唯一), [entry] 为脚本内全局函数名 (必填),
 * [iconPath] / [paramsPath] 可选, 给出时必须是包内安全相对路径;
 * [stroke] 为 null 表示该工具没有落笔能力 (只有声明了 stroke 的工具才走落笔路径与落笔前的各道门)
 */
data class PluginToolDef(
    val id: String,
    val name: String,
    val iconPath: String?,
    val entry: String,
    val paramsPath: String? = null,
    val description: String = "",
    val shortcut: String? = null,
    val stroke: PluginToolStrokeDef? = null,
    val holdTemporary: Boolean = false,
    val stylus: Boolean = true,
)

/**
 * 脚本插件声明的悬浮面板 (宿主注册为可停靠/浮动的参数面板)
 *
 * [paramsPath] 指向声明式参数表单 (PluginParamSchema), 可选;
 * [htmlPath] 指向沙盒 WebView HTML 入口, 可选 (提供时优先渲染 HTML UI)
 */
data class PluginPanelDef(
    val id: String,
    val name: String,
    val iconPath: String?,
    val entry: String,
    val paramsPath: String?,
    val htmlPath: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val description: String = "",
    val shortcut: String? = null,
    val holdMode: Boolean = false,
    val holdAnchor: String? = null,
    val stylus: Boolean = true,
)

/**
 * 脚本插件声明的对话框 (宿主注册为可唤起的插件对话框)
 *
 * [paramsPath] 指向声明式参数表单 (PluginParamSchema), 可选;
 * [htmlPath] 指向沙盒 WebView HTML 入口, 可选
 */
data class PluginDialogDef(
    val id: String,
    val name: String,
    val iconPath: String?,
    val entry: String,
    val paramsPath: String?,
    val htmlPath: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val description: String = "",
    val shortcut: String? = null,
    val stylus: Boolean = true,
)

/**
 * 脚本插件声明的主页小组件 (宿主渲染为画室主页的可拖拽卡片)
 *
 * 两种内容形态至少给出其一 (HTML 优先于控件树):
 * - [entry]: QuickJS 控件树入口 (`surface == "home_widget"`)
 * - [htmlPath]: 沙盒 WebView HTML 入口
 *
 * [height] 仅用于 HTML 小组件的内容区高度 (dp); 控件树小组件随内容自适应
 */
data class PluginHomeWidgetDef(
    val id: String,
    val name: String,
    val entry: String,
    val iconPath: String? = null,
    val htmlPath: String? = null,
    val height: Int? = null,
    val description: String = "",
)

/**
 * 脚本插件在 manifest `listeners[]` 里声明的后台粗粒度事件监听条目
 */
data class PluginEventListenerDef(
    val event: String,
    val entry: String,
    val throttleMs: Int = PluginManifest.DEFAULT_LISTENER_THROTTLE_MS,
)

/**
 * 插件在详情对话框内声明的独立持久化设置页
 *
 * 三种形态至少给出其一 (HTML > 声明式参数 > 控件树):
 * - [paramsPath]: 声明式参数表 (宿主托管表单渲染 + 自动落盘 + 恢复默认)
 * - [entry]: QuickJS 控件树入口 (`surface == "settings"`, 可与 `settings.*` API 持久化联动)
 * - [htmlPath]: 沙盒 WebView HTML 入口 (`window.reverie.invoke('settings.*')`)
 */
data class PluginSettingsDef(
    val paramsPath: String? = null,
    val entry: String? = null,
    val htmlPath: String? = null,
    val height: Int? = null,
)

/**
 * 工具/面板/对话框声明的解析中间态 (三类校验规则一致, 仅存储形态不同)
 */
private data class ParsedDeclaration(
    val id: String,
    val name: String,
    val iconPath: String?,
    val entry: String,
    val paramsPath: String?,
    val htmlPath: String?,
    val width: Int?,
    val height: Int?,
    val description: String,
    val shortcut: String?,
    val stylus: Boolean,
)

/**
 * 插件清单 (manifest.json)
 *
 * 所有路径字段均为包内安全相对路径 (经 PluginPathGuard 校验)
 */
data class PluginManifest(
    val schemaVersion: Int,
    val id: String,
    val name: String,
    val version: String,
    val minAppVersion: String,
    val type: PluginType,
    val author: String,
    val description: String,
    val permissions: Set<PluginPermission>,
    val shaderPath: String?,
    val scriptPath: String?,
    val wasmPath: String?,
    val paramsPath: String?,
    val iconPath: String?,
    val palettePath: String?,
    val gradientPath: String?,
    val patternPath: String?,
    val i18n: Map<String, String>,
    /** 可选多动作声明 (仅 script_js 消费; 空 = 只有主入口 main) */
    val actions: List<PluginAction> = emptyList(),
    /** 可选笔刷资源相对路径 (.kpp / .abr), 仅 resource_pack 消费 */
    val brushes: List<String> = emptyList(),
    /** 可选独立工具声明 (仅 script_js 可声明; 空 = 不注册工具) */
    val tools: List<PluginToolDef> = emptyList(),
    /** 可选悬浮面板声明 (仅 script_js 可声明; 空 = 不注册面板) */
    val panels: List<PluginPanelDef> = emptyList(),
    /** 可选对话框声明 (仅 script_js 可声明; 空 = 不注册对话框) */
    val dialogs: List<PluginDialogDef> = emptyList(),
    /** 可选主页小组件声明 (仅 script_js 可声明; 空 = 不注册主页小组件) */
    val homeWidgets: List<PluginHomeWidgetDef> = emptyList(),
    /** 可选开源许可证标识 (≤64 字符, 如 MIT / GPL-3.0) */
    val license: String = "",
    /** 可选主页 URL (≤256 字符, 非空时仅允许 http:// 或 https://) */
    val homepage: String = "",
    /** 可选分类标签 (≤64 字符) */
    val category: String = "",
    /** 可选关键词标签 (≤8 个, 每个非空 ≤32 字符, 去重) */
    val tags: List<String> = emptyList(),
    /** 可选最高兼容应用版本 (semver) */
    val maxAppVersion: String? = null,
    /** 插件 API 版本 (当前支持 1..CURRENT_API_VERSION) */
    val apiVersion: Int = CURRENT_API_VERSION,
    /** 可选 Markdown 说明文档相对路径 (如 README.md) */
    val readmePath: String? = null,
    /**
     * 跨插件消息总线允许**发布**的主题 (manifest `bus.publish`); 未声明即空集, bus.emit 一律拒绝
     *
     * 与 [busSubscribe] 各自独立: 发布要声明、订阅也要声明, 两者不可互相推导 (fail-closed)
     */
    val busPublish: Set<String> = emptySet(),
    /** 跨插件消息总线允许**订阅**的主题 (manifest `bus.subscribe`); 未声明即空集, bus.poll 一律拒绝 */
    val busSubscribe: Set<String> = emptySet(),
    /** 可选插件独立持久化设置面板 (挂载在插件详情对话框「设置」标签页) */
    val settings: PluginSettingsDef? = null,
    /** 可选后台粗粒度事件监听入口列表 (需声明 document_meta 权限, 异步节流回调) */
    val listeners: List<PluginEventListenerDef> = emptyList(),
) {
    val highRiskPermissions: Set<PluginPermission>
        get() = permissions.filterTo(linkedSetOf()) { it.isHighRisk }

    /** 当前应用版本是否满足 minAppVersion .. maxAppVersion */
    fun isCompatibleWith(appVersion: String): Boolean {
        val current = VersionComparator.parse(appVersion)
        if (current < VersionComparator.parse(minAppVersion)) return false
        if (maxAppVersion != null && current > VersionComparator.parse(maxAppVersion)) return false
        return true
    }

    /** 按类型返回主入口文件路径 (RESOURCE_PACK 优先 palette, 四者至少其一) */
    fun primaryEntryPath(): String? = when (type) {
        PluginType.FILTER_SHADER -> shaderPath
        PluginType.SCRIPT_JS -> scriptPath
        PluginType.PIXEL_WASM -> wasmPath
        PluginType.RESOURCE_PACK -> palettePath ?: gradientPath ?: patternPath ?: brushes.firstOrNull()
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val CURRENT_API_VERSION = 1
        const val MAX_NAME_LENGTH = 100
        const val MAX_AUTHOR_LENGTH = 100
        const val MAX_DESCRIPTION_LENGTH = 2000
        const val MAX_LICENSE_LENGTH = 64
        const val MAX_HOMEPAGE_LENGTH = 256
        const val MAX_CATEGORY_LENGTH = 64
        const val MAX_TAGS = 8
        const val MAX_TAG_LENGTH = 32
        const val MAX_ITEM_DESCRIPTION_LENGTH = 200
        const val MAX_SHORTCUT_LENGTH = 64
        const val MAX_I18N_ENTRIES = 16

        /** 面板/对话框尺寸范围 (清单校验与宿主 UI 夹取共享同一口径) */
        val PANEL_WIDTH_RANGE: IntRange = 160..420
        val PANEL_HEIGHT_RANGE: IntRange = 120..480
        val DIALOG_WIDTH_RANGE: IntRange = 220..460
        val DIALOG_HEIGHT_RANGE: IntRange = 140..480
        val HOME_WIDGET_HEIGHT_RANGE: IntRange = 96..480

        /** 单插件动作数上限 (≈Krita Extension 动作集合的移动端子集) */
        const val MAX_ACTIONS = 8

        /** 单插件独立工具声明数上限 */
        const val MAX_TOOLS = 8

        /** 工具落笔回调 (stroke) 的 move 间隔上限: 宿主自身就是 32ms 节流, 声明更大的值没有意义 */
        const val MAX_STROKE_INTERVAL_MS = 32

        /** 工具落笔回调 (stroke) 的 move 间隔下限 */
        const val MIN_STROKE_INTERVAL_MS = 1

        /** 单插件悬浮面板声明数上限 */
        const val MAX_PANELS = 8

        /** 单插件对话框声明数上限 */
        const val MAX_DIALOGS = 8

        /** 单插件主页小组件声明数上限 */
        const val MAX_HOME_WIDGETS = 8

        /** 资源包笔刷条目上限 */
        const val MAX_BRUSH_ENTRIES = 32

        /** 脚本默认入口函数名 */
        const val DEFAULT_SCRIPT_ENTRY = "main"

        /** 资源包可导入的笔刷扩展名 (小写比较) */
        val BRUSH_EXTENSIONS = setOf("kpp", "abr")

        /** 单插件 bus.publish / bus.subscribe 各自的主题数上限 */
        const val MAX_BUS_TOPICS = 32

        /** 总线主题名长度上限 */
        const val MAX_BUS_TOPIC_LENGTH = 64

        /**
         * 总线主题名白名单: 小写字母开头, 至少两个点分段, 段内只允许 [a-z0-9_]。
         *
         * 不接受通配符 (`*`)、大写、空白、斜杠 —— 主题是跨插件共享命名空间, 模糊匹配等于越权。
         */
        private val BUS_TOPIC_REGEX = Regex("""^[a-z][a-z0-9_]*(\.[a-z0-9_]+)+$""")

        /** `bus` 对象允许出现的全部键 (未知键一律 fail-closed: 拼错的字段名绝不能被静默忽略成"没声明") */
        private val BUS_KEYS = setOf("publish", "subscribe")

        /** `settings` 对象允许出现的全部键 (未知键一律拒绝) */
        private val SETTINGS_KEYS = setOf("params", "entry", "html", "height")

        /** 动作触发模式 */
        const val ACTION_MODE_TAP = "tap"
        const val ACTION_MODE_HOLD = "hold"
        private val ACTION_MODES = setOf(ACTION_MODE_TAP, ACTION_MODE_HOLD)

        /** 面板按住呼出锚点 */
        val PANEL_HOLD_ANCHORS = setOf("cursor", "center", "last")

        /** `listeners[]` 配置约束与支持的事件集合 */
        const val MAX_LISTENERS = 16
        const val MIN_LISTENER_THROTTLE_MS = 50
        const val MAX_LISTENER_THROTTLE_MS = 5000
        const val DEFAULT_LISTENER_THROTTLE_MS = 120
        private val LISTENER_KEYS = setOf("event", "entry", "throttleMs")
        val SUPPORTED_LISTENER_EVENTS = setOf(
            "document.opened",
            "document.saved",
            "document.closed",
            "layers.changed",
            "layer.activeChanged",
            "selection.changed",
            "brush.changed",
            "brush.sizeChanged",
            "brush.opacityChanged",
            "brush.flowChanged",
            "color.changed",
            "tool.changed",
            "tool.options.changed",
            "guide.changed",
            "gamepad.axes.changed",
            "viewport.changed",
            "history.changed",
            "filter.committed",
            "stylus.changed",
            "stylus.button",
            "animation.frameChanged",
            "canvas.resized",
            "panel.opened",
            "panel.closed",
            "panel.collapsed",
            "panel.boundsChanged",
            "shortcut.down",
            "shortcut.up",
        )

        /**
         * 总线主题名是否合法 (manifest 解析与宿主运行时共用同一口径, 不做 trim)。
         */
        fun isValidBusTopic(raw: String): Boolean =
            raw.length <= MAX_BUS_TOPIC_LENGTH && BUS_TOPIC_REGEX.matches(raw)

        private val VERSION_REGEX = Regex("""^\d+\.\d+\.\d+(-[0-9A-Za-z.-]+)?$""")
        private val LOCALE_REGEX = Regex("""^[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*$""")

        fun parse(json: String): PluginManifestResult {
            if (json.length > PluginPackageLimits.MAX_JSON_BYTES) {
                return PluginManifestResult.Err(PluginManifestErrorCode.FIELD_TOO_LONG, "manifest.json")
            }
            val root = try {
                JSONObject(json)
            } catch (_: Exception) {
                return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_JSON)
            }

            val schemaVersion = root.optInt("schemaVersion", CURRENT_SCHEMA_VERSION)
            if (schemaVersion != CURRENT_SCHEMA_VERSION) {
                return PluginManifestResult.Err(PluginManifestErrorCode.UNSUPPORTED_SCHEMA, schemaVersion.toString())
            }

            val apiVersion = if (root.has("apiVersion") && !root.isNull("apiVersion")) {
                if (!isOptionalIntInRange(root, "apiVersion", 1, CURRENT_API_VERSION)) {
                    return PluginManifestResult.Err(
                        PluginManifestErrorCode.UNSUPPORTED_API_VERSION,
                        root.opt("apiVersion")?.toString(),
                    )
                }
                root.getInt("apiVersion")
            } else {
                CURRENT_API_VERSION
            }

            val id = root.optString("id", "")
            if (!PluginPathGuard.isValidPluginId(id)) {
                return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_ID, id.ifEmpty { null })
            }
            val name = root.optString("name", "").trim()
            if (name.isEmpty()) return PluginManifestResult.Err(PluginManifestErrorCode.MISSING_FIELD, "name")
            if (name.length > MAX_NAME_LENGTH) {
                return PluginManifestResult.Err(PluginManifestErrorCode.FIELD_TOO_LONG, "name")
            }
            val version = root.optString("version", "")
            if (!VERSION_REGEX.matches(version)) {
                return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_VERSION, "version")
            }
            val minAppVersion = root.optString("minAppVersion", "")
            if (!VERSION_REGEX.matches(minAppVersion)) {
                return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_VERSION, "minAppVersion")
            }
            val maxAppVersion = if (root.has("maxAppVersion") && !root.isNull("maxAppVersion")) {
                val rawMax = root.opt("maxAppVersion") as? String
                    ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_VERSION, "maxAppVersion")
                if (!VERSION_REGEX.matches(rawMax)) {
                    return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_VERSION, "maxAppVersion")
                }
                rawMax
            } else {
                null
            }
            val type = PluginType.fromWire(root.optString("type", ""))
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.UNKNOWN_TYPE, root.optString("type", ""))

            val author = root.optString("author", "").trim()
            if (author.length > MAX_AUTHOR_LENGTH) {
                return PluginManifestResult.Err(PluginManifestErrorCode.FIELD_TOO_LONG, "author")
            }
            val description = root.optString("description", "").trim()
            if (description.length > MAX_DESCRIPTION_LENGTH) {
                return PluginManifestResult.Err(PluginManifestErrorCode.FIELD_TOO_LONG, "description")
            }
            val license = parseOptionalMetadataString(root, "license")
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_METADATA, "license")
            if (license.length > MAX_LICENSE_LENGTH) {
                return PluginManifestResult.Err(PluginManifestErrorCode.FIELD_TOO_LONG, "license")
            }
            val homepage = parseOptionalMetadataString(root, "homepage")
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_METADATA, "homepage")
            if (homepage.length > MAX_HOMEPAGE_LENGTH) {
                return PluginManifestResult.Err(PluginManifestErrorCode.FIELD_TOO_LONG, "homepage")
            }
            if (homepage.isNotEmpty() &&
                !(homepage.startsWith("http://") || homepage.startsWith("https://"))
            ) {
                return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_METADATA, "homepage")
            }
            val category = parseOptionalMetadataString(root, "category")
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_METADATA, "category")
            if (category.length > MAX_CATEGORY_LENGTH) {
                return PluginManifestResult.Err(PluginManifestErrorCode.FIELD_TOO_LONG, "category")
            }
            val tags = parseTags(root)
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_METADATA, "tags")

            val permissions = parsePermissions(root)
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.UNKNOWN_PERMISSION)

            val bus = parseBus(root, permissions)
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_BUS)
            val (settingsOk, settings) = parseSettings(root, type)
            if (!settingsOk) {
                return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_SETTINGS)
            }
            val listeners = parseListeners(root, type, permissions)
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_LISTENERS)

            val paths = HashMap<String, String?>()
            for (field in PATH_FIELDS) {
                if (!root.has(field) || root.isNull(field)) {
                    paths[field] = null
                    continue
                }
                val raw = root.opt(field) as? String
                    ?: return PluginManifestResult.Err(PluginManifestErrorCode.UNSAFE_PATH, field)
                paths[field] = PluginPathGuard.normalize(raw)
                    ?: return PluginManifestResult.Err(PluginManifestErrorCode.UNSAFE_PATH, field)
            }

            // 类型主入口必须存在
            val actions = parseActions(root)
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_ACTIONS)
            val brushes = parseBrushes(root)
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_BRUSHES)
            // 工具/面板/对话框仅 script_js 可声明, 其它类型一旦出现该字段即整份拒绝
            val toolDeclarations = parseDeclarations(root, type, "tools", MAX_TOOLS)
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_TOOLS)
            // stroke 只属于 tools: 单独一条解析分支, 不往 parseDeclarations / ParsedDeclaration 里加字段,
            // panels 与 dialogs 的解析规则与错误码保持原样 (它们身上的 stroke 只是被忽略的未知字段)
            val toolStrokes = parseToolStrokes(root, type, toolDeclarations.size)
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_TOOLS)
            val toolHoldTemps = parseToolHoldTemporary(root, type, toolDeclarations.size)
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_TOOLS)
            val tools = toolDeclarations.mapIndexed { i, it ->
                PluginToolDef(
                    id = it.id,
                    name = it.name,
                    iconPath = it.iconPath,
                    entry = it.entry,
                    paramsPath = it.paramsPath,
                    description = it.description,
                    shortcut = it.shortcut,
                    stroke = toolStrokes[i],
                    holdTemporary = toolHoldTemps[i],
                    stylus = it.stylus,
                )
            }
            val panelDeclarations = parseDeclarations(
                root, type, "panels", MAX_PANELS,
                allowHtml = true,
                widthRange = PANEL_WIDTH_RANGE,
                heightRange = PANEL_HEIGHT_RANGE,
            ) ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_PANELS)
            val panelHoldOpts = parsePanelHoldOptions(root, type, panelDeclarations.size)
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_PANELS)
            val panels = panelDeclarations.mapIndexed { i, it ->
                PluginPanelDef(
                    id = it.id,
                    name = it.name,
                    iconPath = it.iconPath,
                    entry = it.entry,
                    paramsPath = it.paramsPath,
                    htmlPath = it.htmlPath,
                    width = it.width,
                    height = it.height,
                    description = it.description,
                    shortcut = it.shortcut,
                    holdMode = panelHoldOpts[i].first,
                    holdAnchor = panelHoldOpts[i].second,
                    stylus = it.stylus,
                )
            }
            val dialogs = parseDeclarations(
                root, type, "dialogs", MAX_DIALOGS,
                allowHtml = true,
                widthRange = DIALOG_WIDTH_RANGE,
                heightRange = DIALOG_HEIGHT_RANGE,
            )?.map {
                PluginDialogDef(
                    id = it.id,
                    name = it.name,
                    iconPath = it.iconPath,
                    entry = it.entry,
                    paramsPath = it.paramsPath,
                    htmlPath = it.htmlPath,
                    width = it.width,
                    height = it.height,
                    description = it.description,
                    shortcut = it.shortcut,
                    stylus = it.stylus,
                )
            } ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_DIALOGS)
            val homeWidgets = parseDeclarations(
                root, type, "homeWidgets", MAX_HOME_WIDGETS,
                allowHtml = true,
                heightRange = HOME_WIDGET_HEIGHT_RANGE,
            )?.map {
                PluginHomeWidgetDef(
                    id = it.id,
                    name = it.name,
                    entry = it.entry,
                    iconPath = it.iconPath,
                    htmlPath = it.htmlPath,
                    height = it.height,
                    description = it.description,
                )
            } ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_HOME_WIDGETS)
            val manifest = PluginManifest(
                schemaVersion = schemaVersion,
                id = id,
                name = name,
                version = version,
                minAppVersion = minAppVersion,
                type = type,
                author = author,
                description = description,
                permissions = permissions,
                shaderPath = paths["shader"],
                scriptPath = paths["script"],
                wasmPath = paths["wasm"],
                paramsPath = paths["params"],
                iconPath = paths["icon"],
                palettePath = paths["palette"],
                gradientPath = paths["gradient"],
                patternPath = paths["pattern"],
                i18n = emptyMap(),
                actions = actions,
                brushes = brushes,
                tools = tools,
                panels = panels,
                dialogs = dialogs,
                homeWidgets = homeWidgets,
                license = license,
                homepage = homepage,
                category = category,
                tags = tags,
                maxAppVersion = maxAppVersion,
                apiVersion = apiVersion,
                readmePath = paths["readme"],
                busPublish = bus.first,
                busSubscribe = bus.second,
                settings = settings,
                listeners = listeners,
            )
            if (manifest.primaryEntryPath() == null) {
                val field = when (type) {
                    PluginType.FILTER_SHADER -> "shader"
                    PluginType.SCRIPT_JS -> "script"
                    PluginType.PIXEL_WASM -> "wasm"
                    PluginType.RESOURCE_PACK -> "palette"
                }
                return PluginManifestResult.Err(PluginManifestErrorCode.MISSING_ENTRY, field)
            }

            val i18n = parseI18n(root) ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_I18N)
            return PluginManifestResult.Ok(manifest.copy(i18n = i18n))
        }

        private val PATH_FIELDS = listOf("shader", "script", "wasm", "params", "icon", "palette", "gradient", "pattern", "readme")

        private fun parseOptionalMetadataString(root: JSONObject, field: String): String? {
            if (!root.has(field) || root.isNull(field)) return ""
            val raw = root.opt(field) as? String ?: return null
            return raw.trim()
        }

        private fun parseTags(root: JSONObject): List<String>? {
            if (!root.has("tags") || root.isNull("tags")) return emptyList()
            val arr = root.optJSONArray("tags") ?: return null
            if (arr.length() > MAX_TAGS) return null
            val result = ArrayList<String>(arr.length())
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val raw = arr.opt(i) as? String ?: return null
                val tag = raw.trim()
                if (tag.isEmpty() || tag.length > MAX_TAG_LENGTH) return null
                if (seen.add(tag)) result.add(tag)
            }
            return result
        }

        private fun parsePermissions(root: JSONObject): Set<PluginPermission>? {
            if (!root.has("permissions")) return emptySet()
            val arr = root.optJSONArray("permissions") ?: return null
            val values = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "")
                if (v.isEmpty()) return null
                values.add(v)
            }
            return PluginPermission.parseSet(values)
        }

        private fun parseI18n(root: JSONObject): Map<String, String>? {
            if (!root.has("i18n")) return emptyMap()
            val obj = root.optJSONObject("i18n") ?: return null
            if (obj.length() > MAX_I18N_ENTRIES) return null
            val result = LinkedHashMap<String, String>()
            for (key in obj.keys()) {
                if (!LOCALE_REGEX.matches(key)) return null
                val path = PluginPathGuard.normalize(obj.optString(key, "")) ?: return null
                result[key] = path
            }
            return result
        }

        /**
         * 可选 `actions: [{id, name, entry?, description?, shortcut?}]` (≤[MAX_ACTIONS] 条):
         * id / entry 必须为 ASCII 标识符, id 全表唯一, name 非空且 ≤[MAX_NAME_LENGTH];
         * entry 缺省为 [DEFAULT_SCRIPT_ENTRY]。任何不合法 → null (整份 manifest 拒绝)
         */
        private fun parseActions(root: JSONObject): List<PluginAction>? {
            if (!root.has("actions")) return emptyList()
            val arr = root.optJSONArray("actions") ?: return null
            if (arr.length() > MAX_ACTIONS) return null
            val result = ArrayList<PluginAction>(arr.length())
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: return null
                val id = obj.optString("id", "").trim()
                if (!PluginPathGuard.isValidParamKey(id) || !seen.add(id)) return null
                val name = obj.optString("name", "").trim()
                if (name.isEmpty() || name.length > MAX_NAME_LENGTH) return null
                val entry = if (obj.has("entry")) obj.optString("entry", "").trim() else DEFAULT_SCRIPT_ENTRY
                if (!PluginPathGuard.isValidParamKey(entry)) return null
                val description = parseOptionalItemDescription(obj) ?: return null
                val (shortcutOk, shortcut) = parseOptionalShortcut(obj)
                if (!shortcutOk) return null
                val mode = if (!obj.has("mode") || obj.isNull("mode")) {
                    ACTION_MODE_TAP
                } else {
                    val m = (obj.opt("mode") as? String)?.trim()?.lowercase() ?: return null
                    if (m !in ACTION_MODES) return null
                    m
                }
                val onRelease = if (!obj.has("onRelease") || obj.isNull("onRelease")) {
                    null
                } else {
                    if (mode != ACTION_MODE_HOLD) return null
                    val raw = obj.opt("onRelease") as? String ?: return null
                    val trimmed = raw.trim()
                    if (!PluginPathGuard.isValidParamKey(trimmed)) return null
                    trimmed
                }
                val (stylusOk, stylus) = parseOptionalBoolean(obj, "stylus", true)
                if (!stylusOk) return null
                result.add(PluginAction(id, name, entry, description, shortcut, mode, onRelease, stylus))
            }
            return result
        }

        /**
         * 可选 `tools` / `panels` / `dialogs` 声明 (每类独立计数, ≤ 对应上限):
         *
         * - 仅 [PluginType.SCRIPT_JS] 可声明, 其它类型一旦出现该字段即整份拒绝
         * - id / entry 必须为 ASCII 标识符 (≤64, 见 [PluginPathGuard.isValidParamKey]), id 在本类内唯一
         * - entry 必填 (无默认值, 区别于 actions 的 [DEFAULT_SCRIPT_ENTRY] 兜底; 声明 html 时可省略)
         * - name 非空且 ≤[MAX_NAME_LENGTH]
         * - icon / params 可选; 给出时必须经 [PluginPathGuard.normalize] 规范化 (拒绝 `..`/绝对路径等)
         * - description 可选 (≤[MAX_ITEM_DESCRIPTION_LENGTH]), shortcut 可选 (非空 ≤[MAX_SHORTCUT_LENGTH] 可打印 ASCII)
         *
         * 任何一条不合法 → null (整份 manifest 拒绝)
         */
        private fun parseDeclarations(
            root: JSONObject,
            type: PluginType,
            field: String,
            limit: Int,
            allowHtml: Boolean = false,
            widthRange: IntRange? = null,
            heightRange: IntRange? = null,
        ): List<ParsedDeclaration>? {
            if (!root.has(field)) return emptyList()
            if (type != PluginType.SCRIPT_JS) return null
            val arr = root.optJSONArray(field) ?: return null
            if (arr.length() > limit) return null
            val result = ArrayList<ParsedDeclaration>(arr.length())
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: return null
                val id = obj.optString("id", "").trim()
                if (!PluginPathGuard.isValidParamKey(id) || !seen.add(id)) return null
                val name = obj.optString("name", "").trim()
                if (name.isEmpty() || name.length > MAX_NAME_LENGTH) return null
                val htmlPath = if (allowHtml) {
                    rawOptionalString(obj, "html")?.let { PluginPathGuard.normalize(it) ?: return null }
                } else {
                    if (obj.has("html") && !obj.isNull("html")) return null
                    null
                }
                val rawEntry = rawOptionalString(obj, "entry")?.trim()
                val entry = if (htmlPath != null && rawEntry.isNullOrEmpty()) {
                    ""
                } else {
                    val e = rawEntry.orEmpty()
                    if (!PluginPathGuard.isValidParamKey(e)) return null
                    e
                }
                val iconPath = rawOptionalString(obj, "icon")?.let {
                    PluginPathGuard.normalize(it) ?: return null
                }
                val paramsPath = rawOptionalString(obj, "params")?.let {
                    PluginPathGuard.normalize(it) ?: return null
                }
                val width = if (widthRange != null) {
                    if (!isOptionalIntInRange(obj, "width", widthRange.first, widthRange.last)) return null
                    if (obj.has("width") && !obj.isNull("width")) obj.getInt("width") else null
                } else {
                    null
                }
                val height = if (heightRange != null) {
                    if (!isOptionalIntInRange(obj, "height", heightRange.first, heightRange.last)) return null
                    if (obj.has("height") && !obj.isNull("height")) obj.getInt("height") else null
                } else {
                    null
                }
                val description = parseOptionalItemDescription(obj) ?: return null
                val (shortcutOk, shortcut) = parseOptionalShortcut(obj)
                if (!shortcutOk) return null
                val (stylusOk, stylus) = parseOptionalBoolean(obj, "stylus", true)
                if (!stylusOk) return null
                result.add(
                    ParsedDeclaration(
                        id = id,
                        name = name,
                        iconPath = iconPath,
                        entry = entry,
                        paramsPath = paramsPath,
                        htmlPath = htmlPath,
                        width = width,
                        height = height,
                        description = description,
                        shortcut = shortcut,
                        stylus = stylus,
                    )
                )
            }
            return result
        }

        /** `stroke` 对象允许出现的全部键 (未知键一律 fail-closed: 拼错的回调名绝不能被静默忽略成"没声明") */
        private val STROKE_KEYS = setOf("enabled", "onStart", "onMove", "onEnd", "intervalMs")

        /**
         * 可选 `tools[i].stroke` 声明: `{enabled, onStart, onMove, onEnd, intervalMs}`
         *
         * 与 tools/panels/dialogs 共用的 [parseDeclarations] **完全分开**: 后者不感知 stroke, 三个声明类的
         * 校验规则/错误码保持原样; 这里只按索引与已解析出的 tools 逐条对齐 ([count] 必须等于数组长度,
         * [parseDeclarations] 成功即保证每条都是 JSONObject 且顺序不变)。
         *
         * 规则 (fail-closed, 任何一条不合法 → null → **整份 manifest 拒绝**, 与既有解析器同一风格):
         * - 未给出 `stroke` / 显式 null → 该工具无落笔能力 (行为完全不变)
         * - `stroke` 不是对象, 或含未知键 → 拒绝
         * - `enabled` 缺省 = false (必须显式开启才落笔), 给出时必须是布尔
         * - `enabled:false` → 无落笔能力 (其余回调字段不再校验, 它们不会被宿主调用)
         * - `enabled:true` → onStart / onMove / onEnd 三者都必须是非空 ASCII 标识符
         *   ([PluginPathGuard.isValidParamKey]; 另有 C++ 侧 isSafeEntryName 二次拦截 eval/host 等内建名)
         * - `intervalMs` 可选, 缺省 [MAX_STROKE_INTERVAL_MS]; 给出时必须是 [MIN_STROKE_INTERVAL_MS]..
         *   [MAX_STROKE_INTERVAL_MS] 内的整数 (非数字/越界一律拒绝)
         */
        private fun parseToolStrokes(
            root: JSONObject,
            type: PluginType,
            count: Int,
        ): List<PluginToolStrokeDef?>? {
            if (count == 0) return emptyList()
            // 走到这里说明 parseDeclarations 已确认 type == SCRIPT_JS 且数组长度 = count; 仍按 fail-closed 兜底
            if (type != PluginType.SCRIPT_JS) return null
            val arr = root.optJSONArray("tools") ?: return null
            if (arr.length() != count) return null
            val result = ArrayList<PluginToolStrokeDef?>(count)
            for (i in 0 until count) {
                val obj = arr.optJSONObject(i) ?: return null
                if (!obj.has("stroke") || obj.isNull("stroke")) {
                    result.add(null)
                    continue
                }
                val stroke = obj.opt("stroke") as? JSONObject ?: return null
                val keys = stroke.keys()
                while (keys.hasNext()) {
                    if (keys.next() !in STROKE_KEYS) return null
                }
                val enabled = when {
                    !stroke.has("enabled") || stroke.isNull("enabled") -> false
                    stroke.opt("enabled") is Boolean -> stroke.getBoolean("enabled")
                    else -> return null
                }
                if (!enabled) {
                    result.add(null)
                    continue
                }
                val onStart = parseStrokeCallbackName(stroke, "onStart") ?: return null
                val onMove = parseStrokeCallbackName(stroke, "onMove") ?: return null
                val onEnd = parseStrokeCallbackName(stroke, "onEnd") ?: return null
                if (!isOptionalIntInRange(
                        stroke,
                        "intervalMs",
                        MIN_STROKE_INTERVAL_MS,
                        MAX_STROKE_INTERVAL_MS,
                    )
                ) {
                    return null
                }
                val intervalMs = if (stroke.has("intervalMs") && !stroke.isNull("intervalMs")) {
                    stroke.getInt("intervalMs")
                } else {
                    MAX_STROKE_INTERVAL_MS
                }
                result.add(PluginToolStrokeDef(onStart, onMove, onEnd, intervalMs))
            }
            return result
        }

        /** 落笔回调函数名: 必填、必须是 ASCII 标识符 (空白/非字符串/非法标识符 → null → 整份拒绝) */
        private fun parseStrokeCallbackName(stroke: JSONObject, field: String): String? {
            if (!stroke.has(field) || stroke.isNull(field)) return null
            val raw = stroke.opt(field) as? String ?: return null
            val name = raw.trim()
            if (!PluginPathGuard.isValidParamKey(name)) return null
            return name
        }

        private fun parseOptionalItemDescription(obj: JSONObject): String? {
            if (!obj.has("description") || obj.isNull("description")) return ""
            val raw = obj.opt("description") as? String ?: return null
            val desc = raw.trim()
            if (desc.length > MAX_ITEM_DESCRIPTION_LENGTH) return null
            return desc
        }

        private fun parseOptionalShortcut(obj: JSONObject): Pair<Boolean, String?> {
            if (!obj.has("shortcut") || obj.isNull("shortcut")) return true to null
            val raw = obj.opt("shortcut") as? String ?: return false to null
            if (!raw.all { it.code in 0x20..0x7E }) return false to null
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.length > MAX_SHORTCUT_LENGTH) return false to null
            return true to trimmed
        }

        private fun isOptionalIntInRange(obj: JSONObject, field: String, min: Int, max: Int): Boolean {
            if (!obj.has(field) || obj.isNull(field)) return true
            val v = obj.opt(field) as? Number ?: return false
            val d = v.toDouble()
            return d.isFinite() && d == kotlin.math.floor(d) && d >= min.toDouble() && d <= max.toDouble()
        }

        /** 读取可选字符串字段的原文; 缺省或显式 JSON null → null (避免被 optString 兜底成字面量 "null") */
        private fun rawOptionalString(obj: JSONObject, field: String): String? {
            if (!obj.has(field) || obj.isNull(field)) return null
            return obj.optString(field, "")
        }

        /**
         * 可选 `brushes: ["brushes/x.kpp", …]` (≤[MAX_BRUSH_ENTRIES] 条):
         * 每条经路径守卫规范化, 扩展名限 [BRUSH_EXTENSIONS] (大小写不敏感), 不允许重复
         */
        private fun parseBrushes(root: JSONObject): List<String>? {
            if (!root.has("brushes")) return emptyList()
            val arr = root.optJSONArray("brushes") ?: return null
            if (arr.length() > MAX_BRUSH_ENTRIES) return null
            val result = ArrayList<String>(arr.length())
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val path = PluginPathGuard.normalize(arr.optString(i, "")) ?: return null
                val ext = path.substringAfterLast('.', "").lowercase()
                if (ext !in BRUSH_EXTENSIONS || !seen.add(path)) return null
                result.add(path)
            }
            return result
        }

        /**
         * 可选 `bus: { publish: [...], subscribe: [...] }` 跨插件消息总线主题声明。
         *
         * 规则 (fail-closed, 任何一条不合法 → null → **整份 manifest 拒绝**, 与既有解析器同一风格):
         * - 未给出 `bus` / 显式 null → 两个集合都为空 (运行时任何 emit / poll 一律拒绝)
         * - `bus` 不是对象, 或含 [BUS_KEYS] 之外的未知键 → 拒绝
         * - 声明了 `bus` 却没声明 `plugin_bus` 权限 → 拒绝 (权限与主题声明两者都要, 缺一永远不可用)
         * - publish / subscribe 给出时必须是字符串数组, 元素必须是非空字符串 (不做 optString 兜底)
         * - 每个主题必须过 [isValidBusTopic] (小写点分段白名单, ≤[MAX_BUS_TOPIC_LENGTH], 无通配符);
         *   **不做 trim** —— 主题名里的空白一律拒绝, 避免"清单里写的"与"运行时传的"不是同一个值
         * - 同一列表内不允许重复; 每条列表 ≤[MAX_BUS_TOPICS]
         */
        private fun parseBus(
            root: JSONObject,
            permissions: Set<PluginPermission>,
        ): Pair<Set<String>, Set<String>>? {
            if (!root.has("bus") || root.isNull("bus")) return emptySet<String>() to emptySet()
            val obj = root.opt("bus") as? JSONObject ?: return null
            val keys = obj.keys()
            while (keys.hasNext()) {
                if (keys.next() !in BUS_KEYS) return null
            }
            if (PluginPermission.PLUGIN_BUS !in permissions) return null
            val publish = parseBusTopics(obj, "publish") ?: return null
            val subscribe = parseBusTopics(obj, "subscribe") ?: return null
            return publish to subscribe
        }

        private fun parseBusTopics(bus: JSONObject, field: String): Set<String>? {
            if (!bus.has(field) || bus.isNull(field)) return emptySet()
            val arr = bus.optJSONArray(field) ?: return null
            if (arr.length() > MAX_BUS_TOPICS) return null
            val result = LinkedHashSet<String>(arr.length())
            for (i in 0 until arr.length()) {
                val raw = arr.opt(i) as? String ?: return null
                if (!isValidBusTopic(raw) || !result.add(raw)) return null
            }
            return result
        }

        /**
         * 可选 `settings: { params?, entry?, html?, height? }` 独立持久化设置页声明。
         *
         * 规则 (fail-closed):
         * - 未给出 `settings` / 显式 null -> 返回 `(true, null)`
         * - 含未知键 -> 拒绝
         * - params / entry / html 至少给出其一
         * - `entry` 与 `html` 仅允许 `PluginType.SCRIPT_JS`
         * - `params` / `html` 走 [PluginPathGuard.normalize]; `entry` 走 [PluginPathGuard.isValidParamKey]
         * - `height` 可选, 需落在 [DIALOG_HEIGHT_RANGE]
         */
        private fun parseSettings(root: JSONObject, type: PluginType): Pair<Boolean, PluginSettingsDef?> {
            if (!root.has("settings") || root.isNull("settings")) return true to null
            val obj = root.opt("settings") as? JSONObject ?: return false to null
            val keys = obj.keys()
            while (keys.hasNext()) {
                if (keys.next() !in SETTINGS_KEYS) return false to null
            }
            val paramsPath = rawOptionalString(obj, "params")?.let {
                PluginPathGuard.normalize(it) ?: return false to null
            }
            val htmlPath = rawOptionalString(obj, "html")?.let {
                if (type != PluginType.SCRIPT_JS) return false to null
                PluginPathGuard.normalize(it) ?: return false to null
            }
            val entry = rawOptionalString(obj, "entry")?.let {
                if (type != PluginType.SCRIPT_JS) return false to null
                val trimmed = it.trim()
                if (!PluginPathGuard.isValidParamKey(trimmed)) return false to null
                trimmed
            }
            if (paramsPath == null && htmlPath == null && entry == null) return false to null
            if (!isOptionalIntInRange(obj, "height", DIALOG_HEIGHT_RANGE.first, DIALOG_HEIGHT_RANGE.last)) {
                return false to null
            }
            val height = if (obj.has("height") && !obj.isNull("height")) obj.getInt("height") else null
            return true to PluginSettingsDef(
                paramsPath = paramsPath,
                entry = entry,
                htmlPath = htmlPath,
                height = height,
            )
        }

        private fun parseOptionalBoolean(obj: JSONObject, field: String, defaultValue: Boolean): Pair<Boolean, Boolean> {
            if (!obj.has(field) || obj.isNull(field)) return true to defaultValue
            val v = obj.opt(field) as? Boolean ?: return false to defaultValue
            return true to v
        }

        private fun parseToolHoldTemporary(root: JSONObject, type: PluginType, count: Int): List<Boolean>? {
            if (count == 0) return emptyList()
            if (type != PluginType.SCRIPT_JS) return null
            val arr = root.optJSONArray("tools") ?: return null
            if (arr.length() != count) return null
            val out = ArrayList<Boolean>(count)
            for (i in 0 until count) {
                val obj = arr.optJSONObject(i) ?: return null
                val (ok, v) = parseOptionalBoolean(obj, "holdTemporary", false)
                if (!ok) return null
                out.add(v)
            }
            return out
        }

        private fun parsePanelHoldOptions(
            root: JSONObject,
            type: PluginType,
            count: Int,
        ): List<Pair<Boolean, String?>>? {
            if (count == 0) return emptyList()
            if (type != PluginType.SCRIPT_JS) return null
            val arr = root.optJSONArray("panels") ?: return null
            if (arr.length() != count) return null
            val out = ArrayList<Pair<Boolean, String?>>(count)
            for (i in 0 until count) {
                val obj = arr.optJSONObject(i) ?: return null
                val (holdOk, holdMode) = parseOptionalBoolean(obj, "holdMode", false)
                if (!holdOk) return null
                val holdAnchor = if (!obj.has("holdAnchor") || obj.isNull("holdAnchor")) {
                    null
                } else {
                    if (!holdMode) return null
                    val raw = (obj.opt("holdAnchor") as? String)?.trim()?.lowercase() ?: return null
                    if (raw !in PANEL_HOLD_ANCHORS) return null
                    raw
                }
                out.add(holdMode to holdAnchor)
            }
            return out
        }

        private fun parseListeners(
            root: JSONObject,
            type: PluginType,
            permissions: Set<PluginPermission>,
        ): List<PluginEventListenerDef>? {
            if (!root.has("listeners") || root.isNull("listeners")) return emptyList()
            if (type != PluginType.SCRIPT_JS || PluginPermission.DOCUMENT_META !in permissions) return null
            val arr = root.optJSONArray("listeners") ?: return null
            if (arr.length() > MAX_LISTENERS) return null
            val out = ArrayList<PluginEventListenerDef>(arr.length())
            val seen = HashSet<Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: return null
                val keys = obj.keys()
                while (keys.hasNext()) {
                    if (keys.next() !in LISTENER_KEYS) return null
                }
                val event = (obj.opt("event") as? String)?.trim() ?: return null
                if (event !in SUPPORTED_LISTENER_EVENTS) return null
                val entry = (obj.opt("entry") as? String)?.trim() ?: return null
                if (!PluginPathGuard.isValidParamKey(entry)) return null
                if (!isOptionalIntInRange(obj, "throttleMs", MIN_LISTENER_THROTTLE_MS, MAX_LISTENER_THROTTLE_MS)) {
                    return null
                }
                val throttleMs = if (obj.has("throttleMs") && !obj.isNull("throttleMs")) {
                    obj.getInt("throttleMs")
                } else {
                    DEFAULT_LISTENER_THROTTLE_MS
                }
                if (!seen.add(event to entry)) return null
                out.add(PluginEventListenerDef(event = event, entry = entry, throttleMs = throttleMs))
            }
            return out
        }
    }
}

enum class PluginManifestErrorCode {
    INVALID_JSON,
    MISSING_FIELD,
    INVALID_ID,
    INVALID_VERSION,
    UNSUPPORTED_SCHEMA,
    UNSUPPORTED_API_VERSION,
    INVALID_METADATA,
    UNKNOWN_TYPE,
    UNKNOWN_PERMISSION,
    MISSING_ENTRY,
    UNSAFE_PATH,
    FIELD_TOO_LONG,
    INVALID_I18N,
    INVALID_ACTIONS,
    INVALID_BRUSHES,
    INVALID_TOOLS,
    INVALID_PANELS,
    INVALID_DIALOGS,
    INVALID_BUS,
    INVALID_SETTINGS,
    INVALID_LISTENERS,
    INVALID_HOME_WIDGETS,
}

sealed class PluginManifestResult {
    data class Ok(val manifest: PluginManifest) : PluginManifestResult()
    data class Err(val code: PluginManifestErrorCode, val detail: String? = null) : PluginManifestResult()
}
