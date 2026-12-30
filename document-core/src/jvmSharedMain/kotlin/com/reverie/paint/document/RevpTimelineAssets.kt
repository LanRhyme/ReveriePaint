// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AnimationCameraModel
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.model.CameraKey
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject

// A camera record has a seven-digit time, four decimal floats and five delimiters.
private const val COMPONENT_LENGTH = 24
private const val CAMERA_RECORD_BYTES = 7 + 4 * COMPONENT_LENGTH + 5

/** The allowlist also bounds the ZIP directory and every uncompressed payload. */
internal enum class RevpTimelineAsset(val key: String, val maxBytes: Int) {
    // Android writes one non-negative Int in decimal. Clearing a marker deletes its asset.
    Background("reverie.anim.bg", 10),
    Camera(AnimationCameraModel.ASSET_NAME, CAMERA_RECORD_BYTES * AnimationCameraModel.MAX_KEYS),
    // Two seven-digit endpoints and two-digit plays, including delimiters: 1000000,1000000,99;
    Cycles(AnimationCycleModel.ASSET_NAME, 19 * AnimationCycleModel.MAX_CYCLES),
    Foreground("reverie.anim.fg", 10);

    val path = "assets/$key"
}

internal class RevpTimelineAssets(
    val cycles: List<AnimationCycle> = emptyList(), val camera: List<CameraKey> = emptyList(),
    val backgroundRow: Int? = null, val foregroundRow: Int? = null,
) {
    val empty get() = cycles.isEmpty() && camera.isEmpty() && backgroundRow == null && foregroundRow == null
}

/** Use one declaration for meta.json, the ZIP entries and the archive's path ownership check. */
internal fun RasterTimeline.revpAssets() = buildList {
    if (backgroundLayer != null) add(RevpTimelineAsset.Background)
    if (camera.isNotEmpty()) add(RevpTimelineAsset.Camera)
    if (cycles.isNotEmpty()) add(RevpTimelineAsset.Cycles)
    if (foregroundLayer != null) add(RevpTimelineAsset.Foreground)
}

internal fun ZipOutputStream.writeRevpAssets(timeline: RasterTimeline, indices: IntArray) {
    for (asset in timeline.revpAssets()) {
        val text = when (asset) {
            RevpTimelineAsset.Background -> indices[checkNotNull(timeline.backgroundLayer)].toString()
            RevpTimelineAsset.Camera -> AnimationCameraModel.encode(timeline.camera)
            RevpTimelineAsset.Cycles -> AnimationCycleModel.encode(timeline.cycles)
            RevpTimelineAsset.Foreground -> indices[checkNotNull(timeline.foregroundLayer)].toString()
        }
        metadata(asset.path, text.encodeToByteArray(), asset.maxBytes)
    }
}

internal fun JSONObject.readRevpAssets(zip: ZipFile, allowAnimation: Boolean): RevpTimelineAssets {
    if (!has("assets")) return RevpTimelineAssets()
    val names = optJSONArray("assets") ?: fail(ProjectIssue.DAMAGED)
    if (names.length() == 0) return RevpTimelineAssets()
    supported(allowAnimation && has("animation") && names.length() <= RevpTimelineAsset.entries.size)
    val declared = mutableSetOf<RevpTimelineAsset>()
    for (index in 0 until names.length()) {
        val name = names.opt(index) as? String ?: fail(ProjectIssue.DAMAGED)
        val asset = RevpTimelineAsset.entries.firstOrNull { it.key == name } ?: fail(ProjectIssue.FEATURES)
        valid(declared.add(asset))
    }
    var cycles = emptyList<AnimationCycle>()
    var camera = emptyList<CameraKey>()
    var backgroundRow: Int? = null
    var foregroundRow: Int? = null
    for (asset in declared) {
        // The grammars are ASCII. A replacement character from malformed UTF-8 fails validation.
        val text = zip.readEntry(asset.path, asset.maxBytes).decodeToString()
        when (asset) {
            RevpTimelineAsset.Background -> backgroundRow = markerRow(text)
            RevpTimelineAsset.Foreground -> foregroundRow = markerRow(text)
            RevpTimelineAsset.Camera -> camera = readCamera(text)
            RevpTimelineAsset.Cycles -> {
                if (text.count { it == ';' } >= AnimationCycleModel.MAX_CYCLES) fail(ProjectIssue.LIMIT)
                cycles = AnimationCycleModel.decode(text)
                valid(cycles.isNotEmpty() && AnimationCycleModel.encode(cycles) == text)
            }
        }
    }
    return RevpTimelineAssets(cycles, camera, backgroundRow, foregroundRow)
}

private fun markerRow(text: String): Int {
    val row = text.toIntOrNull() ?: fail(ProjectIssue.DAMAGED)
    valid(row >= 0 && row.toString() == text)
    return row
}

// Android and the desktop JVM can choose different shortest representations for the same Float.
// Accept decimal and scientific notation, but no NaN, hex, type suffixes or silent underflow.
private val decimal = Regex("""-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?""")

private fun component(text: String): Float {
    valid(text.length <= COMPONENT_LENGTH && decimal.matches(text))
    val value = text.toFloatOrNull() ?: fail(ProjectIssue.DAMAGED)
    if (value == 0f) valid(text.takeWhile { it != 'E' && it != 'e' }.none { it in '1'..'9' })
    return value
}

internal fun checkCamera(keys: List<CameraKey>) {
    if (keys.size > AnimationCameraModel.MAX_KEYS || keys.any { it.time > AnimationCycleModel.MAX_TIME }) {
        fail(ProjectIssue.LIMIT)
    }
    valid(AnimationCameraModel.valid(keys))
}

/** Never use the forgiving legacy decoder here. It can remove invalid keys and reorder exposures. */
private fun readCamera(text: String): List<CameraKey> {
    val keys = mutableListOf<CameraKey>()
    for (record in text.splitToSequence(';')) {
        if (keys.size == AnimationCameraModel.MAX_KEYS) fail(ProjectIssue.LIMIT)
        val fields = record.split(',', limit = 6)
        valid(fields.size == 5)
        val time = fields.first().toIntOrNull() ?: fail(ProjectIssue.DAMAGED)
        valid(time.toString() == fields.first())
        keys.add(CameraKey(
            time, component(fields[1]), component(fields[2]), component(fields[3]), component(fields[4]),
        ))
    }
    valid(keys.isNotEmpty())
    checkCamera(keys)
    return keys
}
