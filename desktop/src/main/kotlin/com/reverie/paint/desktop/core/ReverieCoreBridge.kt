// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.model.AnimationCameraModel
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.CameraKey
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.model.AnimationMotionModel
import com.reverie.paint.model.FramesToLayersOps
import com.reverie.paint.model.LayerComp
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.SelectionShape
import com.reverie.paint.model.SrtCue
import com.reverie.paint.model.SrtStoryboard
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.document.textItemKey
import com.reverie.paint.document.decodeLayerText
import com.reverie.paint.document.encodeLayerText
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerBlend
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.LayerStroke
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.ink.InkCodec
import com.reverie.paint.document.ink.InkCounts
import com.reverie.paint.document.ink.InkDrawing
import com.reverie.paint.document.ink.InkStroke
import com.reverie.paint.document.ink.InkTransforms
import com.reverie.paint.document.MAX_MANIFEST_BYTES
import com.reverie.paint.document.PanelMetadata
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.AudioClip
import com.reverie.paint.document.RasterAudioClip
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterStoryboard
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.document.isSavedSelectionName
import com.reverie.paint.document.isSelectionLabel
import java.util.concurrent.atomic.AtomicReference

typealias StoredSelectionInfo = com.reverie.paint.document.RasterSelection

data class LayerInfo @JvmOverloads constructor(
    val id: Long,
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
    /** Raw pixel (0, 0) for the color picker, separate from the project's remembered fill. */
    val paintedFillColor: Int? = null,
)

data class SelectionRect(
    val x: Int, val y: Int, val width: Int, val height: Int, val shape: SelectionShape = SelectionShape.Rectangle,
)

/** Layers are bottom-first. A revision identifies a committed edit, including after undo/redo. */
data class DocumentInfo(
    val width: Int,
    val height: Int,
    val layers: List<LayerInfo>,
    val active: Int,
    val revision: Long,
    val undoCount: Int,
    val redoCount: Int,
    val selection: SelectionRect? = null,
    val storedSelectionRevision: Long = 0L,
    val backgroundColor: Int? = null,
) {
    val planeCount get() = layers.size + layers.count { it.node.hasMask }
    val canUndo get() = undoCount > 0
    val canRedo get() = redoCount > 0
}

/**
 * Desktop raster backend. All calls, including snapshots, run on the same engine thread.
 * The native document owns its layers, open stroke and history. Pixel arrays are transfers only.
 */
object ReverieCoreBridge {
    const val MAX_SIDE = 8192
    const val MAX_TEXT_PIXELS = 16_777_216
    const val MAX_LAYERS = 128
    const val MAX_STORED_SELECTIONS = com.reverie.paint.document.MAX_STORED_SELECTIONS
    const val MAX_NAME_LENGTH = 1024
    const val MAX_BATCH = 256
    const val MAX_THUMBNAIL_SIDE = 512
    const val MAX_CANVAS_PREVIEW_SIDE = 1024

    /** Read on the engine thread. Native support can be sparse, so indices always use the full enum. */
    val BLEND_MODES: List<String> by lazy {
        val mask = blendModeMask()
        check(mask and 1 != 0) { "Normal RGB8 compositing unavailable" }
        LayerBlend.entries.filter { mask and (1 shl it.ordinal) != 0 }.map { it.id }
    }

    private external fun blendModeMask(): Int

    // Independent of the document engine. Only accessed from the AWT event thread.
    external fun openTablet(window: Long, protocol: Int = 0): Long
    external fun tabletBackends(token: Long): Int
    /** A positive reply writes the two screen-axis angles and optional eraser flag into [axes]. */
    external fun tabletPress(token: Long, request: Boolean, rootX: Int, rootY: Int, axes: FloatArray? = null): Float
    // Up to 64 entries (client x, client y, pressure, age in ms), then optional (tiltX, tiltY) pairs at 256.
    // A negative age is untimed. Tilt is measured in degrees. Optional eraser flags (0 or 1) start at 384.
    // The optional last block at 448 stores one clockwise barrel angle per event in degrees.
    external fun readTablet(token: Long, samples: FloatArray): Int
    external fun closeTablet(token: Long)

    external fun openTouch(window: Long): Long
    external fun readTouch(token: Long, samples: IntArray): Int
    external fun closeTouch(token: Long)

    const val ROUND = 0
    const val SOFT = 1
    const val PENCIL = 2
    const val ERASER = 3
    /** Preserve the portable brush coverage and subtract it from the destination alpha. */
    const val ERASE_TIP = 0x100
    const val LINE = 4
    const val RECT = 5
    const val ELLIPSE = 6
    const val POLYGON = 15
    const val SMUDGE = 16
    const val CALLIGRAPHY = 7
    const val SPRAY = 8
    const val PIGMENT = 9
    const val LINEAR_GRADIENT = 10
    const val RADIAL_GRADIENT = 11

    const val INVERT = 0
    const val GRAYSCALE = 1
    const val BLUR = 2

    private const val VISIBLE = 1 shl 8
    private const val LOCKED = 1 shl 9
    private const val ALPHA_LOCKED = 1 shl 10
    private const val BLEND_SHIFT = 11
    private const val COMP_MASK_OPACITY_SHIFT = 16 // Comp packets omit kind and depth.
    private const val KIND_SHIFT = 16
    private const val DEPTH_SHIFT = 20
    private const val ALPHA_SHIFT = 25
    private const val MASK = 1 shl 27
    private const val MASK_ENABLED = 1 shl 28
    private const val MASK_SELECTED = 1 shl 29
    private const val REFERENCE = 1 shl 30
    private const val BACKGROUND = 1 shl 31
    private const val LABEL_SHIFT = 32
    private const val MASK_LOCKED = 1L shl 36
    private const val HAS_TEXT = 1L shl 37
    private const val MASK_DEFAULT_BLACK = 1L shl 38
    private const val PASS_THROUGH = 1L shl 47
    private const val HAS_PANEL = 1L shl 48
    private const val MASK_TRANSPARENCY_SHIFT = 39 // Zero in older snapshots means opacity 255.

    private fun blendIndex(mode: String) = LayerBlend.fromId(mode)?.ordinal ?: -1

    private external fun configurePixelLimits(limits: IntArray): Boolean

    init {
        DesktopNativeLibrary.load(javaClass)
        check(configurePixelLimits(desktopRasterLimits.nativePixelLimits()))
    }

    /** Volume and file index of an entry on Windows, without following reparse points. */
    external fun windowsFileIdentity(path: String): IntArray?

    fun newDocument(
        width: Int,
        height: Int,
        background: Int = -1,
        layerName: String = "Layer 1",
        backgroundName: String = "Background",
    ): Boolean = create(width, height, background, layerName, backgroundName)

    private external fun create(
        width: Int, height: Int, background: Int, layerName: String, backgroundName: String,
    ): Boolean

    external fun setPigmentMixing(enabled: Boolean): Boolean

    external fun closeDocument()

    external fun hasKritaBrushes(): Boolean

    val presetNames: List<String> get() = DesktopNativeLibrary.presets

    /** Size, opacity, flow, angle and spacing. A failed selection preserves the active preset. */
    external fun loadKritaPreset(filename: String): FloatArray?

    /** Isolated 360 × 56 BGRA strip. Edits are empty or in the same order as loadKritaPreset. */
    external fun renderPresetPreview(filename: String, edits: FloatArray, dynamics: String): ByteArray?

    /** Both strip samplers accept size, opacity, flow, angle, spacing, then an optional 257-point pressure map. */
    external fun renderStampPreview(
        config: FloatArray, width: Int, height: Int, mask: ByteArray, surface: Long,
        scatter: Float, scatterBothAxes: Boolean,
        sizeMinimum: Float, opacityMinimum: Float, flowMinimum: Float, variation: FloatArray?,
    ): ByteArray?

    /** Original preset values and the edited options use Krita sensor IDs and normalized control points. */
    external fun presetDynamics(): String?
    external fun setPresetDynamics(config: String): Boolean

    external fun beginPresetStroke(
        x: Float, y: Float, pressure: Float, color: Int, size: Float, flow: Float,
        angle: Float, spacing: Float, erase: Boolean, copies: FloatArray,
        tiltX: Float = 0f, tiltY: Float = 0f, rotation: Float = 0f,
    ): Boolean

    /** 0 = circle, 1 = rectangle, 2 = Gaussian. Subsequent samples use the usual stroke API. */
    external fun beginKritaStroke(
        x: Float, y: Float, pressure: Float, color: Int, size: Float, kind: Int, ratio: Float, hardness: Float,
        spacing: Float, angle: Float, erase: Boolean, copies: FloatArray,
    ): Boolean

    /** Replaces the current document only after every layer and its straight ARGB pixels validate. */
    fun replaceDocument(
        width: Int,
        height: Int,
        layers: List<LayerInfo>,
        pixels: Array<IntArray>,
        active: Int,
        masks: Array<IntArray?>? = null,
        selections: List<StoredSelectionInfo> = emptyList(),
        selectionMasks: Array<ByteArray> = emptyArray(),
        vector: DesktopInkLayers? = null,
    ): Boolean = uploadDocument(width, height, layers, pixels, active, masks, selections, selectionMasks, false, vector)

    private val timelineOwner = AtomicReference<Thread?>(null)
    private val audioBridge = TimelineAudioBridge(::readAudioManifest, ::readAudioSource)

    /** Use synchronously on the engine thread. The live editor and its history remain untouched. */
    fun withTimelineRenderer(
        width: Int,
        height: Int,
        layers: List<LayerInfo>,
        pixels: Array<IntArray>,
        active: Int,
        masks: Array<IntArray?>,
        block: () -> Unit,
    ): Boolean = withTimelineRenderer(width, height, layers, pixels, active, masks, emptyMap(), block = block)

    fun withTimelineRenderer(
        width: Int, height: Int, layers: List<LayerInfo>, pixels: Array<IntArray>, active: Int,
        masks: Array<IntArray?>, motion: Map<Int, List<LayerPose>>,
        vector: DesktopInkLayers? = null, block: () -> Unit,
    ): Boolean = withStagedTimeline {
        if (!uploadDocument(width, height, layers, pixels, active, masks, emptyList(), emptyArray(), true, vector)) {
            return@withStagedTimeline false
        }
        if (!stageMotion(motion, layers.size)) return@withStagedTimeline false
        block()
        true
    }

    /** Retain the existing drawing and undo queue until the complete archive has been checked and closed. */
    fun replaceTimeline(
        width: Int, height: Int, layers: List<LayerInfo>, pixels: Array<IntArray>, active: Int,
        masks: Array<IntArray?>, selections: List<StoredSelectionInfo>, selectionMasks: Array<ByteArray>,
        timeline: RasterTimeline, read: (RasterKeyframe) -> IntArray, beforeInstall: () -> Unit = {},
    ): Boolean = replaceTimeline(
        width, height, layers, pixels, active, masks, selections, selectionMasks, timeline, read, null, beforeInstall,
    )

    internal fun replaceTimeline(
        width: Int, height: Int, layers: List<LayerInfo>, pixels: Array<IntArray>, active: Int,
        masks: Array<IntArray?>, selections: List<StoredSelectionInfo>, selectionMasks: Array<ByteArray>,
        timeline: RasterTimeline, read: (RasterKeyframe) -> IntArray,
        vector: DesktopInkLayers?, beforeInstall: () -> Unit,
    ): Boolean = withStagedTimeline {
        if (timeline.backgroundLayer?.let { it !in layers.indices } == true ||
            timeline.foregroundLayer?.let { it !in layers.indices } == true
        ) return@withStagedTimeline false
        val cycles = cyclePacket(timeline.cycles) ?: return@withStagedTimeline false
        val camera = cameraPacket(timeline.camera) ?: return@withStagedTimeline false
        val board = timeline.storyboard
        if (board != null && (!board.valid() ||
                board.layer != null && timeline.tracks.none { it.layer == board.layer })
        ) return@withStagedTimeline false
        val audio = audioBridge.freeze(timeline.audio) ?: return@withStagedTimeline false
        val mapping = board?.packet(timeline)
        val script = board?.let { SrtStoryboard.encode(it.cues).decodeToString() }
        if (!uploadDocument(width, height, layers, pixels, active, masks, selections, selectionMasks, true, vector)) {
            return@withStagedTimeline false
        }
        if (!stageMotion(timeline.motion, layers.size)) return@withStagedTimeline false
        for (track in timeline.tracks) for (key in track.frames) {
            if (!stageTimelineKey(track.layer, key.time, key.tag, track.lastHold, track.onion, read(key))) {
                return@withStagedTimeline false
            }
        }
        beforeInstall()
        installTimeline(
            timeline.fps, timeline.first, timeline.last, timeline.current, timeline.customRange, cycles, camera,
            timeline.backgroundLayer ?: -1, timeline.foregroundLayer ?: -1,
            mapping, script, audioBridge.manifest(audio), Array(audio.size) { audio[it].source.copyBytes() },
        ).also { ok -> if (ok && audio.isNotEmpty()) audioBridge.remember(metadata()[3], audio) }
    }

    private fun withStagedTimeline(block: () -> Boolean): Boolean {
        if (!timelineOwner.compareAndSet(null, Thread.currentThread())) return false
        try {
            return block()
        } finally {
            try {
                releaseTimeline()
            } finally {
                timelineOwner.set(null)
            }
        }
    }

    /** Read one immutable header and per-track index. No bitmap data crosses JNI during a seek. */
    fun timeline(): RasterTimeline? {
        val raw = checkNotNull(timelineData())
        if (raw.isEmpty()) {
            motionCache = emptyMap()
            return null
        }
        // The inclusive cycle triples precede the layer and key records in the same snapshot.
        var offset = 6
        val cycles = List(raw[5]) { AnimationCycle(raw[offset++], raw[offset++], raw[offset++]) }
        val camera = List(raw[offset++]) {
            CameraKey(
                raw[offset++], Float.fromBits(raw[offset++]), Float.fromBits(raw[offset++]),
                Float.fromBits(raw[offset++]), Float.fromBits(raw[offset++]),
            )
        }
        val motionCount = raw[offset++]
        val motion = motionSnapshot(raw, offset, motionCount)
        offset += motionCount * 5
        val background = raw[offset++].takeIf { it >= 0 }
        val foreground = raw[offset++].takeIf { it >= 0 }
        val count = raw[offset++]
        val board = if (count == 0) null else {
            val revision = (raw[offset++].toLong() shl 32) or (raw[offset++].toLong() and 0xffffffffL)
            val layer = raw[offset++].takeIf { it >= 0 }
            val fps = raw[offset++]
            val single = raw[offset++] == 1
            val times = List(raw[offset++]) { raw[offset++] }
            val cues = storyboardCues(revision)
            check(cues.size == count)
            RasterStoryboard(cues, times, fps, layer, single)
        }
        val stamp = (raw[offset++].toLong() shl 32) or (raw[offset++].toLong() and 0xffffffffL)
        val audio = audioBridge.read(stamp)
        val tracks = buildList {
            while (offset < raw.size) {
                val layer = raw[offset++]
                val hold = raw[offset++]
                val onion = raw[offset++] != 0
                val count = raw[offset++]
                val keys = List(count) { RasterKeyframe(raw[offset++], tag = raw[offset++]) }
                add(RasterTrack(layer, keys, hold, onion))
            }
        }
        return RasterTimeline(
            raw[0], raw[1], raw[2], raw[3], tracks, customRange = raw[4] != 0, cycles = cycles, camera = camera,
            backgroundLayer = background, foregroundLayer = foreground, storyboard = board, audio = audio, motion = motion,
        )
    }

    /** The motion revision follows its immutable asset across strokes, reordering and undo. */
    private var motionCache: Map<Long, Pair<Long, List<LayerPose>>> = emptyMap()

    private fun motionSnapshot(raw: IntArray, start: Int, count: Int): Map<Int, List<LayerPose>> {
        if (count == 0) {
            motionCache = emptyMap()
            return emptyMap()
        }
        val next = mutableMapOf<Long, Pair<Long, List<LayerPose>>>()
        var offset = start
        fun readLong() = (raw[offset++].toLong() shl 32) or (raw[offset++].toLong() and 0xffffffffL)
        val snapshot = buildMap {
            repeat(count) {
                val index = raw[offset++]
                val revision = readLong()
                val id = readLong()
                val entry = motionCache[id]?.takeIf { it.first == revision } ?: run {
                    val bytes = checkNotNull(readTimelineMotion(index, id, revision))
                    val keys = AnimationMotionModel.decode(bytes)
                    check(keys.isNotEmpty())
                    revision to java.util.Collections.unmodifiableList(keys)
                }
                next[id] = entry
                put(index, entry.second)
            }
        }
        motionCache = next
        return snapshot
    }

    private fun stageMotion(motion: Map<Int, List<LayerPose>>, layers: Int): Boolean {
        var remaining = AnimationMotionModel.MAX_TOTAL_KEYS
        for ((index, keys) in motion) {
            if (index !in 0 until layers || keys.isEmpty() || keys.size > remaining ||
                !AnimationMotionModel.valid(keys)
            ) return false
            val data = AnimationMotionModel.encode(keys)
            if (!stageTimelineMotion(index, data, java.util.UUID.randomUUID().toString())) return false
            remaining -= keys.size
        }
        return true
    }

    /** An empty list explicitly removes this layer's motion. Existing persistent IDs are never replaced. */
    fun setTimelineMotion(revision: Long, layerId: Long, keys: List<LayerPose>): Boolean {
        if (!AnimationMotionModel.valid(keys)) return false
        val bytes = AnimationMotionModel.encode(keys)
        return writeTimelineMotion(revision, layerId, bytes, java.util.UUID.randomUUID().toString())
    }

    fun renderMotionPreview(
        revision: Long, layerId: Long, pose: LayerPose?, argb: IntArray, width: Int, height: Int,
    ): Boolean {
        if (pose != null && !pose.valid()) return false
        val bytes = if (pose == null) ByteArray(0) else AnimationMotionModel.encode(listOf(pose))
        return previewTimelineMotion(revision, layerId, bytes, argb, width, height)
    }

    fun motionCenter(layerId: Long): Point2D? {
        val bounds = motionBounds(layerId) ?: return null
        return Point2D(bounds[0] + bounds[2] / 2f, bounds[1] + bounds[3] / 2f)
    }

    private external fun stageTimelineMotion(index: Int, data: ByteArray, uuid: String): Boolean
    private external fun readTimelineMotion(index: Int, layerId: Long, revision: Long): ByteArray?
    private external fun writeTimelineMotion(
        revision: Long, layerId: Long, data: ByteArray, uuid: String,
    ): Boolean
    private external fun previewTimelineMotion(
        revision: Long, layerId: Long, data: ByteArray, argb: IntArray, width: Int, height: Int,
    ): Boolean
    private external fun motionBounds(layerId: Long): IntArray?

    private fun cyclePacket(cycles: List<AnimationCycle>): IntArray? {
        if (cycles.size > AnimationCycleModel.MAX_CYCLES) return null
        val data = IntArray(cycles.size * 3)
        var offset = 0
        for (cycle in cycles) {
            data[offset++] = cycle.startFrame
            data[offset++] = cycle.endFrame
            data[offset++] = cycle.plays
        }
        return data
    }

    fun setTimelineCycles(revision: Long, cycles: List<AnimationCycle>): Boolean {
        val data = cyclePacket(cycles) ?: return false
        return writeTimelineCycles(revision, data)
    }

    private fun cameraPacket(keys: List<CameraKey>): IntArray? {
        if (!AnimationCameraModel.valid(keys)) return null
        val data = IntArray(keys.size * 5)
        var offset = 0
        for (key in keys) {
            data[offset++] = key.time
            data[offset++] = key.tx.toBits()
            data[offset++] = key.ty.toBits()
            data[offset++] = key.scale.toBits()
            data[offset++] = key.rotDeg.toBits()
        }
        return data
    }

    fun setTimelineCamera(revision: Long, keys: List<CameraKey>): Boolean {
        val data = cameraPacket(keys) ?: return false
        return writeTimelineCamera(revision, data)
    }

    private fun RasterStoryboard.packet(timeline: RasterTimeline): IntArray {
        // Single-frame times follow their live drawing keys. Timed SRT uses the original frame grid.
        val times = if (singleFrame) frames else shots(timeline).flatMap { listOf(it.start, it.endExclusive) }
        return IntArray(4 + times.size).also { data ->
            data[0] = layer ?: -1
            data[1] = fps
            data[2] = if (singleFrame) 1 else 0
            data[3] = cues.size
            times.forEachIndexed { index, time -> data[index + 4] = time }
        }
    }

    // Engine thread only. The script revision follows history, independent of the playhead and drawing edits.
    private var scriptCache: Pair<Long, List<SrtCue>>? = null

    private fun storyboardCues(revision: Long): List<SrtCue> {
        scriptCache?.takeIf { it.first == revision }?.let { return it.second }
        val text = checkNotNull(storyboardScript(revision))
        val cues = java.util.Collections.unmodifiableList(SrtStoryboard.parseStored(text))
        scriptCache = revision to cues
        return cues
    }

    fun importStoryboard(revision: Long, name: String, cues: List<SrtCue>): Boolean {
        val fps = timeline()?.fps ?: 12
        if (name.isBlank() || !RasterStoryboard(cues, emptyList(), fps, null, true).valid()) return false
        return writeStoryboard(revision, 1, -1, SrtStoryboard.encode(cues).decodeToString(), cues.size, name)
    }

    fun editCaption(revision: Long, index: Int, text: String, splitRight: String? = null): Boolean {
        val board = timeline()?.storyboard ?: return false
        if (board.layer == null || index !in board.visibleIndices) return false
        val cues = if (splitRight == null) {
            SrtStoryboard.replaceCue(board.cues, index, text)
        } else {
            SrtStoryboard.splitCue(board.cues, index, text, splitRight)
        } ?: return false
        if (!board.copy(cues = cues, frames = emptyList()).valid()) return false
        val script = SrtStoryboard.encode(cues).decodeToString()
        return writeStoryboard(revision, if (splitRight == null) 2 else 3, index, script, cues.size, null)
    }

    fun removeCaption(revision: Long, index: Int): Boolean = writeStoryboard(revision, 4, index, null, 0, null)
    fun clearStoryboard(revision: Long): Boolean = writeStoryboard(revision, 0, -1, null, 0, null)

    fun setTimelineAudio(revision: Long, clips: List<AudioClip>): Boolean {
        val original = timeline()?.audio ?: return false
        val (slots, next) = audioBridge.retain(original, clips) ?: return false
        if (original == next) return false
        return publishAudio(revision, next, slots, emptyArray())
    }

    fun addTimelineAudio(revision: Long, clip: RasterAudioClip): Boolean {
        val original = timeline()?.audio ?: return false
        val next = audioBridge.freeze(original + clip) ?: return false
        return publishAudio(revision, next, IntArray(original.size) { it }, arrayOf(clip.source.copyBytes()))
    }

    private fun publishAudio(
        revision: Long, next: List<RasterAudioClip>, slots: IntArray, added: Array<ByteArray>,
    ): Boolean {
        if (!writeTimelineAudio(revision, audioBridge.manifest(next), slots, added)) return false
        if (next.isNotEmpty()) audioBridge.remember(metadata()[3], next)
        return true
    }

    private external fun readAudioManifest(stamp: Long): String?
    private external fun readAudioSource(stamp: Long, index: Int): ByteArray?
    private external fun writeTimelineAudio(
        revision: Long, manifest: String?, retained: IntArray, added: Array<ByteArray>,
    ): Boolean

    private external fun storyboardScript(revision: Long): String?
    private external fun writeStoryboard(
        revision: Long, action: Int, index: Int, script: String?, count: Int, name: String?,
    ): Boolean
    private external fun timelineData(): IntArray?
    private external fun stageTimelineKey(
        layer: Int, time: Int, tag: Int, hold: Int, onion: Boolean, argb: IntArray,
    ): Boolean
    private external fun installTimeline(
        fps: Int, first: Int, last: Int, current: Int, custom: Boolean, cycles: IntArray, camera: IntArray,
        background: Int, foreground: Int, board: IntArray?, script: String?,
        manifest: String?, sources: Array<ByteArray>,
    ): Boolean
    private external fun writeTimelineCycles(revision: Long, data: IntArray): Boolean
    private external fun writeTimelineCamera(revision: Long, data: IntArray): Boolean
    external fun readTimelineKey(layer: Int, time: Int, argb: IntArray): Boolean

    /**
     * Exact raw raster key for the exposure sheet and Shift & Trace, with the full canvas as its bounds.
     * Returns -1 on failure, 0 for a blank source (buffer untouched), 1 for sampled straight ARGB.
     * The output may be smaller than the canvas. A faint mark still counts even if resampling erases it.
     */
    external fun renderTimelineKeyPreview(
        revision: Long, layerId: Long, time: Int, argb: IntArray, width: Int, height: Int,
    ): Int

    external fun setAutoKeyframes(enabled: Boolean): Boolean
    external fun setTimelineStatic(revision: Long, layerId: Long, foreground: Boolean, enabled: Boolean): Boolean
    external fun beginTimelineMedia(revision: Long, layerId: Long, start: Int, fps: Int): Int
    external fun stageTimelineMedia(argb: IntArray): Boolean
    external fun commitTimelineMedia(count: Int): Boolean
    external fun discardTimelineMedia()
    external fun seekTimeline(time: Int): Boolean
    external fun deleteExposure(revision: Long, layerId: Long): Boolean
    external fun editTimeline(revision: Long, layerId: Long, action: Int, time: Int, value: Int): Boolean
    external fun hasTimelineClipboard(): Boolean
    external fun editTimelineKeys(revision: Long, layerId: Long, action: Int, times: IntArray, value: Int): Boolean
    external fun setTimelineSettings(revision: Long, fps: Int, first: Int, last: Int, custom: Boolean): Boolean
    /** An automatic target (-1) splits adjacent keys, or uses the midpoint of a gap. Never replaces a key. */
    external fun generateInbetween(
        revision: Long, layerId: Long, timeA: Int, timeB: Int, targetTime: Int = -1,
        t: Float = .5f, strokeColor: Int = -0x1000000,
    ): Boolean

    /** Returns the number of filled regions, zero for no match and -1 for a rejected edit. */
    external fun animationPropagateColor(revision: Long, layerId: Long, fromTime: Int, toTime: Int): Int
    external fun renderTimelineAt(time: Int, argb: IntArray, width: Int, height: Int): Boolean

    /** Exclude only protected paper. Ordinary drawings and pinned tracks keep their original visibility. */
    fun renderTimelineAt(time: Int, argb: IntArray, width: Int, height: Int, hideBackground: Boolean): Boolean =
        if (hideBackground) renderTimelineWithoutPaper(time, argb, width, height)
        else renderTimelineAt(time, argb, width, height)

    private external fun renderTimelineWithoutPaper(time: Int, argb: IntArray, width: Int, height: Int): Boolean
    external fun captureDocument(argb: IntArray, width: Int, height: Int): Boolean

    /** Atomically replace full paint planes and project the entire stack as straight ARGB. */
    fun renderTimelineFrame(
        indices: IntArray, updates: Array<IntArray>, argb: IntArray, width: Int, height: Int, time: Int = 0,
    ): Boolean = timelineOwner.get() === Thread.currentThread() &&
        renderTimelineRows(indices, updates, argb, width, height, time)

    private external fun renderTimelineRows(
        indices: IntArray, updates: Array<IntArray>, argb: IntArray, width: Int, height: Int, time: Int,
    ): Boolean
    private external fun releaseTimeline()

    private fun uploadDocument(
        width: Int,
        height: Int,
        layers: List<LayerInfo>,
        pixels: Array<IntArray>,
        active: Int,
        masks: Array<IntArray?>?,
        selections: List<StoredSelectionInfo>,
        selectionMasks: Array<ByteArray>,
        timeline: Boolean,
        vector: DesktopInkLayers?,
    ): Boolean {
        if (selections.size > MAX_STORED_SELECTIONS || selectionMasks.size != selections.size) return false
        for (item in selections) {
            if (item.hostIndex?.let { it !in layers.indices } == true) return false
            if (!isSelectionLabel(item.id, MAX_NAME_LENGTH) || !isSavedSelectionName(item.name, MAX_NAME_LENGTH)) {
                return false
            }
        }
        if (layers.size !in 1..MAX_LAYERS || layers.size != pixels.size || active !in layers.indices) return false
        val ink = vector ?: DesktopInkLayers(layers.size)
        if (ink.blocks.size != layers.size ||
            layers.indices.any { layers[it].node.vector != ink.blocks[it].isNotEmpty() }
        ) return false
        val flags = LongArray(layers.size) { index ->
            val layer = layers[index]
            val mode = blendIndex(layer.blendMode)
            layer.node.generatorColor?.let { color ->
                if (layer.node.kind != LayerKind.Pattern || layer.node.argument != LayerNode.SINGLE_PIXEL_TILE ||
                    pixels[index].singleOrNull() != color
                ) return false
            }
            if (layer.uuid?.let { it.isBlank() || it.length > MAX_NAME_LENGTH } == true) return false
            layer.node.maskUuid?.let { id ->
                if (!layer.node.hasMask || id.isBlank() || id.length > MAX_NAME_LENGTH) return false
            }
            if (layer.node.mapping?.let { !layer.node.adjustment || it.filter.encode() != layer.node.argument } == true) {
                return false
            }
            if (layer.node.depth !in 0..LayerNode.MAX_DEPTH || layer.opacity !in 0..255 || mode < 0) return false
            if ((layer.node.passThrough || layer.node.panelJson != null) && !layer.node.group) return false
            if (layer.node.stroke != null && (!layer.node.paint || layer.isBackground || layer.node.hasText)) {
                return false
            }
            if (layer.node.hasMask && !layer.node.supportsTransparencyMask) return false
            if (layer.colorLabel !in 0..8 || layer.node.maskOpacity !in 0..255) return false
            if (!layer.node.hasMask &&
                (layer.node.maskLocked || layer.node.maskDefaultBlack || layer.node.maskOpacity != 255 ||
                    layer.node.maskName.isNotEmpty())
            ) return false
            if (layer.node.maskName.isNotEmpty() && !isSelectionLabel(layer.node.maskName, MAX_NAME_LENGTH)) return false
            val attributes = layer.opacity or
                (if (layer.visible) VISIBLE else 0) or (if (layer.locked) LOCKED else 0) or
                (if (layer.alphaLocked) ALPHA_LOCKED else 0) or (mode shl BLEND_SHIFT) or
                (layer.node.kind.code shl KIND_SHIFT) or (layer.node.depth shl DEPTH_SHIFT) or
                (layer.node.alpha.code shl ALPHA_SHIFT) or (if (layer.node.hasMask) MASK else 0) or
                (if (layer.node.maskEnabled == true) MASK_ENABLED else 0) or
                (if (layer.node.maskSelected) MASK_SELECTED else 0) or
                (if (layer.isReference) REFERENCE else 0) or (if (layer.isBackground) BACKGROUND else 0)
            (attributes.toLong() and 0xffff_ffffL) or (layer.colorLabel.toLong() shl LABEL_SHIFT) or
                (if (layer.node.maskLocked) MASK_LOCKED else 0L) or
                (if (layer.node.passThrough) PASS_THROUGH else 0L) or
                (if (layer.node.maskDefaultBlack) MASK_DEFAULT_BLACK else 0L) or
                ((255L - layer.node.maskOpacity) shl MASK_TRANSPARENCY_SHIFT)
        }
        val textLayers = try {
            if (layers.any { it.node.panelJson != null }) {
                PanelMetadata.validateGroups(layers.mapNotNull { it.node.panelJson })
            }
            val ids = mutableSetOf<String>()
            Array(layers.size) { index ->
                val layer = layers[index]
                val items = layer.node.textItems
                if (items.isNotEmpty() && (!layer.node.paint || layer.isBackground)) return false
                if (items.any { !ids.add(it.textItemKey()) }) return false
                encodeLayerText(items)
            }
        } catch (_: IllegalArgumentException) {
            return false
        }
        return uploadLayerTree(
            width, height, Array(layers.size) { layers[it].name }, flags, pixels, active,
            IntArray(layers.size) { layers[it].node.argument }, masks,
            if (layers.none { it.node.mapping != null }) null else Array(layers.size) {
                layers[it].node.mapping?.packet()
            },
            Array(selections.size * 2) { i ->
                val item = selections[i / 2]
                if (i % 2 == 0) item.id else item.name
            },
            selectionMasks,
            Array(2 * layers.size) { slot ->
                val layer = layers[slot / 2]
                if (slot % 2 == 1) layer.node.maskUuid.orEmpty()
                else layer.uuid ?: if (layer.isReference) java.util.UUID.randomUUID().toString() else ""
            },
            Array(layers.size) { layers[it].node.maskName }, textLayers,
            Array(layers.size) { layers[it].node.panelJson.orEmpty() },
            LongArray(layers.size) { layers[it].node.stroke?.packet() ?: 0L },
            IntArray(selections.size) { selections[it].hostIndex ?: -1 }, ink.blocks, ink.totals, timeline,
        )
    }

    private external fun uploadLayerTree(
        width: Int, height: Int, names: Array<String>, flags: LongArray, pixels: Array<IntArray>, active: Int,
        arguments: IntArray, masks: Array<IntArray?>?, mappings: Array<IntArray?>?,
        selectionLabels: Array<String>, selectionMasks: Array<ByteArray>, uuids: Array<String>,
        maskNames: Array<String>, textLayers: Array<String>, groups: Array<String>, strokeStyles: LongArray,
        selectionHosts: IntArray, inks: Array<ByteArray>, inkTotals: IntArray, timeline: Boolean,
    ): Boolean

    /** A drag preview needs only the mask geometry, never the layer names or adjustment curves. */
    internal fun displayedSelection(): SelectionRect? = selectionRect(metadata())

    private fun selectionRect(data: LongArray): SelectionRect? {
        return if (data[8] > 0) {
            val xy = selectionOutline()
            val shape = when {
                xy == null -> SelectionShape.Rectangle
                xy.isEmpty() -> SelectionShape.Ellipse
                xy[0] < 0 -> SelectionShape.Compound(xy.asList().subList(2, xy.size))
                else -> SelectionShape.Lasso(xy.asList())
            }
            SelectionRect(data[6].toInt(), data[7].toInt(), data[8].toInt(), data[9].toInt(), shape)
        } else null
    }

    // A plain paint row has no style (zero). Color alone, including transparent black, is never a sentinel.
    private fun LayerStroke.packet(): Long = (color.toLong() and 0xffff_ffffL) or (size.toLong() shl 32) or
        (position.toLong() shl 40) or (opacity.toLong() shl 48)

    private fun unpackStroke(packet: Long) = LayerStroke(
        (packet ushr 32).toInt() and 255, packet.toInt(),
        (packet ushr 40).toInt() and 255, (packet ushr 48).toInt() and 255,
    )

    fun setLayerStroke(revision: Long, layerId: Long, stroke: LayerStroke): Boolean =
        updateStrokeStyle(revision, layerId, stroke.packet(), false)

    fun beginStrokeStyleTiles(revision: Long, layerId: Long, stroke: LayerStroke): Boolean =
        updateStrokeStyle(revision, layerId, stroke.packet(), true)

    private external fun updateStrokeStyle(revision: Long, layerId: Long, packet: Long, preview: Boolean): Boolean

    fun info(): DocumentInfo {
        val data = metadata()
        val selection = selectionRect(data)
        var backgroundColor: Int? = null
        val layers = List((data.size - 11) / 3) { index ->
            val attributes = data[11 + index * 3]
            val flags = attributes.toInt()
            val payload = data[12 + index * 3]
            val value = payload.toInt()
            val kind = LayerKind.entries.single { it.code == ((flags ushr KIND_SHIFT) and 15) }
            val styled = kind == LayerKind.Paint && flags and BACKGROUND == 0 && payload != 0L
            // Keep derived paper colors and stroke packets out of the zero paint argument.
            val argument = if (flags and BACKGROUND != 0) {
                backgroundColor = value.takeIf { it ushr 24 == 255 }
                0
            } else if (styled) 0 else value
            val mapping = if (kind == LayerKind.Adjustment) {
                val filter = checkNotNull(LayerAdjustment.decode(argument))
                if (filter.needsMapping) checkNotNull(LayerMapping.decode(filter, layerControls(index))) else null
            } else null
            LayerInfo(
                data[10 + index * 3], layerName(index), flags and VISIBLE != 0,
                flags and 255, flags and LOCKED != 0,
                LayerBlend.entries[(flags ushr BLEND_SHIFT) and 31].id, flags and ALPHA_LOCKED != 0,
                LayerNode(
                    kind, (flags ushr DEPTH_SHIFT) and 31, argument,
                    LayerAlpha.entries.single { it.code == ((flags ushr ALPHA_SHIFT) and 3) },
                    maskEnabled = if (flags and MASK != 0) flags and MASK_ENABLED != 0 else null,
                    maskSelected = flags and MASK_SELECTED != 0, mapping = mapping,
                    maskLocked = attributes and MASK_LOCKED != 0L,
                    passThrough = attributes and PASS_THROUGH != 0L,
                    panelJson = if (attributes and HAS_PANEL != 0L) checkNotNull(layerPayload(index, true)) else null,
                    stroke = if (styled) unpackStroke(payload) else null,
                    maskDefaultBlack = attributes and MASK_DEFAULT_BLACK != 0L,
                    maskOpacity = 255 - ((attributes ushr MASK_TRANSPARENCY_SHIFT).toInt() and 255),
                    maskName = if (flags and MASK != 0) layerMaskName(index) else "",
                    maskUuid = if (flags and MASK != 0) nodeUuid(index, true) else null,
                    generatorColor = if (kind == LayerKind.Pattern && argument == LayerNode.SINGLE_PIXEL_TILE) {
                        checkNotNull(fillLayerPattern(index)).single()
                    } else null,
                    textItems = if (attributes and HAS_TEXT != 0L) {
                        decodeLayerText(checkNotNull(layerPayload(index, false)))
                    } else emptyList(),
                ),
                flags and REFERENCE != 0, flags and BACKGROUND != 0, nodeUuid(index, false),
                (attributes ushr LABEL_SHIFT).toInt() and 15,
                if (kind == LayerKind.PaintedFill) (payload ushr 32).toInt() else null,
            )
        }
        return DocumentInfo(
            data[0].toInt(), data[1].toInt(), layers, data[2].toInt(), data[3],
            data[4].toInt(), data[5].toInt(), selection, data.last(), backgroundColor,
        )
    }

    fun editBranches(
        anchor: Int, indices: IntArray, action: NodeAction, aboveGroup: Boolean = false, name: String = "",
    ) = changeBranches(anchor, indices, action.code, aboveGroup, name)

    private external fun changeBranches(
        anchor: Int, indices: IntArray, action: Int, aboveGroup: Boolean, name: String,
    ): Boolean

    // The table is computed once per edit or restore. Only controls flow back into UI snapshots and ORA.
    private fun LayerMapping.packet(): IntArray = table() + controls()

    fun editNode(
        index: Int, action: NodeAction, value: Int = 0, name: String = "", mapping: LayerMapping? = null,
    ) = (action != NodeAction.RenameMask || isSelectionLabel(name, MAX_NAME_LENGTH)) &&
        (action != NodeAction.SetMaskOpacity || value in 0..255) &&
        (mapping == null || mapping.filter.encode() == value) &&
        changeNode(index, action.code, value, name, mapping?.packet())

    private external fun layerControls(index: Int): IntArray
    external fun setFillLayerPattern(index: Int, width: Int, height: Int, pixels: IntArray): Boolean
    external fun fillLayerPattern(index: Int): IntArray?

    private external fun changeNode(index: Int, action: Int, value: Int, name: String, mapping: IntArray?): Boolean

    private external fun metadata(): LongArray
    private external fun layerName(index: Int): String
    private external fun layerMaskName(index: Int): String
    private external fun nodeUuid(index: Int, mask: Boolean): String?
    private external fun bindLayerUuids(revision: Long, uuids: Array<String>): Boolean
    private external fun commitLayerComp(revision: Long, states: IntArray): Boolean
    private external fun exportLayerComp(revision: Long, states: IntArray, pixels: IntArray): Boolean
    private external fun layerCompPreview(width: Int, height: Int, revision: Long, states: IntArray): ByteArray?

    /** Assign persistent identities only when a comp needs them, including the same rows in undo/redo. */
    fun ensureLayerUuids() {
        val data = metadata()
        val count = (data.size - 11) / 3
        if (count == 0) return
        // Same host/mask slot ordering as uploadLayerTree. Keep absent masks unbound.
        val ids = Array(2 * count) { slot ->
            val index = slot / 2
            val mask = slot % 2 == 1
            if (mask && data[11 + 3 * index].toInt() and MASK == 0) ""
            else nodeUuid(index, mask) ?: java.util.UUID.randomUUID().toString()
        }
        check(bindLayerUuids(data[3], ids))
    }

    /** Match Android's UUID lookup. A later addition is hidden, a wholly unrelated snapshot is rejected. */
    private fun layerCompStates(comp: LayerComp, data: LongArray): IntArray? {
        val states = IntArray((data.size - 11) / 3)
        var matched = false
        for (index in states.indices) {
            val attributes = data[11 + 3 * index]
            val flags = attributes.toInt()
            val layer = comp.layers[nodeUuid(index, false) ?: return null]
            if (layer != null) matched = true
            val style = layer?.style
            val props = if (style == null || flags and BACKGROUND != 0) {
                flags and (255 or (31 shl BLEND_SHIFT))
            } else {
                val blend = blendIndex(style.blend)
                if (blend < 0 || style.opacity !in 0..255) return null
                style.opacity or (blend shl BLEND_SHIFT)
            }
            states[index] = if (layer?.visible == true) props or VISIBLE else props
            if (flags and MASK == 0) continue
            // An older unbound mask keeps its appearance. A bound mask added later is hidden.
            val maskId = nodeUuid(index, true) ?: continue
            val mask = comp.layers[maskId]
            if (mask != null) matched = true
            val maskStyle = mask?.style
            if (maskStyle != null && (maskStyle.blend != "normal" || maskStyle.opacity !in 0..255)) return null
            val opacity = maskStyle?.opacity ?: (255 - ((attributes ushr MASK_TRANSPARENCY_SHIFT).toInt() and 255))
            states[index] = states[index] or MASK or (opacity shl COMP_MASK_OPACITY_SHIFT) or
                (if (mask?.visible == true) MASK_ENABLED else 0)
        }
        return states.takeIf { matched }
    }

    fun applyLayerComp(comp: LayerComp): Boolean {
        val data = metadata()
        return commitLayerComp(data[3], layerCompStates(comp, data) ?: return false)
    }

    /** Full-resolution straight ARGB, with the same canvas extent and channel order as [render]. */
    fun renderLayerComp(comp: LayerComp, pixels: IntArray): Boolean {
        val data = metadata()
        return exportLayerComp(data[3], layerCompStates(comp, data) ?: return false, pixels)
    }

    /** Render from a detached document, leaving the live frame and history untouched. */
    fun renderLayerCompPreview(width: Int, height: Int, comp: LayerComp): ByteArray? {
        val data = metadata()
        return layerCompPreview(width, height, data[3], layerCompStates(comp, data) ?: return null)
    }

    private external fun markReference(id: Long, enabled: Boolean, uuid: String): Boolean

    /** Only the first marking needs a new archive identity. Imported UUIDs are kept by the engine. */
    fun setReferenceLayer(id: Long, enabled: Boolean): Boolean =
        markReference(id, enabled, if (enabled) java.util.UUID.randomUUID().toString() else "")

    /** Geometry, crop masks and the generated fill/border layers are one native undo step. */
    internal fun applyPanels(change: PanelChange): Boolean {
        val packet = change.encode(info()) ?: return false
        return changePanels(
            change.revision, change.rootId, change.groupId, change.fillId, change.borderId,
            packet.names, packet.records, packet.groupInfo, packet.styles, packet.coordinates,
        )
    }

    private external fun changePanels(
        revision: Long, rootId: Long, groupId: Long, fillId: Long, borderId: Long,
        names: Array<String>, records: Array<String>, groupInfo: IntArray, styles: IntArray, coordinates: FloatArray,
    ): Boolean

    external fun addLayer(name: String): Boolean

    /** Insert a decoded straight ARGB image above the active layer, clipped to the canvas. */
    external fun importLayer(name: String, argb: IntArray, width: Int, height: Int, x: Int, y: Int): Boolean

    external fun removeLayer(index: Int): Boolean
    external fun moveLayer(from: Int, to: Int): Boolean
    /** Topmost first. Coordinates and the inclusive square radius are in document pixels. */
    external fun findLayersAtPoint(x: Int, y: Int, radius: Int = 4): IntArray
    external fun selectLayer(index: Int): Boolean
    external fun setLayerVisible(index: Int, visible: Boolean): Boolean
    external fun setLayerLocked(index: Int, locked: Boolean): Boolean
    external fun setLayerAlphaLocked(index: Int, locked: Boolean): Boolean
    fun setLayerBlendMode(index: Int, mode: String): Boolean = setBlendMode(index, blendIndex(mode))
    private external fun setBlendMode(index: Int, mode: Int): Boolean
    external fun setLayerOpacity(index: Int, opacity: Int): Boolean
    external fun setLayerColorLabel(index: Int, label: Int): Boolean
    external fun renameLayer(index: Int, name: String): Boolean
    external fun clearLayer(): Boolean
    /** Paint the active plane through the current selection. Opacity is applied once by the painter. */
    external fun fillLayerForeground(index: Int, color: Int, opacity: Float): Boolean
    /** Clear the entire paint plane without selecting the layer or modifying the canvas selection. */
    external fun clearLayerAt(index: Int): Boolean

    /** Empty input means all keys. Explicit times are intersected with this track, never held exposures. */
    fun framesToLayers(
        revision: Long, layerId: Long, times: List<Int>, groupName: String, frameName: (String) -> String,
    ): Boolean {
        val doc = info()
        if (doc.revision != revision || !isSelectionLabel(groupName, MAX_NAME_LENGTH)) return false
        val index = doc.layers.indexOfFirst { it.id == layerId }
        val layer = doc.layers.getOrNull(index) ?: return false
        val track = timeline()?.tracks?.firstOrNull { it.layer == index } ?: return false
        val plan = FramesToLayersOps.plan(
            index, times, track.frames.map(RasterKeyframe::time),
            animatable = layer.node.paint && !layer.node.hasText && !layer.isBackground && !layer.node.maskSelected,
            locked = layer.locked,
        ) as? FramesToLayersOps.Plan.Ready ?: return false
        val names = Array(plan.times.size) { frameName(FramesToLayersOps.frameNumberLabel(plan.times[it])) }
        if (names.any { !isSelectionLabel(it, MAX_NAME_LENGTH) }) return false
        return insertFrameLayers(revision, layerId, plan.times.toIntArray(), groupName, names)
    }

    private external fun insertFrameLayers(
        revision: Long, layerId: Long, times: IntArray, groupName: String, names: Array<String>,
    ): Boolean

    private external fun duplicateLayer(index: Int, name: String, textLayers: Array<String>): Boolean
    external fun renderTextPreview(
        width: Int, height: Int, revision: Long, layerId: Long, argb: IntArray,
    ): ByteArray?
    private external fun layerPayload(index: Int, panel: Boolean): String?
    private external fun setTextLayer(
        revision: Long, layerId: Long, name: String, argb: IntArray, json: String,
    ): Boolean

    /** Commit the rendered paint plane and editable items in the same native history entry. */
    fun commitTextLayer(
        revision: Long, layerId: Long, name: String, argb: IntArray, items: List<TypographyConfig>,
    ): Boolean {
        val doc = info()
        if (doc.revision != revision) return false
        val used = doc.layers.asSequence().filter { it.id != layerId }
            .flatMap { it.node.textItems.asSequence() }.map { it.textItemKey() }.toSet()
        if (items.any { it.textItemKey() in used }) return false
        return try {
            setTextLayer(revision, layerId, name, argb, encodeLayerText(items))
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    /** Children precede their group. Give each copied text item its own stable identity. */
    fun duplicateLayer(index: Int, name: String): Boolean {
        val layers = info().layers
        val root = layers.getOrNull(index)?.node ?: return false
        var first = index
        while (first > 0 && layers[first - 1].node.depth > root.depth) --first
        if ((first..index).none { layers[it].node.hasText }) return duplicateLayer(index, name, emptyArray())
        val copies = Array(layers.size) { "" }
        return try {
            for (i in first..index) {
                copies[i] = encodeLayerText(layers[i].node.textItems.map {
                    it.copy(id = kotlin.uuid.Uuid.random().toString())
                })
            }
            duplicateLayer(index, name, copies)
        } catch (_: IllegalArgumentException) {
            false
        }
    }
    external fun mergeDown(index: Int): Boolean
    external fun flipLayer(horizontal: Boolean): Boolean
    /** Mirror the targeted paint or mask device about its own bounds, preserving the canvas selection. */
    external fun flipLayerAt(index: Int, horizontal: Boolean): Boolean
    fun flipCanvas(horizontal: Boolean): Boolean {
        val doc = info()
        val panels = if (horizontal) doc.mapPanelGeometry(sx = -1.0, dx = doc.width)
        else doc.mapPanelGeometry(sy = -1.0, dy = doc.height)
        if (panels == null || doc.layers.any { it.node.hasText }) return false
        val ink = doc.mapPageInk { _, drawing ->
            InkTransforms.flip(drawing, doc.width, doc.height, horizontal)
        } ?: return false
        return flipPage(doc.revision, horizontal, panels, ink.blocks, ink.totals)
    }

    private external fun flipPage(
        revision: Long, horizontal: Boolean, groups: Array<String>, inks: Array<ByteArray>, totals: IntArray,
    ): Boolean
    external fun filterLayer(filter: Int): Boolean

    /**
     * Read-only, nearest-neighbor preview of the complete projection as premultiplied BGRA.
     * Each side must be 1..[MAX_CANVAS_PREVIEW_SIDE]. Returns null for invalid inputs or a non-editable layer.
     */
    fun renderAdjustmentPreview(
        width: Int, height: Int, index: Int, action: Int, value: Int, original: Boolean, mapping: LayerMapping? = null,
    ): ByteArray? {
        if (mapping != null && mapping.filter.encode() != value) return null
        return adjustmentPreview(width, height, index, action, value, original, mapping?.packet())
    }

    /** Direct edits target only the active paint plane. Neither preview nor comparison mutates history. */
    fun renderPixelFilterPreview(
        width: Int, height: Int, index: Int, value: Int, original: Boolean = false,
        mapping: LayerMapping? = null, frame: IntArray? = null,
    ): ByteArray? {
        if (mapping != null && mapping.filter.encode() != value) return null
        return pixelFilterPreview(width, height, index, value, original, mapping?.packet(), frame)
    }

    fun applyPixelFilter(index: Int, value: Int, mapping: LayerMapping? = null): Boolean =
        (mapping == null || mapping.filter.encode() == value) && filterPixels(index, value, mapping?.packet())

    /** One projection and one undo transaction for an explicit set of paint layers. */
    fun renderPixelFilterPreview(
        width: Int, height: Int, indices: IntArray, value: Int, original: Boolean = false,
        mapping: LayerMapping? = null, frame: IntArray? = null,
    ): ByteArray? {
        if (indices.size !in 1..MAX_LAYERS || mapping != null && mapping.filter.encode() != value) return null
        return pixelFiltersPreview(width, height, indices, value, original, mapping?.packet(), frame)
    }

    fun applyPixelFilter(indices: IntArray, value: Int, mapping: LayerMapping? = null): Boolean =
        indices.size in 1..MAX_LAYERS && (mapping == null || mapping.filter.encode() == value) &&
            filterPixelLayers(indices, value, mapping?.packet())

    private external fun pixelFiltersPreview(
        width: Int, height: Int, indices: IntArray, value: Int, original: Boolean, mapping: IntArray?, frame: IntArray?,
    ): ByteArray?

    private external fun filterPixelLayers(indices: IntArray, value: Int, mapping: IntArray?): Boolean

    private external fun pixelFilterPreview(
        width: Int, height: Int, index: Int, value: Int, original: Boolean, mapping: IntArray?, frame: IntArray?,
    ): ByteArray?

    private external fun filterPixels(index: Int, value: Int, mapping: IntArray?): Boolean

    /** After success, drain the full-size projection via renderTile before the next engine operation. */
    fun previewAdjustmentTiles(
        index: Int, action: Int, value: Int, original: Boolean, mapping: LayerMapping? = null,
    ) = (mapping == null || mapping.filter.encode() == value) &&
        beginAdjustmentTiles(index, action, value, original, mapping?.packet())

    fun previewPixelFilterTiles(
        indices: IntArray, value: Int, original: Boolean, mapping: LayerMapping? = null, frame: IntArray? = null,
    ) = indices.size in 1..MAX_LAYERS && (mapping == null || mapping.filter.encode() == value) &&
        beginPixelFilterTiles(indices, value, original, mapping?.packet(), frame)

    private external fun beginPixelFilterTiles(
        indices: IntArray, value: Int, original: Boolean, mapping: IntArray?, frame: IntArray?,
    ): Boolean

    private external fun beginAdjustmentTiles(
        index: Int, action: Int, value: Int, original: Boolean, mapping: IntArray?,
    ): Boolean

    private external fun adjustmentPreview(
        width: Int, height: Int, index: Int, action: Int, value: Int, original: Boolean, mapping: IntArray?,
    ): ByteArray?

    external fun renderTonePreview(
        width: Int, height: Int, table: IntArray, luminance: Boolean, opacity: Int,
    ): ByteArray?

    /**
     * Apply 256 straight ARGB entries at opacity 0..255 to the active layer within the selection.
     * Luminance maps brightness to a color. Otherwise each RGB channel uses its own curve and ignores A.
     */
    external fun applyTone(table: IntArray, luminance: Boolean, opacity: Int): Boolean

    /**
     * Shared pivot rectangle [x, y, width, height] for the settled layer set.
     * Use the same selectionMode for bounds, preview and commit. 0 is a normal transform, 1 cuts
     * and 2 copies the selected pixels. The latter two require visible ink and clear the selection on commit.
     */
    external fun transformBounds(indices: IntArray, selectionMode: Int = 0): IntArray?

    /**
     * Supply one of quad (TL, TR, BR, BL), mesh (4×4 row-major controls) or puppet (density followed by
     * packed pins) in absolute document coordinates to override the affine parameters. Copy only supports affine.
     * Optional single-slot puppetResult receives [vertex count, triangle count, rest XY, indices, posed XY, order].
     * A frame uses [active, background, tint, ghost index, ARGB tint, ...] in the same order as beginFrameTiles.
     * Null renders the complete layer stack. The projection only affects preview, never commit targets.
     */
    external fun renderLayersTransform(
        width: Int, height: Int, indices: IntArray, bounds: IntArray,
        tx: Float, ty: Float, scaleX: Float, scaleY: Float, rotation: Float, nearest: Boolean,
        selectionMode: Int = 0, quad: FloatArray? = null, mesh: FloatArray? = null,
        puppet: FloatArray? = null, puppetResult: Array<FloatArray?>? = null, frame: IntArray? = null,
    ): ByteArray?

    /** Stash a transformed live mask for optional restoration. Only valid in the default move mode. */
    external fun applyLayersTransform(
        indices: IntArray, bounds: IntArray,
        tx: Float, ty: Float, scaleX: Float, scaleY: Float, rotation: Float, nearest: Boolean,
        selectionMode: Int = 0, quad: FloatArray? = null, mesh: FloatArray? = null,
        puppet: FloatArray? = null, stashSelection: Boolean = false,
    ): Boolean

    /** Read-only premultiplied BGRA projection, 1..512 per side. An off-canvas transform can still be previewed. */
    external fun renderTransformPreview(
        width: Int, height: Int, tx: Float, ty: Float, scaleX: Float, scaleY: Float, rotation: Float, nearest: Boolean,
    ): ByteArray?

    /**
     * Cut the selection (or entire active layer), scale about its center, rotate clockwise in degrees
     * and translate in document pixels. Negative scales mirror the image. Reject fully off-canvas results.
     */
    external fun applyTransform(
        tx: Float, ty: Float, scaleX: Float, scaleY: Float, rotation: Float, nearest: Boolean,
    ): Boolean

    fun rotateCanvas(clockwise: Boolean): Boolean {
        val doc = info()
        val panels = if (clockwise) doc.mapPanelGeometry(sx = -1.0, dx = doc.height, swapAxes = true)
        else doc.mapPanelGeometry(sy = -1.0, dy = doc.width, swapAxes = true)
        if (panels == null || doc.layers.any { it.node.hasText }) return false
        val ink = doc.mapPageInk { _, drawing ->
            InkTransforms.rotate(drawing, doc.width, doc.height, clockwise)
        } ?: return false
        return rotatePage(doc.revision, clockwise, panels, ink.blocks, ink.totals)
    }

    private external fun rotatePage(
        revision: Long, clockwise: Boolean, groups: Array<String>, inks: Array<ByteArray>, totals: IntArray,
    ): Boolean

    /** Stage all paths first. Native code moves their saved pixels and masks in the same revision. */
    private inline fun DocumentInfo.mapPageInk(
        replace: Boolean = true, transform: (index: Int, drawing: InkDrawing) -> InkDrawing,
    ): DesktopInkLayers? {
        if (layers.none { it.node.vector }) return DesktopInkLayers(0)
        val result = DesktopInkLayers(if (replace) layers.size else 0)
        return try {
            for ((index, layer) in layers.withIndex()) {
                if (!layer.node.vector) continue
                val bytes = readVectorInk(index) ?: return null
                val drawing = InkCodec.decode(bytes)
                val mapped = if (drawing.strokes.isEmpty()) drawing else transform(index, drawing)
                if (replace) {
                    val data = if (mapped === drawing) bytes else InkCodec.encode(mapped)
                    result.accept(index, data, retain = true)
                }
            }
            result
        } catch (_: IllegalArgumentException) {
            // An out-of-range point or larger compressed tile must not leave a partially mapped page.
            null
        }
    }

    /** A crop is a canvas move whose result lies entirely inside the old document. */
    fun cropCanvas(x: Int, y: Int, width: Int, height: Int): Boolean {
        if (x < 0 || y < 0 || width < 1 || height < 1) return false
        val doc = info()
        if (x > doc.width - width || y > doc.height - height) return false
        return doc.moveCanvas(width, height, -x, -y)
    }

    /** Scale every layer and the selection. Smooth scaling averages associated color on each shrinking axis. */
    fun resizeImage(width: Int, height: Int, nearest: Boolean): Boolean {
        val doc = info()
        if (width <= 0 || height <= 0 || doc.width <= 0 || doc.height <= 0) return false
        val panels = doc.mapPanelGeometry(width.toDouble() / doc.width, height.toDouble() / doc.height)
        return scalePage(doc.revision, width, height, nearest, panels ?: return false)
    }

    private external fun scalePage(
        revision: Long, width: Int, height: Int, nearest: Boolean, groups: Array<String>,
    ): Boolean

    /** Move the old origin to (offsetX, offsetY), clipping all layers and padding exposed pixels with transparency. */
    fun resizeCanvas(width: Int, height: Int, offsetX: Int, offsetY: Int): Boolean =
        info().moveCanvas(width, height, offsetX, offsetY)

    private fun DocumentInfo.moveCanvas(width: Int, height: Int, dx: Int, dy: Int): Boolean {
        if (!desktopRasterLimits.fits(width, height, planeCount) ||
            dx <= -this.width || dx >= width || dy <= -this.height || dy >= height
        ) return false
        val panels = mapPanelGeometry(dx = dx, dy = dy) ?: return false
        val texts = moveText(dx, dy) ?: return false
        val slots = if (layers.any { it.node.vector }) layers.size else 0
        val margins = Array(slots) { emptyArray<IntArray>() }
        val moving = dx != 0 || dy != 0
        val exposing = dx > 0 || dy > 0 || dx + this.width < width || dy + this.height < height
        // A crop anchored at the existing origin needs neither path decoding nor a redraw.
        val ink = if (slots == 0 || !moving && !exposing) DesktopInkLayers(0) else {
            val renderer = if (exposing) DesktopInkRenderer(width, height) else null
            mapPageInk(replace = moving) { index, drawing ->
                val shifted = if (moving) InkTransforms.translate(drawing, dx, dy) else drawing
                if (renderer != null) {
                    margins[index] = renderer.renderExposed(shifted, dx, dy, this.width, this.height)
                }
                shifted
            } ?: return false
        }
        return movePage(revision, width, height, dx, dy, texts, panels, ink.blocks, ink.totals, margins)
    }

    /** Move stored glyph pixels without font substitution. Keep the editable boxes, even off canvas,
     * in the same coordinate system as their host layer. Validate every item before entering native undo. */
    private fun DocumentInfo.moveText(dx: Int, dy: Int): Array<String>? {
        if (dx == 0 && dy == 0 || layers.none { it.node.hasText }) return emptyArray()
        val texts = Array(layers.size) { "" }
        var remaining = MAX_MANIFEST_BYTES
        try {
            for ((index, layer) in layers.withIndex()) {
                if (!layer.node.hasText) continue
                val json = encodeLayerText(layer.node.textItems.map {
                    it.copy(posX = it.posX + dx, posY = it.posY + dy)
                })
                // The complete REVP or ORA manifest also includes non-text fields.
                remaining -= json.encodeToByteArray().size
                if (remaining < 0) return null
                texts[index] = json
            }
        } catch (_: IllegalArgumentException) {
            return null
        }
        return texts
    }

    private external fun movePage(
        revision: Long, width: Int, height: Int, dx: Int, dy: Int, texts: Array<String>, groups: Array<String>,
        inks: Array<ByteArray>, totals: IntArray, margins: Array<Array<IntArray>>,
    ): Boolean

    /** Android modes: 0 replaces, 1 adds, 2 subtracts, 3 intersects the previous mask. */
    external fun setSelection(x: Int, y: Int, width: Int, height: Int, mode: Int = 0): Boolean
    external fun selectEllipse(x: Int, y: Int, width: Int, height: Int, mode: Int = 0): Boolean
    external fun selectLasso(xy: IntArray, mode: Int = 0): Boolean

    /** Null for rectangles, empty for ellipses. A (-1, -1) prefix marks each loop of a compound mask. */
    private external fun selectionOutline(): IntArray?
    /** Inverse A8 coverage for fractional masks only. A false result keeps the exact path fallback. */
    external fun renderSelectionMask(pixels: ByteArray, width: Int, height: Int): Boolean
    /** Tracks committed selection changes, including undo and redo, without marking the document dirty. */
    external fun selectionRevision(): Long
    external fun hasTransformSelection(): Boolean
    /** Restore or discard the transient mask without creating a new history step. */
    external fun resolveTransformSelection(restore: Boolean): Boolean

    external fun deselect(): Boolean
    external fun invertSelection(): Boolean

    /** Apply exactly one shortcut to the live selection as one undoable step. */
    external fun adjustSelection(expand: Int, smooth: Int, feather: Int): Boolean

    /** Always reapply the entire pipeline to the original selection, before any color-tool merge. */
    external fun applySelectionModifiers(expandPx: Int, smoothRadius: Int, featherRadius: Int): Boolean

    /** Sample the active device (0) or the complete document projection (1). */
    fun selectContiguousAt(
        x: Int, y: Int, tolerance: Int, sampleLayers: Int = 1, expand: Int = 0, feather: Int = 0,
        closeGap: Int = 4, smooth: Int = 0, mode: Int = 0,
    ): Boolean = colorSelection(false, x, y, tolerance, sampleLayers, expand, feather, closeGap, smooth, mode, false)

    fun selectSimilarAt(
        x: Int, y: Int, tolerance: Int, sampleLayers: Int = 1, expand: Int = 0, feather: Int = 0,
        smooth: Int = 0, mode: Int = 0,
    ): Boolean = colorSelection(true, x, y, tolerance, sampleLayers, expand, feather, 0, smooth, mode, false)

    /** The tentative outline is available via info().selection. Pixel edits always use committed coverage. */
    fun beginSelectionPreview(
        isSimilar: Boolean, x: Int, y: Int, tolerance: Int, sampleLayers: Int = 1, expand: Int = 0,
        feather: Int = 0, closeGap: Int = 4, smooth: Int = 0, mode: Int = 0,
    ): Boolean = colorSelection(isSimilar, x, y, tolerance, sampleLayers, expand, feather, closeGap, smooth, mode, true)

    private external fun colorSelection(
        isSimilar: Boolean, x: Int, y: Int, tolerance: Int, sampleLayers: Int, expand: Int,
        feather: Int, closeGap: Int, smooth: Int, mode: Int, preview: Boolean,
    ): Boolean

    external fun updateSelectionPreview(tolerance: Int): Boolean
    external fun commitSelectionPreview(): Boolean
    external fun cancelSelectionPreview(): Boolean

    /** IDs, not indices, identify items across queued document edits and list refreshes. */
    fun storedSelections(): List<StoredSelectionInfo> {
        val hosts = IntArray(MAX_STORED_SELECTIONS)
        val fields = storedSelectionFieldsWithHosts(hosts)
        return List(fields.size / 2) {
            StoredSelectionInfo(fields[it * 2], fields[it * 2 + 1], hosts[it].takeIf { index -> index >= 0 })
        }
    }

    private external fun storedSelectionFieldsWithHosts(hostIndices: IntArray): Array<String>

    /** Row-major, full-canvas 8-bit mask, unsigned 0..255. The caller owns the transfer buffer. */
    external fun storedSelectionMask(id: String): ByteArray?

    /** 64 x 64 straight ARGB using the same sampling and checkerboard as Android. */
    external fun storedSelectionThumbnail(id: String): IntArray?

    fun saveSelection(id: String, name: String, hostId: Long = 0): Boolean =
        isSelectionLabel(id, MAX_NAME_LENGTH) && isSavedSelectionName(name, MAX_NAME_LENGTH) &&
            writeSelectionForHost(id, name, true, hostId)

    fun renameSelection(id: String, name: String): Boolean =
        isSavedSelectionName(name, MAX_NAME_LENGTH) && writeSelectionForHost(id, name, false, 0)

    private external fun writeSelectionForHost(id: String, name: String, create: Boolean, host: Long): Boolean
    external fun updateSelection(id: String): Boolean
    external fun deleteSelection(id: String): Boolean
    external fun loadSelection(id: String, mode: Int): Boolean

    /** 0 = replace, 1 = add, 2 = subtract, 3 = intersect. With no existing selection all create a new one. */
    @JvmOverloads
    fun selectFromLayer(index: Int, mode: Int = 0): Boolean = selectionFromLayer(index, mode)

    private external fun selectionFromLayer(index: Int, mode: Int): Boolean

    /** Copy or cut into a new sibling without flattening, committing both layers in a single undo step. */
    external fun copySelectionToNewLayer(cut: Boolean, name: String): Boolean

    /** Move selected pixels on the active layer. The destination must fit inside the canvas. */
    external fun moveSelection(dx: Int, dy: Int, copy: Boolean = false): Boolean

    /** Tests the same clipped alpha as copySelection without allocating a canvas-sized buffer. */
    external fun hasCopyablePixels(): Boolean

    /** Straight ARGB within the selection bounds. Pixels outside the selected shape are transparent. */
    external fun copySelection(argb: IntArray): Boolean

    /** Paste over the active layer and select the intersection of the pasted image and the canvas. */
    external fun beginClipboardTransform(
        revision: Long, layerId: Long, argb: IntArray, width: Int, height: Int, x: Int, y: Int,
    ): Boolean
    external fun cancelClipboardTransform()
    external fun pasteClipboardLayer(
        revision: Long, name: String, argb: IntArray, width: Int, height: Int, x: Int, y: Int,
    ): Boolean

    external fun pasteSelection(x: Int, y: Int, width: Int, height: Int, argb: IntArray): Boolean

    external fun setUndoLimit(steps: Int)
    external fun clearUndoHistory(expectedUndo: Int, expectedRedo: Int): Boolean
    external fun undo(): Boolean
    external fun redo(): Boolean

    /** Per-dab flow for the next portable brush stroke, independent of the opacity in the ink color. */
    external fun setBrushFlow(flow: Float): Boolean

    /**
     * Replaces the immutable surface cache. Invalid inputs return zero without invalidating the previous key.
     * Each pipe uses consecutive row-major alpha planes of equal size (up to 64 planes and 4 MiB per pipe).
     * Modes are 0 static, 1 random, 2 incremental and 3 pressure. Pass a primary pipe only for animated stamps.
     * beginStampStroke also receives the first visible plane for the static and animated cases.
     */
    external fun configureRasterSurface(
        patternWidth: Int, patternHeight: Int, pattern: ByteArray?, scale: Float,
        maskWidth: Int, maskHeight: Int, mask: ByteArray?, ratio: Float, spacing: Float, angle: Float, blend: Int,
        flipX: Boolean = false, flipY: Boolean = false,
        scatter: Float = 0f, scatterBothAxes: Boolean = true, textureMinimum: Float = -1f,
        textureMode: Int = 0, textureSoft: Boolean = false, textureStrength: Float = 1f,
        patternAlpha: ByteArray? = null, textureBackground: Int = -1,
        maskFrames: Int = 1, maskMode: Int = 0,
        primaryWidth: Int = 0, primaryHeight: Int = 0, primary: ByteArray? = null,
        primaryFrames: Int = 1, primaryMode: Int = 0,
    ): Long

    /**
     * Colors include their opacity. Size is the brush diameter in document pixels.
     * Gradients follow the latest drag position and default to fading the start color to transparent.
     */
    external fun beginStroke(
        x: Float, y: Float, pressure: Float, color: Int, size: Float, brush: Int,
        endColor: Int = color and 0x00ffffff, surface: Long = 0,
    ): Boolean

    /**
     * Additional rigid transforms, 1..71 groups of `[a, b, tx, c, d, ty]` in document coordinates.
     * All branches share one stroke mask. Continue with the regular move, cancel and end methods.
     */
    external fun beginSymmetricStroke(
        x: Float, y: Float, pressure: Float, color: Int, size: Float, brush: Int, copies: FloatArray,
        surface: Long = 0,
    ): Boolean

    /** Polygon vertices are interleaved XY pairs on the unit disk. Other shapes use an empty array. */
    fun interface ShapeRows {
        fun read(first: Int, rows: Int): IntArray
    }

    external fun stampShape(x: Int, y: Int, width: Int, height: Int, source: ShapeRows): Boolean

    external fun beginShapeStroke(
        x: Float, y: Float, color: Int, size: Float, brush: Int, fill: Boolean, center: Boolean, square: Boolean,
        cornerRadius: Float, vertices: FloatArray, copies: FloatArray,
    ): Boolean

    /**
     * Row-major 8-bit opacity mask up to 512 × 512. Size is the longest side in document pixels,
     * spacing is a fixed multiple (0.05..2) of size, and angle is clockwise in degrees (-180..180).
     * Pressure minima must all be -1 for legacy stamps or all in 0..1 for linear responses.
     * A minimum of 1 disables that pressure channel. Zero pressure never deposits ink.
     * Variation carries shape, optional color and composite fields, and an optional channel mask.
     * Bits 8, 15 and 16 select mutually exclusive smudge, tangent and sketch headers before the tables.
     * See stampVariationPacket() and readStampVariation() for the legacy lengths and full field order.
     * Pass an empty array for no symmetry.
     */
    external fun beginStampStroke(
        x: Float, y: Float, pressure: Float, color: Int, size: Float, width: Int, height: Int,
        mask: ByteArray, spacing: Float, angle: Float, erase: Boolean, copies: FloatArray, surface: Long = 0,
        scatter: Float = 0f, scatterBothAxes: Boolean = true,
        sizeMinimum: Float = -1f, opacityMinimum: Float = -1f, flowMinimum: Float = -1f,
        variation: FloatArray? = null, tiltX: Float = 0f, tiltY: Float = 0f, rotation: Float = 0f,
    ): Boolean

    /**
     * Kinds 0..4 are linear, radial, conical, symmetric and diamond. Repeat 0..2 is pad, loop or mirror.
     * Supply 2..64 strictly increasing positions in 0..1 and unscaled straight ARGB stops.
     * The LayerBlend ordinal, global opacity and optional Bayer dither apply to the sampled color.
     */
    external fun beginGradientStroke(
        x: Float, y: Float, kind: Int, repeat: Int, positions: FloatArray, colors: IntArray,
        blendMode: Int = 0, opacity: Float = 1f, dither: Boolean = false,
    ): Boolean

    /**
     * CPU liquify on the current layer. Android modes 0..6 are push, bloat, pucker,
     * clockwise, counterclockwise, push left and push right. Size is 8..1024 pixels.
     * Pressure, strength and hardness are 0..1. Continue with the regular stroke methods.
     */
    /** A null target list uses the current plane. Explicit layers share one displacement field and history step. */
    external fun beginLiquify(
        x: Float, y: Float, pressure: Float, size: Float, mode: Int = 0,
        strength: Float = .9f, hardness: Float = .5f, indices: IntArray? = null,
    ): Boolean

    /**
     * One elapsed time per (x, y, pressure) triple. Optional tilt pairs start at zero,
     * followed in full-sized buffers by barrel angles at MAX_BATCH * 2. The scratchpad uses the same layout.
     */
    external fun moveStroke(
        points: FloatArray, count: Int, elapsedMs: IntArray? = null, tilts: FloatArray? = null,
    ): Boolean
    /** Detach a visible brush stroke without committing it. Failure leaves it open for normal pen-up. */
    external fun stashFreehand(): Boolean

    /** Cancel a fitted preview and commit the original stroke in one step on its original target only. */
    external fun restoreFreehand(): Boolean

    /** Successful acceptance discards the stash. An empty fitted stroke fails and can still be restored. */
    external fun endStroke(): Boolean

    private external fun vectorBlockCount(index: Int): Int
    private external fun vectorBlock(index: Int, part: Int): ByteArray?

    /** Fetch only on save or a path edit. Append one immutable block per gesture. */
    internal fun readVectorInk(index: Int): ByteArray? {
        val count = vectorBlockCount(index)
        if (count !in 0..InkCodec.MAX_STROKES + 1) return null
        val blocks = Array(count) { vectorBlock(index, it) ?: return null }
        return InkCodec.concatenateValidated(blocks)
    }

    /** Coverage inside the active selection rectangle in document pixels, including feathered edges. */
    external fun vectorSelection(): ByteArray?
    external fun vectorStrokeBounds(): IntArray?
    external fun readVectorPatch(x: Int, y: Int, width: Int, height: Int, pixels: IntArray): Boolean
    private external fun commitVectorStroke(layerId: Long, data: ByteArray, totals: IntArray): Boolean
    /** Slot zero is the new layer. A cut supplies its replacement for the source in slot one. */
    internal fun pasteVectorSelection(
        revision: Long, selection: Long, layerId: Long, name: String, pixels: Array<IntArray>, ink: DesktopInkLayers,
    ): Boolean = pasteVectorSelection(revision, selection, layerId, name, pixels, ink.blocks, ink.totals)

    private external fun pasteVectorSelection(
        revision: Long, selection: Long, layerId: Long, name: String, pixels: Array<IntArray>,
        blocks: Array<ByteArray>, totals: IntArray,
    ): Boolean

    private external fun commitVectorDrawing(
        revision: Long, layerId: Long, pixels: IntArray, data: ByteArray, totals: IntArray,
    ): Boolean

    internal fun endVectorStroke(layerId: Long, stroke: InkStroke): Boolean =
        endVectorStroke(layerId, listOf(stroke))

    /** Several selected islands are still one immutable append and one undo step. */
    internal fun endVectorStroke(layerId: Long, strokes: List<InkStroke>): Boolean {
        if (strokes.isEmpty() || strokes.any { it.patches.isEmpty() }) return false
        val drawing = InkDrawing(strokes)
        return commitVectorStroke(layerId, InkCodec.encode(drawing), drawing.inkCounts())
    }

    internal fun replaceVectorDrawing(
        revision: Long, layerId: Long, pixels: IntArray, drawing: InkDrawing,
    ): Boolean = commitVectorDrawing(revision, layerId, pixels, InkCodec.encode(drawing), drawing.inkCounts())

    /** Called after encode has validated both the per-stroke and total counts. */
    private fun InkDrawing.inkCounts() = InkCounts(
        strokes.size, strokes.sumOf { it.points.size }, strokes.sumOf { it.patches.size },
        strokes.sumOf { line -> line.patches.sumOf { it.width * it.height } },
    ).toPacket()

    external fun cancelStroke()
    external fun fill(x: Int, y: Int, color: Int): Boolean

    external fun encloseAndFill(
        xy: IntArray, ink: Int, tolerance: Int, sampleLayers: Int, expand: Int, feather: Int, closeGap: Int,
        method: Int, regionColor: Int, includeContour: Boolean, erase: Boolean,
    ): Boolean
    external fun pick(x: Int, y: Int): Int

    /** 0 = editing plane, 1 = whole projection, 2 = reference ink. Transparent or unavailable returns zero. */
    external fun pickColor(x: Int, y: Int, sampleLayers: Int): Int

    /** The optional tile is straight ARGB in row-major order and anchored at canvas (0, 0). */
    fun beginFillPreview(
        x: Int, y: Int, color: Int, tolerance: Int, sampleLayers: Int, expand: Int, feather: Int, closeGap: Int,
        opacity: Float, blend: String = "normal", pattern: IntArray? = null,
        patternWidth: Int = 0, patternHeight: Int = 0,
    ): Boolean = startFill(
        x, y, color, tolerance, sampleLayers, expand, feather, closeGap, opacity, blendIndex(blend),
        pattern, patternWidth, patternHeight,
    )

    fun floodFillAt(
        x: Int, y: Int, color: Int, tolerance: Int, sampleLayers: Int, expand: Int, feather: Int, closeGap: Int,
        opacity: Float, blend: String = "normal", pattern: IntArray? = null,
        patternWidth: Int = 0, patternHeight: Int = 0,
    ): Boolean {
        if (!beginFillPreview(
                x, y, color, tolerance, sampleLayers, expand, feather, closeGap, opacity,
                blend, pattern, patternWidth, patternHeight,
            )
        ) return false
        if (commitFillPreview()) return true
        cancelFillPreview()
        return false
    }

    private external fun startFill(
        x: Int, y: Int, color: Int, tolerance: Int, sampleLayers: Int, expand: Int, feather: Int, closeGap: Int,
        opacity: Float, mode: Int, pattern: IntArray?, patternWidth: Int, patternHeight: Int,
    ): Boolean
    external fun updateFillPreview(tolerance: Int): Boolean
    external fun commitFillPreview(): Boolean
    external fun cancelFillPreview(): Boolean

    /** Sample the active drawing over its optional paper, excluding onion skins. */
    external fun pickFrame(x: Int, y: Int, background: Int): Int

    /** Sample the stable solo target, which need not be the current edit target. */
    external fun pickSolo(x: Int, y: Int, index: Int, mode: Int): Int

    /** File transfers use straight ARGB, one entry per document pixel. */
    external fun readLayer(index: Int, argb: IntArray, mask: Boolean = false): Boolean
    external fun render(argb: IntArray): Boolean
    external fun encodeWebp(): ByteArray?

    /** Encode straight ARGB pixels without reading the active document or modifying an exposure. */
    external fun encodeWebpFrame(argb: IntArray, width: Int, height: Int): ByteArray?

    /** Explicit quality selects lossy VP8, preserving the complete alpha channel even at quality zero. */
    fun encodeWebpFrame(argb: IntArray, width: Int, height: Int, quality: Int): ByteArray? =
        encodeLossyWebpFrame(argb, width, height, quality)

    private external fun encodeLossyWebpFrame(argb: IntArray, width: Int, height: Int, quality: Int): ByteArray?

    /**
     * Straight ARGB projection of a visible frame over one visible lower layer, or -1 for transparency.
     * Output dimensions may shrink each axis. This read does not publish or consume canvas damage.
     */
    external fun renderAnimationFrame(index: Int, background: Int, argb: IntArray, width: Int, height: Int): Boolean

    /** Display transfer uses premultiplied BGRA bytes. Do not write into a published front buffer. */
    external fun renderFrame(bgra: ByteArray): Boolean

    /** Fit committed pixels and their stroke style inside transparent padding. Masks remain independent. */
    external fun renderLayerThumbnail(
        index: Int, bgra: ByteArray, width: Int, height: Int, mask: Boolean = false,
    ): Boolean

    /**
     * Consume up to eight x/y/width/height dirty rectangles (outRects.size >= 32).
     * Returns -1 for an invalid request. A dropped frame must be retried with forceFull.
     * Complete all tile reads in the same engine dispatch, before the next edit.
     */
    external fun beginRenderTiles(outRects: IntArray, forceFull: Boolean = false): Int

    /**
     * Same transfer contract as beginRenderTiles. Draw paper (-1 or 0), then up to 20 ghosts
     * (layer index, ARGB tint with decay opacity), then the active layer including a live stroke.
     * For solo views, active identifies the target, background is a FrameProjection.SOLO_*
     * mode, tint is zero and ghosts are empty. Switching projections invalidates the display.
     */
    external fun beginFrameTiles(
        outRects: IntArray, forceFull: Boolean, active: Int, background: Int, tint: Int, ghosts: IntArray,
    ): Int

    /**
     * Full, display-only opacity projection (0..255). Use -1, -1, 0 and empty ghosts for the
     * whole stack or the same frame parameters as beginFrameTiles. Read via renderTile in this
     * dispatch. Returning to a regular projection refreshes the entire canvas.
     */
    external fun beginOpacityTiles(
        outRects: IntArray, index: Int, opacity: Int, active: Int, background: Int, tint: Int, ghosts: IntArray,
    ): Int

    /** Premultiplied BGRA, tightly packed. Pass the actual size of partial edge tiles. */
    external fun renderTile(bgra: ByteArray, left: Int, top: Int, width: Int, height: Int): Boolean

    // ScratchOp in DesktopRaster.h. Result: undoable (1), drawing (2), retained ink (4), blank (0), error (-1).
    const val SCRATCH_CLEAR = 0
    const val SCRATCH_BEGIN = 1
    const val SCRATCH_MOVE = 2
    const val SCRATCH_END = 3
    const val SCRATCH_CANCEL = 4
    const val SCRATCH_UNDO = 5
    const val SCRATCH_PRESET = -1
    const val SCRATCH_AUTO = -2
    const val SCRATCH_STAMP = -3
    const val SCRATCH_ERASE_PRESET = -4

    external fun processScratchpad(
        action: Int, width: Int, height: Int, input: FloatArray, count: Int,
        brush: Int, ink: Int, size: Float, flow: Float, angle: Float, spacing: Float,
        shape: Int, ratio: Float, hardness: Float, output: ByteArray, elapsedMs: IntArray? = null,
        stampWidth: Int = 0, stampHeight: Int = 0, stampMask: ByteArray? = null, surface: Long = 0,
        scatter: Float = 0f, scatterBothAxes: Boolean = true,
        sizeMinimum: Float = -1f, opacityMinimum: Float = -1f, flowMinimum: Float = -1f,
        variation: FloatArray? = null, tilts: FloatArray? = null,
    ): Int

    /**
     * Independent mixing palette. Up to 256 (command, x, y, radius, RGB24, pigment) tuples.
     * Writes a 384 × 256 premultiplied RGBA preview. High word contains undo/redo flags,
     * low word a straight ARGB pick or zero. Returns -1 if the batch was rejected.
     */
    external fun processMixingPalette(buffer: FloatArray, count: Int, rgba: ByteArray): Long
}
