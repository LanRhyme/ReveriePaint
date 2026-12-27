// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

/** Shared by the color selection tools and Android's fill gesture. */
@Composable
fun PaintingToleranceHud(
    visible: Boolean,
    value: Int,
    modifier: Modifier = Modifier,
    fillLabel: String? = null,
) {
    val colors = RevoTheme.colors
    val shape = RoundedCornerShape(RevoTheme.corners.md)
    val motion = RevoTheme.motion
    AnimatedVisibility(
        visible = visible,
        enter = if (motion == RevoMotion.Off) EnterTransition.None else
            fadeIn(motion.springSpec(stiffness = Spring.StiffnessMediumLow)) +
                slideInVertically(motion.springSpec(stiffness = Spring.StiffnessMediumLow)) { -it },
        exit = if (motion == RevoMotion.Off) ExitTransition.None else
            fadeOut(motion.exitTween(160)) + slideOutVertically(motion.exitTween(160)) { -it },
        modifier = modifier,
    ) {
        val icon = if (fillLabel != null) Res.drawable.ic_fill else Res.drawable.ic_magicwand
        val label = fillLabel ?: stringResource(Res.string.selection_tolerance)
        val tolerance = value.coerceIn(SelectionOptions.TOLERANCE)
        Row(
            Modifier.clip(shape).background(colors.panelHi.copy(alpha = .94f)).glassBorder(shape)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(icon), label, Modifier.size(15.dp), tint = colors.text)
            Text(label, color = colors.text, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            Box(
                Modifier.weight(1f, fill = false).width(120.dp).height(5.dp)
                    .clip(CircleShape).background(colors.text.copy(alpha = .14f)),
            ) {
                Box(
                    Modifier.fillMaxHeight().fillMaxWidth(tolerance / 100f)
                        .clip(CircleShape).background(colors.accent),
                )
            }
            Text(
                "$tolerance%", color = colors.accent, fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.widthIn(min = 36.dp),
            )
        }
    }
}
