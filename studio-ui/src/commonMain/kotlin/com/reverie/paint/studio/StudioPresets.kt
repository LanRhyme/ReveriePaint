// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.model.inferBrushGroup
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTextButton

data class StudioPreset(
    val filename: String,
    val flow: Float,
    val angle: Float,
    val spacing: Float,
    val dynamics: PresetDynamics = PresetDynamics(),
) {
    val name get() = filename.substringBeforeLast('.').replace('_', ' ')
}

/** The host owns the KPP engine. Only present a new selection after it has loaded successfully. */
class StudioPresets {
    var names by mutableStateOf<List<String>>(emptyList())
    var translations by mutableStateOf<Map<String, String>>(emptyMap())
    var active by mutableStateOf<StudioPreset?>(null)
    var recent by mutableStateOf<List<String>>(emptyList())
    var favorites by mutableStateOf<Set<String>>(emptySet())
    var select: (String) -> Unit = {}
    var thumbnail: suspend (String) -> ImageBitmap? = { null }
}

@Composable
internal fun StudioPresetBrowser(state: StudioState, edit: () -> Unit) {
    val library = state.presets
    val active = state.activePreset?.filename
    val groupByFile = remember(library.names) {
        library.names.associateWith { inferBrushGroup(it.substringBeforeLast('.')) }
    }
    val groups = remember(groupByFile) {
        BrushGroupIds.PINNED + BrushGroupIds.CATEGORIES.filter { it in groupByFile.values }
    }
    val labels = groups.associateWith { brushGroupLabel(it) }
    var category by remember(groups) { mutableStateOf(BrushGroupIds.ALL) }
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
    val scroll = key(category, query) {
        val start = if (query.isBlank()) (entries.indexOf(active) - 1).coerceAtLeast(0) else 0
        rememberLazyListState(initialFirstVisibleItemIndex = start)
    }
    Row(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.width(88.dp).fillMaxHeight().background(RevoTheme.colors.panelHi.copy(alpha = .35f)),
        ) {
            items(groups, key = { it }) { group ->
                PaintingBrushCategory(
                    group, labels.getValue(group), category == group,
                    gesture = Modifier.clickable { category = group },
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
                        RevoTextButton(edit) { Text(stringResource(Res.string.preset_edit)) }
                    }
                }
            }
            if (query.isNotBlank() && entries.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f).padding(16.dp), contentAlignment = Alignment.Center) {
                    if (matches.isEmpty()) {
                        PaintingBrushSearchEmpty(
                            stringResource(Res.string.brush_search_empty_title),
                            stringResource(Res.string.brush_search_empty_desc),
                            searchAll = null,
                        )
                    } else {
                        PaintingBrushSearchEmpty(
                            stringResource(Res.string.brush_search_empty_current_group),
                            stringResource(Res.string.brush_search_in_all_count, matches.size),
                        ) { category = BrushGroupIds.ALL }
                    }
                }
            } else LazyColumn(
                Modifier.fillMaxWidth().weight(1f), state = scroll,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
            ) {
                items(entries, key = { it }) { filename ->
                    val star = filename in library.favorites
                    PaintingPresetRow(
                        name = filename.substringBeforeLast('.').replace('_', ' '),
                        translatedName = library.translations[filename],
                        subtitleText = if (category == BrushGroupIds.ALL && query.isNotBlank()) {
                            labels[groupByFile.getValue(filename)]
                        } else null,
                        isSelected = active == filename,
                        isFav = star,
                        thumbnail = {
                            produceState<ImageBitmap?>(null, filename) { value = library.thumbnail(filename) }.value
                        },
                        onClick = {
                            if (filename == active) edit() else if (!state.busy) library.select(filename)
                        },
                        onToggleFav = {
                            library.favorites = if (star) library.favorites - filename else library.favorites + filename
                        },
                    )
                }
            }
        }
    }
}
