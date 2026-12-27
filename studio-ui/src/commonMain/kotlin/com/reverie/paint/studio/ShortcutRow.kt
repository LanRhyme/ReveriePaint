// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.MAX_SHORTCUT_KEYS_PER_ACTION
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

private enum class CapsuleState { BOUND, EMPTY, CONFLICT }

@Composable
fun ShortcutRow(
    title: String,
    keys: List<String>,
    customized: Boolean,
    hasConflict: Boolean,
    onRecord: () -> Unit,
    onReset: () -> Unit,
    onSlot: ((Int) -> Unit)? = null,
) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RevoTheme.corners.sm))
            .background(if (hasConflict) colors.error.copy(alpha = 0.09f) else Color.Transparent)
            .clickable { onRecord() }
            .padding(start = 8.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasConflict) {
            Icon(
                imageVector = Icons.Rounded.Warning,
                contentDescription = stringResource(Res.string.shortcut_conflict_title),
                tint = colors.error,
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            title,
            color = if (hasConflict) colors.error else colors.text,
            fontSize = 12.sp,
            fontWeight = if (hasConflict) FontWeight.Medium else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (customized) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = stringResource(Res.string.shortcut_reset_row),
                tint = colors.accent.copy(alpha = 0.75f),
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .clickable { onReset() }
                    .padding(3.dp),
            )
            Spacer(Modifier.width(2.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (onSlot != null) {
                repeat(MAX_SHORTCUT_KEYS_PER_ACTION) { slot ->
                    val key = keys.getOrNull(slot)
                    val empty = if (slot == 0) Res.string.keys_empty else Res.string.keys_alternate
                    ShortcutKeyCapsule(
                        text = key ?: stringResource(empty),
                        state = if (key == null) CapsuleState.EMPTY else CapsuleState.BOUND,
                        modifier = Modifier.clickable { onSlot(slot) },
                    )
                }
            } else if (keys.isEmpty()) {
                ShortcutKeyCapsule(text = "—", state = CapsuleState.EMPTY)
            } else {
                keys.take(MAX_SHORTCUT_KEYS_PER_ACTION).forEach { key ->
                    ShortcutKeyCapsule(
                        text = key,
                        state = if (hasConflict) CapsuleState.CONFLICT else CapsuleState.BOUND,
                    )
                }
                if (keys.size > MAX_SHORTCUT_KEYS_PER_ACTION) {
                    ShortcutKeyCapsule(
                        text = "+${keys.size - MAX_SHORTCUT_KEYS_PER_ACTION}",
                        state = CapsuleState.EMPTY,
                    )
                }
            }
        }
    }
}

@Composable
private fun ShortcutKeyCapsule(
    text: String,
    state: CapsuleState,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    val background = when (state) {
        CapsuleState.BOUND -> colors.accent.copy(alpha = 0.14f)
        CapsuleState.EMPTY -> colors.panelHi.copy(alpha = 0.35f)
        CapsuleState.CONFLICT -> colors.error.copy(alpha = 0.16f)
    }
    val content = when (state) {
        CapsuleState.BOUND -> colors.accent
        CapsuleState.EMPTY -> colors.subText.copy(alpha = 0.55f)
        CapsuleState.CONFLICT -> colors.error
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(RevoTheme.corners.xs))
            .background(background)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(
            text,
            color = content,
            fontSize = 10.sp,
            fontWeight = if (state == CapsuleState.BOUND) FontWeight.Medium else FontWeight.Normal,
        )
    }
}
