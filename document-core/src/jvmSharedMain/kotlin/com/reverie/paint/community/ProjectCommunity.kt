// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.community

import com.reverie.paint.model.ProjectContributor
import com.reverie.paint.model.StudioNewsFeed
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit

/** Only contact project services, with a fixed time and byte budget and no redirects. */
object ProjectCommunity {
    private val client by lazy {
        OkHttpClient.Builder()
            .callTimeout(12, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private fun fetch(url: String, limit: Long): ByteArray? {
        val request = Request.Builder().url(url).header("User-Agent", "ReveriePaint").build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            if (body.contentLength() > limit || body.source().request(limit + 1)) return null
            body.bytes()
        }
    }

    const val NEWS_LIMIT = 1024 * 1024

    private val newsHosts = setOf(
        StudioNewsFeed.DEFAULT_PRIMARY_FEED_URL, StudioNewsFeed.DEFAULT_PAGES_FALLBACK_URL,
    ).map { requireNotNull(it.toHttpUrlOrNull()).host }

    internal fun trustedNewsUrl(url: String): Boolean {
        val target = url.toHttpUrlOrNull() ?: return false
        return target.isHttps && target.host in newsHosts && target.port == 443 &&
            target.username.isEmpty() && target.password.isEmpty()
    }

    fun news(url: String): ByteArray? = if (trustedNewsUrl(url)) fetch(url, NEWS_LIMIT.toLong()) else null

    fun newsCover(url: String): ByteArray? = if (trustedNewsUrl(url)) fetch(url, 2L * 1024 * 1024) else null

    /** Synchronous. A failed or malformed lookup returns null, an Android-only release is unavailable. */
    fun latestDesktopRelease(windows: Boolean): DesktopRelease? = checkDesktopRelease(windows, ::fetch)

    fun contributors(): List<ProjectContributor> {
        val url = "https://api.github.com/repos/LanRhyme/ReveriePaint/contributors?per_page=100"
        val bytes = fetch(url, 512L * 1024) ?: return emptyList()
        return parse(bytes.decodeToString())
    }

    internal fun parse(json: String): List<ProjectContributor> {
        val rows = JSONArray(json)
        return buildList {
            for (index in 0 until minOf(rows.length(), 100)) {
                val user = rows.optJSONObject(index) ?: continue
                val name = user.optString("login")
                if (!ProjectContributor.validLogin.matches(name) || user.optString("type") != "User") continue
                val count = user.optInt("contributions").takeIf { it > 0 }
                val avatar = user.optLong("id").takeIf { it > 0 }
                add(ProjectContributor(name, count, avatar))
            }
        }.distinctBy { it.login.lowercase() }
    }

    fun avatar(id: Long): ByteArray? {
        if (id <= 0) return null
        return fetch("https://avatars.githubusercontent.com/u/$id?s=160", 256L * 1024)
    }
}
