/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.graphics.Matrix
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.shapeTransforms
import com.reverie.paint.studio.PaintingShapeState

class ShapeState : PaintingShapeState() {
    private var guideCache: DrawingGuideConfig? = null
    private var guideWidth = 0
    private var guideHeight = 0
    private var matrices = emptyList<Matrix>()

    internal fun branchMatrices(guide: DrawingGuideConfig, width: Int, height: Int): List<Matrix> {
        if (guideCache != guide || guideWidth != width || guideHeight != height) {
            matrices = guide.shapeTransforms(width, height).map { values -> Matrix().apply { setValues(values) } }
            guideCache = guide
            guideWidth = width
            guideHeight = height
        }
        return matrices
    }
}
