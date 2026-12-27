// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

/** Repeated actions with the same icon extend the timeout without replaying the transition. */
@Composable
fun <I : Any> PaintingActionToast(
    message: String?,
    icon: I?,
    revision: Long,
    onTimeout: () -> Unit,
    painter: @Composable (I) -> Painter,
    modifier: Modifier = Modifier,
    slot: Modifier = Modifier,
    enabled: Boolean = true,
) {
    LaunchedEffect(revision, message != null) {
        if (message != null) {
            delay(1_000L)
            onTimeout()
        }
    }
    val motion = RevoTheme.motion
    val colors = RevoTheme.colors
    val shape = RoundedCornerShape(RevoTheme.corners.md)
    AnimatedVisibility(
        visible = enabled && message != null,
        enter = if (motion == RevoMotion.Off) EnterTransition.None else
            fadeIn(motion.springSpec(stiffness = Spring.StiffnessMediumLow)) +
                slideInVertically(motion.springSpec(stiffness = Spring.StiffnessMediumLow)) { -it },
        exit = if (motion == RevoMotion.Off) ExitTransition.None else
            fadeOut(motion.exitTween(200)) + slideOutVertically(motion.exitTween(200)) { -it },
        modifier = modifier,
    ) {
        Box(
            slot.clip(shape).background(colors.panelHi.copy(alpha = .94f)).glassBorder(shape)
                .animateContentSize(motion.springSpec(Spring.DampingRatioNoBouncy, Spring.StiffnessHigh))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = message.orEmpty() to icon,
                transitionSpec = {
                    if (motion == RevoMotion.Off || initialState.second == targetState.second) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        (fadeIn(motion.enterSpring()) + scaleIn(motion.enterSpring(), initialScale = .92f))
                            .togetherWith(fadeOut(motion.exitTween(110)) + scaleOut(motion.exitTween(110), 1.06f))
                    }
                },
                label = "actionToastContent",
            ) { (text, image) ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (image != null) Icon(painter(image), null, Modifier.size(15.dp), colors.text)
                    Text(text, color = colors.text, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
