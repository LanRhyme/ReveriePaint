// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoTheme

/** Omit actions unavailable to the document host (or in collaboration). Keep enabled states separate. */
@Composable
fun PaintingLayerMenu(
    expanded: Boolean,
    dismiss: () -> Unit,
    addFill: () -> Unit,
    importImage: () -> Unit,
    canInsert: Boolean = true,
    canImport: Boolean = true,
    compositions: (() -> Unit)? = null,
    addVector: (() -> Unit)? = null,
    addFilter: (() -> Unit)? = null,
    addStroke: (() -> Unit)? = null,
    addReference: (() -> Unit)? = null,
    addMask: (() -> Unit)? = null,
    addSelectionMask: (() -> Unit)? = null,
    stampVisible: (() -> Unit)? = null,
    extraTypes: @Composable () -> Unit = {},
    extraActionsFirst: Boolean = false,
    canStamp: Boolean = canInsert,
    extraActions: @Composable () -> Unit = {},
) {
    @Composable
    fun Item(title: StringResource, icon: DrawableResource, action: (() -> Unit)?, enabled: Boolean = true) {
        if (action != null) {
            RevoDropdownMenuItem(
                text = stringResource(title), enabled = enabled,
                leadingIcon = { Icon(painterResource(icon), null, Modifier.size(18.dp)) },
                onClick = { dismiss(); action() },
            )
        }
    }

    RevoDropdownMenu(expanded, dismiss, modifier = Modifier.width(190.dp)) {
        if (extraActionsFirst) extraActions()
        Item(Res.string.layer_comps, Res.drawable.ic_layerstack, compositions)
        LayerMenuSection(Res.string.layer_menu_section_layers, first = true)
        Item(Res.string.layer_type_fill, Res.drawable.ic_fill, addFill, canInsert)
        Item(Res.string.layer_type_vector, Res.drawable.ic_shape_bezier, addVector, canInsert)
        Item(Res.string.layer_type_filter, Res.drawable.ic_image_adjust, addFilter, canInsert)
        Item(Res.string.layer_type_stroke, Res.drawable.ic_shape_stroke, addStroke, canInsert)
        Item(Res.string.layer_new_3d_reference, Res.drawable.ic_cube, addReference, canInsert)
        extraTypes()
        if (addMask != null || addSelectionMask != null) {
            LayerMenuSection(Res.string.layer_menu_section_masks)
            Item(Res.string.layer_op_add_mask, Res.drawable.ic_mask_add, addMask)
            Item(Res.string.layer_op_add_selection_mask, Res.drawable.ic_select, addSelectionMask)
        }
        LayerMenuSection(Res.string.layer_menu_section_actions)
        Item(Res.string.layer_stamp_visible, Res.drawable.ic_stamp_visible, stampVisible, canStamp)
        Item(Res.string.canvas_action_import_image, Res.drawable.ic_image, importImage, canImport)
        if (!extraActionsFirst) extraActions()
    }
}

@Composable
private fun LayerMenuSection(title: StringResource, first: Boolean = false) {
    val colors = RevoTheme.colors
    if (!first) {
        Box(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth()
                .height(.5.dp).background(colors.hairline),
        )
    }
    Text(
        stringResource(title), color = colors.subText, fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = .5.sp,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = if (first) 6.dp else 2.dp, bottom = 4.dp),
    )
}
