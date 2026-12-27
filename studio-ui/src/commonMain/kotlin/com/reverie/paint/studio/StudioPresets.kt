// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.model.BrushPanelViewMode
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.inferBrushGroup
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoTheme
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
) {
    fun effectiveSmoothing(global: BrushSmoothing) = global.resolve(smoothing, streamline.toDouble())

    val name get() = filename.substringBeforeLast('.').replace('_', ' ')
}

/** The host owns the KPP engine. Only present a new selection after it has loaded successfully. */
class StudioPresets {
    var names by mutableStateOf<List<String>>(emptyList())
    var translations by mutableStateOf<Map<String, String>>(emptyMap())
    var active by mutableStateOf<StudioPreset?>(null)
    var recent by mutableStateOf<List<String>>(emptyList())
    var favorites by mutableStateOf<Set<String>>(emptySet())
    var category by mutableStateOf(BrushGroupIds.ALL)
    var mode by mutableStateOf(BrushPanelViewMode.STROKE_ICON_NAME)
    var defaults by mutableStateOf<StudioPresetSettings?>(null)
    val edits = mutableStateMapOf<String, StudioPresetSettings>()
    var stroke: suspend (String, StudioPresetSettings?) -> ImageBitmap? = { _, _ -> null }
    var select: (String) -> Unit = {}
    var thumbnail: suspend (String) -> ImageBitmap? = { null }
    var maskTips by mutableStateOf<List<String>>(emptyList())
    var customMaskTips by mutableStateOf<Map<String, String>>(emptyMap())
    var importMaskTip: ((String, (String) -> Unit) -> Unit)? = null
    var maskTipThumbnail: suspend (String) -> ImageBitmap? = { null }
    var patterns by mutableStateOf<List<String>>(emptyList())
    var customPatterns by mutableStateOf<Map<String, String>>(emptyMap())
    var importPattern: ((String, (String) -> Unit) -> Unit)? = null
    var patternThumbnail: suspend (String) -> ImageBitmap? = { null }
}

@Composable
internal fun StudioPresetBrowser(
    state: StudioState, openStudio: (() -> Unit)? = null, edit: () -> Unit,
) {
    val library = state.presets
    val active = state.activePreset?.filename
    val groupByFile = remember(library.names) {
        library.names.associateWith { inferBrushGroup(it.substringBeforeLast('.')) }
    }
    val groups = remember(groupByFile) {
        BrushGroupIds.PINNED + BrushGroupIds.CATEGORIES.filter { it in groupByFile.values }
    }
    val labels = groups.associateWith { brushGroupLabel(it) }
    val category = library.category.takeIf { it in groups } ?: BrushGroupIds.ALL
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val matches = remember(library.names, query, labels, library.translations) {
        if (query.isBlank()) library.names else library.names.filter { filename ->
            val group = groupByFile.getValue(filename)
            matchesBrushQuery(
                filename.substringBeforeLast('.').replace('_', ' '), group, query,
                labels[group] ?: group, library.translations[filename],
            )
        }
    }
    val entries = when (category) {
        BrushGroupIds.ALL -> matches
        BrushGroupIds.FAVORITE -> matches.filter { it in library.favorites }
        BrushGroupIds.RECENT -> library.recent.filter { it in matches }
        else -> matches.filter { groupByFile[it] == category }
    }
    Row(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.width(88.dp).fillMaxHeight().background(RevoTheme.colors.panelHi.copy(alpha = .35f)),
        ) {
            items(groups, key = { it }) { group ->
                PaintingBrushCategory(
                    group, labels.getValue(group), category == group,
                    gesture = Modifier.clickable { library.category = group },
                )
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            PaintingBrushLibraryHeader {
                if (searching) {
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
                        BrushLibraryMenu(library, active, openStudio ?: edit)
                    }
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
                        ) { library.category = BrushGroupIds.ALL }
                    }
                }
            } else key(category, query, library.mode) {
                val start = if (query.isBlank()) (entries.indexOf(active) - 1).coerceAtLeast(0) else 0
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    val cell: @Composable (String) -> Unit = { filename ->
                        val subtitle = if (category == BrushGroupIds.ALL && query.isNotBlank()) {
                            labels[groupByFile.getValue(filename)]
                        } else null
                        BrushLibraryEntry(state, filename, subtitle, edit)
                    }
                    if (library.mode.isGrid) {
                        val scroll = rememberLazyGridState(initialFirstVisibleItemIndex = start)
                        val gap = if (library.mode == BrushPanelViewMode.TWO_COLUMN) 5.dp else 4.dp
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(library.mode.gridColumns),
                            state = scroll,
                            modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                            verticalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            items(entries, key = { it }) { cell(it) }
                        }
                        RevoTopRightScrollIndicator(
                            gridState = scroll, topPadding = 6.dp, endPadding = 4.dp,
                            minOverflowRatio = .75f, minOverflowDp = 180.dp,
                        )
                    } else {
                        val scroll = rememberLazyListState(initialFirstVisibleItemIndex = start)
                        LazyColumn(
                            Modifier.fillMaxSize().padding(horizontal = 8.dp), state = scroll,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            items(entries, key = { it }) { cell(it) }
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
}

private fun StudioPresets.toggleFavorite(name: String) {
    favorites = if (name in favorites) favorites - name else favorites + name
}

@Composable
private fun BrushLibraryMenu(library: StudioPresets, active: String?, edit: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        PaintingBrushHeaderAction(
            painterResource(Res.drawable.ic_dots_vertical), stringResource(Res.string.brush_studio_more_ops), open,
        ) { open = true }
        RevoDropdownMenu(open, { open = false }) {
            RevoDropdownMenuItem(stringResource(Res.string.preset_edit), onClick = {
                open = false
                edit()
            })
            if (active != null) {
                val star = active in library.favorites
                RevoDropdownMenuItem(
                    stringResource(if (star) Res.string.brush_fav_remove else Res.string.brush_fav_add),
                    onClick = { open = false; library.toggleFavorite(active) },
                )
            }
        }
    }
}

@Composable
private fun BrushLibraryEntry(state: StudioState, filename: String, subtitle: String?, edit: () -> Unit) {
    val library = state.presets
    val mode = library.mode
    val name = filename.substringBeforeLast('.').replace('_', ' ')
    val selected = state.activePreset?.filename == filename
    val star = filename in library.favorites
    val edited = state.presetEdits(filename)
    val thumbnail: @Composable () -> ImageBitmap? = {
        produceState<ImageBitmap?>(null, filename) { value = library.thumbnail(filename) }.value
    }
    val stroke = if (mode.showsStrokePreview) {
        produceState<ImageBitmap?>(null, filename, edited) { value = library.stroke(filename, edited) }.value
    } else null
    val choose: () -> Unit = {
        if (!state.busy) {
            if (selected) edit() else library.select(filename)
        }
    }
    val favorite = { library.toggleFavorite(filename) }
    when (mode) {
        BrushPanelViewMode.GRID -> PaintingPresetGridCard(
            name, thumbnail, selected, isModified = edited != null, onClick = choose, onLongClick = favorite,
        )
        BrushPanelViewMode.TWO_COLUMN -> PaintingPresetTwoColumnCard(
            name, thumbnail, selected, star, isModified = edited != null, strokePreview = stroke,
            onClick = choose, onLongClick = favorite,
        )
        else -> PaintingPresetRow(
            name, selected, star, thumbnail, choose, favorite, isModified = edited != null,
            translatedName = library.translations[filename], subtitleText = subtitle,
            showStroke = mode.showsStrokePreview, showIcon = mode.showsPresetIcon,
            preview = { size, tint -> PaintingStrokePreviewStrip(stroke, tint, size) },
        )
    }
}
