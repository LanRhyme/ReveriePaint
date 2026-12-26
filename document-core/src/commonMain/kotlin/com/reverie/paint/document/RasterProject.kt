// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

/** Only attributes that describe a static raster stack. Native IDs, history and pixels stay with the engine. */
data class RasterLayer(
    val name: String,
    val visible: Boolean,
    val opacity: Int,
    val locked: Boolean = false,
    val blendMode: String = "normal",
    val alphaLocked: Boolean = false,
)

data class RasterDocument(val width: Int, val height: Int, val layers: List<RasterLayer>, val active: Int)

data class LayerSource(val path: String, val x: Int = 0, val y: Int = 0)

/** Sources and layers share the same bottom-first order, excluding Android's reserved background if synthetic. */
data class RasterProject(
    val document: RasterDocument,
    val sources: List<LayerSource>,
    val editable: Boolean,
    val syntheticPaper: Boolean = false,
    val metadata: RasterMetadata = RasterMetadata(),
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
) {
    fun fits(width: Int, height: Int, count: Int): Boolean {
        val pixels = width.toLong() * height
        return width in 1..maxSide && height in 1..maxSide && count in 1..maxLayers &&
            pixels <= maxPixels && pixels * count <= maxTotalPixels
    }

    fun validate(document: RasterDocument) {
        if (!fits(document.width, document.height, document.layers.size)) fail(ProjectIssue.LIMIT)
        valid(document.active in document.layers.indices)
        for (layer in document.layers) {
            valid(layer.name.length <= maxNameLength && layer.opacity in 0..255)
            supported(layer.blendMode in blendModes)
        }
    }

    internal fun validate(project: RasterProject) {
        val document = project.document
        validate(document)
        valid(project.sources.size == document.layers.size)
        valid(project.sources.distinctBy { it.path }.size == project.sources.size)
        for (source in project.sources) {
            supported(source.x in 0 until document.width && source.y in 0 until document.height)
        }
    }
}

internal val compositeOps = mapOf(
    "normal" to "svg:src-over", "darken" to "svg:darken", "multiply" to "svg:multiply",
    "lighten" to "svg:lighten", "screen" to "svg:screen", "overlay" to "svg:overlay",
    "hard_light" to "svg:hard-light", "diff" to "svg:difference", "exclusion" to "svg:exclusion",
)
internal val blendModes = compositeOps.entries.associate { it.value to it.key }

internal fun blendMode(id: String): String = if (id == "difference") "diff" else id

enum class ProjectIssue { DAMAGED, FEATURES, LIMIT }

class ProjectFormatException(val issue: ProjectIssue) : IllegalArgumentException(issue.name)

internal fun fail(issue: ProjectIssue): Nothing = throw ProjectFormatException(issue)

internal fun valid(condition: Boolean) {
    if (!condition) fail(ProjectIssue.DAMAGED)
}

internal fun supported(condition: Boolean) {
    if (!condition) fail(ProjectIssue.FEATURES)
}
