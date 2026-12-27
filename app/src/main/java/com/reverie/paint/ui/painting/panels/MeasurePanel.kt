/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.saveToolOptions
import com.reverie.paint.studio.PaintingMeasurePanel
import dev.chrisbanes.haze.HazeState

@Composable
fun MeasurePanel(
    vm: PaintViewModel,
    strokeWidth: Float,
    onStrokeWidth: (Float) -> Unit,
    onClear: () -> Unit,
    hazeState: HazeState? = null,
) {
    ToolFloatPanel(modifier = Modifier, vm = vm, hazeState = hazeState) {
        PaintingMeasurePanel(strokeWidth, { width ->
            onStrokeWidth(width)
            vm.saveToolOptions()
        }, onClear)
    }
}
