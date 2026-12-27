/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * StudioNewsRepository.kt - 主页工作室资讯拉取、本地缓存与更新日志兜底
 */
package com.reverie.paint.core.home

import android.content.Context
import android.graphics.Bitmap
import com.reverie.paint.BuildConfig
import com.reverie.paint.core.plugin.PluginMarketRepository
import com.reverie.paint.model.CachedStudioNewsState
import com.reverie.paint.model.StudioNewsFeed.Companion.AUTO_REFRESH_COOLDOWN_MS
import com.reverie.paint.model.StudioNewsFeed.Companion.DEFAULT_PAGES_FALLBACK_URL
import com.reverie.paint.model.StudioNewsFeed.Companion.DEFAULT_PRIMARY_FEED_URL
import com.reverie.paint.model.StudioNewsFeedParser
import com.reverie.paint.model.plugin.PluginMarketUrlValidator

internal object StudioNewsRepository {

    private const val PREFS_NAME = "home_studio_news_cache"
    private const val KEY_RAW_JSON = "raw_json"
    private const val KEY_FETCHED_AT = "fetched_at_ms"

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
}
