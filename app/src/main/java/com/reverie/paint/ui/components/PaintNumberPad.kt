/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import top.reverienook.revo.ui.RevoNumberInput
import top.reverienook.revo.ui.RevoNumberInputLabels
import top.reverienook.revo.ui.RevoNumberInputPopup
import top.reverienook.revo.ui.RevoTheme

// expanded 为 null 时在已有对话框内嵌键盘，布尔值控制锚点浮窗的开关。
@Composable
internal fun PaintNumberPad(
    spec: NumberInputSpec,
    expanded: Boolean?,
    dismiss: () -> Unit,
    commit: (Double) -> Unit,
) {
    val labels = RevoNumberInputLabels(
        backspace = stringResource(R.string.number_backspace),
        clear = stringResource(R.string.clear),
        cancel = stringResource(R.string.cancel),
        confirm = stringResource(R.string.confirm),
        moveLeft = stringResource(R.string.number_cursor_left),
        moveRight = stringResource(R.string.number_cursor_right),
    )
    val ink = RevoTheme.colors.text
    val preview: (@Composable (Double) -> Unit)? = if (!spec.brushPreview) null else { diameter ->
        Canvas(Modifier.size(28.dp)) {
            drawCircle(ink, radius = (diameter.toFloat() / 2f).coerceIn(0.5f, size.minDimension / 2f))
        }
    }
    if (expanded == null) {
        RevoNumberInput(
            spec.text, commit, dismiss, labels,
            range = spec.range, decimals = spec.decimals, unit = spec.unit, preview = preview,
        )
    } else {
        RevoNumberInputPopup(
            expanded, dismiss, spec.text, commit, labels,
            range = spec.range, decimals = spec.decimals, unit = spec.unit, preview = preview,
        )
    }
}
