/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPanelStatus.kt - 插件浮动面板折叠态状态数据与校验器 (纯 Kotlin, 可 JVM 单测)
 */
package com.reverie.paint.model.plugin

import org.json.JSONObject

/**
 * 插件浮动面板在收起成圆球/紧凑胶囊态时可展示的结构化状态信息。
 */
data class PluginPanelCollapsedStatus(
    val text: String? = null,
    val subText: String? = null,
    val badge: String? = null,
    val color: String? = null,
    val progress: Float? = null,
    val progressColor: String? = null,
)

sealed interface PluginPanelStatusResult {
    data class Ok(val status: PluginPanelCollapsedStatus?) : PluginPanelStatusResult
    data class Err(val message: String) : PluginPanelStatusResult
}

/**
 * 折叠状态解析与严格校验器。
 */
object PluginPanelCollapsedStatusParser {

    const val MAX_TEXT_LENGTH = 24
    const val MAX_SUBTEXT_LENGTH = 24
    const val MAX_BADGE_LENGTH = 6

    private val COLOR_HEX_PATTERN = Regex("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")

    fun parse(obj: JSONObject): PluginPanelStatusResult {
        val text = readTrimmedString(obj, "text", MAX_TEXT_LENGTH)
            ?: return PluginPanelStatusResult.Err("text must be a string <= $MAX_TEXT_LENGTH chars")
        val subText = readTrimmedString(obj, "subText", MAX_SUBTEXT_LENGTH)
            ?: return PluginPanelStatusResult.Err("subText must be a string <= $MAX_SUBTEXT_LENGTH chars")
        val badge = readTrimmedString(obj, "badge", MAX_BADGE_LENGTH)
            ?: return PluginPanelStatusResult.Err("badge must be a string <= $MAX_BADGE_LENGTH chars")
        val color = readColor(obj, "color")
            ?: return PluginPanelStatusResult.Err("color must be #RRGGBB or #AARRGGBB")
        val progressColor = readColor(obj, "progressColor")
            ?: return PluginPanelStatusResult.Err("progressColor must be #RRGGBB or #AARRGGBB")

        val progress: Float? = if (!obj.has("progress") || obj.isNull("progress")) {
            null
        } else {
            val raw = obj.opt("progress") as? Number
                ?: return PluginPanelStatusResult.Err("progress must be a finite number in 0..1")
            val d = raw.toDouble()
            if (!d.isFinite() || d < 0.0 || d > 1.0) {
                return PluginPanelStatusResult.Err("progress must be within 0..1")
            }
            d.toFloat()
        }

        val normalizedText = text.ifEmpty { null }
        val normalizedSubText = subText.ifEmpty { null }
        val normalizedBadge = badge.ifEmpty { null }
        val normalizedColor = color.ifEmpty { null }
        val normalizedProgressColor = progressColor.ifEmpty { null }

        if (
            normalizedText == null &&
            normalizedSubText == null &&
            normalizedBadge == null &&
            normalizedColor == null &&
            progress == null &&
            normalizedProgressColor == null
        ) {
            return PluginPanelStatusResult.Ok(null)
        }

        return PluginPanelStatusResult.Ok(
            PluginPanelCollapsedStatus(
                text = normalizedText,
                subText = normalizedSubText,
                badge = normalizedBadge,
                color = normalizedColor,
                progress = progress,
                progressColor = normalizedProgressColor,
            ),
        )
    }

    /** 缺失/null 返回空串; 非法类型或超长返回 null */
    private fun readTrimmedString(obj: JSONObject, key: String, maxLen: Int): String? {
        if (!obj.has(key) || obj.isNull(key)) return ""
        val raw = obj.opt(key) as? String ?: return null
        val trimmed = raw.trim()
        if (trimmed.length > maxLen) return null
        return trimmed
    }

    private fun readColor(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return ""
        val raw = obj.opt(key) as? String ?: return null
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (COLOR_HEX_PATTERN.matches(trimmed)) trimmed else null
    }
}
