// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

/** Hosts own the drag gesture and available width. [background] can supply the native glass effect. */
@Composable
fun PaintingToolFloatPanel(
    modifier: Modifier = Modifier,
    opacity: Float = 0.94f,
    hover: Modifier = Modifier,
    background: Modifier? = null,
    content: @Composable () -> Unit,
) {
    val capsule = RevoSmoothCornerShape(RevoTheme.corners.card)
    Box(
        modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            .then(hover)
            .clip(capsule)
            .then(background ?: Modifier.background(RevoTheme.colors.panel.copy(alpha = opacity.coerceIn(0f, 1f))))
            .glassBorder(capsule)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Keep the toolbar centred when the properties drawer changes width.
        Box(
            Modifier.animateContentSize(
                animationSpec = RevoTheme.motion.springSpec(dampingRatio = 1f, stiffness = 500f),
                alignment = Alignment.TopCenter,
            ),
        ) { content() }
    }
}

@Composable
fun PaintingToolFloatChip(
    label: String,
    icon: Painter? = null,
    selected: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) .92f else 1f,
        RevoTheme.motion.springSpec(dampingRatio = .6f, stiffness = 500f),
        label = "toolFloatChipScale",
    )
    val background = when {
        selected -> colors.accent
        danger -> colors.error.copy(alpha = .16f)
        else -> colors.panelHi
    }
    val foreground = when {
        selected -> colors.onAccent
        danger -> colors.error
        else -> null
    }
    Row(
        modifier = Modifier.scale(scale).clip(RevoTheme.corners.smoothShape(8.dp)).background(background)
            .selectable(selected, source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(13.dp), tint = foreground ?: colors.accent)
        Text(
            label, color = foreground ?: colors.text, fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
