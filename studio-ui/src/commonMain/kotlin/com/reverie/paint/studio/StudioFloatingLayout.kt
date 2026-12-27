// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSearchBar
import top.reverienook.revo.ui.RevoTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StudioFloatingLayout(
    initial: FloatingUiConfig,
    onConfirm: (FloatingUiConfig) -> Unit,
    onDismiss: () -> Unit,
    canvasBackground: Color = RevoTheme.colors.bg,
) {
    PaintingFloatingLayout(
        initial.copy(topBarActionIds = supportedTopBarActions(initial.topBarActionIds)),
        onConfirm, onDismiss, canvasBackground,
    ) { draft, editorSize ->
        val ids = remember { topBarButtons.keys.toList() }
        val title: @Composable (String) -> String = { stringResource(topBarButtons.getValue(it).action.title) }
        val chip: @Composable (String) -> Unit = { id ->
            PaintingAvailableActionChip(title(id), painterResource(topBarButtons.getValue(id).icon)) {
                if (id !in draft) draft.add(id)
            }
        }
        PaintingTopBarActionEditor(
            draft, ids, editorSize, title,
            glyph = { id, _, tint, side ->
                Icon(painterResource(topBarButtons.getValue(id).icon), null, Modifier.size(side), tint)
            },
            chip = chip,
        ) { selected, browserSize ->
            var query by remember { mutableStateOf("") }
            val matches = ids.filter { id ->
                id !in selected && (id.contains(query.trim(), true) || title(id).contains(query.trim(), true))
            }
            Column(browserSize, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                RevoSearchBar(
                    query = query, onQueryChange = { query = it },
                    placeholder = stringResource(Res.string.common_search),
                    clearDescription = stringResource(Res.string.clear),
                )
                if (matches.isEmpty()) {
                    Text(stringResource(Res.string.shortcut_search_empty), color = RevoTheme.colors.subText)
                }
                FlowRow(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    matches.forEach { chip(it) }
                }
            }
        }
    }
}
