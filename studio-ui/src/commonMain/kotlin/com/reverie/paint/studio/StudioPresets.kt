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
import androidx.compose.ui.Modifier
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
    val grouped = remember(library.names) { library.names.groupBy { inferBrushGroup(it.substringBeforeLast('.')) } }
    var category by remember { mutableStateOf(BrushGroupIds.ALL) }
    val entries = when (category) {
        BrushGroupIds.ALL -> library.names
        BrushGroupIds.FAVORITE -> library.names.filter { it in library.favorites }
        BrushGroupIds.RECENT -> library.recent.filter { it in library.names }
        else -> grouped[category].orEmpty()
    }
    val scroll = key(category) {
        rememberLazyListState(initialFirstVisibleItemIndex = (entries.indexOf(active) - 1).coerceAtLeast(0))
    }
    Row(Modifier.fillMaxSize()) {
        val groups = BrushGroupIds.PINNED + BrushGroupIds.CATEGORIES.filter { it in grouped }
        LazyColumn(
            Modifier.width(88.dp).fillMaxHeight().background(RevoTheme.colors.panelHi.copy(alpha = .35f)),
        ) {
            items(groups, key = { it }) { group ->
                PaintingBrushCategory(
                    group, brushGroupLabel(group), category == group,
                    gesture = Modifier.clickable { category = group },
                )
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            PaintingBrushLibraryHeader {
                PaintingBrushCategoryHeading(brushGroupLabel(category)) {
                    RevoTextButton(edit) { Text(stringResource(Res.string.preset_edit)) }
                }
            }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f), state = scroll,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
            ) {
                items(entries, key = { it }) { filename ->
                    val star = filename in library.favorites
                    PaintingPresetRow(
                        name = filename.substringBeforeLast('.').replace('_', ' '),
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
