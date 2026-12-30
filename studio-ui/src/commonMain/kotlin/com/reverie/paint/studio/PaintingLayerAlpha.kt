// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

/** The same action order and selection feedback in docked, floating and Android layer lists. */
@Composable
fun PaintingLayerPropertyButtons(
    locked: Boolean,
    alphaLocked: Boolean,
    clipped: Boolean,
    inherited: Boolean,
    canMerge: Boolean,
    canLock: Boolean,
    canLockAlpha: Boolean,
    canSetAlpha: Boolean,
    useInherit: Boolean,
    canDeleteBatch: Boolean,
    merge: () -> Unit,
    toggleLock: () -> Unit,
    toggleLockAlpha: () -> Unit,
    toggleClip: () -> Unit,
    toggleInherit: () -> Unit,
    deleteBatch: (() -> Unit)?,
    accent: Color = RevoTheme.colors.accent,
    icon: Color = RevoTheme.colors.icon,
    subText: Color = RevoTheme.colors.subText,
    maskAction: (@Composable () -> Unit)? = null,
) {
    if (maskAction != null) maskAction() else PaintingLayerButton(
        painterResource(Res.drawable.ic_merge_down), stringResource(Res.string.layer_op_merge_down),
        canMerge, false, accent, icon, subText, merge,
    )
    PaintingLayerButton(
        painterResource(Res.drawable.ic_alpha_lock), stringResource(Res.string.layer_op_alpha_lock),
        canLockAlpha, alphaLocked, accent, icon, subText, toggleLockAlpha,
    )
    PaintingLayerButton(
        painterResource(if (useInherit) Res.drawable.ic_alpha_inherit else Res.drawable.ic_clip),
        stringResource(if (useInherit) Res.string.layer_op_alpha_inherit else Res.string.layer_op_clip),
        canSetAlpha, if (useInherit) inherited else clipped,
        accent, icon, subText, if (useInherit) toggleInherit else toggleClip,
    )
    if (deleteBatch != null) {
        PaintingLayerButton(
            painterResource(Res.drawable.ic_trash), stringResource(Res.string.layer_batch_delete),
            canDeleteBatch, canDeleteBatch, accent, icon, subText, deleteBatch,
        )
    }
    PaintingLayerButton(
        painterResource(Res.drawable.ic_lock), stringResource(Res.string.layer_op_lock_layer),
        canLock, locked, accent, icon, subText, toggleLock,
    )
}

@Composable
fun PaintingLayerAlphaToggles(
    clipped: Boolean,
    inherited: Boolean,
    enabled: Boolean,
    toggleClip: () -> Unit,
    toggleInherit: () -> Unit,
    canClip: Boolean = enabled,
) {
    PaintingLayerToggle(
        painterResource(Res.drawable.ic_clip), stringResource(Res.string.layer_op_clip), clipped, canClip, toggleClip,
    )
    PaintingLayerToggle(
        painterResource(Res.drawable.ic_alpha_inherit), stringResource(Res.string.layer_op_alpha_inherit),
        inherited, enabled, toggleInherit,
    )
}

@Composable
fun PaintingLayerAlphaBadge(
    clipped: Boolean, inherited: Boolean, color: Color = RevoTheme.colors.accent, size: Dp = 12.dp,
) {
    if (!clipped && !inherited) return
    Icon(
        painterResource(if (clipped) Res.drawable.ic_clip else Res.drawable.ic_alpha_inherit),
        stringResource(if (clipped) Res.string.layer_op_clip else Res.string.layer_op_alpha_inherit),
        modifier = Modifier.size(size), tint = color,
    )
}
