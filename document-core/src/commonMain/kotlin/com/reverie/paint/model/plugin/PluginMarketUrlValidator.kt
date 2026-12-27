// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.plugin

/**
 * 市场 URL 合法性校验: 仅允许 http:// 或 https:// 非空地址, 禁止空白与控制字符
 */
object PluginMarketUrlValidator {
    fun normalizeOrNull(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 512) return null
        if (trimmed.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) return null
        val lower = trimmed.lowercase()
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) return null
        val hostPart = trimmed.substringAfter("://").substringBefore('/')
        if (hostPart.isBlank()) return null
        return trimmed
    }

    fun isValidHttpUrl(raw: String): Boolean = normalizeOrNull(raw) != null
}
