// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Keep history and panel access fixed while the middle actions scroll. */
@Composable
fun PaintingTopBarContent(
    contentModifier: Modifier,
    isVertical: Boolean,
    embedded: Boolean,
    actions: List<String>,
    history: @Composable () -> Unit,
    button: @Composable (String) -> Unit,
    panels: @Composable () -> Unit,
) {
    val spacing = Arrangement.spacedBy(2.dp)
    val bar = contentModifier.padding(
        horizontal = if (isVertical) 2.dp else 4.dp,
        vertical = if (isVertical) 4.dp else 2.dp,
    )
    if (isVertical) {
        Column(bar, spacing, Alignment.CenterHorizontally) {
            history()
            if (actions.isNotEmpty()) {
                LazyColumn(Modifier.weight(1f, fill = embedded), verticalArrangement = spacing) {
                    items(actions, key = { it }) { id -> button(id) }
                }
            }
            panels()
        }
    } else {
        Row(bar, spacing, Alignment.CenterVertically) {
            history()
            if (actions.isNotEmpty()) {
                LazyRow(Modifier.weight(1f, fill = embedded), horizontalArrangement = spacing) {
                    items(actions, key = { it }) { id -> button(id) }
                }
            }
            panels()
        }
    }
}
