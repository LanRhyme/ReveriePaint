// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTheme

@Composable
fun PaintingLongPressEyedropper(
    enabled: Boolean,
    onEnabled: (Boolean) -> Unit,
    sensitivity: Int,
    onSensitivity: (Int) -> Unit,
    delayMs: Long,
    penOnlyMode: Boolean,
    stylusEnabled: Boolean,
    onStylusEnabled: (Boolean) -> Unit,
) {
    val description = if (penOnlyMode) Res.string.settings_eyedropper_long_press_stylus_desc
    else Res.string.settings_eyedropper_long_press_finger_desc
    EyedropperSwitch(
        stringResource(Res.string.settings_eyedropper_long_press_title),
        stringResource(description), enabled, onEnabled,
    )
    if (!enabled) return
    SettingsInnerDivider()
    val colors = RevoTheme.colors
    val level = sensitivity.coerceIn(1, 5)
    val label = when (level) {
        1 -> Res.string.settings_eyedropper_speed_lowest
        2 -> Res.string.settings_eyedropper_speed_slow
        3 -> Res.string.settings_eyedropper_speed_normal
        4 -> Res.string.settings_eyedropper_speed_fast
        else -> Res.string.settings_eyedropper_speed_highest
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(Res.string.settings_eyedropper_sensitivity),
                Modifier.weight(1f).padding(end = 8.dp), color = colors.text, fontSize = 13.sp,
            )
            Box(
                Modifier.clip(RevoSmoothCornerShape(4.dp * RevoTheme.corners.scale))
                    .background(colors.panel).padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    stringResource(
                        Res.string.settings_eyedropper_level_summary, level, stringResource(label), "${delayMs}ms",
                    ),
                    color = colors.subText, fontSize = 11.sp,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        RevoSegmentedBar(
            count = 5, selectedIndex = level - 1, onSelect = { onSensitivity(it + 1) },
            modifier = Modifier.fillMaxWidth().height(32.dp),
        ) { index, active ->
            Text(
                stringResource(Res.string.settings_eyedropper_level_suffix, index + 1),
                color = if (active) colors.onAccent else colors.subText,
                fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            )
        }
    }
    SettingsInnerDivider()
    EyedropperSwitch(
        stringResource(Res.string.settings_eyedropper_stylus_in_pen_mode_title),
        stringResource(Res.string.settings_eyedropper_stylus_in_pen_mode_desc),
        stylusEnabled, onStylusEnabled,
    )
}

@Composable
private fun EyedropperSwitch(
    title: String,
    description: String,
    enabled: Boolean,
    onEnabled: (Boolean) -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, color = colors.text, fontSize = 13.sp)
            Text(description, color = colors.subText, fontSize = 11.sp)
        }
        RevoSwitch(enabled, onEnabled, Modifier.semantics { contentDescription = title })
    }
}
