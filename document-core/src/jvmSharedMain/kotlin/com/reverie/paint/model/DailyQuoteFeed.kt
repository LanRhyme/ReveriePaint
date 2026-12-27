// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Fixed public JSON endpoints. No request body, identifiers, cookies, referrer, redirects or credentials. */
object DailyQuoteFeed {
    private const val MAX_RESPONSE = 24L * 1024
    private val client by lazy {
        OkHttpClient.Builder()
            .callTimeout(3500, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private enum class Feed(val url: String) {
        HITOKOTO("https://v1.hitokoto.cn/?encode=json"),
        INTERNATIONAL("https://international.v1.hitokoto.cn/?encode=json"),
        POETRY("https://v2.jinrishici.com/one.json"),
        DUMMY_JSON("https://dummyjson.com/quotes/random"),
        ZEN_QUOTES("https://zenquotes.io/api/random"),
    }

    fun fetch(chinese: Boolean, labels: QuoteAttribution, active: () -> Boolean): DailyQuote? =
        firstAvailable(chinese, labels) { endpoint ->
            if (!active()) return@firstAvailable null
            val request = Request.Builder().url(endpoint)
                .header("Accept", "application/json")
                .header("User-Agent", "ReveriePaint")
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body ?: return@use null
                if (!response.isSuccessful || body.contentLength() > MAX_RESPONSE) return@use null
                if (body.source().request(MAX_RESPONSE + 1)) return@use null
                body.bytes().decodeToString(throwOnInvalidSequence = true)
            }
        }

    internal fun firstAvailable(
        chinese: Boolean, labels: QuoteAttribution, request: (String) -> String?,
    ): DailyQuote? {
        val feeds = if (chinese) listOf(Feed.HITOKOTO, Feed.INTERNATIONAL, Feed.POETRY)
        else listOf(Feed.DUMMY_JSON, Feed.ZEN_QUOTES)
        for (feed in feeds) {
            try {
                val raw = request(feed.url) ?: continue
                // All five APIs return small objects. Reject excessive JSON nesting before recursive parsing.
                if (raw.length > MAX_RESPONSE || raw.count { it == '[' || it == '{' } > 96) continue
                val json = if (feed == Feed.ZEN_QUOTES) JSONArray(raw).optJSONObject(0) else JSONObject(raw)
                if (json == null) continue
                val quote = when (feed) {
                    Feed.HITOKOTO, Feed.INTERNATIONAL -> attributed(
                        json.text("hitokoto"), json.text("from_who"), json.text("from"), labels.hitokoto,
                    )
                    Feed.POETRY -> {
                        val data = json.optJSONObject("data") ?: continue
                        val origin = data.optJSONObject("origin")
                        attributed(data.text("content"), origin.text("author"), origin.text("title"), labels.poetry)
                    }
                    Feed.DUMMY_JSON -> DailyQuote(json.text("quote"), json.text("author").ifBlank { labels.unknown })
                    Feed.ZEN_QUOTES -> DailyQuote(json.text("q"), json.text("a").ifBlank { labels.unknown })
                }
                if (quote.text.isNotBlank() && quote.author.length <= 256 && quote.source.length <= 120) return quote
            } catch (_: Exception) {
                // A bad response from one provider should not replace a good cache entry or block the next source.
            }
        }
        return null
    }

    private fun JSONObject?.text(key: String): String {
        val value = (this?.opt(key) as? String)?.trim().orEmpty()
        if (value == "null" || value.length > 512 || value.any { it.isISOControl() }) return ""
        return value
    }

    private fun attributed(text: String, author: String, source: String, fallback: String): DailyQuote {
        val attribution = when {
            author.isNotEmpty() && source.isNotEmpty() -> "$author · 《$source》"
            author.isNotEmpty() -> author
            source.isNotEmpty() -> "《$source》"
            else -> fallback
        }
        return DailyQuote(text, attribution, source)
    }
}
