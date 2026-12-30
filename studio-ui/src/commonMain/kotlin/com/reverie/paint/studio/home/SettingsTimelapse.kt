// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import com.reverie.paint.studio.StudioTimelapseState
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

internal enum class TimelapsePreference(val label: StringResource, val hint: StringResource) {
    Record(Res.string.lapse_record, Res.string.lapse_record_hint),
    Resolution(Res.string.lapse_resolution, Res.string.lapse_resolution_hint),
    Quality(Res.string.lapse_quality, Res.string.lapse_quality_hint),
    Interval(Res.string.lapse_interval, Res.string.lapse_interval_hint),
    Limit(Res.string.lapse_limit, Res.string.lapse_limit_hint),
}

private val defaultResolutions = listOf(720, 1080, 1440, 2160)
private val defaultQualities = listOf(75, 85, 95)
private val defaultIntervals = listOf(200L, 500L, 1000L, 2000L)
private val defaultLimits = listOf(1000, 2000, 3000, 5000)

private fun <T : Comparable<T>> List<T>.withCurrent(value: T) = if (value in this) this else (this + value).sorted()

@Composable
internal fun TimelapsePreferences(state: StudioTimelapseState) {
    val update = state.onSettings ?: return
    val setting = state.settings
    // Preserve valid imported settings even when they fall between the standard presets.
    val resolutions = defaultResolutions.withCurrent(setting.resolution)
    val qualities = defaultQualities.withCurrent(setting.quality)
    val intervals = defaultIntervals.withCurrent(setting.intervalMillis)
    val limits = defaultLimits.withCurrent(setting.maxFrames)
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val labels = TimelapsePreference.entries.map { stringResource(it.label) }
    SettingsSection(stringResource(Res.string.gallery_action_replay))
    RevoSettingGroup {
        for (item in TimelapsePreference.entries) {
            if (item != TimelapsePreference.Record && !setting.enabled) continue
            val label = labels[item.ordinal]
            settingsRow(label, highlight == label) { title ->
                val hint = stringResource(item.hint)
                when (item) {
                    TimelapsePreference.Record -> RevoSettingSwitch(
                        title, setting.enabled, { update(setting.copy(enabled = it)) },
                        summary = hint, icon = { Icon(Icons.Rounded.Videocam, null) },
                    )
                    TimelapsePreference.Resolution -> RevoSettingSegment(
                        title, resolutions.map { stringResource(Res.string.lapse_pixels, it) },
                        resolutions.indexOf(setting.resolution), { update(setting.copy(resolution = resolutions[it])) },
                        summary = hint, icon = { Icon(Icons.Rounded.Hd, null) },
                    )
                    TimelapsePreference.Quality -> RevoSettingSegment(
                        title, qualities.map { stringResource(Res.string.theme_value_percent, it) },
                        qualities.indexOf(setting.quality), { update(setting.copy(quality = qualities[it])) },
                        summary = hint, icon = { Icon(Icons.Rounded.Image, null) },
                    )
                    TimelapsePreference.Interval -> RevoSettingSegment(
                        title, intervals.map { stringResource(Res.string.lapse_seconds, (it / 1000.0).toString()) },
                        intervals.indexOf(setting.intervalMillis),
                        { update(setting.copy(intervalMillis = intervals[it])) },
                        summary = hint, icon = { Icon(Icons.Rounded.Timer, null) },
                    )
                    TimelapsePreference.Limit -> RevoSettingSegment(
                        title, limits.map { it.toString() }, limits.indexOf(setting.maxFrames),
                        { update(setting.copy(maxFrames = limits[it])) },
                        summary = hint, icon = { Icon(Icons.Rounded.Speed, null) },
                    )
                }
            }
        }
    }
}
