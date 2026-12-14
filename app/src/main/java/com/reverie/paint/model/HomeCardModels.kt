/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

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
 * 主页卡片排序与显隐配置（纯 Kotlin 模型，便于持久化与单测）。
 */
data class HomeCardLayoutConfig(
    val order: List<HomeCardId> = HomeCardId.DEFAULT_ORDER,
    val hidden: Set<HomeCardId> = HomeCardId.DEFAULT_HIDDEN,
) {
    val visibleCards: List<HomeCardId>
        get() = normalized().order.filter { it !in hidden }

    fun isVisible(id: HomeCardId): Boolean = id !in hidden

    fun normalized(): HomeCardLayoutConfig {
        val seen = LinkedHashSet<HomeCardId>()
        for (id in order) {
            seen.add(id)
        }
        for (id in HomeCardId.DEFAULT_ORDER) {
            seen.add(id)
        }
        return copy(order = seen.toList())
    }

    fun toggleVisibility(id: HomeCardId): HomeCardLayoutConfig {
        val norm = normalized()
        val nextHidden = if (id in norm.hidden) {
            norm.hidden - id
        } else {
            // 至少保留一张卡片，避免主页完全空白
            if (norm.visibleCards.size <= 1) norm.hidden else norm.hidden + id
        }
        return norm.copy(hidden = nextHidden)
    }

    fun move(id: HomeCardId, delta: Int): HomeCardLayoutConfig {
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

    fun moveTo(from: HomeCardId, to: HomeCardId): HomeCardLayoutConfig {
        if (from == to) return this
        val norm = normalized()
        val list = norm.order.toMutableList()
        val fromIdx = list.indexOf(from)
        val toIdx = list.indexOf(to)
        if (fromIdx < 0 || toIdx < 0) return norm
        list.removeAt(fromIdx)
        list.add(toIdx, from)
        return norm.copy(order = list)
    }

    fun toJson(): String {
        val norm = normalized()
        val orderArr = norm.order.joinToString(",") { "\"${it.key}\"" }
        val hiddenArr = norm.hidden.joinToString(",") { "\"${it.key}\"" }
        return """{"order":[$orderArr],"hidden":[$hiddenArr]}"""
    }

    companion object {
        fun fromJson(raw: String?): HomeCardLayoutConfig {
            if (raw.isNullOrBlank()) return HomeCardLayoutConfig()
            return try {
                fun parseArray(field: String): List<HomeCardId> {
                    val m = Regex(""""$field"\s*:\s*\[([^\]]*)]""").find(raw) ?: return emptyList()
                    return Regex(""""([^"]+)"""")
                        .findAll(m.groupValues[1])
                        .mapNotNull { HomeCardId.fromKey(it.groupValues[1]) }
                        .toList()
                }
                val parsedOrder = parseArray("order")
                val parsedHidden = parseArray("hidden").toMutableSet()
                // 兼容旧配置：新增的扩展卡片若不在旧 order 中，默认放进托盘不强行挤占旧布局
                val savedSet = parsedOrder.toSet()
                for (extra in HomeCardId.DEFAULT_HIDDEN) {
                    if (extra !in savedSet) {
                        parsedHidden.add(extra)
                    }
                }
                val base = HomeCardLayoutConfig(
                    order = parsedOrder.ifEmpty { HomeCardId.DEFAULT_ORDER },
                    hidden = parsedHidden,
                ).normalized()
                if (base.visibleCards.isEmpty()) base.copy(hidden = HomeCardId.DEFAULT_HIDDEN) else base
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
