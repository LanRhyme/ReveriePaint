// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

@Composable
fun BoxScope.WaveLoadingHint(
    visible: Boolean, panel: Color, accent: Color, text: Color, label: @Composable () -> String,
) {
    val motion = RevoTheme.motion
    AnimatedVisibility(
        visible, enter = fadeIn(motion.effects(170)), exit = fadeOut(motion.effects(120)),
        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 32.dp),
    ) {
        val pill = RoundedCornerShape(999.dp)
        Row(
            Modifier.shadow(10.dp, pill, clip = false).clip(pill).background(panel.copy(alpha = 0.92f))
                .glassBorder(pill).padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(Modifier.size(16.dp), color = accent, strokeWidth = 2.2.dp)
            Text(label(), color = text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}
