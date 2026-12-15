/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * StudioNewsModels.kt - 主页工作室资讯数据模型、本地化选择与时间/版本筛选 (纯 Kotlin, 可 JVM 单测)
 */
package com.reverie.paint.model

import com.reverie.paint.model.plugin.PluginMarketUrlValidator
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

enum class StudioNewsTone(val wire: String) {
    DEFAULT("default"),
    ACCENT("accent"),
    WARNING("warning"),
    ;

    companion object {
        fun fromWire(wire: String?): StudioNewsTone =
            entries.firstOrNull { it.wire == wire?.trim()?.lowercase() } ?: DEFAULT
    }
}

enum class StudioNewsActionType(val wire: String) {
    NONE("none"),
    URL("url"),
    PLUGIN_MARKET("plugin_market"),
    CHANGELOG("changelog"),
    CHECK_UPDATE("check_update"),
    ;

    companion object {
        fun fromWire(wire: String?): StudioNewsActionType =
            entries.firstOrNull { it.wire == wire?.trim()?.lowercase() } ?: NONE
    }
}

data class StudioNewsAction(
    val type: StudioNewsActionType = StudioNewsActionType.NONE,
    val label: String = "",
    val target: String? = null,
)

data class StudioNewsItem(
    val id: String,
    val tag: String,
    val title: String,
    val summary: String,
    val bodyMarkdown: String = "",
    val coverUrl: String? = null,
    val publishedAt: String = "",
    val tone: StudioNewsTone = StudioNewsTone.DEFAULT,
    val pinned: Boolean = false,
    val priority: Int = 0,
    val action: StudioNewsAction = StudioNewsAction(),
    val isLocalFallback: Boolean = false,
)

data class StudioNewsFeed(
    val enabled: Boolean = true,
    val updatedAt: String = "",
    val carouselIntervalMs: Long = DEFAULT_CAROUSEL_INTERVAL_MS,
    val items: List<StudioNewsItem> = emptyList(),
) {
    companion object {
        const val DEFAULT_CAROUSEL_INTERVAL_MS = 6000L
    }
}

object StudioNewsFeedParser {

    private val ISO_TIMESTAMP_RE = Regex(
        """^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2})(?:\.\d{1,9})?)?(Z|[+-]\d{2}:?\d{2})$"""
    )

    fun parseFeed(
        rawJson: String,
        preferChinese: Boolean,
        appVersion: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): StudioNewsFeed {
        val root = JSONObject(rawJson)
        val enabled = root.optBoolean("enabled", true)
        val updatedAt = root.optString("updatedAt", "").trim()
        val carouselMs = root.optLong("carouselIntervalMs", StudioNewsFeed.DEFAULT_CAROUSEL_INTERVAL_MS)
            .coerceIn(2500L, 30000L)
        if (!enabled) {
            return StudioNewsFeed(
                enabled = false,
                updatedAt = updatedAt,
                carouselIntervalMs = carouselMs,
                items = emptyList(),
            )
        }

        val currentVer = VersionComparator.parse(appVersion.substringBefore('-'))
        val array = root.optJSONArray("items") ?: JSONArray()
        val parsed = ArrayList<Pair<Int, StudioNewsItem>>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val item = parseItemOrNull(
                obj = obj,
                preferChinese = preferChinese,
                currentVersion = currentVer,
                hasAppVersion = appVersion.isNotBlank(),
                nowEpochMs = nowEpochMs,
            ) ?: continue
            parsed.add(i to item)
        }

        val sorted = parsed
            .sortedWith(
                compareByDescending<Pair<Int, StudioNewsItem>> { it.second.pinned }
                    .thenByDescending { it.second.priority }
                    .thenBy { it.first },
            )
            .map { it.second }

        return StudioNewsFeed(
            enabled = true,
            updatedAt = updatedAt,
            carouselIntervalMs = carouselMs,
            items = sorted,
        )
    }

    private fun parseItemOrNull(
        obj: JSONObject,
        preferChinese: Boolean,
        currentVersion: VersionComparator.ParsedVersion,
        hasAppVersion: Boolean,
        nowEpochMs: Long,
    ): StudioNewsItem? {
        if (!obj.optBoolean("published", true)) return null

        val startsAt = optStringOrNull(obj, "startsAt")
        if (startsAt != null) {
            val startMs = parseIsoEpochMs(startsAt) ?: return null
            if (nowEpochMs < startMs) return null
        }

        val endsAt = optStringOrNull(obj, "endsAt")
        if (endsAt != null) {
            val endMs = parseIsoEpochMs(endsAt) ?: return null
            if (nowEpochMs >= endMs) return null
        }

        if (hasAppVersion) {
            val minVer = optStringOrNull(obj, "minAppVersion")
            if (minVer != null && currentVersion < VersionComparator.parse(minVer.substringBefore('-'))) {
                return null
            }
            val maxVer = optStringOrNull(obj, "maxAppVersion")
            if (maxVer != null && currentVersion > VersionComparator.parse(maxVer.substringBefore('-'))) {
                return null
            }
        }

        val id = obj.optString("id", "").trim()
        if (id.isEmpty()) return null

        val title = pickLocalized(obj.optString("title", ""), obj.optString("titleZh", ""), preferChinese)
        if (title.isEmpty()) return null

        val tag = pickLocalized(obj.optString("tag", ""), obj.optString("tagZh", ""), preferChinese)
        val summary = pickLocalized(obj.optString("summary", ""), obj.optString("summaryZh", ""), preferChinese)
        val body = pickLocalized(obj.optString("body", ""), obj.optString("bodyZh", ""), preferChinese)
        val rawCover = optStringOrNull(obj, "coverUrl")
        val coverUrl = rawCover?.let { PluginMarketUrlValidator.normalizeOrNull(it) }
        val publishedAt = optStringOrNull(obj, "publishedAt").orEmpty()
        val tone = StudioNewsTone.fromWire(optStringOrNull(obj, "tone"))
        val pinned = obj.optBoolean("pinned", false)
        val priority = obj.optInt("priority", 0)
        val action = parseAction(obj.optJSONObject("action"), preferChinese)

        return StudioNewsItem(
            id = id,
            tag = tag,
            title = title,
            summary = summary,
            bodyMarkdown = body,
            coverUrl = coverUrl,
            publishedAt = publishedAt,
            tone = tone,
            pinned = pinned,
            priority = priority,
            action = action,
            isLocalFallback = false,
        )
    }

    private fun parseAction(obj: JSONObject?, preferChinese: Boolean): StudioNewsAction {
        if (obj == null) return StudioNewsAction()
        val type = StudioNewsActionType.fromWire(optStringOrNull(obj, "type"))
        val rawTarget = optStringOrNull(obj, "target")
        val safeTarget = when (type) {
            StudioNewsActionType.URL -> rawTarget?.let { PluginMarketUrlValidator.normalizeOrNull(it) }
            StudioNewsActionType.PLUGIN_MARKET -> rawTarget
            else -> null
        }
        val effectiveType = if (type == StudioNewsActionType.URL && safeTarget == null) {
            StudioNewsActionType.NONE
        } else {
            type
        }
        val label = pickLocalized(obj.optString("label", ""), obj.optString("labelZh", ""), preferChinese)
        return StudioNewsAction(
            type = effectiveType,
            label = label,
            target = safeTarget,
        )
    }

    private fun pickLocalized(en: String, zh: String, preferChinese: Boolean): String {
        val cleanEn = en.trim()
        val cleanZh = zh.trim()
        return if (preferChinese) {
            cleanZh.ifEmpty { cleanEn }
        } else {
            cleanEn.ifEmpty { cleanZh }
        }
    }

    private fun optStringOrNull(obj: JSONObject, key: String): String? {
        if (obj.isNull(key)) return null
        val s = obj.optString(key, "").trim()
        return s.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }

    /**
     * 纯 Kotlin 解析 ISO-8601 UTC / 偏移时间戳, 兼容 Android minSdk 23 与 JVM 单测
     */
    internal fun parseIsoEpochMs(raw: String): Long? {
        val match = ISO_TIMESTAMP_RE.matchEntire(raw.trim()) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        val hour = match.groupValues[4].toIntOrNull() ?: return null
        val minute = match.groupValues[5].toIntOrNull() ?: return null
        val second = match.groupValues[6].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
        val tzPart = match.groupValues[7]
        if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..59) {
            return null
        }

        val cal = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
            isLenient = false
            clear()
            set(year, month - 1, day, hour, minute, second)
        }
        val utcMs = runCatching { cal.timeInMillis }.getOrNull() ?: return null
        if (tzPart == "Z") return utcMs

        val sign = if (tzPart[0] == '+') 1 else -1
        val digits = tzPart.substring(1).replace(":", "")
        if (digits.length != 4) return null
        val offH = digits.substring(0, 2).toIntOrNull() ?: return null
        val offM = digits.substring(2, 4).toIntOrNull() ?: return null
        val offsetMs = sign * ((offH * 60L + offM) * 60_000L)
        return utcMs - offsetMs
    }
}
