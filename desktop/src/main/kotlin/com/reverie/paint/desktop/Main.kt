// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import com.reverie.paint.desktop.core.PanelNames
import com.reverie.paint.desktop.core.desktopRasterLimits
import com.reverie.paint.desktop.files.archiveCodec
import com.reverie.paint.studio.*
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.home.TabletSettings
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.flow.drop
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.skia.Image
import org.jetbrains.skiko.GraphicsApi
import org.jetbrains.skiko.SkikoProperties
import top.reverienook.revo.ui.*
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.io.File
import java.util.Properties
import javax.swing.UIManager

// Swing dialogs use Java2D independently of Skiko. On Windows, a software launch can
// otherwise block the event thread creating D3D surfaces for the file chooser's icons.
internal fun configureDialogRendering(properties: Properties, api: GraphicsApi) {
    if (!properties.getProperty("os.name").startsWith("Windows")) return
    if (api.isSoftware()) {
        properties.putIfAbsent("sun.java2d.d3d", "false")
    }
}

fun main(args: Array<String>) {
    // Java2D reads its pipeline flags when AWT initializes, before the first dialog.
    configureDialogRendering(System.getProperties(), SkikoProperties.renderApi)
    val preferences = DesktopPreferences()
    val state = StudioState(desktopRasterLimits).also { preferences.restore(it) }
    installDesktopLanguage(state)
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    val path = if (args.singleOrNull() == "--windows-launcher") {
        System.getenv("REVERIEPAINT_OPEN_DOCUMENT")
    } else args.firstOrNull()
    val initial = path?.let { File(it).absoluteFile }
    // Let AWT drain window disposal before JVM shutdown. The session hook still handles external exits.
    application(exitProcessOnExit = false) {
        val logo = remember {
            val bytes = checkNotNull(DesktopSession::class.java.getResourceAsStream("/icon.png")).use { it.readBytes() }
            BitmapPainter(Image.makeFromEncoded(bytes).use { it.toComposeImageBitmap() })
        }
        val basic = stringResource(Res.string.color_palette_builtin_basic)
        val morandi = stringResource(Res.string.color_palette_builtin_morandi)
        LaunchedEffect(preferences) { preferences.paletteStore.seedIfAbsent(state.palettes, basic, morandi) }
        val area = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
        val windowState = rememberWindowState(
            placement = if (preferences.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            position = WindowPosition(Alignment.Center),
            width = preferences.windowWidth.coerceAtMost(area.width).dp,
            height = preferences.windowHeight.coerceAtMost(area.height).dp,
        )
        val layer = key(state.appLanguage) { stringResource(Res.string.layer_default_paint_layer_base) }
        val background = key(state.appLanguage) { stringResource(Res.string.background_name) }
        val nextSelectionName = key(state.appLanguage) { state.savedSelections.nextName() }
        val insertionIndex by remember { derivedStateOf { state.document.active + 1 } }
        val pastedLayerName = key(state.appLanguage) { stringResource(Res.string.canvas_edit_pasted_layer) }
        val selectionLayerName = key(state.appLanguage) {
            stringResource(Res.string.layer_default_selection, insertionIndex)
        }
        val stamp = key(state.appLanguage) { stringResource(Res.string.layer_default_stamp) }
        val copy = key(state.appLanguage) { stringResource(Res.string.copy_layer) }
        val labels = key(state.appLanguage) {
            FileLabels(
                stringResource(Res.string.file_open), stringResource(Res.string.save_project),
                stringResource(Res.string.image_export), stringResource(Res.string.untitled),
                stringResource(Res.string.recovery_label), stringResource(Res.string.reference_open),
                stringResource(Res.string.layer_import), stringResource(Res.string.flipbook_export),
                stringResource(Res.string.timeline_media_title),
                stringResource(Res.string.storyboard_file_open), stringResource(Res.string.storyboard_file_save),
                stringResource(Res.string.storyboard_file_name),
                stringResource(Res.string.srt_pdf_page_title), stringResource(Res.string.srt_shot_header),
                stringResource(Res.string.anim_audio_file_open),
            )
        }
        DesktopBrushTranslations(state)
        val textLabel = key(state.appLanguage) { stringResource(Res.string.layer_default_text_snippet, "%s") }
        val session = remember {
            DesktopSession(
                state, layer, background, copy, tipMask = preferences.stampStore::mask,
                creationStats = preferences.creationStats, brushAssets = preferences.brushAssets,
                initialBrushPending = preferences.initialBrushPending, fontStore = preferences.fonts,
                referenceStore = preferences.references, recordingDirectory = preferences.recordingDirectory,
            ) { file ->
                preferences.rememberProject(file)
            }
        }
        val controller = remember { DesktopController(session, preferences, windowState, labels, ::exitApplication) }
        DesktopGroupLabel(state, session)
        LaunchedEffect(session) { session.references.watch { session.source } }
        LaunchedEffect(session, state.maxUndoSteps) { session.updateUndoLimit(state.maxUndoSteps) }
        LaunchedEffect(controller) { controller.localBackups.run() }
        SideEffect {
            session.textEditor.label = textLabel
            session.layerLabel = layer
            session.backgroundLabel = background
            session.stampLabel = stamp
            session.copyLabel = copy
            controller.labels = labels
            controller.nextSelectionName = nextSelectionName
            controller.selectionLayerName = selectionLayerName
            controller.pastedLayerName = pastedLayerName
        }
        DisposableEffect(session) {
            if (initial != null) session.open(initial, onTimeline = controller::previewTimeline)
            else session.checkStartupDraft { controller.modal = Modal.StartupRecovery(it) }
            onDispose {
                controller.dispose()
                session.close()
            }
        }
        val canvasRedraw = remember { desktopCanvasRedraw() }
        Window(
            onCloseRequest = { controller.execute(Command.Close) },
            title = if (controller.painting) "${controller.title} — ReveriePaint" else "ReveriePaint",
            state = windowState, icon = logo,
            onPreviewKeyEvent = { event ->
                controller.key(event).also { handled -> if (handled) canvasRedraw?.shortcutHandled() }
            },
        ) {
            DisposableEffect(window) {
                val escape = window.installEscapeKey()
                controller.owner = window
                window.minimumSize = Dimension(minOf(800, area.width), minOf(540, area.height))
                // Compose installs its own DropTarget on the rendering panel. AWT stops there
                // even if it rejects the drag, so a target on the outer content pane never fires.
                val pane = window.contentPane
                val surface = pane.components.singleOrNull { it.dropTarget != null }
                    ?: pane.components.singleOrNull() ?: pane
                val oldTarget = surface.dropTarget
                val target = FileDropTarget(controller.fileDrops)
                surface.dropTarget = target
                onDispose {
                    controller.fileDrops.exit()
                    if (surface.dropTarget === target) surface.dropTarget = oldTarget
                    escape.close()
                    controller.owner = null
                }
            }
            val paintingSurface = controller.painting && !controller.settingsOverCanvas && controller.modal != Modal.New
            val outerText = LocalTextStyle.current
            if (paintingSurface && canvasRedraw != null) {
                DisposableEffect(window, canvasRedraw) {
                    canvasRedraw.attach(window)
                    onDispose { canvasRedraw.close() }
                }
                // A dialog consumes Enter/Esc before controller shortcuts. With a stationary
                // pointer the software surface may never present the final fade-out frame.
                LaunchedEffect(window, canvasRedraw) {
                    snapshotFlow { state.editingText || controller.modal != null }.drop(1).collect { dialogOpen ->
                        if (!dialogOpen) canvasRedraw.shortcutHandled()
                    }
                }
            }
            DesktopTouchInput(window)
            DesktopStudioTheme(window, state, preferences.tablet) {
                DesktopCanvasStage(controller, background = { returning, covered, grid ->
                    // Keep the create page mounted while RevoUI captures the outgoing frame.
                    var creating by remember { mutableStateOf(controller.modal == Modal.New) }
                    if (!controller.painting || covered) SideEffect { creating = controller.modal == Modal.New }
                    if (!covered && (controller.modal == Modal.New || (controller.painting && creating))) {
                        CreateProjectPage(controller)
                    } else {
                        DesktopHome(controller, returning, covered, grid)
                    }
                }) {
                    val metrics = if (paintingSurface) outerText else LocalTextStyle.current
                    CompositionLocalProvider(LocalTextStyle provides metrics) {
                        when {
                            controller.settingsOverCanvas -> DesktopSettings(
                                controller, initialPage = controller.settingsStart,
                            ) { controller.settingsOverCanvas = false }
                            controller.brushStudio -> DesktopBrushWorkbench(controller)
                            else -> {
                                val extract = stringResource(Res.string.palettes_extract)
                                val palettes = remember(controller, extract) {
                                    PaletteHost(
                                        { controller.paletteFile(extract, extract = true) },
                                        controller::copyPaletteCodes,
                                    )
                                }
                                CompositionLocalProvider(
                                    LocalBrushWorkbench provides controller::openBrushStudio,
                                    LocalPaletteHost provides palettes,
                                    LocalStudioTextFonts provides rememberTextFonts(controller),
                                    LocalStudioGear provides remember(controller) { controller.gearHost() },
                                    LocalLayerFilter provides controller::openLayerFilter,
                                    LocalLayerRowAction provides session::runLayerRowAction,
                                ) {
                                    LaunchedEffect(state) {
                                        if (!state.onboarding.completed) state.startOnboarding()
                                    }
                                    val hud = state.performanceHudEnabled
                                    StudioWorkspace(
                                        state, controller.title, logo, session, session.drawTiles, controller::execute,
                                        session::layer, cursors = DesktopDockCursors,
                                        edit = (controller.modal as? Modal.CanvasEdit)?.editor,
                                        canvasOverlay = if (hud) {
                                            { placement -> DesktopPerformanceHud(placement, session::monitorTiles) }
                                        } else null,
                                        onFrameDisplay = { session.showFrames(it) },
                                        onGestureCommand = controller::executeGesture,
                                        onLasso = session::selectLasso,
                                        onSavedSelection = session::editSavedSelection,
                                        onSelectionModifiers = session::applySelectionModifiers,
                                    )
                                    if (controller.modal !is Modal.CanvasEdit) StudioGuideOverlay(state)
                                }
                            }
                        }
                    }
                }
                val metrics = if (paintingSurface) outerText else LocalTextStyle.current
                CompositionLocalProvider(LocalTextStyle provides metrics) { DesktopDialogs(controller, canvasRedraw) }
            }
        }
    }
}

@Composable
private fun DesktopGroupLabel(state: StudioState, session: DesktopSession) {
    val label = key(state.appLanguage) { state.document.defaultGroupName() }
    SideEffect { session.groupLabel = label }
}

@Composable
private fun DesktopStudioTheme(
    window: androidx.compose.ui.awt.ComposeWindow, state: StudioState, tablet: TabletSettings, content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalTabletPressureSource provides rememberDesktopTablet(window, settings = tablet)) {
        StudioTheme(state, content = content)
    }
}

@Composable
internal fun DesktopDialogs(controller: DesktopController, canvasRedraw: CanvasRedraw? = null) {
    val session = controller.session
    val failure = session.error
    if (failure != null) {
        val message = failure.description?.let { stringResource(it) } ?: failure.detail
        StudioMessage(stringResource(failure.title), message) { session.error = null }
        return
    }
    session.timelineProgress?.let {
        StudioRenderProgress(it, session::cancelTimeline)
        return
    }
    val canEdit = controller.modal == null && !session.state.busy && !controller.choosing
    if (canEdit && controller.setupRequired) {
        val state = session.state
        val hz = controller.owner?.graphicsConfiguration?.device?.displayMode?.refreshRate
        StudioWorkspaceSetup(
            state.style, state.homeEntry != 2, state.appearance.uiScale, state.appearance.fontScale,
            state.appearance.homeShaderEnabled, 1000f / (hz?.takeIf { it > 0 } ?: 60),
            showStudioGuide = !state.onboarding.completed, onComplete = controller::completeSetup,
        )
        return
    }
    if (canEdit) controller.prefs.galleryNotice?.let { warning ->
        StudioMessage(stringResource(Res.string.gallery_title), stringResource(warning)) {
            controller.prefs.dismissGalleryNotice()
        }
        return
    }
    if (canEdit && session.state.stamps.managing) {
        val read = stringResource(Res.string.stamps_import)
        val abr = stringResource(Res.string.abr_import_brushes)
        val write = stringResource(Res.string.stamps_export)
        val writePipe = stringResource(Res.string.stamps_export_pipe)
        val importBundle = stringResource(Res.string.stamp_bundle_import)
        val exportBundle = stringResource(Res.string.stamp_bundle_export)
        val bundleTitle = stringResource(Res.string.stamp_bundle_title)
        StudioStampDialog(
            session.state,
            dismiss = { session.state.stamps.managing = false },
            importFile = { controller.stampFile(read) },
            importPresets = { controller.importAbrStamps(abr) },
            exportFile = { controller.stampFile(write, it) },
            exportPipe = { controller.exportStampPipe(writePipe, it) },
            importBundle = { controller.importStampBundles(importBundle) },
            exportBundle = { controller.exportStampBundle(exportBundle, bundleTitle, it) },
            removeStamps = controller::removeStamps,
        )
        return
    }
    if (controller.gradientMaps.showFillEditor) {
        val read = stringResource(Res.string.gradients_import)
        val write = stringResource(Res.string.gradients_export)
        StudioGradientDialog(
            session.state,
            dismiss = { session.state.editingGradient = false },
            importFile = { controller.gradientFile(read) },
            exportFile = { controller.gradientFile(write, it) },
        )
        return
    }
    if (session.state.palettes.managing) {
        val read = stringResource(Res.string.palettes_import)
        val write = stringResource(Res.string.palettes_export)
        val extract = stringResource(Res.string.palettes_extract)
        StudioPaletteDialog(
            session.state,
            onImport = { controller.paletteFile(read) },
            onExport = { name, colors -> controller.paletteFile(write, palette = ExportPalette(name, colors)) },
            onExtract = { controller.paletteFile(extract, extract = true) },
        )
        return
    }
    val dismiss = { controller.modal = null }
    when (val dialog = controller.modal) {
        null -> Unit
        is Modal.StampBundleReport -> StudioMessage(
            stringResource(Res.string.stamp_bundle_title),
            if (dialog.approximate == 0 && dialog.skipped == 0) {
                stringResource(Res.string.stamp_bundle_result, dialog.count)
            } else {
                stringResource(Res.string.stamp_bundle_conversion, dialog.count, dialog.approximate, dialog.skipped)
            },
            dismiss,
        )
        is Modal.StampPicker -> StudioBrushPackPicker(
            dialog.catalog.choices, dialog.catalog.capacity,
            onImport = { controller.finishStampImport(dialog, it) },
            onDismiss = { controller.finishStampImport(dialog, null) },
            title = when (dialog.catalog) {
                is DesktopAbrCatalog -> Res.string.abr_picker_title
                is DesktopBundleCatalog -> Res.string.stamp_picker_title
            },
        )
        is Modal.BrushReport -> StudioMessage(
            stringResource(Res.string.abr_import_brushes),
            if (dialog.portable) stringResource(Res.string.abr_stamp_result, dialog.count, dialog.skipped)
            else stringResource(Res.string.abr_brush_result, dialog.count, dialog.approximate, dialog.skipped),
            dismiss,
        )
        Modal.SettingsFailure -> RevoConfirmDialog(
            stringResource(Res.string.workspace_error), stringResource(Res.string.settings_issue),
            stringResource(Res.string.settings_close), stringResource(Res.string.cancel),
            onConfirm = controller::discardSettingsAndClose, onDismissRequest = dismiss, isDestructive = true,
        )
        is Modal.Memory -> StudioMemoryDialog(
            jvmHeapUsage(), dialog.history.undo, dialog.history.redo,
            session.canClearHistory(dialog.history) && !controller.choosing,
            onDismiss = dismiss, onClear = { controller.clearUndoHistory(dialog) }, busy = session.state.busy,
            onReleaseCache = { done -> controller.releaseCaches(dialog, done) },
        )
        Modal.Onion -> OnionSettingsDialog(session.state, dismiss) { settings ->
            dismiss()
            val state = session.state
            if (state.animation.timeline != null) state.animation.applyOnion(settings)
            else session.showFrames(state.flipbook.display.copy(mode = FrameMode.ONION, onion = settings))
        }
        Modal.Shortcuts -> ShortcutsDialog(session.state, dismiss)
        is Modal.ReferenceAlbum -> DesktopReferencePicker(controller, dialog)
        Modal.Reference -> RevoDialogSurface(dismiss, maxWidth = 660.dp) {
            Box(Modifier.fillMaxWidth().height(420.dp)) {
                StudioOverview(session.state, session.drawTiles) {
                    controller.modal = Modal.ReferenceAlbum(session.state.reference, returnToPreview = true)
                }
            }
            RevoTextButton(dismiss, Modifier.align(Alignment.End)) { Text(stringResource(Res.string.confirm)) }
        }
        is Modal.StartupRecovery -> StartupRecoveryDialog(dialog.draft, controller::restore, dismiss)
        is Modal.Recovery -> RecoveryDialog(controller, dialog)
        is Modal.SnapshotSaved -> RevoConfirmDialog(
            stringResource(Res.string.snapshot_saved), dialog.file.absolutePath,
            stringResource(Res.string.snapshot_open), stringResource(Res.string.common_close),
            onConfirm = {
                dismiss()
                controller.settingsOverCanvas = false
                controller.open(dialog.file)
            },
            onDismissRequest = dismiss,
        )
        is Modal.DiscardRecovery -> RevoConfirmDialog(
            stringResource(Res.string.recovery_discard), recoveryDate(dialog.version),
            stringResource(Res.string.discard), stringResource(Res.string.cancel),
            onConfirm = {
                dismiss()
                session.discardRecovery(dialog.version.path.toFile()) { controller.recoveryCopies() }
            },
            onDismissRequest = { controller.modal = dialog.previous }, isDestructive = true,
        )
        Modal.Layouts -> {
            val read = stringResource(Res.string.layout_import)
            val write = stringResource(Res.string.layout_export)
            StudioLayouts(
                session.state.workspace, { session.state.workspace = it },
                { controller.layoutFile(read, null) }, { controller.layoutFile(write, it) }, dismiss,
                style = session.state.style, onStyleChange = session.state::applyStyle,
            )
        }
        is Modal.Panels -> {
            val names = PanelNames(
                stringResource(Res.string.comic_root_layer), stringResource(Res.string.comic_fill_layer),
                stringResource(Res.string.comic_content_layer), stringResource(Res.string.comic_border_layer),
                stringResource(Res.string.comic_panel_group),
            )
            StudioPanelDialog(session.state, dialog.editor.page, submit = {
                dismiss()
                session.applyPanels(dialog.editor, it, names)
            }, dismiss = dismiss)
        }
        is Modal.Properties -> {
            val created = dialog.metadata.createdTime?.let { java.text.DateFormat.getDateTimeInstance().format(it) }
            StudioPropertiesDialog(session.state.document, dialog.metadata, created, dismiss)
        }
        Modal.New -> Unit // Rendered as a page alongside home and painting.
        is Modal.SaveTemplate -> DesktopSaveTemplate(controller, dialog.dpi, dismiss)
        is Modal.Size -> ResizeDialog(session.state, dialog.canvas, archiveCodec.limits, dismiss) {
            dismiss()
            session.resize(it)
        }
        is Modal.CanvasEdit -> Unit // Rendered over the live workspace canvas.
        is Modal.Tone -> {
            val preview = dialog.preview
            StudioToneDialog(
                session.state, preview.image, preview::request,
                apply = {
                    dismiss()
                    session.adjust(preview.original, it)
                },
                dismiss = dismiss,
            )
        }
        Modal.Crop -> CropDialog(session.state.document, dismiss) { area ->
            dismiss()
            session.crop(area.x, area.y, area.width, area.height)
        }
        is Modal.SaveOra -> RevoConfirmDialog(
            stringResource(Res.string.file_error), stringResource(dialog.reason),
            stringResource(Res.string.file_save_as), stringResource(Res.string.cancel),
            onConfirm = { controller.saveAsOra(dialog) }, onDismissRequest = dismiss,
        )
        is Modal.Unsaved -> SavePrompt(
            controller.name, dismiss,
            discard = {
                dismiss()
                dialog.proceed()
            },
            save = {
                dismiss()
                controller.save(done = dialog.proceed)
            },
        )
        is Modal.Replace -> ReplaceFilePrompt(dialog.file) { confirmed ->
            dismiss()
            if (confirmed) dialog.write()
        }
        is Modal.Timelapse -> {
            val viewer = dialog.viewer
            val pending = viewer.replace
            if (pending != null) {
                ReplaceFilePrompt(pending.file, viewer::finishReplace)
            } else TimelapseDialog(
                viewer.title, viewer.stats, viewer::read,
                onExport = { controller.exportTimelapse(dialog, it) },
                onCompact = viewer::compact, onClear = viewer::clear, onDismiss = dismiss,
                busy = viewer.busy || controller.choosing,
                error = viewer.error?.let { stringResource(fileMessage(it)) },
                progress = viewer.progress, onCancel = if (viewer.progress != null) viewer::cancel else null,
            )
        }
        is Modal.Timeline -> TimelinePreviewDialog(
            session.state, dialog.source.preview, onDismiss = dismiss,
            onFrameSettled = canvasRedraw?.let { it::shortcutHandled },
            onEditCopy = if (dialog.source.canEditCopy) ({ controller.editTimelineCopy(dialog) }) else null,
            audio = remember(dialog.source) { session.timelineAudio.preview(dialog.source.preview.timeline) },
            onExportOptions = { controller.exportAnimation(dialog, it) },
        )
        is Modal.Playback -> TimelinePreviewDialog(
            session.state, dialog.source.preview, onDismiss = dismiss,
            onFrameSettled = canvasRedraw?.let { it::shortcutHandled },
            isProject = true, autoPlay = dialog.autoPlay,
            audio = remember(dialog.source) { session.timelineAudio.preview(dialog.source.preview.timeline) },
            onExportOptions = { controller.exportAnimation(dialog, it) },
        )
        is Modal.Preview -> FlipbookDialog(
            session.state, dialog.book,
            reload = { pin ->
                dismiss()
                session.showFrames(session.state.flipbook.display.copy(pin = pin)) {
                    controller.execute(Command.Animation)
                }
            },
            onExportOptions = { controller.exportAnimation(dialog, it) },
            onFrameSettled = canvasRedraw?.let { it::shortcutHandled },
            dismiss = dismiss,
        )
        is Modal.ImportLayer -> {
            val file = dialog.file
            ImportLayerDialog(
                RecentArtwork(file.path, file.name, file.parent.orEmpty()), session.state.document,
                controller::preview, dismiss,
            ) { fit ->
                dismiss()
                session.importLayer(file, fit)
            }
        }
        Modal.Recent -> {
            val files = controller.prefs.recent
            val entries = remember(files) {
                files.map { RecentArtwork(it.path, it.name, it.parent.orEmpty()) }
            }
            StudioRecentDialog(
                entries, controller::preview,
                onOpen = {
                    dismiss()
                    controller.open(File(it.key))
                },
                onRemove = { controller.prefs.recent = files - File(it.key) },
                onBrowse = {
                    dismiss()
                    controller.execute(Command.Open)
                },
                dismiss = dismiss,
            )
        }
    }
    controller.gradientMaps.replace?.let { prompt ->
        ReplaceFilePrompt(prompt.file, controller.gradientMaps::finishReplace)
    }
}

@Composable
private fun ReplaceFilePrompt(file: File, done: (Boolean) -> Unit) {
    RevoConfirmDialog(
        stringResource(Res.string.replace_file), file.path,
        stringResource(Res.string.confirm), stringResource(Res.string.cancel),
        onConfirm = { done(true) }, onDismissRequest = { done(false) }, isDestructive = true,
    )
}
