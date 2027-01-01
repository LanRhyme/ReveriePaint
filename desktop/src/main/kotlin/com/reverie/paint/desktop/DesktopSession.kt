// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.model.AutoSaveTrigger
import com.reverie.paint.model.SrtImportException
import com.reverie.paint.model.GradientHandleId
import com.reverie.paint.model.SELECTION_FEATHER_PX
import com.reverie.paint.model.SELECTION_STEP_PX
import com.reverie.paint.model.SelectionShape
import com.reverie.paint.model.selectionSmoothingStep
import com.reverie.paint.desktop.core.DesktopInkEdits
import com.reverie.paint.desktop.core.DesktopInkEdits.Result as InkResult
import com.reverie.paint.desktop.core.DesktopNativeLibrary
import com.reverie.paint.desktop.core.DocumentInfo
import com.reverie.paint.desktop.core.PanelNames
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.desktop.files.OpenedDocument
import com.reverie.paint.desktop.files.ProjectTimeline
import com.reverie.paint.desktop.files.RevpPatternTransform
import com.reverie.paint.desktop.files.checkAnimationAssets
import com.reverie.paint.desktop.files.checkAnimationDuplicate
import com.reverie.paint.desktop.files.checkAnimationPattern
import com.reverie.paint.desktop.files.exportInfiniteCopy
import com.reverie.paint.desktop.files.exportProjectTimeline
import com.reverie.paint.desktop.files.exportStoryboardPdf
import com.reverie.paint.desktop.files.readStoryboard
import com.reverie.paint.desktop.files.readTimelineRecording
import com.reverie.paint.desktop.files.TimelineAudioImport
import com.reverie.paint.desktop.files.previewProjectTimeline
import com.reverie.paint.desktop.files.TimelineCancelled
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.desktop.files.TimelineSource
import com.reverie.paint.desktop.files.TimelineTask
import com.reverie.paint.desktop.files.exportTimeline
import com.reverie.paint.desktop.files.openForDisplay
import com.reverie.paint.desktop.files.importImageLayer
import com.reverie.paint.desktop.files.importTimelineFrames
import com.reverie.paint.desktop.files.exportAnimation
import com.reverie.paint.desktop.files.exportLayerComps
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.document.nextLayerNumber
import com.reverie.paint.model.AnimationExportOptions
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.AuthorProfile
import com.reverie.paint.model.AssistedDrawingGeometry
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.model.LayerComp
import com.reverie.paint.model.LayerComps
import com.reverie.paint.model.LinearGuideStroke
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.PuppetWarpGeometry
import com.reverie.paint.model.QuickShapeAssistPolicy
import com.reverie.paint.model.ShapeHandleId
import com.reverie.paint.model.ShapeType
import com.reverie.paint.model.SnapshotLimits
import com.reverie.paint.model.symmetryTransforms
import com.reverie.paint.studio.*
import com.reverie.paint.studio.create.TemplateDetails
import com.reverie.paint.studio.home.HomeArtwork
import com.reverie.paint.studio.home.artworkAnimation
import com.reverie.paint.studio.resources.*
import java.awt.EventQueue
import java.io.File
import java.io.IOException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Matches the native transform modes. Selection-menu actions and clipboard paste consume the selection on commit. */
internal enum class TransformSelection(val code: Int) { Keep(0), Cut(1), Copy(2), Clipboard(3) }

/**
 * Single-window controller. Public mutations run on the event thread. Every document JNI call, display
 * transfer and document read/write is sequenced on the same worker, including failure recovery.
 */
internal class DesktopSession(
    val state: StudioState,
    @Volatile var layerLabel: String,
    @Volatile var backgroundLabel: String,
    @Volatile var copyLabel: String,
    private val clipboard: DesktopClipboard = DesktopClipboard(),
    private val recovery: RecoveryStore = RecoveryStore(),
    private val tipMask: (String) -> ByteArray? = { null },
    private val creationStats: DesktopCreationStats? = null,
    private val brushAssets: DesktopBrushAssets? = null,
    private val initialBrushPending: Boolean = false,
    fontStore: DesktopFontStore? = null,
    referenceStore: DesktopReferenceStore? = null,
    private val autoSave: DesktopAutoSave = DesktopAutoSave(),
    recordingDirectory: File? = null,
    private val rememberFile: (File) -> Unit = {},
) : CanvasInput, AutoCloseable {
    private val engine = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "ReveriePaint-engine").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    val references = DesktopProjectReferences(state, referenceStore, engine, ::publish) { cause ->
        error = SessionError(Res.string.reference_cache_failed, cause)
    }
    val artworkBackups = DesktopArtworkBackupWorker(state, engine, ::publish) {
        !disposed && !drawing && error == null
    }
    val timelineAudio = DesktopTimelineAudio(state)
    private val display = DesktopTiles(state.flipbook.display)
    val textEditor = DesktopTextEditor(state, engine, ::publish, { fail(it, false) }, fontStore)
    var stampLabel: String = layerLabel
    var groupLabel: String = layerLabel
    private val layers = DesktopLayers()
    private val savedSelections = DesktopSavedSelections()
    private val selectionMasks = DesktopSelectionMasks()
    private val history: DesktopHistory = DesktopHistory(
        state.history, available = { !disposed && !state.busy && !drawing && error == null },
        canShowBar = { state.canShowUndoBar }, dispatch = ::runHistoryStep,
    )
    private val samples = StrokeSamples(state.speedPressureSource)
    private val tracker = DesktopShapeTracker()
    private var resume: NextStroke? = null
    private class NextStroke(
        val x: Float, val y: Float, val pressure: Float, val time: Long, val density: Float, val isStylus: Boolean,
        val tilt: PenTilt,
    )
    override val cursorPressure: Float get() = samples.p
    override val cursorTilt: PenTilt get() = samples.tilt
    private var selection: SelectionDrag? = null
    private class Enclosure(val options: EncloseFillOptions, val ink: Int, val path: FreehandPath)
    private var enclosure by mutableStateOf<Enclosure?>(null)
    override val enclosePreview get() = enclosure?.path
    private var colorSelection: DesktopColorSelection? = null
    private var fill: DesktopFill? = null
    private var picker: DesktopPicker? = null
    private var lassoModeOnDown = 0
    // These revisions belong exclusively to the worker. A recovered copy needs a new destination.
    private val stats = DesktopProjectStats(creationStats)
    // Only the source file retains its existing credit. Never add an imported identity to the
    // profile list, recovery snapshots, or a new file created via Save As.
    private var sourceAuthor: AuthorProfile? = null
    private var savedVersion: DesktopProjectStats.Version? = null
    private class SavedTarget(val version: FileVersion, val animated: Boolean)
    private var savedTarget: SavedTarget? = null
    private var checkpointVersion: DesktopProjectStats.Version? = null
    private var recoveredFile: File? = null
    private var templateSource: File? = null
    private var recoveryWarning = false
    private var inStroke = false
    private var workerGradient: GradientPreview? = null
    private val previews = DesktopBrushPreviews(engine) { inStroke }
    private var workerDocument: StudioDocument? = null
    private var workerTimeline: RasterTimeline? = null
    // Worker copies are updated only after rendering succeeds. A failed preview keeps the last good view.
    private var timelineOnion = state.animation.onionSettings
    private var timelineOnionEnabled = false
    private var shiftTraceActive = false
    private var workerRevision = 0L
    private val timelinePreviews = DesktopTimelinePreviews(state, engine, ::publish) {
        it == workerRevision && !inStroke && workerDocument != null
    }
    // UI thread. Equal outlines can hide different coverage, and a repaint need not change the mask.
    private var publishedSelectionRevision = 0L
    // Compose can retain the previous equal value. Keep the exact published worker token on the EDT.
    private var publishedDocument: StudioDocument? = null
    var recovered by mutableStateOf(false)
        private set
    private var disposed = false
    val timelapseRecorder = recordingDirectory?.let {
        DesktopTimelapseRecorder(
            it, engine, state.timelapse.settings, drawing = { inStroke },
            updated = { stats, failure ->
                if (!disposed) {
                    state.timelapse.stats = stats
                    if (failure != null) state.timelapseRecordingFailed()
                }
            },
        )
    }
    private var stroke: Stroke? = null
    private var gradient: GradientPreview? = null
    var error by mutableStateOf<SessionError?>(null)
    private val frames = DesktopFrames()
    private val layerPreview = DesktopLayerPreview(engine) { source, change ->
        if (workerDocument != source || inStroke) null else when (change) {
            is LayerEdit.Opacity -> display.previewOpacity(change)
            is LayerEdit.Stroke -> if (source.canEditStroke(change.index, change.layerId)) {
                display.previewStroke(workerRevision, change)
            } else null
        }
    }
    private val filterFrames = DesktopFrames()
    private var activeFilterPreview: DesktopEditPreview<*>? = null
    val frame: List<DisplayTile> get() = filterFrames.snapshot().ifEmpty {
        layerPreview.frames.snapshot().ifEmpty { frames.snapshot() }
    }
    val drawTiles: TileRenderer = { quality ->
        if (!filterFrames.draw(this, quality) && !layerPreview.frames.draw(this, quality)) frames.draw(this, quality)
    }

    // Root coordinates of the card that supplied the current document, independent of brush input.
    var canvasCard by mutableStateOf<CanvasCard?>(null)
        private set
    var savedArtwork: HomeArtwork? = null
        private set
    // Keep only the confirmed parameters. Layer and selection always come from the current document.
    var recentFilter by mutableStateOf<PixelFilterPlan?>(null)
        private set
    // A new canvas can have exactly the same dimensions, layers and revision as the old one.
    var canvasIdentity by mutableStateOf(Any())
        private set
    var canvasEntrance by mutableStateOf(CanvasEntrance.Document)
        private set
    var timelineProgress by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    private var timelineTask: TimelineTask? = null

    fun cancelTimeline() {
        timelineTask?.cancel()
    }

    var pendingCanvas by mutableStateOf<PendingCanvas?>(null)
        private set

    fun monitorTiles(meter: DesktopTileMeter?) {
        display.meter = meter
    }

    @Volatile private var previewPending = false
    var source by mutableStateOf<File?>(null)
        private set
    var target by mutableStateOf<File?>(null)
        private set

    private val draggingShape get() = state.shape.active && state.shape.activeHandle != ShapeHandleId.NONE
    val drawing get() = draggingShape || state.gradientDraft.dragging || state.typography.dragging || state.awaitingPick ||
        stroke != null || selection != null || colorSelection != null ||
        fill != null || enclosure != null || picker != null || state.measure.dragging

    // Compose can exit the JVM before asynchronous disposal finishes. SIGTERM
    // can skip disposal altogether. In both cases drain the same engine queue
    // before Krita's process-wide tile store starts tearing down.
    private val shutdownHook = Thread({
        try {
            engine.execute {
                closeDocument()
                timelapseRecorder?.close()
                creationStats?.finish()
            }
            engine.shutdown()
        } catch (_: RejectedExecutionException) {
            // Normal disposal has already queued the close operation.
        }
        engine.awaitTermination(5, TimeUnit.SECONDS)
    }, "ReveriePaint-shutdown")

    init {
        Runtime.getRuntime().addShutdownHook(shutdownHook)
        if (timelapseRecorder != null) state.timelapse.onSettings = { requested ->
            if (!disposed) {
                val settings = requested.normalized()
                state.timelapse.settings = settings
                engine.execute { timelapseRecorder.configure(settings) }
            }
        }
        state.animation.onEdit = ::editTimeline
        state.animation.onMotionPreview = timelinePreviews::motion
        state.animation.onThumbnail = timelinePreviews::thumbnail
        state.animation.onShiftFrame = timelinePreviews::shift
        state.animation.onShiftTrace = ::showShiftTrace
        state.animation.onManualKeyframes = ::setManualKeyframes
        state.animation.onOnionChange = ::showTimelineOnion
        val pixel = IntArray(1)
        state.referenceCanvasColorAt = { x, y ->
            val found = layerPreview.frames.sample(x, y, pixel) || frames.sample(x, y, pixel)
            if (found && pixel[0] ushr 24 != 0) Color(pixel[0]) else null
        }
        state.typography.onSelect = { index ->
            engine.execute {
                if (Core.selectLayer(index)) refresh()
            }
        }
        state.typography.onCommit = { plan, done ->
            val revision = textEditor.revision
            state.busy = true
            engine.execute {
                try {
                    check(textEditor.commit(plan, revision))
                    refresh {
                        state.busy = false
                        done()
                    }
                } catch (failure: Exception) {
                    fail(failure, true)
                } catch (failure: LinkageError) {
                    fail(failure, true)
                }
            }
        }
        state.onToolActivated = { tool ->
            if (tool != StudioTool.Brush) resolveTransformSelection(restore = tool.selects)
        }
        state.onShapeCommit = ::commitShape
        state.onGradientFinish = ::finishGradient
        state.onGradientStyleChanged = { gradient?.request() }
        state.layerSliders.onPreview = { change ->
            if (change == null || (!disposed && !state.busy && !drawing && error == null)) {
                layerPreview.request(state.document, change)
            }
        }
        state.history.scrubTo = history::scrubTo
        state.history.activity = history::activity
        state.presets.select = ::choosePreset
        state.updatePigmentMixing = ::updatePigmentMixing
        state.layerCompPreview = preview@{ comp, maxSide, deliver ->
            val original = publishedDocument
            if (disposed || original == null) return@preview deliver(null)
            engine.execute {
                val image = try {
                    if (workerDocument === original && !inStroke) {
                        stats.layerComps.current(comp)?.let { original.previewComp(it, maxSide) }
                    } else null
                } catch (_: Exception) {
                    null
                }
                publish { deliver(image.takeIf { publishedDocument === original }) }
            }
        }
        state.presets.thumbnail = { presetThumbnail(state.presets.catalog.source(it)) }
        state.presets.stroke = { id, settings ->
            val source = state.presets.catalog.source(id)
            if (state.presets.raster.available) {
                previews.renderRaster(source, state.presets.raster.edits[id], surfaces)
            } else {
                previews.render(source, settings?.copy(preset = settings.preset.copy(filename = source)))
            }
        }
        state.mixing.dispatch = DesktopMixing(engine, ::publish) { fail(it, false) }
        engine.scheduleWithFixedDelay({
            if (workerDocument != null) stats.tick()
            if (workerDocument?.modified == true && stats.version(workerRevision) != checkpointVersion) {
                publish { autoSaveTick() }
            }
        }, 1, 1, TimeUnit.SECONDS)
        engine.scheduleWithFixedDelay({ creationStats?.flush() }, 30, 30, TimeUnit.SECONDS)
    }

    /** Check UI gestures on the event thread, then queue behind any pending pen-up or document edit. */
    internal fun autoSaveTick() {
        if (disposed || state.busy || drawing || state.quickShape.active || state.layerSliders.dragging) return
        val view = StudioProjectView(state)
        engine.execute {
            if (!state.autoSaveEnabled) {
                autoSave.reset()
                return@execute
            }
            if (workerDocument?.modified != true || stats.version(workerRevision) == checkpointVersion) return@execute
            val draft = workerGradient
            if (inStroke && draft == null) return@execute
            val trigger = autoSave.due(state.autoSaveIntervalMinutes) ?: return@execute
            if (draft == null) checkpoint(trigger, view) else draft.checkpointCommittedLayers(trigger, view)
        }
    }

    private fun warnRecovery(cause: Exception) {
        if (recoveryWarning) return
        recoveryWarning = true
        publish { error = SessionError(Res.string.recovery_failed, cause) }
    }

    private fun projectMetadata(view: StudioProjectView) =
        stats.snapshot(view.forDocument(checkNotNull(workerDocument)))

    private fun checkpoint(trigger: AutoSaveTrigger, view: StudioProjectView) {
        try {
            val version = stats.version(Core.info().revision)
            if (checkpointVersion == version || version == savedVersion) return
            recovery.checkpoint(projectMetadata(view), state.autoSaveMaxSnapshots)
            checkpointVersion = version
            recoveryWarning = false
            autoSave.reset()
            publish { state.checkpointSaved(periodic = trigger == AutoSaveTrigger.Periodic) }
        } catch (failure: Exception) {
            autoSave.failed()
            warnRecovery(failure)
        }
    }

    private fun clearRecovery(includeRestored: Boolean = false) {
        try {
            if (recovery.snapshots().isNotEmpty()) recovery.clear()
            checkpointVersion = null
            if (includeRestored) recoveredFile?.let { recovery.discard(it) }
        } catch (failure: IOException) {
            warnRecovery(failure)
        }
        if (includeRestored) recoveredFile = null
        publish { state.hasCheckpoint = false }
    }

    fun panels(done: (DesktopPanels) -> Unit) = captureDocument {
        val editor = DesktopPanels(Core.info(), workerTimeline, stats.panelDefaults)
        publish {
            state.busy = false
            done(editor)
        }
    }

    fun applyPanels(editor: DesktopPanels, change: StudioPanelEdit, names: PanelNames) = edit(exclusive = true) {
        val plan = editor.plan(change, names) ?: return@edit false
        Core.applyPanels(plan)
    }

    fun properties(done: (RasterMetadata) -> Unit) {
        val view = StudioProjectView(state)
        captureDocument {
            val metadata = projectMetadata(view).copy(author = sourceAuthor)
            publish {
                state.busy = false
                done(metadata)
            }
        }
    }

    fun checkGallery(batch: GalleryImport, done: (GalleryImportResult) -> Unit) = submit(true) {
        val result = batch.checkFiles { count -> publish { batch.checked = count } }
        publish {
            state.busy = false
            done(result)
        }
    }

    fun checkStartupDraft(done: (RecoveryStore.Draft) -> Unit) = submit(true) {
        val draft = recovery.startupDraft()
        publish {
            state.busy = false
            if (draft != null) done(draft)
        }
    }

    fun updateSnapshotLimit(limit: Int, done: (List<FileVersion>) -> Unit) {
        if (disposed || limit !in SnapshotLimits.choices || limit == state.autoSaveMaxSnapshots) return
        state.autoSaveMaxSnapshots = limit
        // Serialize with checkpoint publication without committing an in-progress drawing operation.
        engine.execute {
            try {
                recovery.retainSnapshots(limit)
            } catch (failure: Exception) {
                warnRecovery(failure)
            }
            val retained = recovery.snapshots()
            publish { if (state.autoSaveMaxSnapshots == limit) done(retained) }
        }
    }

    fun clearRecoveryHistory(
        files: List<FileVersion>, snapshots: List<FileVersion>,
        done: (List<FileVersion>, List<FileVersion>) -> Unit,
    ) = submit(true) {
        val failure = try {
            recovery.clearHistory(files, snapshots, recoveredFile)
            null
        } catch (cause: IOException) {
            cause
        }
        // The next timer must be able to protect the same unsaved revision again.
        val retained = recovery.snapshots()
        if (retained.isEmpty()) {
            checkpointVersion = null
            publish { state.hasCheckpoint = false }
        }
        // Even a failed batch can have removed entries before a filesystem error.
        val copies = recovery.history(recoveredFile)
        publish {
            state.busy = false
            done(copies, retained)
            if (failure != null) error = SessionError(Res.string.file_error, failure)
        }
    }

    fun recoveryCopies(done: (List<FileVersion>, List<FileVersion>) -> Unit) = submit(true) {
        val copies = recovery.history(recoveredFile)
        val snapshots = recovery.snapshots()
        publish {
            state.busy = false
            done(copies, snapshots)
        }
    }

    fun copySnapshot(snapshot: FileVersion, destination: FileVersion, done: (FileVersion) -> Unit) = submit(true) {
        val copy = recovery.copySnapshot(snapshot, destination)
        publish {
            state.busy = false
            rememberFile(copy.path.toFile())
            done(copy)
        }
    }

    fun discardRecovery(file: File, done: () -> Unit) = submit(true) {
        recovery.discard(file)
        publish {
            state.busy = false
            done()
        }
    }

    /** The discard/save decision was made after draining the last pen-up. Keep the application session alive. */
    fun returnHome() = submit(true, leave = true) {
        references.detach()
        clearRecovery(includeRestored = true)
        closeDocument()
        savedTarget = null
        templateSource = null
        libraryReady = false
        publish {
            // The next canvas reloads the smudge preset from edits, even if the tool never changed.
            state.rememberPresetEdits()
            history.reset()
            frames.present(emptyList())
            canvasCard = null
            savedArtwork = null
            canvasEntrance = CanvasEntrance.Document
            recentFilter = null
            publishedSelectionRevision = 0L
            state.transformSelectionPending = false
            publishedDocument = null
            state.animation.timeline = null
            timelineAudio.update(emptyList())
            state.animation.hasClipboard = false
            state.document = StudioDocument(0, 0, emptyList(), -1, false, false, false)
            state.layerComps = LayerComps()
            state.pigmentMixing = false
            state.clearOverlayPanels()
            state.resetReferenceWindow()
            state.selectionPreview = null
            state.selectionMaskImage = null
            state.selectionPreviewMask = null
            state.guidePanelOpen = false
            state.savedSelections.publish(emptyList(), reset = true)
            state.sampling.syncReference(null, reset = true)
            state.lasso.clear()
            state.measure.clear()
            state.editingText = false
            recovered = false
            target = null
            source = null
            state.busy = false
        }
    }

    fun prepareClose(done: () -> Unit) = submit(true, leave = true) {
        clearRecovery(includeRestored = true)
        recovery.close()
        closeDocument()
        publish(done)
    }

    private fun publish(update: () -> Unit) = EventQueue.invokeLater {
        if (!disposed) update()
    }

    private fun snapshot(
        info: DocumentInfo, version: DesktopProjectStats.Version, reset: Boolean, stroke: Boolean,
        strokeTargets: Set<Int>,
    ) = StudioDocument(
        info.width, info.height, layers.read(info, reset, stroke, strokeTargets),
        info.active, info.canUndo, info.canRedo, version != savedVersion,
        info.selection?.let { CanvasArea(it.x, it.y, it.width, it.height, it.shape) },
    )

    private fun choosePreset(filename: String) {
        if (state.presets.raster.available) {
            chooseRasterPreset(filename)
            return
        }
        state.rememberPresetEdits()
        val erasing = state.eraserActive
        val smudge = state.smudgeActive
        val presets = DesktopPresetSnapshot(state.presets)
        val catalog = presets.catalog
        val patterns = state.presets.customPatterns.keys
        val tips = state.presets.customMaskTips.keys
        submit(true) {
            val result = presets.load(filename, patterns, tips)
            loadedPreset = result?.preset?.filename
            if (result != null) {
                appliedDynamics = null
                creationStats?.recordBrush(catalog.displayName(filename))
            }
            publish {
                if (result == null) {
                    error = SessionError(Res.string.preset_failed)
                } else {
                    state.presets.recent = (listOf(filename) + state.presets.recent).distinct().take(20)
                    if (erasing) {
                        state.eraserUsePreset(result.preset, result.defaults)
                    } else if (smudge && result.preset.dynamics.smudgeActive) {
                        state.smudgeUsePreset(filename, result.preset, result.defaults)
                    } else {
                        state.tool = StudioTool.Brush
                        state.brushUsePreset(result.preset, result.defaults)
                    }
                    state.actions.brushSelected(catalog.displayName(filename))
                }
                state.busy = false
            }
        }
    }

    private var libraryReady = false
    private var loadedPreset: String? = null
    private var appliedDynamics: String? = null
    private var loadedRaster: LoadedRasterStamp? = null

    private fun chooseRasterPreset(filename: String) {
        val catalog = state.presets.catalog
        submit(true) {
            val next = DesktopBundledStamps.load(catalog, filename)
            if (next != null) creationStats?.recordBrush(next.stamp.name)
            publish {
                if (next == null || !state.activateRasterPreset(next.stamp)) {
                    error = SessionError(Res.string.preset_failed)
                } else {
                    loadedRaster = next
                    state.presets.recent = (listOf(filename) + state.presets.recent).distinct().take(20)
                    state.actions.brushSelected(next.stamp.name)
                }
                state.busy = false
            }
        }
    }

    private fun stampMask(id: String): ByteArray? = if (state.presets.raster.current != null) {
        loadedRaster?.takeIf { it.stamp.id == id }?.mask
    } else tipMask(id)

    // Called on the engine thread by both the document stroke and the isolated preview.
    private fun applyDynamics(preset: StudioPreset, secondary: Int): Boolean {
        // Krita keeps a single paintop. Each freehand tool remembers its own preset.
        if (loadedPreset != preset.filename) {
            val source = state.presets.catalog.source(preset.filename)
            loadedPreset = null
            appliedDynamics = null
            if (source !in Core.presetNames || Core.loadKritaPreset(source) == null) return false
            loadedPreset = preset.filename
        }
        val options = preset.dynamics.encodedForStroke(secondary)
        if (appliedDynamics == options) return true
        if (!Core.setPresetDynamics(options)) return false
        appliedDynamics = options
        return true
    }

    private val surfaces = DesktopRasterSurface(brushAssets)

    fun brushPreview() = DesktopScratchpad(state, engine, ::publish, ::applyDynamics, surfaces, { id ->
        stampMask(id).also { if (it == null) error = SessionError(Res.string.tip_missing) }
    }) { fail(it, false) }

    private fun prepareLibrary(presets: DesktopPresetSnapshot) {
        if (libraryReady) return
        val krita = Core.hasKritaBrushes()
        val layerModes = Core.BLEND_MODES.map { checkNotNull(LayerMode.fromId(it)) }
        val portable = !krita && brushAssets != null
        val names = if (portable) DesktopBundledStamps.names else Core.presetNames
        val saved = presets.active
        val patterns = brushAssets?.fillPatterns?.restore().orEmpty()
        val tips = brushAssets?.tips?.restore().orEmpty()
        val first = if (initialBrushPending && krita && saved == null && state.stamps.selectedId == null) {
            loadInitialBrush(names)
        } else null
        val raster = if (portable && state.stamps.customId == null) {
            val id = presets.rasterId ?: if (initialBrushPending && saved == null) {
                DesktopBundledStamps.initial
            } else null
            id?.let { DesktopBundledStamps.load(presets.catalog, it) }
        } else null
        val restored = saved?.let { presets.load(it.filename, patterns.keys, tips.keys, it) }
        // A pen tail can start erasing without selecting the toolbar eraser first.
        val eraser = if (krita) {
            state.preferredEraserPreset(names)?.let { presets.load(it, patterns.keys, tips.keys) }
        } else null
        val smudge = if (krita && state.smudgeActive) {
            state.preferredSmudgePreset(names)?.let { presets.load(it, patterns.keys, tips.keys) }
                ?.takeIf { it.preset.dynamics.smudgeActive }
        } else null
        loadedPreset = if (state.smudgeActive) smudge?.preset?.filename else eraser?.preset?.filename
        appliedDynamics = null
        libraryReady = true
        publish {
            state.layerBlendModes = layerModes
            val fill = state.sampling.fill
            val composite = if (fill.composite == "difference") "diff" else fill.composite
            if (layerModes.none { it.id == composite }) state.sampling.fill = fill.copy(composite = "normal")
            state.kritaAvailable = krita
            state.presets.raster.available = portable && names.isNotEmpty()
            state.presets.names = names
            state.presets.maskTips = DesktopNativeLibrary.maskTips
            state.presets.customMaskTips = tips
            state.presets.maskTipThumbnail = if (brushAssets != null) brushAssets.tips::thumbnail
            else ::desktopMaskTipThumbnail
            state.presets.patterns = DesktopNativeLibrary.patterns
            state.presets.customPatterns = patterns
            val textures = patterns.keys + DesktopNativeLibrary.patterns
            val maskTips = tips.keys + DesktopNativeLibrary.maskTips
            state.rasterSurface = state.rasterSurface.withAvailableAssets(textures, maskTips)
            state.eraser.surface = state.eraser.surface.withAvailableAssets(textures, maskTips)
            state.presets.patternThumbnail = if (brushAssets != null) brushAssets.patterns::thumbnail
            else ::desktopPatternThumbnail
            state.presets.defaults = (restored ?: first)?.defaults
            if (first != null) {
                state.brushUsePreset(first.preset, first.defaults)
                state.presets.category = BrushGroupIds.BASIC
            } else {
                state.presets.active = restored?.preset
            }
            if (!krita && state.tip == BrushTip.Krita) state.tip = BrushTip.Round
            if (raster != null && state.activateRasterPreset(raster.stamp, restore = presets.rasterId != null)) {
                loadedRaster = raster
                if (presets.rasterId == null) state.presets.category = BrushGroupIds.BASIC
            } else {
                state.presets.raster.pendingId = null
            }
            if (eraser != null) state.eraserUsePreset(eraser.preset, eraser.defaults)
            if (smudge != null) state.smudgeUsePreset(smudge.preset.filename, smudge.preset, smudge.defaults)
        }
    }

    fun inspectHistory(ready: (DesktopHistory.Snapshot) -> Unit) = submit(exclusive = true) {
        val doc = checkNotNull(workerDocument)
        val info = Core.info()
        val snapshot = DesktopHistory.Snapshot(doc, info.undoCount, info.redoCount)
        publish {
            state.busy = false
            ready(snapshot)
        }
    }

    fun releaseCaches(done: () -> Unit) = submit(exclusive = true) {
        display.releaseTransfer()
        selectionMasks.clear()
        previews.clear()
        surfaces.releaseDecodedAssets()
        publish {
            state.presets.releaseAssetPreviews()
            state.busy = false
            done()
        }
    }

    fun canClearHistory(snapshot: DesktopHistory.Snapshot) =
        !disposed && !state.busy && !drawing && error == null && !history.pending &&
            !state.lasso.active && state.selectionPreview == null &&
            !state.colorPreviewVisible && (snapshot.undo > 0 || snapshot.redo > 0) &&
            state.document == snapshot.document

    fun clearUndoHistory(snapshot: DesktopHistory.Snapshot, done: (DesktopHistory.Snapshot?) -> Unit) {
        if (!canClearHistory(snapshot)) return
        submit(exclusive = true) {
            // An edit or a reopen can give an identical-looking document a different history.
            val next = snapshot.document.copy(canUndo = false, canRedo = false)
            val cleared = !inStroke && workerDocument === snapshot.document &&
                Core.clearUndoHistory(snapshot.undo, snapshot.redo)
            if (cleared) workerDocument = next
            publish {
                state.busy = false
                if (cleared) {
                    history.reset()
                    publishedDocument = next
                    state.document = next
                    done(DesktopHistory.Snapshot(next, 0, 0))
                } else {
                    error = SessionError(Res.string.engine_rejected)
                    done(null)
                }
            }
        }
    }

    /** Serialized with edits. Changing the bound cannot affect the document revision or the redo chain. */
    fun updateUndoLimit(steps: Int) {
        if (disposed) return
        state.history.dismiss()
        engine.execute { if (workerDocument != null) Core.setUndoLimit(steps) }
    }

    private fun updatePigmentMixing(enabled: Boolean) {
        if (state.document.current == null) return
        edit {
            if (enabled == (stats.pigmentMixing == true)) return@edit true
            if (!Core.setPigmentMixing(enabled)) return@edit false
            stats.pigmentMixing = enabled
            true
        }
    }

    private fun refresh(
        opening: DesktopPresetSnapshot? = null, stroke: Boolean = false, strokeTargets: Set<Int> = emptySet(),
        recording: TimelineAudioImport? = null,
        done: (DocumentInfo) -> Unit = {},
    ) {
        val reset = opening != null
        if (opening != null) {
            Core.setUndoLimit(state.maxUndoSteps)
            check(Core.setAutoKeyframes(!state.animation.manualKeyframes))
            autoSave.reset()
            prepareLibrary(opening)
        }
        val info = stats.syncComps(Core.info(), workerDocument.takeUnless { reset })
        if (!reset && info.revision != workerRevision) {
            stats.changed(info.revision, stroke)
            autoSave.changed(stroke)
        }
        val version = stats.version(info.revision)
        val timeline = Core.timeline()
        val hasFrameClipboard = timeline != null && Core.hasTimelineClipboard()
        // Time changes can switch the pixels without changing the editable document revision.
        val oldTimeline = workerTimeline
        if (oldTimeline != null && timeline != null && oldTimeline.current != timeline.current &&
            timeline.tracks.any {
                oldTimeline.exposureAt(it, oldTimeline.current) != timeline.exposureAt(it, timeline.current)
            }
        ) layers.clear()
        workerTimeline = timeline
        val doc = snapshot(info, version, reset, stroke, strokeTargets)
        val selectionRevision = Core.selectionRevision()
        val selectionImage = selectionMasks.committed(doc, selectionRevision, reset)
        val pendingSelection = Core.hasTransformSelection()
        val saved = savedSelections.read(info, reset)
        if (reset) timelapseRecorder?.begin(savedTarget?.version)
        else if (workerRevision != info.revision) timelapseRecorder?.changed(info.width, info.height)
        workerDocument = doc
        workerRevision = info.revision
        if (!doc.modified && checkpointVersion != null) clearRecovery()
        val checkpointIsCurrent = version == checkpointVersion
        val view = if (reset || timeline != null && oldTimeline == null) {
            display.settings.copy(mode = FrameMode.ALL, solo = null)
        } else display.settings.normalized(doc)
        val showOnion = timelineOnionEnabled && !reset && timeline != null
        if (reset || timeline == null) shiftTraceActive = false
        val onion = if (shiftTraceActive) null else timeline?.let { timelineOnion.timelineProjection(it, doc, showOnion) }
        val tiles = display.update(doc, view, reset, onion)
        timelineOnionEnabled = showOnion
        val openingView = if (reset) stats.openingView else null
        publish {
            if (reset) {
                history.reset()
                state.animation.resetDocument()
                state.clearOverlayPanels()
                state.lasso.clear()
                state.measure.clear()
                state.resetReferenceWindow()
            }
            state.flipbook.display = view
            if (tiles != null) frames.present(tiles)
            state.layerSliders.cancel()
            layerPreview.clear()
            textEditor.revision = info.revision
            // Only a new selection revision can offer a new mask. An older queued refresh
            // must not re-enable a prompt already consumed on the UI thread.
            if (!pendingSelection || selectionRevision != publishedSelectionRevision) {
                state.transformSelectionPending = pendingSelection
            }
            publishedSelectionRevision = selectionRevision
            state.selectionMaskImage = selectionImage
            publishedDocument = doc
            state.animation.thumbnailRevision = info.revision
            state.animation.timeline = timeline
            if (reset || oldTimeline?.audio !== timeline?.audio) {
                timelineAudio.update(timeline?.audio.orEmpty(), recording)
            }
            state.animation.hasClipboard = hasFrameClipboard
            state.animation.onionSkin = showOnion
            state.document = doc
            if (openingView != null) state.restoreProjectView(openingView)
            if (reset && timeline != null) state.showPanel(DockItem.TIMELINE)
            state.pigmentMixing = version.pigmentMixing
            state.layerComps = version.layerComps
            if (reset) {
                canvasIdentity = Any()
                canvasCard = null
                savedArtwork = null
                canvasEntrance = CanvasEntrance.Document
                recentFilter = null
                state.markedLayerIds = emptySet()
            }
            state.sampling.syncReference(doc.referenceLayer?.id, reset)
            state.savedSelections.publish(saved, reset)
            state.hasCheckpoint = checkpointIsCurrent
            done(info)
        }
    }

    private fun fail(cause: Throwable, exclusive: Boolean) {
        // These preflights precede the edit. Keep the current history session and undo cursor intact.
        if (cause is FileFailure &&
            (cause.issue == FileError.ANIMATION_MASK || cause.issue == FileError.ANIMATION_PATTERN)
        ) {
            publish {
                if (exclusive) state.busy = false
                error = SessionError(fileMessage(cause.issue))
            }
            return
        }
        val message = when (cause) {
            is SrtImportException -> SessionError(
                when (cause.reason) {
                    SrtImportException.Reason.INVALID -> Res.string.srt_error_invalid
                    SrtImportException.Reason.TOO_LARGE -> Res.string.srt_error_large
                    SrtImportException.Reason.OVERLAP -> Res.string.srt_error_overlap
                    SrtImportException.Reason.FRAME_COLLISION -> Res.string.srt_error_frames
                },
            )
            is LinkageError -> SessionError(Res.string.engine_failure, cause.cause ?: cause)
            is IOException -> SessionError(Res.string.file_error, cause)
            else -> SessionError(Res.string.engine_rejected, cause)
        }
        publish {
            if (exclusive) {
                pendingCanvas = null
                state.busy = false
            }
            history.reset()
            state.layerSliders.cancel()
            layerPreview.clear()
            state.panelEvasion.cancel()
            state.vectorGesture.clear()
            error = message
        }
    }

    /** Drain queued pen-up and edits before inspecting the dirty bit or changing files. */
    fun settled(then: () -> Unit) {
        if (state.busy || disposed) return
        state.layerSliders.finish(::layer)
        if (state.quickShape.active) state.quickShape.keepFreehand() else up()
        if (state.typography.active) return state.typography.finish(true) { settled(then) }
        state.commitGradient()
        state.commitShape()
        if (state.shape.active) return
        state.busy = true
        engine.execute {
            publish {
                state.busy = false
                if (error == null) then()
            }
        }
    }

    /** Do not show the replay until the last pen-up and its pending capture have drained. */
    fun reviewRecording(done: () -> Unit) = settled {
        submit(true) {
            timelapseRecorder?.flush()
            publish {
                state.busy = false
                done()
            }
        }
    }

    private fun captureDocument(block: () -> Unit) {
        // Wait for the actual edit (including possible rejection) before serializing the document.
        if (state.layerSliders.dragging || state.shape.active) settled { submit(true, block = block) }
        else submit(true, block = block)
    }

    private fun submit(
        exclusive: Boolean = false, historyStep: Boolean = false, loading: PendingCanvas? = null,
        leave: Boolean = false, block: () -> Unit,
    ) {
        if (disposed || state.busy || drawing) return
        if (state.typography.active) {
            state.typography.finish(!historyStep) { submit(exclusive, historyStep, loading, leave, block) }
            return
        }
        state.commitGradient()
        if (state.shape.active) {
            if (historyStep) return
            state.commitShape()
            if (state.shape.active) return
        }
        state.layerSliders.cancel()
        if (!historyStep) state.history.dismiss()
        if (leave) {
            state.layerHit.dismiss()
            references.flush(source)
        }
        if (exclusive || historyStep) state.layerFlash.cancel()
        if (exclusive) {
            pendingCanvas = loading
            state.busy = true
        }
        engine.execute {
            try {
                block()
            } catch (failure: Exception) {
                fail(failure, exclusive)
            } catch (failure: LinkageError) {
                fail(failure, exclusive)
            }
        }
    }

    private fun submitCanvas(loading: PendingCanvas, block: (DesktopPresetSnapshot) -> Unit) {
        val presets = DesktopPresetSnapshot(state.presets)
        submit(true, leave = true, loading = loading) { block(presets) }
    }

    fun create(
        width: Int, height: Int, transparent: Boolean = false, dpi: Int = 300,
        pigmentMixing: Boolean = false, entrance: CanvasEntrance = CanvasEntrance.QuickCreate,
        animation: Boolean = false, done: () -> Unit = {},
    ) = submitCanvas(PendingCanvas(entrance)) { presets ->
        val metadata = RasterMetadata(dpi = dpi, pigmentMixing = pigmentMixing.takeIf { it })
        check(Core.newDocument(width, height, if (transparent) 0 else -1, "$layerLabel 1", backgroundLabel))
        if (pigmentMixing) check(Core.setPigmentMixing(true))
        if (animation) {
            // Initialize the first drawing as a key without leaving a synthetic undo step.
            val initial = Core.info()
            val id = initial.layers[initial.active].id
            check(Core.editTimeline(initial.revision, id, TimelineAction.Enable.code, 0, 0))
            val ready = Core.info()
            if (ready.canUndo) check(Core.clearUndoHistory(ready.undoCount, ready.redoCount))
        }
        references.detach()
        clearRecovery(includeRestored = true)
        val revision = Core.info().revision
        savedTarget = null
        templateSource = null
        sourceAuthor = null
        stats.load(metadata, revision)
        savedVersion = stats.version(revision)
        creationStats?.recordCanvas()
        refresh(opening = presets) {
            pendingCanvas = null
            canvasEntrance = entrance
            recovered = false
            target = null
            source = null
            state.busy = false
            done()
        }
    }

    /** Reload this artwork in place. The original on disk is only changed by an explicit save. */
    fun restoreSnapshot(snapshot: FileVersion, done: () -> Unit) =
        submitCanvas(PendingCanvas(CanvasEntrance.DirectOpen)) { presets ->
            recovery.requireSnapshot(snapshot)
            val loaded = runTimelineTask { task ->
                openForDisplay(snapshot, task, recovery = true)
            } ?: return@submitCanvas
            val metadata = (loaded as? OpenedDocument)?.metadata ?: throw FileFailure(FileError.RECOVERY, null)
            val revision = Core.info().revision
            stats.load(metadata, revision)
            savedVersion = null
            // When rolling back, the next autosave should make this version the startup candidate.
            checkpointVersion = stats.version(revision).takeIf { recovery.snapshots().firstOrNull() === snapshot }
            refresh(opening = presets) {
                canvasEntrance = CanvasEntrance.DirectOpen
                pendingCanvas = null
                state.busy = false
                done()
            }
        }

    fun open(
        file: File, restore: Boolean = false, asTemplate: Boolean = false,
        imagePigmentMixing: Boolean = false, gallery: CanvasCard? = null,
        expected: FileVersion? = null, onTimeline: ((TimelineSource) -> Unit)? = null,
        editCopy: TimelineSource? = null, done: () -> Unit = {},
    ) = submitCanvas(when {
        asTemplate -> PendingCanvas(CanvasEntrance.Import)
        restore || gallery == null -> PendingCanvas(CanvasEntrance.DirectOpen)
        else -> PendingCanvas(CanvasEntrance.Document, gallery.openedAt, gallery.focus)
    }) { presets ->
        require(!restore || !asTemplate)
        val beforeOpen = FileVersion.observe(file, expected)
        if (restore) {
            if (expected == null) recovery.requireOffered(file) else recovery.requireOffered(expected)
        }
        val independent = restore || asTemplate
        val opened = if (!asTemplate && file.extension.equals("revp", true)) {
            runTimelineTask { task -> openForDisplay(beforeOpen, task, editCopy, restore) } ?: return@submitCanvas
        } else DocumentFiles.load(file)
        val (writable, metadata, importedClonePixels, animated, finiteCopy) = when (opened) {
            is TimelineSource -> {
                if (onTimeline == null) throw FileFailure(FileError.FEATURES, null)
                publish {
                    pendingCanvas = null
                    state.busy = false
                    rememberFile(file)
                    onTimeline(opened)
                }
                return@submitCanvas
            }
            is OpenedDocument -> opened
        }
        val reference = references.read(file.takeUnless { independent })
        savedTarget = if (writable && !independent) SavedTarget(beforeOpen, animated) else null
        clearRecovery(includeRestored = recoveredFile != file)
        recoveredFile = file.takeIf { restore }
        templateSource = file.takeIf { asTemplate }
        val revision = Core.info().revision
        sourceAuthor = metadata.author.takeUnless { independent }
        val initial = if (asTemplate) {
            val pigment = metadata.pigmentMixing ?: imagePigmentMixing.takeIf { it }
            if (pigment == true && metadata.pigmentMixing != true) check(Core.setPigmentMixing(true))
            RasterMetadata(dpi = metadata.dpi, pigmentMixing = pigment, layerComps = metadata.layerComps)
        } else metadata
        stats.load(initial, revision)
        if (asTemplate) creationStats?.recordCanvas()
        savedVersion = if (independent) null else stats.version(revision)
        refresh(opening = presets) {
            canvasEntrance = checkNotNull(pendingCanvas).entrance
            pendingCanvas = null
            if (!independent) canvasCard = gallery
            recovered = restore
            source = file.takeUnless { independent }
            references.restore(reference)
            target = file.takeIf { writable && !independent }
            state.busy = false
            if (!independent) rememberFile(file)
            if (finiteCopy) state.actions.infiniteCopyImported(importedClonePixels)
            else if (importedClonePixels) state.actions.clonePixelsImported()
            done()
        }
    }

    fun saveTemplate(store: DesktopTemplateStore, details: TemplateDetails, done: () -> Unit) = captureDocument {
        store.capture(details, stats.dpi, checkNotNull(workerDocument).structured, stats.pigmentMixing, stats.layerComps)
        publish {
            state.busy = false
            done()
            state.actions.templateSaved()
        }
    }

    // Apply display-only changes without touching the revision, undo stack or drawing clock.
    fun showFrames(view: FrameDisplay, done: () -> Unit = {}) = submit(true) {
        val doc = checkNotNull(workerDocument)
        val next = view.normalized(doc)
        val onion = if (shiftTraceActive) null else workerTimeline?.let {
            timelineOnion.timelineProjection(it, doc, timelineOnionEnabled)
        }
        val tiles = display.update(doc, next, timeline = onion)
        publish {
            if (tiles != null) frames.present(tiles)
            state.flipbook.display = next
            state.busy = false
            done()
        }
    }

    private fun setManualKeyframes(manual: Boolean) = submit(true) {
        check(Core.setAutoKeyframes(!manual))
        publish {
            state.animation.manualKeyframes = manual
            state.busy = false
        }
    }

    private fun showShiftTrace(active: Boolean) = submit(true) {
        val doc = checkNotNull(workerDocument)
        // Suppress pinned tracks as well as the active layer. Their saved flags stay unchanged.
        val onion = if (active) null else workerTimeline?.let {
            timelineOnion.timelineProjection(it, doc, timelineOnionEnabled)
        }
        val tiles = display.update(doc, display.settings, timeline = onion)
        shiftTraceActive = active
        publish {
            if (tiles != null) frames.present(tiles)
            state.busy = false
        }
    }

    private fun showTimelineOnion(enabled: Boolean, settings: OnionSettings) = submit(true) {
        val doc = checkNotNull(workerDocument)
        val onion = if (shiftTraceActive) null else settings.timelineProjection(checkNotNull(workerTimeline), doc, enabled)
        val tiles = display.update(doc, display.settings, timeline = onion)
        timelineOnion = settings
        timelineOnionEnabled = enabled
        publish {
            if (tiles != null) frames.present(tiles)
            state.animation.onionSettings = settings
            state.animation.onionSkin = enabled
            state.busy = false
        }
    }

    fun editTimeline(input: TimelineEdit) {
        val doc = publishedDocument ?: return
        if (drawing || state.busy || state.transformSelectionPending || state.lasso.active) return
        val command = DesktopTimelineCommand(input, doc)
        val failure = when (input) {
            is TimelineEdit.SplitCaption -> Res.string.srt_error_split
            is TimelineEdit.Motion -> Res.string.anim_motion_error
            else -> Res.string.engine_rejected
        }
        edit(command.exclusive, command.selecting, onAccepted = { command.applied(state) }, failure = failure) {
            command.run(workerDocument, workerRevision, workerTimeline != null)
        }
    }

    fun importTimelineMedia(layerId: Long, time: Int, fps: Int, files: List<FileVersion>) {
        val doc = publishedDocument ?: return
        if (drawing || state.busy || state.transformSelectionPending || state.lasso.active || files.isEmpty()) return
        val inputs = files.toList()
        submit(true) {
            if (workerDocument !== doc) throw FileFailure(FileError.CHANGED, null)
            val firstTrack = workerTimeline == null
            if (firstTrack) checkAnimationAssets()
            val count = runTimelineTask { task ->
                importTimelineFrames(inputs, workerRevision, layerId, time, fps, doc.width, doc.height, task)
            } ?: return@submit
            refresh {
                state.busy = false
                if (firstTrack) state.showPanel(DockItem.TIMELINE)
                state.timelineImported(count)
            }
        }
    }

    fun importTimelineAudio(file: FileVersion) {
        val doc = publishedDocument ?: return
        val timeline = state.animation.timeline ?: return
        if (state.transformSelectionPending || state.lasso.active) return
        submit(true) {
            if (workerDocument !== doc || workerTimeline != timeline) throw FileFailure(FileError.CHANGED, null)
            val recording = try {
                runTimelineTask { task -> readTimelineRecording(file, timeline, task, timelineAudio.snapshot()) }
                    ?: return@submit
            } catch (failure: FileFailure) {
                if (failure.issue == FileError.CHANGED) throw failure
                val label = if (failure.issue == FileError.LIMIT) Res.string.anim_audio_limit
                    else Res.string.anim_audio_import_failed
                publish {
                    state.busy = false
                    error = SessionError(label, failure)
                }
                return@submit
            }
            if (!Core.addTimelineAudio(workerRevision, recording.asset)) throw FileFailure(FileError.CHANGED, null)
            refresh(recording = recording) {
                state.busy = false
                state.timelineAudioChanged(added = true)
            }
        }
    }

    fun importStoryboard(name: String, file: FileVersion?, text: String?) {
        val doc = publishedDocument ?: return
        if (state.transformSelectionPending || state.lasso.active) return
        submit(true) {
            if (workerDocument !== doc) throw FileFailure(FileError.CHANGED, null)
            val cues = readStoryboard(file, text)
            val firstTrack = workerTimeline == null
            if (firstTrack) checkAnimationAssets()
            if (!Core.importStoryboard(workerRevision, name, cues)) {
                publish {
                    state.busy = false
                    error = SessionError(Res.string.srt_error_import)
                }
                return@submit
            }
            refresh {
                state.busy = false
                if (firstTrack) state.showPanel(DockItem.TIMELINE)
                state.timelineImported(cues.size)
            }
        }
    }

    fun writeStoryboard(
        destination: FileVersion, timeline: RasterTimeline, cells: Int, pageTitle: String, shotTitle: String,
    ) {
        val doc = publishedDocument ?: return
        submit(true) {
            if (workerDocument !== doc || workerTimeline != timeline) throw FileFailure(FileError.CHANGED, null)
            runTimelineTask { task ->
                exportStoryboardPdf(destination, timeline, workerRevision, cells, task, pageTitle, shotTitle)
            } ?: return@submit
            creationStats?.recordExport()
            publish { state.busy = false }
        }
    }

    fun previewTimeline(done: (ProjectTimeline) -> Unit) {
        val camera = state.animation.cameraEnabled
        submit(true) {
            val preview = runTimelineTask { task -> previewProjectTimeline(task, camera) } ?: return@submit
            publish {
                state.busy = false
                done(preview)
            }
        }
    }

    fun previewFrames(done: (Flipbook) -> Unit) {
        val pin = state.flipbook.pin
        submit(true) {
            val plan = FrameSequence.from(checkNotNull(workerDocument), pin)
            val preview = if (plan.playable) prepareFlipbook(plan) else null
            publish {
                state.busy = false
                if (preview != null) done(preview)
            }
        }
    }

    internal fun compExportRequest(single: LayerComp?): CompExportRequest? {
        val original = publishedDocument ?: return null
        if (disposed || drawing || !state.canUseLayerComps()) return null
        val comps = state.layerComps
        val items = if (single == null) comps.items else listOf(comps.current(single) ?: return null)
        if (items.isEmpty()) return null
        return CompExportRequest(original, items, archive = single == null)
    }

    internal fun canExportComps(request: CompExportRequest) =
        !disposed && !drawing && state.canUseLayerComps() && request.matches(publishedDocument, state.layerComps)

    internal fun writeComps(request: CompExportRequest, destination: FileVersion, done: () -> Unit) {
        if (!canExportComps(request)) return
        val file = destination.path.toFile()
        val originalFile = source
        val credit = state.authorProfiles.active.profile.forExport()
        val cancelled = AtomicBoolean()
        val total = request.items.size
        state.layerCompExported = false
        state.layerCompProgress = 1 to total
        state.cancelLayerCompExport = { cancelled.set(true) }
        submit(exclusive = true) {
            var saved = false
            try {
                if (file.canonicalFile == originalFile?.canonicalFile) throw FileFailure(FileError.SAVE_COPY, null)
                if (request.matches(workerDocument, stats.layerComps)) {
                    saved = exportLayerComps(
                        file, destination, request.items, request.archive, stats.dpi, credit,
                        progress = { index -> publish { state.layerCompProgress = index to total } },
                        cancelled = cancelled::get,
                    )
                    if (saved) creationStats?.recordExport()
                }
            } finally {
                publish {
                    state.layerCompProgress = null
                    state.cancelLayerCompExport = null
                }
            }
            publish {
                state.busy = false
                state.layerCompExported = saved
                if (saved) done()
            }
        }
    }

    // Engine worker. Only the timeline path publishes progress, so an ordinary open keeps its entrance.
    private fun <T : Any> runTimelineTask(block: (TimelineTask) -> T): T? {
        lateinit var task: TimelineTask
        task = TimelineTask { done, total ->
            publish {
                timelineTask = task
                timelineProgress = done to total
            }
        }
        try {
            return block(task)
        } catch (failure: FileFailure) {
            if (failure.cause !is TimelineCancelled) throw failure
            publish {
                pendingCanvas = null
                state.busy = false
            }
            return null
        } finally {
            publish {
                timelineProgress = null
                timelineTask = null
            }
        }
    }

    fun writeTimeline(
        source: TimelineSource, destination: FileVersion, mode: AnimationPlaybackMode, fps: Int,
        options: AnimationExportOptions? = null,
    ) = submit(true) {
        runTimelineTask { task ->
            exportTimeline(source, destination.path.toFile(), destination, mode, fps, task, timelineAudio.snapshot(), options)
        } ?: return@submit
        creationStats?.recordExport()
        publish { state.busy = false }
    }

    fun writeProjectTimeline(
        source: ProjectTimeline, destination: FileVersion, mode: AnimationPlaybackMode, fps: Int,
        options: AnimationExportOptions? = null,
    ) = submit(true) {
        runTimelineTask { task ->
            exportProjectTimeline(source, destination, mode, fps, task, timelineAudio.snapshot(), options)
        } ?: return@submit
        creationStats?.recordExport()
        publish { state.busy = false }
    }

    fun writeFrames(
        file: File, preview: Flipbook, destination: FileVersion? = null, request: AnimationExportRequest? = null,
    ) {
        val speed = request?.fps ?: state.flipbook.fps
        val mode = request?.mode ?: state.flipbook.mode
        val indices = preview.sequence.layers
        val background = preview.sequence.background
        submit(true) {
            runTimelineTask { task ->
                exportAnimation(file, indices, background, speed, mode, destination, task, request?.options)
            } ?: return@submit
            creationStats?.recordExport()
            publish { state.busy = false }
        }
    }

    fun importLayer(file: File, fit: Boolean) = submit(true) {
        importImageLayer(file, fit)
        refresh { state.busy = false }
    }

    fun save(
        file: File, export: Boolean = false, destination: FileVersion? = null,
        onOraRequired: ((FileError) -> Unit)? = null, done: () -> Unit = {},
    ) {
        val previous = source
        val reference = if (export) null else references.capture()
        val imported = previous?.takeIf { target == null }
        val activeCredit = state.authorProfiles.active.profile.forExport()
        val view = StudioProjectView(state)
        captureDocument {
            // A recovery file must not become a normal save destination or be replaced by an export.
            val protected = imported ?: recoveredFile ?: templateSource
            if (protected != null && protected.canonicalFile == file.canonicalFile) {
                publish {
                    state.busy = false
                    error = SessionError(Res.string.cannot_replace)
                }
                return@captureDocument
            }
            if (export) {
                if (file.extension.equals("revp", true)) {
                    exportInfiniteCopy(file, projectMetadata(view).copy(author = activeCredit), destination)
                } else {
                    DocumentFiles.export(file, stats.dpi, activeCredit, destination)
                }
                creationStats?.recordExport()
                publish {
                    state.busy = false
                    done()
                }
            } else {
                val saved = savedTarget
                val sameTarget = saved?.version?.path?.normalize() == file.toPath().toAbsolutePath().normalize()
                val credit = sourceAuthor?.takeIf { sameTarget || workerTimeline != null } ?: activeCredit
                val metadata = projectMetadata(view).copy(author = credit)
                timelapseRecorder?.flush()
                val report = try {
                    DocumentFiles.saveProjectWithReport(
                        file, saved?.version, metadata, destination, previousAnimated = saved?.animated == true,
                    )
                } catch (failure: FileFailure) {
                    // The REVP encoder can only discover these limits while reading the actual layer data.
                    if (workerTimeline != null || onOraRequired == null ||
                        (failure.issue != FileError.REVP_MASK && failure.issue != FileError.REVP_LIMIT)
                    ) throw failure
                    publish {
                        state.busy = false
                        onOraRequired(failure.issue)
                    }
                    return@captureDocument
                }
                if (reference != null) {
                    if (previous != null && previous != file) references.write(previous, reference)
                    references.write(file, reference)
                }
                val version = report.version
                savedTarget = SavedTarget(version, report.animated)
                timelapseRecorder?.saved(version)
                sourceAuthor = credit
                creationStats?.flush()
                clearRecovery(includeRestored = true)
                savedVersion = stats.version(Core.info().revision)
                autoSave.reset()
                refresh { info ->
                    recovered = false
                    source = file
                    target = file
                    // Keep the successful write's metadata without reopening the archive on the return path.
                    val entry = version.path.normalize().toFile()
                    savedArtwork = HomeArtwork(
                        entry.path, entry.nameWithoutExtension, version.modifiedMillis ?: 0L,
                        info.width, info.height, info.layers.size, metadata.elapsedSeconds ?: 0,
                        entry.parentFile?.name.orEmpty(), metadata.strokeCount ?: 0, version.sizeBytes ?: 0,
                        metadata.createdTime ?: 0L, metadata.dpi, state.animation.timeline?.artworkAnimation(),
                    )
                    state.busy = false
                    rememberFile(file)
                    if (file.extension.equals("revp", true)) {
                        state.actions.revpSaved(
                            clones = info.layers.any { it.node.kind == LayerKind.Clone },
                            localSelections = state.savedSelections.items.any { it.hostId != null },
                            maskDefaults = report.maskDefaults,
                        )
                    }
                    done()
                }
            }
        }
    }

    private fun edit(
        exclusive: Boolean = false,
        selecting: Boolean = false,
        onAccepted: (changed: Boolean) -> Unit = {},
        failure: org.jetbrains.compose.resources.StringResource = Res.string.engine_rejected,
        operation: () -> Boolean,
    ) {
        val request = state.layerFlash.begin(selecting, state.appearance.speed)
        submit(exclusive) {
            val previous = if (request != null) workerDocument?.current?.id else null
            val before = workerRevision
            val accepted = operation()
            refresh { info ->
                if (exclusive) state.busy = false
                if (accepted) onAccepted(info.revision != before) else error = SessionError(failure)
            }
            // Queue the normal selection first. A late hint cannot change or delay the selected layer.
            if (accepted && request != null && !request.cancelled) {
                val doc = workerDocument ?: return@submit
                val mask = layers.flash(doc, previous, request) ?: return@submit
                publish {
                    if (state.document.current?.id == doc.current?.id) state.layerFlash.publish(request, mask)
                }
            }
        }
    }

    fun layer(change: LayerEdit) {
        if (state.typography.active) {
            val before = state.document
            state.typography.finish(true) {
                change.afterTextCommit(before, state.document)?.let(::layer)
            }
            return
        }
        // The UI may still show the snapshot from before a queued move, removal or undo.
        // Never reinterpret a click on a stale row as an edit to its new occupant.
        val original = state.document
        val snapshot = original.layers
        val layer = snapshot.getOrNull(change.index) ?: return
        val id = layer.id
        if (change is LayerEdit.Composition) {
            if (!state.canUseLayerComps() || change.index != original.active) return
            val source = publishedDocument ?: return
            edit {
                if (workerDocument !== source) return@edit true
                val before = stats.layerComps
                val accepted = stats.editComp(change.change)
                if (before != stats.layerComps) autoSave.changed(stroke = false)
                accepted
            }
            return
        }
        if (layer.isBackground &&
            (change is LayerEdit.Rename || change is LayerEdit.Opacity || change is LayerEdit.Blend)
        ) return
        if (change is LayerEdit.Stroke) {
            if (disposed || state.busy || drawing || !original.canEditStroke(change.index, change.layerId)) return
            val source = publishedDocument ?: return
            if (source != original || layer.node.stroke == change.style) return
            layerPreview.commit(change)
            edit {
                // A queued undo, layer switch or timeline change must not apply a stale style to new ink.
                workerDocument !== source || applyLayerEdit(change)
            }
            return
        }
        if (change is LayerEdit.Opacity) {
            if (change.mask != layer.node.maskSelected) return
            if (change.mask && !original.canEditMaskOpacity(change.index)) return
            if (!change.mask && !disposed && !state.busy && !drawing) layerPreview.commit(change)
        }
        val action = (change as? LayerEdit.Action)?.command
        val node = (change as? LayerEdit.Node)?.action
        if (layer.targetsVector && change is LayerEdit.Action &&
            (action == Command.Clear || action == Command.FlipLayerH || action == Command.FlipLayerV)
        ) {
            if (change.index != original.active || change.layerId != id || !state.available(change.command)) return
            val selection = publishedSelectionRevision
            edit(exclusive = true, onAccepted = { changed ->
                if (changed && action == Command.Clear) state.actions.layerCleared(mask = false)
            }) {
                if (workerDocument != original || selection != Core.selectionRevision()) return@edit true
                val result = if (action == Command.Clear) DesktopInkEdits.clear(id)
                    else DesktopInkEdits.flip(id, horizontal = action == Command.FlipLayerH)
                if (result == InkResult.Empty && original.selection != null) publish { state.actions.emptyEraseSelection() }
                result != InkResult.Rejected
            }
            return
        }
        if (layer.node.maskSelected && (change is LayerEdit.Pattern || node == NodeAction.SetFill)) return
        if (change is LayerEdit.Pattern &&
            (change.layerId != id || original.active != change.index || !layer.node.fill)
        ) return
        if (change is LayerEdit.Action || change is LayerEdit.Remove || change is LayerEdit.Pattern ||
            (change is LayerEdit.Opacity && change.mask) || node == NodeAction.SetMaskOpacity ||
            node == NodeAction.SetAlpha || node == NodeAction.ApplyMask || node == NodeAction.SetFill ||
            node == NodeAction.ClearMask || node == NodeAction.RemoveMask
        ) {
            if (change is LayerEdit.Action && change.layerId != id) return
            val removing = change is LayerEdit.Remove
            val timeline = state.animation.timeline
            edit(exclusive = change is LayerEdit.Pattern || action in expensive || removing && timeline != null,
                onAccepted = { changed ->
                if (changed && (action == Command.Clear || node == NodeAction.ClearMask)) {
                    state.actions.layerCleared(mask = node == NodeAction.ClearMask)
                }
            }) {
                // A queued switch can select a mask on the same row or change the children of a group.
                // Never reinterpret an exposure delete after a seek or the removal of the last track.
                if (workerDocument != original || removing && timeline != workerTimeline) return@edit true
                applyLayerEdit(change)
            }
            return
        }
        if (change is LayerEdit.Node && change.action == NodeAction.Rasterize) {
            val timeline = state.animation.timeline
            if (!original.canRasterize(change.index, timeline)) return
            edit(exclusive = layer.node.adjustment || layer.node.stroke != null) {
                // The same stable ID can now cover different pixels, siblings or keyframes.
                if (workerDocument != original || workerTimeline != timeline) return@edit true
                applyLayerEdit(change)
            }
            return
        }
        if (change is LayerEdit.Reference) {
            submit {
                if (workerDocument?.layers?.getOrNull(change.index)?.id != id) return@submit
                val ok = applyLayerEdit(change)
                refresh { info ->
                    if (!ok) error = SessionError(Res.string.layer_reference_failed)
                    else if (change.enabled) state.sampling.marked(info.layers[change.index].name)
                }
            }
            return
        }
        val targetIndex = when (change) {
            is LayerEdit.Move -> change.to
            is LayerEdit.Node -> change.value.takeIf { change.action.targetsLayer }
            else -> null
        }
        val targetId = targetIndex?.let { snapshot.getOrNull(it)?.id ?: return }
        var selectionResult: Int? = null
        edit(selecting = change is LayerEdit.Select, onAccepted = { changed ->
            if (changed && (node == NodeAction.AddVector || node == NodeAction.AddVectorAbove) &&
                state.document.current?.targetsVector == true
            ) {
                state.vectorInkMode = StudioVectorInkMode.Draw
                state.tool = StudioTool.Brush
                if (state.brushEraseMode) state.toggleBrushEraseMode()
            }
            selectionResult?.let { state.actions.selectedFromLayer(it, state.document.selection != null) }
        }) {
            val current = workerDocument?.layers ?: return@edit true
            if (current.getOrNull(change.index)?.id != id) return@edit true
            if (change is LayerEdit.Opacity &&
                (current[change.index].node.maskSelected || current[change.index].opacity != layer.opacity)
            ) {
                return@edit true
            }
            if (targetIndex != null && current.getOrNull(targetIndex)?.id != targetId) return@edit true
            val subtree = change is LayerEdit.Branches ||
                (change is LayerEdit.Node && (change.action == NodeAction.FlattenGroup ||
                    change.action == NodeAction.StampVisible || change.action == NodeAction.StampVisibleAbove))
            if (subtree && current != snapshot) return@edit true
            if (change is LayerEdit.FromLayer && current[change.index].node.maskSelected !=
                snapshot[change.index].node.maskSelected
            ) return@edit true
            if (change is LayerEdit.Node && current[change.index] != snapshot[change.index]) {
                val action = change.action
                if (action == NodeAction.SetPassThrough || action in NodeAction.AddMask..NodeAction.RenameMask) {
                    return@edit true
                }
            }
            // A valid selection can leave the outline unchanged. Stale rows above never produce a notice.
            if (change is LayerEdit.FromLayer && change.showResult) selectionResult = change.mode
            applyLayerEdit(change)
        }
    }

    private fun applyLayerEdit(change: LayerEdit): Boolean {
        val i = change.index
        return when (change) {
            is LayerEdit.Composition -> error("Composition edits require the document snapshot")
            is LayerEdit.Branches ->
                Core.editBranches(i, change.indices.toIntArray(), change.action, change.aboveGroup, change.name)
            is LayerEdit.Node -> {
                val label = if (change.action == NodeAction.AddPaintAbove) nextPaintName() else change.name
                if (change.action == NodeAction.SetFill &&
                    workerDocument?.layers?.getOrNull(i)?.node?.kind == LayerKind.Pattern
                ) {
                    // Android changes the generator config in place. Keep future canvas margins live.
                    Core.setFillLayerPattern(i, 1, 1, intArrayOf(change.value))
                } else Core.editNode(i, change.action, change.value, label, change.mapping)
            }
            is LayerEdit.Reference -> {
                val id = workerDocument?.layers?.getOrNull(i)?.id ?: return false
                Core.setReferenceLayer(id, change.enabled)
            }
            is LayerEdit.Pattern -> {
                val tile = change.tile
                val pixels = IntArray(tile.width * tile.height)
                tile.readPixels(pixels)
                if (workerTimeline != null) checkAnimationPattern(i, tile.width, tile.height, pixels)
                Core.setFillLayerPattern(i, tile.width, tile.height, pixels)
            }
            is LayerEdit.ColorLabel -> Core.setLayerColorLabel(i, change.label)
            is LayerEdit.Action -> when (change.command) {
                Command.Clear -> Core.clearLayerAt(i)
                Command.FlipLayerH, Command.FlipLayerV -> Core.flipLayerAt(i, change.command == Command.FlipLayerH)
                Command.Duplicate -> duplicateLayer(i)
                Command.MergeDown -> Core.mergeDown(i)
                else -> false
            }
            is LayerEdit.FromLayer -> Core.selectFromLayer(i, change.mode)
            is LayerEdit.Select -> Core.selectLayer(i)
            is LayerEdit.Blend -> Core.setLayerBlendMode(i, change.mode.id)
            is LayerEdit.AlphaLock -> Core.setLayerAlphaLocked(i, change.locked)
            is LayerEdit.Lock -> Core.setLayerLocked(i, change.locked)
            is LayerEdit.Show -> Core.setLayerVisible(i, change.visible)
            is LayerEdit.Stroke -> Core.setLayerStroke(workerRevision, change.layerId, change.style)
            is LayerEdit.Opacity -> if (change.mask) Core.editNode(i, NodeAction.SetMaskOpacity, change.value)
                else Core.setLayerOpacity(i, change.value)
            is LayerEdit.Rename -> Core.renameLayer(i, change.name)
            is LayerEdit.Move -> Core.moveLayer(i, change.to)
            is LayerEdit.Remove -> {
                if (workerTimeline == null) Core.removeLayer(i)
                else Core.deleteExposure(workerRevision, workerDocument?.layers?.getOrNull(i)?.id ?: return false)
            }
        }
    }

    private fun <T : Any> filterEditor(
        original: StudioDocument, onFailure: (Throwable) -> Unit, project: (T) -> Boolean,
        render: (Int, Int, T) -> ByteArray?,
    ): DesktopEditPreview<T> {
        activeFilterPreview?.close()
        // Downsampling before filtering can lose one-pixel lines and change the blur radius.
        // With no editor bitmap the canvas keeps drawing tiles, even as the first frame loads.
        val tiled = if (maxOf(original.width, original.height) > Core.MAX_CANVAS_PREVIEW_SIDE) {
            TiledPreview<T>(filterFrames) { plan ->
                check(original == workerDocument && !inStroke)
                display.previewFilter { project(plan) }
            }
        } else null
        return DesktopEditPreview(
            original, engine, { EventQueue.invokeLater(it) }, onFailure,
            maxSide = Core.MAX_CANVAS_PREVIEW_SIDE, tiled = tiled, onClose = { activeFilterPreview = null },
            renderPixels = render,
        ).also { activeFilterPreview = it }
    }

    fun filterPreview(onFailure: (Throwable) -> Unit) =
        filterEditor<LayerFilterPreview>(state.document, onFailure, project = { plan ->
            with(plan.node) {
                Core.previewAdjustmentTiles(index, action.code, value, plan.original, mapping)
            }
        }) { w, h, plan ->
            with(plan.node) {
                Core.renderAdjustmentPreview(w, h, index, action.code, value, plan.original, mapping)
            }
        }

    fun applyFilterLayer(original: StudioDocument, node: LayerEdit.Node, done: () -> Unit = {}) = submit(true) {
        val applied = workerDocument == original && applyLayerEdit(node)
        refresh {
            state.busy = false
            if (applied) {
                if (node.action == NodeAction.SetAdjustment) recentFilter = PixelFilterPlan(node.value, node.mapping)
                done()
            } else error = SessionError(Res.string.engine_rejected)
        }
    }

    // A group or marked selection can resolve to one adjustment without making it the active row.
    private fun StudioDocument.singleAdjustment(indices: IntArray): Int? =
        indices.singleOrNull()?.takeIf { layers.getOrNull(it)?.node?.adjustment == true }

    fun pixelFilterPreview(
        targets: List<Int>, onFailure: (Throwable) -> Unit,
    ): DesktopEditPreview<PixelFilterPreview> {
        val original = state.document
        val indices = targets.toIntArray()
        val single = indices.singleOrNull() == original.active
        val frame = state.flipbook.display.projection(original)?.let { DesktopFrameProjection(it).transformView() }
        val adjustment = original.singleAdjustment(indices)
        return filterEditor<PixelFilterPreview>(original, onFailure, project = { plan ->
            val filter = plan.filter
            if (adjustment != null) {
                Core.previewAdjustmentTiles(
                    adjustment, NodeAction.SetAdjustment.code, filter.value, plan.original, filter.mapping,
                )
            } else {
                Core.previewPixelFilterTiles(indices, filter.value, plan.original, filter.mapping, frame)
            }
        }) { w, h, plan ->
            val filter = plan.filter
            when {
                adjustment != null -> Core.renderAdjustmentPreview(
                    w, h, adjustment, NodeAction.SetAdjustment.code, filter.value, plan.original, filter.mapping,
                )
                single -> Core.renderPixelFilterPreview(
                    w, h, original.active, filter.value, plan.original, filter.mapping, frame,
                )
                else -> Core.renderPixelFilterPreview(w, h, indices, filter.value, plan.original, filter.mapping, frame)
            }
        }
    }

    fun applyPixelFilter(
        original: StudioDocument, filter: PixelFilterPlan, targets: List<Int> = state.filterTargets(),
    ) {
        val indices = targets.toIntArray()
        val adjustment = original.singleAdjustment(indices)
        edit(true, onAccepted = { recentFilter = filter }) {
            if (workerDocument != original) return@edit false
            when {
                adjustment != null -> applyLayerEdit(
                    LayerEdit.Node(adjustment, NodeAction.SetAdjustment, filter.value, mapping = filter.mapping),
                )
                indices.singleOrNull() != original.active ->
                    Core.applyPixelFilter(indices, filter.value, filter.mapping)
                else -> Core.applyPixelFilter(original.active, filter.value, filter.mapping)
            }
        }
    }

    fun tonePreview(onFailure: (Throwable) -> Unit) =
        DesktopEditPreview<StudioTone>(state.document, engine, ::publish, onFailure) { w, h, tone ->
            Core.renderTonePreview(w, h, tone.table(), tone.luminance, tone.opacity)
        }

    /** Layer creation is its own undo step. Cancelling the following transform leaves this layer in place. */
    fun selectionToLayer(cut: Boolean, name: String?, done: () -> Unit) {
        val original = state.document
        val selectionRevision = publishedSelectionRevision
        submit(true) {
            if (workerDocument != original || Core.selectionRevision() != selectionRevision) {
                publish { state.busy = false }
                return@submit
            }
            val host = original.current
            val title = name ?: nextPaintName()
            val vectorResult = if (host?.targetsVector == true) DesktopInkEdits.selection(host.id, title, cut) else null
            val applied = if (vectorResult == null) Core.copySelectionToNewLayer(cut, title) else vectorResult == InkResult.Applied
            if (!applied) {
                val empty = if (vectorResult != null) vectorResult == InkResult.Empty
                    else Core.transformBounds(intArrayOf(original.active), TransformSelection.Cut.code) == null
                publish {
                    state.busy = false
                    if (empty) state.actions.emptySelection() else error = SessionError(Res.string.engine_rejected)
                }
                return@submit
            }
            refresh {
                state.busy = false
                state.markedLayerIds = emptySet()
                done()
            }
        }
    }

    private fun StudioPuppet.pack(): FloatArray =
        floatArrayOf(density.toFloat()) + PuppetWarpGeometry.packPins(pins)

    fun transformPreview(
        targets: List<Int>, selection: TransformSelection, onFailure: (Throwable) -> Unit,
        done: (DesktopEditPreview<StudioTransform>, CanvasArea, () -> StudioPuppetPreview?) -> Unit,
    ) {
        val document = state.document
        val indices = targets.toIntArray()
        submit(true) {
            // Compose may retain a structurally equal document across pixel-only edits.
            // Capture the worker snapshot itself so even a same-bounds edit invalidates this preview.
            val original = checkNotNull(workerDocument)
            check(original == document)
            val rect = Core.transformBounds(indices, selection.code)
            if (rect == null && selection != TransformSelection.Keep) {
                if (selection == TransformSelection.Clipboard) Core.cancelClipboardTransform()
                publish {
                    state.busy = false
                    if (state.document == original) state.actions.emptySelection()
                }
                return@submit
            }
            checkNotNull(rect)
            val bounds = CanvasArea(rect[0], rect[1], rect[2], rect[3])
            val frame = display.settings.projection(original)?.let { DesktopFrameProjection(it).transformView() }
            publish {
                state.busy = false
                if (state.document != original) {
                    if (selection == TransformSelection.Clipboard) cancelPaste()
                    return@publish
                }
                // DesktopEditPreview publishes one result before starting the next render.
                // Do not hit-test a mesh until its matching image is on the canvas.
                var pending: StudioPuppetPreview? = null
                var displayed by mutableStateOf<StudioPuppetPreview?>(null)
                val preview = DesktopEditPreview<StudioTransform>(
                    original, engine, ::publish, onFailure, maxSide = Core.MAX_CANVAS_PREVIEW_SIDE,
                    onFrame = { displayed = pending },
                ) { w, h, plan ->
                    check(workerDocument === original)
                    with(plan) {
                        val geometry = puppet?.let { arrayOfNulls<FloatArray>(1) }
                        val pixels = Core.renderLayersTransform(
                            w, h, indices, rect, tx, ty, scaleX, scaleY, rotation, nearest, selection.code,
                            quad = destination(bounds)?.toFloatArray(),
                            mesh = mesh?.toFloatArray(),
                            puppet = puppet?.pack(), puppetResult = geometry, frame = frame,
                        )
                        pending = puppet?.let {
                            checkNotNull(StudioPuppetPreview.unpack(it, checkNotNull(geometry?.single())))
                        }
                        pixels
                    }
                }
                done(preview, bounds) { displayed }
            }
        }
    }

    fun adjust(original: StudioDocument, tone: StudioTone) = edit(true) {
        // Target only the settled document and layer shown in the dialog.
        workerDocument == original && Core.applyTone(tone.table(), tone.luminance, tone.opacity)
    }

    // The mask stays on the engine thread. A queued tool switch must never consume a later
    // transform's mask, even if undo or an open operation published an identical outline.
    private fun resolveTransformSelection(restore: Boolean) {
        if (!state.transformSelectionPending || disposed || state.busy || drawing) return
        val revision = publishedSelectionRevision
        state.transformSelectionPending = false
        // A drag started on the hidden snapshot would be rejected after the mask is published.
        // Only restoration needs this barrier. A discard must allow the stroke to start immediately.
        submit(exclusive = restore) {
            if (Core.selectionRevision() == revision) Core.resolveTransformSelection(restore)
            if (restore) refresh { state.busy = false }
        }
    }

    fun transform(
        original: StudioDocument, plan: StudioTransform, targets: List<Int>, bounds: CanvasArea,
        selection: TransformSelection = TransformSelection.Keep, stashSelection: Boolean = false,
    ) = edit(true, onAccepted = {
        if (selection == TransformSelection.Copy && plan.tx == 0f && plan.ty == 0f &&
            (plan.scaleX != 1f || plan.scaleY != 1f || plan.rotation != 0f || plan.sheared)
        ) state.actions.copyOverlaps()
    }) {
        workerDocument === original && plan.intersects(original, bounds) && with(plan) {
            val rect = intArrayOf(bounds.x, bounds.y, bounds.width, bounds.height)
            Core.applyLayersTransform(
                targets.toIntArray(), rect, tx, ty, scaleX, scaleY, rotation, nearest, selection.code,
                quad = destination(bounds)?.toFloatArray(),
                mesh = mesh?.toFloatArray(),
                puppet = puppet?.pack(), stashSelection = stashSelection && original.selection != null,
            )
        }
    }

    fun crop(x: Int, y: Int, width: Int, height: Int) = edit(true) {
        if (workerTimeline != null) RevpPatternTransform.Shift.check(-x, -y)
        Core.cropCanvas(x, y, width, height)
    }

    fun flipCanvas(horizontal: Boolean) = edit(exclusive = true, onAccepted = {
        state.viewport.clearMirror(horizontal)
        state.actions.canvasFlip(horizontal)
    }) {
        if (workerTimeline != null) {
            (if (horizontal) RevpPatternTransform.FlipX else RevpPatternTransform.FlipY).check()
        }
        Core.flipCanvas(horizontal)
    }

    fun resize(plan: Resize) = edit(true) {
        when (plan) {
            is Resize.Image -> Core.resizeImage(plan.width, plan.height, plan.nearest)
            is Resize.Canvas -> {
                if (workerTimeline != null) RevpPatternTransform.Shift.check(plan.x, plan.y)
                Core.resizeCanvas(plan.width, plan.height, plan.x, plan.y)
            }
        }
    }

    /** Paste stages an independent device for the active paint layer. Only the fallback creates a layer now. */
    fun paste(name: String?, ready: (TransformSelection) -> Unit) {
        val original = state.document
        submit(true) {
            val target = original.current
            val inPlace = original.canPasteInPlace
            val info = Core.info()
            val image = try {
                if (workerDocument == original) clipboard.read() else null
            } catch (_: Exception) {
                null
            }
            val accepted = image != null && with(image) {
                if (inPlace) {
                    Core.beginClipboardTransform(info.revision, checkNotNull(target).id, argb, width, height, x, y)
                } else {
                    Core.pasteClipboardLayer(info.revision, name ?: nextPaintName(), argb, width, height, x, y)
                }
            }
            if (!accepted) {
                publish {
                    state.busy = false
                    state.actions.clipboard(Command.Paste, success = false)
                }
            } else if (inPlace) {
                publish {
                    state.busy = false
                    if (state.document == original) {
                        ready(TransformSelection.Clipboard)
                    } else cancelPaste()
                }
            } else {
                refresh {
                    state.busy = false
                    state.markedLayerIds = emptySet()
                    ready(TransformSelection.Keep)
                }
            }
        }
    }

    fun cancelPaste() {
        if (!disposed) engine.execute { Core.cancelClipboardTransform() }
    }

    private class PixelTarget(private val layer: StudioLayer?, private val selectionRevision: Long) {
        fun matches(doc: StudioDocument?): Boolean {
            val current = doc?.current ?: return false
            return layer != null && current.id == layer.id && current.node.maskSelected == layer.node.maskSelected &&
                (!layer.node.maskSelected || current.node.maskUuid == layer.node.maskUuid) &&
                Core.selectionRevision() == selectionRevision
        }
    }

    override fun canvasEditCapabilities(result: (available: Boolean, capabilities: Int) -> Unit) {
        val original = publishedDocument
        if (disposed || state.busy || drawing || error != null || original == null) return result(false, 0)
        // Unlike an edit, opening the menu must not commit a draft, change history, or claim the clipboard.
        engine.execute {
            val flags = try {
                if (workerDocument === original && !inStroke) clipboard.capabilities() else null
            } catch (_: Exception) {
                null
            } catch (_: LinkageError) {
                null
            }
            publish {
                if (publishedDocument === original && flags != null && !drawing && error == null) result(true, flags)
                else result(false, 0)
            }
        }
    }

    fun transfer(command: Command) {
        val target = PixelTarget(state.document.current, publishedSelectionRevision)
        submit(true) {
            val ok = try {
                require(command == Command.Copy || command == Command.Cut)
                target.matches(workerDocument) && clipboard.copy(command == Command.Cut)
            } catch (_: Exception) {
                false
            }
            refresh {
                state.busy = false
                state.actions.clipboard(command, ok)
            }
        }
    }

    private fun nextPaintName(): String {
        val base = layerLabel
        val number = nextLayerNumber(Core.info().layers.map { it.name }, base)
        return "$base $number"
    }

    private fun runHistoryStep(step: DesktopHistory.Step): Unit = submit(historyStep = true) {
        // A queued pen-up may have changed availability since the UI issued this command.
        val doc = checkNotNull(workerDocument)
        val changed = if (step.redo) doc.canRedo else doc.canUndo
        if (changed) check(if (step.redo) Core.redo() else Core.undo())
        refresh { info -> history.complete(step, changed, info) }
    }

    private fun editSelection(operation: () -> Boolean) {
        val revision = publishedSelectionRevision
        edit(true) {
            // The earlier edit will publish the replacement selection. Never apply an old command to it.
            if (Core.selectionRevision() != revision) return@edit true
            operation()
        }
    }

    fun command(command: Command, fromPanel: Boolean = true) {
        if (command == Command.Deselect && state.transformSelectionPending) {
            return resolveTransformSelection(restore = false)
        }
        if (state.typography.active && command == Command.Undo) return state.typography.finish(false)
        if (state.gradientDraft.active && command == Command.Undo) return state.cancelGradient()
        if (state.gradientDraft.active && command == Command.Redo) return
        when (command) {
            Command.Undo, Command.Redo -> history.request(command == Command.Redo, fromPanel)
            Command.ExpandSelection, Command.ContractSelection, Command.FeatherSelection, Command.SmoothSelection -> {
                if (!state.available(command)) return
                val radius = selectionSmoothingStep(state.selectionOptions.smooth)
                editSelection {
                    when (command) {
                        Command.ExpandSelection -> Core.adjustSelection(SELECTION_STEP_PX, 0, 0)
                        Command.ContractSelection -> Core.adjustSelection(-SELECTION_STEP_PX, 0, 0)
                        Command.FeatherSelection -> Core.adjustSelection(0, 0, SELECTION_FEATHER_PX)
                        else -> Core.adjustSelection(0, radius, 0)
                    }
                }
            }
            Command.Rasterize -> {
                if (state.document.current?.targetsVector == true) state.requestVectorRasterization()
                else if (state.available(command)) layer(LayerEdit.Node(state.document.active, NodeAction.Rasterize))
            }
            Command.SelectAll, Command.LayerToSelection -> {
                if (!state.available(command)) return
                // Ctrl+A always replaces. The explicit layer action follows the selection panel's combine mode.
                val mode = if (command == Command.SelectAll) 0 else state.selectionMode
                layer(LayerEdit.FromLayer(state.document.active, mode, showResult = command == Command.LayerToSelection))
            }
            Command.IncreaseLayerOpacity, Command.DecreaseLayerOpacity -> {
                if (state.available(command)) stepLayerOpacity(command == Command.IncreaseLayerOpacity)
            }
            Command.SoloLayer -> if (state.available(command)) {
                state.document.current?.let { runLayerRowAction(it.id, LayerRowAction.Solo) }
            }
            Command.PreviousLayer, Command.NextLayer -> if (state.available(command)) {
                edit(selecting = true) {
                    val next = workerDocument?.adjacentLayer(command)
                    next == null || Core.selectLayer(next)
                }
            }
            in layerEditCommands -> {
                val original = state.document
                val change = state.layerShortcutEdit(command, stampLabel, groupLabel) ?: return
                // A shortcut addresses the focused target. A queued row or mask switch must cancel it.
                edit { workerDocument != original || applyLayerEdit(change) }
            }
            Command.FlipLayerH, Command.FlipLayerV, Command.MergeDown -> {
                if (!state.available(command)) return
                val doc = state.document
                // Use the same snapshot guard as the layer panel. A queued change of the
                // active mask or the lower sibling must not retarget a destructive merge.
                layer(LayerEdit.Action(doc.active, doc.current?.id ?: return, command))
            }
            Command.DeleteLayer, Command.Clear -> {
                if (!state.available(command)) return
                val index = state.document.active
                val target = state.document.current ?: return
                val remove = command == Command.DeleteLayer
                when {
                    target.node.maskSelected -> layer(LayerEdit.Node(
                        index, if (remove) NodeAction.RemoveMask else NodeAction.ClearMask,
                    ))
                    remove && state.animation.timeline != null && !state.deletesExposure(index) ->
                        state.confirmTrackDeletion(index)
                    remove -> layer(LayerEdit.Remove(index))
                    else -> layer(LayerEdit.Action(index, target.id, command))
                }
            }
            Command.FillLayerForeground -> {
                if (!state.available(command)) return
                val target = PixelTarget(state.document.current, publishedSelectionRevision)
                val color = state.color.toArgb()
                val opacity = state.brushOpacity
                edit {
                    val doc = workerDocument ?: return@edit true
                    // A queued deselect must never widen a partial fill to the entire layer.
                    if (!target.matches(doc) || !doc.canFillLayerForeground()) return@edit true
                    Core.fillLayerForeground(doc.active, color, opacity)
                }
            }
            Command.EraseSelection -> {
                if (!state.available(command)) return
                val target = PixelTarget(state.document.current, publishedSelectionRevision)
                val vector = state.document.current?.targetsVector == true
                edit(exclusive = vector) {
                    // Never turn a stale erase-selection request into a whole-layer clear.
                    val doc = workerDocument ?: return@edit true
                    // Undoing a rasterization keeps the row ID and selection but restores a fill layer.
                    if (!target.matches(doc) || !doc.canEraseSelection || doc.current?.targetsVector != vector) return@edit true
                    val host = doc.current ?: return@edit true
                    if (host.targetsVector) {
                        val result = DesktopInkEdits.selection(host.id, null, cut = true)
                        if (result == InkResult.Empty) publish { state.actions.emptyEraseSelection() }
                        return@edit result != InkResult.Rejected
                    }
                    if (Core.transformBounds(intArrayOf(doc.active), TransformSelection.Cut.code) == null) {
                        publish { state.actions.emptyEraseSelection() }
                        return@edit true
                    }
                    Core.clearLayer()
                }
            }
            Command.InvertSelection -> editSelection { Core.invertSelection() }
            else -> editCommand(command)
        }
    }

    private fun stepLayerOpacity(increase: Boolean) {
        val index = state.document.active
        val target = state.document.current ?: return
        edit {
            // Repeated keys can share a UI snapshot. Accumulate on the worker, but never follow a focus change.
            val doc = workerDocument ?: return@edit true
            val layer = doc.current ?: return@edit true
            if (doc.active != index || layer.id != target.id || layer.node.maskSelected != target.node.maskSelected ||
                !doc.canStepLayerOpacity()
            ) return@edit true
            // Android truncates (opacity ± 0.1) * 255 after clamping, not the displayed percentage.
            val next = (layer.targetOpacity + if (increase) 25 else -26).coerceIn(0, 255)
            next == layer.targetOpacity || applyLayerEdit(LayerEdit.Opacity(index, next, layer.node.maskSelected))
        }
    }

    private fun duplicateLayer(index: Int): Boolean {
        val name = workerDocument?.layers?.getOrNull(index)?.name ?: return false
        if (workerTimeline != null) checkAnimationDuplicate(index)
        return Core.duplicateLayer(index, "$name $copyLabel".take(Core.MAX_NAME_LENGTH))
    }

    private fun editCommand(command: Command) = edit(
        command in expensive, selecting = command.isFrameNavigation,
    ) {
        when (command) {
            Command.FirstFrame, Command.LastFrame, Command.PreviousFrame, Command.NextFrame -> {
                val timeline = workerTimeline
                if (timeline != null) {
                    state.animation.destination(command, timeline)?.let(Core::seekTimeline) ?: true
                } else {
                    val next = display.settings.destination(checkNotNull(workerDocument), command)
                    next == null || Core.selectLayer(next)
                }
            }
            Command.SelectAllCanvas -> Core.info().run { Core.setSelection(0, 0, width, height) }
            Command.Deselect -> Core.deselect()
            Command.AddLayer -> Core.addLayer(nextPaintName())
            Command.Duplicate -> duplicateLayer(Core.info().active)
            Command.CanvasCW, Command.CanvasCCW -> {
                val clockwise = command == Command.CanvasCW
                if (workerTimeline != null) {
                    (if (clockwise) RevpPatternTransform.Clockwise else RevpPatternTransform.Counterclockwise).check()
                }
                Core.rotateCanvas(clockwise)
            }
            else -> false
        }
    }

    fun applySelectionModifiers(options: SelectionOptions) {
        if (error != null) return
        editSelection { Core.applySelectionModifiers(options.expand, options.smooth, options.feather) }
    }

    fun editSavedSelection(action: SavedSelectionEdit) {
        if (error != null || state.lasso.drawing) return
        val draft = state.document.takeIf { state.lasso.active }
        val source = publishedDocument
        val revision = publishedSelectionRevision
        val host = state.savedSelections.hostOf(action)
        if (host != null && (host <= 0 || host != state.document.current?.id)) return
        val usesSelection = when (action) {
            is SavedSelectionEdit.Save, is SavedSelectionEdit.Update -> true
            is SavedSelectionEdit.Load -> action.mode != 0
            is SavedSelectionEdit.Delete, is SavedSelectionEdit.Rename -> false
        }
        submit(exclusive = true) {
            // The draft belongs to this publication only, even for two identical-looking documents.
            val staleDraft = draft != null && (workerDocument !== source || source != draft)
            val staleHost = host != null && (workerDocument !== source || source?.current?.id != host)
            if (staleDraft || staleHost || (usesSelection || draft != null) && Core.selectionRevision() != revision) {
                publish { state.busy = false }
                return@submit
            }
            if (!savedSelections.apply(action)) {
                publish {
                    state.busy = false
                    error = SessionError(Res.string.engine_rejected)
                }
                return@submit
            }
            refresh {
                if (draft != null) state.lasso.afterSavedSelectionEdit(draft, state.document)
                state.busy = false
                state.savedSelections.completed(action)
            }
        }
    }

    /** Polygon and mixed lassos finish outside the ordinary drag sequence. */
    fun selectLasso(points: IntArray, originalDocument: StudioDocument) {
        if (originalDocument !== state.document || points.size < 6) return
        if (points.size % 2 != 0 || points.size > SelectionShape.MAX_POINTS * 2) {
            error = SessionError(Res.string.engine_rejected)
            return
        }
        // The collector may reuse its mutable buffer immediately after this call.
        commitLasso(points.copyOf(), originalDocument, state.selectionMode)
    }

    private fun commitLasso(points: IntArray, original: StudioDocument, mode: Int) = edit {
        workerDocument == original && Core.selectLasso(points, mode)
    }

    override fun selectLayerAtPoint(anchor: Offset, x: Float, y: Float) {
        if (disposed || state.busy || drawing || error != null || !anchor.isFinite ||
            !x.isFinite() || !y.isFinite() || state.typography.active || state.gradientDraft.active
        ) return
        val original = publishedDocument ?: return
        val ticket = state.layerHit.begin()
        submit {
            // Indices and cached thumbnails are meaningful only for this exact publication.
            if (workerDocument !== original) return@submit
            val hits = Core.findLayersAtPoint(x.toInt(), y.toInt(), 4).toList()
            publish {
                if (publishedDocument !== original || drawing || error != null) return@publish
                if (state.layerHit.complete(ticket, anchor, hits) && hits.isEmpty()) state.noLayerAtPoint()
            }
        }
    }

    override fun longPressPick(x: Float, y: Float) {
        if (disposed || state.busy || drawing || error != null || !x.isFinite() || !y.isFinite()) return
        state.history.dismiss()
        startPicker(x, y, held = true)
    }

    private fun startPicker(x: Float, y: Float, held: Boolean) {
        state.commitGradient()
        val origin = state.tool
        val target = if (held) StudioTool.Brush else state.sampling.afterPick(origin != StudioTool.Picker, origin)
        val gesture = DesktopPicker(
            engine, display, state.sampling.picker, state.document, origin, target, held,
        ) { active, value ->
            publish { if (picker === active) state.sampling.picked = Color(value) }
        }
        picker = gesture
        state.sampling.picked = Color.Transparent
        gesture.move(x, y)
    }

    private fun fillGesture(x: Int, y: Int) = DesktopFill(
        engine, x, y, state.color.toArgb(), state.sampling.fill, state.sampling.pattern,
    ) {
        display.preview()?.let { tiles -> publish { frames.present(tiles) } }
    }

    override fun dropColor(x: Int, y: Int) {
        if (disposed || state.busy || drawing || error != null || state.layerSliders.dragging ||
            state.quickShape.active || state.typography.active || state.shape.active || state.gradientDraft.active
        ) return
        val doc = state.document
        if (x !in 0 until doc.width || y !in 0 until doc.height || !state.canDraw(tool = StudioTool.Fill)) return
        val target = PixelTarget(doc.current, publishedSelectionRevision)
        val apply = fillGesture(x, y).finish(cancel = false, finalTolerance = state.sampling.fill.tolerance)
        val ink = state.color
        resolveTransformSelection(restore = false)
        edit(failure = Res.string.pattern_fill_failed, onAccepted = { if (it) state.palettes.addRecent(ink) }) {
            // A layer switch or deselection may still be queued when the pointer leaves the palette.
            val current = workerDocument ?: return@edit true
            if (!target.matches(current) || !current.editable || current.width != doc.width ||
                current.height != doc.height
            ) return@edit true
            apply()
        }
    }

    override fun down(
        x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
        density: Float, isStylus: Boolean, tilt: PenTilt,
    ) {
        if (!pressure.isFinite() || !density.isFinite() || density <= 0f || !x.isFinite() || !y.isFinite()) return
        val draft = state.quickShape
        if (draft.active) {
            if (draft.stage == ShapeStage.Ready) resume = NextStroke(x, y, pressure, time, density, isStylus, tilt)
            else draft.down(x, y, density / state.viewport.scale.coerceAtLeast(.001f))
            return
        }
        if (disposed || state.busy || drawing || error != null) return
        state.layerSliders.cancel()
        state.layerFlash.cancel()
        val doc = state.document
        if (!x.isFinite() || !y.isFinite() || doc.width <= 0 || doc.height <= 0) return
        if (tool == StudioTool.Text) {
            state.history.dismiss()
            state.typography.down(Offset(x, y), density, time)
            return
        }
        // Handles can be outside the document, especially after rotating or drawing from the centre.
        if (tool == state.tool && tool.shapeType != null) {
            val shape = state.shape
            if (!shape.active && (x < 0 || y < 0 || x >= doc.width || y >= doc.height)) return
            if (!state.canDraw()) return
            state.history.dismiss()
            resolveTransformSelection(restore = false)
            state.palettes.addRecent(state.color)
            shape.down(Offset(x, y), state.viewport.scale, density, state::commitShape)
            return
        }
        // The endpoints of a shifted axis can lie outside the document.
        if (tool.gradient && state.gradientDraft.active) {
            val point = Offset(x, y)
            val draftGradient = state.gradientDraft
            val handle = draftGradient.hit(point, density)
            if (handle != GradientHandleId.NONE) {
                draftGradient.begin(point, handle)
                return
            }
            if ((draftGradient.end - draftGradient.start).getDistance() <= 4f) state.cancelGradient()
        }
        // An offset picker can start just outside the page and cross the edge during a drag.
        if (tool != StudioTool.Picker && (x < 0 || y < 0 || x >= doc.width || y >= doc.height)) return
        state.commitGradient()
        state.history.dismiss()
        if (tool == StudioTool.Measure) {
            state.measure.begin(x, y, density, state.viewport.scale)
            return
        }
        if (tool == StudioTool.Picker) return startPicker(x, y, held = false)
        if (tool.colorSelects) {
            lateinit var gesture: DesktopColorSelection
            gesture = DesktopColorSelection(
                engine, x.toInt(), y.toInt(), tool == StudioTool.SelectSimilar,
                state.selectionOptions, state.selectionMode,
            ) { area ->
                val mask = selectionMasks.preview(doc, area)
                publish {
                    if (colorSelection === gesture) {
                        state.selectionPreviewMask = mask
                        state.selectionPreview = area
                        state.colorPreviewVisible = true
                    }
                }
            }
            // The canvas sends the first move when the tolerance drag starts. A tap goes straight to finish.
            colorSelection = gesture
            return
        }
        if (tool == StudioTool.EncloseFill) {
            val options = state.sampling.enclose
            if (!state.canDraw(erase = options.erase)) return
            val path = FreehandPath(doc)
            path.append(x, y)
            enclosure = Enclosure(options, state.ink, path)
            if (!options.erase) state.palettes.addRecent(state.color)
            return
        }
        if (tool.selects || tool == StudioTool.Move) {
            if (tool == StudioTool.Move && doc.selection == null) {
                error = SessionError(Res.string.selection_required)
                return
            }
            if (tool == StudioTool.Move && (!doc.editable || doc.current?.targetAlphaLocked == true)) {
                error = SessionError(Res.string.engine_rejected)
                return
            }
            if (tool == StudioTool.Lasso) lassoModeOnDown = state.selectionMode
            val drag = SelectionDrag(doc, x, y, moving = tool == StudioTool.Move, tool = tool)
            selection = drag
            state.selectionPreview = drag.preview(x, y)
            return
        }
        // Freeze erase mode at pen-down. Keep the brush's preset, size, pressure and surface parameters.
        val strokeTool = if (tool == StudioTool.Brush && state.tool == StudioTool.Brush && state.brushEraseMode) {
            StudioTool.Eraser
        } else tool
        if (!state.canDraw(erase = strokeTool == StudioTool.Eraser, tool = tool)) return
        // Discard before the first dab, including a stroke cancelled before it reaches history.
        resolveTransformSelection(restore = false)
        if (tool == StudioTool.Liquify) {
            val warp = state.liquify
            val mode = warp.modeForView(state.viewport.mirrored xor state.viewport.flippedY)
            val next = Stroke(tool)
            stroke = next
            val marked = state.markedLayerIds.toSet()
            val targets = doc.liquifyTargets(marked)
            engine.execute {
                val current = workerDocument ?: return@execute
                // A previous stroke may have refreshed thumbnails. Never follow a queued change of
                // plane, membership or row order to a new target under the same pointer.
                if (current.active != doc.active || current.current?.id != doc.current?.id ||
                    current.liquifyTargets(marked) != targets || targets.any { index ->
                        val expected = doc.layers[index]
                        val actual = current.layers[index]
                        expected.id != actual.id || expected.node.maskSelected != actual.node.maskSelected ||
                            expected.node.maskSelected && expected.node.maskUuid != actual.node.maskUuid
                    }
                ) return@execute
                next.liquify(x, y, pressure, mode, warp, targets.toIntArray())
            }
            next.start()
            return
        }
        if (strokeTool != StudioTool.Eraser && tool != StudioTool.Smudge) state.palettes.addRecent(state.color)
        if (tool.gradient) {
            state.gradientDraft.begin(Offset(x, y), GradientHandleId.NONE)
            gradient = GradientPreview(tool)
            return
        }
        val opacity = state.opacityFor(tool)
        val ink = state.color.copy(alpha = opacity).toArgb()
        val shape = tool.shapeType
        val options = state.shapeOptions
        val size = if (shape == null) state.diameterFor(tool) else options.strokeWidth
        val brush = when (strokeTool) {
            StudioTool.Fill -> {
                fill = fillGesture(x.toInt(), y.toInt())
                engine.execute { inStroke = true }
                return
            }
            StudioTool.Eraser -> if (tool == StudioTool.Brush) state.tip.nativeBrush() or Core.ERASE_TIP else Core.ERASER
            StudioTool.Smudge -> Core.SMUDGE
            StudioTool.Line -> Core.LINE
            StudioTool.Rectangle, StudioTool.RoundedRectangle -> Core.RECT
            StudioTool.RegularPolygon, StudioTool.Star -> Core.POLYGON
            StudioTool.Ellipse -> Core.ELLIPSE
            StudioTool.Brush -> state.tip.nativeBrush()
            else -> return
        }
        val paint = tool == StudioTool.Brush
        val freehand = tool.freehand
        val vector = doc.current?.takeIf { it.targetsVector }?.let { layer ->
            val erase = strokeTool == StudioTool.Eraser
            val mode = if (erase) StudioVectorInkMode.Draw else state.vectorInkMode
            DesktopVectorStroke(layer.id, ink, size, mode.radius(size, density, state.viewport.scale), mode, erase)
        }
        val needsTip = vector?.drawing != false
        val stamp = if (paint && needsTip) state.stamps.current?.forStroke() else null
        val input = stamp?.preset?.input
        val preset = if (freehand && needsTip) state.presetFor(tool) else null
        val flow = state.builtinFlowFor(tool)
        val auto = if (paint && stamp == null && state.tip == BrushTip.Krita) state.autoTip else null
        val mask = stamp?.let { stampMask(it.id) }
        if (stamp != null && mask == null) {
            error = SessionError(Res.string.tip_missing)
            return
        }
        val smoothing = if (freehand) {
            input?.effectiveSmoothing(state.smoothing) ?: preset?.effectiveSmoothing(state.smoothing) ?: state.smoothing
        } else noSmoothing
        val pressureLevel = if (freehand) state.pressureSmoothing else 0f
        val speed = if (freehand && state.speedPressure) state.speedPressureInfluence else 0f
        samples.begin(
            x, y, pressure, time, smoothing, pressureLevel, state.viewport.scale, density, speed,
            curve = if (freehand) state.pressureCurve.mapping else null,
            taper = input?.taper ?: preset?.taper ?: 0f, diameter = size,
            brushPressure = input?.brushPressure() ?: preset?.pressure,
            fingerOnly = state.speedPressureFingerOnly, isStylus = isStylus, tilt = tilt,
        )
        val initialPressure = samples.p
        val initialX = samples.x
        val initialY = samples.y
        val guide = state.guides.resolve(doc.width, doc.height)
        // A path has one centerline. Never bake mirrored copies into an unrelated editable line,
        // or serialize a Krita dab stream which the portable backend cannot replay independently.
        val wet = stamp?.preset?.smudge != null && strokeTool != StudioTool.Eraser
        if (vector?.drawing == true &&
            (wet || preset != null || guide.symmetryTransforms(doc.width, doc.height) != null)
        ) {
            state.actions.vectorInkFailed()
            return
        }
        val lock = if (needsTip && (freehand || tool == StudioTool.Line) &&
            AssistedDrawingGeometry.isDirectionalAssistActive(guide)
        ) LinearGuideStroke(
            guide, Point2D(initialX, initialY), doc.width, doc.height, state.viewport.scale / density,
        ) else null
        val clock = if (vector != null || preset != null || stamp?.preset?.needsClock == true) {
            DesktopStrokeClock(time, preset?.dynamics?.airbrushIntervalMs ?: 0, initialX, initialY, initialPressure)
        } else null
        val next = Stroke(strokeTool, lock, clock, state.strokeSurface(tool), vector, tilt)
        stroke = next
        if (vector != null && strokeTool != StudioTool.Eraser && !vector.drawing) {
            val mode = state.vectorInkMode
            state.vectorGesture.begin(
                checkNotNull(doc.current).id, mode, Offset(initialX, initialY),
                mode.radius(size, density, state.viewport.scale),
            )
        }
        if (freehand) {
            state.panelEvasion.begin(x, y, initialPressure, density, size, preset, guide, stamp?.preset, tilt)
        }
        val settings = state.quickShapeOptions
        if (vector == null && !wet && strokeTool == StudioTool.Brush && settings.enabled &&
            (clock?.intervalMs ?: 0) <= 0 &&
            (stamp != null || preset != null || state.tip != BrushTip.Spray) &&
            QuickShapeAssistPolicy.isQuickShapeAllowed(guide)
        ) {
            tracker.begin(
                initialX, initialY, initialPressure, state.viewport.scale, density, settings, tilt,
            ) { result, anchor, path ->
                if (stroke !== next || error != null || disposed || state.busy) return@begin
                state.panelEvasion.cancel()
                samples.finish { px, py, p -> next.append(px, py, p) }
                val replay = DesktopShapeReplay(path, result, settings.perPointPressure, timed = clock != null)
                state.quickShape.begin(result, anchor, settings, replay::request) { keep ->
                    if (stroke === next) {
                        resume = null
                        state.quickShape.reset()
                        stroke = null
                        next.stop(keep)
                    }
                }
                next.fitted = replay
            }
        }
        engine.execute {
            val copies = guide.symmetryTransforms(doc.width, doc.height)
            if (shape != null) {
                next.shape(initialX, initialY, ink, brush, shape, options, copies ?: noCopies)
            } else {
                next.open(initialX, initialY, initialPressure, tilt) { px, py, p, axes ->
                    if (preset == null && !Core.setBrushFlow(flow)) return@open false
                    when {
                        preset != null -> next.preset(px, py, p, ink, size, preset, copies ?: noCopies, axes)
                        auto != null -> next.autoTip(px, py, p, ink, size, auto, copies ?: noCopies)
                        stamp != null && mask != null ->
                            next.stamp(px, py, p, ink, size, stamp, mask, copies ?: noCopies, axes)
                        else -> next.begin(px, py, p, ink, size, brush, copies)
                    }
                }
            }
        }
        next.start()
    }

    override fun move(
        x: Float, y: Float, pressure: Float, time: Long,
        isStylus: Boolean, tilt: PenTilt,
    ) {
        if (!x.isFinite() || !y.isFinite() || !pressure.isFinite()) return
        if (draggingShape) return state.shape.move(Offset(x, y))
        if (state.quickShape.active) {
            val pending = resume
            if (pending == null) return state.quickShape.drag(x, y)
            val distance = kotlin.math.hypot(x - pending.x, y - pending.y) * state.viewport.scale
            if (distance < 2f * pending.density) return
            // A tap accepts without leaving a dot. A new stroke keeps the original down and pressure.
            state.quickShape.accept()
            down(
                pending.x, pending.y, pending.pressure, StudioTool.Brush, pending.time, pending.density,
                pending.isStylus, pending.tilt,
            )
        }
        if (state.gradientDraft.dragging) {
            state.gradientDraft.move(Offset(x, y))
            gradient?.request()
            return
        }
        if (state.typography.dragging) return state.typography.move(Offset(x, y))
        if (state.measure.dragging) return state.measure.move(x, y)
        picker?.move(x, y)
        fill?.update(state.sampling.fill.tolerance)
        colorSelection?.update(state.selectionOptions.tolerance)
        enclosure?.path?.append(x, y)
        selection?.let { state.selectionPreview = it.preview(x, y) }
        val current = stroke ?: return
        if (current.direct) {
            current.append(x, y, pressure)
        } else {
            current.sample(x, y, pressure, time, isStylus, tilt)
            if (state.vectorGesture.active) state.vectorGesture.move(samples.x, samples.y)
            tracker.move(x, y)
            state.panelEvasion.move(x, y, samples.p, samples.x, samples.y, samples.tilt)
        }
    }

    // A touch tap commits immediately. The second press may arrive before even the first
    // preview reaches the EDT, so its undo must be queued behind that exact stroke.
    override fun upForDoubleTap(): CanvasTap {
        val tap = StrokeTap(if (stroke == null) publishedDocument else null)
        finish(false, tap)
        return tap
    }

    private inner class StrokeTap(var document: StudioDocument?) : CanvasTap {
        private var consumed = false // EDT
        var changed = false // worker, along with document after construction

        override fun consume(action: () -> Unit) {
            if (consumed) return
            consumed = true
            if (error != null || state.shape.active || state.typography.active || state.gradientDraft.active) return
            submit {
                // Every edit (including selection changes) publishes a new identity, even
                // when the revision or undo depth is unchanged. Never undo a different edit.
                if (document == null || workerDocument !== document || inStroke) return@submit
                if (changed) {
                    check(Core.undo())
                    refresh()
                }
                val result = workerDocument
                publish {
                    if (result === publishedDocument && error == null && !state.busy && !drawing) action()
                }
            }
        }
    }

    override fun up() = finish(false)
    override fun cancel() {
        state.panelEvasion.cancel()
        state.cancelSelectionTolerance()
        finish(true)
    }

    private fun finish(cancel: Boolean, tap: StrokeTap? = null) {
        if (draggingShape) {
            if (cancel) state.shape.cancelGesture() else state.shape.up()
            return
        }
        if (state.typography.dragging) return state.typography.up(cancel)
        tracker.cancel()
        if (state.quickShape.active) {
            when {
                cancel -> state.quickShape.keepFreehand()
                resume != null -> state.quickShape.accept()
                else -> state.quickShape.up()
            }
            return
        }
        if (state.gradientDraft.dragging) {
            state.gradientDraft.release(cancel)
            if (state.gradientDraft.active) gradient?.request() else finishGradient(false)
            return
        }
        if (state.measure.dragging) return state.measure.finish(cancel)
        picker?.let { gesture ->
            picker = null
            state.sampling.picked = null
            gesture.finish()
            if (!cancel) submit {
                val picked = gesture.sample()
                // Long press requires alpha > 5%. A direct picker accepts any non-transparent pixel.
                val minAlpha = if (gesture.held) 13 else 1
                if ((picked ushr 24) >= minAlpha) publish {
                    state.selectColor(Color(picked))
                    state.finishPicker(gesture.origin, gesture.target)
                    state.actions.colorPicked()
                }
            }
            return
        }
        fill?.let { gesture ->
            fill = null
            val finish = gesture.finish(cancel, state.sampling.fill.tolerance)
            submit {
                var accepted = false
                try {
                    accepted = finish()
                } finally {
                    inStroke = false
                    refresh()
                }
                if (!accepted) publish { error = SessionError(Res.string.pattern_fill_failed) }
            }
            return
        }
        colorSelection?.let { gesture ->
            colorSelection = null
            state.selectionPreview = null
            state.selectionPreviewMask = null
            state.colorPreviewVisible = false
            edit(operation = gesture.finish(cancel, state.selectionOptions.tolerance))
            return
        }
        enclosure?.let { gesture ->
            enclosure = null
            if (cancel) return
            val path = gesture.path
            if (path.overflow) {
                error = SessionError(Res.string.engine_rejected)
                return
            }
            val points = path.pack() ?: return
            val document = path.document
            val ink = gesture.ink
            val o = gesture.options
            edit {
                workerDocument == document && Core.encloseAndFill(
                    points, ink, o.tolerance, o.sampleLayers, o.expand, o.feather, o.closeGap,
                    o.regionMode.methodValue, o.specificColor, o.includeContour, o.erase,
                )
            }
            return
        }
        val drag = selection
        if (drag != null) {
            selection = null
            val area = state.selectionPreview
            val original = drag.document.selection
            state.selectionPreview = null
            if (cancel || area == null) return
            if (drag.overflow) {
                error = SessionError(Res.string.engine_rejected)
                return
            }
            val shape = area.shape
            if (!drag.moving && shape is SelectionShape.Lasso) {
                if (shape.xy.size < 6) return
                commitLasso(shape.xy.toIntArray(), drag.document, lassoModeOnDown)
                return
            }
            // Match selectShape on Android. Capture the preview's final mode before queuing work.
            val mode = state.selectionMode
            edit {
                when {
                    workerDocument != drag.document -> false
                    drag.moving && original != null ->
                        Core.moveSelection(area.x - original.x, area.y - original.y)
                    shape == SelectionShape.Ellipse ->
                        Core.selectEllipse(area.x, area.y, area.width, area.height, mode)
                    shape == SelectionShape.Rectangle ->
                        Core.setSelection(area.x, area.y, area.width, area.height, mode)
                    else -> false
                }
            }
            return
        }
        val last = stroke ?: return
        stroke = null
        state.vectorGesture.clear()
        if (!cancel) state.panelEvasion.up()
        if (!cancel && !last.direct) {
            last.flushGuide()
            samples.finish { x, y, p -> last.append(x, y, p) }
        }
        last.stop(cancel, tap)
    }

    private fun commitShape(duplicate: Boolean) {
        if (disposed || state.busy || error != null || !state.canDraw()) return
        val original = state.document
        val target = original.current ?: return
        // Snapshot before resetting the handles. The next shape can start in the very same down event.
        val ink = state.shapeInk()
        if (ink == null) {
            if (duplicate) error = SessionError(Res.string.engine_rejected) else state.shape.clear()
            return
        }
        if (duplicate) state.shape.duplicate() else state.shape.clear()
        engine.execute {
            try {
                val current = workerDocument
                val layer = current?.current
                check(current != null && current.width == original.width && current.height == original.height &&
                    layer?.id == target.id && layer.node.maskSelected == target.node.maskSelected)
                check(ink.stamp())
                refresh(stroke = true) { state.actions.shapeCreated(duplicate) }
            } catch (failure: Exception) {
                fail(failure, false)
            } catch (failure: LinkageError) {
                fail(failure, false)
            } catch (failure: OutOfMemoryError) {
                fail(failure, false)
            }
        }
    }

    private fun finishGradient(commit: Boolean) {
        val draft = state.gradientDraft
        if (draft.dragging) draft.release(cancel = !commit)
        gradient?.finish(commit && draft.start != draft.end)
        gradient = null
        draft.clear()
    }

    /** Keep one outstanding preview and the newest replacement. Only the final request enters history. */
    private inner class GradientPreview(private val originalTool: StudioTool) {
        private var rendering = false
        private var pending = false
        private var applied: GradientStroke? = null // engine thread only
        private var failed = false

        private fun snapshot(commit: Boolean = false) =
            GradientStroke(state, state.tool.takeIf { it.gradient } ?: originalTool, commit)

        fun request() {
            if (rendering) {
                pending = true
                return
            }
            val next = snapshot()
            rendering = true
            pending = false
            engine.execute {
                guarded {
                    apply(next)
                    val tiles = display.preview()
                    publish {
                        // The tile cache already consumed these dirty rectangles. Present in engine order
                        // even when a queued confirm will reuse them without another transfer.
                        if (tiles != null) frames.present(tiles)
                        if (gradient !== this) return@publish
                        rendering = false
                        if (pending) request()
                    }
                }
            }
        }

        fun finish(commit: Boolean) {
            val final = if (commit) snapshot(commit = true) else null
            engine.execute {
                guarded {
                    if (final != null) {
                        apply(final)
                        check(Core.endStroke())
                    } else if (applied != null) Core.cancelStroke()
                    workerGradient = null
                    inStroke = false
                    refresh(stroke = commit) { if (commit) state.actions.shapeCreated() }
                }
            }
        }

        // Drafts may stay open for hours. Archive the committed layers only, then restore the
        // preview on the same engine turn, without publishing the intermediate projection.
        fun checkpointCommittedLayers(trigger: AutoSaveTrigger, view: StudioProjectView) = guarded {
            val preview = applied ?: return@guarded
            if (workerDocument?.modified != true) return@guarded
            Core.cancelStroke()
            applied = null
            inStroke = false
            checkpoint(trigger, view)
            apply(preview)
        }

        private fun apply(next: GradientStroke) {
            if (!next.sameRamp(applied)) {
                if (applied != null) Core.cancelStroke()
                check(Core.beginGradientStroke(
                    next.start.x, next.start.y, next.kind, next.repeat, next.positions, next.colors,
                    next.blendMode.ordinal, next.opacity, next.dither,
                ))
                workerGradient = this
                inStroke = true
            }
            check(Core.moveStroke(floatArrayOf(next.end.x, next.end.y, 1f), 1))
            applied = next
        }

        private fun guarded(block: () -> Unit) {
            if (failed) return
            try {
                block()
            } catch (cause: Throwable) {
                if (cause !is Exception && cause !is LinkageError) throw cause
                failed = true
                workerGradient = null
                Core.cancelStroke()
                inStroke = false
                publish {
                    if (gradient === this) {
                        gradient = null
                        state.gradientDraft.clear()
                    }
                }
                fail(cause, false)
                refresh()
            }
        }
    }

    /** Reuse the two sample arrays through the whole stroke. Backpressure preserves the newest tail. */
    private inner class Stroke(
        val tool: StudioTool,
        lock: LinearGuideStroke? = null,
        private val clock: DesktopStrokeClock? = null,
        private val surface: RasterSurface? = null,
        private val vector: DesktopVectorStroke? = null,
        private var lastTilt: PenTilt = PenTilt.Upright,
    ) : Runnable {
        private val secondary = state.secondaryColor.toArgb()
        private val guided = lock?.let { LinearGuideStroke.Buffered(it, ::acceptSample) }
        private var lastTime = 0L
        val direct = tool == StudioTool.Liquify
        private var pending = FloatArray(Core.MAX_BATCH * 3)
        private var working = FloatArray(Core.MAX_BATCH * 3)
        private var pendingTilts = StrokeTilts()
        private var workingTilts = StrokeTilts()
        private var pendingTimes = clock?.let { IntArray(Core.MAX_BATCH) }
        private var workingTimes = clock?.let { IntArray(Core.MAX_BATCH) }
        private var count = 0
        private var valid = false // worker only
        private var strokeTargets = emptySet<Int>()
        private val previewSchedule = DesktopStrokePreview(state.renderScheduleMode)
        private lateinit var timer: java.util.concurrent.ScheduledFuture<*>

        // The guide can replay earlier mouse samples after the first matching tablet packet arrives.
        private var stylusFrom = Long.MAX_VALUE

        fun sample(x: Float, y: Float, pressure: Float, time: Long, isStylus: Boolean, tilt: PenTilt) {
            if (isStylus && stylusFrom == Long.MAX_VALUE) stylusFrom = time
            if (guided != null) guided.sample(x, y, pressure, time, tilt)
            else acceptSample(x, y, pressure, time, tilt)
        }

        private fun acceptSample(x: Float, y: Float, pressure: Float, time: Long, tilt: PenTilt) {
            lastTime = time
            if (samples.sample(x, y, pressure, time, time >= stylusFrom, tilt)) {
                append(samples.x, samples.y, samples.p)
            }
        }

        fun flushGuide() {
            guided?.finish()
        }

        private lateinit var opener: BrushStart
        @Volatile var fitted: DesktopShapeReplay? = null

        fun open(x: Float, y: Float, pressure: Float, tilt: PenTilt, start: BrushStart) = guarded {
            opener = start
            if (vector != null) check(vector.start(x, y, pressure, tilt))
            opened(vector?.drawing == false || start.open(x, y, pressure, tilt))
        }

        fun begin(
            x: Float, y: Float, pressure: Float, ink: Int, size: Float, brush: Int, copies: FloatArray?,
        ): Boolean {
            val key = surfaces.prepare(surface, secondary)
            return if (copies == null) Core.beginStroke(x, y, pressure, ink, size, brush, surface = key)
            else Core.beginSymmetricStroke(x, y, pressure, ink, size, brush, copies, key)
        }

        fun shape(
            x: Float, y: Float, ink: Int, brush: Int, type: ShapeType, options: ShapeOptions, copies: FloatArray,
        ) = guarded {
            opened(
                Core.beginShapeStroke(
                    x, y, ink, options.strokeWidth, brush, options.filled(type), options.fromCenter,
                    options.keepAspect && type.isBox,
                    if (type == ShapeType.ROUNDED_RECT) options.cornerRadius else 0f,
                    options.pathVertices(type), copies,
                ),
            )
        }

        fun preset(
            x: Float, y: Float, pressure: Float, ink: Int, size: Float, preset: StudioPreset, copies: FloatArray,
            tilt: PenTilt,
        ) = applyDynamics(preset, secondary) && Core.beginPresetStroke(
            x, y, pressure, ink, size, preset.flow, preset.angle, preset.spacing, tool == StudioTool.Eraser, copies,
            tilt.x, tilt.y, tilt.rotation,
        )

        fun autoTip(
            x: Float, y: Float, pressure: Float, ink: Int, size: Float, tip: KritaTip, copies: FloatArray,
        ) = Core.beginKritaStroke(
            x, y, pressure, ink, size, tip.shape.code, tip.ratio, tip.hardness,
            tip.spacing, tip.angle, tool == StudioTool.Eraser, copies,
        )

        fun stamp(
            x: Float, y: Float, pressure: Float, ink: Int, size: Float,
            tip: StudioStamp, mask: ByteArray, copies: FloatArray, tilt: PenTilt,
        ): Boolean {
            val response = tip.preset?.nativeResponse()
            return Core.beginStampStroke(
                x, y, pressure, ink, size, tip.width, tip.height, mask, tip.spacing, tip.angle,
                tool == StudioTool.Eraser, copies, surfaces.prepare(surface, secondary, tip.pipe),
                tip.scatter, tip.scatterBothAxes,
                response?.sizeMinimum ?: -1f, response?.opacityMinimum ?: -1f, response?.flowMinimum ?: -1f,
                response?.stampPacket(secondary, tool == StudioTool.Eraser), tilt.x, tilt.y, tilt.rotation,
            )
        }

        fun liquify(
            x: Float, y: Float, pressure: Float, mode: Int, options: LiquifyOptions, targets: IntArray,
        ) = guarded {
            strokeTargets = targets.toSet()
            opened(Core.beginLiquify(x, y, pressure, options.size, mode, options.strength, options.hardness, targets))
        }

        private fun opened(accepted: Boolean) {
            check(accepted)
            valid = true
            inStroke = true
            preview(changed = true)
        }

        // Keep at most one preview waiting on a busy event thread. Native dirty regions accumulate
        // until the next tick. Pen-up and cancel always flush the final frame through refresh().
        private fun preview(changed: Boolean) {
            if (!previewSchedule.take(changed, previewPending)) return
            val tiles = display.preview() ?: return
            previewSchedule.rendered()
            previewPending = true
            publish {
                frames.present(tiles)
                previewPending = false
            }
        }

        fun start() {
            timer = engine.scheduleWithFixedDelay(this, 8, 8, TimeUnit.MILLISECONDS)
        }

        @Synchronized
        fun append(x: Float, y: Float, pressure: Float) {
            lastTilt = if (direct) PenTilt.Upright else samples.tilt
            tracker.record(x, y, pressure, lastTilt)
            val offset = minOf(count, Core.MAX_BATCH - 1) * 3
            pendingTilts[offset / 3] = lastTilt
            pending[offset] = x
            pending[offset + 1] = y
            pending[offset + 2] = pressure
            if (clock != null) pendingTimes!![offset / 3] = clock.sample(x, y, pressure, lastTime)
            if (count < Core.MAX_BATCH) count++
        }

        private fun drain(allowTick: Boolean = false): Boolean {
            val samples = synchronized(this) {
                if (count == 0) {
                    if (!allowTick || clock == null || !clock.tick()) return false
                    pending[0] = clock.x
                    pending[1] = clock.y
                    pending[2] = clock.pressure
                    pendingTilts[0] = lastTilt
                    pendingTimes!![0] = clock.elapsedMs
                    count = 1
                }
                val oldTimes = workingTimes
                val oldTilts = workingTilts
                workingTilts = pendingTilts
                pendingTilts = oldTilts
                workingTimes = pendingTimes
                pendingTimes = oldTimes
                val old = working
                working = pending
                pending = old
                count.also { count = 0 }
            }
            check(
                vector?.move(working, samples, workingTimes, workingTilts.input)
                    ?: Core.moveStroke(working, samples, workingTimes, workingTilts.input),
            )
            return true
        }

        private inline fun guarded(block: () -> Unit) {
            try {
                block()
            } catch (failure: Exception) {
                valid = false
                inStroke = false
                val restored = fitted?.recover() == true
                if (!restored) Core.cancelStroke()
                publish {
                    if (stroke === this@Stroke) {
                        stroke = null
                        state.vectorGesture.clear()
                        tracker.cancel()
                        state.quickShape.reset()
                        resume = null
                        timer.cancel(false)
                    }
                }
                if (vector != null) publish { state.actions.vectorInkFailed() } else fail(failure, false)
                refresh(stroke = restored)
            }
        }

        override fun run() = guarded {
            // Always deliver input and airbrush ticks at the original cadence.
            if (valid) {
                val replay = fitted
                val changed = drain(allowTick = replay == null)
                preview(changed = replay?.update(opener) == true || changed)
            }
        }

        fun stop(cancel: Boolean, tap: StrokeTap? = null) {
            timer.cancel(false)
            engine.execute {
                guarded {
                    if (!valid) return@guarded
                    val before = workerRevision
                    val replay = fitted
                    if (replay != null) {
                        drain()
                        if (!replay.finish(opener, keepOriginal = cancel)) {
                            publish { error = SessionError(Res.string.engine_rejected) }
                        }
                    } else if (cancel) Core.cancelStroke() else {
                        drain()
                        if (vector == null) check(Core.endStroke())
                        else if (!vector.finish()) publish { state.actions.vectorInkMiss(vector.joining) }
                    }
                    inStroke = false
                    refresh(stroke = replay != null || !cancel, strokeTargets = strokeTargets)
                    if (tap != null && replay == null) {
                        // A fully clipped or transparent dab can succeed without adding a step.
                        tap.document = workerDocument
                        tap.changed = workerRevision != before
                    }
                }
            }
        }
    }

    private fun closeDocument() {
        if (workerDocument == null) return
        timelapseRecorder?.discard()
        Core.closeDocument()
        Core.setAutoKeyframes(false)
        workerDocument = null
        workerTimeline = null
        display.clear()
        layers.clear()
        savedSelections.clear()
        selectionMasks.clear()
    }

    /** Hosts that reuse the process must wait off the event thread before opening another session. */
    fun awaitClosed(timeout: Long, unit: TimeUnit): Boolean {
        check(!EventQueue.isDispatchThread())
        return engine.awaitTermination(timeout, unit)
    }

    override fun close() {
        if (disposed) return
        artworkBackups.cancel()
        cancelTimeline()
        cancel()
        state.cancelGradient()
        if (!state.busy) references.flush(source)
        textEditor.close()
        timelineAudio.close()
        state.referenceCanvasColorAt = { _, _ -> null }
        state.shape.clear()
        state.onShapeCommit = { state.shape.clear() }
        state.onGradientFinish = { state.gradientDraft.clear() }
        state.onToolActivated = {}
        state.transformSelectionPending = false
        state.onGradientStyleChanged = {}
        disposed = true
        activeFilterPreview?.close()
        activeFilterPreview = null
        state.layerHit.dismiss()
        state.layerSliders.cancel()
        state.layerSliders.onPreview = {}
        layerPreview.clear()
        state.layerFlash.cancel()
        frames.present(emptyList())
        state.presets.select = {}
        state.updatePigmentMixing = {}
        state.presets.thumbnail = { null }
        state.presets.maskTipThumbnail = { null }
        state.presets.patternThumbnail = { null }
        state.presets.stroke = { _, _ -> null }
        state.cancelLayerCompExport?.invoke()
        state.cancelLayerCompExport = null
        state.layerCompProgress = null
        state.layerCompPreview = null
        state.timelapse.onSettings = null
        state.animation.onEdit = null
        state.animation.onMotionPreview = null
        state.animation.onThumbnail = null
        state.animation.onShiftFrame = null
        state.animation.onShiftTrace = null
        state.animation.onManualKeyframes = null
        state.animation.onOnionChange = null
        state.mixing.dispatch = null
        state.history.scrubTo = null
        state.history.activity = {}
        history.reset()
        engine.execute {
            runCatching { recovery.close() }
            closeDocument()
            timelapseRecorder?.close()
            creationStats?.finish()
            runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        }
        engine.shutdown()
    }

    private companion object {
        val noSmoothing = BrushSmoothing(mode = BrushSmoothing.OFF)
        val noCopies = FloatArray(0)
        val expensive = setOf(
            Command.CanvasCW, Command.CanvasCCW, Command.MergeDown,
        )
    }
}
