// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

enum class TabletProtocol(val key: String) {
    Auto("auto"), WinTab("wintab"), WindowsInk("windows_ink");

    companion object {
        fun fromKey(value: String?) = entries.firstOrNull { it.key == value } ?: Auto
    }
}

enum class TabletSignal { Waiting, Unavailable, Unmatched, Received }

/** UI-thread counters for a manually requested diagnostics report. No per-event history. */
class TabletPressureStats internal constructor() {
    val packets = Range()
    val matched = Range()

    class Range internal constructor() {
        var count = 0L
            private set
        var minimum = 0f
            private set
        var maximum = 0f
            private set

        fun record(value: Float) {
            if (!(value > 0f && value <= 1f)) return
            if (count == 0L || value < minimum) minimum = value
            if (value > maximum) maximum = value
            count++
        }
    }
}

/** A host can observe the pen without offering a choice of input API. */
@Stable
class TabletSettings(val supportsProtocolChoice: Boolean) {
    var protocol by mutableStateOf(TabletProtocol.Auto)
        private set
    var signal by mutableStateOf(TabletSignal.Waiting)
    var readers by mutableIntStateOf(0)

    // Keep totals across focus changes. Only a protocol switch replaces the counters.
    // The mutable ranges themselves are never read by a composable on the drawing path.
    var pressureStats by mutableStateOf(TabletPressureStats())
        private set

    fun select(value: TabletProtocol) {
        if (!supportsProtocolChoice || protocol == value) return
        signal = TabletSignal.Waiting
        readers = 0
        pressureStats = TabletPressureStats()
        protocol = value
    }
}

@Composable
internal fun TabletProtocolSettings(settings: TabletSettings) {
    if (!settings.supportsProtocolChoice) return
    val title = stringResource(Res.string.tablet_protocol)
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val protocol = settings.protocol
    val options = listOf(stringResource(Res.string.tablet_protocol_auto), "WinTab", "Windows Ink")
    RevoSettingGroup {
        settingsRow(title, highlight == title) { label ->
            RevoSettingDropdown(
                icon = { Icon(Icons.Rounded.Edit, null) },
                title = label,
                summary = stringResource(Res.string.tablet_protocol_summary),
                selectedIndex = protocol.ordinal,
                placeholder = options.first(),
                options = options,
                onSelect = { settings.select(TabletProtocol.entries[it]) },
            )
        }
    }
    key(protocol) {
        // Use the existing pressure pad with a linear curve and no speed simulation.
        val linear = remember { PressureCurveSettings().points }
        val test = remember { PressureTestSettings(false, 0f, 0f) }
        StylusTestStrokeCanvas(
            linear, test, Modifier.fillMaxWidth().height(108.dp), tabletOnly = true,
        )
    }
    val message = when (settings.signal) {
        TabletSignal.Waiting -> Res.string.tablet_test_waiting
        TabletSignal.Unavailable -> Res.string.tablet_test_unavailable
        TabletSignal.Unmatched -> Res.string.tablet_test_unmatched
        TabletSignal.Received -> Res.string.tablet_test_received
    }
    val colors = RevoTheme.colors
    Text(
        stringResource(message), fontSize = 12.sp, lineHeight = 17.sp,
        color = if (settings.signal == TabletSignal.Unavailable) colors.warning else colors.subText,
    )
}
