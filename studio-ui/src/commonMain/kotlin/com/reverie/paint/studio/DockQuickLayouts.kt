// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Optional editing controls stay above the scrollable action or preset grid. */
@Composable
fun DockQuickGrid(
    count: Int,
    cell: Dp,
    header: (@Composable () -> Unit)? = null,
    content: @Composable (Int) -> Unit,
) {
    val panel = Modifier.fillMaxSize()
    Column(if (header == null) panel else panel.padding(6.dp)) {
        header?.invoke()
        LazyVerticalGrid(
            GridCells.Adaptive(cell), Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = if (header == null) PaddingValues(6.dp) else PaddingValues(vertical = 4.dp),
        ) {
            items(count) { index ->
                Box(contentAlignment = Alignment.Center) { content(index) }
            }
        }
    }
}

/** Only presets scroll. The library and optional management button stay at either end. */
@Composable
fun DockBrushStrip(
    vertical: Boolean,
    count: Int,
    library: @Composable () -> Unit,
    manage: (@Composable () -> Unit)? = null,
    content: @Composable (Int) -> Unit,
) {
    val spacing = Arrangement.spacedBy(3.dp)
    if (vertical) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            library()
            LazyColumn(
                Modifier.weight(1f), verticalArrangement = spacing, horizontalAlignment = Alignment.CenterHorizontally,
            ) { items(count) { content(it) } }
            manage?.invoke()
        }
    } else {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            library()
            LazyRow(
                Modifier.weight(1f), horizontalArrangement = spacing, verticalAlignment = Alignment.CenterVertically,
            ) { items(count) { content(it) } }
            manage?.invoke()
        }
    }
}
