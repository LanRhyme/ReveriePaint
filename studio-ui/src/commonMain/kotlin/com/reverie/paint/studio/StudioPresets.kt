// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.model.BrushPanelViewMode
import com.reverie.paint.model.BrushPressure
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.brushLibraryEntries
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTopRightScrollIndicator

data class StudioPreset(
    val filename: String,
    val flow: Float,
    val angle: Float,
    val spacing: Float,
    val dynamics: PresetDynamics = PresetDynamics(),
    val streamline: Float = 0f,
    val taper: Float = 0f,
    val smoothing: BrushSmoothing? = null,
    // A null value in an older record inherits the imported Android preset's response.
    val pressure: BrushPressure? = null,
) {
    fun effectiveSmoothing(global: BrushSmoothing) = global.resolve(smoothing, streamline.toDouble())

    val name get() = filename.substringBeforeLast('.')
}

/** The host owns the KPP engine. Only present a new selection after it has loaded successfully. */
class StudioPresets {
    val raster = StudioRasterPresets()
    internal val positions = StudioBrushPositions()
    internal var detailPreset by mutableStateOf<Pair<StudioTool, String>?>(null)
    var catalog by mutableStateOf(BrushCatalog())
    var importBrushes: ((String, (BrushTransfer) -> Boolean) -> Unit)? = null
    /** Check a staged import before publishing resources, new keys or selection. No file access on this path. */
    var acceptsImportedBrushes: ((
        BrushCatalog, Map<String, StudioPresetSettings>, Map<String, StudioPresetSettings>,
    ) -> Boolean)? = null
    var exportBrushes: ((String, BrushBundleDetails, BrushTransfer) -> Unit)? = null
    var names by mutableStateOf<List<String>>(emptyList())
    var translations by mutableStateOf<Map<String, String>>(emptyMap())
    var active by mutableStateOf<StudioPreset?>(null)
    var recent by mutableStateOf<List<String>>(emptyList())
    var favorites by mutableStateOf<Set<String>>(emptySet())
    var category by mutableStateOf(BrushGroupIds.ALL)
    var mode by mutableStateOf(BrushPanelViewMode.STROKE_ICON_NAME)
    var defaults by mutableStateOf<StudioPresetSettings?>(null)
    val importedDefaults = mutableStateMapOf<String, StudioPresetSettings>()
    val edits = mutableStateMapOf<String, StudioPresetSettings>()
    val parameters = mutableStateMapOf<StudioPresetKey, StudioPresetParameters>()
    var stroke: suspend (String, StudioPresetSettings?) -> ImageBitmap? = { _, _ -> null }
    var select: (String) -> Unit = {}
    var importThumbnail: ((String, (String) -> Unit) -> Unit)? = null
    var captureThumbnail: ((() -> ImageBitmap, (String) -> Unit) -> Unit)? = null
    var customThumbnail: suspend (String) -> ImageBitmap? = { null }
    var thumbnail: suspend (String) -> ImageBitmap? = { null }
    var maskTips by mutableStateOf<List<String>>(emptyList())
    // Replacing a library or decoder also replaces its cache, even when filenames are unchanged.
    internal var maskTipPreviews by mutableStateOf(BrushAssetPreviews())
        private set
    var customMaskTips: Map<String, String>
        get() = maskTipPreviews.custom
        set(value) { maskTipPreviews = BrushAssetPreviews(value, maskTipPreviews.read) }
    // Both pickers receive a filename on success, null on failure and no callback on cancellation.
    var importMaskTip: ((String, (String?) -> Unit) -> Unit)? = null
    var maskTipThumbnail: suspend (String) -> ImageBitmap?
        get() = maskTipPreviews.read
        set(value) { maskTipPreviews = BrushAssetPreviews(maskTipPreviews.custom, value) }
    var patterns by mutableStateOf<List<String>>(emptyList())
    internal var patternPreviews by mutableStateOf(BrushAssetPreviews())
        private set
    var customPatterns: Map<String, String>
        get() = patternPreviews.custom
        set(value) { patternPreviews = BrushAssetPreviews(value, patternPreviews.read) }
    var importPattern: ((String, (String?) -> Unit) -> Unit)? = null
    var patternThumbnail: suspend (String) -> ImageBitmap?
        get() = patternPreviews.read
        set(value) { patternPreviews = BrushAssetPreviews(patternPreviews.custom, value) }

    fun releaseAssetPreviews() {
        patternPreviews.clear()
        maskTipPreviews.clear()
    }
}

@Composable
internal fun StudioPresetBrowser(
    state: StudioState, openStudio: (() -> Unit)? = null, edit: () -> Unit,
) {
    val library = state.presets
    val active = state.libraryBrushId
    val manager = remember(state, state.brushEditorTool) { StudioBrushLibrary(state) }
    val catalog = library.catalog
    val all = remember(catalog, library.names) { catalog.entries(library.names) }
    val groups = remember(catalog, all) { catalog.groups(all) }
    val labels = groups.associateWith { catalog.folders[it] ?: brushGroupLabel(it) }
    val category = state.activeCategory.takeIf { it in groups } ?: BrushGroupIds.ALL
    val tool = state.brushEditorTool
    val restored = remember(manager) { library.positions.categoryStart(tool, groups.size) }
    val categoryScroll = key(manager) { rememberLazyListState(restored?.index ?: 0, restored?.offset ?: 0) }
    library.positions.TrackCategory(tool, { categoryScroll.isScrollInProgress }) {
        BrushListPosition(categoryScroll.firstVisibleItemIndex, categoryScroll.firstVisibleItemScrollOffset)
    }
    var keepInitialPosition by remember(manager) { mutableStateOf(restored != null) }
    var searching by remember(manager) { mutableStateOf(false) }
    var query by remember(manager) { mutableStateOf("") }
    val matches = remember(catalog, all, query, labels, library.translations) {
        if (query.isBlank()) all else all.filter { filename ->
            val group = catalog.group(filename)
            matchesBrushQuery(
                catalog.displayName(filename), group, query, labels[group] ?: group, library.translations[filename],
            )
        }
    }
    val entries = remember(matches, catalog, category, library.favorites, library.recent) {
        brushLibraryEntries(matches, category, library.favorites, library.recent, id = { it }, group = catalog::group)
    }
    LaunchedEffect(manager, category, groups) {
        if (keepInitialPosition) {
            keepInitialPosition = false
            return@LaunchedEffect
        }
        val index = groups.indexOf(category)
        if (index > 0 && categoryScroll.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            categoryScroll.requestScrollToItem(index)
        }
    }
    LaunchedEffect(library.positions.locateRequest) {
        if (library.positions.locateRequest > 0) {
            searching = false
            query = ""
        }
    }
    manager.Dialogs(state, all, entries, labels)
    Column(Modifier.fillMaxSize()) {
        if (library.raster.available && !searching && !manager.batch) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { StudioStampButton(state) }
                RevoTextButton(openStudio ?: edit, Modifier.weight(1f), enabled = !state.busy) {
                    androidx.compose.material3.Text(
                        stringResource(Res.string.brush_studio_workbench), maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().weight(1f)) {
            Box(Modifier.width(88.dp).fillMaxHeight()) {
                val reorder = rememberBrushReorder(
                    groups, !searching && !manager.batch, list = categoryScroll, pinned = BrushGroupIds.PINNED.size,
                ) { id, index -> library.catalog = catalog.reorderGroup(groups, id, index) }
                LazyColumn(
                    Modifier.fillMaxSize().background(RevoTheme.colors.panelHi.copy(alpha = .35f)),
                    state = categoryScroll,
                ) {
                    items(reorder?.preview ?: groups, key = { it }) { group ->
                        val choose = { manager.setCategory(group) }
                        val menu = { if (!manager.batch && !searching) manager.menu = group }
                        PaintingBrushCategory(
                            group, labels.getValue(group), category == group,
                            gesture = reorder?.gesture(group, choose, menu)
                                ?: Modifier.combinedClickable(onClick = choose, onLongClick = menu),
                            modifier = reorder?.placement(group) ?: Modifier,
                        ) {
                            if (manager.menu == group) manager.GroupMenu(group, groups, labels.getValue(group))
                        }
                    }
                }
                RevoTopRightScrollIndicator(
                    listState = categoryScroll, topPadding = 4.dp, endPadding = 2.dp,
                    minOverflowRatio = .75f, minOverflowDp = 180.dp,
                )
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                PaintingBrushLibraryHeader {
                    if (manager.batch) {
                        PaintingBrushBatchHeader(
                            manager.selection.size, entries.isNotEmpty() && manager.selection.containsAll(entries),
                            onSelectAll = { manager.selectAll(entries) }, onExit = { manager.setCategory(category) },
                        )
                    } else if (searching) {
                        var focused by remember { mutableStateOf(false) }
                        if (focused) {
                            DisposableEffect(state) {
                                state.editingText = true
                                onDispose { state.editingText = false }
                            }
                        }
                        PaintingBrushSearch(
                            query = query,
                            onChange = { query = it },
                            onCancel = {
                                searching = false
                                query = ""
                            },
                            placeholder = stringResource(Res.string.brush_search_placeholder),
                            clearLabel = stringResource(Res.string.brush_search_clear),
                            cancelLabel = stringResource(Res.string.common_cancel),
                            fieldModifier = Modifier.onFocusChanged { focused = it.isFocused },
                        )
                    } else {
                        PaintingBrushCategoryHeading(labels.getValue(category)) {
                            PaintingBrushSearchButton(stringResource(Res.string.brush_search_hint)) { searching = true }
                            PaintingBrushViewMenu(library.mode) { library.mode = it }
                            Box {
                                PaintingBrushHeaderAction(
                                    painterResource(Res.drawable.ic_dots_vertical),
                                    stringResource(Res.string.brush_group_more_options), manager.menu == "",
                                ) { manager.menu = "" }
                                if (manager.menu == "") {
                                    manager.GroupMenu(
                                        category, groups, labels.getValue(category), active, openStudio ?: edit,
                                    )
                                }
                            }
                        }
                    }
                }
                if (state.brushEditorTool != StudioTool.Brush && !manager.batch && !searching) {
                    RevoTextButton(
                        if (state.eraserActive) state::eraserUseBuiltin else state::smudgeUseBuiltin,
                        Modifier.fillMaxWidth(), enabled = !state.busy, primary = active == null,
                    ) {
                        androidx.compose.material3.Text(
                            stringResource(state.tool.title) + " · " +
                                stringResource(Res.string.brush_studio_tip_filter_builtin),
                        )
                    }
                }
                if (entries.isEmpty()) {
                    Box(Modifier.fillMaxWidth().weight(1f).padding(16.dp), contentAlignment = Alignment.Center) {
                        if (query.isBlank()) {
                            PaintingEmptyBrushCategory(category)
                        } else if (matches.isEmpty()) {
                            PaintingBrushSearchEmpty(
                                stringResource(Res.string.brush_search_empty_title),
                                stringResource(Res.string.brush_search_empty_desc),
                                searchAll = null,
                            )
                        } else {
                            PaintingBrushSearchEmpty(
                                stringResource(Res.string.brush_search_empty_current_group),
                                stringResource(Res.string.brush_search_in_all_count, matches.size),
                            ) { state.activeCategory = BrushGroupIds.ALL }
                        }
                    }
                } else key(category, query, library.mode, library.positions.locateRequest) {
                    val start = remember {
                        if (query.isBlank()) library.positions.restore(category, library.mode, entries.size)
                        else BrushListPosition()
                    }
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        val canReorder = !manager.batch && !searching && category != BrushGroupIds.RECENT
                        val save: (String, Int) -> Unit = { id, target ->
                            library.catalog = catalog.reorder(all, entries, id, target)
                        }
                        val cell: @Composable (String, StudioBrushReorder?) -> Unit = { filename, drag ->
                            val subtitle = if (category == BrushGroupIds.ALL && query.isNotBlank()) {
                                labels[catalog.group(filename)]
                            } else null
                            BrushLibraryEntry(state, manager, filename, subtitle, drag, edit)
                        }
                        if (library.mode.isGrid) {
                            val scroll = rememberLazyGridState(start.index, start.offset)
                            library.positions.Track(category, library.mode, query, { scroll.isScrollInProgress }) {
                                BrushListPosition(scroll.firstVisibleItemIndex, scroll.firstVisibleItemScrollOffset)
                            }
                            val drag = rememberBrushReorder(entries, canReorder, grid = scroll, save = save)
                            val gap = if (library.mode == BrushPanelViewMode.TWO_COLUMN) 5.dp else 4.dp
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(library.mode.gridColumns),
                                state = scroll,
                                modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(gap),
                                verticalArrangement = Arrangement.spacedBy(gap),
                            ) {
                                items(drag?.preview ?: entries, key = { it }) { cell(it, drag) }
                            }
                            RevoTopRightScrollIndicator(
                                gridState = scroll, topPadding = 6.dp, endPadding = 4.dp,
                                minOverflowRatio = .75f, minOverflowDp = 180.dp,
                            )
                        } else {
                            val scroll = rememberLazyListState(start.index, start.offset)
                            library.positions.Track(category, library.mode, query, { scroll.isScrollInProgress }) {
                                BrushListPosition(scroll.firstVisibleItemIndex, scroll.firstVisibleItemScrollOffset)
                            }
                            val drag = rememberBrushReorder(entries, canReorder, list = scroll, save = save)
                            LazyColumn(
                                Modifier.fillMaxSize().padding(horizontal = 8.dp), state = scroll,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                items(drag?.preview ?: entries, key = { it }) { cell(it, drag) }
                            }
                            RevoTopRightScrollIndicator(
                                listState = scroll, topPadding = 6.dp, endPadding = 4.dp,
                                minOverflowRatio = .75f, minOverflowDp = 180.dp,
                            )
                        }
                    }
                }
            }
        }
        val selected = manager.selection
        val importTitle = stringResource(Res.string.brush_studio_import_brush)
        PaintingBrushLibraryBar(
            count = entries.size,
            batch = manager.batch,
            hasSelection = selected.isNotEmpty(),
            located = active != null && category == catalog.group(active),
            onNew = { manager.prompt = BrushPrompt.Name() },
            onImport = library.importBrushes?.let { open -> { open(importTitle, manager::receive) } },
            onExport = library.exportBrushes?.let {
                { manager.export(entries.filter { it in selected }, labels.getValue(category), single = false) }
            },
            onNewGroup = { manager.prompt = BrushPrompt.Folder() },
            onLocate = { if (active != null) manager.locate(active) },
            onMove = { manager.prompt = BrushPrompt.Move(selected) },
            onDelete = { manager.prompt = BrushPrompt.Delete(selected) },
            onFavorite = if (selected.isEmpty()) null else { { manager.favorites(selected) } },
            allFavorites = library.favorites.containsAll(selected),
            canDelete = !state.busy && selected.any { it in catalog.copies },
            canLocate = active != null,
            canCreate = !state.busy && catalog.copies.size < BrushCatalog.MAX_COPIES,
            canCreateFolder = catalog.folders.size < BrushCatalog.MAX_FOLDERS,
        )
    }
}

@Composable
private fun BrushLibraryEntry(
    state: StudioState, manager: StudioBrushLibrary, filename: String, subtitle: String?,
    drag: StudioBrushReorder?, edit: () -> Unit,
) {
    val library = state.presets
    val mode = library.mode
    val name = library.catalog.displayName(filename)
    val selected = state.libraryBrushId == filename
    val star = filename in library.favorites
    val edited = state.presetEdits(filename)
    val modified = edited != null || filename in library.catalog.sizeLimits || filename in library.raster.edits
    val thumbnail: @Composable () -> ImageBitmap? = { library.rememberThumbnail(filename) }
    val stroke = if (mode.showsStrokePreview) {
        val settings = edited ?: library.importedDefaults[filename]
        val raster = library.raster.edits[filename]
        produceState<ImageBitmap?>(null, filename, settings, raster) {
            value = library.stroke(filename, settings)
        }.value
    } else null
    val choose: () -> Unit = {
        when {
            manager.batch -> manager.toggle(filename)
            state.busy -> Unit
            selected -> edit()
            else -> library.select(filename)
        }
    }
    val favorite = { manager.favorites(setOf(filename)) }
    val actions: () -> Unit = {
        if (manager.batch) manager.toggle(filename)
        else if (!state.busy) manager.prompt = BrushPrompt.Actions(filename)
    }
    val checked = filename in manager.selection
    val gesture = drag?.gesture(filename, choose, actions)
    val placement = drag?.placement(filename) ?: Modifier
    when (mode) {
        BrushPanelViewMode.GRID -> PaintingPresetGridCard(
            name, thumbnail, selected, isModified = modified, onClick = choose, onLongClick = actions,
            modifier = placement, itemGestureModifier = gesture,
            isBatchMode = manager.batch, isChecked = checked,
        )
        BrushPanelViewMode.TWO_COLUMN -> PaintingPresetTwoColumnCard(
            name, thumbnail, selected, star, isModified = modified, strokePreview = stroke,
            onClick = choose, onLongClick = actions,
            modifier = placement, itemGestureModifier = gesture,
            isBatchMode = manager.batch, isChecked = checked,
        )
        else -> PaintingPresetRow(
            name, selected, star, thumbnail, choose, favorite, isModified = modified,
            modifier = placement, itemGestureModifier = gesture,
            isBatchMode = manager.batch, isChecked = checked, onLongClick = actions,
            translatedName = library.translations[filename], subtitleText = subtitle,
            showStroke = mode.showsStrokePreview, showIcon = mode.showsPresetIcon,
            preview = { size, tint -> PaintingStrokePreviewStrip(stroke, tint, size) },
        )
    }
}
