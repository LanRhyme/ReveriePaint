// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

/** Both hosts use the same travel limits and release threshold, in local row pixels. */
val layerDrawerWidth = 132.dp
val layerSelectThreshold = 36.dp
val layerSelectMax = 64.dp

fun layerSelectionOffset(dx: Float, limit: Int): Float = (dx * .6f).coerceIn(0f, limit.toFloat())

fun layerDrawerOffset(start: Float, dx: Float, width: Int): Float = (start + dx).coerceIn(-width.toFloat(), 0f)

fun shouldRevealLayerActions(offset: Float, width: Int, velocity: Float): Boolean =
    width > 0 && (offset < -width * .4f || velocity < -500f)

/** The host queues commands that require an active layer. Identity is checked again after selection. */
enum class LayerRowAction { Duplicate, Solo, Clear }

val LocalLayerRowAction = staticCompositionLocalOf<((Long, LayerRowAction) -> Unit)?> { null }

@Composable
fun PaintingLayerDrawer(
    modifier: Modifier = Modifier,
    mask: Boolean = false,
    clear: Boolean = false,
    copyEnabled: Boolean = true,
    soloEnabled: Boolean = true,
    removeEnabled: Boolean = true,
    copyOrInvert: () -> Unit,
    soloOrApply: () -> Unit,
    remove: () -> Unit,
) {
    val colors = RevoTheme.colors
    Row(modifier.width(layerDrawerWidth).fillMaxHeight()) {
        DrawerButton(
            if (mask) Res.drawable.ic_contrast else Res.drawable.ic_copy,
            if (mask) Res.string.layer_op_invert_mask else Res.string.common_copy,
            colors.panelHi, colors.text, copyEnabled, copyOrInvert,
        )
        DrawerButton(
            if (mask) Res.drawable.ic_mask_apply else Res.drawable.ic_solo,
            if (mask) Res.string.layer_op_apply_mask else Res.string.layer_drawer_solo,
            colors.accent, colors.onAccent, soloEnabled, soloOrApply,
        )
        DrawerButton(
            if (clear) Res.drawable.ic_clear_layer else Res.drawable.ic_trash,
            if (clear) Res.string.layer_drawer_clear else Res.string.common_delete,
            colors.error, colors.onAccent, removeEnabled, remove,
        )
    }
}

@Composable
private fun RowScope.DrawerButton(
    icon: DrawableResource, label: StringResource, background: Color, foreground: Color,
    enabled: Boolean, onClick: () -> Unit,
) {
    PaintingLayerDrawerAction(
        Modifier.weight(1f), background, painterResource(icon), stringResource(label), foreground, enabled, onClick,
    )
}

@Composable
fun PaintingLayerDrawerAction(
    modifier: Modifier, background: Color, icon: Painter, label: String, foreground: Color,
    enabled: Boolean = true, onClick: () -> Unit,
) {
    val color = if (enabled) foreground else foreground.copy(alpha = .45f)
    Column(
        modifier.fillMaxSize().background(background)
            .clickable(enabled = enabled, interactionSource = null, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, Modifier.size(18.dp), color)
        Text(label, color = color, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
