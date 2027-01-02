// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.StrokeContact
import com.reverie.paint.model.StrokeFilters
import com.reverie.paint.model.StrokeFinishPath
import com.reverie.paint.model.StrokeLift

internal fun PaintViewModel.queueContact(sample: StrokeContact, terminal: Boolean) {
    queueStrokeMove(
        sample.x, sample.y, sample.pressure, sample.time, sample.tiltX, sample.tiltY, sample.rotation, terminal,
    )
}

/** 在 UI 线程生成一次，主笔和镜像同步消费。没有硬件 UP 时只收回最后一个有效接触点。 */
internal fun PaintViewModel.prepareStrokeFinish(lift: StrokeLift?): StrokeFinishPath {
    val path = strokeFinish
    val pixel = activeSmoothingType == BrushSmoothing.PIXEL
    val finish = activeSmoothingType != BrushSmoothing.STABILIZER || activeSmoothing.options.finishCurve
    if (finish && lift != null) {
        val x = if (pixel) StrokeFilters.center(lift.x) else lift.x
        val y = if (pixel) StrokeFilters.center(lift.y) else lift.y
        val p = if (lift.hasPressure && !speedSimulatedPressureActiveForStroke) {
            smoothMappedPressure(lift.pressure.coerceAtMost(1f).toDouble(), strokeSampleInterval(lift.time))
        } else {
            path.last.pressure
        }
        path.record(x, y, p, lift.tiltX, lift.tiltY, lift.rotation, lift.time)
    }
    path.finish(shouldFinishStroke, pixel, strokeTaperLength, finish, strokeTaper)
    return path
}
