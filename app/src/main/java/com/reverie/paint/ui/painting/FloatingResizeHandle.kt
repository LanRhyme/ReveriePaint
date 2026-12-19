// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.ui.theme.Theme

/** Shared bottom-right corner grip. The touch area is larger than the visible diagonals. */
@Composable
internal fun FloatingResizeHandle(
    onResizeDrag: (Float, Float) -> Unit,
    onResizeEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val drag by rememberUpdatedState(onResizeDrag)
    val finish by rememberUpdatedState(onResizeEnd)
    val label = stringResource(R.string.floating_panel_resize)
    val ink = Theme.current.subText.copy(alpha = .75f)
    Box(
        modifier = modifier
            .semantics { contentDescription = label }
            .pointerInput(Unit) {
                detectDragGestures(onDragEnd = { finish() }, onDragCancel = { finish() }) { change, delta ->
                    change.consume()
                    drag(delta.x, delta.y)
                }
            }
            .padding(bottom = 3.dp, end = 3.dp),
        contentAlignment = Alignment.BottomEnd,
    ) {
        Canvas(Modifier.size(12.dp)) {
            val w = size.width
            val h = size.height
            val stroke = 1.6.dp.toPx()
            drawLine(ink, Offset(w, h * .35f), Offset(w * .35f, h), stroke)
            drawLine(ink, Offset(w, h * .72f), Offset(w * .72f, h), stroke)
        }
    }
}
