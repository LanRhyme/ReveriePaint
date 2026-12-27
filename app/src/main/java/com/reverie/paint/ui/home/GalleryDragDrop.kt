/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import com.reverie.paint.model.Project
import com.reverie.paint.studio.home.FolderPreview
import com.reverie.paint.studio.home.GalleryDragPreview
import com.reverie.paint.ui.theme.AppColors

@Composable
internal fun FloatingDragProxy(
    project: Project,
    dragTouchRootPos: Offset,
    dragCount: Int,
    colors: AppColors,
    modifier: Modifier = Modifier,
) {
    val thumb = rememberThumbnail(project.previewPath, project.lastModified)
    GalleryDragPreview(
        project.filePath,
        FolderPreview(
            thumb?.asImageBitmap(), project.previewAspect(thumb?.width, thumb?.height),
            project.thumbnailScale, project.thumbnailFraction,
        ),
        dragTouchRootPos, dragCount, colors.homePalette(), modifier,
    )
}
