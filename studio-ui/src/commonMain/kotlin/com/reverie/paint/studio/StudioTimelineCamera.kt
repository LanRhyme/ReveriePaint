// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.model.AnimationCameraModel
import com.reverie.paint.model.CameraKey
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal fun RasterTimeline.hasCameraKey(time: Int) = camera.binarySearchBy(time) { it.time } >= 0

/** An interpolated pose is only a starting point. Moving the playhead must never write a new key. */
internal fun RasterTimeline.cameraPose(): CameraKey = cameraAt(current) ?: CameraKey(current)

internal fun RasterTimeline.setCameraKey(key: CameraKey): TimelineEdit.Camera? {
    if (key.time != current) return null
    val keys = AnimationCameraModel.normalize(camera + key)
    if (keys == camera || !AnimationCameraModel.valid(keys)) return null
    return TimelineEdit.Camera(keys)
}

internal fun RasterTimeline.removeCameraKey(time: Int): TimelineEdit.Camera? =
    if (hasCameraKey(time)) TimelineEdit.Camera(camera.filterNot { it.time == time }) else null

/**
 * Camera keys operate on document pixels, independently of workspace zoom, rotation and mirroring.
 * Undo the final pan, scale and rotation before projecting the four output corners onto the canvas.
 */
internal class CameraFraming(width: Int, height: Int, key: CameraKey) {
    private val center = Offset(width / 2f, height / 2f)
    private val pan = Offset(key.tx, key.ty)
    private val angle = -key.rotDeg.toDouble() * PI / 180.0
    private val x = (cos(angle) / key.scale).toFloat()
    private val y = (sin(angle) / key.scale).toFloat()

    fun documentPoint(point: Offset): Offset {
        val delta = point - center + pan
        return center + Offset(x * delta.x - y * delta.y, y * delta.x + x * delta.y)
    }

    val focus = documentPoint(center)
    val corners = listOf(
        documentPoint(Offset.Zero),
        documentPoint(Offset(width.toFloat(), 0f)),
        documentPoint(Offset(width.toFloat(), height.toFloat())),
        documentPoint(Offset(0f, height.toFloat())),
    )
}
