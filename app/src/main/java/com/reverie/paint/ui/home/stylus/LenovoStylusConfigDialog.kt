/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home.stylus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.updateLenovoZuiHapticsEnabled
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun LenovoStylusConfigDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    val colors = RevoTheme.colors

    StylusConfigDialog(
        iconRes = R.drawable.ic_pen_lenovo,
        title = stringResource(R.string.stylus_lenovo_title),
        onDismiss = onDismiss,
    ) {
        StylusDialogSectionTitle(stringResource(R.string.stylus_lenovo_haptics))
        StylusDialogCard {
            StylusDialogSwitchItem(
                title = stringResource(R.string.stylus_lenovo_haptics_enabled),
                summary = stringResource(R.string.stylus_lenovo_haptics_enabled_desc),
                checked = vm.lenovoZuiHapticsEnabled,
                onCheckedChange = { vm.updateLenovoZuiHapticsEnabled(it) },
            )
        }

        Spacer(Modifier.height(14.dp))

        // 提示卡片
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(RevoTheme.corners.md))
                .background(colors.accent.copy(alpha = 0.08f))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_help_circle),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier
                    .size(16.dp)
                    .padding(top = 1.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.stylus_lenovo_hint),
                color = colors.subText,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
        }
    }
}
