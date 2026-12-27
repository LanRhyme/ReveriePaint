// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import org.json.JSONObject

/** Shared representation of the daily counters in creation_stats.json. The caller owns I/O and serialization. */
object CreationStatistics {
    fun addActivity(
        root: JSONObject,
        date: String,
        strokes: Int = 0,
        seconds: Long = 0,
        canvases: Int = 0,
    ) {
        val daily = root.child("daily")
        val day = daily.child(date)
        day.put("strokes", day.optInt("strokes", 0).plusCount(strokes))
        val elapsed = day.optLong("durationSeconds", 0).coerceAtLeast(0)
        day.put("durationSeconds", elapsed + seconds.coerceIn(0, Long.MAX_VALUE - elapsed))
        day.put("canvasesCreated", day.optInt("canvasesCreated", 0).plusCount(canvases))
    }

    fun addBrush(root: JSONObject, name: String) {
        if (name.isBlank()) return
        val brushes = root.child("brushUsage")
        brushes.put(name, brushes.optInt(name, 0).plusCount(1))
    }

    private fun Int.plusCount(delta: Int): Int =
        (coerceAtLeast(0).toLong() + delta.coerceAtLeast(0)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    private fun JSONObject.child(key: String): JSONObject = optJSONObject(key) ?: JSONObject().also { put(key, it) }

    // Day identifiers represent local calendar dates. Parse those *labels* in UTC to avoid 23/25-hour DST days.
    private fun statistics(days: Set<String>, today: String): Streaks {
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = false
        }
        fun ordinal(date: String): Long? {
            if (date.length != 10 || date[4] != '-' || date[7] != '-') return null
            val position = ParsePosition(0)
            val parsed = format.parse(date, position) ?: return null
            if (position.index != date.length) return null
            return parsed.time / 86_400_000L
        }
        val end = ordinal(today) ?: return Streaks()
        var last = Long.MIN_VALUE
        var running = 0
        var longest = 0
        var recent = 0
        for (date in days.sorted()) {
            val day = ordinal(date) ?: continue
            if (day > end) continue
            if (day > end - 365) recent++
            running = if (day == last + 1) running + 1 else 1
            longest = maxOf(running, longest)
            last = day
        }
        return Streaks(if (last >= end - 1) running else 0, longest, recent)
    }

    private data class Streaks(val current: Int = 0, val longest: Int = 0, val recent: Int = 0)

    fun computeStreaks(activeDates: Set<String>, today: String): Pair<Int, Int> =
        statistics(activeDates, today).let { it.current to it.longest }

    fun summary(
        root: JSONObject,
        today: String,
        canvasSizes: List<Pair<Int, Int>>,
        exports: Int = 0,
        launches: Int = 0,
    ): CreationStatsSummary {
        val daily = root.optJSONObject("daily") ?: JSONObject()
        val brushes = root.optJSONObject("brushUsage") ?: JSONObject()
        val activities = mutableMapOf<String, DailyActivity>()
        var strokes = 0L
        var seconds = 0L
        var canvases = 0
        for (date in daily.keys()) {
            val item = daily.optJSONObject(date) ?: continue
            val day = DailyActivity(
                date,
                item.optInt("strokes", 0).coerceAtLeast(0),
                item.optLong("durationSeconds", 0).coerceAtLeast(0),
                item.optInt("canvasesCreated", 0).coerceAtLeast(0),
            )
            activities[date] = day
            strokes += day.strokes
            seconds += minOf(day.durationSeconds, Long.MAX_VALUE - seconds)
            canvases = canvases.plusCount(day.canvasesCreated)
        }
        val streaks = statistics(activities.filterValues { it.level > 0 }.keys, today)
        val aspects = canvasSizes.asSequence().filter { (w, h) -> w > 0 && h > 0 }
            .groupingBy { (w, h) -> simplifyRatio(w, h) }.eachCount()
        val usage = brushes.keys().asSequence().map { it to brushes.optInt(it, 0) }
        return CreationStatsSummary(
            totalStrokes = strokes,
            totalDurationSeconds = seconds,
            totalCanvases = maxOf(canvases, canvasSizes.size),
            totalExports = exports.coerceAtLeast(0),
            appLaunches = launches.coerceAtLeast(0),
            currentStreakDays = streaks.current,
            longestStreakDays = streaks.longest,
            activeDaysPastYear = streaks.recent,
            dailyActivities = activities,
            topAspectRatios = aspects.toList().sortedByDescending { it.second }.take(4),
            topBrushes = usage.filter { it.second > 0 }.sortedByDescending { it.second }.take(5).toList(),
            asOfDate = today,
        )
    }

    private fun simplifyRatio(w: Int, h: Int): String {
        if (w == h) return "1:1"
        fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
        val g = gcd(w, h)
        val sw = w / g
        val sh = h / g
        return if (sw in 1..21 && sh in 1..21) "$sw:$sh"
        else {
            val r = w.toFloat() / h.toFloat()
            when {
                kotlin.math.abs(r - 16f / 9f) < 0.05f -> "16:9"
                kotlin.math.abs(r - 9f / 16f) < 0.05f -> "9:16"
                kotlin.math.abs(r - 4f / 3f) < 0.05f -> "4:3"
                kotlin.math.abs(r - 3f / 4f) < 0.05f -> "3:4"
                kotlin.math.abs(r - 3f / 2f) < 0.05f -> "3:2"
                kotlin.math.abs(r - 2f / 3f) < 0.05f -> "2:3"
                else -> "${w}×${h}"
            }
        }
    }
}
