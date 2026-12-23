// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.reverie.paint.R
import com.reverie.paint.core.CreationStatsManager
import com.reverie.paint.model.StudioHoliday
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
internal fun rememberStudioDay(): String {
    val owner = LocalLifecycleOwner.current
    val initial = remember { CreationStatsManager.getTodayString() }
    return produceState(initial, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                value = CreationStatsManager.getTodayString()
                delay(60_000L)
            }
        }
    }.value
}

internal class HolidayScene(val day: StudioHoliday) {
    var onReplayChase by mutableStateOf<(() -> Unit)?>(null)
    val inks = day.swatches.map { Color(android.graphics.Color.parseColor(it)) }
    val title = when (day) {
        StudioHoliday.CHRISTMAS -> R.string.holiday_fir
        StudioHoliday.NEW_YEAR -> R.string.holiday_sparks
        StudioHoliday.SPRING -> R.string.holiday_lantern
        StudioHoliday.APRIL -> R.string.holiday_paws
        StudioHoliday.MOON -> R.string.holiday_moon
        StudioHoliday.HALLOWEEN -> R.string.holiday_ghost
    }
}

@Composable
internal fun rememberHolidayScene(key: String, enabled: Boolean): HolidayScene? =
    remember(key, enabled) { if (enabled) StudioHoliday.onDate(key)?.let(::HolidayScene) else null }
