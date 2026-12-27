// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

/** Narrow docks scroll instead of clipping the lock or batch deletion controls. */
@Composable
fun PaintingLayerToolbar(
    onAdd: () -> Unit,
    onGroup: () -> Unit,
    more: @Composable RowScope.() -> Unit,
    properties: @Composable RowScope.() -> Unit,
    addEnabled: Boolean = true,
    groupEnabled: Boolean = true,
    batchDelete: Boolean = false,
    divider: Color = RevoTheme.colors.hairline,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth.coerceAtLeast(if (batchDelete) 304.dp else 268.dp)
        Box(Modifier.horizontalScroll(rememberScrollState()).width(width)) {
            PaintingLayerActions(
                divider = divider,
                create = {
                    PaintingLayerButton(
                        painterResource(Res.drawable.ic_square_plus), stringResource(Res.string.add_layer),
                        enabled = addEnabled, onClick = onAdd,
                    )
                    PaintingLayerButton(
                        painterResource(Res.drawable.ic_folder_plus), stringResource(Res.string.layer_add_group),
                        enabled = groupEnabled, onClick = onGroup,
                    )
                    more()
                },
                properties = properties,
            )
        }
    }
}

@Composable
fun PaintingLayerButton(
    painter: Painter,
    description: String,
    enabled: Boolean = true,
    active: Boolean = false,
    accent: Color = RevoTheme.colors.accent,
    icon: Color = RevoTheme.colors.icon,
    subText: Color = RevoTheme.colors.subText,
    onClick: () -> Unit,
) {
    val shape = RevoSmoothCornerShape(RevoTheme.corners.sm)
    val selected = if (active) {
        Modifier.background(accent.copy(.2f)).border(1.dp, accent.copy(.35f), shape)
    } else Modifier
    Box(
        Modifier.size(32.dp).clip(shape).then(selected).clickable(
            enabled = enabled, role = Role.Button, interactionSource = null, indication = null, onClick = onClick,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter, description, Modifier.size(17.dp),
            tint = when {
                !enabled -> subText.copy(alpha = .35f)
                active -> accent
                else -> icon
            },
        )
    }
}
