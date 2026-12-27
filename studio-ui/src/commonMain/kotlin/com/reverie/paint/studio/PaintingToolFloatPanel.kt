// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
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
