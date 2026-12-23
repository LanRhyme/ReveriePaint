// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.create

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun CanvasOptions(
    pigment: Boolean,
    onPigmentChange: (Boolean) -> Unit,
    animation: Boolean,
    onAnimationChange: (Boolean) -> Unit,
    compact: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CanvasOption(
            title = stringResource(R.string.pigment_mixing),
            hint = stringResource(R.string.create_pigment_mixing_hint),
            checked = pigment,
            onChecked = onPigmentChange,
            compact = compact,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        CanvasOption(
            title = stringResource(R.string.home_quick_preset_animation),
            hint = stringResource(
                if (animation) R.string.create_anim_timeline_active else R.string.create_anim_single_frame,
            ),
            checked = animation,
            onChecked = onAnimationChange,
            compact = compact,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

@Composable
internal fun CanvasOption(
    title: String,
    hint: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    compact: Boolean,
    modifier: Modifier,
) {
    val colors = RevoTheme.colors
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(RevoTheme.corners.lg))
            .background(colors.panel)
            .clickable { onChecked(!checked) }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                color = colors.text,
                fontSize = if (compact) 12.sp else 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (!compact) Text(hint, color = colors.subText, fontSize = 11.sp, lineHeight = 15.sp)
        }
        RevoSwitch(checked = checked, onCheckedChange = onChecked)
    }
}
