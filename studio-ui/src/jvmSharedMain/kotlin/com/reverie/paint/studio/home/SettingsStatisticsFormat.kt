// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Use the UI locale for labels and the host's local date for keys, including across DST boundaries. */
internal actual fun activityCalendar(
    today: String,
    weeks: Int,
    languageTag: String,
    datePattern: String,
): ActivityCalendar {
    val locale = Locale.forLanguageTag(languageTag)
    val iso = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val month = SimpleDateFormat("MMM", locale)
    val display = SimpleDateFormat(datePattern, locale)
    val now = runCatching { iso.parse(today) }.getOrNull() ?: Date()
    val calendar = Calendar.getInstance(Locale.US).apply {
        time = now
        val weekday = (get(Calendar.DAY_OF_WEEK) + 5) % 7
        add(Calendar.DAY_OF_YEAR, 7 - weekday - weeks * 7)
    }
    var previous = -1
    val headers = mutableMapOf<Int, String>()
    val grid = List(weeks) { week ->
        val current = calendar.get(Calendar.MONTH)
        if (current != previous) headers[week] = month.format(calendar.time)
        previous = current
        List(7) {
            val key = iso.format(calendar.time)
            calendar.add(Calendar.DAY_OF_YEAR, 1)
            key
        }
    }
    // If the first month only occupies one week, leave room for the next complete month label.
    if (1 in headers) headers.remove(0)
    return ActivityCalendar(iso.format(now), grid, headers) { key ->
        runCatching { display.format(checkNotNull(iso.parse(key))) }.getOrDefault(key)
    }
}

internal actual fun formatStrokeCount(value: Long, languageTag: String, abbreviation: String?): String {
    val locale = Locale.forLanguageTag(languageTag)
    if (abbreviation == null || value < 10_000) return String.format(locale, "%,d", value)
    val unit = if (locale.language == "zh") 10_000.0 else 1_000.0
    return String.format(locale, abbreviation, value / unit)
}
