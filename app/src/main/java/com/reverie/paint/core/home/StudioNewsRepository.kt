/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * StudioNewsRepository.kt - 主页工作室资讯拉取、本地缓存与更新日志兜底
 */
package com.reverie.paint.core.home

import android.content.Context
import android.graphics.Bitmap
import com.reverie.paint.BuildConfig
import com.reverie.paint.core.plugin.PluginMarketRepository
import com.reverie.paint.model.ReleaseNotesLocalizer
import com.reverie.paint.model.StudioNewsAction
import com.reverie.paint.model.StudioNewsActionType
import com.reverie.paint.model.StudioNewsFeed
import com.reverie.paint.model.StudioNewsFeedParser
import com.reverie.paint.model.StudioNewsItem
import com.reverie.paint.model.StudioNewsTone
import com.reverie.paint.model.plugin.PluginMarketUrlValidator
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal data class CachedStudioNewsState(
    val feed: StudioNewsFeed,
    val fetchedAtMs: Long,
)

internal object StudioNewsRepository {

    private const val PREFS_NAME = "home_studio_news_cache"
    private const val KEY_RAW_JSON = "raw_json"
    private const val KEY_FETCHED_AT = "fetched_at_ms"
    private const val AUTO_REFRESH_COOLDOWN_MS = 5 * 60 * 1000L
    private const val DEFAULT_PRIMARY_FEED_URL = "https://revp-news.lanrhyme.top/feed.json"
    private const val DEFAULT_PAGES_FALLBACK_URL = "https://reveriepaint-news.pages.dev/feed.json"

    private val localFallbackCache = ConcurrentHashMap<String, StudioNewsItem>()

    val configuredFeedUrl: String?
        get() = PluginMarketUrlValidator.normalizeOrNull(BuildConfig.NEWS_FEED_URL)

    fun loadCachedFeed(
        context: Context,
        preferChinese: Boolean,
        appVersion: String,
    ): CachedStudioNewsState? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_RAW_JSON, null)?.takeIf { it.isNotBlank() } ?: return null
        val fetchedAt = prefs.getLong(KEY_FETCHED_AT, 0L)
        val parsed = runCatching {
            StudioNewsFeedParser.parseFeed(
                rawJson = raw,
                preferChinese = preferChinese,
                appVersion = appVersion,
                nowEpochMs = System.currentTimeMillis(),
            )
        }.getOrNull() ?: return null
        return CachedStudioNewsState(feed = parsed, fetchedAtMs = fetchedAt)
    }

    fun shouldAutoRefresh(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (configuredFeedUrl == null) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastFetched = prefs.getLong(KEY_FETCHED_AT, 0L)
        if (lastFetched <= 0L) return true
        return nowMs - lastFetched >= AUTO_REFRESH_COOLDOWN_MS
    }

    fun fetchAndCacheFeed(
        context: Context,
        preferChinese: Boolean,
        appVersion: String,
        forceRefresh: Boolean = false,
    ): Result<CachedStudioNewsState> {
        val baseUrl = configuredFeedUrl
            ?: return Result.failure(IllegalStateException("NEWS_FEED_URL disabled"))
        val requestUrl = if (forceRefresh) {
            val sep = if ('?' in baseUrl) '&' else '?'
            "$baseUrl${sep}t=${System.currentTimeMillis()}"
        } else {
            baseUrl
        }
        val primary = PluginMarketRepository.fetchText(requestUrl)
        val response = if (primary.isSuccess || baseUrl != DEFAULT_PRIMARY_FEED_URL) {
            primary
        } else {
            val fallbackUrl = if (forceRefresh) {
                "$DEFAULT_PAGES_FALLBACK_URL?t=${System.currentTimeMillis()}"
            } else {
                DEFAULT_PAGES_FALLBACK_URL
            }
            PluginMarketRepository.fetchText(fallbackUrl)
        }
        return response.mapCatching { rawJson ->
            val nowMs = System.currentTimeMillis()
            val feed = StudioNewsFeedParser.parseFeed(
                rawJson = rawJson,
                preferChinese = preferChinese,
                appVersion = appVersion,
                nowEpochMs = nowMs,
            )
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_RAW_JSON, rawJson)
                .putLong(KEY_FETCHED_AT, nowMs)
                .apply()
            CachedStudioNewsState(feed = feed, fetchedAtMs = nowMs)
        }
    }

    fun fetchCoverBitmap(url: String?): Bitmap? {
        val valid = url?.let { PluginMarketUrlValidator.normalizeOrNull(it) } ?: return null
        return PluginMarketRepository.fetchBitmap(valid, maxDimPx = 960)
    }

    fun loadLocalChangelogFallback(
        context: Context,
        badge: String,
        titleFmt: String,
        fallbackSummary: String,
        changelogActionLabel: String,
        preferChinese: Boolean,
        locale: Locale,
    ): StudioNewsItem {
        val cacheKey = "${locale.toLanguageTag()}|$preferChinese|${BuildConfig.VERSION_NAME}|" +
            "${BuildConfig.VERSION_CODE}|$badge|$titleFmt|$fallbackSummary|$changelogActionLabel"
        localFallbackCache[cacheKey]?.let { return it }

        val candidates = if (preferChinese) {
            listOf("CHANGELOG_ZH.md", "CHANGELOG.md")
        } else {
            listOf("CHANGELOG.md", "CHANGELOG_ZH.md")
        }

        var rawText = ""
        for (name in candidates) {
            val read = runCatching {
                context.assets.open(name).bufferedReader().use { it.readText() }
            }.getOrNull()
            if (!read.isNullOrBlank()) {
                rawText = ReleaseNotesLocalizer.stripDocumentHeader(read)
                break
            }
        }

        if (rawText.isBlank()) {
            return StudioNewsItem(
                id = "release_${BuildConfig.VERSION_NAME}",
                tag = badge,
                title = String.format(locale, titleFmt, "v${BuildConfig.VERSION_NAME}"),
                summary = fallbackSummary,
                bodyMarkdown = fallbackSummary,
                tone = StudioNewsTone.DEFAULT,
                action = StudioNewsAction(
                    type = StudioNewsActionType.CHANGELOG,
                    label = changelogActionLabel,
                ),
                isLocalFallback = true,
            ).also { localFallbackCache[cacheKey] = it }
        }

        val lines = rawText.lines()
        val versionLine = lines.firstOrNull { it.trim().startsWith("## ") }
        val versionTag = versionLine
            ?.let { Regex("""\[([^\]]+)]""").find(it)?.groupValues?.getOrNull(1) }
            ?.takeIf { it.isNotBlank() }
            ?: "v${BuildConfig.VERSION_NAME}"

        val sectionLines = lines
            .asSequence()
            .dropWhile { it !== versionLine }
            .drop(1)
            .takeWhile { !it.trim().startsWith("## ") }
            .toList()

        val highlights = sectionLines
            .asSequence()
            .map { it.trim() }
            .filter { it.startsWith("- ") }
            .map { line ->
                val cleaned = line.removePrefix("- ").trim()
                val boldTitle = Regex("""^\*\*([^*]+)\*\*[:\uFF1A]?""").find(cleaned)?.groupValues?.getOrNull(1)
                boldTitle ?: cleaned
                    .replace("**", "")
                    .replace("`", "")
                    .replace(Regex("""\[([^\]]+)]\([^)]+\)"""), "$1")
            }
            .filter { it.isNotBlank() }
            .take(3)
            .toList()

        val summary = if (highlights.isNotEmpty()) {
            highlights.joinToString(" · ")
        } else {
            fallbackSummary
        }

        val bodyMarkdown = sectionLines.joinToString("\n").trim().ifEmpty { summary }

        return StudioNewsItem(
            id = "release_$versionTag",
            tag = badge,
            title = String.format(locale, titleFmt, versionTag),
            summary = summary,
            bodyMarkdown = bodyMarkdown,
            tone = StudioNewsTone.DEFAULT,
            action = StudioNewsAction(
                type = StudioNewsActionType.CHANGELOG,
                label = changelogActionLabel,
            ),
            isLocalFallback = true,
        ).also { localFallbackCache[cacheKey] = it }
    }
}
