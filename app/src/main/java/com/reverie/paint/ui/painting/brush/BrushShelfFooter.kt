// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import top.reverienook.revo.ui.RevoSwap
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun BrushShelfFooter(
    batch: Boolean,
    opacity: Float,
    count: Int,
    located: Boolean,
    onNewBrush: () -> Unit,
    onImport: () -> Unit,
    onLocate: () -> Unit,
    onNewGroup: () -> Unit,
    batchActions: @Composable RowScope.() -> Unit,
) {
    val colors = RevoTheme.colors
    RevoSwap(
        batch, Modifier.fillMaxWidth().height(44.dp).background(colors.panel.copy(alpha = opacity)),
        distance = 6.dp,
    ) { selecting ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (selecting) {
                batchActions()
            } else {
                ShelfAction(R.drawable.ic_plus, R.string.brush_action_new, !batch, onNewBrush, weight = 1.2f)
                ShelfAction(R.drawable.ic_export_tab, R.string.brush_action_import, !batch, onImport)
                RevoSwap(count, Modifier.weight(.9f), distance = 4.dp, contentAlignment = Alignment.CenterEnd) {
                    Text(
                        pluralStringResource(R.plurals.brush_presets_count, it, it),
                        color = colors.subText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                BrushHeaderActionButton(
                    R.drawable.ic_focus_view, stringResource(R.string.brush_locate_current_preset), located, onLocate,
                )
                BrushHeaderActionButton(
                    R.drawable.ic_folder_plus, stringResource(R.string.brush_action_new_group), false, onNewGroup,
                )
            }
        }
    }
}

@Composable
internal fun RowScope.BrushBatchFooter(
    enabled: Boolean,
    onMove: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = RevoTheme.colors
    ShelfAction(R.drawable.ic_folder, R.string.brush_batch_move, enabled, onMove)
    ShelfAction(R.drawable.ic_export, R.string.common_export, enabled, onExport, colors.accent)
    ShelfAction(R.drawable.ic_trash, R.string.brush_batch_delete, enabled, onDelete, colors.error)
}

@Composable
private fun RowScope.ShelfAction(
    icon: Int, label: Int, enabled: Boolean, action: () -> Unit,
    tint: Color = RevoTheme.colors.text,
    weight: Float = 1f,
) {
    val colors = RevoTheme.colors
    val surface = if (tint == colors.error) tint.copy(alpha = .15f) else colors.panelHi.copy(alpha = .65f)
    RevoTextButton(
        onClick = action, enabled = enabled, modifier = Modifier.weight(weight),
        containerColor = surface, contentColor = tint,
    ) {
        // 以控件内边距之后的宽度为准。优先完整显示动作名，极窄的停靠栏保留带朗读描述的图标。
        BoxWithConstraints {
            val density = LocalDensity.current
            val text = stringResource(label)
            val style = LocalTextStyle.current.copy(fontSize = 11.sp)
            val width = rememberTextMeasurer().measure(text, style, maxLines = 1).size.width
            val available = constraints.maxWidth
            if (width > available) {
                Icon(painterResource(icon), text, Modifier.size(15.dp))
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (width + with(density) { 17.dp.roundToPx() } <= available) {
                        Icon(painterResource(icon), null, Modifier.size(13.dp))
                    }
                    Text(text, style = style, maxLines = 1)
                }
            }
        }
    }
}
