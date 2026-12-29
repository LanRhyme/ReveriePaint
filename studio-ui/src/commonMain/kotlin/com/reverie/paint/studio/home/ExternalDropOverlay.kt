/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.studio.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.reverie.paint.studio.resources.*
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

@Composable
fun ExternalDropOverlay(
    visible: Boolean,
    hint: String,
    modifier: Modifier = Modifier,
    accent: Color = RevoTheme.colors.accent,
    panel: Color = RevoTheme.colors.panel,
    hairline: Color = RevoTheme.colors.hairline,
    textColor: Color = RevoTheme.colors.text,
) {
    AnimatedVisibility(
        visible = visible,
        enter = if (RevoTheme.motion == RevoMotion.Off) {
            EnterTransition.None
        } else {
            fadeIn(RevoTheme.motion.enterSpring()) + scaleIn(RevoTheme.motion.enterSpring(), initialScale = 0.96f)
        },
        exit = if (RevoTheme.motion == RevoMotion.Off) {
            ExitTransition.None
        } else {
            fadeOut(RevoTheme.motion.exitTween(160)) + scaleOut(RevoTheme.motion.exitTween(160), targetScale = 0.96f)
        },
        modifier = modifier.fillMaxSize().zIndex(999f),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.28f))
                .padding(20.dp)
                .border(
                    width = 2.5.dp,
                    color = accent,
                    shape = RevoSmoothCornerShape(RevoTheme.corners.dialog),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RevoSmoothCornerShape(RevoTheme.corners.card),
                color = panel.copy(alpha = 0.96f),
                border = BorderStroke(1.dp, hairline),
                shadowElevation = 14.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_import),
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = hint,
                        color = textColor,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
