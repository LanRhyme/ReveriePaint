// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import com.reverie.paint.desktop.files.readRecentPreview
import com.reverie.paint.studio.Command
import com.reverie.paint.studio.home.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TimeZone

/** Use only files explicitly opened or saved by the user. Never enumerate unrelated files in the last directory. */
private fun readGalleryEntry(file: File): HomeArtwork? {
    if (!file.isFile) return null
    val modified = file.lastModified()
    val preview = readRecentPreview(file, metadataOnly = true)
    return HomeArtwork(
        file.path, file.nameWithoutExtension, modified, preview?.width ?: 0, preview?.height ?: 0,
        preview?.layers ?: 0, preview?.seconds ?: 0, file.parentFile?.name.orEmpty(), preview?.strokes ?: 0,
    )
}

@Composable
internal fun DesktopSettings(controller: DesktopController, exit: () -> Unit) {
    HomeSettings(
        controller.state, exit, { controller.execute(Command.Layouts) }, { controller.execute(Command.Shortcuts) },
        modifier = Modifier.fillMaxSize().background(homePalette().bg),
        onRecovery = { controller.recoveryCopies() },
        showExit = controller.settingsOverCanvas,
        registerBack = { controller.settingsBack = it },
    )
}

@Composable
internal fun DesktopHome(controller: DesktopController) {
    val state = controller.state
    val prefs = controller.prefs
    val colors = homePalette()
    var overlay by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    val files = prefs.gallery
    val artworks by produceState<List<HomeArtwork>>(emptyList(), files, generation) {
        // Limit work in flight and publish the first screen before scanning the rest of the index.
        val found = mutableListOf<HomeArtwork>()
        for (batch in files.chunked(12)) {
            found += withContext(Dispatchers.IO) { batch.mapNotNull(::readGalleryEntry) }
            value = found.toList()
        }
        if (files.isEmpty()) value = emptyList()
    }
    // Only visible cards need decoded pixels. A refresh invalidates even same-name replacements.
    val previewIo = remember { Dispatchers.IO.limitedParallelism(2) }
    val thumbnail: @Composable (HomeArtwork) -> ImageBitmap? = { item ->
        key(item.key, item.modified, generation) {
            produceState<ImageBitmap?>(null) {
                value = withContext(previewIo) { readRecentPreview(File(item.key))?.image }
            }.value
        }
    }
    val open: (HomeArtwork) -> Unit = { controller.open(File(it.key)) }
    val create = { controller.execute(Command.New) }
    val now = remember { System.currentTimeMillis() }
    val selection = if (controller.tab == 0 && state.homeEntry == 2) 1 else controller.tab
    LaunchedEffect(selection) {
        if (selection != 1) prefs.galleryFolders.enter("")
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.bg)) {
        HomeTabs(selection) { tab ->
            when (tab) {
                0 -> HomeDashboard(
                    artworks, thumbnail, open, create,
                    onQuickCreate = { width, height -> controller.session.create(width, height) },
                    onGallery = { controller.tab = 1 }, onSettings = { controller.tab = 2 },
                    onRecovery = { controller.recoveryCopies() },
                    onLayouts = { controller.execute(Command.Layouts) },
                    localEpochMillis = now + TimeZone.getDefault().getOffset(now),
                    localOffsetMillis = TimeZone.getDefault().getOffset(now).toLong(),
                    cardOrder = prefs.cardOrder, onCardOrderChange = { prefs.cardOrder = it },
                )
                1 -> HomeGallery(
                    artworks, thumbnail, open, create, onImport = { controller.execute(Command.Open) },
                    onRefresh = { generation++ }, onForget = prefs::forgetProjects,
                    preferences = prefs.galleryOptions, folders = prefs.galleryFolders,
                    onRecovery = { controller.recoveryCopies() },
                    onOverlayChange = { overlay = it }, registerBack = { controller.galleryBack = it },
                )
                else -> DesktopSettings(controller) { controller.tab = controller.startTab }
            }
        }
        if (selection != 1 || !overlay) {
            HomeNavigation(
                colors, selection, { controller.tab = it }, create, Modifier.align(Alignment.BottomCenter),
                showHomeTab = state.homeEntry != 2, compact = maxWidth < 440.dp,
            )
        }
    }
}

@Composable
internal fun CreateProjectPage(controller: DesktopController) {
    val prefs = controller.prefs
    val device = controller.owner?.graphicsConfiguration?.device?.displayMode
    com.reverie.paint.studio.create.CanvasCreationPage(
        controller.state, device?.width ?: 1920, device?.height ?: 1080, prefs.canvasPresets,
        savePresets = { prefs.canvasPresets = it }, maxPresets = MAX_CANVAS_PRESETS,
        maxLayers = ::maxCanvasLayers,
        back = { controller.modal = null },
        importImage = { controller.modal = null; controller.execute(Command.Open) },
        create = { area, transparent, dpi ->
            controller.modal = null
            controller.session.create(area.width, area.height, transparent, dpi)
        },
    )
}

internal fun maxCanvasLayers(width: Int, height: Int): Int {
    val pixels = width.toLong() * height
    if (width !in 1..8192 || height !in 1..8192 || pixels > 16_777_216) return 0
    return minOf(128, (67_108_864 / pixels).toInt())
}
