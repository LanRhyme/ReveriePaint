// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.canvas

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.PaintViewModel.CanvasCirclePreviewKind
import com.reverie.paint.core.brushSize
import com.reverie.paint.core.toolOpacity
import com.reverie.paint.studio.CIRCLE_PREVIEW_MILLIS
import com.reverie.paint.studio.PaintingCirclePreview
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.parseColor
import kotlinx.coroutines.delay

@Composable
internal fun CanvasCirclePreviewOverlay(
    vm: PaintViewModel,
    canvasScale: () -> Float,
    suppressed: Boolean,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(vm.canvasCirclePreviewRevision, vm.canvasCirclePreviewPinned) {
        if (vm.canvasCirclePreviewKind != null && !vm.canvasCirclePreviewPinned) {
            delay(CIRCLE_PREVIEW_MILLIS)
            vm.canvasCirclePreviewKind = null
        }
    }
    val kind = vm.canvasCirclePreviewKind ?: return
    val brush = remember(vm.brushColor) { parseColor(vm.brushColor) }
    val liquify = kind == CanvasCirclePreviewKind.LIQUIFY_SIZE
    PaintingCirclePreview(
        visible = !suppressed,
        color = if (liquify) Morandi.accent.copy(alpha = .24f)
            else brush.copy(alpha = vm.toolOpacity.toFloat().coerceIn(0f, 1f)),
        diameterPx = when (kind) {
            CanvasCirclePreviewKind.BRUSH_SIZE -> ({ vm.brushSize.toFloat() * canvasScale() })
            CanvasCirclePreviewKind.LIQUIFY_SIZE -> ({ vm.liquifyBrushSize * canvasScale() })
            CanvasCirclePreviewKind.BRUSH_OPACITY -> null
        },
        speed = vm.uiAnimationSpeed,
        modifier = modifier,
        rim = if (liquify) Morandi.accent else Color.White,
    )
}
