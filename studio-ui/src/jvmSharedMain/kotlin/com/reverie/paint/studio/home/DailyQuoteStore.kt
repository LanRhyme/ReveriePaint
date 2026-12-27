// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import com.reverie.paint.model.CachedDailyQuote
import com.reverie.paint.model.DailyQuoteFeed
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal actual fun localQuoteDay(): QuoteDay {
    val now = Calendar.getInstance()
    val seed = now.get(Calendar.YEAR) * 366 + now.get(Calendar.DAY_OF_YEAR)
    return QuoteDay(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now.time), seed)
}

fun persistentDailyQuotes(
    load: (Boolean) -> CachedDailyQuote?,
    save: (Map<String, String>) -> Unit,
) = DailyQuoteActions(
    read = { chinese -> withContext(Dispatchers.IO) { runCatching { load(chinese) }.getOrNull() } },
    refresh = { chinese, day, attribution ->
        withContext(Dispatchers.IO) {
            val quote = DailyQuoteFeed.fetch(chinese, attribution) { isActive } ?: return@withContext null
            if (!isActive) return@withContext null
            val entry = CachedDailyQuote(quote, day, chinese)
            // A read-only configuration folder still permits viewing the result for the current session.
            runCatching { save(entry.fields()) }
            entry
        }
    },
)
