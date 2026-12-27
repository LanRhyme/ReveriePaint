// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** W-16：不适用时整组控件变灰、拦截触摸，并在上方显示原因；reason 为 null 时原样显示 */
@Composable
fun PaintingBrushGate(reason: String?, textSub: Color, content: @Composable () -> Unit) {
    if (reason == null) {
        content()
        return
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(reason, color = textSub, fontSize = 11.sp, modifier = Modifier.padding(vertical = 2.dp))
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = 0.38f }) { content() }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                    .changes.forEach { it.consume() }
                            }
                        }
                    },
            )
        }
    }
}
