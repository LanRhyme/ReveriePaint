// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.IMPORT_PATTERN_EDGE

/** Static layer tree in bottom-first order. IDs, history and pixels stay with the engine. */
data class RasterLayer(
    val name: String,
    val visible: Boolean,
    val opacity: Int,
    val locked: Boolean = false,
    val blendMode: String = "normal",
    val alphaLocked: Boolean = false,
    val node: LayerNode = LayerNode(),
    val isReference: Boolean = false,
    val isBackground: Boolean = false,
    val uuid: String? = null,
    val colorLabel: Int = 0,
)

data class RasterDocument(
    val width: Int, val height: Int, val layers: List<RasterLayer>, val active: Int,
    val selections: List<RasterSelection> = emptyList(),
) {
    val planeCount get() = layers.size + layers.count { it.node.hasMask }
}

/** Android's marked paintlayer cannot encode the separate source tile of a repeating pattern. */
internal val LayerNode.revpPaintFill get() = kind == LayerKind.Fill || kind == LayerKind.PaintedFill

/** Static REVP nodes with an Android representation. V1 Android loads a clone's raster snapshot. */
val LayerNode.revpCompatible: Boolean
    get() = depth in 0..LayerNode.MAX_DEPTH &&
        (paint || group || adjustment || fill || vector || kind == LayerKind.Clone) &&
        (panelJson == null || group) && (stroke == null || paint && !hasText) &&
        (if (hasMask) supportsTransparencyMask else !maskSelected)

/** Android would silently detach a clone from its source. Never promise it as an editable infinite copy. */
val LayerNode.canExportInfiniteRevp get() = revpCompatible && kind != LayerKind.Clone

/**
 * Android numbers a group before its children. Desktop keeps it after its children.
 * Walk backwards so the next group always owns the following deeper rows, and assign
 * its index after visiting them. Sibling order stays bottom-first in both formats.
 */
fun RasterDocument.revpLayerIndices(useExistingPaper: Boolean): IntArray =
    revpRowIndices(useExistingPaper, masks = false)

/** Physical mask rows, or -1 for unmasked layers. Android finds a panel's mask at the end of its subtree. */
fun RasterDocument.revpMaskIndices(useExistingPaper: Boolean): IntArray =
    revpRowIndices(useExistingPaper, masks = true)

private fun RasterDocument.revpRowIndices(useExistingPaper: Boolean, masks: Boolean): IntArray {
    val indices = IntArray(layers.size)
    var row = planeCount + if (useExistingPaper) 0 else 1
    var source = layers.lastIndex
    fun visit(depth: Int) {
        while (source >= 0 && layers[source].node.depth == depth) {
            val index = source--
            val node = layers[index].node
            val trailing = node.hasMask && node.group && node.panelJson != null
            var mask = if (trailing) --row else -1
            if (node.group && depth < LayerNode.MAX_DEPTH) visit(depth + 1)
            if (node.hasMask && !trailing) mask = --row
            row--
            indices[index] = if (masks) mask else row
        }
    }
    visit(0)
    valid(source == -1)
    return indices
}

/** ORA uses a transparent compatibility PNG for filters. REVP has no such entry. */
fun RasterFormat.hasLayerPixels(node: LayerNode) = !node.group && !(this == RasterFormat.REVP && node.adjustment)

/** A node without a raster payload occupies its original index with an empty path. */
data class LayerSource(
    val path: String, val x: Int = 0, val y: Int = 0, val maskPath: String? = null,
    /** REVP embeds the source tile in layers.xml. The separate layer PNG is its full canvas projection. */
    val patternPng: ByteArray? = null,
    /** A mask device can be offset independently of its host layer. */
    val maskX: Int = 0, val maskY: Int = 0,
    /** Native transparency devices infer padding from the PNG unless the desktop writer declares it. */
    val revpMaskDefaultBlack: Boolean? = null,
    /** Older Android paint-device masks stored straight RGBA. Transparent pixels mean zero coverage. */
    val legacyRevpMask: Boolean = false,
    /** The PNG in [path] is still required. Exactly one ink source accompanies a vector layer. */
    val inkPath: String? = null,
    /** Legacy Android projects used a Base64 attribute on the paintlayer instead of a ZIP entry. */
    val inlineInk: ByteArray? = null,
)

fun oraMaskPath(index: Int) = "data/mask$index.png"

/** The full ORA layer projection remains in layerPath. Tiles may extend beyond the canvas. */
fun oraPatternPath(index: Int) = "data/pattern$index.png"

fun oraInkPath(index: Int): String = "data/ink$index.bin"

/** Android uses the physical row, counting the paper, groups and attached mask rows. */
fun revpInkPath(row: Int): String = "ink/$row.bin"

const val MAX_PATTERN_PIXELS = 16 * 1024 * 1024

/** A null slot is temporary Android history. Keep its physical PNG for validation even when skipping it. */
data class SelectionSource(val path: String, val slot: Int?, val layerMask: Boolean = false)

/** Sources and layers share the same bottom-first order, excluding Android's reserved background if synthetic. */
data class RasterProject(
    val document: RasterDocument,
    val sources: List<LayerSource>,
    val editable: Boolean,
    val syntheticPaper: Boolean = false,
    val metadata: RasterMetadata = RasterMetadata(),
    val selectionSources: List<SelectionSource> = document.selections.indices.map {
        SelectionSource(selectionPath(it), it)
    },
    /** Android REVP v1 can carry clone pixels without identifying the source. Never infer a link. */
    val importedClonePixels: Boolean = false,
)

enum class RasterFormat(val extension: String, val mime: String, val preview: String, val thumbnail: String) {
    ORA("ora", "image/openraster", "mergedimage.png", "Thumbnails/thumbnail.png"),
    REVP("revp", "application/x-reveriepaint", "preview.png", "thumbnail.png");

    /** Physical entry index. REVP uses 0 for the protected background. */
    fun layerPath(index: Int): String = when (this) {
        ORA -> "data/layer$index.png"
        REVP -> "layer_" + index.toString().padStart(3, '0') + ".png"
    }
}

/** Import limits belong to the consumer. Never apply these to Android's native project loader or library. */
data class RasterLimits(
    val maxSide: Int,
    val maxPixels: Int,
    val maxLayers: Int,
    val maxTotalPixels: Int,
    val maxNameLength: Int,
    val blendModes: Set<String> = compositeOps.keys,
    val maxTransferBytes: Long = Long.MAX_VALUE,
) {
    /**
     * Allow space for PNG decoding and scratch images (20 bytes per pixel), plus each
     * ARGB plane (4 bytes) and an independent saved selection mask (1 byte). Applying
     * the same bound to both counts means any accepted pair can be read together.
     */
    fun pixelsForPlanes(count: Int): Int {
        if (count < 1) return 0
        val transfer = maxTransferBytes / (20L + 5L * count)
        return minOf(maxPixels.toLong(), maxTotalPixels.toLong() / count, transfer).coerceAtLeast(0L).toInt()
    }

    fun fits(width: Int, height: Int, count: Int): Boolean =
        count in 1..maxLayers && width in 1..maxSide && height in 1..maxSide &&
            width.toLong() * height <= pixelsForPlanes(count)

    /** Saved masks have their own slots. A project with one paint layer may contain many selections. */
    fun fitsSelections(width: Int, height: Int, count: Int): Boolean =
        count in 0..MAX_STORED_SELECTIONS && width in 1..maxSide && height in 1..maxSide &&
            (count == 0 || width.toLong() * height <= pixelsForPlanes(count))

    /** Match the editor's resident planes. Each track already owns one plane, even before its first key. */
    fun fitsDocument(
        width: Int, height: Int, planes: Int, selectionCount: Int = 0, timeline: RasterTimeline? = null,
        extraKeys: Long = 0L,
    ): Boolean {
        if (!fits(width, height, planes) || !fitsSelections(width, height, selectionCount)) return false
        return extraKeys >= 0 && extraKeys <= slotsAfterKeys(width, height, timeline).toLong() - planes
    }

    // One frame per track is already included in its layer. Other keys stay resident,
    // but use neither layer slots nor simultaneous transfer buffers.
    private fun slotsAfterKeys(width: Int, height: Int, timeline: RasterTimeline?): Int {
        var slots = (maxTotalPixels / (width.toLong() * height)).toInt()
        if (timeline != null) for (track in timeline.tracks) {
            val keys = track.frames.size
            if (keys == 0 || keys - 1 > slots) return 0
            slots -= keys - 1
        }
        return slots
    }

    fun planeLimit(width: Int, height: Int, timeline: RasterTimeline? = null): Int {
        if (width !in 1..maxSide || height !in 1..maxSide) return 0
        var lower = 0
        var upper = minOf(maxLayers, slotsAfterKeys(width, height, timeline))
        while (lower < upper) {
            val count = upper - (upper - lower) / 2
            if (fits(width, height, count)) lower = count else upper = count - 1
        }
        return lower
    }

    fun validate(document: RasterDocument) {
        if (!fits(document.width, document.height, document.planeCount)) fail(ProjectIssue.LIMIT)
        validateSelections(document)
        document.validateLayerIdentities()
        document.validateTextLayers()
        document.validatePanels()
        valid(document.active in document.layers.indices)
        val siblings = BooleanArray(LayerNode.MAX_DEPTH + 1)
        for ((index, layer) in document.layers.withIndex()) {
            val node = layer.node
            valid(!node.maskSelected || (node.hasMask && index == document.active))
            if (node.depth > LayerNode.MAX_DEPTH) fail(ProjectIssue.LIMIT)
            valid(node.depth >= 0)
            valid(!node.passThrough || node.group)
            valid(node.alpha != LayerAlpha.Clip || siblings[node.depth])
            if (node.group && node.depth < LayerNode.MAX_DEPTH) siblings[node.depth + 1] = false
            siblings[node.depth] = true
        }
        var maxDepth = 0
        var patternPixels = 0
        for (layer in document.layers.asReversed()) {
            valid(layer.name.length <= maxNameLength && layer.opacity in 0..255)
            valid(layer.colorLabel in 0..8)
            supported(layer.blendMode in blendModes)
            val node = layer.node
            valid(node.depth in 0..maxDepth)
            maxDepth = node.depth + if (node.group) 1 else 0
            valid(node.adjustment || node.mapping == null)
            supported(node.stroke == null || (node.paint && !node.hasText && !layer.isBackground))
            if (node.generatorColor != null) {
                valid(node.kind == LayerKind.Pattern && node.argument == LayerNode.SINGLE_PIXEL_TILE)
            }
            valid(node.hasMask || (!node.maskLocked && !node.maskDefaultBlack && node.maskName.isEmpty()))
            valid(if (node.hasMask) node.maskOpacity in 0..255 else node.maskOpacity == 255)
            valid(node.maskName.isEmpty() || isSelectionLabel(node.maskName, maxNameLength))
            supported(!layer.alphaLocked || node.supportsPixelEdits)
            supported(!node.hasMask || node.supportsTransparencyMask)
            when (node.kind) {
                LayerKind.Paint, LayerKind.Group, LayerKind.Vector -> valid(node.argument == 0)
                LayerKind.Clone -> valid(document.layers.getOrNull(node.argument)?.node?.paint == true)
                LayerKind.Adjustment -> {
                    val filter = LayerAdjustment.decode(node.argument) ?: fail(ProjectIssue.FEATURES)
                    valid(node.mapping?.filter == filter.takeIf { it.needsMapping })
                }
                LayerKind.Fill, LayerKind.PaintedFill -> Unit
                LayerKind.Pattern -> {
                    val width = node.patternWidth
                    val height = node.patternHeight
                    valid(width > 0 && height > 0)
                    if (width > IMPORT_PATTERN_EDGE || height > IMPORT_PATTERN_EDGE) fail(ProjectIssue.LIMIT)
                    patternPixels += width * height
                    if (patternPixels > MAX_PATTERN_PIXELS) fail(ProjectIssue.LIMIT)
                }
            }
        }
    }

    internal fun validate(project: RasterProject, format: RasterFormat = RasterFormat.ORA) {
        val document = project.document
        validate(document)
        valid(project.sources.size == document.layers.size)
        val paths = mutableSetOf<String>()
        for ((index, source) in project.sources.withIndex()) {
            val node = document.layers[index].node
            if (format.hasLayerPixels(node)) valid(source.path.isNotEmpty() && paths.add(source.path))
            else valid(source.path.isEmpty())
            valid(node.hasMask == (source.maskPath != null))
            source.maskPath?.let { valid(it.isNotEmpty() && paths.add(it)) }
            if (source.legacyRevpMask) {
                valid(format == RasterFormat.REVP && node.hasMask && node.maskDefaultBlack)
                valid(source.revpMaskDefaultBlack == null && !project.editable)
            }
            source.revpMaskDefaultBlack?.let {
                valid(format == RasterFormat.REVP && node.hasMask && it == node.maskDefaultBlack)
            }
            valid(node.vector == (source.inkPath != null || source.inlineInk != null))
            source.inkPath?.let { valid(it.isNotEmpty() && paths.add(it)) }
            source.inlineInk?.let { valid(format == RasterFormat.REVP && source.inkPath == null && it.isNotEmpty()) }
            val pattern = node.kind == LayerKind.Pattern
            valid((source.patternPng != null) == (node.needsPatternPng && format == RasterFormat.REVP))
            if (pattern && format == RasterFormat.ORA) valid(paths.add(oraPatternPath(index)))
            if (!node.paint || node.hasMask || node.hasText || node.stroke != null) {
                supported(source.x == 0 && source.y == 0)
            }
            supported(source.x in 0 until document.width && source.y in 0 until document.height)
        }
    }
}

enum class ProjectIssue { DAMAGED, FEATURES, LIMIT }

class ProjectFormatException(val issue: ProjectIssue) : IllegalArgumentException(issue.name)

internal fun fail(issue: ProjectIssue): Nothing = throw ProjectFormatException(issue)

internal fun valid(condition: Boolean) {
    if (!condition) fail(ProjectIssue.DAMAGED)
}

internal fun supported(condition: Boolean) {
    if (!condition) fail(ProjectIssue.FEATURES)
}
