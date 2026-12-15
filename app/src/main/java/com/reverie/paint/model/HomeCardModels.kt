/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import com.reverie.paint.model.plugin.PluginPathGuard

/**
 * 主页可自定义卡片类型。
 */
enum class HomeCardId(val key: String) {
    CONTINUE_ARTWORK("continue_artwork"),
    DAILY_QUOTE("daily_quote"),
    CREATION_RHYTHM("creation_rhythm"),
    STUDIO_NEWS("studio_news"),
    QUICK_CANVAS("quick_canvas"),
    STUDIO_SHORTCUTS("studio_shortcuts"),
    COLOR_INSPIRATION("color_inspiration"),
    TOP_BRUSHES("top_brushes"),
    CREATION_MILESTONES("creation_milestones"),
    ;

    companion object {
        val DEFAULT_ORDER: List<HomeCardId> = listOf(
            CONTINUE_ARTWORK,
            DAILY_QUOTE,
            CREATION_RHYTHM,
            STUDIO_NEWS,
            QUICK_CANVAS,
            STUDIO_SHORTCUTS,
            COLOR_INSPIRATION,
            TOP_BRUSHES,
            CREATION_MILESTONES,
        )

        /** 额外扩展卡片默认收纳在“可添加托盘”，保持首屏克制留白，用户可随时点选添回并拖拽排序 */
        val DEFAULT_HIDDEN: Set<HomeCardId> = setOf(
            COLOR_INSPIRATION,
            TOP_BRUSHES,
            CREATION_MILESTONES,
        )

        fun fromKey(key: String?): HomeCardId? = entries.firstOrNull { it.key == key }
    }
}

/**
 * 主页卡片键: 内建卡片使用稳定类型，插件小组件使用 `plugin:<pluginId>:<widgetId>`
 *
 * 统一为密封类型后，内建卡片与插件小组件可以在同一份布局里自由混排、拖拽与持久化。
 */
sealed interface HomeCardKey {
    val key: String

    data class Builtin(val id: HomeCardId) : HomeCardKey {
        override val key: String get() = id.key
    }

    data class PluginWidget(val pluginId: String, val widgetId: String) : HomeCardKey {
        override val key: String get() = pluginWidgetCardKey(pluginId, widgetId)
    }

    companion object {
        const val PLUGIN_PREFIX = "plugin:"

        fun builtin(id: HomeCardId): Builtin = Builtin(id)

        fun pluginWidget(pluginId: String, widgetId: String): PluginWidget = PluginWidget(pluginId, widgetId)

        /** 解析持久化的键; 未知键或非法插件键一律返回 null (兼容旧配置时忽略) */
        fun fromKey(key: String?): HomeCardKey? {
            if (key.isNullOrBlank()) return null
            HomeCardId.fromKey(key)?.let { return Builtin(it) }
            if (!key.startsWith(PLUGIN_PREFIX)) return null
            val rest = key.removePrefix(PLUGIN_PREFIX)
            val sep = rest.indexOf(':')
            if (sep <= 0 || sep >= rest.lastIndex) return null
            val pluginId = rest.substring(0, sep)
            val widgetId = rest.substring(sep + 1)
            if (!PluginPathGuard.isValidPluginId(pluginId)) return null
            if (!PluginPathGuard.isValidParamKey(widgetId)) return null
            return PluginWidget(pluginId, widgetId)
        }
    }
}

fun pluginWidgetCardKey(pluginId: String, widgetId: String): String = "plugin:$pluginId:$widgetId"

/**
 * 主页卡片排序与显隐配置（纯 Kotlin 模型，便于持久化与单测）。
 *
 * [order] / [hidden] 保存的是“用户配置”: 内建卡片始终补齐，插件小组件键即使对应插件暂时停用也保留，
 * 重新启用后恢复原来的位置与显隐；当前实际可用的插件小组件由调用方通过 [availablePluginWidgets] 传入。
 */
data class HomeCardLayoutConfig(
    val order: List<HomeCardKey> = HomeCardId.DEFAULT_ORDER.map { HomeCardKey.Builtin(it) },
    val hidden: Set<HomeCardKey> = HomeCardId.DEFAULT_HIDDEN.map { HomeCardKey.Builtin(it) }.toSet(),
) {
    fun normalized(): HomeCardLayoutConfig {
        val seen = LinkedHashSet<HomeCardKey>()
        for (key in order) {
            seen.add(key)
        }
        for (id in HomeCardId.DEFAULT_ORDER) {
            seen.add(HomeCardKey.Builtin(id))
        }
        return copy(order = seen.toList())
    }

    /**
     * 当前可用的完整卡片顺序: 内建卡片 + 已配置且仍可用的插件小组件，末尾追加新出现的插件小组件。
     */
    fun effectiveOrder(
        availablePluginWidgets: List<HomeCardKey.PluginWidget> = emptyList(),
    ): List<HomeCardKey> {
        val norm = normalized()
        val available = availablePluginWidgets.toSet()
        val seen = LinkedHashSet<HomeCardKey>()
        for (key in norm.order) {
            when (key) {
                is HomeCardKey.Builtin -> seen.add(key)
                is HomeCardKey.PluginWidget -> if (key in available) seen.add(key)
            }
        }
        for (widget in availablePluginWidgets) {
            seen.add(widget)
        }
        return seen.toList()
    }

    /**
     * 当前生效的隐藏集合: 新出现、尚未写入过配置的插件小组件默认收纳进托盘，避免自动打乱用户主页。
     */
    fun effectiveHidden(
        availablePluginWidgets: List<HomeCardKey.PluginWidget> = emptyList(),
    ): Set<HomeCardKey> {
        val norm = normalized()
        val savedKeys = norm.order.toSet()
        return norm.hidden + availablePluginWidgets.filter { it !in savedKeys }
    }

    fun visibleCards(
        availablePluginWidgets: List<HomeCardKey.PluginWidget> = emptyList(),
    ): List<HomeCardKey> {
        val hiddenEffective = effectiveHidden(availablePluginWidgets)
        val visible = effectiveOrder(availablePluginWidgets).filter { it !in hiddenEffective }
        if (visible.isNotEmpty()) return visible
        // 兜底: 至少展示一张卡片 (例如唯一可见的插件小组件随着插件停用而隐藏)
        return listOf(HomeCardKey.Builtin(HomeCardId.DEFAULT_ORDER.first()))
    }

    fun hiddenCards(
        availablePluginWidgets: List<HomeCardKey.PluginWidget> = emptyList(),
    ): List<HomeCardKey> {
        val visibleSet = visibleCards(availablePluginWidgets).toSet()
        return effectiveOrder(availablePluginWidgets).filter { it !in visibleSet }
    }

    fun isVisible(
        id: HomeCardKey,
        availablePluginWidgets: List<HomeCardKey.PluginWidget> = emptyList(),
    ): Boolean = id in visibleCards(availablePluginWidgets)

    fun toggleVisibility(
        id: HomeCardKey,
        availablePluginWidgets: List<HomeCardKey.PluginWidget> = emptyList(),
    ): HomeCardLayoutConfig {
        val norm = normalized()
        val hiddenEffective = effectiveHidden(availablePluginWidgets)
        val shown = visibleCards(availablePluginWidgets)
        if (id in hiddenEffective) {
            if (id is HomeCardKey.PluginWidget &&
                shown.count { it is HomeCardKey.PluginWidget } >= MAX_VISIBLE_PLUGIN_WIDGETS
            ) {
                return norm
            }
            val nextOrder = if (id in norm.order) norm.order else norm.order + id
            return norm.copy(order = nextOrder, hidden = norm.hidden - id)
        }
        // 至少保留一张卡片，避免主页完全空白
        if (shown.size <= 1) return norm
        val nextOrder = if (id in norm.order) norm.order else norm.order + id
        return norm.copy(order = nextOrder, hidden = norm.hidden + id)
    }

    fun move(
        id: HomeCardKey,
        delta: Int,
        availablePluginWidgets: List<HomeCardKey.PluginWidget> = emptyList(),
    ): HomeCardLayoutConfig {
        val norm = normalized()
        val list = norm.order.toMutableList()
        val idx = list.indexOf(id)
        if (idx < 0) return norm
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (target == idx) return norm
        list.removeAt(idx)
        list.add(target, id)
        return norm.copy(order = list)
    }

    fun moveTo(
        from: HomeCardKey,
        to: HomeCardKey,
        availablePluginWidgets: List<HomeCardKey.PluginWidget> = emptyList(),
    ): HomeCardLayoutConfig {
        if (from == to) return this
        val norm = normalized()
        val effective = effectiveOrder(availablePluginWidgets)
        if (from !in effective || to !in effective) return norm
        val list = norm.order.toMutableList()
        if (from !in list) list.add(from)
        if (to !in list) list.add(to)
        val fromIdx = list.indexOf(from)
        val toIdx = list.indexOf(to)
        if (fromIdx < 0 || toIdx < 0) return norm
        list.removeAt(fromIdx)
        list.add(toIdx.coerceIn(0, list.size), from)
        return norm.copy(order = list)
    }

    /** 移除某个插件的全部主页小组件配置 (卸载时调用) */
    fun withoutPluginWidgets(pluginId: String): HomeCardLayoutConfig {
        val norm = normalized()
        val filteredOrder = norm.order.filterNot {
            it is HomeCardKey.PluginWidget && it.pluginId == pluginId
        }
        val filteredHidden = norm.hidden.filterNotTo(LinkedHashSet()) {
            it is HomeCardKey.PluginWidget && it.pluginId == pluginId
        }
        return HomeCardLayoutConfig(order = filteredOrder, hidden = filteredHidden).normalized()
    }

    fun toJson(): String {
        val norm = normalized()
        val orderArr = norm.order.joinToString(",") { "\"${it.key}\"" }
        val hiddenArr = norm.hidden.joinToString(",") { "\"${it.key}\"" }
        return """{"order":[$orderArr],"hidden":[$hiddenArr]}"""
    }

    companion object {
        /** 主页同时展示的插件小组件上限 (每个小组件会持有独立的常驻 QuickJS 沙盒) */
        const val MAX_VISIBLE_PLUGIN_WIDGETS = 4

        fun fromJson(raw: String?): HomeCardLayoutConfig {
            if (raw.isNullOrBlank()) return HomeCardLayoutConfig()
            return try {
                fun parseArray(field: String): List<HomeCardKey> {
                    val m = Regex(""""$field"\s*:\s*\[([^\]]*)]""").find(raw) ?: return emptyList()
                    return Regex(""""([^"]+)"""")
                        .findAll(m.groupValues[1])
                        .mapNotNull { HomeCardKey.fromKey(it.groupValues[1]) }
                        .toList()
                }
                val parsedOrder = parseArray("order")
                val parsedHidden = parseArray("hidden").toMutableSet()
                // 兼容旧配置：新增的扩展卡片若不在旧 order 中，默认放进托盘不强行挤占旧布局
                val savedSet = parsedOrder.toSet()
                for (extra in HomeCardId.DEFAULT_HIDDEN) {
                    val key = HomeCardKey.Builtin(extra)
                    if (key !in savedSet) {
                        parsedHidden.add(key)
                    }
                }
                val base = HomeCardLayoutConfig(
                    order = parsedOrder.ifEmpty { HomeCardId.DEFAULT_ORDER.map { HomeCardKey.Builtin(it) } },
                    hidden = parsedHidden,
                ).normalized()
                val hasAnyVisible = base.effectiveOrder().any { it !in base.effectiveHidden() }
                if (!hasAnyVisible) {
                    base.copy(hidden = HomeCardId.DEFAULT_HIDDEN.map { HomeCardKey.Builtin(it) }.toSet())
                } else {
                    base
                }
            } catch (_: Throwable) {
                HomeCardLayoutConfig()
            }
        }
    }
}

/**
 * 主页资讯/动态条目模型（当前接入本地更新日志，后续可直接对接远端新闻/社区公告）。
 */
data class StudioNewsItem(
    val id: String,
    val tag: String,
    val title: String,
    val summary: String,
)
