// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** The quick layer header in floating and docked windows. Long-pressing + opens the same overflow menu. */
@Composable
fun PaintingQuickLayerTools(
    addLabel: String,
    moreLabel: String,
    clipped: Boolean,
    inherited: Boolean,
    canClip: Boolean,
    canInherit: Boolean,
    canAdd: Boolean = true,
    canGroup: Boolean = true,
    add: () -> Unit,
    group: () -> Unit,
    toggleClip: () -> Unit,
    toggleInherit: () -> Unit,
    details: (() -> Unit)?,
) {
    var open by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val colors = RevoTheme.colors
    @Composable
    fun Button(icon: DrawableResource, label: String, enabled: Boolean, longClick: (() -> Unit)?, click: () -> Unit) {
        val source = remember { MutableInteractionSource() }
        Box(
            Modifier.size(28.dp).pressScale(source).clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                .combinedClickable(
                    interactionSource = source, indication = null, role = Role.Button, enabled = enabled,
                    onLongClick = longClick, onClick = click,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), label, Modifier.size(16.dp), if (enabled) colors.icon else colors.subText)
        }
    }
    @Composable
    fun Item(
        title: StringResource, icon: DrawableResource, action: () -> Unit, enabled: Boolean, selected: Boolean = false,
    ) {
        RevoDropdownMenuItem(
            text = stringResource(title), enabled = enabled, selected = selected,
            leadingIcon = { Icon(painterResource(icon), null, Modifier.size(18.dp)) },
            onClick = { open = false; action() },
        )
    }
    @Composable
    fun Divider() {
        Box(Modifier.padding(horizontal = 10.dp, vertical = 4.dp).fillMaxWidth().height(.5.dp).background(colors.hairline))
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Button(Res.drawable.ic_square_plus, addLabel, canAdd, longClick = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            open = true
        }) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            add()
        }
        Box {
            Button(Res.drawable.ic_dots_vertical, moreLabel, true, null) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                open = true
            }
            RevoDropdownMenu(open, { open = false }, modifier = Modifier.width(180.dp)) {
                Item(Res.string.layer_add_group, Res.drawable.ic_folder_plus, {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    group()
                }, canGroup)
                Divider()
                Item(Res.string.layer_op_clip, Res.drawable.ic_clip, toggleClip, canClip, clipped)
                Item(
                    Res.string.layer_op_alpha_inherit, Res.drawable.ic_alpha_inherit,
                    toggleInherit, canInherit, inherited,
                )
                if (details != null) {
                    Divider()
                    Item(Res.string.layer_settings_title, Res.drawable.ic_sliders, details, true)
                }
            }
        }
    }
}
