// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.panels

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.reverie.paint.studio.PaintingToolActionButton
import com.reverie.paint.studio.PaintingToolBubbleDropdown
import com.reverie.paint.studio.PaintingToolItem

// Keep Android-only panels on their existing R.drawable IDs.
typealias ToolDropdownItemData<T> = PaintingToolItem<T, Int>

@Composable
fun ToolDropdownTriggerButton(
    iconRes: Int,
    label: String,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    compact: Boolean = false,
    showLabel: Boolean = true,
    onClick: () -> Unit,
) = PaintingToolActionButton(
    icon = painterResource(iconRes), label = label, modifier = modifier, active = active || expanded,
    compact = compact, showLabel = showLabel, dropdown = true, onClick = onClick,
)

@Composable
fun ToolActionButton(
    iconRes: Int,
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    active: Boolean = false,
    compact: Boolean = false,
    showLabel: Boolean = true,
    enabled: Boolean = true,
    description: String = label,
    onClick: () -> Unit,
) = PaintingToolActionButton(
    icon = painterResource(iconRes), label = label, modifier = modifier, primary = primary,
    danger = danger, active = active, compact = compact, showLabel = showLabel, enabled = enabled,
    description = description, onClick = onClick,
)

@Composable
fun <T> ToolBubbleDropdown(
    items: List<ToolDropdownItemData<T>>,
    selected: T? = null,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    labelOverride: String? = null,
    iconOverride: Int? = null,
    showCheckmark: Boolean = (selected != null),
    compact: Boolean = false,
    showLabel: Boolean = true,
) = PaintingToolBubbleDropdown(
    iconPainter = { painterResource(it) }, items = items, selected = selected, onSelect = onSelect,
    modifier = modifier, active = active, labelOverride = labelOverride, iconOverride = iconOverride,
    showCheckmark = showCheckmark, compact = compact, showLabel = showLabel,
)
