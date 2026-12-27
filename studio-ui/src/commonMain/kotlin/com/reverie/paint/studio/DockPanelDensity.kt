// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.DockRect

/** Scale editor content only. Canvas input, tab strips and drag handles stay in workspace coordinates. */
@Composable
fun DockPanelDensity(item: DockItem, body: DockRect, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    // The existing editors have minimum working widths and a fixed wheel diameter.
    val minWidth = when (item) {
        DockItem.TIMELINE -> 420f
        DockItem.BRUSH -> 320f
        DockItem.QUICK_LAYER -> 160f
        DockItem.QUICK_COLOR -> 220f
        DockItem.QUICK_OKLCH -> 260f
        DockItem.QUICK_ACTION, DockItem.QUICK_BRUSH -> 150f
        else -> 300f
    }
    val minHeight = when (item) {
        DockItem.TIMELINE -> 200f
        DockItem.COLOR -> 480f
        DockItem.QUICK_COLOR -> 300f
        DockItem.QUICK_OKLCH, DockItem.MIXING -> 355f
        DockItem.QUICK_ACTION, DockItem.QUICK_BRUSH -> 66f
        else -> 240f
    }
    val scale = minOf(body.w / minWidth, body.h / minHeight, 1f).coerceAtLeast(.5f)
    CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale)) {
        content()
    }
}
