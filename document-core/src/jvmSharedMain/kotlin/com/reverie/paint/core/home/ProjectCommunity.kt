// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core.home

import com.reverie.paint.model.ProjectContributor
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit

/** Called only from the contributors dialog. Responses never supply a destination URL. */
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
