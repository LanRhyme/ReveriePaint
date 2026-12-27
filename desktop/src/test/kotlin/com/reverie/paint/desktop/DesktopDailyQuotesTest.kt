// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.CachedDailyQuote
import com.reverie.paint.model.DailyQuote
import java.nio.file.Files
import kotlin.test.*

class DesktopDailyQuotesTest {
    @Test fun loadOnlyCompleteSameLanguageCachesWithinSizeLimit() {
        val directory = Files.createTempDirectory("quote-cache").toFile()
        try {
            val cache = DesktopDailyQuotes(directory)
            assertNull(cache.read(false))
            val quote = CachedDailyQuote(DailyQuote("Ink 🖋", "Author"), "2026-01-01", false)
            cache.write(quote.fields())
            val restored = DesktopDailyQuotes(directory)
            assertNull(restored.read(true))
            assertEquals(quote, restored.read(false))
            directory.resolve("daily-quote.properties").writeText("x".repeat(16_385))
            assertNull(restored.read(false))
        } finally {
            directory.deleteRecursively()
        }
    }
}
