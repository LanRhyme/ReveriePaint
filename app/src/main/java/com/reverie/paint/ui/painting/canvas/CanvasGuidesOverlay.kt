/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.canvas

import com.reverie.paint.model.CanvasDecorGeometry
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.brushstore.BrushDiagnostics
import com.reverie.paint.model.CompositionGuideGeometry
import com.reverie.paint.model.Tool
import com.reverie.paint.studio.drawPaintingGuides
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.parseColor

/**
 * Composition guides are display-only, animation-project-only overlays.
 * Each guide has its own high-saturation color; alpha is fixed at 50%.
 */
internal fun DrawScope.drawCompositionGuides(
    vm: PaintViewModel,
    bmpWidth: Float,
    bmpHeight: Float,
    zoom: Float,
    fitScale: Float,
) {
    if (!vm.anim.enabled || vm.compositionGuides.isEmpty() || bmpWidth <= 0f || bmpHeight <= 0f) return
    val scale = (zoom * fitScale).coerceAtLeast(0.001f)
    val strokeWidth = 1.dp.toPx() / scale
    val dashEffect = PathEffect.dashPathEffect(
        floatArrayOf(6.dp.toPx() / scale, 4.dp.toPx() / scale),
    )
    val halfW = bmpWidth / 2f
    val halfH = bmpHeight / 2f
    CompositionGuideGeometry.forEachLine(
        enabled = vm.compositionGuides,
        horizon = vm.compositionHorizon,
        width = bmpWidth,
        height = bmpHeight,
    ) { guide, x1, y1, x2, y2, dashed ->
        drawLine(
            color = Color(guide.colorArgb).copy(alpha = 0.5f),
            start = Offset(x1 - halfW, y1 - halfH),
            end = Offset(x2 - halfW, y2 - halfH),
            strokeWidth = strokeWidth,
            pathEffect = if (dashed) dashEffect else null,
        )
    }
}

/** 上一次记录辅助线慢绘制的时间，避免每帧刷日志 */
private var lastGuideDrawSlowLogMs = 0L

internal fun DrawScope.drawDrawingGuides(
    vm: PaintViewModel,
    bmpWidth: Float,
    bmpHeight: Float,
    zoom: Float,
    fitScale: Float,
) {
    if (bmpWidth <= 0f || bmpHeight <= 0f) return
    val startNs = System.nanoTime()
    drawDrawingGuidesImpl(vm, bmpWidth, bmpHeight, zoom, fitScale)
    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
    if (elapsedMs >= 6f) {
        val now = System.currentTimeMillis()
        if (now - lastGuideDrawSlowLogMs >= 1000L) {
            lastGuideDrawSlowLogMs = now
            BrushDiagnostics.log(
                "guide_draw_slow",
                "ms" to ((elapsedMs * 10f).toInt() / 10f),
                "mode" to vm.drawingGuide.mode.name,
                "guideAngle" to vm.drawingGuide.gridRotationDeg,
            )
        }
    }
}

private fun DrawScope.drawDrawingGuidesImpl(
    vm: PaintViewModel,
    bmpWidth: Float,
    bmpHeight: Float,
    zoom: Float,
    fitScale: Float,
) {
    val guide = vm.drawingGuide
    if (!CanvasDecorGeometry.guidesVisible(guide) || !vm.drawingGuideLinesVisible) return
    drawPaintingGuides(
        guide, vm.docWidth, vm.docHeight, bmpWidth.toInt().toFloat(), bmpHeight.toInt().toFloat(), zoom * fitScale,
        parseColor(guide.colorHex).copy(alpha = guide.opacity), Morandi.accent,
        vm.drawingGuidePanelOpen, transforming = vm.currentToolId == Tool.TRANSFORM.id,
    )
}
