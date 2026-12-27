// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.create

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.studio.create.CanvasOption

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
