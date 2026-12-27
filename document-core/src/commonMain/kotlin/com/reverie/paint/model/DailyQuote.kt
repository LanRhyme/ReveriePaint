// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

data class DailyQuote(val text: String, val author: String, val source: String = "")

data class QuoteAttribution(val hitokoto: String, val poetry: String, val unknown: String)

/** The original Android cache stores only the last successful response and its language. */
data class CachedDailyQuote(val quote: DailyQuote, val day: String, val preferChinese: Boolean) {
    fun fields() = mapOf(
        "quote_text" to quote.text,
        "quote_author" to quote.author,
        "quote_source" to quote.source,
        "quote_language" to language(preferChinese),
        "quote_day" to day,
    )

    companion object {
        private fun language(chinese: Boolean) = if (chinese) "zh" else "en"

        fun read(preferChinese: Boolean, field: (String) -> String?): CachedDailyQuote? {
            if (field("quote_language") != language(preferChinese)) return null
            val text = field("quote_text").orEmpty().trim()
            if (text.isEmpty() || text.length > 512) return null
            val author = field("quote_author").orEmpty().take(256)
            val source = field("quote_source").orEmpty().take(120)
            return CachedDailyQuote(
                DailyQuote(text, author, source), field("quote_day").orEmpty().take(10), preferChinese,
            )
        }
    }
}
