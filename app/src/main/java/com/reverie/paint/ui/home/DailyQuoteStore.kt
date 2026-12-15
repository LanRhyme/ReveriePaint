/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal data class DailyQuote(
    val text: String,
    val author: String,
    val source: String = "",
)

internal data class CachedDailyQuote(
    val quote: DailyQuote,
    val day: String,
    val preferChinese: Boolean,
)

/**
 * 免费公开一言 / 语录接口拉取器：
 * - 中文优先请求一言 (`v1.hitokoto.cn` / `international.v1.hitokoto.cn`)，随后回退今日诗词 (`v2.jinrishici.com`)
 * - 英文请求 `dummyjson.com/quotes/random` 与 `zenquotes.io/api/random`
 * - 全网离线时自动回退本地精选池，保证永远不出现空白卡
 */
internal object DailyQuoteStore {
    private const val PREFS_NAME = "home_quote_cache"
    private const val KEY_TEXT = "quote_text"
    private const val KEY_AUTHOR = "quote_author"
    private const val KEY_SOURCE = "quote_source"
    private const val KEY_LANGUAGE = "quote_language"
    private const val KEY_DAY = "quote_day"

    @Volatile
    private var memoryCache: CachedDailyQuote? = null

    private val fallbackZh = listOf(
        DailyQuote("凡是过往，皆为序章。", "莎士比亚", "暴风雨"),
        DailyQuote("黑夜给了我黑色的眼睛，我却用它寻找光明。", "顾城", "一代人"),
        DailyQuote("山川是不卷收的文章，日月为你掌灯伴读。", "简媜", "水问"),
        DailyQuote("世界以痛吻我，要我报之以歌。", "泰戈尔", "飞鸟集"),
        DailyQuote("保持热爱，奔赴下一场山海。", "佚名"),
        DailyQuote("风起于青萍之末，浪成于微澜之间。", "宋玉", "风赋"),
        DailyQuote("生活明朗，万物可爱。", "季羡林"),
        DailyQuote("心有山海，静而不争。", "佚名"),
    )

    private val fallbackEn = listOf(
        DailyQuote("Not all those who wander are lost.", "J.R.R. Tolkien"),
        DailyQuote("Simplicity is the ultimate sophistication.", "Leonardo da Vinci"),
        DailyQuote("Stay hungry, stay foolish.", "Stewart Brand"),
        DailyQuote("We are what we repeatedly do. Excellence, then, is not an act, but a habit.", "Will Durant"),
        DailyQuote("What you seek is seeking you.", "Rumi"),
        DailyQuote("Every moment is a fresh beginning.", "T.S. Eliot"),
    )

    fun fallbackQuote(preferChinese: Boolean, offset: Int = 0): DailyQuote {
        val pool = if (preferChinese) fallbackZh else fallbackEn
        val cal = Calendar.getInstance()
        val seed = cal.get(Calendar.YEAR) * 366 + cal.get(Calendar.DAY_OF_YEAR)
        val idx = ((seed + offset) % pool.size + pool.size) % pool.size
        return pool[idx]
    }

    private fun languageKey(preferChinese: Boolean): String = if (preferChinese) "zh" else "en"

    private fun todayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun isToday(day: String): Boolean = day == todayKey()

    /** 仅读内存缓存 (主线程可用, 不会触碰磁盘) */
    fun peekCached(preferChinese: Boolean): DailyQuote? {
        val cached = memoryCache ?: return null
        if (cached.quote.text.isBlank()) return null
        return if (cached.preferChinese == preferChinese) cached.quote else null
    }

    /** 从 SharedPreferences 读取缓存 (调用方应在 IO 线程调用) */
    @Synchronized
    fun loadCached(context: Context, preferChinese: Boolean): CachedDailyQuote? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val language = languageKey(preferChinese)
        if (prefs.getString(KEY_LANGUAGE, null) != language) return null
        val text = prefs.getString(KEY_TEXT, null)?.trim().orEmpty()
        if (text.isEmpty()) return null
        val quote = DailyQuote(
            text = text,
            author = prefs.getString(KEY_AUTHOR, null).orEmpty(),
            source = prefs.getString(KEY_SOURCE, null).orEmpty(),
        )
        val entry = CachedDailyQuote(
            quote = quote,
            day = prefs.getString(KEY_DAY, null).orEmpty(),
            preferChinese = preferChinese,
        )
        memoryCache = entry
        return entry
    }

    /** 写入缓存 (调用方应在 IO 线程调用) */
    @Synchronized
    fun saveCached(context: Context, preferChinese: Boolean, quote: DailyQuote) {
        val day = todayKey()
        memoryCache = CachedDailyQuote(quote = quote, day = day, preferChinese = preferChinese)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_TEXT, quote.text)
            .putString(KEY_AUTHOR, quote.author)
            .putString(KEY_SOURCE, quote.source)
            .putString(KEY_LANGUAGE, languageKey(preferChinese))
            .putString(KEY_DAY, day)
            .apply()
    }

    /** 请求公开接口; 全部失败返回 null, 由调用方保留现有内容 (不覆盖为兜底语录) */
    suspend fun fetchLiveQuote(preferChinese: Boolean): DailyQuote? =
        withContext(Dispatchers.IO) {
            if (preferChinese) {
                fetchHitokoto("https://v1.hitokoto.cn/?encode=json")?.let { return@withContext it }
                fetchHitokoto("https://international.v1.hitokoto.cn/?encode=json")?.let { return@withContext it }
                fetchJinrishici()?.let { return@withContext it }
            } else {
                fetchDummyJsonQuote()?.let { return@withContext it }
                fetchZenQuote()?.let { return@withContext it }
            }
            null
        }

    /** 拉取成功时同步写入缓存, 避免页面重组/取消导致已拿到的语录丢失 */
    suspend fun fetchAndCache(context: Context, preferChinese: Boolean): DailyQuote? =
        withContext(Dispatchers.IO) {
            val quote = fetchLiveQuote(preferChinese) ?: return@withContext null
            saveCached(context, preferChinese, quote)
            quote
        }

    private fun fetchHitokoto(endpoint: String): DailyQuote? {
        val body = httpGet(endpoint) ?: return null
        return runCatching {
            val obj = JSONObject(body)
            val text = obj.optString("hitokoto").trim()
            if (text.isBlank()) return null
            val fromWho = obj.optString("from_who").takeIf { it.isNotBlank() && it != "null" }?.trim().orEmpty()
            val from = obj.optString("from").takeIf { it.isNotBlank() && it != "null" }?.trim().orEmpty()
            val author = when {
                fromWho.isNotBlank() && from.isNotBlank() -> "$fromWho · 《$from》"
                fromWho.isNotBlank() -> fromWho
                from.isNotBlank() -> "《$from》"
                else -> "一言"
            }
            DailyQuote(text = text, author = author, source = from)
        }.getOrNull()
    }

    private fun fetchJinrishici(): DailyQuote? {
        val body = httpGet("https://v2.jinrishici.com/one.json") ?: return null
        return runCatching {
            val root = JSONObject(body)
            val data = root.optJSONObject("data") ?: return null
            val content = data.optString("content").trim()
            if (content.isBlank()) return null
            val origin = data.optJSONObject("origin")
            val author = origin?.optString("author").orEmpty().trim()
            val title = origin?.optString("title").orEmpty().trim()
            val attribution = when {
                author.isNotBlank() && title.isNotBlank() -> "$author · 《$title》"
                author.isNotBlank() -> author
                title.isNotBlank() -> "《$title》"
                else -> "今日诗词"
            }
            DailyQuote(text = content, author = attribution, source = title)
        }.getOrNull()
    }

    private fun fetchDummyJsonQuote(): DailyQuote? {
        val body = httpGet("https://dummyjson.com/quotes/random") ?: return null
        return runCatching {
            val obj = JSONObject(body)
            val text = obj.optString("quote").trim()
            val author = obj.optString("author").trim().ifBlank { "Unknown" }
            if (text.isBlank()) null else DailyQuote(text = text, author = author)
        }.getOrNull()
    }

    private fun fetchZenQuote(): DailyQuote? {
        val body = httpGet("https://zenquotes.io/api/random") ?: return null
        return runCatching {
            val arr = JSONArray(body)
            val obj = arr.optJSONObject(0) ?: return null
            val text = obj.optString("q").trim()
            val author = obj.optString("a").trim().ifBlank { "Unknown" }
            if (text.isBlank()) null else DailyQuote(text = text, author = author)
        }.getOrNull()
    }

    private fun httpGet(urlString: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3500
                readTimeout = 3500
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "ReveriePaint/Android")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
