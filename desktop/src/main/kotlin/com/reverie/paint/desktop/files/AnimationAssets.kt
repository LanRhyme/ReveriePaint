// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.DocumentInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.RevpPatternBudget
import com.reverie.paint.document.revpCompatible
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.OutputStream

/** Engine thread only. An ORA fallback would discard all tracks, including motion and storyboard data. */
internal fun checkAnimationAssets() {
    val info = Core.info()
    supported(info.layers.all { it.node.revpCompatible })
    if (info.layers.any { it.node.hasMask }) {
        info.revpMaskDefaults(IntArray(info.width * info.height), animated = true)
    }
    info.checkPatterns { patternBitmap(it, info) }
}

/** Android can store an RGB or indexed tile more compactly than the desktop's straight ARGB PNG.
 * Check the actual edit copy before replacing the active drawing. A preview can still play and export. */
internal fun ProjectTransfer.checkAnimationPatterns(task: TimelineTask) {
    val budget = RevpPatternBudget()
    for ((index, layer) in document.layers.withIndex()) {
        val node = layer.node
        // A single pixel becomes color_argb even if the source stored a complete PNG.
        if (!node.needsPatternPng || node.argument == LayerNode.SINGLE_PIXEL_TILE) continue
        task.checkActive()
        budget.checkTile(patternBitmap(node.patternWidth, node.patternHeight, pixels[index]))
    }
    task.checkActive()
}

/** Duplicated groups include all descendants. Each copy occupies its own Base64 attribute. */
internal fun checkAnimationDuplicate(index: Int) {
    val info = Core.info()
    val root = info.layers[index].node
    var first = index
    while (first > 0 && info.layers[first - 1].node.depth > root.depth) --first
    val copied = first..index
    if (copied.none { info.layers[it].node.needsPatternPng }) return
    info.checkPatterns(copied = copied) { patternBitmap(it, info) }
}

internal fun checkAnimationPattern(index: Int, width: Int, height: Int, pixels: IntArray) {
    // A one-pixel generator is written as color_argb. Ordinary painted fills retain no tile.
    if (width == 1 && height == 1) return
    val info = Core.info()
    if (info.layers[index].node.kind != LayerKind.Pattern) return
    info.checkPatterns(replaced = index) {
        if (it == index) patternBitmap(width, height, pixels) else patternBitmap(it, info)
    }
}

/** Changing the origin or scan order of the same pixels can change the compressed byte count.
 * Use the full period and canvas coordinates, as in DesktopPattern.h, including off-canvas pixels. */
internal enum class RevpPatternTransform(
    private val transpose: Boolean = false, private val flipX: Boolean = false, private val flipY: Boolean = false,
) {
    Shift, FlipX(flipX = true), FlipY(flipY = true),
    Clockwise(transpose = true, flipY = true), Counterclockwise(transpose = true, flipX = true);

    fun check(dx: Int = 0, dy: Int = 0) {
        if (this == Shift && dx == 0 && dy == 0) return
        val info = Core.info()
        info.checkPatterns { bitmap(info, it, dx, dy) }
    }

    fun bitmap(info: DocumentInfo, index: Int, dx: Int, dy: Int): BufferedImage {
        val node = info.layers[index].node
        val tile = Core.fillLayerPattern(index) ?: fail(FileError.WRITE)
        return transform(node, tile, dx, dy, info.width, info.height)
    }

    private fun transform(
        node: LayerNode, tile: IntArray, dx: Int, dy: Int, canvasWidth: Int, canvasHeight: Int,
    ): BufferedImage {
        val w = node.patternWidth
        val h = node.patternHeight
        val cols = IntArray(w) { Math.floorMod(if (flipX) canvasWidth - 1 - it else it - dx, w) }
        val rows = IntArray(h) { Math.floorMod(if (flipY) canvasHeight - 1 - it else it - dy, h) * w }
        val width = if (transpose) h else w
        val height = if (transpose) w else h
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val pixels = (image.raster.dataBuffer as DataBufferInt).data
        for (y in 0 until height) for (x in 0 until width) {
            pixels[y * width + x] = tile[if (transpose) rows[x] + cols[y] else rows[y] + cols[x]]
        }
        return image
    }

    companion object {
        /** Shift the complete tile before comparing its projection, including repeats outside the original frame. */
        fun shifted(node: LayerNode, tile: IntArray, dx: Int, dy: Int): IntArray {
            if (dx % node.patternWidth == 0 && dy % node.patternHeight == 0) return tile
            val image = Shift.transform(node, tile, dx, dy, node.patternWidth, node.patternHeight)
            return (image.raster.dataBuffer as DataBufferInt).data
        }
    }
}

private inline fun DocumentInfo.checkPatterns(
    copied: IntRange = IntRange.EMPTY, replaced: Int = -1, image: (Int) -> BufferedImage,
) {
    val budget = RevpPatternBudget()
    for ((index, layer) in layers.withIndex()) {
        if (index != replaced && !layer.node.needsPatternPng) continue
        budget.checkTile(image(index), index in copied)
    }
}

private fun RevpPatternBudget.checkTile(image: BufferedImage, duplicate: Boolean = false) {
    val counter = PngByteCount()
    writePng(counter, image)
    if (!tryAdd(counter.size) || duplicate && !tryAdd(counter.size)) {
        fail(FileError.ANIMATION_PATTERN)
    }
}

/** Use the same PNG encoder as save without retaining the encoded image or the XML tree. */
private class PngByteCount : OutputStream() {
    var size = 0
        private set
    override fun write(value: Int) { size++ }
    override fun write(bytes: ByteArray, off: Int, len: Int) { size += len }
}
