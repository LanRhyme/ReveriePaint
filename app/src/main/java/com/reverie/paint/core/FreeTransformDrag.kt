// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.TransformMode
import com.reverie.paint.studio.PaintingTransformDrag
import com.reverie.paint.studio.TransformPose
import com.reverie.paint.studio.TransformValue

/** The platform owns modifier capture, snap guides and changes to the active transform session. */
internal class FreeTransformDrag(
    private val state: TransformState,
    outside: Boolean,
    copyOnly: Boolean,
    docWidth: Int,
    docHeight: Int,
    threshold: Float,
    grid: DrawingGuideConfig?,
) {
    private val drag = PaintingTransformDrag(
        state.pose, state.dragStart, state.handle, outside, copyOnly, docWidth, docHeight, threshold, grid,
    )

    fun update(point: Offset = drag.last) {
        if (!state.active || state.handle != drag.handle || !state.hasFrame || state.bounds.isEmpty) return
        if (!point.x.isFinite() || !point.y.isFinite()) return
        val keys = state.modifierKeys
        state.pose = drag.update(
            point, state.mode == TransformMode.STANDARD, state.snapEnabled, keys.ctrl, keys.alt, keys.shift,
        )
        state.operation = drag.operation
        state.centered = drag.centered
        state.clearSnapGuides()
        drag.guide?.let { guide ->
            if (guide.snappedAxisAngleDeg != null) {
                state.snapGuideOrigin = drag.start.bounds.center + drag.start.offset
            }
            state.snapGuideAxisDeg = guide.snappedAxisAngleDeg
            state.snapCenterX = guide.snappedCenterX
            state.snapCenterY = guide.snappedCenterY
        }
    }
}

internal var TransformState.pose: TransformPose
    get() = TransformPose(bounds, scaleX, scaleY, rotation, Offset(tx, ty), shape)
    set(value) {
        scaleX = value.scaleX
        scaleY = value.scaleY
        rotation = value.rotation
        tx = value.offset.x
        ty = value.offset.y
        shape = value.shape
    }

internal fun TransformState.editPose(change: (TransformPose) -> TransformPose) {
    if (!active || !hasFrame || handle != -1) return
    val next = change(pose)
    beginNudgeGesture()
    pose = next
    endNudgeGesture()
}

internal fun TransformState.setValue(field: TransformValue, value: Float) {
    editPose { it.withValue(field, value, mode == TransformMode.STANDARD) }
}
