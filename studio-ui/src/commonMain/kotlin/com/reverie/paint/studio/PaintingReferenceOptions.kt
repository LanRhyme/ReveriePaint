// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTooltip

/** Both reference hosts keep toggles open so the preview shows the effect immediately. */
@Composable
fun PaintingReferenceMenuItems(
    navigator: Boolean,
    showViewport: Boolean,
    grayscale: Boolean,
    allowRotation: Boolean,
    flipped: Boolean,
    onShowViewport: (Boolean) -> Unit,
    onCenter: () -> Unit,
    onGrayscale: (Boolean) -> Unit,
    onAllowRotation: (Boolean) -> Unit,
    onFlip: (Boolean) -> Unit,
    addImage: (() -> Unit)?,
    clearImage: () -> Unit,
    importLegacy: (() -> Unit)? = null,
    imageActionsEnabled: Boolean = true,
    dividerColor: Color = RevoTheme.colors.hairline,
) {
    @Composable
    fun Item(
        label: StringResource, icon: DrawableResource, selected: Boolean = false, enabled: Boolean = true,
        destructive: Boolean = false, click: () -> Unit,
    ) {
        RevoDropdownMenuItem(
            text = stringResource(label),
            leadingIcon = { Icon(painterResource(icon), null, Modifier.size(18.dp)) },
            selected = selected, enabled = enabled, isDestructive = destructive, onClick = click,
        )
    }
    if (navigator) {
        Item(Res.string.reference_show_viewport, Res.drawable.ic_crop_frame, showViewport) {
            onShowViewport(!showViewport)
        }
        Item(Res.string.reference_center_preview, Res.drawable.ic_focus_view, click = onCenter)
    }
    Item(Res.string.reference_grayscale, Res.drawable.ic_contrast, grayscale) { onGrayscale(!grayscale) }
    Item(Res.string.reference_allow_rotate, Res.drawable.ic_rotate_cw, allowRotation) {
        onAllowRotation(!allowRotation)
    }
    Item(Res.string.reference_flip_h, Res.drawable.ic_flip_horizontal, flipped) { onFlip(!flipped) }
    HorizontalDivider(
        thickness = .5.dp, color = dividerColor,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
    )
    if (addImage != null) {
        Item(Res.string.reference_add_image, Res.drawable.ic_image, enabled = imageActionsEnabled, click = addImage)
    }
    if (importLegacy != null) {
        Item(Res.string.reference_import_legacy, Res.drawable.ic_import, click = importLegacy)
    }
    Item(
        Res.string.reference_clear_image, Res.drawable.ic_trash,
        enabled = imageActionsEnabled, destructive = true, click = clearImage,
    )
}

@Composable
internal fun ReferenceOptions(state: StudioState, open: (() -> Unit)? = null) {
    val reference = state.reference
    var expanded by remember(reference, state.showNavigator) { mutableStateOf(false) }
    val settings = stringResource(Res.string.common_settings)
    Box {
        RevoTooltip(settings) {
            PaintingRailIcon(
                painterResource(Res.drawable.ic_settings), settings, { expanded = !expanded },
                size = 28.dp, iconSize = 16.dp,
            )
        }
        RevoDropdownMenu(expanded, { expanded = false }, minWidth = 190.dp, maxWidth = 240.dp) {
            PaintingReferenceMenuItems(
                navigator = state.showNavigator,
                showViewport = state.referenceShowViewport,
                grayscale = reference.grayscale,
                allowRotation = state.referenceAllowRotation,
                flipped = reference.flipped,
                onShowViewport = { state.referenceShowViewport = it },
                onCenter = {
                    reference.centerNavigator()
                    expanded = false
                },
                onGrayscale = { reference.grayscale = it },
                onAllowRotation = { state.referenceAllowRotation = it },
                onFlip = { reference.flipped = it },
                addImage = open?.let { choose ->
                    {
                        expanded = false
                        state.showNavigator = false
                        choose()
                    }
                },
                clearImage = {
                    expanded = false
                    reference.install("", null)
                },
                imageActionsEnabled = !reference.loading,
            )
        }
    }
}
