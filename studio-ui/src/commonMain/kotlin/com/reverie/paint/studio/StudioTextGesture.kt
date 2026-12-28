// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.TextLayerHitPolicy
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.model.TypographySnapGuide
import com.reverie.paint.model.TypographySnapHelper
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

enum class StudioTextHandle { Move, Rotate, Resize }

data class StudioTextUpdate(val config: TypographyConfig, val guides: List<TypographySnapGuide> = emptyList())

/** Also used for a pending tap on empty canvas, before a layout exists. */
fun textTapSlop(density: Float, scale: Float): Float = 8f * density / maxOf(.01f, scale)

private fun Offset.validPoint() = isSpecified && x.isFinite() && y.isFinite()

/**
 * Measured text frame in document pixels. The layout origin stays unrotated in TypographyConfig.
 * All points exposed for painting and picking already include the rotation around the layout center.
 */
class StudioTextBox(
    val config: TypographyConfig,
    val size: IntSize,
    density: Float,
    scale: Float,
) {
    private val halfWidth = size.width * .5f
    private val halfHeight = size.height * .5f
    private val radians = if (abs(config.rotationDeg) > .01f) config.rotationDeg * (PI / 180.0) else 0.0
    private val cosine = cos(radians).toFloat()
    private val sine = sin(radians).toFloat()
    private val hitRadius = 28f * density / maxOf(.01f, scale)
    private val textMargin = TextLayerHitPolicy.textHitMarginDocPx(density, scale)
    private val moveMargin = TextLayerHitPolicy.activeTextBoxMoveMarginDocPx(density, scale)

    val tapSlop = textTapSlop(density, scale)
    val center = Offset(config.posX + halfWidth, config.posY + halfHeight)
    val topLeft = corner(-halfWidth, -halfHeight)
    val topRight = corner(halfWidth, -halfHeight)
    val bottomRight = corner(halfWidth, halfHeight)
    val bottomLeft = corner(-halfWidth, halfHeight)
    val topCenter = corner(0f, -halfHeight)
    val rotateHandle = corner(0f, -halfHeight - 24f * density / maxOf(.01f, scale))
    val resizeHandle = bottomRight

    internal val valid = size.width > 0 && size.height > 0 && density > 0f && scale.isFinite() &&
        hitRadius.isFinite() && center.validPoint() && config.rotationDeg.isFinite() &&
        config.fontSize in 8f..1024f && config.boxWidth in 24f..8192f && config.boxHeight in 0f..8192f

    private fun corner(dx: Float, dy: Float) =
        Offset(center.x + dx * cosine - dy * sine, center.y + dx * sine + dy * cosine)

    internal fun localDelta(delta: Offset) =
        Offset(delta.x * cosine + delta.y * sine, delta.y * cosine - delta.x * sine)

    private fun contains(point: Offset, margin: Float): Boolean {
        val local = localDelta(point - center)
        return abs(local.x) <= halfWidth + margin && abs(local.y) <= halfHeight + margin
    }

    /** An unselected item has a tighter hit margin and no handles. */
    fun hitText(point: Offset): Boolean =
        valid && point.validPoint() && config.text.isNotBlank() && contains(point, textMargin)

    /** An active draft may still be showing its placeholder. Match Android's handle precedence. */
    fun hitHandle(point: Offset): StudioTextHandle? = when {
        !valid || !point.validPoint() -> null
        (point - rotateHandle).getDistanceSquared() < hitRadius * hitRadius -> StudioTextHandle.Rotate
        (point - resizeHandle).getDistanceSquared() < hitRadius * hitRadius -> StudioTextHandle.Resize
        contains(point, moveMargin) -> StudioTextHandle.Move
        else -> null
    }
}

/** Hold the measured frame from pointer down. Reflow during a resize never moves the drag's reference point. */
class StudioTextDrag(
    private val box: StudioTextBox,
    private val handle: StudioTextHandle,
    private val down: Offset,
    private val canvas: IntSize,
) {
    var dragged = false
        private set

    /** Null leaves the current preview untouched, including while still within tap slop. */
    fun move(point: Offset): StudioTextUpdate? {
        if (!box.valid || !down.validPoint() || !point.validPoint() || canvas.width <= 0 || canvas.height <= 0) {
            return null
        }
        val delta = point - down
        if (!delta.validPoint() || !dragged && delta.getDistance() <= box.tapSlop) return null
        dragged = true
        return when (handle) {
            StudioTextHandle.Move -> translate(delta)
            StudioTextHandle.Rotate -> {
                val arm = point - box.center
                val angle = (atan2(arm.y, arm.x) * (180.0 / PI)).toFloat() + 90f
                StudioTextUpdate(box.config.copy(rotationDeg = angle))
            }
            StudioTextHandle.Resize -> resize(box.localDelta(delta))
        }
    }

    private fun translate(delta: Offset): StudioTextUpdate {
        val config = box.config
        val left = config.posX + delta.x
        val top = config.posY + delta.y
        // As on Android, snap the measured layout before rotation to the center or the 5% safe margins.
        val snap = if (config.snapEnabled) {
            TypographySnapHelper.calculateSnap(
                boxLeft = left,
                boxTop = top,
                boxWidth = box.size.width.toFloat(),
                boxHeight = box.size.height.toFloat(),
                canvasWidth = canvas.width,
                canvasHeight = canvas.height,
                threshold = 2f * box.tapSlop,
                safeMargin = minOf(canvas.width, canvas.height) * .05f,
            )
        } else null
        // Match document-core LayerText bounds, allowing the object to extend beyond the canvas.
        val x = (snap?.snappedLeft ?: left).coerceIn(-8192f, 16384f)
        val y = (snap?.snappedTop ?: top).coerceIn(-8192f, 16384f)
        val guides = if (snap == null) emptyList() else snap.guides.filter {
            if (it.isVertical) x == snap.snappedLeft else y == snap.snappedTop
        }
        return StudioTextUpdate(config.copy(posX = x, posY = y), guides)
    }

    private fun resize(delta: Offset): StudioTextUpdate {
        val config = box.config
        val next = if (config.isVertical) {
            val height = config.boxHeight.takeIf { it > 0f } ?: box.size.height.toFloat()
            config.copy(boxHeight = (height + delta.y).coerceIn(maxOf(24f, config.fontSize * 1.2f), 8192f))
        } else {
            config.copy(boxWidth = (config.boxWidth + delta.x).coerceIn(maxOf(24f, config.fontSize * 1.1f), 8192f))
        }
        return StudioTextUpdate(next)
    }
}
