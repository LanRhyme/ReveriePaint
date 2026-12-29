// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.SnapshotLimits
import com.reverie.paint.studio.paintingPlural
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** The per-session limit excludes recovery drafts left by other processes. */
@Composable
fun snapshotHistorySummary(count: Int, limit: Int, megabytes: String, includesOtherSessions: Boolean): String =
    when {
        count == 0 -> stringResource(Res.string.settings_auto_save_history_sub)
        includesOtherSessions -> stringResource(Res.string.auto_save_history_stats, count, megabytes)
        else -> paintingPlural(Res.plurals.auto_save_history_stats_with_limit, limit, count, limit, megabytes)
    }

@Composable
fun AutoSaveCapacityDropdown(
    colors: HomePalette,
    triggerShape: Shape,
    maxSnapshots: Int,
    onSelectCount: (Int) -> Unit,
) {
    val motion = RevoTheme.motion
    var showCapacityMenu by remember { mutableStateOf(false) }
    val capInteraction = remember { MutableInteractionSource() }
    val triggerBg by animateColorAsState(
        targetValue = if (showCapacityMenu) colors.accent.copy(alpha = 0.12f) else colors.panelHi,
        animationSpec = motion.exitTween(160),
        label = "AutoSaveCapTriggerBg",
    )
    val triggerBorder by animateColorAsState(
        targetValue = if (showCapacityMenu) colors.accent.copy(alpha = 0.45f) else colors.hairline,
        animationSpec = motion.exitTween(160),
        label = "AutoSaveCapTriggerBorder",
    )

    Box {
        Row(
            modifier = Modifier
                .pressScale(capInteraction, pressedScale = motion.cardPressScale)
                .clip(triggerShape)
                .background(triggerBg)
                .border(0.75.dp, triggerBorder, triggerShape)
                .clickable(interactionSource = capInteraction, indication = null) { showCapacityMenu = true }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.auto_save_capacity_pill, maxSnapshots),
                color = colors.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(4.dp))
            RevoChevronIcon(
                expanded = showCapacityMenu,
                tint = colors.accent,
                size = 11.dp,
            )
        }
        RevoDropdownMenu(
            expanded = showCapacityMenu,
            onDismissRequest = { showCapacityMenu = false },
        ) {
            SnapshotLimits.choices.forEach { count ->
                val isSelected = count == maxSnapshots
                RevoDropdownMenuItem(
                    text = if (count == SnapshotLimits.DEFAULT) {
                        stringResource(Res.string.settings_snapshot_count_default, count)
                    } else {
                        stringResource(Res.string.settings_snapshot_count_unit, count)
                    },
                    selected = isSelected,
                    onClick = {
                        onSelectCount(count)
                        showCapacityMenu = false
                    },
                )
            }
        }
    }
}
