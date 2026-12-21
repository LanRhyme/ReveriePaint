/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.R
import com.reverie.paint.model.EncloseFillRegionMode

/**
 * 圈涂 (Enclose and Fill) 核心逻辑与选项更新扩展
 */
internal fun PaintViewModel.updateEncloseFillCloseGap(value: Int) {
    encloseFillCloseGap = value.coerceIn(0, 32)
    saveToolOptions()
}

internal fun PaintViewModel.updateEncloseFillTolerance(value: Int) {
    encloseFillTolerance = value.coerceIn(1, 100)
    saveToolOptions()
}

internal fun PaintViewModel.updateEncloseFillSampleLayers(value: Int) {
    encloseFillSampling = selectSampling(encloseFillSampling, value)
    saveToolOptions()
}

internal fun PaintViewModel.updateEncloseFillExpand(value: Int) {
    encloseFillExpand = value.coerceIn(-16, 32)
    saveToolOptions()
}

internal fun PaintViewModel.updateEncloseFillFeather(value: Int) {
    encloseFillFeather = value.coerceIn(0, 32)
    saveToolOptions()
}

internal fun PaintViewModel.updateEncloseFillRegionMode(mode: EncloseFillRegionMode) {
    encloseFillRegionMode = mode
    saveToolOptions()
}

internal fun PaintViewModel.updateEncloseFillSpecificColor(color: Int) {
    encloseFillSpecificColor = color
    saveToolOptions()
}

internal fun PaintViewModel.updateEncloseFillIncludeContour(include: Boolean) {
    encloseFillIncludeContour = include
    saveToolOptions()
}

internal fun PaintViewModel.updateEncloseFillErase(erase: Boolean) {
    encloseFillErase = erase
    saveToolOptions()
}

/**
 * 执行圈涂填充：将手势套索点提交到底层 Krita 引擎
 */
internal fun PaintViewModel.encloseAndFill(
    points: List<Pair<Int, Int>>,
    tolerance: Int = encloseFillTolerance,
    sampleLayers: Int = encloseFillSampleLayers,
    expand: Int = encloseFillExpand,
    feather: Int = encloseFillFeather,
    closeGap: Int = encloseFillCloseGap,
    regionMode: EncloseFillRegionMode = encloseFillRegionMode,
    specificColor: Int = encloseFillSpecificColor,
    includeContour: Boolean = encloseFillIncludeContour,
    erase: Boolean = encloseFillErase,
) {
    if (points.size < 3) return
    if (isLayerEffectivelyHidden(currentLayerIndex)) {
        showActionToast(R.string.canvas_toast_layer_hidden, R.drawable.ic_eye_off)
        return
    }
    if (!ensureCollabLayerEditable()) return

    commitColorCompareBaseline()
    val xs = IntArray(points.size) { points[it].first }
    val ys = IntArray(points.size) { points[it].second }
    val methodVal = regionMode.methodValue

    runCore(after = {
        refreshLayerThumbs(force = false)
        triggerTimelapseCapture(isChanged = true)
        refreshUndoCounts()
    }) {
        ReverieCoreBridge.encloseAndFill(
            xs,
            ys,
            points.size,
            tolerance,
            sampleLayers,
            expand,
            feather,
            closeGap,
            methodVal,
            specificColor,
            includeContour,
            erase,
        )
        ReverieCoreBridge.flushOnionSkinCaches()
    }
}
