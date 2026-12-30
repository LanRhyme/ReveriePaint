// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationCycleModel.MAX_EXPOSURES
import com.reverie.paint.model.AnimationCycleModel.MAX_TIME
import com.reverie.paint.model.AnimationPlaybackModel
import com.reverie.paint.model.LayerPose
import org.json.JSONArray
import org.json.JSONObject

internal const val MAX_REVP_KEYFRAMES = 4096
private const val DEFAULT_FRAME_PIXELS = 256L * 1024 * 1024

// Retain the existing import allowance on smaller hosts. A larger editor must be able to
// reopen every frame plane it accepts, including the exposed frame of each track.
internal val RasterLimits.revpFramePixels: Long
    get() = maxOf(DEFAULT_FRAME_PIXELS, maxTotalPixels.toLong())

internal val desktopKeyframeFields = setOf("animated", "keyframes", "onionskin")
private const val CUSTOM_RANGE = "desktopCustomRange"
private val desktopAnimationFields = setOf(
    "framerate", "playbackStart", "playbackEnd", CUSTOM_RANGE, "currentTime", "keyframeTags", "lastFrameHolds",
)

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

private fun checkedHold(value: Int): Int {
    valid(value > 0)
    if (value > MAX_EXPOSURES) fail(ProjectIssue.LIMIT)
    return value
}

private fun RasterDocument.addFrames(count: Int, size: Int, maxFramePixels: Long): Int {
    valid(size > 0)
    if (size > MAX_REVP_KEYFRAMES - count) fail(ProjectIssue.LIMIT)
    val total = count + size
    if (width.toLong() * height > maxFramePixels / total) fail(ProjectIssue.LIMIT)
    return total
}

private fun RasterDocument.checkChannel(position: Int) {
    val host = layers.getOrNull(position) ?: fail(ProjectIssue.FEATURES)
    supported(!host.isBackground && host.node.paint && !host.node.hasText)
}

/** A marker can survive later locking or reordering. Android clears it on a second key on that host. */
private fun RasterTimeline.checkMarkers(document: RasterDocument) {
    valid(backgroundLayer == null || backgroundLayer != foregroundLayer)
    fun checkHost(layer: Int?) {
        if (layer == null) return
        valid(layer in document.layers.indices)
        valid(tracks.none { it.layer == layer && it.frames.size > 1 })
    }
    checkHost(backgroundLayer)
    checkHost(foregroundLayer)
}

private fun List<RasterTrack>.playbackRange(
    custom: IntRange?, cycles: List<AnimationCycle>, motion: Map<Int, List<LayerPose>>,
): IntRange {
    // Match Android's autoRange. With motion but no raster channel the fallback begins at zero.
    val range = custom ?: run {
        val raster = AnimationPlaybackModel.computeAutoPlaybackRange(
            associate { it.layer to it.frames.map(RasterKeyframe::time) },
            associate { it.layer to it.lastHold }, fallbackLength = 1,
        )
        if (motion.isEmpty()) raster else {
            val first = minOf(raster.first, motion.values.minOf { it.first().frame })
            val last = maxOf(raster.last, motion.values.maxOf { it.last().frame })
            first..last
        }
    }
    checkedPlaybackCount(range.first, range.last, cycles)
    return range
}

/** Recheck editor-owned lists and limits before opening any ZIP entry. No source paths are trusted. */
internal fun RasterTimeline.forRevpSave(
    document: RasterDocument, useExistingPaper: Boolean, maxFramePixels: Long = DEFAULT_FRAME_PIXELS,
): RasterTimeline {
    supported(!ignoredAnnotations)
    checkedTime(current)
    valid(tracks.isNotEmpty() || motion.isNotEmpty())
    val seen = mutableSetOf<Int>()
    var count = 0
    for (track in tracks) {
        valid(seen.add(track.layer))
        document.checkChannel(track.layer)
        supported(!useExistingPaper || track.layer != 0)
        checkedHold(track.lastHold)
        count = document.addFrames(count, track.frames.size, maxFramePixels)
        var previous = -1
        for (key in track.frames) {
            valid(checkedTime(key.time) > previous)
            supported(key.tag in 0..3)
            previous = key.time
        }
    }
    val motion = checkedMotion(document, useExistingPaper)
    val range = tracks.playbackRange(if (customRange) first..last else null, cycles, motion)
    checkCamera(camera)
    checkMarkers(document)
    audio.checkAudio()
    return copy(
        first = range.first, last = range.last, cycles = cycles.toList(), camera = camera.toList(),
        storyboard = storyboard?.forRevpSave(tracks), audio = audio.toList(), motion = motion,
    )
}

/** Use exactly the same physical row table as the XML tree, masks, layer snapshots and selections. */
internal fun JSONObject.putRevpTimeline(indices: IntArray, timeline: RasterTimeline, motionNames: Set<String>) {
    val layers = getJSONArray("layers")
    val tags = JSONArray()
    val holds = JSONObject()
    for (track in timeline.tracks) {
        val row = indices[track.layer]
        val times = JSONArray()
        for (key in track.frames) {
            times.put(key.time)
            if (key.tag != 0) tags.put(JSONObject().put("layer", row).put("time", key.time).put("tag", key.tag))
        }
        layers.getJSONObject(row).put("animated", true).put("keyframes", times).put("onionskin", track.onion)
        holds.put(row.toString(), track.lastHold)
    }
    val names = timeline.revpAssets().map { it.key } + motionNames + timeline.audio.map { it.clip.name }
    if (names.isNotEmpty()) put("assets", JSONArray(names.sorted()))
    put("animation", JSONObject().apply {
        put("framerate", timeline.fps)
        put("playbackStart", timeline.first)
        put("playbackEnd", timeline.last)
        put(CUSTOM_RANGE, timeline.customRange)
        put("currentTime", timeline.current)
        put("keyframeTags", tags)
        put("lastFrameHolds", holds)
    })
}

private fun JSONObject.tags(maxLayers: Int, desktop: Boolean): MutableMap<Pair<Int, Int>, Int> {
    val values = frameArray("keyframeTags") ?: return mutableMapOf()
    if (values.length() > MAX_REVP_KEYFRAMES) fail(ProjectIssue.LIMIT)
    val result = mutableMapOf<Pair<Int, Int>, Int>()
    for (index in 0 until values.length()) {
        val item = values.optJSONObject(index) ?: fail(ProjectIssue.DAMAGED)
        if (desktop) supported(item.length() == 3)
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
        result[layer] = checkedHold(values.frameInt(key))
    }
    return result
}

/** Bind paths, holds and tags by physical row before flattening groups and attached mask nodes. */
internal fun JSONObject.readRevpTimeline(
    document: RasterDocument, positions: IntArray, allowAnimation: Boolean, limits: RasterLimits, desktop: Boolean,
    assets: RevpTimelineAssets,
): RasterTimeline? {
    val animation = if (has("animation")) optJSONObject("animation") ?: fail(ProjectIssue.DAMAGED) else null
    val rows = getJSONArray("layers")
    if (desktop) supported(animation != null && animation.keys().asSequence().toSet() == desktopAnimationFields)
    // The synthetic paper can make the last physical row equal to the logical layer budget.
    val rowLimit = if (desktop) positions.size else maxOf(limits.maxLayers, positions.size)
    val tags = animation?.tags(rowLimit, desktop) ?: mutableMapOf()
    val holds = animation?.holds(rowLimit) ?: mutableMapOf()
    val tracks = mutableListOf<RasterTrack>()
    var count = 0
    for (row in positions.indices) {
        val layer = rows.getJSONObject(row)
        val animated = layer.frameFlag("animated")
        val times = layer.frameArray("keyframes")
        if (desktop && !animated) valid(desktopKeyframeFields.none { layer.has(it) })
        if (!animated && (times == null || times.length() == 0)) continue
        supported(allowAnimation && (desktop || optString("appName") == "ReveriePaint"))
        val keys = times ?: fail(ProjectIssue.DAMAGED)
        valid(animated)
        val position = positions[row]
        // An imported Android clone can look like a paint snapshot. It is never a paint channel.
        val type = layer.frameInt("nodeType", 0)
        supported(row > 0 && (type == 0 || type == REVP_STROKE))
        document.checkChannel(position)
        count = document.addFrames(count, keys.length(), limits.revpFramePixels)
        var previous = -1
        val frames = List(keys.length()) { index ->
            val time = checkedTime(keys.opt(index) as? Int ?: fail(ProjectIssue.DAMAGED))
            valid(time > previous)
            previous = time
            RasterKeyframe(time, revpFramePath(row, time), tags.remove(row to time) ?: 0)
        }
        if (desktop) valid(row in holds)
        tracks.add(RasterTrack(position, frames, holds.remove(row) ?: 1, layer.frameFlag("onionskin")))
    }
    // Android writes both annotation tables verbatim, even after a channel or key is deleted.
    // A read-only preview can skip stale entries. Never infer a replacement layer by name.
    val orphaned = tags.isNotEmpty() || holds.isNotEmpty()
    if (assets.motion.isNotEmpty()) supported(allowAnimation && (desktop || optString("appName") == "ReveriePaint"))
    val motion = assets.resolveMotion(document, rows, positions)
    if (tracks.isEmpty() && motion.isEmpty()) {
        supported(!desktop && !orphaned && assets.empty)
        return null
    }
    if (animation == null) fail(ProjectIssue.DAMAGED)
    if (desktop) valid(!orphaned)
    val fps = animation.frameInt("framerate")
    valid(fps in 1..240)
    val start = checkedTime(animation.frameInt("playbackStart", 0))
    val end = checkedTime(animation.frameInt("playbackEnd", 0))
    valid(start <= end)
    // Android does not persist a custom-range flag. Its engine initially reports 0..100.
    val custom = if (desktop) animation.frameFlag(CUSTOM_RANGE) else end > start && !(start == 0 && end == 100)
    val range = tracks.playbackRange(if (custom) start..end else null, assets.cycles, motion)
    if (desktop) valid(range.first == start && range.last == end)
    val current = checkedTime(animation.frameInt("currentTime", 0))
    return RasterTimeline(
        fps, range.first, range.last, current, tracks, orphaned, custom, assets.cycles, assets.camera,
        backgroundLayer = assets.backgroundRow?.let(positions::revpHostPosition),
        foregroundLayer = assets.foregroundRow?.let(positions::revpHostPosition),
        storyboard = assets.storyboard?.resolve(document, tracks, positions, fps, desktop),
        audio = assets.audio?.read(fps, desktop).orEmpty(), motion = motion,
    ).also { it.checkMarkers(document) }
}
