/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.reverie.paint.studio.home.GallerySelectionActions
import com.reverie.paint.ui.theme.AppColors
import dev.chrisbanes.haze.HazeState

@Composable
internal fun GallerySelectionBottomBar(
    colors: AppColors,
    selectedCount: Int,
    canShareOrDuplicate: Boolean,
    hazeState: HazeState? = null,
    onShare: () -> Unit,
    onDuplicate: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GallerySelectionActions(
        colors = colors.homePalette(),
        selectedCount = selectedCount,
        canShareOrDuplicate = canShareOrDuplicate,
        surface = { Modifier.homeLiquidGlassSurface(colors, CircleShape, hazeState) },
        deleteColor = colors.error,
        onShare = onShare,
        onDuplicate = onDuplicate,
        onMove = onMove,
        onDelete = onDelete,
        modifier = modifier,
    )
}
