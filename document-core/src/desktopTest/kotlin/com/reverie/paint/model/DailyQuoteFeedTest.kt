// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import java.io.IOException
import kotlin.test.*

class DailyQuoteFeedTest {
    private val labels = QuoteAttribution("Hitokoto", "Poetry", "Unknown")

    @Test fun malformedResponsesFallThroughToTheCorrectLanguageOnly() {
        val tried = mutableListOf<String>()
        val verse = DailyQuoteFeed.firstAvailable(true, labels) {
            tried += it
            when (tried.size) {
                1 -> throw IOException("offline")
                2 -> """{"hitokoto":null,"from":"invalid"}"""
                else -> """{"data":{"content":" Line ","origin":{"title":"Verse","author":"Poet"}}}"""
            }
        }
        assertEquals(
            listOf(
                "https://v1.hitokoto.cn/?encode=json", "https://international.v1.hitokoto.cn/?encode=json",
                "https://v2.jinrishici.com/one.json",
            ),
            tried,
        )
        assertEquals(DailyQuote("Line", "Poet · 《Verse》", "Verse"), verse)
        tried.clear()
        val quote = DailyQuoteFeed.firstAvailable(false, labels) {
            tried += it
            if (tried.size == 1) "{" else """[{"q":"Ink","a":"Author"}]"""
        }
        assertEquals(listOf("https://dummyjson.com/quotes/random", "https://zenquotes.io/api/random"), tried)
        assertEquals(DailyQuote("Ink", "Author"), quote)
    }

    @Test fun stopAtFirstValidPlainTextAndHandleMissingAttribution() {
        var attempts = 0
        val quote = DailyQuoteFeed.firstAvailable(true, labels) {
            attempts++
            """{"hitokoto":"A line","from_who":"null","from":null}"""
        }
        assertEquals(1, attempts)
        assertEquals(DailyQuote("A line", "Hitokoto"), quote)
        assertEquals(
            DailyQuote("Dream", "Unknown"),
            DailyQuoteFeed.firstAvailable(false, labels) { """{"quote":"Dream"}""" },
        )
        for (bad in listOf("", "[]", "[".repeat(500), """{"quote":"${"x".repeat(513)}"}""", "{\"quote\":123}")) {
            assertNull(DailyQuoteFeed.firstAvailable(false, labels) { bad })
        }
    }

    @Test fun cacheKeysStayCompatibleAndLanguagesNeverMix() {
        val entry = CachedDailyQuote(DailyQuote("Ink", "Author", "Source"), "2026-01-01", true)
        val fields = entry.fields()
        assertEquals("zh", fields["quote_language"])
        assertEquals(entry, CachedDailyQuote.read(true, fields::get))
        assertNull(CachedDailyQuote.read(false, fields::get))
        assertNull(CachedDailyQuote.read(true, (fields - "quote_text")::get))
    }
}
