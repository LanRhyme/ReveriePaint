// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/** The same buttons (including plugins and More) flow across the narrow dimension first. */
@Composable
internal fun ToolButtonStrip(
    modifier: Modifier,
    horizontal: Boolean,
    lanes: Int,
    content: @Composable () -> Unit,
) {
    if (lanes <= 1) {
        if (horizontal) Row(modifier, verticalAlignment = Alignment.CenterVertically) { content() }
        else Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) { content() }
        return
    }
    Layout(content, modifier) { children, bounds ->
        val span = if (horizontal) bounds.maxHeight else bounds.maxWidth
        val count = lanes.coerceAtLeast(1)
        val cross = span / count
        val step = 32.dp.roundToPx()
        val length = (children.size + count - 1) / count * step
        val cell = if (horizontal) Constraints.fixed(step, cross) else Constraints.fixed(cross, step)
        val items = children.map { it.measure(cell) }
        layout(if (horizontal) length else span, if (horizontal) span else length) {
            items.forEachIndexed { i, item ->
                val along = i / count * step
                val offset = i % count * cross
                if (horizontal) item.placeRelative(along, offset) else item.placeRelative(offset, along)
            }
        }
    }
}
