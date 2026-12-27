// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.runtime.Composable
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem

/** Compose the same menu in both hosts. A missing callback means that operation is unavailable. */
@Composable
fun GalleryItemMenu(
    expanded: Boolean,
    colors: HomePalette,
    isFolder: Boolean,
    isCover: Boolean,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onMove: () -> Unit,
    onDetails: () -> Unit,
    onRename: (() -> Unit)? = null,
    onCover: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    onReplay: (() -> Unit)? = null,
    onBook: (() -> Unit)? = null,
    onDuplicate: (() -> Unit)? = null,
    removeFromIndex: Boolean = false,
) {
    RevoDropdownMenu(expanded, onDismiss) {
        @Composable
        fun Action(label: StringResource, icon: DrawableResource, action: () -> Unit, destructive: Boolean = false) {
            RevoDropdownMenuItem(
                text = stringResource(label), leadingIcon = { GalleryMenuIcon(icon) }, isDestructive = destructive,
                onClick = {
                    onDismiss()
                    action()
                },
            )
        }

        val open = if (isFolder) Res.string.gallery_action_open_stack else Res.string.gallery_action_open_artwork
        Action(open, Res.drawable.ic_external_link, onOpen)
        if (onReplay != null) Action(Res.string.gallery_action_replay, Res.drawable.ic_play, onReplay)
        if (onBook != null) Action(Res.string.book3d_open, Res.drawable.ic_book_3d, onBook)
        GalleryMenuDivider(colors)
        if (onDuplicate != null) Action(Res.string.home_draft_duplicate, Res.drawable.ic_copy, onDuplicate)
        Action(Res.string.gallery_action_move_to_stack, Res.drawable.ic_folder_symlink, onMove)
        if (onCover != null) {
            val cover = when {
                isFolder -> Res.string.gallery_action_set_stack_cover
                isCover -> Res.string.gallery_action_clear_cover
                else -> Res.string.gallery_action_set_as_cover
            }
            Action(cover, if (isCover && !isFolder) Res.drawable.ic_x else Res.drawable.ic_image, onCover)
        }
        GalleryMenuDivider(colors)
        if (onRename != null) Action(Res.string.home_draft_rename, Res.drawable.ic_pencil, onRename)
        Action(Res.string.gallery_action_details, Res.drawable.ic_info_circle, onDetails)
        if (onRemove != null) {
            GalleryMenuDivider(colors)
            val remove = when {
                removeFromIndex -> Res.string.gallery_remove_index
                isFolder -> Res.string.gallery_action_delete_stack
                else -> Res.string.gallery_action_delete_artwork
            }
            Action(remove, Res.drawable.ic_trash, onRemove, destructive = true)
        }
    }
}
