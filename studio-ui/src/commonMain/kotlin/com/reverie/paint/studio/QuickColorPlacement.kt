// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.FloatingCollapseAnchorMode
import com.reverie.paint.model.FloatingEdgeAnchor
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.captureEdgeAnchor
import com.reverie.paint.model.clampPlacedWindowOrigin
import com.reverie.paint.model.resolveCollapseTransitionOrigin
import com.reverie.paint.model.resolveEdgeAnchor
import com.reverie.paint.model.workspace.PaletteAnchor
import kotlin.math.roundToInt

/** Host-local pixels. The measured panel includes its external grip. */
@Stable
class QuickColorPlacement {
    var collapsed by mutableStateOf(false)

    private data class Placement(
        val edge: FloatingEdgeAnchor,
        val collapsed: Boolean,
        val size: IntSize = IntSize.Zero,
        val host: IntSize = IntSize.Zero,
        val density: Float = 1f,
    )

    private var wide by mutableStateOf<Placement?>(null)
    private var tall by mutableStateOf<Placement?>(null)
    private val origin = WindowOrigin()

    /** A resize can borrow the other orientation, but only an explicit move or collapse owns a slot. */
    private fun placement(host: IntSize) = if (host.width >= host.height) wide ?: tall else tall ?: wide

    fun restore(collapsed: Boolean, landscape: FloatingEdgeAnchor?, portrait: FloatingEdgeAnchor?) {
        this.collapsed = collapsed
        wide = landscape?.let { Placement(it, collapsed) }
        tall = portrait?.let { Placement(it, collapsed) }
    }

    fun anchor(landscape: Boolean): FloatingEdgeAnchor? {
        val old = (if (landscape) wide else tall) ?: return null
        // A close can arrive before the collapse animation reaches its final size.
        if (!old.host.measured || old.collapsed == collapsed) return old.edge
        val size = targetSize(old.host, old.density)
        resolve(old.host, size, old.density, null)
        return edge(old.host, size)
    }

    internal fun targetSize(host: IntSize, density: Float): IntSize {
        val target = defaultSize(collapsed, density)
        return IntSize(minOf(target.width, host.width), minOf(target.height, host.height))
    }

    internal fun toggle(host: IntSize, size: IntSize, density: Float, pointer: PaletteAnchor?) {
        val old = if (host.width >= host.height) wide else tall
        if (host.measured && size.measured && old?.host?.measured != true) {
            // The first grip click also fixes the position of an initially centered or borrowed window.
            resolve(host, size, density, pointer)
            capture(host, size, density)
        }
        collapsed = !collapsed
    }

    internal val hasAnchor get() = wide != null || tall != null

    /** Held Q may read the saved position but must not overwrite it or reopen a panel at startup. */
    internal fun temporary(pointer: PaletteAnchor) = QuickColorPlacement().also {
        if (pointer.xPx == null && pointer.yPx == null) {
            it.restore(collapsed, anchor(true), anchor(false))
        }
    }

    internal fun position(host: IntSize, size: IntSize, density: Float, pointer: PaletteAnchor?): IntOffset {
        if (!host.measured) return IntOffset.Zero
        resolve(host, if (size.measured) size else defaultSize(collapsed, density), density, pointer)
        return IntOffset(origin.x.roundToInt(), origin.y.roundToInt())
    }

    internal fun move(delta: Offset, host: IntSize, size: IntSize, density: Float, pointer: PaletteAnchor?) {
        if (!host.measured || !size.measured || delta == Offset.Zero || !delta.isFinite) return
        // Keep subpixel motion until layout. All desktop controls must stay reachable during a drag.
        resolve(host, size, density, pointer)
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        clampPlacedWindowOrigin(
            origin.x + delta.x, origin.y + delta.y, host.width.toFloat(), host.height.toFloat(),
            0f, 0f, w, h, maxOf(w, h), origin,
        )
        capture(host, size, density)
    }

    /** Commit the new grip after expansion has pushed a ball away from an edge. */
    internal fun settle(host: IntSize, size: IntSize, density: Float, pointer: PaletteAnchor?) {
        if (!host.measured || !size.measured) return
        val old = (if (host.width >= host.height) wide else tall) ?: return
        if (old.collapsed == collapsed && (old.host != host || old.density != density)) {
            // Retain the saved margin even if it was clamped in a small or high-DPI window.
            store(old.copy(size = size, host = host, density = density))
            return
        }
        if (old.collapsed == collapsed && old.size == size) return
        resolve(host, size, density, pointer)
        capture(host, size, density)
    }

    private fun edge(host: IntSize, size: IntSize) = captureEdgeAnchor(
        origin.x, origin.y, size.width.toFloat(), size.height.toFloat(),
        host.width.toFloat(), host.height.toFloat(),
    )

    private fun capture(host: IntSize, size: IntSize, density: Float) {
        store(Placement(edge(host, size) ?: return, collapsed, size, host, density))
    }

    private fun store(next: Placement) {
        if (next.host.width >= next.host.height) wide = next else tall = next
    }

    private fun resolve(host: IntSize, size: IntSize, density: Float, pointer: PaletteAnchor?) {
        val old = placement(host)
        // Every frame of a transition, including a reversal, uses the same starting rectangle.
        val from = if (old != null && old.host == host && old.density == density) {
            old.size
        } else {
            defaultSize(old?.collapsed == true, density)
        }
        val width = host.width.toFloat()
        val height = host.height.toFloat()
        val w = minOf(from.width, host.width).toFloat()
        val h = minOf(from.height, host.height).toFloat()
        if (old == null) {
            // Android's pointer offsets are physical pixels, even on a high-density display.
            val x = pointer?.xPx?.takeIf { it.isFinite() }?.minus(110f) ?: ((width - w) / 2f)
            val y = pointer?.yPx?.takeIf { it.isFinite() }?.minus(120f) ?: ((height - h) / 2f)
            origin.x = x.coerceIn(0f, width - w)
            origin.y = y.coerceIn(0f, height - h)
        } else {
            resolveEdgeAnchor(old.edge, w, h, width, height, 0f, 0f, w, h, maxOf(w, h), origin)
        }
        if (size != from) {
            resolveCollapseTransitionOrigin(
                origin.x, origin.y, w, h, size.width.toFloat(), size.height.toFloat(),
                width, height, 0f, FloatingCollapseAnchorMode.TOP_CENTER, origin,
            )
        }
    }

    private fun defaultSize(ball: Boolean, density: Float): IntSize {
        val scale = density.takeIf { it.isFinite() && it > 0f } ?: 1f
        val width = ((if (ball) 46 else 212) * scale).roundToInt()
        // The panel and its external grip round independently at fractional desktop scales.
        return IntSize(width, if (ball) width else (272 * scale).roundToInt() + (15 * scale).roundToInt())
    }

    private val IntSize.measured get() = width > 0 && height > 0
}
