/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import org.json.JSONObject
import java.util.Locale

/**
 * 纯 Kotlin 的笔刷译名表工具（不碰 Android，JVM 单测直接覆盖）：
 * 解析 `assets/i18n/brush_names/<locale>.json` 的内容、按预设名查找、把 Locale 映射成资源文件名。
 */
object BrushNameTranslationTable {
    const val ASSET_ROOT = "i18n/brush_names"

    /** JSON schema: `{"locale":"zh-rCN","names":{"<english preset>":"<translated>"}}` */
    fun parse(json: String): Map<String, String> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyMap()
        val names = root.optJSONObject("names") ?: return emptyMap()
        val out = LinkedHashMap<String, String>(names.length())
        for (key in names.keys()) {
            val value = names.optString(key, "").trim()
            if (key.isNotBlank() && value.isNotEmpty()) out[key] = value
        }
        return out
    }

    /** 与旧版一致：先去 `.kpp` 后缀，再试原名、下划线换空格、带后缀原名。 */
    fun lookup(names: Map<String, String>, presetName: String): String? {
        if (names.isEmpty()) return null
        val clean = presetName.removeSuffix(".kpp")
        return names[clean]
            ?: names[clean.replace('_', ' ')]
            ?: names[clean.replace(' ', '_')]
            ?: names[presetName]
    }

    /** 应用语言 → 资产文件名（不含 .json）。没有对应译名文件时由加载器回退。 */
    fun localeTag(locale: Locale): String = when (locale.language.lowercase(Locale.ROOT)) {
        "zh" -> when (locale.country.uppercase(Locale.ROOT)) {
            "TW", "HK", "MO" -> "zh-rTW"
            else -> "zh-rCN"
        }
        "ja" -> "ja"
        "cat" -> "cat"
        else -> "en"
    }

    /** 候选文件名（按优先级），例如 zh-rTW → zh-rCN → zh → en。 */
    fun candidates(tag: String): List<String> {
        val out = LinkedHashSet<String>()
        out += tag
        if (tag.startsWith("zh")) out += "zh-rCN"
        out += tag.substringBefore('-')
        out += "en"
        return out.filter { it.isNotBlank() }
    }
}
