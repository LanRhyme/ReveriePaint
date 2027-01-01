// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.util.zip.ZipFile

/** The dimensions in [project] describe the original frame. [tiles] expands it only during a real import. */
class RevpImport internal constructor(
    val project: RasterProject, val timeline: RasterTimeline?, val tiles: RevpTileSource?,
)

/** Static, import-only bridge from Android's sparse planes to a bounded, independent layered copy. */
class RevpTileSource internal constructor(
    private val zip: ZipFile, private val project: RasterProject, private val limits: RasterLimits,
    private val paper: Int,
) {
    private val streams = buildMap {
        for ((index, source) in project.sources.withIndex()) {
            val node = project.document.layers[index].node
            supported(node.paint || node.fill || node.group || node.adjustment || node.vector)
            supported(!source.legacyRevpMask)
            if (source.path.isNotEmpty()) put(source.path, RevpTileStream(source.path, coverage = false))
            source.maskPath?.let { put(it, RevpTileStream(it, coverage = true)) }
        }
        for (source in project.selectionSources) put(source.path, RevpTileStream(source.path, coverage = true))
    }

    internal fun continuations(): Set<String> {
        val background = project.document.layers.first()
        supported(!project.editable && !project.syntheticPaper && background.isBackground)
        supported(background.node == LayerNode() && background.opacity == 255)
        // A non-overlapping tile touching the canvas fits in this padded square. Bound even empty records.
        val side = limits.maxSide.toLong() + 2 * (REVP_TILE - 1)
        val maxTiles = side * side / (REVP_TILE * REVP_TILE)
        return buildSet {
            for (stream in streams.values) stream.continuations(zip, maxTiles, this)
        }
    }

    /**
     * Read before closing the inspected ZIP. Validate all parts before allocating the transfer.
     * As with PNG layers, the host must pair projections with their declared ink and generator sources.
     */
    fun read(checkActive: () -> Unit = {}): RasterTransfer {
        val bounds = RevpTileBounds(project, limits)
        val background = project.sources.first().path
        val defaults = streams.mapValues { (path, stream) ->
            bounds.scan(zip, stream, path == background, checkActive)
        }
        val document = bounds.document(defaults)
        val size = document.width * document.height
        val masks = arrayOfNulls<IntArray>(document.layers.size)
        val pixels = Array(document.layers.size) { index ->
            val source = project.sources[index]
            source.maskPath?.let { path ->
                masks[index] = streams.getValue(path).argb(zip, bounds, defaults.getValue(path), checkActive)
            }
            when {
                index == 0 -> IntArray(size) { paper }
                source.path.isEmpty() -> IntArray(0)
                else -> streams.getValue(source.path).argb(zip, bounds, defaults.getValue(source.path), checkActive)
            }
        }
        val selections = Array(document.selections.size) { ByteArray(0) }
        for ((path, slot) in project.selectionSources) {
            val mask = ByteArray(size)
            streams.getValue(path).read(zip, checkActive, { value ->
                valid(value == defaults.getValue(path))
                if (value != 0) mask.fill(value.toByte())
            }) { x, y, samples ->
                bounds.copyRows(x, y) { from, to, count ->
                    for (i in 0 until count) mask[to + i] = samples[from + i].toByte()
                }
            }
            // Transform history also needs validation, even though only named selections retain their slot.
            valid(mask.any { it != 0.toByte() })
            if (slot != null) selections[slot] = mask
        }
        return RasterTransfer(document, pixels, project.metadata.dpi, masks, selections, bounds.left, bounds.top)
    }
}

private fun gray(value: Int) = 0xff000000.toInt() or (value * 0x010101)

private fun RevpTileStream.argb(
    zip: ZipFile, bounds: RevpTileBounds, default: Int, checkActive: () -> Unit,
): IntArray {
    val pixels = IntArray(bounds.width * bounds.height)
    read(zip, checkActive, { value ->
        valid(value == default)
        if (coverage || value != 0) pixels.fill(if (coverage) gray(value) else value)
    }) { x, y, samples ->
        bounds.copyRows(x, y) { from, to, count ->
            if (coverage) {
                for (i in 0 until count) pixels[to + i] = gray(samples[from + i])
            } else samples.copyInto(pixels, to, from, from + count)
        }
    }
    return pixels
}
