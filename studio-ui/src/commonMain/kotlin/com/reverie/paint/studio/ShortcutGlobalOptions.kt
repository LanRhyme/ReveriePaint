// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.ShortcutBehavior
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSettingCard
import top.reverienook.revo.ui.RevoSettingSwitch
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoTheme

@Composable
fun ShortcutGlobalOptions(
    value: ShortcutBehavior,
    onChange: (ShortcutBehavior) -> Unit,
    onFinishThreshold: () -> Unit = {},
    readout: @Composable (String) -> Unit = { Text(it, color = RevoTheme.colors.text, fontSize = 12.sp) },
) {
    val colors = RevoTheme.colors
    RevoSettingCard {
        RevoSettingSwitch(
            title = stringResource(Res.string.shortcut_hold_temporary),
            summary = stringResource(Res.string.shortcut_hold_temporary_desc),
            checked = value.holdTemporary,
            onCheckedChange = { onChange(value.copy(holdTemporary = it)) },
        )
        RevoSettingSwitch(
            title = stringResource(Res.string.shortcut_auto_repeat),
            summary = stringResource(Res.string.shortcut_auto_repeat_desc),
            checked = value.autoRepeat,
            onCheckedChange = { onChange(value.copy(autoRepeat = it)) },
        )
        Text(
            stringResource(Res.string.shortcut_space_hint),
            color = colors.subText, fontSize = 10.sp,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
    }
    if (value.holdTemporary) {
        val range = ShortcutBehavior.holdRange
        readout(stringResource(Res.string.shortcut_threshold, value.threshold))
        RevoSlider(
            value = value.threshold.toFloat(), onValueChange = { onChange(value.copy(threshold = it.toInt())) },
            modifier = Modifier.height(20.dp), valueRange = range.first.toFloat()..range.last.toFloat(),
            onValueChangeFinished = onFinishThreshold,
        )
    }
}
