// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.DesktopInkRenderer
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.core.SelectionRect
import com.reverie.paint.document.ink.InkCodec
import com.reverie.paint.document.ink.InkEdit
import com.reverie.paint.document.ink.InkEditor
import com.reverie.paint.document.ink.InkPatch
import com.reverie.paint.document.ink.InkPoint
import com.reverie.paint.document.ink.InkRegion
import com.reverie.paint.document.ink.InkStroke
import com.reverie.paint.document.ink.cropInkPatch
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.SelectionShape
import com.reverie.paint.studio.StudioVectorInkMode

/** Owned by the stroke worker. Record exactly the samples consumed after pressure, smoothing and guides. */
internal class DesktopVectorStroke(
    private val layerId: Long,
    private val color: Int,
    private val diameter: Float,
    private val radius: Float,
    mode: StudioVectorInkMode,
    erase: Boolean,
) {
    private val action = if (erase) InkEdit.Erase else when (mode) {
        StudioVectorInkMode.Draw -> null
        StudioVectorInkMode.Trim -> InkEdit.Trim
        StudioVectorInkMode.Join -> InkEdit.Join
        StudioVectorInkMode.Widen -> InkEdit.Widen
        StudioVectorInkMode.Narrow -> InkEdit.Narrow
    }
    val drawing get() = action == null
    val joining get() = action == InkEdit.Join
    private val erasing get() = action == InkEdit.Erase
    private var buffer = FloatArray(STRIDE * Core.MAX_BATCH)
    private var size = 0
    private var selection: SelectionRect? = null

    private companion object {
        const val STRIDE = 7
    }

    private fun append(x: Float, y: Float, p: Float, ms: Int, tilt: PenTilt) {
        if (size > 0 && x == buffer[size - STRIDE] && y == buffer[size - STRIDE + 1]) return
        // A connector only needs its endpoints, independently of how long the pointer was held.
        if (joining && size >= 2 * STRIDE) size = STRIDE
        require(size < InkEditor.MAX_SAMPLES * STRIDE)
        if (size == buffer.size) buffer = buffer.copyOf(size * 2)
        buffer[size++] = x
        buffer[size++] = y
        buffer[size++] = p.coerceIn(0f, 1f)
        buffer[size++] = ms.toFloat()
        buffer[size++] = tilt.x
        buffer[size++] = tilt.y
        buffer[size++] = tilt.rotation
    }

    fun start(x: Float, y: Float, p: Float, tilt: PenTilt = PenTilt.Upright): Boolean {
        val doc = Core.info()
        val target = doc.layers.getOrNull(doc.active) ?: return false
        if (target.id != layerId || !target.node.vector || target.node.maskSelected) return false
        if (!drawing && !erasing && doc.selection != null) return false
        selection = doc.selection
        append(x, y, p, 0, tilt)
        // The ordinary eraser is a transient preview only. Commit edits paths and patches together.
        return !erasing || Core.setBrushFlow(1f) && Core.beginStroke(x, y, 1f, -1, diameter, Core.ERASER)
    }

    fun move(points: FloatArray, count: Int, times: IntArray?, tilts: FloatArray? = null): Boolean {
        for (i in 0 until count) {
            val j = 3 * i
            val tilt = StrokeTilts.read(tilts, i)
            append(points[j], points[j + 1], points[j + 2], times?.get(i) ?: 0, tilt)
            if (erasing) points[j + 2] = 1f
        }
        return !drawing && !erasing || Core.moveStroke(points, count, times, tilts)
    }

    fun finish(): Boolean {
        val path = List(size / STRIDE) { index ->
            val offset = STRIDE * index
            val pressure = buffer[offset + 2]
            val width = if (drawing) (diameter * pressure.coerceAtLeast(.05f)).coerceIn(.1f, 2048f) else 1f
            InkPoint(
                buffer[offset], buffer[offset + 1], width, pressure,
                buffer[offset + 4], buffer[offset + 5], rotation = buffer[offset + 6], elapsedMs = buffer[offset + 3],
            )
        }
        if (action == null) {
            try {
                val patches = capturePatches()
                if (patches.isEmpty()) return true
                val line = InkStroke(color, path, patches)
                val box = selection
                if (box == null) {
                    check(Core.endVectorStroke(layerId, line))
                } else {
                    val parts = InkRegion.clipCaptured(line, box.x, box.y, box.width, box.height, box.mask())
                    check(Core.endVectorStroke(layerId, parts))
                }
                return true
            } finally {
                // The native commit closes an accepted stroke. A clipped or rejected dab still needs cancel.
                Core.cancelStroke()
            }
        }
        if (erasing) Core.cancelStroke()
        val doc = Core.info()
        val target = doc.layers[doc.active]
        check(target.id == layerId && target.node.vector && !target.node.maskSelected)
        val before = InkCodec.decode(checkNotNull(Core.readVectorInk(doc.active)))
        val renderer = DesktopInkRenderer(doc.width, doc.height)
        val coverage = doc.selection?.let { selectionCoverage(it) }
        val after = InkEditor.edit(before, action, path, radius, renderer::rasterizeFull, coverage) ?: return false
        val projection = IntArray(doc.width * doc.height)
        check(Core.readLayer(doc.active, projection))
        renderer.update(before, after, projection)
        check(Core.replaceVectorDrawing(doc.revision, layerId, projection, after))
        return true
    }

    // Only a native selection without a shape is a solid rectangle. Soft masks have a compound outline.
    private fun SelectionRect.mask(): ByteArray? {
        if (shape == SelectionShape.Rectangle) return null
        return checkNotNull(Core.vectorSelection()).also { check(it.size == width * height) }
    }

    private fun selectionCoverage(box: SelectionRect): (Int, Int) -> Int {
        val alpha = box.mask()
        return { x, y ->
            if (x < box.x || x >= box.x + box.width || y < box.y || y >= box.y + box.height) 0
            else if (alpha == null) 255
            else alpha[(y - box.y) * box.width + x - box.x].toInt() and 255
        }
    }

    /** Discard transparent margins so thin pencil lines do not spend a whole tile of the patch quota. */
    private fun capturePatches(): List<InkPatch> {
        val bounds = checkNotNull(Core.vectorStrokeBounds())
        val right = bounds[0] + bounds[2]
        val bottom = bounds[1] + bounds[3]
        val side = InkCodec.TILE_SIDE
        val tile = IntArray(side * side)
        val result = ArrayList<InkPatch>()
        for (y in bounds[1] until bottom step side) for (x in bounds[0] until right step side) {
            val w = minOf(side, right - x)
            val h = minOf(side, bottom - y)
            check(Core.readVectorPatch(x, y, w, h, tile))
            cropInkPatch(x, y, w, h, tile)?.let(result::add)
        }
        return result
    }
}
