// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.unit.IntOffset
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.DisplayTile
import com.reverie.paint.studio.FrameDisplay
import com.reverie.paint.studio.FrameProjection
import com.reverie.paint.studio.LayerEdit
import com.reverie.paint.studio.StudioDocument
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

/** Engine-thread display cache. Skia copies transfer bytes on install and retains each published bitmap. */
internal class DesktopTiles(initial: FrameDisplay) {
    @Volatile var meter: DesktopTileMeter? = null
    var settings = initial
        private set
    private var projection: DesktopFrameProjection? = null
    private val rectangles = IntArray(32)
    private var transfer: ByteArray? = null
    private var frame: List<DisplayTile> = emptyList()
    private var width = 0
    private var height = 0
    private var retry = false

    // Keep the current frame and projection for incremental painting, sampling and onion skins.
    fun releaseTransfer() {
        transfer = null
    }

    fun clear() {
        projection = null
        frame = emptyList()
        width = 0
        height = 0
        retry = false
    }

    fun pick(x: Int, y: Int) = projection?.pick(x, y) ?: Core.pick(x, y)

    fun update(
        document: StudioDocument, view: FrameDisplay, full: Boolean = false, timeline: FrameProjection? = null,
    ): List<DisplayTile>? {
        // Solo views take priority. A normal composite may include timeline onion skins.
        val next = (view.projection(document) ?: timeline)?.let(::DesktopFrameProjection)
        val tiles = render(document.width, document.height, full || (projection != null && next == null), next)
        settings = view
        projection = next
        return tiles
    }

    fun preview() = render(width, height, false, projection)

    // Keep the regular cache alive. Cancelling a drag must reveal it without a round trip to the worker.
    fun previewOpacity(change: LayerEdit.Opacity) =
        checkNotNull(render(width, height, true, projection, change))

    fun previewStroke(revision: Long, change: LayerEdit.Stroke): List<DisplayTile>? {
        // A full-stack effect must not replace an isolated, raw, mask or onion-skin view while dragging.
        if (projection != null) return null
        return previewFilter { Core.beginStrokeStyleTiles(revision, change.layerId, change.style) }
    }

    fun previewFilter(begin: () -> Boolean): List<DisplayTile> =
        checkNotNull(render(width, height, true, null, filter = begin))

    private fun render(
        w: Int, h: Int, full: Boolean, view: DesktopFrameProjection?, opacity: LayerEdit.Opacity? = null,
        filter: (() -> Boolean)? = null,
    ): List<DisplayTile>? {
        val active = meter
        val startNs = if (active != null) System.nanoTime() else 0L
        val rebuild = full || retry || w != width || h != height
        retry = true
        val count = when {
            filter != null -> {
                check(filter())
                1 // A full projection always replaces every tile. No dirty rectangles are needed.
            }
            opacity == null -> view?.begin(rectangles, rebuild) ?: Core.beginRenderTiles(rectangles, rebuild)
            view != null -> view.previewOpacity(rectangles, opacity)
            else -> Core.beginOpacityTiles(rectangles, opacity.index, opacity.value, -1, -1, 0, intArrayOf())
        }
        check(count >= 0)
        if (count == 0) {
            retry = false
            return null
        }
        val columns = (w + SIDE - 1) / SIDE
        val rows = (h + SIDE - 1) / SIDE
        val buffer = transfer ?: ByteArray((SIDE + 2) * (SIDE + 2) * 4).also { transfer = it }
        val next = List(columns * rows) { index ->
            val x = (index % columns) * SIDE
            val y = (index / columns) * SIDE
            val right = minOf(x + SIDE, w)
            val bottom = minOf(y + SIDE, h)
            val left = maxOf(0, x - 1)
            val top = maxOf(0, y - 1)
            val end = minOf(right + 1, w)
            val base = minOf(bottom + 1, h)
            if (!rebuild && !dirty(count, left, top, end, base)) frame[index] else {
                val info = ImageInfo(end - left, base - top, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
                check(Core.renderTile(buffer, left, top, info.width, info.height))
                val bitmap = Bitmap()
                check(bitmap.installPixels(info, buffer, info.width * 4))
                bitmap.setImmutable()
                DisplayTile(
                    bitmap.asComposeImageBitmap(), IntOffset(left, top),
                    Rect(x.toFloat(), y.toFloat(), right.toFloat(), bottom.toFloat()),
                )
            }
        }
        if (opacity == null && filter == null) {
            width = w
            height = h
            frame = next
            retry = false
        }
        active?.record(System.nanoTime() - startNs)
        return next
    }

    private fun dirty(count: Int, left: Int, top: Int, right: Int, bottom: Int): Boolean {
        var i = 0
        while (i < count * 4) {
            val x = rectangles[i]
            val y = rectangles[i + 1]
            if (x < right && y < bottom && x + rectangles[i + 2] > left && y + rectangles[i + 3] > top) return true
            i += 4
        }
        return false
    }

    private companion object {
        const val SIDE = 512
    }
}
