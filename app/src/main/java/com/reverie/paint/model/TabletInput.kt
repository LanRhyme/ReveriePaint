/* SPDX-License-Identifier: GPL-3.0-or-later */

package com.reverie.paint.model

/** One Android input node. A USB tablet may expose both a digitizer and a compatibility mouse. */
internal data class TabletInputNode(
    val id: Int,
    val vendor: Int,
    val product: Int,
    val pen: Boolean,
    val mouse: Boolean,
    val absolute: Boolean,
) {
    fun matches(vid: Int, pid: Int) = vid > 0 && pid > 0 && vendor == vid && product == pid
}

internal enum class TabletInputRoute { PASS, MAP, CONSUME }

internal class TabletInputs(
    nodes: List<TabletInputNode>,
    usbVendor: Int,
    usbProduct: Int,
) {
    private val usbNodes = nodes.filter { it.matches(usbVendor, usbProduct) }
    // Do not combine a built-in pen's motion ranges with an unrelated USB tablet.
    private val candidates = if (usbVendor > 0) usbNodes else nodes
    val primary = candidates.firstOrNull { it.pen && it.absolute }
        ?: candidates.firstOrNull { it.mouse && it.absolute }
    private val mouseAliases = candidates.filter {
        primary != null && primary.pen && it.mouse && !it.pen && it.matches(primary.vendor, primary.product)
    }

    fun route(deviceId: Int, enabled: Boolean, streaming: Boolean): TabletInputRoute {
        if (!enabled || deviceId <= 0) return TabletInputRoute.PASS
        if (streaming) {
            for (i in usbNodes.indices) if (usbNodes[i].id == deviceId) return TabletInputRoute.CONSUME
            return TabletInputRoute.PASS
        }
        if (primary?.id == deviceId) return TabletInputRoute.MAP
        for (i in mouseAliases.indices) if (mouseAliases[i].id == deviceId) return TabletInputRoute.CONSUME
        return TabletInputRoute.PASS
    }
}

/**
 * Maps window-local Android coordinates, including batched history, with one affine transform.
 * Android's X/Y ranges can cover just a portion of the display. Larger ranges may use HID units
 * or describe the whole display in multi-window mode. Never change scales halfway through a stroke.
 */
internal class TabletMotionTransform {
    private var originX = 0f
    private var originY = 0f
    private var spanX = 0f
    private var spanY = 0f
    private var left = 0f
    private var top = 0f
    private var width = 0f
    private var height = 0f
    private var tabletAspect = 0f
    private var rotation = TabletRotationMode.DEG_0
    private var aspect = TabletAspectMode.STRETCH_FILL
    private var radians = 0f

    private fun usableRange(min: Float, max: Float, size: Float): Boolean =
        min >= 0f && max <= size + 1f && max - min > 1f && max - min < size - 1f

    fun configure(
        minX: Float, maxX: Float, minY: Float, maxY: Float,
        windowWidth: Float, windowHeight: Float,
        left: Float, top: Float, width: Float, height: Float,
        tabletAspect: Float, rotation: TabletRotationMode, aspect: TabletAspectMode,
    ): Boolean {
        if (windowWidth <= 0f || windowHeight <= 0f || width <= 0f || height <= 0f) return false
        val useX = usableRange(minX, maxX, windowWidth)
        val useY = usableRange(minY, maxY, windowHeight)
        val degrees = GraphicsTabletMapper.resolveRotationDegrees(rotation, tabletAspect, width, height)
        if (!useX && !useY && degrees == 0 && aspect == TabletAspectMode.STRETCH_FILL &&
            left == 0f && top == 0f && width == windowWidth && height == windowHeight
        ) return false

        originX = if (useX) minX else 0f
        originY = if (useY) minY else 0f
        spanX = if (useX) maxX - minX else windowWidth
        spanY = if (useY) maxY - minY else windowHeight
        this.left = left
        this.top = top
        this.width = width
        this.height = height
        this.tabletAspect = tabletAspect
        this.rotation = rotation
        this.aspect = aspect
        radians = Math.toRadians(degrees.toDouble()).toFloat()
        return true
    }

    fun map(x: Float, y: Float, out: FloatArray) {
        GraphicsTabletMapper.mapNormalized(
            (x - originX) / spanX, (y - originY) / spanY, 0f, 0f, tabletAspect,
            left, top, width, height, rotation, aspect, out,
        )
    }

    fun rotateOrientation(angle: Float): Float {
        if (!angle.isFinite()) return 0f
        val rotated = angle + radians
        return if (rotated > Math.PI.toFloat()) rotated - (Math.PI * 2).toFloat() else rotated
    }
}
