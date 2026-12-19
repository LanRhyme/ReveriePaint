// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.create

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.ui.components.ReSwitch
import com.reverie.paint.ui.theme.Theme

@Composable
internal fun CreatePigmentMixingOption(checked: Boolean, onChecked: (Boolean) -> Unit) {
    val colors = Theme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.lg))
            .background(colors.panelHi)
            .clickable { onChecked(!checked) }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.pigment_mixing),
            color = colors.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(R.string.create_pigment_mixing_hint),
            modifier = Modifier.weight(1f),
            color = colors.subText,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            textAlign = TextAlign.End,
        )
        ReSwitch(checked = checked, onChecked = onChecked)
    }
}
