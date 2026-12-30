// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.ink.InkCodec
import com.reverie.paint.document.ink.InkDrawing
import com.reverie.paint.document.ink.InkRegion
import com.reverie.paint.document.ink.InkTransforms

/** Operate only on the focused vector host. Callers have already checked the published selection identity. */
internal object DesktopInkEdits {
    enum class Result { Applied, Empty, Rejected }

    /** A null name clears the selected ink without creating another layer. */
    fun selection(layerId: Long, name: String?, cut: Boolean): Result {
        if (!cut && name == null) return Result.Rejected
        val doc = Core.info()
        if (!doc.matches(layerId)) return Result.Rejected
        val box = doc.selection ?: return Result.Rejected
        val revision = Core.selectionRevision()
        val coverage = Core.vectorSelection() ?: return Result.Rejected
        val renderer = DesktopInkRenderer(doc.width, doc.height)
        try {
            val before = doc.drawing()
            val split = InkRegion.split(
                before, box.x, box.y, box.width, box.height, coverage, renderer::rasterizeFull,
            ) ?: return Result.Empty
            val rest = if (cut) doc.projection().also { renderer.update(before, split.outside, it) } else null
            if (revision != Core.selectionRevision()) return Result.Rejected
            if (name == null) {
                return result(Core.replaceVectorDrawing(doc.revision, layerId, checkNotNull(rest), split.outside))
            }
            val selected = renderer.render(split.inside)
            val pixels = if (rest == null) arrayOf(selected) else arrayOf(selected, rest)
            val transfer = DesktopInkLayers(pixels.size)
            transfer.accept(0, InkCodec.encode(split.inside), retain = true)
            if (cut) transfer.accept(1, InkCodec.encode(split.outside), retain = true)
            return result(Core.pasteVectorSelection(
                doc.revision, revision, layerId, name, pixels, transfer,
            ))
        } catch (_: IllegalArgumentException) {
            return Result.Rejected
        }
    }

    fun clear(layerId: Long): Result {
        val doc = Core.info()
        if (!doc.matches(layerId)) return Result.Rejected
        if (doc.selection != null) return selection(layerId, null, cut = true)
        if (doc.drawing().strokes.isEmpty() && doc.projection().all { it == 0 }) return Result.Empty
        return result(Core.replaceVectorDrawing(doc.revision, layerId, IntArray(doc.width * doc.height), InkDrawing()))
    }

    /** Android mirrors a layer around its own nontransparent bounds. Mirror the existing projection
     * directly, avoiding a second antialiasing pass on lines imported from another renderer. */
    fun flip(layerId: Long, horizontal: Boolean): Result {
        val doc = Core.info()
        if (!doc.matches(layerId) || doc.selection != null) return Result.Rejected
        val pixels = doc.projection()
        var left = doc.width
        var top = doc.height
        var right = 0
        var bottom = 0
        for (y in 0 until doc.height) for (x in 0 until doc.width) {
            if (pixels[y * doc.width + x] ushr 24 == 0) continue
            left = minOf(left, x)
            right = maxOf(right, x + 1)
            top = minOf(top, y)
            bottom = y + 1
        }
        if (right == 0) return Result.Empty
        val mapped = try {
            InkTransforms.flipInBounds(doc.drawing(), left, top, right - left, bottom - top, horizontal)
        } catch (_: IllegalArgumentException) {
            return Result.Rejected
        }
        val endX = if (horizontal) left + (right - left) / 2 else right
        val endY = if (!horizontal) top + (bottom - top) / 2 else bottom
        for (y in top until endY) for (x in left until endX) {
            val src = y * doc.width + x
            val dst = if (horizontal) y * doc.width + left + right - 1 - x
                else (top + bottom - 1 - y) * doc.width + x
            val pixel = pixels[src]
            pixels[src] = pixels[dst]
            pixels[dst] = pixel
        }
        val x = if (horizontal) left + right - doc.width else 0
        val y = if (horizontal) 0 else top + bottom - doc.height
        return try {
            DesktopInkRenderer(doc.width, doc.height).renderExposed(mapped, pixels, x, y, doc.width, doc.height)
            result(Core.replaceVectorDrawing(doc.revision, layerId, pixels, mapped))
        } catch (_: IllegalArgumentException) {
            Result.Rejected
        }
    }

    private fun DocumentInfo.projection() = IntArray(width * height).also { check(Core.readLayer(active, it)) }
    private fun DocumentInfo.drawing() = InkCodec.decode(checkNotNull(Core.readVectorInk(active)))
    private fun DocumentInfo.matches(layerId: Long) = layers.getOrNull(active)?.let {
        it.id == layerId && it.node.vector && !it.node.maskSelected && it.visible && !it.locked
    } == true

    private fun result(applied: Boolean) = if (applied) Result.Applied else Result.Rejected
}
