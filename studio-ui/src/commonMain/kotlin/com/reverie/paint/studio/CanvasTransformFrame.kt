// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize

/** Use the same document axes as the painting surface, including its view-only mirrors. */
internal class CanvasTransformFrame(
    viewport: StudioViewport,
    source: CanvasArea,
    value: StudioTransform,
    size: IntSize,
    dp: Float,
    activeHandle: Int = -1,
) : TransformFrame(
    viewport.docWidth, viewport.docHeight, source, value, size, dp, activeHandle, CanvasTransformProjection(viewport),
)

/** Freeze the viewport at pointer down so a later redraw cannot change the coordinate space of a drag. */
internal class CanvasTransformProjection(viewport: StudioViewport) {
    private val transform = viewport.snapshotTransform()
    private val scratch = FloatArray(2)
    val scale get() = transform.currentScale

    fun toScreen(point: Offset): Offset {
        transform.docToScreen(point.x, point.y, scratch)
        return Offset(scratch[0], scratch[1])
    }

    fun toDoc(point: Offset): Offset {
        transform.screenToDoc(point.x, point.y, scratch)
        return Offset(scratch[0], scratch[1])
    }
}
