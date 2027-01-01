// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.*
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.timelineMediaExtensions
import com.reverie.paint.desktop.files.timelineAudioExtensions
import com.reverie.paint.desktop.files.timelineAudioExportExtensions
import com.reverie.paint.desktop.files.storyboardExtensions
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.desktop.files.TimelineSource
import com.reverie.paint.desktop.files.ProjectTimeline
import com.reverie.paint.desktop.files.animationExportExtensions
import com.reverie.paint.desktop.files.stampExtensions
import com.reverie.paint.desktop.files.suggestedPngName
import com.reverie.paint.desktop.files.canExportGradient
import com.reverie.paint.desktop.files.readGradient
import com.reverie.paint.desktop.files.writeGradient
import com.reverie.paint.desktop.files.readRecentPreview
import com.reverie.paint.desktop.files.readRecoveryPreview
import com.reverie.paint.desktop.files.writeTip
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.document.isSavedSelectionName
import com.reverie.paint.document.revpCompatible
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.LayerComp
import com.reverie.paint.model.workspace.DockItem
import kotlinx.coroutines.*
import kotlinx.coroutines.swing.Swing
import com.reverie.paint.model.workspace.Workspace
import com.reverie.paint.studio.*
import com.reverie.paint.studio.home.HomeArtwork
import com.reverie.paint.studio.home.SettingsSubPage
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import java.awt.EventQueue
import java.awt.Window
import java.io.File
import java.io.IOException
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.math.roundToInt

internal sealed interface Modal {
    data object SettingsFailure : Modal
    class StampBundleReport(val count: Int, val approximate: Int, val skipped: Int) : Modal
    class StampPicker(val catalog: DesktopStampCatalog, val existing: List<StudioStamp>) : Modal
    data class BrushReport(val count: Int, val approximate: Int, val skipped: Int, val portable: Boolean) : Modal
    data object New : Modal
    data class SaveTemplate(val dpi: Int) : Modal
    data class Properties(val metadata: RasterMetadata) : Modal
    class Panels(val editor: DesktopPanels) : Modal
    class Memory(val history: DesktopHistory.Snapshot) : Modal
    data object Crop : Modal
    data object Onion : Modal
    data class Size(val canvas: Boolean) : Modal
    data object Shortcuts : Modal
    data object Recent : Modal
    data object Reference : Modal
    class ReferenceAlbum(
        val owner: ReferenceState,
        val draft: DesktopReferenceAlbum = DesktopReferenceAlbum(owner.images),
        val returnToPreview: Boolean = false,
    ) : Modal
    sealed interface Adjustment : Modal {
        val preview: DesktopEditPreview<*>
    }
    sealed interface CanvasEdit : Adjustment {
        val editor: StudioCanvasEdit
    }
    class FilterLayer(
        override val preview: DesktopEditPreview<LayerFilterPreview>, val index: Int,
        override val editor: StudioCanvasFilter,
    ) : CanvasEdit
    class PixelFilter(
        override val preview: DesktopEditPreview<PixelFilterPreview>, val entry: Command,
        val targets: List<Int>, val initial: PixelFilterPlan?, override val editor: StudioCanvasFilter,
    ) : CanvasEdit
    class Tone(override val preview: DesktopEditPreview<StudioTone>) : Adjustment
    class Transform(
        override val preview: DesktopEditPreview<StudioTransform>, val targets: List<Int>, val bounds: CanvasArea,
        override val editor: StudioCanvasTransform,
    ) : CanvasEdit
    data class Preview(val book: Flipbook) : Modal
    data class Timeline(val source: TimelineSource) : Modal
    data class Playback(val source: ProjectTimeline, val autoPlay: Boolean) : Modal
    class Timelapse(val viewer: DesktopTimelapseViewer) : Modal
    data class ImportLayer(val file: File) : Modal
    data object Layouts : Modal
    data class StartupRecovery(val draft: RecoveryStore.Draft) : Modal
    data class Recovery(val files: List<FileVersion>, val snapshots: List<FileVersion>) : Modal
    data class SnapshotSaved(val file: File) : Modal
    data class DiscardRecovery(val version: FileVersion, val previous: Recovery) : Modal
    data class Unsaved(val proceed: () -> Unit) : Modal
    class SaveOra(val suggestedName: String, val reason: StringResource, val done: () -> Unit) : Modal
    data class Replace(val file: File, val write: () -> Unit) : Modal
}

internal data class FileLabels(
    val open: String, val save: String, val export: String, val untitled: String, val recovered: String,
    val reference: String, val importLayer: String = open, val animation: String = export,
    val importFrames: String = open,
    val openStoryboard: String = open, val saveStoryboard: String = export, val storyboardName: String = untitled,
    val pageTitle: String = "", val shotTitle: String = "",
    val openAudio: String = open,
)

private val StudioState.canSaveRevp
    get() = document.layers.all { it.node.revpCompatible }

internal fun StudioState.pickerExtensions(command: Command, format: String? = null): List<String> = when (command) {
    Command.Recovery -> listOf(if (format.equals("revp", true)) "revp" else "ora")
    Command.Animation -> animationExportExtensions
    Command.ImportLayer -> DocumentFiles.imageExtensions
    Command.Open -> DocumentFiles.openExtensions
    Command.Export -> {
        // Only offer v2 from the explicitly labelled command. The regular REVP picker saves a v1 project.
        val choices = if (format == "revp") listOf(format) else DocumentFiles.exportExtensions
        val available = choices.filter {
            it in DocumentFiles.flatExportExtensions ||
                (animation.timeline == null && document.canExportLayered(it, savedSelections.items))
        }
        exportExtensions(available, format)
    }
    else -> when {
        animation.timeline != null -> listOf("revp")
        canSaveRevp && format != "ora" -> DocumentFiles.projectExtensions
        else -> listOf("ora")
    }
}

/** Keep completed imports in the library, but only update the tool that opened the picker. */
internal fun StudioState.brushAssetReceiver(
    pattern: Boolean, selected: (String?) -> Unit,
): ((List<ImportedBrushAsset>) -> Unit)? {
    val preset = activePreset?.filename
    if (preset == null && !canEditRasterSurface) return null
    val originalTool = tool
    val originalStamp = stamps.selectedId
    return { assets ->
        if (assets.isNotEmpty()) {
            val entries = assets.associate { it.filename to it.label }
            if (pattern) presets.customPatterns = presets.customPatterns + entries
            else presets.customMaskTips = presets.customMaskTips + entries
        }
        if (tool == originalTool && activePreset?.filename == preset && stamps.selectedId == originalStamp &&
            (preset != null || canEditRasterSurface)
        ) {
            selected(assets.firstOrNull()?.filename)
        }
    }
}

internal class DesktopController(
    val session: DesktopSession,
    val prefs: DesktopPreferences,
    private val windowState: WindowState,
    var labels: FileLabels,
    private val exit: () -> Unit,
) {
    private val tasks = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
    private val previewIO = Dispatchers.IO.limitedParallelism(2)
    val state = session.state
    var nextSelectionName: String? = null
    var selectionLayerName: String? = null
    var pastedLayerName: String? = null
    val localBackups = DesktopLocalBackups(this, tasks)
    val gradientMaps = DesktopGradientMaps(this, tasks)
    val painting get() = state.document.width > 0
    val setupRequired get() = !prefs.workspaceSetupCompleted && !painting && !settingsOverCanvas
    val startTab get() = if (state.homeEntry == 0) 0 else 1
    var tab by mutableIntStateOf(startTab)
    // A gallery launch preference still allows returning home. Only hidden home changes the root.
    val backRootTab get() = if (state.homeEntry == 2) 1 else 0
    val homeTab get() = if (tab == 0) backRootTab else tab
    var startInTemplates = false
        private set
    private val brushAutosave = DesktopBrushAutosave(tasks, { prefs.captureBrush(state) }, prefs::saveBrush) {
        if (session.error == null) session.error = SessionError(Res.string.brush_metadata_save_failed)
    }
    var brushStudio by mutableStateOf(false)
        private set
    var settingsOverCanvas by mutableStateOf(false)
    var settingsStart by mutableStateOf(SettingsSubPage.MAIN)
    var brushStudioBack: (() -> Unit)? = null
    var creationBack: (() -> Unit)? = null
    var dashboardBack by mutableStateOf<(() -> Unit)?>(null)
    var requestCanvasReturn: (() -> Unit)? = null
    // The full-page creation screen temporarily removes DesktopHome. Retain metadata, never bitmaps.
    val galleryThumbnails = DesktopGalleryThumbnails()
    var galleryScan by mutableStateOf(GalleryScan(emptyList(), false))
    var galleryBack: (() -> Unit)? = null
    private val canDropFiles get() = !blocked && !state.busy && !setupRequired && !settingsOverCanvas &&
        !brushStudio && session.pendingCanvas == null
    val canImportGallery get() = !painting && canDropFiles
    val fileDrops = DesktopFileDrops(
        available = { canDropFiles && owner?.isDropSurfaceClear() == true },
        painting = { painting },
        open = ::open,
    )
    var homeImportDialog = false
    var settingsBack: (() -> Unit)? = null
    val settingsActive get() = !blocked && !setupRequired && session.pendingCanvas == null &&
        (settingsOverCanvas || (!painting && homeTab == 2))
    var owner: Window? = null
    private var activeModal by mutableStateOf<Modal?>(null)
    var modal: Modal?
        get() = activeModal
        set(value) {
            if (activeModal !== value) {
                gradientMaps.finishReplace(false)
                (activeModal as? Modal.Adjustment)?.preview?.close()
                (activeModal as? Modal.Timelapse)?.viewer?.close()
                if ((activeModal as? Modal.Transform)?.editor?.clipboard == true) session.cancelPaste()
            }
            if (value != null) {
                state.layerSliders.cancel()
                state.cancelShortcutInput()
                state.history.dismiss()
            }
            if (value != Modal.New) creationBack = null
            activeModal = value
        }
    var choosing by mutableStateOf(false)
        private set
    private var previousPlacement = WindowPlacement.Floating
    val name get() = if (session.recovered) labels.recovered else session.source?.name ?: labels.untitled
    val title get() = if (state.document.modified) "$name *" else name
    private val blocked get() = modal != null || choosing || session.error != null ||
        state.palettes.managing || state.editingGradient || state.stamps.managing

    fun completeSetup(
        home: Boolean, uiScale: Float, fontScale: Float, style: StudioLayoutStyle, backdrop: Boolean,
    ) {
        if (!setupRequired) return
        state.homeEntry = if (home) 0 else 2
        state.appearance.homeShaderEnabled = backdrop
        state.appearance.homeShaderUserForced = backdrop && state.appearance.homeShaderUserForced
        state.appearance.uiScale = uiScale
        state.appearance.fontScale = fontScale
        state.applyStyle(style)
        tab = startTab
        prefs.workspaceSetupCompleted = true
    }

    fun openMemory() {
        if (!painting || blocked || session.drawing || state.busy) return
        session.inspectHistory { if (!blocked && painting) modal = Modal.Memory(it) }
    }

    fun releaseCaches(prompt: Modal.Memory, done: (String) -> Unit) {
        if (modal !== prompt || choosing || session.error != null) return
        session.releaseCaches {
            galleryThumbnails.releaseUnused()
            if (modal === prompt) done(jvmHeapUsage())
        }
    }

    fun clearUndoHistory(prompt: Modal.Memory) {
        if (modal !== prompt || choosing) return
        session.clearUndoHistory(prompt.history) { after ->
            if (modal === prompt) modal = after?.let { Modal.Memory(it) }
        }
    }

    fun openTemplates() {
        if (painting || blocked || state.busy || setupRequired) return
        startInTemplates = true
        modal = Modal.New
    }

    fun openBrushStudio() {
        if (!painting || state.busy || blocked || session.drawing || settingsOverCanvas) return
        state.cancelShortcutInput()
        state.history.dismiss()
        brushAutosave.enter()
        brushStudio = true
    }

    fun leaveBrushStudio() {
        brushStudioBack = null
        brushAutosave.leave()
        brushStudio = false
    }

    fun importDroppedBrushes(files: List<File>, group: String, success: () -> Unit) {
        if (!canImportGallery || files.isEmpty()) return
        val capacity = com.reverie.paint.model.BrushCatalog.MAX_COPIES - state.presets.catalog.copies.size
        transferAsset(
            transfer = { readDroppedBrushes(files, group, prefs.brushAssets, capacity) },
            unsupported = Res.string.brush_archive_unsupported,
        ) { batch ->
            if (state.importHomeBrushes(batch.transfer, batch.factory)) {
                brushAutosave.saveImport()
                if (!reportBrushImport(batch.transfer)) success()
            } else {
                session.error = SessionError(Res.string.file_error, description = Res.string.brush_archive_unsupported)
            }
        }
    }

    fun key(event: KeyEvent): Boolean {
        val transform = modal as? Modal.Transform
        if (transform != null && session.error == null) return transform.editor.key(state, event)
        if (modal == Modal.New && event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
            if (session.error != null || state.editingText) return false
            if (!state.busy && !choosing) creationBack?.invoke() ?: run { modal = null }
            return true
        }
        if (blocked || setupRequired || homeImportDialog) return false
        if (brushStudio) {
            if (event.key != Key.Escape || event.type != KeyEventType.KeyDown || state.editingText) return false
            brushStudioBack?.invoke() ?: leaveBrushStudio()
            return true
        }
        if (!painting || settingsOverCanvas) {
            if (event.type != KeyEventType.KeyDown) return false
            // Preserve the gallery folder and card while the document worker is loading.
            if (session.pendingCanvas != null && event.key == Key.Escape) return true
            if (event.key == Key.Escape) {
                when {
                    // Let Compose dispatch to the topmost dialog or popup before the settings page.
                    settingsActive && settingsBack != null -> return false
                    settingsOverCanvas -> settingsOverCanvas = false
                    homeTab == 1 && galleryBack != null -> galleryBack?.invoke()
                    homeTab == 0 && dashboardBack != null -> dashboardBack?.invoke()
                    homeTab != backRootTab -> tab = backRootTab
                    else -> return false
                }
                return true
            }
            // A home search box must never dispatch editing or drawing shortcuts to the canvas.
            if (!event.isCtrlPressed || event.isAltPressed || event.isShiftPressed) return false
            val command = when (event.key) {
                Key.Q -> Command.Close
                Key.N -> if (!painting) Command.New else return false
                Key.O -> if (!painting) Command.Open else return false
                else -> return false
            }
            execute(command)
            return true
        }
        if (state.onboarding.active) return state.onboarding.key(event)
        // Pass Escape and editing shortcuts to the topmost dialog, preserving the draft underneath.
        if (event.type == KeyEventType.KeyDown &&
            (state.workspaceMenuOpen || state.toolPopupOpen || state.typography.pickerOpen)
        ) return false
        // Key-up must still release any tool held before the editor took focus.
        if (state.typography.active && event.type == KeyEventType.KeyDown &&
            (event.key == Key.Escape || event.isCtrlPressed && event.key == Key.Enter)
        ) return studioKey(state, event, session.drawing, session::cancel) { execute(it, fromPanel = false) }
        if (state.typography.active && event.type == KeyEventType.KeyDown &&
            event.isCtrlPressed && event.key == Key.S && !event.isAltPressed
        ) {
            execute(if (event.isShiftPressed) Command.SaveAs else Command.Save)
            return true
        }
        if (state.editingText && event.type == KeyEventType.KeyDown) return false
        if (event.key == Key.Escape && event.type == KeyEventType.KeyDown &&
            (state.layerSliders.cancel() || state.cancelShortcutDrag() || state.cancelOverlayDrag())
        ) return true
        if (state.shape.active && event.type == KeyEventType.KeyDown && !state.busy &&
            (event.key == Key.Escape || event.key == Key.Enter || event.key == Key.NumPadEnter)
        ) return studioKey(state, event, session.drawing, session::cancel) { execute(it, fromPanel = false) }
        val escape = event.key == Key.Escape && event.type == KeyEventType.KeyDown
        // Closing a floating panel must not discard vertices between strokes.
        if (escape && !session.drawing && !state.lasso.drawing) {
            if (state.guidePanelOpen) {
                state.guidePanelOpen = false
                return true
            }
            if (state.savedSelections.open) {
                state.savedSelections.open = false
                return true
            }
        }
        if (state.lasso.active && event.type == KeyEventType.KeyDown) {
            when (event.key) {
                Key.Escape -> state.lasso.clear()
                Key.Enter, Key.NumPadEnter -> execute(Command.FinishLasso)
                else -> return studioKey(state, event, state.lasso.drawing, state.lasso::cancelStroke) {
                    execute(it, fromPanel = false)
                }
            }
            return true
        }
        if (escape && !session.drawing) {
            if (state.tool.colorSelects && state.selectionPropsOpen) {
                state.selectionPropsOpen = false
                return true
            }
            if (state.zenMode && !state.gradientDraft.active && !state.quickShape.active && !state.busy) {
                state.toggleZenMode()
                return true
            }
            if (state.dismissOverlayPanel()) return true
        }
        if (escape && windowState.placement == WindowPlacement.Fullscreen && !session.drawing &&
            !state.gradientDraft.active
        ) {
            windowState.placement = previousPlacement
            return true
        }
        return studioKey(state, event, session.drawing, session::cancel) { execute(it, fromPanel = false) }
    }

    fun flipCanvas(horizontal: Boolean) {
        val command = if (horizontal) Command.Mirror else Command.FlipVertical
        if (blocked || session.drawing || state.lasso.drawing || !state.available(command)) return
        session.flipCanvas(horizontal)
    }

    private val gradientViewCommands = setOf(
        Command.Fit, Command.ActualSize, Command.ZoomIn, Command.ZoomOut, Command.RotateLeft,
        Command.RotateRight, Command.RotateQuarterLeft, Command.RotateQuarterRight, Command.ResetRotation,
        Command.Mirror, Command.FlipVertical, Command.ResetLayout, Command.ZenMode,
        Command.LockView, Command.PixelGrid, Command.Guides, Command.GuideLines,
        Command.CloseGuidePanel, Command.GuideAssist,
        Command.SymmetryGuide, Command.PerspectiveGuide, Command.CyclePlayback,
    )

    fun execute(command: Command) = execute(command, fromPanel = true)

    fun executeGesture(command: Command) = execute(command, fromPanel = false)

    private fun execute(command: Command, fromPanel: Boolean) {
        if (command == Command.Close && !state.busy && !choosing) {
            when (modal) {
                Modal.New -> modal = null
                is Modal.FilterLayer, is Modal.PixelFilter -> {
                    // A window close acts like Back in the filter HUD. Leave the document
                    // open so a second close still follows the ordinary unsaved-work guard.
                    if (session.error == null && !state.editingText) modal = null
                    return
                }
                else -> Unit
            }
        }
        if (blocked || state.busy) return
        if (command != Command.Undo && command != Command.Redo && !state.available(command)) return
        if (state.typography.active && command == Command.Undo) return state.typography.finish(false)
        if (state.shape.active && command == Command.Undo) {
            if (state.shape.nodes.size > 1 && !session.drawing) state.undoShapeNode() else state.cancelShape()
            return
        }
        if (state.gradientDraft.active && command == Command.Undo) {
            state.cancelGradient()
            return
        }
        if (state.quickShape.active && command == Command.Undo) {
            session.cancel()
            return
        }
        if (session.drawing && command != Command.Close) return
        if (state.applySelectionShortcut(command)) return
        if ((state.shape.active || state.gradientDraft.active || state.typography.active) && command !in gradientViewCommands) {
            if (command != Command.Redo) session.settled { execute(command, fromPanel) }
            return
        }
        if (state.lasso.active) {
            when (command) {
                Command.Undo -> return state.undoLassoPoint(fromHistory = true)
                Command.UndoLassoPoint -> return state.undoLassoPoint()
                Command.FinishLasso -> return state.finishLasso(session::selectLasso)
                Command.CancelLasso -> return state.lasso.clear()
                else -> if (state.lasso.drawing && command != Command.Close) return
            }
        }
        if (command.targetsFilter) {
            session.settled {
                if (blocked || state.busy) return@settled
                val targets = state.filterTargets()
                if (targets.isEmpty()) return@settled
                val initial = when (command) {
                    Command.FilterRecentEdit, Command.FilterRecentApply ->
                        session.recentFilter ?: return@settled state.actions.noRecentFilter()
                    else -> null
                }
                if (command == Command.FilterRecentApply && initial != null) {
                    session.applyPixelFilter(state.document, initial, targets)
                } else {
                    val preview = session.pixelFilterPreview(targets, ::previewFailure)
                    val editor = StudioCanvasFilter(
                        preview.original, targets, { preview.image }, preview::request,
                        apply = { plan ->
                            if (dismissFilter(preview)) session.applyPixelFilter(preview.original, plan, targets)
                        },
                        dismiss = { dismissFilter(preview) }, entry = command, initial = initial,
                    )
                    modal = Modal.PixelFilter(preview, command, targets, initial, editor)
                }
            }
            return
        }
        val view = state.viewport
        when (command) {
            Command.New -> guard {
                startInTemplates = false
                modal = Modal.New
            }
            Command.SaveSelection -> nextSelectionName?.let { session.editSavedSelection(SavedSelectionEdit.Save(it)) }
            Command.AddSelectionMask -> {
                val layer = state.document.current ?: return
                val name = layer.name.trim().takeIf { isSavedSelectionName(it) } ?: nextSelectionName ?: return
                session.editSavedSelection(SavedSelectionEdit.Save(name, layer.id))
            }
            Command.Open -> choose(command) { open(it) }
            Command.Recent -> modal = Modal.Recent
            Command.Properties -> session.properties { modal = Modal.Properties(it) }
            Command.ComicPanels -> session.panels { modal = Modal.Panels(it) }
            Command.ImportLayer -> choose(command) { modal = Modal.ImportLayer(it) }
            Command.Animation, Command.PlayPause -> if (state.animation.timeline != null) {
                session.previewTimeline { modal = Modal.Playback(it, command == Command.PlayPause) }
            } else {
                session.previewFrames { modal = Modal.Preview(it) }
            }
            Command.CyclePlayback -> state.cyclePlaybackMode()
            Command.Reference -> if (!state.reference.loading) modal = Modal.ReferenceAlbum(state.reference)
            Command.Guides -> state.guidePanelOpen = !state.guidePanelOpen
            Command.CloseGuidePanel -> state.guidePanelOpen = false
            Command.GuideLines -> state.guides = state.guides.copy(linesVisible = !state.guides.linesVisible)
            Command.GuideAssist -> state.guides = state.guides.copy(config = state.guides.config.toggledAssist())
            Command.SymmetryGuide -> state.openGuideMode(GuideMode.SYMMETRY)
            Command.PerspectiveGuide -> state.openGuideMode(GuideMode.PERSPECTIVE)
            Command.PixelGrid -> state.appearance.pixelGridEnabled = !state.appearance.pixelGridEnabled
            Command.OnionSettings -> modal = Modal.Onion
            Command.OnionSkin -> {
                if (state.animation.timeline != null) state.animation.toggleOnion() else {
                    val view = state.flipbook.display
                    val mode = if (view.mode == FrameMode.ONION) FrameMode.ALL else FrameMode.ONION
                    session.showFrames(view.copy(mode = mode))
                }
            }
            Command.Navigator -> showOverview(navigate = true)
            Command.Recovery -> recoveryCopies()
            Command.Copy, Command.Cut -> session.transfer(command)
            Command.Paste -> session.settled {
                if (!blocked && state.available(command)) session.paste(pastedLayerName) { selection ->
                    openTransform(selection, pasted = true)
                }
            }
            Command.Save -> save()
            Command.SaveAs -> save(forceNew = true)
            Command.SaveTemplate -> session.properties { modal = Modal.SaveTemplate(it.dpi ?: 300) }
            Command.Export -> save(export = true)
            Command.Home -> guard(autoSave = !state.promptSaveOnExit) {
                requestCanvasReturn?.invoke() ?: session.returnHome()
            }
            Command.Settings -> if (painting) {
                state.cancelShortcutInput()
                state.history.dismiss()
                settingsStart = SettingsSubPage.MAIN
                settingsOverCanvas = true
            } else tab = 2
            Command.Close -> guard(proceed = ::close)
            Command.ZoomIn, Command.ZoomOut -> {
                val increase = command == Command.ZoomIn
                if (fromPanel) view.zoom(increase) else state.zoomFromShortcut(increase)
            }
            Command.PickLayer -> state.pickLayerFromShortcut(session)
            Command.QuickMenu -> state.toggleCanvasMenu(session)
            Command.DisableTouch -> state.toggleTouch()
            Command.Fit -> view.fitCanvas()
            Command.ActualSize -> view.actualSize()
            Command.RotateLeft -> view.rotate(false)
            Command.RotateRight -> view.rotate(true)
            Command.RotateQuarterLeft -> view.rotateQuarter(false)
            Command.RotateQuarterRight -> view.rotateQuarter(true)
            Command.ResetRotation -> view.resetRotation()
            Command.Mirror, Command.FlipVertical -> {
                val horizontal = command == Command.Mirror
                view.mirror(vertical = !horizontal)
                state.actions.viewFlip(horizontal, if (horizontal) view.mirrored else view.flippedY)
            }
            Command.LockView -> view.locked = !view.locked
            Command.Tone -> session.settled {
                if (state.available(command)) modal = Modal.Tone(session.tonePreview(::previewFailure))
            }
            Command.Transform -> session.settled { openTransform() }
            Command.CopySelectionHere, Command.CutSelectionHere,
            Command.CopySelectionNew, Command.CutSelectionNew -> selectionTransform(command)
            Command.Crop -> session.settled { modal = Modal.Crop }
            Command.ResizeImage, Command.ResizeCanvas -> session.settled {
                modal = Modal.Size(canvas = command == Command.ResizeCanvas)
            }
            Command.ZenMode -> state.toggleZenMode()
            Command.FullScreen -> {
                if (windowState.placement == WindowPlacement.Fullscreen) windowState.placement = previousPlacement
                else {
                    previousPlacement = windowState.placement
                    windowState.placement = WindowPlacement.Fullscreen
                }
            }
            Command.Layouts -> modal = Modal.Layouts
            Command.ResetLayout -> state.resetLayout()
            Command.Shortcuts -> modal = Modal.Shortcuts
            else -> session.command(command, fromPanel)
        }
    }

    private fun selectionTransform(command: Command) {
        val document = state.document
        session.settled {
            if (blocked || document != state.document || !state.available(command)) return@settled
            when (command) {
                Command.CopySelectionHere -> openTransform(TransformSelection.Copy, fromSelection = true)
                Command.CutSelectionHere -> openTransform(TransformSelection.Cut, fromSelection = true)
                else -> session.selectionToLayer(command == Command.CutSelectionNew, selectionLayerName) {
                    // A vector copy stays directly editable. The pixel transform cannot carry its paths.
                    if (document.current?.targetsVector != true) openTransform(fromSelection = true)
                }
            }
        }
    }

    private fun openTransform(
        selection: TransformSelection = TransformSelection.Keep,
        pasted: Boolean = false,
        fromSelection: Boolean = false,
    ) {
        val clipboard = selection == TransformSelection.Clipboard
        fun currentTargets() = if (clipboard) listOf(state.document.active) else state.transformTargets()
        val targets = currentTargets()
        if (targets.isEmpty() || blocked) {
            if (clipboard) session.cancelPaste()
            return
        }
        session.transformPreview(targets, selection, ::previewFailure) { preview, bounds, puppetPreview ->
            if (blocked || currentTargets() != targets) {
                if (clipboard) session.cancelPaste()
                preview.close()
                return@transformPreview
            }
            fun finish(plan: StudioTransform?) {
                if ((modal as? Modal.Transform)?.preview !== preview) return
                // Queue the commit before the modal releases the temporary clipboard device.
                if (plan != null) session.transform(
                    preview.original, plan, targets, bounds, selection, stashSelection = !fromSelection && !pasted,
                )
                modal = null
                if (!pasted) state.tool = StudioTool.Brush
            }
            val editor = StudioCanvasTransform(
                bounds, { preview.image }, preview::request,
                apply = ::finish, dismiss = { finish(null) },
                allowAdvanced = selection != TransformSelection.Copy,
                puppetPreview = puppetPreview,
                clipboard = clipboard,
            )
            modal = Modal.Transform(preview, targets, bounds, editor)
            // Opening the editor clears the previous tool's feedback.
            if (pasted) state.actions.clipboard(Command.Paste, success = true, newLayer = !clipboard)
        }
    }

    fun openLayerFilter(request: LayerEdit.Node) {
        if (blocked || state.busy) return
        val target = state.document.layers.getOrNull(request.index) ?: return
        fun show(index: Int) {
            if (!blocked && state.document.layers.getOrNull(index)?.node?.adjustment == true) {
                val preview = session.filterPreview(::previewFailure)
                val editor = StudioCanvasFilter.layer(
                    preview.original, index, { preview.image }, preview::request,
                    apply = { if (dismissFilter(preview)) session.applyFilterLayer(preview.original, it) },
                    dismiss = { dismissFilter(preview) },
                )
                modal = Modal.FilterLayer(preview, index, editor)
            }
        }
        session.settled {
            if (blocked || state.document.layers.getOrNull(request.index) != target) return@settled
            when (request.action) {
                NodeAction.SetAdjustment -> show(request.index)
                // Android creates a default layer first. Cancel restores it, and editing is a separate undo step.
                NodeAction.AddAdjustment, NodeAction.AddAdjustmentAbove ->
                    session.applyFilterLayer(state.document, request) { show(state.document.active) }
                else -> Unit
            }
        }
    }

    private fun dismissFilter(preview: DesktopEditPreview<*>): Boolean {
        if ((modal as? Modal.CanvasEdit)?.preview !== preview) return false
        modal = null
        return true
    }

    private fun previewFailure(failure: Throwable) {
        modal = null
        session.error = SessionError(Res.string.engine_rejected, failure)
    }

    suspend fun preview(entry: RecentArtwork): ArtworkPreview? = withContext(previewIO) {
        readRecentPreview(File(entry.key))?.let {
            ArtworkPreview(it.image, it.width, it.height, it.layers, it.animation)
        }
    }

    suspend fun recoveryPreview(version: FileVersion) = withContext(previewIO) { readRecoveryPreview(version) }

    fun updateSnapshotLimit(limit: Int) {
        val history = modal as? Modal.Recovery
        session.updateSnapshotLimit(limit) { retained ->
            if (history != null && modal === history) modal = history.copy(snapshots = retained)
        }
    }

    fun clearRecoveryHistory(dialog: Modal.Recovery) {
        if (modal !== dialog || (dialog.files.isEmpty() && dialog.snapshots.isEmpty())) return
        session.clearRecoveryHistory(dialog.files, dialog.snapshots) { copies, snapshots ->
            if (modal === dialog) modal = Modal.Recovery(copies, snapshots)
        }
    }

    fun recoveryCopies() {
        session.recoveryCopies { copies, snapshots -> modal = Modal.Recovery(copies, snapshots) }
    }

    private fun canUseHistory(dialog: Modal.Recovery, version: FileVersion) =
        modal === dialog && !state.busy && !choosing && session.error == null &&
            (version in dialog.snapshots || version in dialog.files)

    fun restoreHistory(dialog: Modal.Recovery, version: FileVersion) {
        if (!canUseHistory(dialog, version)) return
        modal = null
        if (version in dialog.snapshots) {
            session.restoreSnapshot(version) { settingsOverCanvas = false }
        } else {
            guard {
                session.open(version.path.toFile(), restore = true, expected = version) { settingsOverCanvas = false }
            }
        }
    }

    fun copyHistory(dialog: Modal.Recovery, version: FileVersion, suggestedName: String) {
        if (!canUseHistory(dialog, version)) return
        chooseDestination(Command.Recovery, version.path.toFile().extension, suggestedName) { destination ->
            copyHistoryTo(dialog, version, destination)
        }
    }

    internal fun copyHistoryTo(dialog: Modal.Recovery, version: FileVersion, destination: FileVersion) {
        if (!canUseHistory(dialog, version)) return
        if (destination.exists) {
            session.error = SessionError(Res.string.file_error, description = Res.string.snapshot_new_file)
            return
        }
        modal = null
        session.copySnapshot(version, destination) { copy ->
            val file = copy.path.toFile()
            galleryThumbnails.invalidate(file)
            if (state.document.modified) {
                modal = Modal.SnapshotSaved(file)
            } else {
                session.open(file, expected = copy) { settingsOverCanvas = false }
            }
        }
    }

    fun restore(file: File) {
        modal = null
        guard { session.open(file, restore = true) { settingsOverCanvas = false } }
    }

    // Gallery actions can lack a measured card, for example when invoked from a menu.
    fun open(file: File, card: Rect?, focus: Offset? = null) =
        openFile(file, CanvasCard(file.absolutePath, card ?: Rect.Zero, focus))

    fun open(file: File) = openFile(file, null)

    private fun openFile(file: File, gallery: CanvasCard?) {
        if (blocked || state.busy || settingsOverCanvas || brushStudio) return
        guard { session.open(file.absoluteFile, gallery = gallery, onTimeline = ::previewTimeline) }
    }

    private fun guard(autoSave: Boolean = false, proceed: () -> Unit) {
        state.cancelShortcutDrag()
        session.settled {
            when {
                !state.document.modified -> proceed()
                autoSave -> save(done = proceed)
                else -> modal = Modal.Unsaved(proceed)
            }
        }
    }

    fun exportFromGear(extension: String) {
        if (state.available(Command.Export) && !blocked && !session.drawing) save(export = true, format = extension)
    }

    fun save(forceNew: Boolean = false, export: Boolean = false, format: String? = null, done: () -> Unit = {}) {
        val current = session.target
        val needsOra = current?.extension.equals("revp", true) && !state.canSaveRevp
        val needsTimeline = state.animation.timeline != null && !current?.extension.equals("revp", true)
        if (current != null && !needsOra && !needsTimeline && !forceNew && !export) {
            writeFile(current, export = false, destination = null, done)
            return
        }
        // The native chooser takes window focus and cancels any live slider contact.
        if (state.layerSliders.dragging) return session.settled { save(forceNew, export, format, done) }
        val command = if (export) Command.Export else Command.SaveAs
        val suggested = if (export && format == "revp") {
            (session.source?.nameWithoutExtension ?: labels.untitled) + "-infinite.revp"
        } else null
        chooseDestination(command, format, suggested) { saveTo(it, export, done) }
    }

    // Capture metadata when the picker returns, before a confirmation dialog or queued engine work.
    private fun chooseDestination(
        command: Command, format: String? = null, suggestedName: String? = null,
        extensions: List<String> = state.pickerExtensions(command, format), selected: (FileVersion) -> Unit,
    ) {
        showFileDialog({ selectFile(command, format, suggestedName, extensions)?.let { FileVersion.observe(it) } }) { destination ->
            prefs.directory = destination.path.toFile().parentFile
            selected(destination)
        }
    }

    internal fun saveTo(destination: FileVersion, export: Boolean, done: () -> Unit = {}) {
        val file = destination.path.toFile()
        val extension = file.extension.lowercase()
        val issue = when (extension) {
            "revp" -> when {
                export && destination.exists -> Res.string.export_infinite_new_file
                export && (state.animation.timeline != null ||
                    !state.document.canExportLayered("revp", state.savedSelections.items)) ->
                    Res.string.export_infinite_unsupported
                !state.canSaveRevp -> Res.string.tree_ora_only
                else -> null
            }
            "ora" -> if (state.animation.timeline != null) Res.string.timeline_revp_only else null
            "kra" -> when {
                state.animation.timeline != null -> Res.string.timeline_revp_only
                !state.document.canExportLayered("kra", state.savedSelections.items) ->
                    Res.string.tree_kra_unsupported
                destination.hasData -> Res.string.kra_new_file
                else -> null
            }
            "psd" -> when {
                state.animation.timeline != null -> Res.string.timeline_revp_only
                !state.document.canExportLayered("psd", state.savedSelections.items) ->
                    Res.string.tree_psd_unsupported
                export && destination.hasData -> Res.string.psd_new_file
                else -> null
            }
            else -> null
        }
        if (issue != null) {
            session.error = SessionError(Res.string.file_error, description = issue)
            return
        }
        val write = { writeFile(file, export, destination, done) }
        if (destination.exists) modal = Modal.Replace(file, write) else write()
    }

    private fun writeFile(file: File, export: Boolean, destination: FileVersion?, done: () -> Unit) {
        session.save(file, export, destination, onOraRequired = { issue ->
            modal = Modal.SaveOra("${file.nameWithoutExtension}.ora", fileMessage(issue), done)
        }) {
            galleryThumbnails.invalidate(file)
            done()
        }
    }

    fun saveAsOra(prompt: Modal.SaveOra) {
        if (modal !== prompt || state.busy || choosing || session.error != null) return
        modal = null
        // Keep the pending close/open action until the new destination has actually been saved.
        val canvas = session.canvasIdentity
        chooseDestination(Command.SaveAs, "ora", prompt.suggestedName) { destination ->
            if (session.canvasIdentity === canvas && !blocked && !state.busy) {
                saveTo(destination, export = false, done = prompt.done)
            }
        }
    }

    private fun exportComps(single: LayerComp?) {
        if (blocked) return
        val request = session.compExportRequest(single) ?: return
        state.layerCompExported = false
        val suggested = single?.suggestedPngName() ?: "${session.source?.nameWithoutExtension ?: labels.untitled}.zip"
        showFileDialog({
            selectFile(Command.Export, suggestedName = suggested, extensions = listOf(request.extension))
                ?.let { FileVersion.observe(it) }
        }) { destination ->
            prefs.directory = destination.path.toFile().parentFile
            exportCompsTo(request, destination)
        }
    }

    internal fun exportCompsTo(request: CompExportRequest, destination: FileVersion) {
        if (blocked || !session.canExportComps(request)) return
        val file = destination.path.toFile()
        if (!file.extension.equals(request.extension, ignoreCase = true)) {
            session.error = SessionError(Res.string.invalid_extension, "*.${request.extension}")
            return
        }
        val write = { session.writeComps(request, destination) { galleryThumbnails.invalidate(file) } }
        if (destination.exists) modal = Modal.Replace(file, write) else write()
    }

    fun previewTimeline(source: TimelineSource) {
        modal = Modal.Timeline(source)
    }

    fun editTimelineCopy(preview: Modal.Timeline) {
        if (modal !== preview || state.busy || !preview.source.canEditCopy) return
        modal = null
        val version = preview.source.version
        session.open(version.path.toFile(), expected = version, editCopy = preview.source)
    }

    fun exportAnimation(preview: Modal, request: AnimationExportRequest) {
        if (modal !== preview || state.busy) return
        val timeline = when (preview) {
            is Modal.Playback -> preview.source.preview.timeline
            is Modal.Timeline -> preview.source.preview.timeline
            is Modal.Preview -> null
            else -> return
        }
        val audible = timeline?.audio.orEmpty().any { !it.clip.muted && it.clip.volume > 0f }
        if (request.format !in animationExportExtensions &&
            !(audible && request.format in timelineAudioExportExtensions)
        ) return
        val name = (preview as? Modal.Timeline)?.source?.version?.path?.toFile()?.nameWithoutExtension
        fun write(target: FileVersion) {
            when (preview) {
                is Modal.Playback -> session.writeProjectTimeline(
                    preview.source, target, request.mode, request.fps, request.options,
                )
                is Modal.Timeline -> session.writeTimeline(
                    preview.source, target, request.mode, request.fps, request.options,
                )
                is Modal.Preview -> session.writeFrames(target.path.toFile(), preview.book, target, request)
            }
        }
        modal = null
        chooseDestination(Command.Animation, suggestedName = name, extensions = listOf(request.format)) { destination ->
            if (destination.exists) {
                modal = Modal.Replace(destination.path.toFile()) { write(destination) }
            } else write(destination)
        }
    }

    private fun openTimelapse(item: HomeArtwork?) {
        val recorder = session.timelapseRecorder ?: return
        if (blocked || state.busy || painting != (item == null)) return
        fun show() {
            if (blocked || painting != (item == null)) return
            val title = item?.name ?: session.source?.nameWithoutExtension ?: labels.untitled
            val author = state.authorProfiles.active.profile.forExport()?.artist.orEmpty()
            val viewer = DesktopTimelapseViewer(title, recorder, item, author) { state.timelapse.stats = it }
            modal = Modal.Timelapse(viewer)
            viewer.open()
        }
        if (item == null) session.reviewRecording(::show) else show()
    }

    fun exportTimelapse(dialog: Modal.Timelapse, options: TimelapseExportOptions) {
        val viewer = dialog.viewer
        if (modal !== dialog || viewer.busy || viewer.replace != null) return
        val extension = options.format.name.lowercase()
        showFileDialog({
            selectFile(
                Command.Export, suggestedName = "${viewer.title}.$extension", extensions = listOf(extension),
            )?.let { FileVersion.observe(it) }
        }) { destination ->
            if (modal === dialog) {
                prefs.directory = destination.path.toFile().parentFile
                viewer.requestExport(destination, options)
            }
        }
    }

    private fun choose(command: Command, selected: (File) -> Unit) =
        chooseFile({ selectFile(command) }, selected = selected)

    internal fun chooseFile(dialog: () -> File?, updateDirectory: Boolean = true, selected: (File) -> Unit) {
        showFileDialog(dialog) { file ->
            if (updateDirectory) prefs.directory = file.parentFile
            selected(file)
        }
    }

    internal fun <T : Any> showFileDialog(dialog: () -> T?, selected: (T) -> Unit) {
        if (choosing) return
        // Run after Compose has dismissed the menu or save prompt that opened this dialog.
        choosing = true
        state.cancelShortcutInput()
        EventQueue.invokeLater {
            val file = try {
                dialog()
            } catch (failure: Exception) {
                session.error = SessionError(Res.string.file_error, failure)
                null
            } finally {
                choosing = false
            }
            if (file != null) selected(file)
        }
    }

    private fun importTimelineAudio() {
        if (blocked || state.busy || !painting) return
        val doc = state.document
        val timeline = state.animation.timeline ?: return
        showFileDialog({
            assetChooser(owner, prefs.directory, labels.openAudio, timelineAudioExtensions, false)?.let {
                FileVersion.observe(it)
            }
        }) { source ->
            if (blocked || state.busy || doc !== state.document || timeline !== state.animation.timeline) {
                return@showFileDialog
            }
            prefs.directory = source.path.toFile().parentFile
            session.importTimelineAudio(source)
        }
    }

    private fun importStoryboard(text: String?, name: String) {
        if (blocked || state.busy || !painting) return
        if (text != null) return session.importStoryboard(name, null, text)
        val doc = state.document
        val timeline = state.animation.timeline
        showFileDialog({
            assetChooser(owner, prefs.directory, labels.openStoryboard, storyboardExtensions, false)?.let {
                FileVersion.observe(it)
            }
        }) { source ->
            if (blocked || state.busy || doc !== state.document || timeline !== state.animation.timeline) {
                return@showFileDialog
            }
            prefs.directory = source.path.toFile().parentFile
            session.importStoryboard(name, source, null)
        }
    }

    private fun exportStoryboard(cells: Int) {
        val timeline = state.animation.timeline ?: return
        if (blocked || state.busy || !painting || timeline.storyboard == null) return
        val doc = state.document
        showFileDialog({
            val filename = (session.source?.nameWithoutExtension ?: labels.storyboardName) + ".pdf"
            assetChooser(owner, prefs.directory, labels.saveStoryboard, listOf("pdf"), true, filename)?.let {
                FileVersion.observe(it)
            }
        }) { destination ->
            val target = destination.path.toFile()
            prefs.directory = target.parentFile
            fun write() {
                if (doc !== state.document || timeline !== state.animation.timeline) {
                    session.error = SessionError(Res.string.file_error, FileFailure(FileError.CHANGED, null))
                    return
                }
                session.writeStoryboard(destination, timeline, cells, labels.pageTitle, labels.shotTitle)
            }
            if (destination.exists) modal = Modal.Replace(target, ::write) else write()
        }
    }

    private fun importTimelineMedia(layerId: Long, time: Int, fps: Int) {
        if (blocked || state.busy || !painting) return
        val document = state.document
        val timeline = state.animation.timeline
        showFileDialog({
            chooseAssetFiles(owner, prefs.directory, labels.importFrames, timelineMediaExtensions)?.map {
                FileVersion.observe(it)
            }
        }) { files ->
            // The default selection can change while a native chooser is open.
            if (blocked || state.busy || document !== state.document || timeline !== state.animation.timeline) {
                return@showFileDialog
            }
            prefs.directory = files.first().path.toFile().parentFile
            session.importTimelineMedia(layerId, time, fps, files)
        }
    }

    init {
        state.animation.onImportMedia = ::importTimelineMedia
        state.animation.onImportAudio = ::importTimelineAudio
        state.animation.onImportStoryboard = ::importStoryboard
        state.animation.onExportStoryboard = ::exportStoryboard
        if (session.timelapseRecorder != null) state.timelapse.onOpen = ::openTimelapse
        state.exportLayerComps = ::exportComps
        state.gradientSwatches.actions = gradientMaps
        state.fillPresets.actions = gradientMaps.fillActions
        state.toolIcons = DesktopToolIcons(this, tasks)
        installBrushExchange()
        state.sampling.patterns = prefs.brushAssets.fillPatterns.library(state.presets) {
            val title = org.jetbrains.compose.resources.getString(Res.string.pattern_import)
            withContext(Dispatchers.Swing) {
                assetChooser(owner, prefs.directory, title, prefs.brushAssets.patterns.extensions, save = false)
                    ?.also { prefs.directory = it.parentFile }
            }
        }
        state.presets.importPattern = { title, selected ->
            importBrushAsset(title, prefs.brushAssets.patterns, selected)
        }
        state.presets.importMaskTip = { title, selected ->
            importBrushAsset(title, prefs.brushAssets.tips, selected)
        }
    }

    private fun importBrushAsset(title: String, store: DesktopBrushAssetStore, selected: (String?) -> Unit) {
        val receive = state.brushAssetReceiver(store === prefs.brushAssets.patterns, selected) ?: return
        importAssets(title, store.extensions, { files ->
            // The still-open picker owns import feedback. Do not stack a file-error dialog over it.
            try {
                store.installBatch(files)
            } catch (_: IOException) {
                emptyList()
            }
        }, complete = receive)
    }

    fun dispose() {
        state.toolIcons = null
        state.animation.onImportMedia = null
        state.animation.onImportAudio = null
        state.animation.onImportStoryboard = null
        state.animation.onExportStoryboard = null
        state.timelapse.onOpen = null
        state.exportLayerComps = null
        state.presets.captureThumbnail = null
        state.presets.importThumbnail = null
        state.presets.customThumbnail = { null }
        state.presets.importBrushes = null
        state.presets.exportBrushes = null
        state.sampling.patterns = null
        state.presets.importPattern = null
        state.presets.importMaskTip = null
        modal = null
        tasks.cancel()
    }

    fun copyPaletteCodes(codes: String) {
        try {
            val content = java.awt.datatransfer.StringSelection(codes)
            java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(content, null)
        } catch (_: IllegalStateException) {
            session.error = SessionError(Res.string.clipboard_error)
        } catch (_: SecurityException) {
            session.error = SessionError(Res.string.clipboard_error)
        }
    }

    fun paletteFile(title: String, extract: Boolean = false, palette: ExportPalette? = null) {
        val formats = if (extract) DocumentFiles.imageExtensions else listOf("gpl")
        assetFile(title, formats, palette != null, { transferPalette(it, palette) }) { result ->
            if (result != null && !state.palettes.create(result.name, result.colors)) {
                session.error = SessionError(Res.string.palettes_full)
            }
        }
    }

    fun gradientFile(title: String, stops: List<GradientColorStop>? = null) {
        if (stops != null && !canExportGradient(stops)) {
            session.error = SessionError(Res.string.ggr_export_limit)
            return
        }
        assetFile(title, listOf("ggr"), stops != null, { file ->
            if (stops == null) readGradient(file) else {
                writeGradient(file, stops)
                null
            }
        }) { imported ->
            if (imported != null) state.gradient = state.gradient.copy(stops = imported)
        }
    }

    fun stampFile(title: String, stamp: StudioStamp? = null) {
        val tip = stamp?.let(prefs.stampStore::export)
        if (stamp != null && tip == null) {
            session.error = SessionError(Res.string.tip_missing)
            return
        }
        if (tip != null) {
            assetFile(title, listOf("gbr"), true, { file -> writeTip(file, tip) }) {}
            return
        }
        importStamps(title, presets = false)
    }

    fun importAbrStamps(title: String, dropped: List<File>? = null) = importStamps(title, true, dropped)

    private fun importStamps(title: String, presets: Boolean, dropped: List<File>? = null) {
        if (state.busy || choosing || modal != null || (dropped != null && !canImportGallery)) return
        val existing = state.stamps.items
        if (existing.size >= StudioStamps.MAX_STAMPS) {
            session.error = SessionError(Res.string.stamps_limit)
            return
        }
        val formats = if (presets) listOf("abr") else stampExtensions
        val unsupported = if (presets) Res.string.abr_unavailable else Res.string.tip_format_error
        fun read(files: List<File>): (() -> Unit)? {
            if (presets) return stageStampImport(existing, offerSubset = dropped == null) {
                DesktopAbrCatalog.inspect(files, existing.map { it.name })
            }
            val prepared = StampImport.read(files, StudioStamps.MAX_STAMPS - existing.size) ?: return null
            val publish = prepared.commit(prefs.brushAssets, prefs.stampStore, existing)
            return {
                state.rememberPresetEdits()
                publish(state)
                state.chooseStamp(state.stamps.selectedId)
            }
        }
        fun complete(publish: (() -> Unit)?) {
            if (publish != null) publish() else session.error = SessionError(Res.string.tip_count_exceeded)
        }
        if (dropped == null) {
            importAssets(title, formats, ::read, unsupported, ::complete)
        } else {
            transferAsset({ read(dropped) }, unsupported, complete = ::complete)
        }
    }

    fun reportBrushImport(transfer: BrushTransfer): Boolean {
        if (transfer.approximate == 0 && transfer.skipped == 0) return false
        modal = Modal.BrushReport(transfer.brushes.size, transfer.approximate, transfer.skipped, portable = false)
        return true
    }

    internal fun <T> importAssets(
        title: String, formats: List<String>, transfer: (List<File>) -> T,
        unsupported: StringResource? = null, complete: (T) -> Unit,
    ) {
        if (state.busy || choosing || modal != null) return
        showFileDialog({ chooseAssetFiles(owner, prefs.directory, title, formats) }) { files ->
            prefs.directory = files.first().parentFile
            transferAsset({ transfer(files) }, unsupported, complete = complete)
        }
    }

    internal fun <T> assetFile(
        title: String, formats: List<String>, save: Boolean, transfer: (File) -> T,
        unsupported: StringResource? = null, suggestedName: String? = null, complete: (T) -> Unit,
    ) {
        if (state.busy || choosing || modal != null) return
        chooseFile({ assetChooser(owner, prefs.directory, title, formats, save, suggestedName) }) { file ->
            val perform = {
                transferAsset({ transfer(file) }, if (save) null else unsupported, complete = complete)
            }
            if (save && file.exists()) modal = Modal.Replace(file, perform) else perform()
        }
    }

    internal fun <T> transferAsset(
        transfer: () -> T, unsupported: StringResource? = null, failureMessage: StringResource? = null,
        complete: (T) -> Unit,
    ) {
        if (state.busy) return
        state.busy = true
        tasks.launch {
            try {
                complete(withContext(Dispatchers.IO) { transfer() })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val issue = (failure as? FileFailure)?.issue
                session.error = when {
                    failureMessage != null -> SessionError(Res.string.file_error, description = failureMessage)
                    unsupported != null && (issue == FileError.FEATURES || issue == FileError.DAMAGED) ->
                        SessionError(Res.string.file_error, description = unsupported)
                    else -> SessionError(Res.string.file_error, failure)
                }
            } finally {
                state.busy = false
            }
        }
    }

    private fun showOverview(navigate: Boolean) {
        state.showNavigator = navigate
        state.showPanel(DockItem.REFERENCE)
        if (!state.panelVisible(DockItem.REFERENCE)) modal = Modal.Reference
    }

    fun finishAlbum(album: Modal.ReferenceAlbum, selected: List<ReferenceImage>?) {
        if (modal !== album || choosing || state.busy) return
        if (album.owner === state.reference && selected != null && !album.draft.canApply(selected)) {
            modal = Modal.ReferenceAlbum(album.owner, album.draft.selecting(selected), album.returnToPreview)
            session.error = SessionError(Res.string.reference_error, description = Res.string.file_issue_limit)
            return
        }
        modal = null
        if (album.owner !== state.reference) return
        if (selected != null) {
            album.owner.install(selected)
            showOverview(navigate = false)
        } else if (album.returnToPreview) modal = Modal.Reference
    }

    private fun selectFile(
        command: Command, format: String? = null, suggestedName: String? = null,
        extensions: List<String> = state.pickerExtensions(command, format),
    ): File? {
        val layer = command == Command.ImportLayer
        val open = command == Command.Open || layer
        val export = command == Command.Export
        if (extensions.isEmpty()) {
            val issue = when (format) {
                "revp" -> Res.string.export_infinite_unsupported
                "kra" -> Res.string.tree_kra_unsupported
                else -> Res.string.tree_psd_unsupported
            }
            session.error = SessionError(Res.string.file_error, description = issue)
            return null
        }
        val baseName = suggestedName ?: session.source?.nameWithoutExtension ?: labels.untitled
        val picker = if (command == Command.Animation) AnimationFileChooser(prefs.directory, baseName)
            else JFileChooser(prefs.directory)
        val chooser = picker.apply {
            dialogTitle = when {
                command == Command.Animation -> labels.animation
                layer -> labels.importLayer
                open -> labels.open
                export -> labels.export
                else -> labels.save
            }
            isAcceptAllFileFilterUsed = false
            if (open) fileFilter = FileNameExtensionFilter(
                extensions.joinToString { "*.$it" }, *extensions.toTypedArray(),
            ) else {
                extensions.forEach { addChoosableFileFilter(FileNameExtensionFilter("*.$it", it)) }
                fileFilter = choosableFileFilters.first()
                if (this is AnimationFileChooser) suggest(extensions.first())
                else selectedFile = File(currentDirectory, baseName)
            }
        }
        val result = if (open) chooser.showOpenDialog(owner) else chooser.showSaveDialog(owner)
        if (result != JFileChooser.APPROVE_OPTION) return null
        val file = chooser.selectedFile ?: return null
        if (!open && file.extension.isEmpty()) {
            val ext = (chooser.fileFilter as? FileNameExtensionFilter)?.extensions?.first() ?: extensions.first()
            return File(file.parentFile, "${file.name}.$ext")
        }
        if (file.extension.lowercase() in extensions) return file
        session.error = SessionError(Res.string.invalid_extension, extensions.joinToString { "*.$it" })
        return null
    }

    fun layoutFile(title: String, layout: Workspace?) {
        choosing = true
        EventQueue.invokeLater {
            try {
                val chooser = JFileChooser(prefs.directory).apply {
                    dialogTitle = title
                    isAcceptAllFileFilterUsed = false
                    fileFilter = FileNameExtensionFilter("*.json", "json")
                    if (layout != null) selectedFile = File(currentDirectory, "ReveriePaint.json")
                }
                if (layout == null) {
                    if (chooser.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) {
                        state.workspace = DesktopLayouts.read(chooser.selectedFile)
                    }
                } else if (chooser.showSaveDialog(owner) == JFileChooser.APPROVE_OPTION) {
                    val selected = chooser.selectedFile
                    val file = if (selected.extension.equals("json", true)) selected else File("${selected.path}.json")
                    val write = {
                        try {
                            DesktopLayouts.write(file, layout)
                        } catch (failure: IOException) {
                            session.error = SessionError(Res.string.layout_export_failed, failure)
                        }
                    }
                    if (file.exists()) modal = Modal.Replace(file, write) else write()
                }
            } catch (failure: Exception) {
                val message = if (layout == null) Res.string.layout_import_failed else Res.string.layout_export_failed
                session.error = SessionError(message, failure)
            } finally {
                choosing = false
            }
        }
    }

    private fun close() {
        if (windowState.placement == WindowPlacement.Floating) {
            prefs.windowWidth = windowState.size.width.value.roundToInt()
            prefs.windowHeight = windowState.size.height.value.roundToInt()
        }
        prefs.maximized = windowState.placement == WindowPlacement.Maximized ||
            windowState.placement == WindowPlacement.Fullscreen && previousPlacement == WindowPlacement.Maximized
        try {
            brushAutosave.saveOnClose { prefs.save(state) }
        } catch (_: IOException) {
            modal = Modal.SettingsFailure
            return
        }
        session.prepareClose(exit)
    }

    fun discardSettingsAndClose() {
        if (modal != Modal.SettingsFailure) return
        modal = null
        session.prepareClose(exit)
    }
}
