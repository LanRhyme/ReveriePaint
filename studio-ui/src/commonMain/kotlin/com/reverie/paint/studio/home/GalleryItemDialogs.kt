// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource

class GalleryFileActions(
    val rename: (HomeArtwork, String, (GalleryFolderError?) -> Unit) -> Unit,
    val duplicate: (List<HomeArtwork>) -> Unit,
    val copyPath: (String) -> Unit,
    val copyFiles: ((List<HomeArtwork>) -> Unit)? = null,
)

internal sealed class GalleryItemDialog(val key: String) {
    class Info(key: String) : GalleryItemDialog(key)
    class Cover(key: String) : GalleryItemDialog(key)
    class Rename(key: String) : GalleryItemDialog(key)
}

@Composable
internal fun GalleryItemDialogContent(
    dialog: GalleryItemDialog, entry: GalleryEntry, folders: GalleryFolders,
    colors: HomePalette, thumbnail: @Composable (HomeArtwork) -> ImageBitmap?,
    files: GalleryFileActions?, setCover: (String, HomeArtwork?) -> Unit, dismiss: () -> Unit,
) {
    val artwork = entry.artwork
    val folder = entry.folder
    when (dialog) {
        is GalleryItemDialog.Cover -> if (folder != null) {
            GalleryCoverDialog(
                colors, artwork.name, entry.children,
                key = { it.key },
                label = { item ->
                    val path = folders.membership[item.key].orEmpty().removePrefix(folder).trimStart('/')
                    if (path.isEmpty()) item.name else "$path/${item.name}"
                },
                selected = { folders.covers[folder] == it.key },
                preview = { FolderPreview(thumbnail(it), thumbnailScale = ContentScale.Crop) },
                onSelectCover = { setCover(folder, it) },
                onResetCover = { setCover(folder, null) }, onDismiss = dismiss,
            )
        }
        is GalleryItemDialog.Info -> {
            val cover = if (folder == null) artwork else entry.children.firstOrNull()
            val image = cover?.let { thumbnail(it) }
            val info = if (folder == null) artwork else {
                // A desktop stack is virtual. Never show its synthetic key as a file path.
                artwork.copy(fileSize = entry.children.sumOf { it.fileSize })
            }
            GalleryDetailsDialog(
                colors, info, FolderPreview(image, thumbnailScale = ContentScale.Crop), dismiss,
                onCopyPath = { files?.copyPath?.invoke(it) },
                folderCount = if (folder != null) entry.children.size else null,
            )
        }
        is GalleryItemDialog.Rename -> {
            var name by remember(dialog) { mutableStateOf(artwork.name) }
            var error by remember(dialog, name) { mutableStateOf<GalleryFolderError?>(null) }
            var pending by remember(dialog) { mutableStateOf(false) }
            val issue = error ?: if (folder == null) null else folders.renameError(folder, name)
            val message = when (issue) {
                GalleryFolderError.Exists -> if (folder != null) Res.string.home_rename_error_folder_exists
                    else Res.string.home_rename_error_project_exists
                GalleryFolderError.Invalid -> if (folder != null) Res.string.gallery_invalid_album
                    else Res.string.gallery_rename_invalid_file
                GalleryFolderError.Failed -> Res.string.home_rename_error_failed
                null -> null
            }
            GalleryRenameDialog(
                colors, folder != null, name,
                onNameChange = { if (!pending) name = it },
                onRename = { input ->
                    if (folder != null) {
                        if (folders.rename(folder, input)) dismiss() else error = GalleryFolderError.Failed
                    } else if (files != null && !pending) {
                        pending = true
                        files.rename(artwork, input) { result ->
                            pending = false
                            if (result == null) dismiss() else error = result
                        }
                    }
                },
                onDismiss = { if (!pending) dismiss() },
                errorText = message?.let { stringResource(it) },
                confirmEnabled = !pending && name.isNotBlank() && message == null,
                description = if (folder == null) stringResource(Res.string.gallery_rename_file_info) else null,
            )
        }
    }
}
