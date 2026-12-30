// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.document.PanelMetadata
import com.reverie.paint.model.PanelMeta
import com.reverie.paint.model.PanelQuad
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.parsePanelMetas
import com.reverie.paint.model.serializePanelMetas
import kotlin.math.abs
import kotlin.math.min

/**
 * Panel vertices describe pixel edges. A flip maps x to width - x, even for vertices beyond
 * the canvas. Never clip the polygon to the viewport or an expansion could change its shape.
 * A single border width/radius cannot express an anisotropic stretch. Keep the shorter axis
 * for subsequent edits. The actual saved mask and border pixels follow the native resampler.
 */
internal fun DocumentInfo.mapPanelGeometry(
    sx: Double = 1.0, sy: Double = 1.0, dx: Int = 0, dy: Int = 0, swapAxes: Boolean = false,
): Array<String>? {
    if (layers.none { it.node.panelJson != null }) return emptyArray()
    if (!sx.isFinite() || !sy.isFinite() || sx == 0.0 || sy == 0.0) return null
    val ax = abs(sx)
    val ay = abs(sy)
    val scale = min(ax, ay)
    fun distance(value: Float) = (value * scale).toFloat()
    fun point(p: Point2D) = Point2D(
        ((if (swapAxes) p.y else p.x) * sx + dx).toFloat(),
        ((if (swapAxes) p.x else p.y) * sy + dy).toFloat(),
    )
    fun mapQuad(quad: PanelQuad): PanelQuad {
        val points = quad.corners.mapTo(ArrayList(), ::point)
        // Keep the first handle and Android's positive winding after a reflection.
        if ((sx * sy < 0.0) != swapAxes) points.subList(1, points.size).reverse()
        return PanelQuad.of(points)
    }
    fun transform(meta: PanelMeta) = meta.copy(
        quad = mapQuad(meta.quad),
        style = meta.style.copy(
            borderWidth = meta.style.borderWidth?.let(::distance),
            cornerRadius = meta.style.cornerRadius?.let(::distance),
        ),
    )
    fun mapGroup(json: String): String {
        if (!swapAxes && sx == 1.0 && sy == 1.0 && dx == 0 && dy == 0) return json
        if (PanelMetadata.isCrossContent(json)) return json
        val page = PanelMetadata.parseDefaults(json)
            ?: return serializePanelMetas(parsePanelMetas(json).map(::transform))
        if (ax == 1.0 && ay == 1.0 && !swapAxes) return json
        return PanelMetadata.encodeDefaults(
            page.copy(
                borderWidth = distance(page.borderWidth),
                cornerRadius = distance(page.cornerRadius),
                hGap = ((if (swapAxes) page.vGap else page.hGap) * ax).toFloat(),
                vGap = ((if (swapAxes) page.hGap else page.vGap) * ay).toFloat(),
            ),
        )
    }
    return try {
        val groups = Array(layers.size) { layers[it].node.panelJson?.let(::mapGroup).orEmpty() }
        PanelMetadata.validateGroups(groups.filter { it.isNotEmpty() })
        groups
    } catch (_: IllegalArgumentException) {
        // Invalid or unrepresentable geometry must leave both pixels and history untouched.
        null
    }
}
