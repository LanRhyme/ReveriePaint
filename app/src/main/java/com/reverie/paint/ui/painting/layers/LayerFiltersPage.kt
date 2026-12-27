// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.layers

import androidx.annotation.StringRes
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.studio.PaintingFilterLibrary
import com.reverie.paint.ui.painting.TextInputGuard

@StringRes
internal fun filterItemNameRes(filterId: Int): Int? =
    filterNameResOf(filterId).takeUnless { it == R.string.filter_name_default }

@Composable
internal fun FiltersPage(
    vm: PaintViewModel,
    indices: List<Int>,
    onBack: () -> Unit,
    onSelectFilter: (Int, String) -> Unit,
    initialCategoryId: String? = null,
    onClosePanel: (() -> Unit)? = null,
) {
    var showPluginPicker by remember { mutableStateOf(false) }
    PaintingFilterLibrary(
        count = indices.size,
        initialCategoryId = initialCategoryId,
        onBack = onBack,
        onSelectFilter = onSelectFilter,
        onPlugins = { showPluginPicker = true },
        inputGuard = { TextInputGuard(vm) },
    )

    if (showPluginPicker) {
        com.reverie.paint.ui.painting.plugin.PluginFilterPickerDialog(
            vm = vm,
            indices = indices,
            onDismiss = { showPluginPicker = false },
            onStarted = {
                showPluginPicker = false
                onClosePanel?.invoke()
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Real Interactive 2D Curves Graph Component (Steffen Monotone Cubic Spline)
// ---------------------------------------------------------------------------

internal fun evaluateSteffenSpline(points: List<Offset>, curX: Float): Float =
    com.reverie.paint.studio.evaluateSteffenSpline(points, curX)

internal fun calculateMonotoneCubicSplineLUT(points: List<Offset>): ByteArray =
    com.reverie.paint.studio.calculateMonotoneCubicSplineLUT(points)
