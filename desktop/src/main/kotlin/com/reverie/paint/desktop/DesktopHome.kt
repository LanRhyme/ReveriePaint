// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import top.reverienook.revo.ui.RevoGlassHost
import top.reverienook.revo.ui.RevoSnackbarHost
import top.reverienook.revo.ui.RevoSnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.dp
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.readRecentPreview
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.Command
import com.reverie.paint.studio.FrameMode
import com.reverie.paint.studio.create.CanvasCreationOptions
import com.reverie.paint.model.CreationStatsSummary
import com.reverie.paint.studio.home.*
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.project_default_copy_name
import com.reverie.paint.studio.resources.create_from_image
import com.reverie.paint.studio.resources.gallery_drop_hint
import com.reverie.paint.studio.resources.stats_storage_unavailable
import com.reverie.paint.studio.resources.home_palette_color_applied
import com.reverie.paint.studio.resources.home_palette_saved_toast
import com.reverie.paint.studio.resources.palettes_full
import com.reverie.paint.studio.resources.theme_home_shader_auto_disabled_toast
import com.reverie.paint.model.UiAnimationSpeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme
import java.io.File
import java.util.TimeZone

/** Use only files opened, saved or imported by the user. Never enumerate the last directory. */
private fun readGalleryEntry(file: File): HomeArtwork? {
    if (!file.isFile) return null
    val modified = file.lastModified()
    val preview = readRecentPreview(file, metadataOnly = true)
    return HomeArtwork(
        file.path, file.nameWithoutExtension, modified, preview?.width ?: 0, preview?.height ?: 0,
        preview?.layers ?: 0, preview?.seconds ?: 0, file.parentFile?.name.orEmpty(), preview?.strokes ?: 0,
        file.length(), preview?.created ?: 0L, preview?.dpi,
    )
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun DesktopSettings(
    controller: DesktopController,
    artworks: List<HomeArtwork>? = null,
    initialPage: SettingsSubPage = SettingsSubPage.MAIN,
    exit: () -> Unit,
) {
    // Register before any dialogs so their own back handlers take priority over leaving the page.
    BackHandler(enabled = controller.settingsActive) { controller.settingsBack?.invoke() }
    var showDiagnostics by remember { mutableStateOf(false) }
    val environment = desktopEnvironment(controller.state) { showDiagnostics = true }
    if (showDiagnostics) DesktopDiagnostics(controller, environment) { showDiagnostics = false }
    val backdrop = if (controller.settingsOverCanvas) Modifier.background(homePalette().bg) else Modifier
    Box(Modifier.fillMaxSize().then(backdrop)) {
        if (controller.settingsOverCanvas) {
            DesktopBackdrop(controller)
            DesktopWallpaperLayer(controller)
        }
        HomeSettings(
            controller.state, exit, { controller.execute(Command.Layouts) }, { controller.execute(Command.Shortcuts) },
            wallpaper = controller.wallpaperActions(),
            onRecovery = { controller.recoveryCopies() },
            onSnapshotLimit = controller::updateSnapshotLimit,
            showExit = controller.settingsOverCanvas,
            registerBack = { controller.settingsBack = it },
            initialPage = initialPage,
            statistics = { DesktopStatistics(controller.prefs, artworks) },
            backups = remember(controller) { controller.backupActions() },
            plugins = remember(controller) { controller.resourcePackActions() },
            environment = environment,
            referenceCache = { DesktopReferenceCache(controller.session) },
            version = "v$desktopHostVersion",
            about = remember(controller.state.appLanguage) { desktopAboutData() },
        )
    }
}

@Composable
private fun DesktopStatistics(prefs: DesktopPreferences, artworks: List<HomeArtwork>?) {
    val store = prefs.creationStats
    val scope = rememberCoroutineScope()
    var generation by remember { mutableIntStateOf(0) }
    var resetFailed by remember { mutableStateOf(false) }
    val snapshot by produceState(DesktopCreationStats.Snapshot(), artworks, generation) {
        // The settings overlay on a painting has no Home gallery to supply the canvas dimensions.
        val files = prefs.gallery
        val gallery = artworks ?: withContext(Dispatchers.IO) { files.mapNotNull(::readGalleryEntry) }
        value = store.snapshot(gallery)
    }
    if (!snapshot.saved || resetFailed) {
        Text(stringResource(Res.string.stats_storage_unavailable), color = RevoTheme.colors.error)
    }
    CreationStatisticsContent(
        snapshot.summary,
        onReset = {
            scope.launch {
                resetFailed = !store.reset()
                generation++
            }
        },
    )
}

// Newer works can sort ahead of a folder during the initial scan. Follow its old key only if
// the user has already scrolled. Never interrupt a drag or fling when another batch arrives.
internal fun LazyGridState.beforeGalleryBatch() {
    if (!isScrollInProgress && !canScrollBackward) requestScrollToItem(0)
}

internal data class GalleryScan(val artworks: List<HomeArtwork>, val complete: Boolean) {
    /** Reconcile the saved work with the bounded index. HomeGallery still owns filtering, sorting and folders. */
    fun afterSave(files: List<File>, saved: HomeArtwork): GalleryScan {
        val known = artworks.associateByTo(mutableMapOf<String, HomeArtwork>()) { it.key }
        known[saved.key] = saved
        return copy(artworks = files.mapNotNull { known[it.path] })
    }
}

@Composable
internal fun DesktopHome(controller: DesktopController, returning: Boolean, covered: Boolean, grid: LazyGridState) {
    val state = controller.state
    val prefs = controller.prefs
    val colors = homePalette()
    var overlay by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    val activeGrid by rememberUpdatedState(grid)
    var generation by remember { mutableIntStateOf(0) }
    val files = prefs.gallery
    val scan = controller.galleryScan
    val thumbnails = controller.galleryThumbnails
    LaunchedEffect(files, generation, covered) {
        thumbnails.retain(files)
        if (covered) return@LaunchedEffect
        // Limit work in flight and publish the first screen before scanning the rest of the index.
        val found = mutableListOf<HomeArtwork>()
        val batches = files.chunked(12)
        for ((index, batch) in batches.withIndex()) {
            found += withContext(Dispatchers.IO) { batch.mapNotNull(::readGalleryEntry) }
            activeGrid.beforeGalleryBatch()
            controller.galleryScan = GalleryScan(found.toList(), index == batches.lastIndex)
        }
        if (files.isEmpty()) controller.galleryScan = GalleryScan(emptyList(), true)
    }
    val artworks = scan.artworks
    val thumbnail: @Composable (HomeArtwork) -> ImageBitmap? = { thumbnails.thumbnail(it) }
    val feedback = remember { RevoSnackbarHostState() }
    val copySuffix = stringResource(Res.string.project_default_copy_name, "")
    val scope = rememberCoroutineScope()
    val profile = state.authorProfiles.active.profile
    val open: (HomeArtwork, Rect?) -> Unit = { item, rect -> controller.open(File(item.key), rect) }
    val create = { controller.execute(Command.New) }
    val now by produceState(System.currentTimeMillis(), covered) {
        if (covered) return@produceState
        value = System.currentTimeMillis()
        while (true) {
            kotlinx.coroutines.delay(60_000L - value.mod(60_000L))
            value = System.currentTimeMillis()
        }
    }
    val localOffset = TimeZone.getDefault().getOffset(now).toLong()
    val localNow = now + localOffset
    val selection = controller.homeTab
    val active = !covered && !returning && when (selection) {
        0 -> controller.dashboardBack == null
        1 -> !overlay
        else -> true
    }
    val importGallery = galleryImporter(controller, active) { text ->
        scope.launch {
            feedback.dismiss()
            feedback.showSnackbar(text)
        }
    }
    var initialPage by remember { mutableStateOf(SettingsSubPage.MAIN) }
    val activity by produceState(CreationStatsSummary(), selection, localNow.floorDiv(86_400_000L)) {
        if (selection == 0) value = prefs.creationStats.snapshot().summary
    }
    LaunchedEffect(selection) {
        if (selection != 0) feedback.dismiss()
        if (selection != 2) initialPage = SettingsSubPage.MAIN
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.bg)) {
        val appearance = state.appearance
        val dashboard = remember(artworks) { dashboardArtworks(artworks) }
        val hero = dashboard.hero(appearance.homeHeroKey)
        // A selected cover may still be in a later batch. Repair stale paths only after the last one.
        LaunchedEffect(scan.complete, hero?.key, appearance.homeHeroKey) {
            if (scan.complete) appearance.homeHeroKey = hero?.key
        }
        val notice = stringResource(Res.string.theme_home_shader_auto_disabled_toast)
        if (!covered) DesktopBackdrop(controller, selection == 2, hero) {
            appearance.homeShaderEnabled = false
            scope.launch { feedback.showSnackbar(notice) }
        }
        val tabs: @Composable (Int) -> Unit = { tab ->
            when (tab) {
                0 -> HomeDashboard(
                    artworks, thumbnail, open, create,
                    dashboard = dashboard, registerBack = { controller.dashboardBack = it },
                    selectedHero = hero?.key, onSelectHero = { appearance.homeHeroKey = it },
                    onQuickCreate = { width, height -> controller.session.create(width, height) },
                    onGallery = { controller.tab = 1 }, onSettings = { controller.tab = 2 },
                    statistics = activity,
                    onStatistics = {
                        initialPage = SettingsSubPage.STATISTICS
                        controller.tab = 2
                    },
                    onRecovery = { controller.recoveryCopies() },
                    onOpenTemplates = controller::openTemplates,
                    news = { palette, editing -> DesktopStudioNews(prefs.news, palette, appearance.speed, editing) },
                    dailyQuotes = prefs.dailyQuotes,
                    onQuoteCopied = { scope.launch { feedback.showSnackbar(it) } },
                    localEpochMillis = localNow,
                    localOffsetMillis = localOffset,
                    layout = prefs.homeLayout, onLayoutChange = { prefs.homeLayout = it },
                    artist = profile.nickname.ifBlank { profile.name },
                    onAuthor = {
                        initialPage = SettingsSubPage.AUTHOR
                        controller.tab = 2
                    },
                    inspiration = DashboardColors(
                        mode = prefs.homePaletteMode,
                        onMode = { prefs.homePaletteMode = it },
                        load = { withContext(thumbnails.previewIo) { artworkPalette(it) } },
                        save = { name, swatches ->
                            if (state.palettes.create(name, swatches, select = false)) {
                                scope.launch {
                                    feedback.dismiss()
                                    feedback.showSnackbar(getString(Res.string.home_palette_saved_toast, name))
                                }
                            } else {
                                controller.session.error = SessionError(Res.string.palettes_full)
                            }
                        },
                        select = { hex, color ->
                            state.selectColor(color)
                            controller.copyPaletteCodes(hex)
                            scope.launch {
                                feedback.dismiss()
                                feedback.showSnackbar(getString(Res.string.home_palette_color_applied, hex))
                            }
                        },
                    ),
                    onQuickAnimation = { width, height ->
                        controller.createCanvas(
                            width, height, CanvasCreationOptions(animation = true), 300, CanvasEntrance.QuickCreate,
                        )
                    },
                )
                else -> DesktopSettings(controller, artworks, initialPage) { controller.tab = controller.backRootTab }
            }
        }
        val headerGlass = rememberGalleryHeaderGlass()
        val gallery: @Composable (Modifier, Modifier) -> Unit = { gridMotion, headerMotion ->
            HomeGallery(
                artworks, thumbnail, open, create, onImport = importGallery,
                gridMotion = gridMotion, headerMotion = headerMotion, headerGlass = headerGlass,
                onOpenAt = { item, rect, focus -> controller.open(File(item.key), rect, focus) },
                menuWaveEnabled = state.canvasWaveEnabled(),
                isGalleryActive = { controller.homeTab == 1 && !controller.painting && !covered && !returning },
                skipEntrance = returning,
                onRefresh = {
                    // Reload same-name replacements even when their size and timestamp are unchanged.
                    thumbnails.clear()
                    generation++
                },
                onForget = { paths ->
                    paths.forEach { thumbnails.invalidate(File(it)) }
                    prefs.forgetProjects(paths)
                },
                preferences = prefs.galleryOptions, folders = prefs.galleryFolders, grid = grid,
                hasCustomBg = prefs.wallpaper.image != null, onSelectionModeChange = { selecting = it },
                files = remember(controller, copySuffix) {
                    controller.galleryFileActions(copySuffix) { message ->
                        scope.launch {
                            feedback.dismiss()
                            feedback.showSnackbar(getString(message))
                        }
                    }
                },
                onMessage = { text ->
                    scope.launch {
                        feedback.dismiss()
                        feedback.showSnackbar(text)
                    }
                },
                onRecovery = { controller.recoveryCopies() },
                onOverlayChange = { overlay = it }, registerBack = { controller.galleryBack = it },
            )
        }
        val compact = maxWidth < 440.dp
        RevoGlassHost(Modifier.fillMaxSize(), background = {
            if (prefs.wallpaper.image != null) {
                Box(Modifier.matchParentSize().then(headerGlass.wallpaperSource)) {
                    DesktopWallpaperLayer(controller)
                }
            }
            HomeTabs(selection, gallery, tabs)
        }) {
            RevoSnackbarHost(feedback, Modifier.align(Alignment.BottomCenter).padding(bottom = 86.dp))
            GalleryBarVisibility(selection != 1 || !selecting, Modifier.align(Alignment.BottomCenter)) {
                HomeNavigation(
                    colors, selection, { controller.tab = it }, create,
                    showHomeTab = state.homeEntry != 2, compact = compact,
                    motion = when (appearance.speed) {
                        UiAnimationSpeed.NORMAL -> DockMotion.NORMAL
                        UiAnimationSpeed.FAST -> DockMotion.FAST
                        UiAnimationSpeed.OFF -> DockMotion.OFF
                    },
                )
            }
        }
        ExternalDropOverlay(
            visible = active && controller.canImportGallery && controller.fileDrops.hoveringHome,
            hint = stringResource(Res.string.gallery_drop_hint),
        )
    }
}

private fun artworkPalette(art: HomeArtwork): List<String>? {
    val image = readRecentPreview(File(art.key))?.image ?: return null
    val pixels = image.toPixelMap()
    return extractArtworkPalette(image.width, image.height) { x, y -> pixels[x, y].toArgb() }
}

private fun DesktopController.createCanvas(
    width: Int, height: Int, options: CanvasCreationOptions, dpi: Int, entrance: CanvasEntrance,
) {
    session.create(width, height, options.transparent, dpi, options.pigmentMixing, entrance) {
        finishCreating(options)
    }
}

private fun DesktopController.finishCreating(options: CanvasCreationOptions) {
    modal = null
    if (!options.animation) return
    // Only an opaque new document has a separate paper layer. Never pin the first drawing.
    val pin = !options.transparent && state.document.layers.size > 1
    session.showFrames(state.flipbook.display.copy(mode = FrameMode.CURRENT, pin = pin, solo = null)) {
        state.showPanel(DockItem.TIMELINE)
    }
}

@Composable
internal fun CreateProjectPage(controller: DesktopController) {
    val prefs = controller.prefs
    val imageTitle = stringResource(Res.string.create_from_image)
    val device = controller.owner?.graphicsConfiguration?.device?.displayMode
    com.reverie.paint.studio.create.CanvasCreationPage(
        controller.state, device?.width ?: 1920, device?.height ?: 1080, prefs.canvasPresets,
        savePresets = { prefs.canvasPresets = it }, maxPresets = MAX_CANVAS_PRESETS,
        maxLayers = ::maxCanvasLayers,
        back = { if (!controller.state.busy) controller.modal = null },
        registerBack = { controller.creationBack = it },
        importImage = { pigmentMixing ->
            controller.chooseFile({
                assetChooser(
                    controller.owner, prefs.directory, imageTitle, DocumentFiles.imageExtensions, false,
                )
            }) { image ->
                controller.session.open(image, asTemplate = true, imagePigmentMixing = pigmentMixing) {
                    controller.modal = null
                }
            }
        },
        targetFolder = prefs.galleryFolders.current.substringAfterLast('/'),
        onDetach = { prefs.galleryFolders.enter("") },
        ignoreLargeWarning = prefs.ignoreLargeCanvasWarning,
        onIgnoreWarning = { prefs.ignoreLargeCanvasWarning = true },
        templates = { modifier, wide -> DesktopTemplates(controller, modifier, wide) },
        openTemplates = controller.startInTemplates,
        create = { area, options, dpi ->
            controller.createCanvas(area.width, area.height, options, dpi, CanvasEntrance.CreationPage)
        },
    )
}

internal fun maxCanvasLayers(width: Int, height: Int): Int {
    val pixels = width.toLong() * height
    if (width !in 1..8192 || height !in 1..8192 || pixels > 16_777_216) return 0
    return minOf(128, (67_108_864 / pixels).toInt())
}
