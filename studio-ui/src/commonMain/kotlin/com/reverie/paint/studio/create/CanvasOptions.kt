// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.create

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*

@Composable
fun CanvasOptions(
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
            title = stringResource(Res.string.pigment_mixing),
            hint = stringResource(Res.string.create_pigment_mixing_hint),
            checked = pigment,
            onChecked = onPigmentChange,
            compact = compact,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        CanvasOption(
            title = stringResource(Res.string.home_quick_preset_animation),
            hint = stringResource(
                if (animation) Res.string.create_anim_timeline_active else Res.string.create_anim_single_frame,
            ),
            checked = animation,
            onChecked = onAnimationChange,
            compact = compact,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
    }
}
