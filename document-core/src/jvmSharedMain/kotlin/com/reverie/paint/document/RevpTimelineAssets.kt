// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AnimationAudioClips
import com.reverie.paint.model.AnimationCameraModel
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.model.AnimationMotionModel
import com.reverie.paint.model.CameraKey
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.SrtStoryboard
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject

// A camera record has a seven-digit time, four decimal floats and five delimiters.
private const val COMPONENT_LENGTH = 24
private const val CAMERA_RECORD_BYTES = 7 + 4 * COMPONENT_LENGTH + 5

/** The allowlist also bounds the ZIP directory and every uncompressed payload. */
internal enum class RevpTimelineAsset(val key: String, val maxBytes: Int) {
    AudioClips(AnimationAudioClips.ASSET, MAX_AUDIO_CLIPS * (MAX_AUDIO_NAME_BYTES + 80)),
    // Android writes one non-negative Int in decimal. Clearing a marker deletes its asset.
    Background("reverie.anim.bg", 10),
    Camera(AnimationCameraModel.ASSET_NAME, CAMERA_RECORD_BYTES * AnimationCameraModel.MAX_KEYS),
    // Two seven-digit endpoints and two-digit plays, including delimiters: 1000000,1000000,99;
    Cycles(AnimationCycleModel.ASSET_NAME, 19 * AnimationCycleModel.MAX_CYCLES),
    Foreground("reverie.anim.fg", 10),
    Script(SrtStoryboard.ASSET, SrtStoryboard.MAX_BYTES),
    ScriptFps(SrtStoryboard.ASSET + ".fps", 3),
    ScriptFrames(SrtStoryboard.ASSET + ".frames", 8 * SrtStoryboard.MAX_CUES),
    ScriptLayout(SrtStoryboard.ASSET + ".layout", SINGLE_FRAME.length),
    ScriptTrack(SrtStoryboard.ASSET + ".track", 10);

    val path = "assets/$key"
}

internal class RevpTimelineAssets(
    val cycles: List<AnimationCycle> = emptyList(), val camera: List<CameraKey> = emptyList(),
    val backgroundRow: Int? = null, val foregroundRow: Int? = null,
    val storyboard: RevpStoryboard? = null, val audio: RevpAudio? = null,
    val declared: Set<RevpTimelineAsset> = emptySet(),
    val motion: Map<String, List<LayerPose>> = emptyMap(),
) {
    val empty get() = declared.isEmpty() && audio == null && motion.isEmpty()
}

/** Use one declaration for meta.json and its ZIP entries, in Android's sorted resource order. */
internal fun RasterTimeline.revpAssets() = buildList {
    if (audio.isNotEmpty()) add(RevpTimelineAsset.AudioClips)
    if (backgroundLayer != null) add(RevpTimelineAsset.Background)
    if (camera.isNotEmpty()) add(RevpTimelineAsset.Camera)
    if (cycles.isNotEmpty()) add(RevpTimelineAsset.Cycles)
    if (foregroundLayer != null) add(RevpTimelineAsset.Foreground)
    storyboard?.let { script ->
        add(RevpTimelineAsset.Script)
        add(RevpTimelineAsset.ScriptFps)
        if (script.frames.isNotEmpty()) add(RevpTimelineAsset.ScriptFrames)
        if (script.singleFrame) add(RevpTimelineAsset.ScriptLayout)
        add(RevpTimelineAsset.ScriptTrack)
    }
}

internal fun ZipOutputStream.writeRevpAssets(
    timeline: RasterTimeline, indices: IntArray, motion: Map<String, List<LayerPose>>,
) {
    for (asset in timeline.revpAssets()) {
        val script = timeline.storyboard
        val bytes = when (asset) {
            RevpTimelineAsset.AudioClips -> AnimationAudioClips.encode(timeline.audio.map { it.clip })
            RevpTimelineAsset.Background -> indices[checkNotNull(timeline.backgroundLayer)].decimalBytes()
            RevpTimelineAsset.Camera -> AnimationCameraModel.encode(timeline.camera).encodeToByteArray()
            RevpTimelineAsset.Cycles -> AnimationCycleModel.encode(timeline.cycles).encodeToByteArray()
            RevpTimelineAsset.Foreground -> indices[checkNotNull(timeline.foregroundLayer)].decimalBytes()
            RevpTimelineAsset.Script -> SrtStoryboard.encode(checkNotNull(script).cues)
            RevpTimelineAsset.ScriptFps -> checkNotNull(script).fps.decimalBytes()
            RevpTimelineAsset.ScriptFrames -> SrtStoryboard.encodeFrameTimes(checkNotNull(script).frames)
            RevpTimelineAsset.ScriptLayout -> SINGLE_FRAME.encodeToByteArray()
            // A missing track key invites Android to guess by name. -1 explicitly leaves it unbound.
            RevpTimelineAsset.ScriptTrack -> (checkNotNull(script).layer?.let { indices[it] } ?: -1).decimalBytes()
        }
        metadata(asset.path, bytes, asset.maxBytes)
    }
    for ((name, keys) in motion) {
        metadata("assets/$name", AnimationMotionModel.encode(keys), AnimationMotionModel.MAX_BYTES)
    }
    writeAudioSources(timeline.audio)
}

private fun Int.decimalBytes() = toString().encodeToByteArray()

internal fun JSONObject.readRevpAssets(zip: ZipFile, allowAnimation: Boolean, maxLayers: Int): RevpTimelineAssets {
    if (!has("assets")) return RevpTimelineAssets()
    val names = optJSONArray("assets") ?: fail(ProjectIssue.DAMAGED)
    if (names.length() == 0) return RevpTimelineAssets()
    supported(allowAnimation && has("animation"))
    if (names.length() > RevpTimelineAsset.entries.size + MAX_AUDIO_CLIPS + maxLayers) fail(ProjectIssue.LIMIT)
    val declared = mutableSetOf<RevpTimelineAsset>()
    val motion = mutableListOf<String>()
    val sources = mutableListOf<String>()
    for (index in 0 until names.length()) {
        val name = names.opt(index) as? String ?: fail(ProjectIssue.DAMAGED)
        val asset = RevpTimelineAsset.entries.firstOrNull { it.key == name }
        when {
            asset != null -> valid(declared.add(asset))
            name.startsWith(AnimationMotionModel.PREFIX) -> motion.add(name)
            else -> sources.add(name)
        }
    }
    val data = declared.associateWith { zip.readEntry(it.path, it.maxBytes) }
    // Numeric assets are ASCII. A replacement character from malformed UTF-8 fails validation.
    fun text(asset: RevpTimelineAsset) = data[asset]?.decodeToString()
    val cycles = text(RevpTimelineAsset.Cycles)?.let { value ->
        if (value.count { it == ';' } >= AnimationCycleModel.MAX_CYCLES) fail(ProjectIssue.LIMIT)
        AnimationCycleModel.decode(value).also {
            valid(it.isNotEmpty() && AnimationCycleModel.encode(it) == value)
        }
    }.orEmpty()
    val audio = if (sources.isEmpty() && RevpTimelineAsset.AudioClips !in declared) null else {
        RevpAudio(zip, sources, data[RevpTimelineAsset.AudioClips])
    }
    return RevpTimelineAssets(
        cycles, text(RevpTimelineAsset.Camera)?.let(::readCamera).orEmpty(),
        text(RevpTimelineAsset.Background)?.assetInt(), text(RevpTimelineAsset.Foreground)?.assetInt(),
        data.readStoryboard(), audio, declared, zip.readRevpMotion(motion, maxLayers),
    )
}

internal fun String.assetInt(minimum: Int = 0): Int {
    val value = toIntOrNull() ?: fail(ProjectIssue.DAMAGED)
    valid(value >= minimum && value.toString() == this)
    return value
}

// Android and the desktop JVM can choose different shortest representations for the same Float.
// Accept decimal and scientific notation, but no NaN, hex, type suffixes or silent underflow.
private val decimal = Regex("""-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?""")

internal fun assetFloat(text: String): Float {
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
            time, assetFloat(fields[1]), assetFloat(fields[2]), assetFloat(fields[3]), assetFloat(fields[4]),
        ))
    }
    valid(keys.isNotEmpty())
    checkCamera(keys)
    return keys
}
