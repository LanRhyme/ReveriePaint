/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.Project
import com.reverie.paint.model.ProjectRenameError
import com.reverie.paint.studio.home.FolderPreview
import com.reverie.paint.studio.home.GalleryCoverDialog
import com.reverie.paint.studio.home.GalleryDetailsDialog
import com.reverie.paint.studio.home.HomeArtwork
import com.reverie.paint.studio.home.GalleryCreateDialog
import com.reverie.paint.studio.home.GalleryFolderError
import com.reverie.paint.studio.home.GalleryMoveDialog
import com.reverie.paint.studio.home.GalleryRenameDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.reverie.paint.model.TimelapseStorage
import com.reverie.paint.ui.painting.PaintingMenuIcon
import com.reverie.paint.ui.theme.AppColors
import java.io.File
import androidx.compose.ui.res.pluralStringResource
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoHoldToConfirmButton
import top.reverienook.revo.ui.RevoTextButton

@Composable
internal fun NewFolderDialog(
    colors: AppColors,
    folderName: String,
    onFolderNameChange: (String) -> Unit,
    onCreate: (String) -> ProjectRenameError?,
    onDismiss: () -> Unit,
) {
    GalleryCreateDialog(
        colors.homePalette(), folderName, onFolderNameChange,
        onCreate = {
            when (onCreate(it)) {
                null -> null
                ProjectRenameError.ALREADY_EXISTS -> GalleryFolderError.Exists
                ProjectRenameError.INVALID_CHARS -> GalleryFolderError.Invalid
                else -> GalleryFolderError.Failed
            }
        },
        onDismiss = onDismiss,
        properties = DialogProperties(decorFitsSystemWindows = false),
    )
}

@Composable
internal fun RenameProjectDialog(
    colors: AppColors,
    project: Project,
    name: String,
    onNameChange: (String) -> Unit,
    onRename: (String) -> Unit,
    onDismiss: () -> Unit,
    errorText: String? = null,
    confirmEnabled: Boolean = name.isNotBlank() && errorText == null,
) {
    GalleryRenameDialog(
        colors.homePalette(), project.isFolder, name, onNameChange, onRename, onDismiss, errorText, confirmEnabled,
        properties = DialogProperties(decorFitsSystemWindows = false),
    )
}

@Composable
internal fun MoveProjectDialog(
    colors: AppColors,
    vm: PaintViewModel,
    currentFolder: Project?,
    targetMoveProjects: List<Project>,
    onMoved: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val rootDir = vm.projectDir()
    val choices by produceState<List<Pair<String, Int>>?>(null, currentFolder?.filePath, targetMoveProjects) {
        value = withContext(Dispatchers.IO) {
            ProjectAlbums(rootDir).choices(currentFolder?.filePath, targetMoveProjects)
        }
    }
    val rootMessage = stringResource(R.string.home_toast_moved_to_root)
    val folderMessage = stringResource(R.string.home_toast_moved_to_folder)
    val failure = stringResource(R.string.gallery_move_failed)
    fun moveTo(dir: File, message: String) {
        val moved = vm.moveProjectsToFolder(targetMoveProjects, dir)
        Toast.makeText(context, if (moved) message else failure, Toast.LENGTH_SHORT).show()
        onMoved()
    }
    GalleryMoveDialog(
        colors.homePalette(), choices, currentFolder != null,
        onMove = { folderName ->
            if (folderName.isEmpty()) moveTo(rootDir, rootMessage)
            else moveTo(rootDir.resolve(folderName), folderMessage.format(folderName))
        },
        onDismiss = onDismiss,
    )
}

@Composable
internal fun DeleteProjectDialog(
    colors: AppColors,
    target: Project,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isFolder = target.isFolder
    RevoConfirmDialog(
        title = stringResource(
            if (isFolder) R.string.home_dialog_delete_folder_title else R.string.home_dialog_delete_project_title,
        ),
        message = if (isFolder) {
            stringResource(R.string.home_dialog_delete_folder_confirm, target.name)
        } else {
            stringResource(R.string.home_dialog_delete_project_confirm, target.name)
        },
        confirmText = stringResource(R.string.home_dialog_confirm_delete),
        cancelText = stringResource(R.string.common_cancel),
        isDestructive = true,
        onConfirm = {
            onDismiss()
            onDelete()
        },
        onDismissRequest = onDismiss,
        modifier = Modifier.width(328.dp),
        icon = { PaintingMenuIcon(R.drawable.ic_alert_triangle) },
    )
}

@Composable
internal fun BatchDeleteConfirmDialog(
    colors: AppColors,
    count: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    RevoConfirmDialog(
        title = stringResource(R.string.home_dialog_batch_delete_title),
        message = pluralStringResource(R.plurals.home_dialog_batch_delete_confirm, count, count),
        confirmText = stringResource(R.string.home_dialog_confirm_delete),
        cancelText = stringResource(R.string.common_cancel),
        isDestructive = true,
        onConfirm = {
            onDismiss()
            onConfirm()
        },
        onDismissRequest = onDismiss,
        modifier = Modifier.width(328.dp),
        icon = { PaintingMenuIcon(R.drawable.ic_alert_triangle) },
    )
}

/**
 * 删除的二级确认: 必须长按按钮直到填满才真正删除, 与绘画页"长按放弃"是同一套交互。
 */
@Composable
internal fun DeleteHoldConfirmDialog(
    colors: AppColors,
    title: String,
    message: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    RevoDialogSurface(
        onDismissRequest = onDismiss,
        modifier = Modifier.width(328.dp),
        maxWidth = 360.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(colors.error.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_trash),
                    contentDescription = null,
                    tint = colors.error,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = title,
                color = colors.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        Spacer(Modifier.height(14.dp))

        Text(
            text = message,
            color = colors.subText,
            fontSize = 13.5.sp,
            lineHeight = 19.sp,
        )

        Spacer(Modifier.height(22.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoHoldToConfirmButton(
                text = stringResource(R.string.home_dialog_hold_to_delete),
                onConfirm = onConfirm,
            )
            Spacer(Modifier.width(8.dp))
            RevoTextButton(onClick = onDismiss, contentColor = colors.accent) {
                Text(stringResource(R.string.common_cancel), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
internal fun ChooseFolderCoverDialog(
    colors: AppColors,
    folder: Project,
    onSelectCover: (Project) -> Unit,
    onResetCover: () -> Unit,
    onDismiss: () -> Unit,
) {
    GalleryCoverDialog(
        colors.homePalette(), folder.name, folder.items,
        key = { it.filePath },
        label = { File(it.filePath).relativeTo(File(folder.filePath)).invariantSeparatorsPath.substringBeforeLast('.') },
        selected = { it.isFolderCover },
        preview = {
            FolderPreview(
                rememberThumbnail(it.previewPath, it.lastModified)?.asImageBitmap(),
                thumbnailScale = it.thumbnailScale, thumbnailFraction = it.thumbnailFraction,
            )
        },
        onSelectCover = onSelectCover, onResetCover = onResetCover, onDismiss = onDismiss,
    )
}

@Composable
internal fun ProjectDetailsDialog(
    colors: AppColors,
    project: Project,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val toastCopied = stringResource(R.string.gallery_toast_path_copied)
    val thumb = if (project.isFolder) {
        val firstItem = project.items.firstOrNull()
        rememberThumbnail(firstItem?.previewPath, firstItem?.lastModified ?: 0L)
    } else {
        rememberThumbnail(project.previewPath, project.lastModified)
    }

    val typeLabel = when {
        project.isFolder -> stringResource(R.string.gallery_details_type_stack)
        project.isInfiniteCanvas -> stringResource(R.string.infinite_canvas_name)
        project.isAnimation -> stringResource(R.string.gallery_details_type_animation)
        else -> stringResource(R.string.gallery_details_type_artwork)
    }

    val totalSize = remember(project) {
        if (project.isFolder) {
            project.items.sumOf { it.fileSize }
        } else {
            project.fileSize
        }
    }

    val hasReplay = remember(project) {
        // 延时摄影帧存放在私有目录 <filesDir>/timelapse/<dirName>/
        // 统一使用 TimelapseStorage 解析以支持画集隔离与去草稿标记
        project.hasRecording || run {
            val dir = TimelapseStorage.resolveTimelapseFramesDir(
                filesDir = context.filesDir,
                filePath = project.filePath,
                projectName = project.name,
                masterFilePath = project.masterFilePath.takeIf { it.isNotBlank() },
            )
            dir?.exists() == true && dir.isDirectory && (dir.list()?.isNotEmpty() == true)
        }
    }

    GalleryDetailsDialog(
        colors.homePalette(),
        HomeArtwork(
            project.filePath, project.name, project.lastModified, project.width, project.height, project.layerCount,
            project.elapsedSeconds, project.folderPath, project.strokeCount, totalSize, project.createdTime, project.dpi,
        ),
        FolderPreview(
            thumb?.asImageBitmap(), thumbnailScale = project.thumbnailScale, thumbnailFraction = project.thumbnailFraction,
        ),
        onDismiss = onDismiss,
        onCopyPath = { path ->
            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                as? android.content.ClipboardManager
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("path", path))
            Toast.makeText(context, toastCopied, Toast.LENGTH_SHORT).show()
        },
        folderCount = if (project.isFolder) project.items.size else null,
        colorMode = project.colorMode,
        hasReplay = hasReplay,
        type = typeLabel,
    )
}
