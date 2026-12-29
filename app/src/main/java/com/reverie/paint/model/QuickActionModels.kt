/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.reverie.paint.R

@get:StringRes
val QuickAction.titleRes: Int
    get() = when (this) {
        QuickAction.LOCK_VIEW -> R.string.quick_action_lock_view
        QuickAction.FLIP_H -> R.string.quick_action_flip_h
        QuickAction.FLIP_V -> R.string.quick_action_flip_v
        QuickAction.RESET_VIEW -> R.string.quick_action_reset_view
        QuickAction.ZOOM_IN -> R.string.quick_action_zoom_in
        QuickAction.ZOOM_OUT -> R.string.quick_action_zoom_out
        QuickAction.ROTATE_CCW -> R.string.quick_action_rotate_ccw
        QuickAction.ROTATE_CW -> R.string.quick_action_rotate_cw
        QuickAction.UNDO -> R.string.quick_action_undo
        QuickAction.REDO -> R.string.quick_action_redo
        QuickAction.TOGGLE_ERASER -> R.string.quick_action_toggle_eraser
        QuickAction.ERASER_MODE -> R.string.quick_action_eraser_mode
        QuickAction.LAST_TOOL -> R.string.quick_action_last_tool
        QuickAction.PICK_COLOR -> R.string.quick_action_pick_color
        QuickAction.SWAP_COLOR -> R.string.quick_action_swap_color
        QuickAction.BRUSH_SIZE_INC -> R.string.quick_action_brush_size_inc
        QuickAction.BRUSH_SIZE_DEC -> R.string.quick_action_brush_size_dec
        QuickAction.ALPHA_LOCK -> R.string.quick_action_alpha_lock
        QuickAction.NEW_LAYER -> R.string.quick_action_new_layer
        QuickAction.DUPLICATE_LAYER -> R.string.quick_action_duplicate_layer
        QuickAction.MERGE_DOWN -> R.string.quick_action_merge_down
        QuickAction.CLEAR_LAYER -> R.string.quick_action_clear_layer
        QuickAction.DISABLE_TOUCH -> R.string.quick_action_disable_touch
        QuickAction.TOGGLE_QUICK_COLOR -> R.string.quick_action_toggle_quick_color
        QuickAction.TOGGLE_QUICK_OKLCH -> R.string.quick_action_toggle_quick_oklch
        QuickAction.TOGGLE_QUICK_LAYER -> R.string.quick_action_toggle_quick_layer
        QuickAction.PAN -> R.string.quick_action_pan
        QuickAction.PLUGIN_WINDOW -> R.string.quick_action_plugin_window
    }

@get:DrawableRes
val QuickAction.iconRes: Int
    get() = when (this) {
        QuickAction.LOCK_VIEW -> R.drawable.ic_lock
        QuickAction.FLIP_H -> R.drawable.ic_flip_horizontal
        QuickAction.FLIP_V -> R.drawable.ic_flip_vertical
        QuickAction.RESET_VIEW -> R.drawable.ic_focus_view
        QuickAction.ZOOM_IN -> R.drawable.ic_zoom_in
        QuickAction.ZOOM_OUT -> R.drawable.ic_zoom_out
        QuickAction.ROTATE_CCW -> R.drawable.ic_rotate_ccw
        QuickAction.ROTATE_CW -> R.drawable.ic_rotate_cw
        QuickAction.UNDO -> R.drawable.ic_undo
        QuickAction.REDO -> R.drawable.ic_redo
        QuickAction.TOGGLE_ERASER -> R.drawable.ic_eraser
        QuickAction.ERASER_MODE -> R.drawable.ic_eraser_mode
        QuickAction.LAST_TOOL -> R.drawable.ic_last_tool
        QuickAction.PICK_COLOR -> R.drawable.ic_picker
        QuickAction.SWAP_COLOR -> R.drawable.ic_swap_colors
        QuickAction.BRUSH_SIZE_INC -> R.drawable.ic_plus
        QuickAction.BRUSH_SIZE_DEC -> R.drawable.ic_minus
        QuickAction.ALPHA_LOCK -> R.drawable.ic_alpha_lock
        QuickAction.NEW_LAYER -> R.drawable.ic_square_plus
        QuickAction.DUPLICATE_LAYER -> R.drawable.ic_copy
        QuickAction.MERGE_DOWN -> R.drawable.ic_merge_down
        QuickAction.CLEAR_LAYER -> R.drawable.ic_clear_layer
        QuickAction.DISABLE_TOUCH -> R.drawable.ic_touch_off
        QuickAction.TOGGLE_QUICK_COLOR -> R.drawable.ic_palette
        QuickAction.TOGGLE_QUICK_OKLCH -> R.drawable.ic_oklch
        QuickAction.TOGGLE_QUICK_LAYER -> R.drawable.ic_quick_layer
        QuickAction.PAN -> R.drawable.ic_hand
        QuickAction.PLUGIN_WINDOW -> R.drawable.ic_plugin
    }

/** 快捷面板布局模式 */
enum class QuickActionLayoutMode(val id: String, @param:StringRes val labelRes: Int) {
    ROW("row", R.string.quick_action_layout_row),             // 单行胶囊
    COLUMN("column", R.string.quick_action_layout_column),       // 单列胶囊
    GRID_2("grid_2", R.string.quick_action_layout_grid_2),       // 2 列网格 (圆角矩形)
    GRID_3("grid_3", R.string.quick_action_layout_grid_3),       // 3 列网格 (圆角矩形)
    ;

    companion object {
        fun fromId(id: String): QuickActionLayoutMode = entries.find { it.id == id } ?: COLUMN
    }
}

/**
 * 快捷操作单行/单列/网格的最大可视长度与屏幕安全区约束（纯逻辑，无 Android 依赖）。
 */
object QuickActionScrollSpec {
    const val DEFAULT_MAX_VISIBLE = 8
    const val MIN_VISIBLE = 3
    const val MAX_VISIBLE = 16
    val PRESET_LIMITS = listOf(4, 6, 8, 10, 12)

    fun clampVisibleCount(count: Int): Int = count.coerceIn(MIN_VISIBLE, MAX_VISIBLE)

    /**
     * 计算快捷操作列表（LazyRow / LazyColumn）允许占用的最大长度（dp）。
     * 单行/单列先按用户配置的 [maxVisibleCount] 计算目标长度，再叠加宿主页安全区硬上限，
     * 防止大缩放、开启文字标签或竖屏下撑出屏幕导致无法拖动或无法进入设置。
     */
    fun maxStripLengthDp(
        maxVisibleCount: Int,
        layoutMode: QuickActionLayoutMode,
        showLabels: Boolean,
        uiScale: Float,
        hostWidthDp: Float,
        hostHeightDp: Float,
    ): Float {
        val clamped = clampVisibleCount(maxVisibleCount)
        val scale = uiScale.coerceIn(0.7f, 1.35f)
        val gap = 4f * scale
        return when (layoutMode) {
            QuickActionLayoutMode.ROW -> {
                val cellW = (if (showLabels) 52f else 38f) * scale
                val configured = clamped * cellW + (clamped - 1) * gap + 4f * scale
                val safeMax = (hostWidthDp - (32f * scale + 32f)).coerceAtLeast(cellW)
                minOf(configured, safeMax)
            }
            QuickActionLayoutMode.COLUMN -> {
                val cellH = (if (showLabels) 46f else 38f) * scale
                val configured = clamped * cellH + (clamped - 1) * gap + 4f * scale
                val safeMax = (hostHeightDp - (32f * scale + 96f)).coerceAtLeast(cellH)
                minOf(configured, safeMax)
            }
            QuickActionLayoutMode.GRID_2, QuickActionLayoutMode.GRID_3 -> {
                val cellH = (if (showLabels) 46f else 38f) * scale
                (hostHeightDp - (44f * scale + 96f)).coerceAtLeast(cellH * 2f + gap)
            }
        }
    }
}

/** 快捷操作面板的用户配置数据模型 */
data class QuickActionsConfig(
    val actionIds: List<String> = QuickAction.DEFAULT_ACTIONS.map { it.id },
    val layoutMode: QuickActionLayoutMode = QuickActionLayoutMode.COLUMN,
    val showLabels: Boolean = false,
    val uiScale: Float = 1.0f,
    val maxVisibleCount: Int = QuickActionScrollSpec.DEFAULT_MAX_VISIBLE,
) {
    /** 仅包含内置 [QuickAction] 枚举项的兼容视图 */
    val actions: List<QuickAction>
        get() = actionIds.mapNotNull { QuickAction.fromId(it) }
}

/**
 * 快捷操作动作解析与高级动作目录（桥接 [QuickAction] 与 [ALL_SHORTCUT_DEFINITIONS]）。
 */
object QuickActionCatalog {
    const val CUSTOM_ICON_KEY_PREFIX = "qa:"

    /** 插件动态动作 id 前缀: `plugin:<pluginId>` (整插件) / `plugin:<pluginId>:<actionId>` (单动作) */
    const val PLUGIN_ID_PREFIX = "plugin:"

    /** 动态动作 (插件脚本等): 由 core 层注册, model 只持有数据保持纯 Kotlin */
    data class DynamicAction(val id: String, val title: String, @param:DrawableRes val iconRes: Int)

    /** 解析后的插件动作引用: [actionId] 为 null 表示整插件主入口 */
    data class PluginActionRef(val pluginId: String, val actionId: String?)

    /** 组装插件动态动作 id (actionId=null → 整插件) */
    fun pluginQuickActionId(pluginId: String, actionId: String? = null): String =
        if (actionId == null) "$PLUGIN_ID_PREFIX$pluginId" else "$PLUGIN_ID_PREFIX$pluginId:$actionId"

    /**
     * 解析插件动态动作 id; 非插件 id 或畸形 (空段) 返回 null。
     * 插件 id 字符集不含 ':' (见 PluginPathGuard.isValidPluginId), 故按首个冒号切分无歧义
     */
    fun parsePluginQuickActionId(id: String): PluginActionRef? {
        if (!id.startsWith(PLUGIN_ID_PREFIX)) return null
        val rest = id.substring(PLUGIN_ID_PREFIX.length)
        if (rest.isEmpty()) return null
        val sep = rest.indexOf(':')
        if (sep < 0) return PluginActionRef(rest, null)
        val pluginId = rest.substring(0, sep)
        val actionId = rest.substring(sep + 1)
        if (pluginId.isEmpty() || actionId.isEmpty()) return null
        return PluginActionRef(pluginId, actionId)
    }

    private val dynamicActions = LinkedHashMap<String, DynamicAction>()

    fun registerDynamic(id: String, title: String, @DrawableRes iconRes: Int) {
        dynamicActions[id] = DynamicAction(id, title, iconRes)
    }

    fun retainDynamic(ids: Set<String>) {
        dynamicActions.keys.retainAll(ids)
    }

    fun dynamicAction(id: String): DynamicAction? = dynamicActions[id]

    fun dynamicActions(): List<DynamicAction> = dynamicActions.values.toList()

    private val shortcutMap: Map<String, ShortcutDefinition> by lazy {
        ALL_SHORTCUT_DEFINITIONS.associateBy { it.id }
    }

    fun customIconKey(actionId: String): String = "$CUSTOM_ICON_KEY_PREFIX$actionId"

    fun isSupportedActionId(id: String): Boolean =
        QuickAction.fromId(id) != null || shortcutMap.containsKey(id) || dynamicActions.containsKey(id)

    /** 冷启动从 prefs 恢复时保留尚未异步扫描完毕的插件动作 */
    fun isPersistedActionIdAllowed(id: String): Boolean =
        isSupportedActionId(id) || id.startsWith(PLUGIN_ID_PREFIX) || id.startsWith(PLUGIN_SHORTCUT_ID_PREFIX)

    @StringRes
    fun resolveTitleRes(actionId: String): Int? =
        QuickAction.fromId(actionId)?.titleRes ?: shortcutMap[actionId]?.nameRes

    /** 内置动作与快捷键目录的高级动作共用同一清空入口。 */
    fun isClearLayer(actionId: String): Boolean = actionId == QuickAction.CLEAR_LAYER.id || actionId == "layer_clear"

    @DrawableRes
    fun resolveDefaultIconRes(actionId: String): Int? = when {
        isClearLayer(actionId) -> QuickAction.CLEAR_LAYER.iconRes
        actionId == "cut" -> R.drawable.ic_cut
        actionId == "copy" -> R.drawable.ic_copy
        actionId == "paste" -> R.drawable.ic_paste
        else -> QuickAction.fromId(actionId)?.iconRes ?: dynamicActions[actionId]?.iconRes
    }

    fun resolveShortcut(actionId: String): ShortcutDefinition? =
        shortcutMap[actionId] ?: findShortcutDefinition(actionId)

    val advancedCategories: List<ShortcutCategory> =
        ShortcutCategory.entries.filter { it != ShortcutCategory.PLUGINS }

    fun advancedActionsFor(category: ShortcutCategory? = null): List<ShortcutDefinition> =
        if (category == null) ALL_SHORTCUT_DEFINITIONS else ALL_SHORTCUT_DEFINITIONS.filter { it.category == category }

    /** Extra entries lead the All tab. A category shows only shortcuts in that category. */
    fun availableActionIds(
        category: ShortcutCategory?,
        currentActionIds: List<String>,
        additionalActionIds: List<String> = emptyList(),
    ): List<String> {
        val ids = linkedSetOf<String>()
        if (category == null) ids.addAll(additionalActionIds)
        advancedActionsFor(category).mapTo(ids) { it.id }
        ids.removeAll(currentActionIds.toSet())
        return ids.toList()
    }
}
