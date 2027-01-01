// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.GUTTER
import com.reverie.paint.model.workspace.TAB_CLOSE
import com.reverie.paint.model.workspace.Tabs
import top.reverienook.revo.ui.RevoFlightHost
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoSelectionTrack
import top.reverienook.revo.ui.RevoTheme

/**
 * Shared header. The host owns the grip menu and adds its drag and selection gestures to the
 * equal-width modifier passed to [tabInput]. A locked row still allows selecting visible tabs.
 */
@Composable
fun DockTabRow(
    tabs: Tabs,
    locked: Boolean,
    title: @Composable (DockItem) -> String,
    grip: @Composable () -> Unit,
    tabInput: (Modifier, DockItem) -> Modifier,
    hideDescription: String,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
    closeIcon: @Composable (Color, Dp) -> Unit = { tint, size ->
        Icon(Icons.Rounded.Close, null, Modifier.size(size), tint)
    },
) {
    val colors = RevoTheme.colors
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        grip()
        RevoSelectionTrack(
            selectedKey = tabs.active, modifier = Modifier.weight(1f).fillMaxHeight(),
            color = colors.accent, cornerRadius = 1.dp, durationMillis = StudioTabPeriod,
        ) {
            val track = this
            RevoFlightHost(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxSize()) {
                    tabs.items.forEachIndexed { index, item ->
                        key(item) {
                            val selected = item == tabs.active
                            val ink by animateColorAsState(
                                if (selected) colors.accent else colors.subText,
                                RevoTheme.motion.effects(145), label = "studioTabTitle",
                            )
                            val titleMotion = if (tabs.items.size == 1) Modifier else {
                                Modifier.flightItem(item, index, durationMillis = StudioTabPeriod, arcHeight = 6.dp)
                            }
                            Box(
                                tabInput(Modifier.weight(1f).fillMaxHeight(), item),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    title(item), titleMotion, fontSize = 12.sp, color = ink,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Box(
                                    Modifier.align(Alignment.BottomCenter).width(28.dp).height(2.dp)
                                        .then(with(track) { Modifier.selectionTarget(item) }),
                                )
                            }
                        }
                    }
                }
            }
        }
        if (!locked && tabs.active != DockItem.CANVAS) {
            RevoIconButton(
                description = hideDescription, onClick = onHide, size = TAB_CLOSE.dp,
                iconSize = 14.dp, content = closeIcon,
            )
        } else {
            // The reserved close area is also part of DockGeometry's tab insertion calculation.
            Spacer(Modifier.width(TAB_CLOSE.dp))
        }
    }
}

/** The hit area may be wider than the visible gutter, particularly for touch and stylus input. */
@Composable
fun DockDividerHandle(
    across: Boolean,
    locked: Boolean,
    modifier: Modifier = Modifier,
    thickness: Dp = GUTTER.dp,
    tint: Color = RevoTheme.colors.subText.copy(alpha = .4f),
) {
    val gap = if (across) Modifier.width(thickness).fillMaxHeight() else Modifier.height(thickness).fillMaxWidth()
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(gap.background(RevoTheme.colors.bg), contentAlignment = Alignment.Center) {
            if (!locked) {
                val grip = if (across) Modifier.size(2.dp, 32.dp) else Modifier.size(32.dp, 2.dp)
                Box(grip.background(tint))
            }
        }
    }
}

@Composable
fun DockResizeHandle(
    description: String,
    modifier: Modifier = Modifier,
    iconSize: Dp = 12.dp,
    tint: Color = RevoTheme.colors.subText.copy(alpha = .65f),
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.OpenInFull, description, Modifier.size(iconSize), tint)
    }
}
