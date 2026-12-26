/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * `.revp` 元数据时间戳兼容解析工具:
 * - 新版 Kotlin 保存路径写入 epoch 毫秒数 (`Long` / `Number`)
 * - 早期版本及 C++ 兜底路径写入 Qt `Qt::ISODate` 字符串 (如 `2026-04-01T12:34:56` / 带 `Z` 或 `+08:00` 偏移)
 * - 无该字段或非法值时安全回退 `0L`, 不破坏旧工程打开与详情展示
 */
object RevpMetadataTime {

    private val isoMillisRegex = Regex("""(\.\d+)(?=(Z|[+-]\d{2}:?\d{2})?$)""")
    private val colonTzRegex = Regex("""([+-]\d{2}):(\d{2})$""")

    fun parseCreatedTimeMillis(raw: Any?): Long {
        return when (raw) {
            is Number -> raw.toLong().takeIf { it > 0L } ?: 0L
            is String -> parseCreatedTimeString(raw)
            else -> 0L
        }
    }

    private fun parseCreatedTimeString(raw: String): Long {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return 0L

        trimmed.toLongOrNull()?.let { num ->
            return if (num > 0L) num else 0L
        }

        // 归一化小数秒为 3 位毫秒, 并将 Z / +HH:MM 转为 API 23 SimpleDateFormat 兼容的 RFC 822 时区
        var normalized = isoMillisRegex.replace(trimmed) { match ->
            val digits = match.groupValues[1].drop(1)
            "." + digits.take(3).padEnd(3, '0')
        }
        if (normalized.endsWith("Z")) {
            normalized = normalized.dropLast(1) + "+0000"
        } else {
            normalized = colonTzRegex.replace(normalized) { m ->
                "${m.groupValues[1]}${m.groupValues[2]}"
            }
        }

        val hasExplicitTz = normalized.contains(Regex("""[+-]\d{4}$"""))
        val patterns = if (hasExplicitTz) {
            listOf(
                "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
                "yyyy-MM-dd'T'HH:mm:ssZ",
            )
        } else {
            listOf(
                "yyyy-MM-dd'T'HH:mm:ss.SSS",
                "yyyy-MM-dd'T'HH:mm:ss",
                "yyyy-MM-dd HH:mm:ss",
                "yyyy-MM-dd",
            )
        }

        val defaultTz = TimeZone.getDefault()
        for (pattern in patterns) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    if (!hasExplicitTz) timeZone = defaultTz
                }
                val parsed = sdf.parse(normalized)?.time ?: continue
                if (parsed > 0L) return parsed
            } catch (_: Exception) {
                // 尝试下一个兼容格式
            }
        }
        return 0L
    }
}
