/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.canvas

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.TwoFingerGesturePolicy
import kotlin.math.abs
import kotlin.math.hypot

/** 先判定本次接触是否已成为导航手势，再允许平移、缩放、旋转及吸附反馈。 */
internal fun CanvasTouchView.shouldTransformCanvas(
    centroid: Offset,
    distance: Float,
    angle: Float,
    fingers: Int,
): Boolean {
    val angleDiff = abs(normalizeAngle(angle - initialAngle))
    // 三指重做继续使用实际指距计算弧长。只有双指旋转使用参考半径下限。
    val moved = TwoFingerGesturePolicy.isMotion(
        centroidMovedPx = hypot(centroid.x - initialCentroid.x, centroid.y - initialCentroid.y),
        spreadMovedPx = abs(distance - initialDistance) * 0.5f,
        rotationArcPx = TwoFingerGesturePolicy.rotationArcPx(angleDiff, initialDistance * 0.5f),
        moveTolerancePx = TwoFingerGesturePolicy.PAN_TOLERANCE_DP * density,
        spreadTolerancePx = 3f * density,
        arcTolerancePx = 3f * density,
    )
    if (moved) {
        isPinchMotion = true
        removeCallbacks(continuousRedoRunnable)
    }
    if (TwoFingerGesturePolicy.isStrictTwoFingerRotation(angleDiff, initialDistance, density, 3f * density, fingers)) {
        isTwoFingerRotation = true
    }
    if (isPinchMotion || isTwoFingerRotation) {
        removeCallbacks(continuousUndoRunnable)
        removeCallbacks(twoFingerLongPressRunnable)
    }
    return !TwoFingerGesturePolicy.deferViewport(maxTouchPointers, isPinchMotion, isTwoFingerRotation, density)
}
