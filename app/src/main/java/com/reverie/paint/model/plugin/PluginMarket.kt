/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginMarket.kt - 插件市场索引模型、本地化匹配、版本更新与兼容性判定 (纯 Kotlin, 可 JVM 单测)
 */
package com.reverie.paint.model.plugin

import com.reverie.paint.model.VersionComparator
import org.json.JSONArray
import org.json.JSONObject

data class MarketPluginEntry(
    val id: String,
    val name: String,
    val nameI18n: Map<String, String> = emptyMap(),
    val version: String,
    val minAppVersion: String,
    val maxAppVersion: String? = null,
    val apiVersion: Int = PluginManifest.CURRENT_API_VERSION,
    val typeWire: String,
    val type: PluginType? = PluginType.fromWire(typeWire),
    val author: String = "",
    val description: String = "",
    val descriptionI18n: Map<String, String> = emptyMap(),
    val license: String = "",
    val homepage: String = "",
    val repository: String = "",
    val category: String = "",
    val tags: List<String> = emptyList(),
    val permissions: Set<PluginPermission> = emptySet(),
    val unknownPermissions: Set<String> = emptySet(),
    val reviewed: Boolean = true,
    val manifestUrl: String = "",
    val downloadUrl: String,
    val iconUrl: String? = null,
    val previewUrl: String? = null,
    val pageUrl: String? = null,
    val readmeUrl: String? = null,
    val readmeI18n: Map<String, String> = emptyMap(),
) {
    val highRiskPermissions: Set<PluginPermission>
        get() = permissions.filterTo(linkedSetOf()) { it.isHighRisk }

    fun localizedName(localeTag: String): String =
        pickI18nValue(nameI18n, localeTag) ?: name

    fun localizedDescription(localeTag: String): String =
        pickI18nValue(descriptionI18n, localeTag) ?: description

    fun hasLocalizedDescription(localeTag: String): Boolean =
        pickI18nValue(descriptionI18n, localeTag) != null

    fun localizedReadmeUrl(localeTag: String): String? =
        pickI18nValue(readmeI18n, localeTag) ?: readmeUrl

    fun isCompatibleWith(appVersion: String): Boolean {
        if (type == null || unknownPermissions.isNotEmpty()) return false
        if (apiVersion < 1 || apiVersion > PluginManifest.CURRENT_API_VERSION) return false
        val current = VersionComparator.parse(appVersion)
        if (current < VersionComparator.parse(minAppVersion)) return false
        if (maxAppVersion != null && current > VersionComparator.parse(maxAppVersion)) return false
        return true
    }

    fun hasUpdateFor(installedVersion: String): Boolean {
        if (version.isBlank() || installedVersion.isBlank()) return false
        return VersionComparator.parse(version) > VersionComparator.parse(installedVersion)
    }

    fun matchesQuery(query: String, localeTag: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        return id.lowercase().contains(q) ||
            name.lowercase().contains(q) ||
            localizedName(localeTag).lowercase().contains(q) ||
            description.lowercase().contains(q) ||
            localizedDescription(localeTag).lowercase().contains(q) ||
            author.lowercase().contains(q) ||
            category.lowercase().contains(q) ||
            tags.any { it.lowercase().contains(q) }
    }
}

data class PluginMarketCatalog(
    val name: String = "",
    val description: String = "",
    val updatedAt: String = "",
    val plugins: List<MarketPluginEntry> = emptyList(),
)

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

/**
 * 从市场目录 index.json 解析与按当前 locale 排序的纯逻辑工具
 */
object PluginMarketParser {

    fun parseCatalog(json: String): PluginMarketCatalog {
        val root = JSONObject(json)
        val name = root.optString("name", "").trim()
        val description = root.optString("description", "").trim()
        val updatedAt = root.optString("updatedAt", "").trim()
        val arr = root.optJSONArray("plugins") ?: JSONArray()
        val list = ArrayList<MarketPluginEntry>(arr.length())
        val seenIds = HashSet<String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val entry = parseEntry(obj) ?: continue
            if (seenIds.add(entry.id)) {
                list.add(entry)
            }
        }
        return PluginMarketCatalog(
            name = name,
            description = description,
            updatedAt = updatedAt,
            plugins = list,
        )
    }

    private fun parseEntry(obj: JSONObject): MarketPluginEntry? {
        val id = obj.optString("id", "").trim()
        if (!PluginPathGuard.isValidPluginId(id)) return null
        val name = obj.optString("name", "").trim()
        if (name.isEmpty()) return null
        val version = obj.optString("version", "").trim()
        if (version.isEmpty()) return null
        val downloadUrl = PluginMarketUrlValidator.normalizeOrNull(obj.optString("downloadUrl", ""))
            ?: return null

        val minAppVersion = obj.optString("minAppVersion", "1.0.0").trim().ifEmpty { "1.0.0" }
        val maxAppVersion = (obj.opt("maxAppVersion") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val apiVersion = obj.optInt("apiVersion", PluginManifest.CURRENT_API_VERSION)
        val typeWire = obj.optString("type", "").trim()
        val type = PluginType.fromWire(typeWire)

        val permissions = linkedSetOf<PluginPermission>()
        val unknownPerms = linkedSetOf<String>()
        val permsArr = obj.optJSONArray("permissions")
        if (permsArr != null) {
            for (i in 0 until permsArr.length()) {
                val wire = permsArr.optString(i, "").trim()
                if (wire.isEmpty()) continue
                val perm = PluginPermission.fromWire(wire)
                if (perm != null) permissions.add(perm) else unknownPerms.add(wire)
            }
        }

        val tags = ArrayList<String>()
        val tagsArr = obj.optJSONArray("tags")
        if (tagsArr != null) {
            for (i in 0 until tagsArr.length()) {
                val t = tagsArr.optString(i, "").trim()
                if (t.isNotEmpty() && t !in tags) tags.add(t)
            }
        }

        return MarketPluginEntry(
            id = id,
            name = name,
            nameI18n = parseStringMap(obj.optJSONObject("nameI18n")),
            version = version,
            minAppVersion = minAppVersion,
            maxAppVersion = maxAppVersion,
            apiVersion = apiVersion,
            typeWire = typeWire,
            type = type,
            author = obj.optString("author", "").trim(),
            description = obj.optString("description", "").trim(),
            descriptionI18n = parseStringMap(obj.optJSONObject("descriptionI18n")),
            license = obj.optString("license", "").trim(),
            homepage = PluginMarketUrlValidator.normalizeOrNull(obj.optString("homepage", "")) ?: "",
            repository = PluginMarketUrlValidator.normalizeOrNull(obj.optString("repository", "")) ?: "",
            category = obj.optString("category", "").trim(),
            tags = tags,
            permissions = permissions,
            unknownPermissions = unknownPerms,
            reviewed = obj.optBoolean("reviewed", true),
            manifestUrl = PluginMarketUrlValidator.normalizeOrNull(obj.optString("manifestUrl", "")) ?: "",
            downloadUrl = downloadUrl,
            iconUrl = PluginMarketUrlValidator.normalizeOrNull(obj.optString("iconUrl", "")),
            previewUrl = PluginMarketUrlValidator.normalizeOrNull(obj.optString("previewUrl", "")),
            pageUrl = PluginMarketUrlValidator.normalizeOrNull(obj.optString("pageUrl", "")),
            readmeUrl = PluginMarketUrlValidator.normalizeOrNull(obj.optString("readmeUrl", "")),
            readmeI18n = parseUrlMap(obj.optJSONObject("readmeI18n")),
        )
    }

    /** 稳定分区排序: 当前语言存在本地化说明的插件优先展示, 组内保持目录原顺序 */
    fun filterAndSort(
        entries: List<MarketPluginEntry>,
        query: String,
        typeFilter: PluginType?,
        localeTag: String,
    ): List<MarketPluginEntry> {
        val matched = entries.filter { entry ->
            (typeFilter == null || entry.type == typeFilter) && entry.matchesQuery(query, localeTag)
        }
        val localized = ArrayList<MarketPluginEntry>(matched.size)
        val others = ArrayList<MarketPluginEntry>(matched.size)
        for (item in matched) {
            if (item.hasLocalizedDescription(localeTag)) localized.add(item) else others.add(item)
        }
        localized.addAll(others)
        return localized
    }

    private fun parseStringMap(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (key in obj.keys()) {
            val v = (obj.opt(key) as? String)?.trim() ?: continue
            if (v.isNotEmpty()) map[key] = v
        }
        return map
    }

    private fun parseUrlMap(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (key in obj.keys()) {
            val raw = (obj.opt(key) as? String) ?: continue
            val normalized = PluginMarketUrlValidator.normalizeOrNull(raw) ?: continue
            map[key] = normalized
        }
        return map
    }
}

/**
 * 双向宽容 locale 匹配 (对标 MicYou market.ts 的 pickI18n):
 * 1. 精确 (原样 / 忽略大小写)
 * 2. 语言前缀双向 (zh 命中 zh-CN, 或 zh-CN 命中 zh)
 */
internal fun pickI18nValue(map: Map<String, String>, localeTag: String): String? {
    if (map.isEmpty() || localeTag.isBlank()) return null
    val lower = localeTag.lowercase()
    val base = lower.substringBefore('-')
    map[localeTag]?.let { return it }
    map.entries.firstOrNull { it.key.lowercase() == lower }?.let { return it.value }
    map[base]?.let { return it }
    map.entries.firstOrNull { it.key.lowercase().substringBefore('-') == base }?.let { return it.value }
    return null
}
