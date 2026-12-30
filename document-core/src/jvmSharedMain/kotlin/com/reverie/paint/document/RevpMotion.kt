// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AnimationMotionModel
import com.reverie.paint.model.LayerPose
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import org.json.JSONArray

/** UUID spelling, including braces and case, is significant in Android's asset lookup. */
internal fun ZipFile.readRevpMotion(names: List<String>, maxLayers: Int): Map<String, List<LayerPose>> {
    if (names.isEmpty()) return emptyMap()
    if (names.size > maxLayers) fail(ProjectIssue.LIMIT)
    val seen = mutableSetOf<String>()
    val tracks = mutableMapOf<String, List<LayerPose>>()
    var remaining = AnimationMotionModel.MAX_TOTAL_KEYS
    for (name in names) {
        val id = name.removePrefix(AnimationMotionModel.PREFIX)
        val canonical = canonicalLayerUuid(id) ?: fail(ProjectIssue.DAMAGED)
        valid(canonical != PAPER_UUID && seen.add(canonical))
        val path = "assets/$name"
        val entry = getEntry(path) ?: fail(ProjectIssue.DAMAGED)
        valid(!entry.isDirectory && (entry.method == ZipEntry.STORED || entry.method == ZipEntry.DEFLATED))
        if (entry.size !in 1L..AnimationMotionModel.MAX_BYTES.toLong() ||
            entry.compressedSize !in 1L..(entry.size + 1024)
        ) fail(ProjectIssue.LIMIT)
        val poses = AnimationMotionModel.decode(readEntry(path, AnimationMotionModel.MAX_BYTES))
        valid(poses.isNotEmpty())
        if (poses.size > remaining) fail(ProjectIssue.LIMIT)
        remaining -= poses.size
        tracks[id] = poses
    }
    return tracks
}

/** The raw Android row distinguishes a paint layer from a raster snapshot of a clone. */
internal fun RevpTimelineAssets.resolveMotion(
    document: RasterDocument, rows: JSONArray, positions: IntArray,
): Map<Int, List<LayerPose>> {
    if (motion.isEmpty()) return emptyMap()
    val result = mutableMapOf<Int, List<LayerPose>>()
    for (row in positions.indices) {
        val position = positions[row]
        val layer = document.layers.getOrNull(position) ?: continue
        val id = layer.uuid ?: continue
        val keys = motion[id] ?: continue
        val meta = rows.getJSONObject(row)
        valid(!meta.has("uuid") || meta.opt("uuid") == id)
        val type = if (meta.has("nodeType")) meta.opt("nodeType") else 0
        val paint = layer.node.paint && (type == 0 || type == REVP_STROKE)
        supported(row > 0 && !layer.isBackground && (layer.node.group && type == 1 || paint))
        result[position] = keys
    }
    // A stale UUID is not an invitation to bind by name, index, or the nearest surviving layer.
    supported(result.size == motion.size)
    return result
}

/** Locking an animated layer later must not prevent saving a valid track. */
internal fun RasterTimeline.checkedMotion(document: RasterDocument, existingPaper: Boolean): Map<Int, List<LayerPose>> {
    if (motion.isEmpty()) return emptyMap()
    var remaining = AnimationMotionModel.MAX_TOTAL_KEYS
    return motion.mapValues { (position, keys) ->
        val layer = document.layers.getOrNull(position) ?: fail(ProjectIssue.DAMAGED)
        supported(!layer.isBackground && (!existingPaper || position > 0) && (layer.node.paint || layer.node.group))
        if (keys.size > AnimationMotionModel.LIMIT || keys.size > remaining) fail(ProjectIssue.LIMIT)
        valid(keys.isNotEmpty() && AnimationMotionModel.valid(keys))
        remaining -= keys.size
        keys.toList()
    }
}

/** Newly created layers can lack an identity. Give XML, reference metadata and motion the same UUID. */
internal fun RasterDocument.withMotionIds(timeline: RasterTimeline?): RasterDocument {
    val positions = timeline?.motion?.keys ?: return this
    if (positions.all { layers[it].uuid != null }) return this
    return copy(layers = layers.mapIndexed { i, layer ->
        if (i in positions && layer.uuid == null) layer.copy(uuid = UUID.randomUUID().toString()) else layer
    }).also { it.validateLayerIdentities() }
}

internal fun RasterTimeline.motionAssets(document: RasterDocument): Map<String, List<LayerPose>> =
    motion.mapKeys { (position, _) -> AnimationMotionModel.PREFIX + checkNotNull(document.layers[position].uuid) }
