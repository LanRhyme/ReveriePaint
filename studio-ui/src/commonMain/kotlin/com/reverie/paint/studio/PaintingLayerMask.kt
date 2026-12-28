// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** Paired thumbnail. Only the mask receives the tap, never the host layer's row action. */
@Composable
fun PaintingMaskThumbnail(
    preview: ImageBitmap?,
    selected: Boolean,
    visible: Boolean,
    enabled: Boolean = true,
    select: () -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.sm)
    Icon(
        painterResource(Res.drawable.ic_link), stringResource(Res.string.layer_mask_linked_badge),
        Modifier.size(13.dp), if (selected) colors.accent else colors.subText.copy(alpha = .5f),
    )
    val label = stringResource(Res.string.layer_mask_row_label)
    Box(
        Modifier.size(36.dp).clip(shape).semantics { contentDescription = label }
            .border(if (selected) 2.dp else 1.dp, if (selected) colors.accent else colors.hairline, shape)
            .clickable(enabled = enabled, interactionSource = null, indication = null, onClick = select),
        contentAlignment = Alignment.Center,
    ) {
        val alpha = if (visible) 1f else .45f
        if (preview != null) {
            Image(preview, null, Modifier.fillMaxSize(), alpha = alpha)
        } else {
            Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = alpha)))
        }
        if (!visible) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .25f)), contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(Res.drawable.ic_eye_off), stringResource(Res.string.layer_visibility),
                    Modifier.size(14.dp), Color.White,
                )
            }
        }
    }
}

@Composable
fun PaintingMaskAction(attached: Boolean, enabled: Boolean, selectOrAdd: () -> Unit) {
    PaintingLayerAction(
        painterResource(if (attached) Res.drawable.ic_mask else Res.drawable.ic_mask_add),
        stringResource(if (attached) Res.string.layer_op_edit_mask else Res.string.layer_op_add_mask),
        enabled, selectOrAdd,
    )
}

@Composable
fun PaintingMaskOperations(
    visible: Boolean,
    canModify: Boolean,
    canEdit: Boolean,
    toggle: () -> Unit,
    invert: () -> Unit,
    apply: () -> Unit,
    clear: () -> Unit,
    remove: () -> Unit,
    canApply: Boolean = canEdit,
    rename: (() -> Unit)? = null,
    canRename: Boolean = canModify,
    canRemove: Boolean = canModify,
    selection: @Composable () -> Unit = {},
) {
    PaintingLayerToggle(
        painterResource(Res.drawable.ic_eye), stringResource(Res.string.layer_op_mask_enabled),
        visible, canModify, toggle,
    )
    if (rename != null) {
        PaintingLayerAction(
            painterResource(Res.drawable.ic_rename), stringResource(Res.string.layer_op_rename), canRename, rename,
        )
    }
    PaintingLayerAction(
        painterResource(Res.drawable.ic_contrast), stringResource(Res.string.layer_op_invert_mask), canEdit, invert,
    )
    PaintingLayerAction(
        painterResource(Res.drawable.ic_mask_apply), stringResource(Res.string.layer_op_apply_mask), canApply, apply,
    )
    PaintingLayerAction(
        painterResource(Res.drawable.ic_clear_layer), stringResource(Res.string.layer_op_clear_mask), canEdit, clear,
    )
    selection()
    PaintingLayerAction(
        painterResource(Res.drawable.ic_trash), stringResource(Res.string.layer_op_remove_mask), canRemove, remove,
    )
}
