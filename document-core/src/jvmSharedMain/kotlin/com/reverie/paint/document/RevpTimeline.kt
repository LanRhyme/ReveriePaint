// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AnimationPlaybackModel
import org.json.JSONArray
import org.json.JSONObject

internal const val MAX_REVP_KEYFRAMES = 4096
private const val MAX_FRAME_PIXELS = 256L * 1024 * 1024
private const val MAX_EXPOSURES = 10_000
private const val MAX_TIME = 1_000_000

private fun JSONObject.frameInt(key: String, default: Int? = null): Int {
    if (!has(key) && default != null) return default
    return opt(key) as? Int ?: fail(ProjectIssue.DAMAGED)
}

private fun JSONObject.frameFlag(key: String): Boolean =
    if (has(key)) opt(key) as? Boolean ?: fail(ProjectIssue.DAMAGED) else false

private fun JSONObject.frameArray(key: String): JSONArray? =
    if (has(key)) optJSONArray(key) ?: fail(ProjectIssue.DAMAGED) else null

private fun checkedTime(value: Int): Int {
    valid(value >= 0)
    if (value > MAX_TIME) fail(ProjectIssue.LIMIT)
    return value
}

private fun JSONObject.tags(maxLayers: Int): MutableMap<Pair<Int, Int>, Int> {
    val values = frameArray("keyframeTags") ?: return mutableMapOf()
    if (values.length() > MAX_REVP_KEYFRAMES) fail(ProjectIssue.LIMIT)
    val result = mutableMapOf<Pair<Int, Int>, Int>()
    for (index in 0 until values.length()) {
        val item = values.optJSONObject(index) ?: fail(ProjectIssue.DAMAGED)
        val key = item.frameInt("layer") to checkedTime(item.frameInt("time"))
        valid(key.first in 0 until maxLayers)
        val tag = item.frameInt("tag")
        supported(tag in 0..3)
        valid(result.put(key, tag) == null)
    }
    return result
}

private fun JSONObject.holds(layerCount: Int): MutableMap<Int, Int> {
    if (!has("lastFrameHolds")) return mutableMapOf()
    val values = optJSONObject("lastFrameHolds") ?: fail(ProjectIssue.DAMAGED)
    valid(values.length() <= layerCount)
    val result = mutableMapOf<Int, Int>()
    for (key in values.keys()) {
        val layer = key.toIntOrNull() ?: fail(ProjectIssue.DAMAGED)
        valid(layer in 0 until layerCount && key == layer.toString())
        val hold = values.frameInt(key)
        valid(hold > 0)
        if (hold > MAX_EXPOSURES) fail(ProjectIssue.LIMIT)
        result[layer] = hold
    }
    return result
}

private fun JSONObject.range(tracks: List<RasterTrack>): IntRange {
    val start = checkedTime(frameInt("playbackStart", 0))
    val end = checkedTime(frameInt("playbackEnd", 0))
    valid(start <= end)
    // Android only restores a non-degenerate interval. The Krita engine initially reports
    // 0..100 even for a two-frame animation. There is no persisted custom-range flag.
    if (end > start && !(start == 0 && end == 100)) return start..end
    return AnimationPlaybackModel.computeAutoPlaybackRange(
        tracks.associate { it.layer to it.frames.map(RasterKeyframe::time) },
        tracks.associate { it.layer to it.lastHold }, fallbackLength = 1,
    )
}

/** Bind paths, holds and tags by physical row before flattening groups and attached mask nodes. */
internal fun JSONObject.readRevpTimeline(
    document: RasterDocument, positions: IntArray, allowAnimation: Boolean, maxLayers: Int,
): RasterTimeline? {
    val animation = if (has("animation")) optJSONObject("animation") ?: fail(ProjectIssue.DAMAGED) else null
    val rows = getJSONArray("layers")
    val tags = animation?.tags(maxLayers) ?: mutableMapOf()
    val holds = animation?.holds(maxLayers) ?: mutableMapOf()
    val tracks = mutableListOf<RasterTrack>()
    var count = 0
    for (row in positions.indices) {
        val layer = rows.getJSONObject(row)
        val animated = layer.frameFlag("animated")
        val times = layer.frameArray("keyframes")
        if (!animated && (times == null || times.length() == 0)) continue
        supported(allowAnimation && optString("appName") == "ReveriePaint")
        val keys = times ?: fail(ProjectIssue.DAMAGED)
        valid(animated && keys.length() > 0)
        val position = positions[row]
        val host = document.layers.getOrNull(position) ?: fail(ProjectIssue.FEATURES)
        // A linked Android clone can import as a paint snapshot. It is never a paint channel.
        supported(layer.frameInt("nodeType", 0) == 0 && !host.isBackground && host.node.paint && !host.node.hasText)
        if (keys.length() > MAX_REVP_KEYFRAMES - count) fail(ProjectIssue.LIMIT)
        count += keys.length()
        if (document.width.toLong() * document.height > MAX_FRAME_PIXELS / count) fail(ProjectIssue.LIMIT)
        var previous = -1
        val frames = List(keys.length()) { index ->
            val time = checkedTime(keys.opt(index) as? Int ?: fail(ProjectIssue.DAMAGED))
            valid(time > previous)
            previous = time
            val path = "frame_" + row.toString().padStart(3, '0') + "_" + time.toString().padStart(5, '0') + ".png"
            RasterKeyframe(time, path, tags.remove(row to time) ?: 0)
        }
        tracks.add(RasterTrack(position, frames, holds.remove(row) ?: 1, layer.frameFlag("onionskin")))
    }
    // Android writes both annotation tables verbatim, even after a channel or key is deleted.
    // A read-only preview can skip stale entries. Never infer a replacement layer by name.
    val orphaned = tags.isNotEmpty() || holds.isNotEmpty()
    if (tracks.isEmpty()) {
        supported(!orphaned)
        return null
    }
    if (animation == null) fail(ProjectIssue.DAMAGED)
    val fps = animation.frameInt("framerate")
    valid(fps in 1..240)
    val range = animation.range(tracks)
    if (range.last > MAX_TIME || range.last.toLong() - range.first + 1 > MAX_EXPOSURES) fail(ProjectIssue.LIMIT)
    val current = checkedTime(animation.frameInt("currentTime", 0))
    return RasterTimeline(fps, range.first, range.last, current, tracks, orphaned)
}
