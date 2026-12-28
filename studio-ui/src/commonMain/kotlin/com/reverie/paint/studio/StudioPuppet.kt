// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import com.reverie.paint.model.PuppetPin
import com.reverie.paint.model.PuppetWarpGeometry
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/** Both rest and deformed positions are absolute document pixels. Mesh visibility is a view option. */
data class StudioPuppet(
    val pins: List<PuppetPin> = emptyList(),
    val density: Int = PuppetWarpGeometry.DENSITY_NORMAL,
) {
    val valid: Boolean get() = pins.size <= MAX_PINS &&
        density in PuppetWarpGeometry.DENSITY_SPARSE..PuppetWarpGeometry.DENSITY_DENSE &&
        pins.all {
            abs(it.restX) <= 1048576f && abs(it.restY) <= 1048576f &&
                abs(it.curX) <= 1048576f && abs(it.curY) <= 1048576f &&
                abs(it.rotationRad) <= PI.toFloat() && it.depth in -10..10
        }

    internal fun replace(index: Int, pin: PuppetPin) =
        if (pin == pins[index]) this else copy(pins = pins.toMutableList().apply { this[index] = pin })

    internal fun nudge(selected: Int, shift: Offset) = copy(
        pins = pins.mapIndexed { i, p ->
            if (selected in pins.indices && selected != i) p
            else p.copy(curX = p.curX + shift.x, curY = p.curY + shift.y)
        },
    )

    companion object {
        const val MAX_PINS = 256
    }
}

internal val StudioPuppetPreview.hasMesh: Boolean
    get() = mesh.numVerts > 0 && mesh.numTris > 0 && mesh.numVerts <= deformed.size / 2 &&
        mesh.numVerts <= mesh.restVerts.size / 2 && mesh.numTris <= mesh.triIndices.size / 3

/** Capture the pointer offset and rotation at press. A later asynchronous solve cannot move the grab point. */
internal class PuppetGesture private constructor(
    val initial: StudioPuppet,
    val index: Int,
    private val start: Offset,
    private val rotate: Boolean = false,
) {
    private val pin = initial.pins[index]

    private fun angle(at: Offset) = atan2(at.y - pin.curY, at.x - pin.curX)

    fun drag(at: Offset): StudioPuppet {
        if (at == start || !at.isFinite) return initial
        val next = if (rotate) {
            val delta = angle(at) - angle(start)
            pin.copy(rotationRad = PuppetWarpGeometry.normalizeAngleRad(pin.rotationRad + delta), rotationLocked = true)
        } else {
            val delta = at - start
            pin.copy(curX = pin.curX + delta.x, curY = pin.curY + delta.y)
        }
        return initial.replace(index, next).takeIf { it.valid } ?: initial
    }

    companion object {
        fun begin(
            plan: StudioPuppet,
            selected: Int,
            preview: StudioPuppetPreview?,
            start: Offset,
            docPerDp: Float,
        ): PuppetGesture? {
            if (!start.isFinite || !docPerDp.isFinite() || docPerDp <= 0f) return null
            val radius = PuppetWarpGeometry.PIN_HIT_RADIUS_DP * docPerDp
            val hit = PuppetWarpGeometry.hitTestPin(plan.pins, start.x, start.y, radius)
            if (hit >= 0) return PuppetGesture(plan, hit, start)
            val pin = plan.pins.getOrNull(selected)
            if (pin != null && PuppetWarpGeometry.hitTestRotationRing(
                    pin, start.x, start.y, PuppetWarpGeometry.ROT_RING_RADIUS_DP * docPerDp,
                    PuppetWarpGeometry.ROT_RING_TOLERANCE_DP * docPerDp,
                )
            ) return PuppetGesture(plan, selected, start, rotate = true)

            // Only a new attachment needs the latest topology and depth order. Existing pins stay interactive.
            if (plan.pins.size >= StudioPuppet.MAX_PINS || preview == null ||
                preview.plan != plan || !preview.hasMesh
            ) return null
            val rest = PuppetWarpGeometry.deformedToRestPoint(
                preview.mesh, preview.deformed, preview.order, start.x, start.y, marginDoc = radius,
            ) ?: return null
            val newPin = PuppetPin(rest.first, rest.second, start.x, start.y)
            val next = plan.copy(pins = plan.pins + newPin)
            return if (next.valid) PuppetGesture(next, next.pins.lastIndex, start) else null
        }
    }
}
